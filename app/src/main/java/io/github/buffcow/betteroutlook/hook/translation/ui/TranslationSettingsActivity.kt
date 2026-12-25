package io.github.buffcow.betteroutlook.hook.translation.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.hook.settings.BaseSettingsActivity
import io.github.buffcow.betteroutlook.hook.settings.SettingsPages
import io.github.buffcow.betteroutlook.hook.translation.engine.AzureTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.OpenAICompatibleEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.resource.dp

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
            enabled = { !clearing }, change = actions::enable
        )
        val options = list.sublist()
        with(options) {
            navigate("globe", R.string.translation_target, { language.label(settings.translationTarget) }) { anchor ->
                language.show(settings.translationTarget, anchor) {
                    actions.target(it)
                    refresh()
                }
            }
            section(R.string.settings_engines)
            TranslationProvider.entries.forEach { provider ->
                val icon = when (provider) {
                    OpenAICompatibleEngine -> "chat_sparkle"
                    AzureTranslatorEngine -> "cloud"
                    else -> "book_globe"
                }
                navigate(
                    icon, provider.title,
                    summary = { engineStatus(provider) },
                    summaryColor = { engineStatusColor(provider) },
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
            val feedback = TranslationStatusView(context).apply {
                textSize = 13.5f
                visibility = View.GONE
            }
            val clear = action("delete", R.string.translation_clear_cache) { actions.clearCache(feedback) }
            bind {
                clear.apply {
                    isEnabled = !clearing
                    alpha = if (clearing) 0.45f else 1f
                }
            }
            endCard()
            addView(feedback, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(context.dp(20), context.dp(8), context.dp(20), 0)
            })
        }
        list.endCard()
        list.addView(options)
        list.bind {
            options.apply {
                visibility = if (settings.translationEnabled) View.VISIBLE else View.GONE
                if (visibility == View.VISIBLE) refresh()
            }
        }
    }

    private fun engineStatus(provider: TranslationProvider<*>): String {
        val configured = settings.translationEngine(provider) != null
        val selected = settings.translationProvider == provider
        return strings[when {
            selected && !configured -> R.string.settings_default_missing
            selected -> R.string.settings_default
            !configured -> R.string.settings_not_configured
            provider == AzureTranslatorEngine || provider == OpenAICompatibleEngine -> R.string.settings_configured
            else -> R.string.settings_no_key
        }]
    }

    private fun engineStatusColor(provider: TranslationProvider<*>): Int {
        val configured = settings.translationEngine(provider) != null
        val selected = settings.translationProvider == provider
        return when {
            selected && !configured -> list.palette.danger
            selected -> list.palette.accent
            else -> list.palette.secondary
        }
    }

    override fun disposePage() {
        actions.cancel()
        picker?.dispose()
    }
}
