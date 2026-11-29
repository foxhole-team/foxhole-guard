package com.foxhole.guard.router

internal fun routerLiteralLanAddress(value: String?): String? {
    val text = value?.takeIf { it.isNotEmpty() && it.length <= 64 && it == it.trim() } ?: return null
    if (routerIpv4Octets(text) != null) return text
    if (':' !in text || !text.matches(Regex("[0-9a-fA-F:.]+"))) return null
    return try { java.net.URI("http://[$text]/").host?.takeIf { it.isNotEmpty() }?.let { text } } catch (
        _: java.net.URISyntaxException
    ) { null }
}
