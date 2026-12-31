package io.github.buffcow.betteroutlook.hook.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.outlookApplication

/**
 * Stores feature switches in a private preferences file shared by Outlook's accounts.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 17:38</p>
 */
internal class FeatureSettings(loader: ClassLoader) {
    // AttachContextStep publishes the application before the inbox runs. Resolve it lazily
    // so this also works after a hot reload, when startup callbacks are not replayed.
    // Let exceptions escape the lazy initializer so only a successful lookup is cached.
    private val applicationStore by lazy { open(loader.outlookApplication()) }

    @Volatile
    private var reportedUnavailable = false

    @Volatile
    private var activityStore: SharedPreferences? = null

    private val store: SharedPreferences?
        get() = activityStore ?: runCatching { applicationStore }.onFailure {
            if (!reportedUnavailable) {
                reportedUnavailable = true
                logError("Unable to load BetterOutlook settings, will retry", it)
            }
        }.getOrNull()

    // A real host context also works if an Outlook update moves the boot-time accessor.
    fun attach(context: Context) {
        if (activityStore == null) activityStore = open(context.applicationContext)
    }

    private fun open(context: Context): SharedPreferences {
        return context.getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE)
    }

    var blockAds: Boolean
        get() = store?.getBoolean(BLOCK_ADS, true) ?: true
        set(value) = checkNotNull(store).edit().putBoolean(BLOCK_ADS, value).apply()

    var markAllRead: Boolean
        get() = store?.getBoolean(MARK_ALL_READ, true) ?: true
        set(value) = checkNotNull(store).edit().putBoolean(MARK_ALL_READ, value).apply()

    var spamUnreadOnly: Boolean
        get() = store?.getBoolean(SPAM_UNREAD_ONLY, true) ?: true
        set(value) = checkNotNull(store).edit().putBoolean(SPAM_UNREAD_ONLY, value).apply()

    var preferMarkRead: Boolean
        get() = store?.getBoolean(PREFER_MARK_READ, true) ?: true
        set(value) = checkNotNull(store).edit().putBoolean(PREFER_MARK_READ, value).apply()

    var fixMessageScrolling: Boolean
        get() = store?.getBoolean(FIX_MESSAGE_SCROLLING, false) ?: false
        set(value) = checkNotNull(store).edit().putBoolean(FIX_MESSAGE_SCROLLING, value).apply()

    var dismissMiPush: Boolean
        get() = store?.getBoolean(DISMISS_MI_PUSH, false) ?: false
        set(value) = putBoolean(DISMISS_MI_PUSH, value)

    val translationClient = TranslationClient()

    var translationProvider: TranslationProvider<*>
        get() = TranslationProvider.selected(store?.getString(TRANSLATION_ENGINE, null))
        set(value) = checkNotNull(store).edit().putString(TRANSLATION_ENGINE, value.id).apply()

    sealed class TranslationChange {
        object Rebind : TranslationChange()
        object DisplayMode : TranslationChange()
        object BarTiming : TranslationChange()
        class Engine(val provider: TranslationProvider<*>) : TranslationChange()
    }

    // An absent preference follows the host locale, even after the user changes Outlook's language.
    var translationTarget: TranslationLanguage?
        get() = TranslationLanguage.fromTag(store?.getString(TRANSLATION_TARGET, null))
        set(value) = checkNotNull(store).edit().putString(TRANSLATION_TARGET, value?.tag).apply()

    var detectMessageLanguage: Boolean
        get() = store?.getBoolean(DETECT_MESSAGE_LANGUAGE, false) ?: false
        set(value) = putBoolean(DETECT_MESSAGE_LANGUAGE, value)

    var hideSameLanguageBar: Boolean
        get() = store?.getBoolean(HIDE_SAME_LANGUAGE_BAR, false) ?: false
        set(value) = putBoolean(HIDE_SAME_LANGUAGE_BAR, value)

    var bilingual: Boolean
        get() = store?.getBoolean(BILINGUAL, false) ?: false
        set(value) = putBoolean(BILINGUAL, value)

    var showTranslationBarEarly: Boolean
        get() = store?.getBoolean(SHOW_TRANSLATION_BAR_EARLY, false) ?: false
        set(value) = putBoolean(SHOW_TRANSLATION_BAR_EARLY, value)

    var cacheTranslations: Boolean
        get() = store?.getBoolean(CACHE_TRANSLATIONS, true) ?: true
        set(value) = putBoolean(CACHE_TRANSLATIONS, value)

    private fun putBoolean(key: String, value: Boolean) {
        checkNotNull(store).edit().putBoolean(key, value).apply()
    }

    fun translationEngine() = translationEngine(translationProvider)

    fun <T : TranslationEngine> translationEngine(provider: TranslationProvider<T>): T? =
        store?.let(provider::load)

    fun saveTranslationEngine(engine: TranslationEngine, selectAsDefault: Boolean = false): TranslationChange? {
        val provider = engine.provider
        val change = when {
            selectAsDefault && translationProvider != provider -> TranslationChange.Rebind
            !engine.sameConfiguration(translationEngine(provider)) -> TranslationChange.Engine(provider)
            else -> return null
        }
        with(checkNotNull(store).edit()) {
            if (selectAsDefault) putString(TRANSLATION_ENGINE, provider.id)
            engine.writeTo(this)
            apply()
        }
        return change
    }

    fun clearTranslation(provider: TranslationProvider<*>) {
        with(checkNotNull(store).edit()) {
            provider.clear(this)
            // Do not silently route subsequent mail to the other saved service.
            apply()
        }
    }

    var translationEnabled: Boolean
        get() = store?.getBoolean(TRANSLATION_PREVIEW, true) ?: true
        set(value) = putBoolean(TRANSLATION_PREVIEW, value)

    private companion object {
        const val DETECT_MESSAGE_LANGUAGE = "detect_message_language"
        const val HIDE_SAME_LANGUAGE_BAR = "hide_same_language_bar"
        const val BILINGUAL = "translation_bilingual"
        const val SHOW_TRANSLATION_BAR_EARLY = "show_translation_bar_early"
        const val CACHE_TRANSLATIONS = "cache_translations"
        const val TRANSLATION_ENGINE = "translation_engine"
        const val TRANSLATION_TARGET = "translation_target"
        const val TRANSLATION_PREVIEW = "translation_preview"
        const val BLOCK_ADS = "block_inbox_ads"
        const val MARK_ALL_READ = "mark_all_read"
        const val SPAM_UNREAD_ONLY = "spam_unread_only"
        const val PREFER_MARK_READ = "prefer_mark_read"
        const val FIX_MESSAGE_SCROLLING = "fix_message_scrolling"
        const val DISMISS_MI_PUSH = "dismiss_mi_push"
    }
}
