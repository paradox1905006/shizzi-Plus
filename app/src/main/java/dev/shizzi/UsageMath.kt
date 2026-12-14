package dev.shizzi

import java.util.Locale

/** Shizzi+: counters as the Wi-Fi layer reports them for one association. */
data class RawCounters(val rx: Long, val tx: Long, val connectedSeconds: Long)

/** Bytes to add to a device's usage: [rx] is its upload, [tx] its download. */
data class UsageDelta(val rx: Long, val tx: Long)

/**
 * The counters restart whenever a device re-associates, so a value below the
 * last one (or a shorter connected time) means a new association whose whole
 * count is new. With no earlier reading, the whole count is new too.
 */
fun usageDelta(previous: RawCounters?, current: RawCounters): UsageDelta {
    if (previous == null) return UsageDelta(current.rx, current.tx)

    val isNewAssociation = current.rx < previous.rx ||
        current.tx < previous.tx ||
        current.connectedSeconds < previous.connectedSeconds
    return if (isNewAssociation) {
        UsageDelta(current.rx, current.tx)
    } else {
        UsageDelta(current.rx - previous.rx, current.tx - previous.tx)
    }
}

/** A limit of zero or less means no limit. */
fun isLimitReached(limitBytes: Long, usedBytes: Long): Boolean = limitBytes > 0 && usedBytes >= limitBytes

private val SIZE_PATTERN = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*([a-zA-Z]*)\s*$""")

/**
 * Reads "500", "500 MB", "1.5gb" or "750 kb" as bytes, decimal like Android's
 * own data usage (1 MB = 1,000,000 bytes). Blank, "off" and "0" mean no limit
 * and give 0; anything else unreadable gives null. A bare number is MB.
 */
fun parseSize(text: String): Long? {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.equals("off", ignoreCase = true) || trimmed.equals("none", ignoreCase = true)) {
        return 0L
    }

    val match = SIZE_PATTERN.matchEntire(trimmed) ?: return null
    val number = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
    val unit = match.groupValues[2].lowercase(Locale.ROOT)

    val multiplier = when (unit) {
        "", "m", "mb" -> 1_000_000.0
        "k", "kb" -> 1_000.0
        "g", "gb" -> 1_000_000_000.0
        "t", "tb" -> 1_000_000_000_000.0
        "b" -> 1.0
        else -> return null
    }
    return (number * multiplier).toLong()
}

/** Lower-case MAC with colons, or null when [text] is not six hex pairs. */
fun normalizeMac(text: String): String? {
    val cleaned = text.trim().lowercase(Locale.ROOT).replace('-', ':')
    return cleaned.takeIf { candidate -> MAC_PATTERN.matches(candidate) }
}

private val MAC_PATTERN = Regex("""^([0-9a-f]{2}:){5}[0-9a-f]{2}$""")
