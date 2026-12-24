package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure

/**
 * Translates ordered message segments using one immutable provider configuration.
 * Decrypted credentials and intermediate results live only for the duration of a worker request.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:46</p>
 */
internal abstract class TranslationEngine(
    val provider: TranslationProvider<*>,
    private val maxSegments: Int = Int.MAX_VALUE,
    private val maxCharacters: Int = Int.MAX_VALUE,
) {
    init {
        require(maxSegments > 0 && maxCharacters > 0) { "Translation batch limits must be positive" }
    }

    /** Stages provider-specific settings without changing other providers or committing the editor. */
    open fun writeTo(editor: SharedPreferences.Editor) = Unit

    /**
     * Returns the configuration fields included in the cache digest alongside the provider ID
     * and resolved [target]. Include the effective endpoint or prompt. Never supply plaintext keys.
     */
    abstract fun cacheParameters(target: TranslationLanguage): List<String>

    /**
     * Processes [texts] in order on the worker that owns [task], using the same resolved
     * [target] for every batch. A single long segment stays intact so every returned item
     * still corresponds to exactly one original node.
     * No partial result is published if a batch fails, is cancelled or exceeds the output limit.
     */
    fun translate(task: TranslationClient.Task, texts: List<String>, target: TranslationLanguage): List<String> {
        task.ensureActive()
        val headers = requestHeaders()
        val translated = ArrayList<String>(texts.size)
        var outputSize = 0
        while (translated.size < texts.size) {
            task.ensureActive()
            val start = translated.size
            var end = start
            var length = 0
            while (end < texts.size && end - start < maxSegments) {
                val next = texts[end].length
                if (end > start && length + next > maxCharacters) break
                length += next
                end++
            }
            val result = translateBatch(task, headers, texts.subList(start, end), start, target)
            if (result.size != end - start) throw TranslationFailure.invalid()
            for (value in result) {
                task.ensureActive()
                outputSize = checkedOutputSize(outputSize, value)
                translated.add(value)
            }
        }
        return translated
    }

    /** Builds authentication headers once per translation. The default sends no credentials. */
    protected open fun requestHeaders(): Map<String, String> = emptyMap()

    /**
     * Translates one batch using [task] for cancellable I/O. [offset] is the first segment's
     * index in the full message. Implementations must return the translations in input order.
     */
    protected abstract fun translateBatch(
        task: TranslationClient.Task,
        headers: Map<String, String>,
        texts: List<String>,
        offset: Int,
        target: TranslationLanguage,
    ): List<String>

    companion object {
        private const val MAX_OUTPUT_CHARS = 160_000

        /** Applies the same per-segment and total output limits to fresh and cached results. */
        fun checkedOutputSize(previous: Int, text: String): Int {
            if (text.isBlank() || text.length > MAX_OUTPUT_CHARS - previous) throw TranslationFailure.invalid()
            return previous + text.length
        }
    }
}
