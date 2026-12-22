package com.srm.manager.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PhantomWebroot
import com.srm.manager.data.WebUiCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * KernelSU-Next-style JavaScript bridge exposed to a module's WebUI as
 * `window.ksu`. Module pages expect `exec`, `spawn`, `toast`, `fullScreen`
 * and `moduleInfo`; ReZygisk's bundled `kernelsu.js` and NyaZygisk's bridge
 * shim both fall back to "No supported WebUI bridge detected" without it.
 *
 * Commands run through `srm su -c` under the manager's own package grant, so
 * srmd's policy, session gating and audit log stay in the path.
 */
internal fun mapWebUiCommandResult(result: CommandResult, sessionRequiredMessage: String): CommandResult =
    if (result.exit != 0 && result.stderr.trim() == ManagerController.SESSION_REQUIRED_ERROR) {
        result.copy(stderr = sessionRequiredMessage)
    } else {
        result
    }

class ModuleWebUiBridge(
    private val context: Context,
    private val webView: WebView,
    private val controller: ManagerController,
    private val moduleId: String,
    private val fallback: ModuleInfo?,
    private val onFullScreen: (Boolean) -> Unit = {},
    private val onInsets: (Boolean) -> Unit = {},
    private val debugLogging: Boolean = false,
    private val sessionRequiredMessage: String =
        "Refresh SRM and open a manager session to manage packages.",
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconCache = HashMap<String, String>()

    private fun eval(js: String) {
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun callbackName(name: String?): String? =
        name?.takeIf { CALLBACK.matches(it) }

    /**
     * The bridge is injected into the WebView, so every call must come from the
     * synthetic local origin. A remote page must never reach root commands.
     */
    private fun blockIfUntrusted(label: String): Boolean {
        val url = runBlocking(Dispatchers.Main.immediate) { webView.url }
        if (PhantomWebroot.isTrustedPageUrl(url)) return false
        if (debugLogging) Log.w("PhantomWebUI", "blocked $label $moduleId from untrusted page ${url ?: "null"}")
        return true
    }

    private fun runCommand(command: String, options: String?, label: String): CommandResult {
        if (blockIfUntrusted(label)) return CommandResult(1, "", "blocked: untrusted page")
        val rawResult = runBlocking(Dispatchers.IO) {
            controller.execModuleWebUi(moduleId, command, options)
        }
        val result = mapWebUiCommandResult(rawResult, sessionRequiredMessage)
        if (debugLogging) {
            Log.i(
                "PhantomWebUI",
                "$label $moduleId code=${result.exit} out=${result.stdout.length}B err=${result.stderr.length}B",
            )
        }
        return result
    }

    /** Legacy synchronous API: returns stdout as a string. */
    @JavascriptInterface
    fun exec(command: String): String = runCommand(command, null, "exec-sync").stdout

    @JavascriptInterface
    fun exec(command: String, callback: String) {
        exec(command, null, callback)
    }

    /** Callback API used by KernelSU-Next, ReZygisk and NyaZygisk WebUIs. */
    @JavascriptInterface
    fun exec(command: String, options: String?, callback: String) {
        val cb = callbackName(callback) ?: return
        val result = runCommand(command, options, "exec")
        val code = result.exit.coerceAtLeast(0)
        eval(
            "(function(){try{${cb}($code, ${WebUiCommand.jsonQuote(result.stdout)}, " +
                "${WebUiCommand.jsonQuote(result.stderr)});}catch(e){console.error(e);}})();",
        )
    }

    @JavascriptInterface
    fun spawn(command: String, args: String, options: String?, callback: String) {
        val cb = callbackName(callback) ?: return
        val argv = WebUiCommand.parseArgs(args)
        val full = if (argv.isEmpty()) command else buildString {
            append(command)
            for (arg in argv) append(' ').append(WebUiCommand.shellQuote(arg))
        }
        val result = runCommand(full, options, "spawn")
        val code = result.exit.coerceAtLeast(0)
        val js = StringBuilder()
        js.append("(function(){try{var c=window[").append(WebUiCommand.jsonQuote(cb))
            .append("];if(!c)return;")
        for (line in outputLines(result.stdout)) {
            js.append("if(c.stdout&&c.stdout.emit)c.stdout.emit('data',")
                .append(WebUiCommand.jsonQuote(line)).append(");")
        }
        for (line in outputLines(result.stderr)) {
            js.append("if(c.stderr&&c.stderr.emit)c.stderr.emit('data',")
                .append(WebUiCommand.jsonQuote(line)).append(");")
        }
        js.append("if(c.emit)c.emit('exit',").append(code).append(");")
        if (code != 0) {
            js.append("var e=new Error(").append(WebUiCommand.jsonQuote(result.stderr)).append(");")
                .append("e.exitCode=").append(code).append(";if(c.emit)c.emit('error',e);")
        }
        js.append("}catch(e){console.error(e);}})();")
        eval(js.toString())
    }

    @JavascriptInterface
    fun toast(message: String) {
        if (blockIfUntrusted("toast")) return
        mainHandler.post {
            Toast.makeText(context.applicationContext ?: context, message, Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface
    fun fullScreen(enable: Boolean) {
        if (blockIfUntrusted("fullScreen")) return
        mainHandler.post {
            controller.setModuleWebUiFullScreen(enable)
            onFullScreen(enable)
        }
    }

    @JavascriptInterface
    fun enableInsets(enable: Boolean) {
        if (blockIfUntrusted("enableInsets")) return
        // Route the request to the host so the WebView layout can apply
        // safe-drawing padding; pages that rely on CSS env() still need the
        // webroot to expose those values themselves.
        mainHandler.post { onInsets(enable) }
    }

    @JavascriptInterface
    fun moduleInfo(): String {
        if (blockIfUntrusted("moduleInfo")) return "{}"
        val detail = runBlocking(Dispatchers.IO) { controller.moduleDetail(moduleId) }
        return moduleInfoJson(detail)
    }

    @JavascriptInterface
    fun listPackages(type: String): String {
        if (blockIfUntrusted("listPackages")) return "[]"
        return packagesJson(type)
    }

    @JavascriptInterface
    fun listSystemPackages(): String = listPackages("system")

    @JavascriptInterface
    fun listUserPackages(): String = listPackages("user")

    @JavascriptInterface
    fun listAllPackages(): String = listPackages("all")

    private fun packagesJson(type: String): String = try {
        val packages = context.packageManager.getInstalledPackages(0)
        val names = packages.asSequence().filter {
            val flags = it.applicationInfo?.flags ?: 0
            when (type.lowercase()) {
                "system" -> flags and ApplicationInfo.FLAG_SYSTEM != 0
                "user" -> flags and ApplicationInfo.FLAG_SYSTEM == 0
                else -> true
            }
        }.map { it.packageName }.sorted().toList()
        names.joinToString(prefix = "[", postfix = "]") { WebUiCommand.jsonQuote(it) }
    } catch (_: Exception) {
        "[]"
    }

    @JavascriptInterface
    fun getPackagesInfo(packageNamesJson: String): String {
        if (blockIfUntrusted("getPackagesInfo")) return "[]"
        return try {
            val names = JSONArray(packageNamesJson)
            val pm = context.packageManager
            val out = StringBuilder("[")
            for (i in 0 until names.length()) {
                val pkg = names.optString(i)
                if (i > 0) out.append(',')
                val info = try { pm.getPackageInfo(pkg, 0) } catch (_: Exception) { null }
                if (info == null) {
                    out.append("{\"packageName\":").append(WebUiCommand.jsonQuote(pkg))
                        .append(",\"error\":\"Package not found or inaccessible\"}")
                } else {
                    val app = info.applicationInfo
                    val label = try {
                        if (app != null) pm.getApplicationLabel(app).toString() else pkg
                    } catch (_: Exception) {
                        pkg
                    }
                    out.append("{\"packageName\":").append(WebUiCommand.jsonQuote(info.packageName))
                        .append(",\"versionName\":").append(WebUiCommand.jsonQuote(info.versionName ?: ""))
                        .append(",\"versionCode\":").append(info.longVersionCode)
                        .append(",\"appLabel\":").append(WebUiCommand.jsonQuote(label))
                        .append(",\"isSystem\":").append((app?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0)
                        .append(",\"uid\":").append(app?.uid ?: -1).append('}')
                }
            }
            out.append(']').toString()
        } catch (_: Exception) {
            "[]"
        }
    }

    @JavascriptInterface
    fun cacheAllPackageIcons(size: Int) {
        if (blockIfUntrusted("cacheAllPackageIcons")) return
        val px = size.coerceIn(16, 256)
        try {
            context.packageManager.getInstalledPackages(0).forEach { iconDataUri(it.packageName, px) }
        } catch (_: Exception) {
        }
    }

    @JavascriptInterface
    fun getPackagesIcons(packageNamesJson: String, size: Int): String {
        if (blockIfUntrusted("getPackagesIcons")) return "[]"
        val px = size.coerceIn(16, 256)
        return try {
            val names = JSONArray(packageNamesJson)
            val out = StringBuilder("[")
            for (i in 0 until names.length()) {
                val pkg = names.optString(i)
                if (i > 0) out.append(',')
                out.append("{\"packageName\":").append(WebUiCommand.jsonQuote(pkg))
                    .append(",\"icon\":").append(WebUiCommand.jsonQuote(iconDataUri(pkg, px))).append('}')
            }
            out.append(']').toString()
        } catch (_: Exception) {
            "[]"
        }
    }

    private fun iconDataUri(pkg: String, size: Int): String {
        val key = "$pkg:$size"
        iconCache[key]?.let { return it }
        val uri = try {
            val drawable = context.packageManager.getApplicationIcon(pkg)
            val bitmap = drawableToBitmap(drawable, size)
            val bytes = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
        iconCache[key] = uri
        return uri
    }

    private fun drawableToBitmap(drawable: Drawable, size: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap.width == size && drawable.bitmap.height == size) {
            return drawable.bitmap
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }

    @JavascriptInterface
    fun listFile(path: String): String {
        if (blockIfUntrusted("listFile")) return "[]"
        val result = runCommand("ls -1A " + WebUiCommand.shellQuote(path), null, "listFile")
        if (result.exit != 0) return "[]"
        val names = result.stdout.lines().filter { it.isNotEmpty() }
        return names.joinToString(prefix = "[", postfix = "]") { WebUiCommand.jsonQuote(it) }
    }

    @JavascriptInterface
    fun readFile(path: String): String =
        runCommand("cat " + WebUiCommand.shellQuote(path), null, "readFile").stdout

    @JavascriptInterface
    fun writeFile(path: String, content: String): Boolean {
        val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val result = runCommand(
            "printf '%s' " + WebUiCommand.shellQuote(encoded) + " | base64 -d > " + WebUiCommand.shellQuote(path),
            null,
            "writeFile",
        )
        return result.exit == 0
    }

    @JavascriptInterface
    fun removeFile(path: String): Boolean =
        runCommand("rm -rf " + WebUiCommand.shellQuote(path), null, "removeFile").exit == 0

    @JavascriptInterface
    fun moveFile(src: String, dest: String): Boolean =
        runCommand(
            "mv " + WebUiCommand.shellQuote(src) + " " + WebUiCommand.shellQuote(dest),
            null,
            "moveFile",
        ).exit == 0

    @JavascriptInterface
    fun copyFile(src: String, dest: String): Boolean =
        runCommand(
            "cp -a " + WebUiCommand.shellQuote(src) + " " + WebUiCommand.shellQuote(dest),
            null,
            "copyFile",
        ).exit == 0

    @JavascriptInterface
    fun exit() {
        if (blockIfUntrusted("exit")) return
        mainHandler.post { controller.closeModuleWebUI() }
    }

    private fun moduleInfoJson(detail: ModuleDetail?): String {
        val id = detail?.id ?: fallback?.id ?: moduleId
        val state = detail?.state ?: fallback?.state ?: "enabled"
        val enabled = detail?.enabled ?: fallback?.enabled ?: true
        val version = detail?.version ?: fallback?.version ?: ""
        val name = detail?.name?.takeIf { it.isNotBlank() } ?: id
        val strings = linkedMapOf(
            "id" to id,
            "name" to name,
            "version" to version,
            "author" to (detail?.author ?: ""),
            "description" to (detail?.description ?: ""),
            "state" to state,
            "moduleDir" to (detail?.dir ?: "/data/local/tmp/srm/db/modules/$id"),
        )
        val out = StringBuilder("{")
        for ((key, value) in strings) {
            out.append(WebUiCommand.jsonQuote(key)).append(':')
                .append(WebUiCommand.jsonQuote(value)).append(',')
        }
        out.append("\"versionCode\":").append(detail?.versionCode ?: 0).append(',')
        out.append("\"enabled\":").append(enabled).append(',')
        out.append("\"remove\":").append(state == "remove-pending").append(',')
        out.append("\"web\":").append(detail?.hasWebroot ?: fallback?.hasWebroot ?: false).append(',')
        out.append("\"action\":").append(detail?.hasAction ?: fallback?.hasAction ?: false).append(',')
        out.append("\"metamodule\":").append(detail?.metamodule ?: fallback?.metamodule ?: false)
        out.append('}')
        return out.toString()
    }

    private fun outputLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n')
        return if (lines.lastOrNull() == "") lines.dropLast(1) else lines
    }

    private companion object {
        val CALLBACK = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}
