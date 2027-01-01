package com.ghostlock.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun phantomColors(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
    primary = Color(0xFFAEC6FF), onPrimary = Color(0xFF002E68),
    primaryContainer = Color(0xFF204687), onPrimaryContainer = Color(0xFFDBE6FF),
    secondary = Color(0xFFBBC7E4), onSecondary = Color(0xFF253149),
    secondaryContainer = Color(0xFF304466), onSecondaryContainer = Color(0xFFE1EBFF),
    background = Color(0xFF101319), onBackground = Color(0xFFE4E8F1),
    surface = Color(0xFF1C202A), onSurface = Color(0xFFE4E8F1),
    surfaceVariant = Color(0xFF292F3C), onSurfaceVariant = Color(0xFFC2CADB),
    surfaceContainerLow = Color(0xFF171B23), surfaceContainer = Color(0xFF222835),
    surfaceContainerHigh = Color(0xFF292F3C), surfaceContainerHighest = Color(0xFF333B49),
    outline = Color(0xFF9099AC), outlineVariant = Color(0xFF414957),
) else lightColorScheme(
    primary = Color(0xFF2057BB), onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E5FF), onPrimaryContainer = Color(0xFF0E397D),
    secondary = Color(0xFF505F7B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDEE9FF), onSecondaryContainer = Color(0xFF173967),
    background = Color(0xFFF1F4FB), onBackground = Color(0xFF181D27),
    surface = Color.White, onSurface = Color(0xFF181D27),
    surfaceVariant = Color(0xFFE9EEF8), onSurfaceVariant = Color(0xFF495569),
    surfaceContainerLow = Color(0xFFF5F7FD), surfaceContainer = Color(0xFFEDF2FC),
    surfaceContainerHigh = Color(0xFFE6ECF7), surfaceContainerHighest = Color(0xFFDFE6F3),
    outline = Color(0xFF727D90), outlineVariant = Color(0xFFD2DAE9),
)

@Composable
internal fun PhantomTitle(title: String, detail: Boolean) {
    Text(
        title, modifier = Modifier.semantics { heading() },
        style = if (detail) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun PhantomGroup(
    title: String?,
    icon: ImageVector? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Text(
                        title, Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    )
                }
            }
            content()
        }
    }
}

