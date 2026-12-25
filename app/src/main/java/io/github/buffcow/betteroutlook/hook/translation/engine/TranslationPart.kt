package io.github.buffcow.betteroutlook.hook.translation.engine

import android.icu.text.BreakIterator
import java.util.Locale

/**
 * Keeps a bounded request fragment and the whitespace that joins it to its neighbor.
 * A provider can reject a smaller payload than advertised, in which case only that fragment
 * is subdivided. Completed children survive a manual retry within the same message.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 14:44</p>
 */
internal class TranslationPart(val text: String, private val separator: String = "") {
    private var children: List<TranslationPart>? = null
    var translation: String? = null

    fun pending(destination: MutableList<TranslationPart>) {
        if (translation != null) return
        val parts = children
        if (parts == null) destination.add(this) else parts.forEach { it.pending(destination) }
    }

    fun subdivide(limit: Int): Boolean {
        if (text.length <= limit) return false
        val parts = mutableListOf<TranslationPart>()
        val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(this@TranslationPart.text) }
        var start = 0
        while (text.length - start > limit) {
            val end = boundary(start, start + limit, boundaries)
            var next = end
            while (next < text.length && text[next].isWhitespace()) next++
            val value = text.substring(start, end).trimEnd()
            if (value.isNotEmpty()) parts.add(TranslationPart(value, text.substring(start + value.length, next)))
            start = next
        }
        if (start < text.length) parts.add(TranslationPart(text.substring(start)))
        children = parts
        return true
    }

    /** Prefer complete paragraphs and sentences, then clauses, words and grapheme boundaries. */
    private fun boundary(start: Int, end: Int, boundaries: BreakIterator): Int {
        var best = end
        var rank = 0
        for (index in end downTo start + 1) {
            val previous = text[index - 1]
            val score = when {
                previous == '\n' && index > start + 1 && text[index - 2] == '\n' -> 5
                previous == '\n' || previous == '\r' -> 4
                previous in "。！？!?" || (previous == '.' && text[index].isWhitespace()) -> 3
                previous in "；，、;," -> 2
                text[index].isWhitespace() -> 1
                else -> 0
            }
            if (score > rank && boundaries.isBoundary(index)) {
                best = index
                rank = score
                if (score == 5) break
            }
        }
        if (rank > 0 || boundaries.isBoundary(best)) return best
        val safe = boundaries.preceding(best)
        if (safe > start) return safe
        // Even a pathological single grapheme must fit, without splitting a surrogate pair.
        return if (text[best - 1].isHighSurrogate() && text[best].isLowSurrogate()) best - 1 else best
    }

    fun ready(): Boolean = translation != null || children?.all { it.ready() } == true

    fun result(): String = (translation ?: requireNotNull(children).joinToString("") { it.result() }) + separator
}
