package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhantomWebrootTest {
    @Test
    fun mapsRelativeAssetUrlsIntoTheModuleWebroot() {
        assertEquals("index.html", PhantomWebroot.requestPath("https://phantomsu.local/"))
        assertEquals("index.html", PhantomWebroot.requestPath("https://phantomsu.local"))
        assertEquals("index.html", PhantomWebroot.requestPath("https://phantomsu.local/?x=1"))
        assertEquals("assets/app.js", PhantomWebroot.requestPath("https://phantomsu.local/assets/app.js"))
        assertEquals("assets/app.js", PhantomWebroot.requestPath("https://phantomsu.local/assets/app.js?v=2"))
        assertEquals("data/info.json", PhantomWebroot.requestPath("https://phantomsu.local/data/info.json#frag"))
        assertEquals("assets/index.html", PhantomWebroot.requestPath("https://phantomsu.local/assets/"))
        assertNull(PhantomWebroot.requestPath("https://example.com/assets/app.js"))
        assertNull(PhantomWebroot.requestPath("http://phantomsu.local/assets/app.js"))
        assertNull(PhantomWebroot.requestPath("https://phantomsu.local.evil.com/assets/app.js"))
        assertNull(PhantomWebroot.requestPath("https://phantomsu.local@evil.com/assets/app.js"))
        assertNull(PhantomWebroot.requestPath("https://phantomsu.local:8443/assets/app.js"))
        assertNull(PhantomWebroot.requestPath("file:///android_asset/app.js"))
        assertNull(PhantomWebroot.requestPath("not a url"))
    }

    @Test
    fun navigationPolicyAllowsOnlyLocalOriginAndSendsHttpToBrowser() {
        assertEquals(NavigationAction.ALLOW, PhantomWebroot.navigationAction("https://phantomsu.local/"))
        assertEquals(NavigationAction.ALLOW, PhantomWebroot.navigationAction("https://phantomsu.local/assets/app.js?x=1"))
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("https://example.com/"))
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("http://example.com/"))
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("https://phantomsu.local.evil.com/"))
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("https://phantomsu.local@evil.com/"))
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("https://evil.com/?next=https://phantomsu.local/"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("file:///data/local/tmp/x.html"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("javascript:alert(1)"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("intent://example.com/#Intent;end"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("about:blank"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction(null))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("not a url"))
    }

    @Test
    fun remotePagesCannotReachTheRootBridge() {
        // The bridge checks the current page URL with isTrustedPageUrl before
        // any root command; only the synthetic local origin is trusted.
        assertTrue(PhantomWebroot.isTrustedPageUrl("https://phantomsu.local/"))
        assertTrue(PhantomWebroot.isTrustedPageUrl("https://phantomsu.local/index.html"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("https://example.com/"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("http://phantomsu.local/"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("https://phantomsu.local.evil.com/"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("https://phantomsu.local@evil.com/"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("https://phantomsu.local:8443/"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("file:///data/local/tmp/index.html"))
        assertFalse(PhantomWebroot.isTrustedPageUrl("javascript:alert(1)"))
        assertFalse(PhantomWebroot.isTrustedPageUrl(null))
        // Remote requests are not served by the local interceptor and get a 403.
        assertNull(PhantomWebroot.requestPath("https://example.com/"))
        assertEquals(403, PhantomWebroot.blockedResponse().statusCode)
    }

    @Test
    fun decodedTraversalAndControlCharactersGoToDaemonRejection() {
        assertEquals("../module.prop", PhantomWebroot.requestPath("https://phantomsu.local/%2e%2e/module.prop"))
        assertEquals("../module.prop", PhantomWebroot.requestPath("https://phantomsu.local/..%2fmodule.prop"))
        assertEquals("../invalid", PhantomWebroot.requestPath("https://phantomsu.local/a%00b.js"))
    }

    @Test
    fun mapsMimeTypesForTextStylesImagesAndBinary() {
        assertEquals("text/html", PhantomWebroot.mimeType("index.html"))
        assertEquals("text/javascript", PhantomWebroot.mimeType("assets/app.js"))
        assertEquals("text/css", PhantomWebroot.mimeType("assets/app.css"))
        assertEquals("application/json", PhantomWebroot.mimeType("data/info.json"))
        assertEquals("image/png", PhantomWebroot.mimeType("assets/logo.png"))
        assertEquals("image/svg+xml", PhantomWebroot.mimeType("assets/icon.svg"))
        assertEquals("application/octet-stream", PhantomWebroot.mimeType("assets/blob.bin"))
        assertEquals("utf-8", PhantomWebroot.encoding("text/javascript"))
        assertEquals("utf-8", PhantomWebroot.encoding("application/json"))
        assertNull(PhantomWebroot.encoding("image/png"))
    }

    @Test
    fun buildsCleanSuccessAndFailureResponses() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val ok = PhantomWebroot.response("assets/logo.png", WebrootAsset(bytes = bytes))
        assertEquals(200, ok.statusCode)
        assertEquals("image/png", ok.mimeType)
        assertNull(ok.encoding)
        assertTrue(ok.bytes.contentEquals(bytes))

        val html = PhantomWebroot.response(
            "index.html",
            WebrootAsset(bytes = "<h1>ok</h1>".toByteArray()),
        )
        assertEquals("text/html", html.mimeType)
        assertEquals("utf-8", html.encoding)

        val missing = PhantomWebroot.response(
            "assets/missing.js",
            WebrootAsset(error = "srm: ERR webroot file not found"),
        )
        assertEquals(404, missing.statusCode)
        assertEquals("Not Found", missing.reason)

        val invalid = PhantomWebroot.response(
            "../module.prop",
            WebrootAsset(error = "srm: ERR invalid webroot path"),
        )
        assertEquals(400, invalid.statusCode)
        assertEquals("Bad Request", invalid.reason)

        val noSession = PhantomWebroot.response(
            "index.html",
            WebrootAsset(error = "no manager session"),
        )
        assertEquals(403, noSession.statusCode)

        val down = PhantomWebroot.response(
            "index.html",
            WebrootAsset(error = "cannot connect to srmd"),
        )
        assertEquals(502, down.statusCode)
    }
}
