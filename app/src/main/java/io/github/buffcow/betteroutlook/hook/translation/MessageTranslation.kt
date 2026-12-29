package io.github.buffcow.betteroutlook.hook.translation

import android.os.Handler
import android.os.SystemClock
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationWork
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import io.github.buffcow.betteroutlook.hook.translation.web.TranslationScript
import org.json.JSONArray

/**
 * Owns a user-requested translation independently of Outlook's recycled message views.
 * The worker publishes snapshots to the main thread even while the message is off-screen.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/29 14:27</p>
 */
internal class MessageTranslation(
    val engine: TranslationEngine,
    val target: TranslationLanguage,
    var bilingual: Boolean,
    var hideWhenCollapsed: Boolean,
    private val cache: TranslationCache?,
    previous: TranslationWork?,
) {
    private class Outcome(
        val work: TranslationWork,
        val values: TranslationScript.Values?,
        val failure: TranslationFailure?,
    )

    private var request: TranslationClient.Task? = null
    var work = previous
        private set
    var sources: String? = null
        private set
    var values: TranslationScript.Values? = null
        private set
    var failed: TranslationFailure? = null
        private set
    var done = 0
        private set
    var total = 0
        private set
    var extracting = true
        private set
    val running get() = extracting || request != null

    fun cancel() {
        extracting = false
        request?.cancel()
        request = null
    }

    fun submit(
        value: String,
        client: TranslationClient,
        main: Handler,
        changed: (MessageTranslation) -> Unit,
    ) {
        if (!extracting) return
        extracting = false
        if (value == "-2") {
            failed = TranslationFailure(R.string.translation_error_too_long)
            changed(this)
            return
        }
        // Only JSON arrays can seed a replacement document. A failed JS evaluation
        // can also return "null", which the worker will report as an invalid response.
        sources = value.takeIf { it.startsWith('[') }
        val previous = work
        request = client.submit({
            ensureActive()
            val paragraphs = JSONArray(value).run {
                List(length()) { index ->
                    getJSONArray(index).run { List(length()) { getString(it) } }
                }
            }
            if (paragraphs.isEmpty()) throw TranslationFailure(R.string.translation_error_empty)
            val plan = previous?.takeIf { it.sources == paragraphs }
                ?: TranslationWork(engine, target, paragraphs).apply {
                    if (previous != null) resume(previous)
                }
            var lastPreview = 0L
            val task = this
            val outcome = runCatching {
                plan.run(task, cache, rollback = { rows ->
                    // Corrections bypass preview throttling.
                    val corrected = TranslationScript.Values(rows)
                    main.post {
                        if (request === task) {
                            values = corrected
                            changed(this@MessageTranslation)
                        }
                    }
                }) { completed, count, snapshot ->
                    val now = SystemClock.uptimeMillis()
                    val preview = snapshot?.takeIf { completed < count && now - lastPreview >= 500L }
                        ?.let { TranslationScript.Values(it) }
                    if (preview != null) lastPreview = now
                    main.post {
                        if (request !== task) return@post
                        done = completed
                        total = count
                        if (preview != null) values = preview
                        changed(this@MessageTranslation)
                    }
                }
            }
            ensureActive()
            val rows = outcome.getOrNull() ?: plan.snapshot()
            val result = if (rows.any { it != null }) TranslationScript.Values(rows) else null
            Outcome(plan, result, outcome.exceptionOrNull()?.let(TranslationClient::failure))
        }) { result ->
            request = null
            val outcome = result.getOrNull()
            work = outcome?.work
            values = outcome?.values
            failed = outcome?.failure ?: result.exceptionOrNull()?.let(TranslationClient::failure)
            changed(this)
        }
    }
}
