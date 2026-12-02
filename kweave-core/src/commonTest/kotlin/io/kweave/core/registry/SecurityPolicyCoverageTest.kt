package io.kweave.core.registry

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.telemetry.KweaveTelemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityPolicyCoverageTest {

    private class RecordingTelemetry : KweaveTelemetry {
        val securityBlocks = mutableListOf<Pair<String, String>>()
        override fun onSecurityBlocked(templateId: String, category: String, target: String) {
            securityBlocks.add(category to target)
        }
    }

    private fun policy(
        schemes: Set<String> = setOf("https", "myapp"),
        hosts: Set<String> = setOf("m.example.com"),
        imageHosts: Set<String> = setOf("cdn.example.com"),
        dispatch: Set<String> = setOf("claim_coupon"),
        failClosed: Boolean = false,
    ) = KweaveSecurityPolicy(
        allowedSchemes = schemes,
        allowedHosts = hosts,
        allowedImageHosts = imageHosts,
        allowedDispatchNames = dispatch,
        failClosed = failClosed,
    )

    @Test
    fun controlCharactersInAnyPositionRejectTheWholeUrl() {
        val p = policy()
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com/\tinjected"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com/\ninjected"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com/\rinjected"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com/\u0000injected"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com/\u007Finjected"))
        assertFalse(p.isNavigateUrlAllowed("https://m.evil\t.com/path"))
        assertFalse(p.isImageUrlAllowed("https://cdn.example.com/a.png\nextra"))
    }

    @Test
    fun leadingAndTrailingWhitespaceIsTrimmedBeforeValidation() {
        val p = policy()
        assertTrue(p.isNavigateUrlAllowed("  https://m.example.com/path  "))
        // Whitespace-only input is empty after trimming -> rejected
        assertFalse(p.isNavigateUrlAllowed("   "))
    }

    @Test
    fun forbiddenSchemesAreRejectedEvenWithCaseTricks() {
        val p = policy(schemes = setOf("https", "javascript", "file", "data", "vbscript"))
        // Even if an operator foolishly whitelists them, forbidden schemes stay blocked
        assertFalse(p.isNavigateUrlAllowed("javascript://x/alert(1)"))
        assertFalse(p.isNavigateUrlAllowed("file://x/etc/passwd"))
        assertFalse(p.isNavigateUrlAllowed("data://x/text/html"))
        assertFalse(p.isNavigateUrlAllowed("vbscript://x/msgbox"))
    }

    @Test
    fun urlsWithoutProperSchemeSeparatorAreRejected() {
        val p = policy()
        // Protocol-relative: no scheme at all
        assertFalse(p.isNavigateUrlAllowed("//m.example.com/path"))
        // Relative path
        assertFalse(p.isNavigateUrlAllowed("/local/path"))
        // Single-slash scheme separator
        assertFalse(p.isNavigateUrlAllowed("https:/m.example.com/path"))
        // Bare separator with empty scheme ("://" at index 0 fails schemeEnd <= 0)
        assertFalse(p.isNavigateUrlAllowed("://m.example.com"))
        // No separator whatsoever
        assertFalse(p.isNavigateUrlAllowed("m.example.com"))
    }

    @Test
    fun customSchemesSkipHostWhitelistValidation() {
        val p = policy()
        // Non-http(s) schemes only need to be in allowedSchemes — hosts are irrelevant
        assertTrue(p.isNavigateUrlAllowed("myapp://anything.evil.com/deep/link"))
        assertTrue(p.isNavigateUrlAllowed("myapp://promo/123"))
        assertFalse(p.isNavigateUrlAllowed("unknownscheme://m.example.com/"))
    }

    @Test
    fun hostMatchingIsExactNoSubdomainOrSuffixExpansion() {
        val p = policy()
        assertTrue(p.isNavigateUrlAllowed("https://m.example.com/"))
        // Subdomain of a whitelisted host is NOT implicitly allowed
        assertFalse(p.isNavigateUrlAllowed("https://sub.m.example.com/"))
        // Prefix/suffix confusion attacks
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com.evil.com/"))
        assertFalse(p.isNavigateUrlAllowed("https://evil-m.example.com/"))
        // Trailing dot makes the host string different -> rejected
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com./"))
        // Case-insensitive host comparison passes
        assertTrue(p.isNavigateUrlAllowed("https://M.Example.COM/path"))
    }

    @Test
    fun portValidationAcceptsValidPortsAndRejectsMalformedOnes() {
        val p = policy()
        assertTrue(p.isNavigateUrlAllowed("https://m.example.com:443/"))
        assertTrue(p.isNavigateUrlAllowed("https://m.example.com:1/"))
        assertTrue(p.isNavigateUrlAllowed("https://m.example.com:65535/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com:0/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com:65536/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com:abc/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com:/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com:443x/"))
    }

    @Test
    fun ipv6LiteralHostsAreHandledByBracketRules() {
        val v6Policy = policy(hosts = setOf("[::1]"))
        assertTrue(v6Policy.isNavigateUrlAllowed("https://[::1]/path"))
        assertTrue(v6Policy.isNavigateUrlAllowed("https://[::1]:8443/path"))
        assertFalse(v6Policy.isNavigateUrlAllowed("https://[::1]x/path"))
        assertFalse(v6Policy.isNavigateUrlAllowed("https://[::1]:abc/path"))
        // Non-whitelisted IPv6 host rejected
        assertFalse(v6Policy.isNavigateUrlAllowed("https://[::2]/path"))
    }

    @Test
    fun emptyHostAfterSchemeIsRejectedWhenWhitelistConfigured() {
        val p = policy()
        assertFalse(p.isNavigateUrlAllowed("https://"))
        assertFalse(p.isNavigateUrlAllowed("https:///path"))
    }

    @Test
    fun failClosedRejectsEverythingWhenWhitelistsAreEmpty() {
        val closed = KweaveSecurityPolicy(
            allowedSchemes = setOf("https"),
            allowedHosts = emptySet(),
            allowedImageHosts = emptySet(),
            allowedDispatchNames = emptySet(),
            failClosed = true,
        )
        assertFalse(closed.isNavigateUrlAllowed("https://any.host.com/"))
        assertFalse(closed.isImageUrlAllowed("https://any.host.com/a.png"))
        assertFalse(closed.isDispatchAllowed("anything"))
    }

    @Test
    fun defaultPolicyIsPermissiveOnHostsButRestrictiveOnSchemesAndHttpsImages() {
        // Default: allowedHosts empty + failClosed=false -> any host on https navigations allowed
        val defaultPolicy = KweaveSecurityPolicy()
        assertTrue(defaultPolicy.isNavigateUrlAllowed("https://random.example.org/"))
        // But http is not in default allowedSchemes
        assertFalse(defaultPolicy.isNavigateUrlAllowed("http://random.example.org/"))
        // Images are hard-restricted to https scheme but any host passes when whitelist empty
        assertTrue(defaultPolicy.isImageUrlAllowed("https://random.example.org/a.png"))
        assertFalse(defaultPolicy.isImageUrlAllowed("http://cdn.example.com/a.png"))
        // Dispatch: empty whitelist + failOpen means any non-blank name passes
        assertTrue(defaultPolicy.isDispatchAllowed("arbitrary_action"))
    }

    @Test
    fun imageWhitelistIsIndependentFromNavigateWhitelist() {
        val p = policy(hosts = setOf("m.example.com"), imageHosts = setOf("cdn.example.com"))
        // cdn host fine for images but the navigate whitelist doesn't include it
        assertTrue(p.isImageUrlAllowed("https://cdn.example.com/a.png"))
        assertFalse(p.isNavigateUrlAllowed("https://cdn.example.com/a.png"))
        // and vice versa
        assertTrue(p.isNavigateUrlAllowed("https://m.example.com/page"))
        assertFalse(p.isImageUrlAllowed("https://m.example.com/a.png"))
    }

    @Test
    fun userinfoAndBackslashVariantsAreAlwaysRejected() {
        val p = policy()
        assertFalse(p.isNavigateUrlAllowed("https://user@m.example.com/"))
        assertFalse(p.isNavigateUrlAllowed("https://user:pass@m.example.com/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com@evil.com/"))
        assertFalse(p.isNavigateUrlAllowed("https:\\\\m.example.com/"))
        assertFalse(p.isNavigateUrlAllowed("https://m.example.com\\\\@evil.com/"))
        assertFalse(p.isImageUrlAllowed("https://user@cdn.example.com/a.png"))
    }

    @Test
    fun dispatchValidationRequiresExactNonBlankMatch() {
        val p = policy()
        assertTrue(p.isDispatchAllowed("claim_coupon"))
        // Whitespace-padded names do not match the whitelist entry
        assertFalse(p.isDispatchAllowed(" claim_coupon"))
        assertFalse(p.isDispatchAllowed("claim_coupon "))
        assertFalse(p.isDispatchAllowed(""))
        // Empty whitelist + failOpen permits any non-blank name
        val open = policy(dispatch = emptySet())
        assertTrue(open.isDispatchAllowed("any_action"))
        assertFalse(open.isDispatchAllowed("   "))
    }

    @Test
    fun navigateFallbackUrlIsStrippedWhenMaliciousButPrimarySurvives() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder()
            .allowedSchemes(setOf("myapp", "https"))
            .allowedHosts(setOf("m.example.com"))
            .telemetry(telemetry)
            .build()

        val tpl = """
            {
              "templateId": "fb_nav",
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "button",
                    "text": "badFallback",
                    "action": {
                      "type": "navigate",
                      "url": "myapp://promo/1",
                      "fallbackUrl": "https://evil.com/phish"
                    }
                  },
                  {
                    "type": "button",
                    "text": "goodFallback",
                    "action": {
                      "type": "navigate",
                      "url": "myapp://promo/2",
                      "fallbackUrl": "https://m.example.com/promo/2"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)

        val bad = assertIs<EvaluatedAction.Navigate>(assertIs<EvaluatedNode.Button>(col.children[0]).action)
        assertEquals("myapp://promo/1", bad.url)
        assertNull(bad.fallbackUrl)

        val good = assertIs<EvaluatedAction.Navigate>(assertIs<EvaluatedNode.Button>(col.children[1]).action)
        assertNotNull(good.fallbackUrl)
        assertEquals("https://m.example.com/promo/2", good.fallbackUrl)

        assertTrue(telemetry.securityBlocks.any { it.first == "navigate.fallbackUrl" })
    }

    @Test
    fun interpolatedUrlsAreValidatedAfterEvaluation() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder()
            .allowedSchemes(setOf("https"))
            .allowedImageHosts(setOf("cdn.example.com"))
            .telemetry(telemetry)
            .build()

        val tpl = """
            {
              "templateId": "dyn_img",
              "root": {
                "type": "column",
                "children": [
                  { "type": "image", "src": "{{data.goodUrl}}" },
                  { "type": "image", "src": "{{data.badUrl}}" }
                ]
              }
            }
        """.trimIndent()
        val data = """
            {
              "goodUrl": "https://cdn.example.com/dynamic.png",
              "badUrl": "https://evil.example.com/steal.png"
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, data))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // Only the whitelisted dynamic image survives
        assertEquals(1, col.children.size)
        assertEquals("https://cdn.example.com/dynamic.png", assertIs<EvaluatedNode.Image>(col.children[0]).src)
        assertTrue(telemetry.securityBlocks.any { it.first == "image.src" && it.second.contains("evil") })
    }
}
