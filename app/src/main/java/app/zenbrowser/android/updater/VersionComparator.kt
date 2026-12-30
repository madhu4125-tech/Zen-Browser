package app.zenbrowser.android.updater

/**
 * Compares semver-like release tags (e.g. "v1.2.0" vs "1.1.9-debug").
 */
object VersionComparator {
    fun parseParts(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').map { segment ->
            segment.toIntOrNull() ?: 0
        }
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val a = parseParts(candidate)
        val b = parseParts(current)
        if (a.isEmpty()) return false
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }
}
