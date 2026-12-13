package kr.ai.cw.music.data

/**
 * Local text matching for search and list filtering (spec section 7
 * / UI-10): case, spacing and punctuation are ignored, and Korean
 * initial-consonant (초성) queries match syllable initials. The
 * server `search3` cannot do 초성 matching, so the UI merges
 * server results with locally filtered candidates.
 */

private val HANGUL_INITIALS: List<Char> = listOf(
    'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ',
    'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ',
)

/** Initial consonant of one Hangul syllable, or null. */
fun hangulInitial(c: Char): Char? {
    if (c.code !in 0xAC00..0xD7A3) return null
    return HANGUL_INITIALS[(c.code - 0xAC00) / (21 * 28)]
}

/** True when [c] is a standalone Hangul initial (ㄱ..ㅎ). */
fun isHangulInitial(c: Char): Boolean = c in HANGUL_INITIALS

/**
 * Normalized form for matching: lowercased, with whitespace and
 * punctuation removed (spec section 7).
 */
fun normalizeSearchText(value: String): String =
    value.lowercase().filter { it.isLetterOrDigit() }

/** 초성 sequence of [value] (non-Hangul characters are dropped). */
fun hangulInitialsOf(value: String): String =
    value.mapNotNull { hangulInitial(it) }.joinToString("")

/**
 * True when [query] matches [candidate] under spec section 7
 * rules. A query made only of initials matches the candidate's
 * initial sequence; a mixed query (syllables + trailing initial,
 * e.g. "사랑ㅎ") matches the normalized text or the initial
 * sequence of the part after the last full syllable.
 */
fun matchesSearchQuery(query: String, candidate: String): Boolean {
    val q = normalizeSearchText(query)
    if (q.isEmpty()) return true
    val text = normalizeSearchText(candidate)
    if (text.contains(q)) return true
    val initials = hangulInitialsOf(candidate)
    if (q.all { isHangulInitial(it) }) {
        return initials.contains(q)
    }
    // Mixed: full syllables followed by initials, e.g. 사랑ㅎ.
    val splitAt = q.indexOfFirst { isHangulInitial(it) }
    if (splitAt > 0 && q.substring(splitAt).all { isHangulInitial(it) }) {
        val head = q.substring(0, splitAt)
        val tailInitials = q.substring(splitAt)
        // The candidate must contain the head, and the syllables
        // right after it must start with the tail initials.
        var from = 0
        while (true) {
            val at = text.indexOf(head, from)
            if (at < 0) return false
            val after = text.substring(at + head.length)
            val afterInitials = hangulInitialsOf(
                after.take(tailInitials.length),
            )
            if (afterInitials == tailInitials) return true
            from = at + 1
        }
    }
    return false
}

/** True when the query needs local filtering (초성 involved). */
fun queryNeedsLocalFilter(query: String): Boolean =
    normalizeSearchText(query).any { isHangulInitial(it) }

/**
 * Jump-bar label for a title (spec section 7 초성·알파벳 이동):
 * the Hangul initial, the uppercased first letter, or "#" for
 * digits/symbols.
 */
fun jumpLabelFor(title: String): String {
    val first = title.trim().firstOrNull() ?: return "#"
    hangulInitial(first)?.let { return it.toString() }
    if (first.isLetter()) return first.uppercaseChar().toString()
    return "#"
}

/** Sort key that groups Hangul by initial, then Latin, then rest. */
fun titleSortKey(title: String): String {
    val trimmed = title.trim()
    val first = trimmed.firstOrNull() ?: return ""
    val group = when {
        hangulInitial(first) != null -> "0"
        first.isLetter() -> "1"
        else -> "2"
    }
    return group + normalizeSearchText(trimmed)
}
