package io.kweave.core.registry

/**
 * Defensive security policy validating route schemes/hosts, image URLs, and whitelisted dispatch actions.
 * Hardened against scheme spoofing, control-character injection, backslash authority confusion, and userinfo bypasses.
 */
public data class KweaveSecurityPolicy(
    val allowedSchemes: Set<String> = setOf("https"),
    val allowedHosts: Set<String> = emptySet(),
    val allowedImageHosts: Set<String> = emptySet(),
    val allowedDispatchNames: Set<String> = emptySet(),
    val failClosed: Boolean = false,
) {
    private val forbiddenSchemes: Set<String> = setOf("javascript", "file", "data", "vbscript")
    private val normalizedSchemes: Set<String> = allowedSchemes.mapTo(HashSet()) { it.lowercase() }
    private val normalizedHosts: Set<String> = allowedHosts.mapTo(HashSet()) { it.lowercase() }
    private val normalizedImageHosts: Set<String> = allowedImageHosts.mapTo(HashSet()) { it.lowercase() }

    public fun isNavigateUrlAllowed(url: String): Boolean {
        val trimmed = sanitizeUrl(url) ?: return false
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return false
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme in forbiddenSchemes || scheme !in normalizedSchemes) return false

        if (scheme == "http" || scheme == "https") {
            if (failClosed && normalizedHosts.isEmpty()) return false
            if (normalizedHosts.isNotEmpty()) {
                val host = extractHost(trimmed, schemeEnd + 3) ?: return false
                if (host !in normalizedHosts) return false
            }
        }
        return true
    }

    public fun isImageUrlAllowed(url: String): Boolean {
        val trimmed = sanitizeUrl(url) ?: return false
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return false
        if (trimmed.substring(0, schemeEnd).lowercase() != "https") return false
        if (failClosed && normalizedImageHosts.isEmpty()) return false
        if (normalizedImageHosts.isNotEmpty()) {
            val host = extractHost(trimmed, schemeEnd + 3) ?: return false
            if (host !in normalizedImageHosts) return false
        }
        return true
    }

    public fun isDispatchAllowed(name: String): Boolean {
        if (name.isBlank()) return false
        if (failClosed && allowedDispatchNames.isEmpty()) return false
        return allowedDispatchNames.isEmpty() || name in allowedDispatchNames
    }

    private fun sanitizeUrl(raw: String): String? {
        // Reject ASCII control characters (CR/LF/TAB/NUL) before trimming to prevent header/parser injection
        if (raw.any { it.code < 0x20 || it.code == 0x7F }) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return trimmed
    }

    private fun extractHost(url: String, startIndex: Int): String? {
        if (startIndex >= url.length) return null
        val rest = url.substring(startIndex)
        val endIdx = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (endIdx == -1) rest else rest.substring(0, endIdx)
        // Reject backslash authority spoofing and userinfo (@) phishing/parser-differential bypasses
        if ('\\' in authority || '@' in authority) return null
        val host = if (authority.startsWith("[")) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket <= 1) return null
            val afterBracket = authority.substring(closeBracket + 1)
            if (afterBracket.isNotEmpty() && !isValidPortSuffix(afterBracket)) return null
            authority.substring(0, closeBracket + 1).lowercase()
        } else {
            val colonIdx = authority.indexOf(':')
            if (colonIdx != -1) {
                if (!isValidPortSuffix(authority.substring(colonIdx))) return null
                authority.substring(0, colonIdx).lowercase()
            } else {
                authority.lowercase()
            }
        }
        return host.takeIf { it.isNotEmpty() }
    }

    private fun isValidPortSuffix(suffix: String): Boolean {
        if (suffix.length < 2 || suffix[0] != ':') return false
        val port = suffix.substring(1).toIntOrNull() ?: return false
        return port in 1..65535
    }
}
