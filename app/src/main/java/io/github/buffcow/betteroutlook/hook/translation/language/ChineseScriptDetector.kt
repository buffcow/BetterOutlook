package io.github.buffcow.betteroutlook.hook.translation.language

import android.icu.text.Transliterator
import androidx.annotation.WorkerThread

/**
 * Estimates the Chinese script of a message sample by comparing both ICU conversions.
 * Returns no match for mixed or indistinguishable text. The original and converted text stay on the worker.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 18:38</p>
 */
internal object ChineseScriptDetector {
    private val converters by lazy {
        val toTraditional = converter("Hans-Hant", "Simplified-Traditional") ?: return@lazy null
        val toSimplified = converter("Hant-Hans", "Traditional-Simplified") ?: return@lazy null
        Pair(toTraditional, toSimplified)
    }

    private fun converter(vararg ids: String): Transliterator? = ids.firstNotNullOfOrNull { id ->
        try {
            Transliterator.getInstance(id)
        } catch (_: IllegalArgumentException) {
            // Some system ICU builds expose only one spelling of a transform ID.
            null
        }
    }

    // Different messages can be sampled concurrently. Reuse the two converters on one worker at a time.
    @WorkerThread
    @Synchronized
    fun detect(sample: String): TranslationLanguage? {
        val (toTraditional, toSimplified) = converters ?: return null
        return compare(sample, toTraditional.transliterate(sample), toSimplified.transliterate(sample))
    }

    private fun compare(sample: String, traditional: String, simplified: String): TranslationLanguage? {
        val original = sample.codePoints().toArray()
        val hant = traditional.codePoints().toArray()
        val hans = simplified.codePoints().toArray()
        // An expansion or contraction would misalign every subsequent comparison.
        if (original.size != hant.size || original.size != hans.size) return null

        var simplifiedCount = 0
        var traditionalCount = 0
        for ((index, code) in original.withIndex()) {
            if (hant[index] == hans[index] || Character.UnicodeScript.of(code) != Character.UnicodeScript.HAN) continue
            // Count only characters that change in exactly one direction.
            when (code) {
                hans[index] -> simplifiedCount++
                hant[index] -> traditionalCount++
            }
        }
        // Require at least 80% of the distinguishing characters to agree.
        return when {
            simplifiedCount + traditionalCount == 0 -> null
            simplifiedCount >= 4 * traditionalCount -> TranslationLanguage.SIMPLIFIED_CHINESE
            traditionalCount >= 4 * simplifiedCount -> TranslationLanguage.TRADITIONAL_CHINESE
            else -> null
        }
    }
}
