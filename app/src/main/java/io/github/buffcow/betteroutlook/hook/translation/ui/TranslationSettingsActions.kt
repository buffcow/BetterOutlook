package io.github.buffcow.betteroutlook.hook.translation.ui

import android.app.Activity
import android.view.View
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings.TranslationChange
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.ui.form.EngineForm
import io.github.buffcow.betteroutlook.resource.ModuleResources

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
        refresh(TranslationChange.REBIND)
    }

    fun target(value: TranslationLanguage?) {
        settings.translationTarget = value
        refresh(TranslationChange.REBIND)
    }

    fun detect(value: Boolean) {
        settings.detectMessageLanguage = value
        if (settings.hideSameLanguageBar) refresh(TranslationChange.REBIND)
    }

    fun hideSameLanguage(value: Boolean) {
        settings.hideSameLanguageBar = value
        refresh(TranslationChange.REBIND)
    }

    fun showEarly(value: Boolean) {
        settings.showTranslationBarEarly = value
        refresh(TranslationChange.BAR_TIMING)
    }

    fun bilingual(value: Boolean) {
        settings.bilingual = value
        refresh(TranslationChange.DISPLAY_MODE)
    }

    fun cache(value: Boolean) {
        settings.cacheTranslations = value
        if (!value) TranslationCache.invalidatePending()
    }

    fun clearCache(status: TranslationStatusView) {
        val context = owner.applicationContext
        runTask(R.string.translation_clearing_cache, status, {
            runCatching { TranslationCache.clear(context) }.isSuccess
        }) { cleared ->
            if (cleared) status.success(strings[R.string.translation_cache_cleared])
            else status.failure(strings[R.string.translation_cache_clear_failed])
        }
    }

    fun clear(form: EngineForm<*>, status: TranslationStatusView) {
        if (task != null) return
        settings.clearTranslation(form.provider)
        form.onCleared()
        refresh(TranslationChange.REBIND)
        status.success(strings[R.string.translation_clear_success])
    }

    fun submit(
        provider: TranslationProvider<*>,
        form: EngineForm<*>?,
        testOnly: Boolean,
        status: TranslationStatusView,
        onSaved: () -> Unit,
    ) {
        if (task != null || !settings.translationEnabled) return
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
                status.success(strings[R.string.translation_test_success])
            } else {
                settings.saveTranslationEngine(engine)
                form?.onSaved()
                refresh(TranslationChange.REBIND)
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

    fun cancel() {
        task?.cancel()
        task = null
    }
}
