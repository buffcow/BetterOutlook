package io.github.buffcow.betteroutlook.hook.translation.ui

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings.TranslationChange
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.OpenAICompatibleEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.ui.form.EngineForm
import io.github.buffcow.betteroutlook.resource.ModuleResources
import java.util.Locale

/**
 * Shares immediate settings changes, cache cleanup and engine submissions between the
 * native pages and the compatibility dialog. Each editor owns and cancels only its own task.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:31</p>
 */
internal class TranslationSettingsActions(
    private val owner: Activity,
    private val settings: FeatureSettings,
    private val strings: ModuleResources,
    private val refresh: (TranslationChange) -> Unit,
    private val setBusy: (Boolean) -> Unit,
) {
    private var task: TranslationClient.Task? = null

    fun enable(value: Boolean) {
        settings.translationEnabled = value
        refresh(TranslationChange.Rebind)
    }

    fun target(value: TranslationLanguage?) {
        settings.translationTarget = value
        refresh(TranslationChange.Rebind)
    }

    fun detect(value: Boolean) {
        settings.detectMessageLanguage = value
        if (settings.hideSameLanguageBar) refresh(TranslationChange.Rebind)
    }

    fun hideSameLanguage(value: Boolean) {
        settings.hideSameLanguageBar = value
        refresh(TranslationChange.Rebind)
    }

    fun showEarly(value: Boolean) {
        settings.showTranslationBarEarly = value
        refresh(TranslationChange.BarTiming)
    }

    fun bilingual(value: Boolean) {
        settings.bilingual = value
        refresh(TranslationChange.DisplayMode)
    }

    fun cache(value: Boolean) {
        settings.cacheTranslations = value
        if (!value) TranslationCache.invalidatePending()
    }

    fun selectProvider(provider: TranslationProvider<*>) {
        if (settings.translationProvider == provider) return
        settings.translationProvider = provider
        refresh(TranslationChange.Rebind)
    }

    private fun clearCacheFiles(context: Context) = runCatching { TranslationCache.clear(context) }.isSuccess

    fun clearCache(status: TranslationStatusView) {
        val context = owner.applicationContext
        runTask(R.string.translation_clearing_cache, status, {
            clearCacheFiles(context)
        }) { cleared ->
            if (cleared) status.success(strings[R.string.translation_cache_cleared])
            else status.failure(strings[R.string.translation_cache_clear_failed])
        }
    }

    fun clearCache(onResult: (Boolean) -> Unit) {
        if (task != null) return
        val context = owner.applicationContext
        setBusy(true)
        task = settings.translationClient.submit({
            clearCacheFiles(context)
        }) completed@{ result ->
            task = null
            if (owner.run { isDestroyed || isFinishing }) return@completed
            setBusy(false)
            val cleared = result.getOrDefault(false)
            val message = if (cleared) R.string.translation_cache_cleared else R.string.translation_cache_clear_failed
            Toast.makeText(owner, strings[message], Toast.LENGTH_SHORT).show()
            onResult(cleared)
        }
    }

    fun clear(form: EngineForm<*>, status: TranslationStatusView) {
        if (task != null) return
        settings.clearTranslation(form.provider)
        form.onCleared()
        refresh(TranslationChange.Engine(form.provider))
        status.success(strings[R.string.translation_clear_success])
    }

    fun submit(
        provider: TranslationProvider<*>,
        form: EngineForm<*>?,
        testOnly: Boolean,
        status: TranslationStatusView,
        onSaved: () -> Unit,
        selectAsDefault: Boolean = false,
    ) {
        if (task != null || !settings.translationEnabled || form?.canSubmit == false) return
        val resolved = settings.translationTarget ?: TranslationLanguage.automatic(owner)
        val buildEngine = form?.snapshot()
        form?.cancelPending()
        val progress = if (testOnly) R.string.translation_testing else R.string.translation_saving
        runTask(progress, status, {
            val engine = buildEngine?.invoke() ?: checkNotNull(settings.translationEngine(provider))
            if (testOnly) {
                val sample = if (resolved == TranslationLanguage.ENGLISH) "Bonjour !" else "Hello, how are you?"
                engine.translate(this, listOf(sample), resolved)
            }
            engine
        }) { engine ->
            if (testOnly) {
                val aiDuration = (engine as? OpenAICompatibleEngine)?.lastDurationMillis
                if (engine is OpenAICompatibleEngine && aiDuration != null) {
                    val streamLabel = when (engine.streamingSupported) {
                        true -> R.string.translation_stream_supported
                        false -> R.string.translation_stream_unsupported
                        null -> R.string.translation_stream_disabled
                    }
                    val message = strings.getString(
                        R.string.translation_test_ai_success, formatDuration(aiDuration), strings[streamLabel],
                    )
                    status.success(message)
                } else {
                    status.success(strings[R.string.translation_test_success])
                }
            } else {
                val change = settings.saveTranslationEngine(engine, selectAsDefault)
                form?.onSaved()
                change?.let(refresh)
                onSaved()
                status.success(strings[R.string.translation_save_success])
            }
        }
    }

    private fun <T> runTask(
        @StringRes progress: Int,
        feedback: TranslationStatusView,
        work: TranslationClient.Task.() -> T,
        onSuccess: (T) -> Unit,
    ) {
        if (task != null) return
        setBusy(true)
        feedback.visibility = View.VISIBLE
        feedback.info(strings[progress])
        task = settings.translationClient.submit(work) completed@{ result ->
            task = null
            if (owner.run { isDestroyed || isFinishing }) return@completed
            setBusy(false)
            result.fold(
                onSuccess = onSuccess,
                onFailure = { feedback.failure(TranslationClient.failure(it).description(strings)) },
            )
        }
    }

    private fun formatDuration(millis: Long): String =
        if (millis < 1000L) "$millis ms" else String.format(Locale.US, "%.2f s", millis / 1000.0)

    fun cancel() {
        task?.cancel()
        task = null
    }
}
