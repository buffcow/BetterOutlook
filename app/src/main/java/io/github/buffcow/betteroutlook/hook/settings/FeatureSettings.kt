package io.github.buffcow.betteroutlook.hook.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.logError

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
    private val application by lazy {
        runCatching {
            loader.loadClass("com.microsoft.office.outlook.perfkv.PerfKV")
                .findMethod("getApplication").invokeUnwrapped(null) as Context
        }.onFailure { logError("Unable to resolve Outlook application", it) }.getOrNull()
    }

    fun applicationInfo() = application?.applicationInfo

    private val applicationStore by lazy {
        runCatching {
            application?.let(::open)
        }.onFailure { logError("Unable to load BetterOutlook settings at startup", it) }.getOrNull()
    }

    @Volatile
    private var activityStore: SharedPreferences? = null

    private val store get() = activityStore ?: applicationStore

    // A real host context also works if an Outlook update moves the boot-time accessor.
    fun attach(context: Context) {
        if (activityStore == null) activityStore = open(context.applicationContext)
    }

    private fun open(context: Context): SharedPreferences {
        return context.getSharedPreferences("io.github.buffcow.betteroutlook", Context.MODE_PRIVATE)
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

    val translationClient = TranslationClient()

    val translationProvider get() = TranslationProvider.selected(store?.getString(TRANSLATION_ENGINE, null))

    // An absent preference follows the host locale, even after the user changes Outlook's language.
    val translationTarget get() = TranslationLanguage.fromTag(store?.getString(TRANSLATION_TARGET, null))
    val detectMessageLanguage get() = store?.getBoolean(DETECT_MESSAGE_LANGUAGE, false) ?: false
    val hideSameLanguageBar get() = store?.getBoolean(HIDE_SAME_LANGUAGE_BAR, false) ?: false
    val bilingual get() = store?.getBoolean(BILINGUAL, false) ?: false
    val showTranslationBarEarly get() = store?.getBoolean(SHOW_TRANSLATION_BAR_EARLY, false) ?: false
    val cacheTranslations get() = store?.getBoolean(CACHE_TRANSLATIONS, true) ?: true

    fun translationEngine() = translationEngine(translationProvider)

    fun <T : TranslationEngine> translationEngine(provider: TranslationProvider<T>): T? =
        store?.let(provider::load)

    fun saveTranslation(
        engine: TranslationEngine,
        target: TranslationLanguage?,
        detectMessageLanguage: Boolean,
        hideSameLanguageBar: Boolean,
        bilingual: Boolean,
        showBarEarly: Boolean,
        cacheTranslations: Boolean,
    ) {
        with(checkNotNull(store).edit()) {
            putString(TRANSLATION_ENGINE, engine.provider.id)
            putString(TRANSLATION_TARGET, target?.tag)
            engine.writeTo(this)
            putBoolean(DETECT_MESSAGE_LANGUAGE, detectMessageLanguage)
            putBoolean(HIDE_SAME_LANGUAGE_BAR, hideSameLanguageBar)
            putBoolean(BILINGUAL, bilingual)
            putBoolean(SHOW_TRANSLATION_BAR_EARLY, showBarEarly)
            putBoolean(CACHE_TRANSLATIONS, cacheTranslations)
            putBoolean(TRANSLATION_PREVIEW, true)
            apply()
        }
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
        set(value) = checkNotNull(store).edit().putBoolean(TRANSLATION_PREVIEW, value).apply()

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
    }
}
