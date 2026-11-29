package com.foxhole.guard.ui

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.math.BigInteger
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.util.Locale

internal fun normalizeSiteAddressMask(value: String): String? = runCatching {
    if (value.length > 2_048) return null
    val raw = value.trim().takeIf(String::isNotEmpty) ?: return null
    val explicitRange = raw.startsWith("range:", ignoreCase = true)
    val mask = if (explicitRange) raw.substring(6) else raw
    val endpoints = rangeEndpoints(mask)
    when {
        endpoints != null -> normalizeSiteRange(endpoints.first, endpoints.second)
        explicitRange || mask.any { it.isWhitespace() || it.isISOControl() } -> null
        mask.startsWith("cidr:", ignoreCase = true) -> siteCidrMask(mask.substring(5))
        '/' in mask && siteIpLiteral(mask.substringBefore('/')) != null -> siteCidrMask(mask)
        else -> normalizeSiteHostMask(mask)
    }
}.getOrNull()

private fun rangeEndpoints(mask: String): Pair<ByteArray?, ByteArray?>? {
    if ('-' !in mask) return null
    val ends = mask.split('-')
    if (ends.size != 2) return null
    val first = siteIpLiteral(ends[0].trim())
    val last = siteIpLiteral(ends[1].trim())
    return if (first != null || last != null) first to last else null
}

private fun siteCidrMask(value: String): String? = normalizeSiteCidr(value)?.let { "cidr:$it" }

private enum class DomainMatch { AUTO, SUFFIX, EXACT }

private fun normalizeSiteHostMask(input: String): String? {
    val mode = when (input.substringBefore(':', "").lowercase(Locale.ROOT)) {
        "domain", "suffix", "zone" -> DomainMatch.SUFFIX
        "full" -> DomainMatch.EXACT
        else -> DomainMatch.AUTO
    }
    val mask = when {
        mode != DomainMatch.AUTO -> input.substringAfter(':')
        input.any { it in "/?#" } || ':' in input && siteIpLiteral(input) == null -> siteUrlHost(input) ?: return null
        else -> input
    }
    if (mode != DomainMatch.AUTO && invalidExplicitDomain(mask)) return null
    return canonicalSiteHost(mask, mode)
}

private fun canonicalSiteHost(mask: String, mode: DomainMatch): String? = when {
    ':' in mask -> siteCidrMask("$mask/128")
    mask.all { it in '0'..'9' || it == '.' } -> if (siteIpv4(mask)) "cidr:$mask/32" else null
    else -> normalizeDomainMask(mask, mode)
}

private fun invalidExplicitDomain(mask: String) = siteIpLiteral(mask) != null || mask.any { it in "/:@?#" }

private fun normalizeDomainMask(mask: String, mode: DomainMatch): String? {
    val suffix = mode == DomainMatch.SUFFIX || mask.startsWith("*.") || mask.startsWith("+.") || mask.startsWith('.')
    if (mode == DomainMatch.EXACT && suffix) return null
    val domain = mask.removePrefix("*.").removePrefix("+.").removePrefix(".").removeSuffix(".")
    if (domain.any { it.isWhitespace() || it in "/:@,*" }) return null
    IDN.toASCII(domain, IDN.USE_STD3_ASCII_RULES)
    val ascii = ("https://$domain").toHttpUrlOrNull()?.host ?: return null
    val labels = ascii.split('.')
    return when {
        !validDomainLabels(ascii, labels, mode) -> null
        suffix || labels.size == 1 -> "*.$ascii"
        else -> ascii
    }
}

private fun validDomainLabels(ascii: String, labels: List<String>, mode: DomainMatch): Boolean {
    if (ascii.length !in 1..253 || labels.last().all(Char::isDigit)) return false
    return (mode != DomainMatch.EXACT || labels.size >= 2) && labels.all(::validSiteLabel)
}

private fun normalizeSiteRange(first: ByteArray?, last: ByteArray?): String? {
    if (first == null || last == null || first.size != last.size) return null
    if (BigInteger(1, first) > BigInteger(1, last)) return null
    return "range:${siteIpText(first)}-${siteIpText(last)}"
}

private fun siteUrlHost(mask: String): String? {
    val address = when {
        mask.startsWith("//") -> "https:$mask"
        mask.contains("://") -> mask
        else -> "https://$mask"
    }
    val url = URL(address)
    url.toURI()
    if (url.protocol !in setOf("http", "https") || url.userInfo != null) return null
    if (url.port != -1 && url.port !in 1..65_535) return null
    if (url.authority.endsWith(':') || url.host.isEmpty()) return null
    return url.host.removeSurrounding("[", "]")
}

private fun validSiteLabel(label: String): Boolean {
    if (label.length !in 1..63 || !label.first().isLetterOrDigit() || !label.last().isLetterOrDigit()) return false
    return label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
}

private fun normalizeSiteCidr(raw: String): String? {
    val parts = raw.split('/')
    if (parts.size != 2) return null
    val prefix = parts[1].toIntOrNull() ?: return null
    val bytes = siteIpLiteral(parts[0]) ?: return null
    return canonicalCidr(bytes, prefix)
}

private fun canonicalCidr(bytes: ByteArray, prefix: Int): String? {
    val bits = bytes.size * 8
    if (prefix !in 0..bits) return null
    val network = BigInteger(1, bytes).shiftRight(bits - prefix).shiftLeft(bits - prefix)
    return "${siteIpText(network, bytes.size)}/$prefix"
}

private fun siteIpLiteral(value: String): ByteArray? = when {
    ':' in value && value.all { it in "0123456789abcdefABCDEF:." } ->
        (runCatching { InetAddress.getByName(value) }.getOrNull() as? Inet6Address)?.address
    siteIpv4(value) -> value.split('.').map { it.toInt().toByte() }.toByteArray()
    else -> null
}

private fun siteIpText(bytes: ByteArray): String = InetAddress.getByAddress(bytes).hostAddress!!

private fun siteIpText(value: BigInteger, size: Int): String {
    val raw = value.toByteArray()
    val bytes = ByteArray(size)
    val count = minOf(raw.size, size)
    raw.copyInto(bytes, size - count, raw.size - count)
    return siteIpText(bytes)
}

internal fun siteAddressRangeCidrs(mask: String): List<String> {
    require(mask.startsWith("range:"))
    val ends = mask.removePrefix("range:").split('-')
    require(ends.size == 2)
    val first = requireNotNull(siteIpLiteral(ends[0]))
    val last = requireNotNull(siteIpLiteral(ends[1]))
    require(first.size == last.size)
    var start = BigInteger(1, first)
    val end = BigInteger(1, last)
    require(start <= end)
    val bits = first.size * 8
    return buildList {
        while (start <= end) {
            val aligned = if (start.signum() == 0) bits else start.lowestSetBit
            val remaining = end.subtract(start).add(BigInteger.ONE).bitLength() - 1
            val hostBits = minOf(aligned, remaining)
            add("${siteIpText(start, first.size)}/${bits - hostBits}")
            start = start.add(BigInteger.ONE.shiftLeft(hostBits))
        }
    }
}

private fun siteIpv4(value: String): Boolean = value.split('.').let { parts ->
    parts.size == 4 && parts.all { part ->
        part.isNotEmpty() && part.all { it in '0'..'9' } &&
            (part.length == 1 || !part.startsWith('0')) && part.toIntOrNull() in 0..255
    }
}
