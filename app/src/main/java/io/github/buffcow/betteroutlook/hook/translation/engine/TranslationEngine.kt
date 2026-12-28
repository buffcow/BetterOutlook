package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import java.io.IOException
import javax.net.ssl.SSLException

/**
 * Translates ordered message segments using one immutable provider configuration.
 * Decrypted credentials live only for the duration of a worker request. Intermediate results
 * can survive a retry in the active message, independently of the encrypted paragraph cache.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:46</p>
 */
internal abstract class TranslationEngine(
    val provider: TranslationProvider<*>,
    val maxSegments: Int,
    val maxCharacters: Int,
    val concurrency: Int = 1,
) {
    init {
        require(maxSegments > 0 && maxCharacters >= 2 && concurrency > 0) { "Invalid translation batch limits" }
    }

    /** Stages provider-specific settings without changing other providers or committing the editor. */
    open fun writeTo(editor: SharedPreferences.Editor) = Unit

    /** Compares saved settings only. Runtime request statistics and transient throttling are irrelevant. */
    open fun sameConfiguration(other: TranslationEngine?): Boolean = this === other

    /**
     * Returns the configuration fields included in the cache digest alongside the provider ID
     * and resolved [target]. Include the effective endpoint or prompt. Never supply plaintext keys.
     */
    abstract fun cacheParameters(target: TranslationLanguage): List<String>

    /**
     * Processes [texts] in order on the worker that owns [task], using the same resolved
     * [target] for every batch. A single long segment is reassembled so every returned item
     * still corresponds to exactly one original node.
     * No partial result is published if a batch fails, is canceled or exceeds the output limit.
     */
    fun translate(task: TranslationClient.Task, texts: List<String>, target: TranslationLanguage): List<String> =
        TranslationWork(this, target, texts.map { listOf(it) }).run(task, null) { _, _, _ -> }
            .map { requireNotNull(it).single() }

    /** Checks the current configuration using sample text only, without reading or writing the message cache. */
    open fun testConnection(task: TranslationClient.Task, target: TranslationLanguage) {
        val sample = if (target == TranslationLanguage.ENGLISH) "Bonjour !" else "Hello, how are you?"
        translate(task, listOf(sample), target)
    }

    /** Created per worker so a cache hit never needs credentials and a retry never retains them. */
    inner class BatchSender(private val task: TranslationClient.Task, private val target: TranslationLanguage) {
        private val headers by lazy { requestHeaders() }

        @Volatile
        var throttled = false
            private set

        fun send(texts: List<String>, offset: Int, preview: (Int, String) -> Unit): List<String> {
            require(texts.size in 1..maxSegments && texts.sumOf { it.length } <= maxCharacters)
            task.ensureActive()
            val result = try {
                translateBatch(task, headers, texts, offset, target, preview)
            } catch (error: Exception) {
                if (error is TranslationFailure && error.status == 429) throttled = true
                val delay = retryDelay(error) ?: throw error
                task.delayRetry(delay)
                translateBatch(task, headers, texts, offset, target, preview)
            }
            task.ensureActive()
            if (result.size != texts.size) throw TranslationFailure.invalid()
            result.fold(0, ::checkedOutputSize)
            return result
        }

        // One retry only. Do not guess a quota reset time or shorten a long server delay.
        private fun retryDelay(error: Exception): Long? = when (error) {
            is SSLException -> null
            is IOException -> 750L
            is TranslationFailure -> with(error) {
                when (status) {
                    429 -> retryAfterMillis
                    408, 500, 502, 503, 504 -> retryAfterMillis ?: 750L
                    else -> null
                }?.takeIf { it <= 10_000L }
            }

            else -> null
        }
    }

    /** Builds authentication and content headers once per translation. The default sends no credentials. */
    protected open fun requestHeaders(): Map<String, String> = emptyMap()

    /**
     * Translates one batch using [task] for cancellable I/O. [offset] is the first segment's
     * index in this request sequence. Implementations must return the translations in input order.
     * Streaming engines may report complete, provisional strings to [preview] by batch-local index.
     */
    protected abstract fun translateBatch(
        task: TranslationClient.Task,
        headers: Map<String, String>,
        texts: List<String>,
        offset: Int,
        target: TranslationLanguage,
        preview: (Int, String) -> Unit,
    ): List<String>

    companion object {
        private const val MAX_OUTPUT_CHARS = 400_000

        /** Applies the same per-segment and total output limits to fresh and cached results. */
        fun checkedOutputSize(previous: Int, text: String): Int {
            if (text.isBlank() || text.length > MAX_OUTPUT_CHARS - previous) throw TranslationFailure.invalid()
            return previous + text.length
        }
    }
}
