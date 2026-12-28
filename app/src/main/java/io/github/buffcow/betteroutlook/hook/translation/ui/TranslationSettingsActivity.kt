package io.github.buffcow.betteroutlook.hook.translation.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.hook.settings.BaseSettingsActivity
import io.github.buffcow.betteroutlook.hook.settings.SettingsPages
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.AzureTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.DeepLTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.GoogleTranslateEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.OpenAICompatibleEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient

/**
 * Edits immediate translation preferences and lists the available engine pages.
 * Returning from an editor refreshes default and configuration labels without losing scroll.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:32</p>
 */
internal class TranslationSettingsActivity(
    proxy: ActivityProxyHook,
    pages: SettingsPages,
) : BaseSettingsActivity(proxy, pages, R.string.settings_translation) {
    private var clearing = false
    private var hasCache = false
    private var cacheCheck: TranslationClient.Task? = null
    private val actions by lazy {
        TranslationSettingsActions(this, settings, strings, pages.refreshTranslation) {
            clearing = it
            list.refresh()
        }
    }
    private var picker: LanguagePicker? = null

    override fun buildPage(state: Bundle?) {
        val language = LanguagePicker(this, strings, allowAutomatic = true)
        picker = language
        list.toggle(
            "local_language", R.string.translation_enable, checked = settings::translationEnabled,
            enabled = { !clearing }, change = actions::enable,
        )
        val options = list.sublist()
        with(options) {
            dropdown("globe", R.string.translation_target, { language.label(settings.translationTarget) }) { anchor ->
                language.show(settings.translationTarget, anchor, Gravity.END) {
                    actions.target(it)
                    refresh()
                }
            }
            section(R.string.settings_engines)
            TranslationProvider.entries.forEach { provider ->
                val icon = when (provider) {
                    GoogleTranslateEngine -> "globe"
                    OpenAICompatibleEngine -> "chat_sparkle"
                    AzureTranslatorEngine -> "cloud"
                    DeepLTranslatorEngine -> "local_language"
                    else -> "book_globe"
                }
                radioNavigate(
                    icon, provider.title,
                    summary = { engineStatus(provider) },
                    summaryColor = { engineStatusColor(provider) },
                    selected = { settings.translationProvider == provider },
                    canSelect = { settings.translationEngine(provider) != null },
                    onSelect = { actions.selectProvider(provider) },
                ) {
                    open(SettingsPages.engine(provider))
                }
            }
            section(R.string.settings_display)
            toggle(
                "globe_search", R.string.translation_detect_language, R.string.translation_detect_language_summary,
                settings::detectMessageLanguage, change = actions::detect,
            )
            toggle(
                "eye_off", R.string.translation_hide_same_language, R.string.translation_hide_same_language_summary,
                settings::hideSameLanguageBar, settings::detectMessageLanguage, actions::hideSameLanguage,
            )
            toggle(
                "flash", R.string.translation_show_bar_early, R.string.translation_show_bar_early_summary,
                settings::showTranslationBarEarly, change = actions::showEarly,
            )
            toggle(
                "book", R.string.translation_default_bilingual, checked = settings::bilingual,
                change = actions::bilingual,
            )
            section(R.string.settings_storage)
            toggle(
                "archive", R.string.translation_cache, R.string.translation_cache_summary,
                settings::cacheTranslations, { !clearing }, actions::cache,
            )
            val clear = action("delete", R.string.translation_clear_cache) {
                if (hasCache && !clearing) {
                    actions.clearCache { cleared ->
                        if (cleared) {
                            hasCache = false
                            list.refresh()
                        } else {
                            refreshCacheState()
                        }
                    }
                }
            }
            bind {
                clear.apply {
                    isEnabled = !clearing && hasCache
                    alpha = if (isEnabled) 1f else 0.45f
                }
            }
        }
        list.endCard()
        list.addView(options)
        list.bind {
            options.apply {
                visibility = if (settings.translationEnabled) View.VISIBLE else View.GONE
                if (visibility == View.VISIBLE) refresh()
            }
        }
        refreshCacheState()
    }

    override fun onPageResume() {
        refreshCacheState()
    }

    private fun refreshCacheState() {
        cacheCheck?.cancel()
        val appContext = applicationContext
        cacheCheck = settings.translationClient.submit({ TranslationCache.hasEntries(appContext) }) checked@{ result ->
            cacheCheck = null
            if (isDestroyed || isFinishing) return@checked
            val available = result.getOrDefault(false)
            if (hasCache != available) {
                hasCache = available
                list.refresh()
            }
        }
    }

    private fun engineStatus(provider: TranslationProvider<*>): String {
        val engine = settings.translationEngine(provider)
        return strings[when {
            engine == null -> R.string.settings_not_configured
            engine is GoogleTranslateEngine && engine.address != null -> R.string.settings_custom_server
            provider is TranslationProvider.Keyless<*> -> R.string.settings_no_key
            else -> R.string.settings_configured
        }]
    }

    private fun engineStatusColor(provider: TranslationProvider<*>): Int {
        val configured = settings.translationEngine(provider) != null
        val selected = settings.translationProvider == provider
        return if (selected && !configured) list.palette.danger else list.palette.secondary
    }

    override fun disposePage() {
        cacheCheck?.cancel()
        cacheCheck = null
        actions.cancel()
        picker?.dispose()
    }
}