@Composable
internal fun AppearanceToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun <T> SettingChoices(
    options: List<Pair<T, String>>,
    value: T,
    onSelect: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val space = 4.dp
        val available = (maxWidth - space * (options.size - 1)) / options.size
        val stacked = with(LocalDensity.current) {
            options.any { (_, label) ->
                measurer.measure(label, style, softWrap = false).size.width > (available - 16.dp).roundToPx()
            }
        }
        @Composable
        fun choice(option: Pair<T, String>, index: Int, modifier: Modifier) {
            val (key, label) = option
            val active = key == value
            val outer = 24.dp
            val first = if (index == 0) outer else 8.dp
            val last = if (index == options.lastIndex) outer else 8.dp
            val shape = when {
                active -> RoundedCornerShape(outer)
                stacked -> RoundedCornerShape(first, first, last, last)
                else -> RoundedCornerShape(first, last, last, first)
            }
            Box(
                modifier.heightIn(min = 48.dp).clip(shape)
                    .background(if (active) colors.primary else colors.surfaceContainer)
                    .selectable(active, role = Role.RadioButton) { onSelect(key) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = style, color = if (active) colors.onPrimary else colors.onSurfaceVariant)
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(space)) {
                options.forEachIndexed { i, option -> choice(option, i, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(space)) {
                options.forEachIndexed { i, option -> choice(option, i, Modifier.weight(1f)) }
            }
        }
    }
}

internal data class NavItem<T>(val key: T, val title: String, val icon: ImageVector)

@Composable
internal fun <T> PhantomNavigation(
    items: List<NavItem<T>>,
    selected: T,
    floating: Boolean,
    onNavigate: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
    )
    val measurer = rememberTextMeasurer()
    val backdrop = if (floating) {
        Modifier.background(
            Brush.verticalGradient(
                0f to colors.background.copy(alpha = 0f),
                0.45f to colors.background.copy(alpha = 0.55f),
                1f to colors.background.copy(alpha = 0.8f),
            ),
        ).padding(10.dp)
    } else Modifier
    Box(
        modifier.fillMaxWidth().then(backdrop),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(if (floating) 36.dp else 0.dp)
        val itemShape = RoundedCornerShape(28.dp)
        val frame = if (floating) {
            Modifier.widthIn(max = 420.dp).shadow(6.dp, shape)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
        } else Modifier.background(colors.surfaceContainer)
        BoxWithConstraints(frame.fillMaxWidth().clip(shape)) {
            val spacing = 2.dp
            val padding = 6.dp
            val itemWidth = (maxWidth - padding * 2 - spacing * (items.size - 1)) / items.size
            val showLabels = with(LocalDensity.current) {
                items.all { measurer.measure(it.title, labelStyle, softWrap = false).size.width <= (itemWidth - 4.dp).roundToPx() }
            }
            val height = if (showLabels) 60.dp else 52.dp
            val row = Modifier.fillMaxWidth().padding(padding)
            val arrangement = Arrangement.spacedBy(spacing)
            // Composite the backdrop and indicator once. Labels and icons remain fully opaque.
            if (floating) {
                val index = items.indexOfFirst { it.key == selected }
                val position = animateDpAsState(
                    targetValue = (itemWidth + spacing) * index.coerceAtLeast(0),
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 520f),
                    label = "Tab indicator",
                )
                Box(
                    Modifier.matchParentSize().graphicsLayer { alpha = 0.9f }
                        .background(colors.surfaceContainer).padding(padding),
                ) {
                    if (index >= 0) {
                        Spacer(
                            Modifier.offset { IntOffset(position.value.roundToPx(), 0) }
                                .size(itemWidth, height).background(colors.primaryContainer, itemShape),
                        )
                    }
                }
            }
            Row(row.selectableGroup(), horizontalArrangement = arrangement) {
                items.forEach { item ->
                    val active = item.key == selected
                    val tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).height(height).clip(itemShape)
                            .background(if (!floating && active) colors.primaryContainer else Color.Transparent)
                            .selectable(active, role = Role.Tab) { onNavigate(item.key) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        Icon(item.icon, if (showLabels) null else item.title, Modifier.size(24.dp), tint = tint)
                        if (showLabels) Text(item.title, style = labelStyle, color = tint, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun OverviewStatus(headline: String, detail: String, active: Boolean, unavailable: Boolean) {
    val colors = MaterialTheme.colorScheme
    val background = when {
        unavailable -> colors.errorContainer
        active -> colors.primary
        else -> colors.primaryContainer
    }
    Surface(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(28.dp), color = background,
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val symbol = when {
                unavailable -> Icons.Rounded.ErrorOutline
                active -> Icons.Rounded.CheckCircleOutline
                else -> Icons.Rounded.Info
            }
            Box(
                Modifier.size(46.dp).background(LocalContentColor.current.copy(alpha = 0.12f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(symbol, null, Modifier.size(28.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun OverviewCounts(
    appsTitle: String, appsCount: String, onApps: () -> Unit,
    modulesTitle: String, modulesCount: String, onModules: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val stacked = LocalDensity.current.fontScale >= 1.4f
    @Composable
    fun metric(label: String, count: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
        Surface(
            onClick = onClick, modifier = modifier,
            shape = RoundedCornerShape(24.dp), color = colors.surface,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = colors.primary)
                    Spacer(Modifier.weight(1f))
                    Text(count, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
                Text(label, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            }
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            metric(appsTitle, appsCount, Icons.Rounded.AdminPanelSettings, Modifier.fillMaxWidth(), onApps)
            metric(modulesTitle, modulesCount, Icons.Rounded.Layers, Modifier.fillMaxWidth(), onModules)
        }
    } else {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            metric(appsTitle, appsCount, Icons.Rounded.AdminPanelSettings, Modifier.weight(1f).fillMaxHeight(), onApps)
            metric(modulesTitle, modulesCount, Icons.Rounded.Layers, Modifier.weight(1f).fillMaxHeight(), onModules)
        }
    }
}

@Composable
internal fun DeviceFact(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}
