package net.ryuya_dev.appbatterytools

import java.net.URI
import net.ryuya_dev.appbatterytools.SesameWebSpacerPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class SesameWebSpacerPolicyTest {
    private val host = "biz.candyhouse.co"
    private val origin = "https://$host"
    private val script = Policy.installScript

    // ローカル単体テストでは Android の Uri がスタブなので、同じ構成要素を JVM から渡す。
    private fun matches(url: String): Boolean {
        val uri = URI(url)
        return Policy.matchesOrigin(uri.scheme, uri.host, uri.port, uri.rawAuthority)
    }

    @Test
    fun acceptsOnlyTheSesameHttpsOriginWithOrWithoutTheDefaultPort() {
        for (url in
            listOf(
                origin,
                "$origin/",
                "$origin:443",
                "$origin:443/devices/123?tab=settings#angle",
                "$origin/#/devices/%E6%B0%B4%E5%91%A8%E3%82%8A",
                "$origin?redirect=https://example.com",
            )) {
            assertTrue(url, matches(url))
        }
    }

    @Test
    fun rejectsOtherOriginsAndMisleadingAuthorities() {
        assertFalse(Policy.isSesameWebOrigin(null))
        for (url in
            listOf(
                "",
                "about:blank",
                "file:///$host",
                "data:text/html,$origin",
                "javascript:void(0)",
                "//$host/",
                "https:$host",
                "http://$host",
                "http://$host:443",
                "https://candyhouse.co",
                "https://sub.$host",
                "https://fake$host",
                "$origin.example.com",
                "$origin.",
                "$origin:0",
                "$origin:80",
                "$origin:444",
                "$origin:8443/path",
                "$origin@example.com",
                "https://example.com@$host/",
                "https://example.com/?url=$origin",
                "https://example.com/#$origin",
                "https://biz%2Ecandyhouse.co/",
            )) {
            assertFalse(url, matches(url))
        }
    }

    @Test
    fun rejectsAmbiguousAndroidPortAndDecodedHostValues() {
        // Uri が不正なポートを「未指定」、符号化されたホストを正規のホストと解釈した場合も拒否する。
        for (authority in
            listOf(
                null,
                "$host:",
                "$host:bad",
                "$host:99999999999",
                "biz%2Ecandyhouse.co",
                "user@$host",
            )) {
            assertFalse(authority, Policy.matchesOrigin("https", host, -1, authority))
        }
        assertFalse(Policy.matchesOrigin("https", host, 443, "user@$host:443"))
        assertFalse(Policy.matchesOrigin("https", host, 8443, "$host:443"))
        assertFalse(Policy.matchesOrigin("https", "example.com", -1, host))
    }

    @Test
    fun bothScriptsCheckTheCurrentDocumentBeforeTouchingIt() {
        for (source in listOf(script, Policy.cleanupScript)) {
            assertTrue(
                source
                    .substringAfter('{')
                    .trimStart()
                    .startsWith("if (location.origin !== \"$origin\""),
            )
        }
        assertTrue(script.contains("window.__abtSesameSpacerCleanup) return;"))
        assertTrue(script.contains("document.getElementById(\"abt-sesame-spacer\")"))
        assertTrue(script.contains("document.head.appendChild(style)"))
        assertTrue(script.contains(".abt-sesame-compact-spacer{height:16px!important;}"))
    }

    @Test
    fun requiresAnEmptyUnadornedStaticBoxAtOneOfTheTwoHeights() {
        for (requirement in
            listOf(
                "#root div.MuiBox-root:empty",
                "el.childElementCount === 0",
                "el.textContent === \"\"",
                "el.attributes.length === 1",
                "el.classList.contains(\"MuiBox-root\")",
                "el.classList.length === 2",
                "el.classList.length === 3 && el.classList.contains(marker)",
                "if (!isPlainBox(el) || el.classList.contains(marker)) continue;",
                "getComputedStyle(el)",
                "Math.round(parseFloat(cs.height))",
                "cs.position === \"static\"",
                "cs.backgroundColor === \"rgba(0, 0, 0, 0)\"",
                "cs.backgroundImage === \"none\"",
                "(h === 500 || h === 400)",
                "el.classList.add(marker)",
            )) {
            assertTrue(requirement, requirement in script)
        }
        assertFalse("48" in script)
    }

    @Test
    fun handlesDelayedContentOncePerFrameWithoutPolling() {
        assertEquals(1, Regex("new MutationObserver").findAll(script).count())
        assertTrue("if (frame !== null) return;" in script)
        assertEquals(1, Regex("requestAnimationFrame").findAll(script).count())
        assertEquals(2, Regex("compactSpacers\\(\\);").findAll(script).count())
        assertTrue(
            "observer.observe(document.documentElement, { childList: true, subtree: true })" in
                script,
        )
        for (timer in listOf("setTimeout", "setInterval", "requestIdleCallback")) {
            assertFalse(timer, timer in script || timer in Policy.cleanupScript)
        }
    }

    @Test
    fun retirementDisconnectsAndCancelsPendingWorkBeforeRestoringThePage() {
        val cleanup = script.substringAfter("window.__abtSesameSpacerCleanup = () => {", "")
        assertTrue("observer.disconnect()" in cleanup)
        assertTrue("cancelAnimationFrame(frame)" in cleanup)
        assertTrue("style.remove()" in cleanup)
        assertTrue("el.classList.remove(marker)" in cleanup)
        assertTrue("delete window.__abtSesameSpacerCleanup" in cleanup)
        assertTrue("window.__abtSesameSpacerCleanup?.()" in Policy.cleanupScript)
    }
}
