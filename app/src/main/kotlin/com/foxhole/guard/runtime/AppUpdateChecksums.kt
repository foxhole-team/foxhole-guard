package com.foxhole.guard.runtime

internal fun appUpdateChecksumMatches(checksums: String, apkName: String, expectedDigest: String): Boolean {
    if (!validUpdateDigest(expectedDigest)) return false
    var matches = 0
    checksums.lineSequence().forEach { line ->
        if (line.isBlank()) return@forEach
        if (line.length < 67 || line[64] != ' ' || line[65] !in " *") return false
        val digest = line.take(64)
        if (!validUpdateDigest(digest)) return false
        if (line.substring(66) == apkName) {
            matches++
            if (!digest.equals(expectedDigest, ignoreCase = true)) return false
        }
    }
    return matches == 1
}

private fun validUpdateDigest(value: String): Boolean = value.length == 64 && value.all {
    it in "0123456789abcdefABCDEF"
}
