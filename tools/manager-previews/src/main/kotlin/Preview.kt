@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.*
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

private class Labels(zh: Boolean) {
    private val strings = mutableMapOf<String, String>()

    init {
        val builder = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val dir = File("../../app/src/main/res", if (zh) "values-zh" else "values")
        for (filename in listOf("strings_mgr_host.xml", "strings_mgr_app.xml", "strings.xml")) {
            val document = builder.parse(File(dir, filename))
            val nodes = document.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as Element
                strings[element.getAttribute("name")] = element.textContent.replace("\\n", "\n")
            }
            val plurals = document.getElementsByTagName("plurals")
            for (i in 0 until plurals.length) {
                val element = plurals.item(i) as Element
                if (element.getAttribute("name") != "pending_requests") continue
                val quantities = element.getElementsByTagName("item")
                for (j in 0 until quantities.length) {
                    val item = quantities.item(j) as Element
                    if (item.getAttribute("quantity") == "other") strings["pending_requests"] = item.textContent
                }
            }
        }
    }

    operator fun get(key: String) = strings.getValue(key)
    fun host(key: String) = get("mgr_host_$key")
}

@Composable
private fun Settings(labels: Labels, dark: Boolean, zh: Boolean) = with(labels) {
    PhantomGroup(host("settings_appearance"), Icons.Rounded.Palette) {
        SettingChoices(
            listOf("system" to host("theme_system"), "light" to host("theme_light"), "dark" to host("theme_dark")),
            if (dark) "dark" else "light",
        ) {}
        AppearanceToggle(host("use_wallpaper_colors"), false) {}
        HorizontalDivider()
        AppearanceToggle(host("black_background"), false) {}
        HorizontalDivider()
        AppearanceToggle(host("show_banners"), true) {}
    }
    PhantomGroup(host("language"), Icons.Rounded.Language) {
        SettingChoices(
            listOf("system" to host("theme_system"), "en" to host("language_english"), "zh" to host("language_chinese")),
            if (zh) "zh" else "system",
        ) {}
    }
    PhantomGroup(host("navigation"), Icons.Rounded.ViewCarousel) {
        SettingChoices(listOf("floating" to host("nav_floating"), "standard" to host("nav_standard")), "floating") {}
        Text(host("navigation_help"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    PhantomGroup(host("security"), Icons.Rounded.Lock) {
        AppearanceToggle(host("require_unlock"), false) {}
    }
}

@Composable
private fun Home(labels: Labels) = with(labels) {
    OverviewStatus(
        get("mgr_overview_active"),
        get("mgr_overview_pending_sessions").format(get("pending_requests").format(0), 1),
        active = true,
        unavailable = false,
    )
    OverviewCounts(get("mgr_overview_superusers"), "3", {}, get("mgr_page_modules"), "5", {})
    PhantomGroup(get("mgr_overview_device"), Icons.Rounded.Smartphone) {
        DeviceFact(get("mgr_overview_model"), "SM-G986U1")
        DeviceFact(get("mgr_overview_android"), "13 (API 33)")
        DeviceFact(get("mgr_overview_kernel"), "4.19.113-27095354")
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(get("mgr_status_zygisk"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(get("mgr_overview_unavailable"), style = MaterialTheme.typography.bodyLarge)
        }
        TextButton(onClick = {}) { Text(get("mgr_overview_refresh_status")) }
    }
}

private fun render(name: String, home: Boolean = false, dark: Boolean = false, zh: Boolean = false, large: Boolean = false) {
    val width = if (large) 320 else 384
    val height = if (large) 920 else 832
    val labels = Labels(zh)
    val scene = ImageComposeScene(width * 2, height * 2, density = Density(2f, if (large) 1.6f else 1f)) {
        MaterialTheme(colorScheme = phantomColors(dark)) {
            Box(Modifier.fillMaxSize()) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { PhantomTitle(labels.host(if (home) "page_home" else "page_settings"), false) },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                        )
                    },
                ) { padding ->
                    Column(
                        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (home) Home(labels) else Settings(labels, dark, zh)
                    }
                }
                PhantomNavigation(
                    listOf(
                        NavItem(0, labels.host("nav_home"), Icons.Outlined.Home),
                        NavItem(1, labels.host("page_superuser"), Icons.Outlined.AdminPanelSettings),
                        NavItem(2, labels.host("page_modules"), Icons.Outlined.Layers),
                        NavItem(3, labels.host("page_settings"), Icons.Outlined.Settings),
                    ),
                    selected = if (home) 0 else 3, floating = true, onNavigate = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
    try {
        scene.render(0L).close()
        scene.render(1_000_000_000L).use { image ->
            check(image.width == width * 2 && image.height == height * 2)
            val output = File("build/previews/$name.png")
            output.parentFile.mkdirs()
            checkNotNull(image.encodeToData()).use { output.writeBytes(it.bytes) }
            println("Rendered $name at ${image.width} × ${image.height}")
        }
    } finally {
        scene.close()
    }
}

fun main() {
    render("settings-light")
    render("settings-dark", dark = true)
    render("settings-large", large = true)
    render("settings-zh", zh = true)
    render("home-light", home = true)
    render("home-dark", home = true, dark = true)
}
