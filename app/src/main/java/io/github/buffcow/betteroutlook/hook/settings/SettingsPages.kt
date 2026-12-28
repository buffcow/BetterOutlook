package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.ui.EngineSettingsActivity
import io.github.buffcow.betteroutlook.hook.translation.ui.TranslationSettingsActivity

/**
 * Registers stable settings routes for this installation. Factories capture the same
 * preferences and refresh callbacks as the hooks, never the previous screen.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:28</p>
 */
internal class SettingsPages(
    val settings: FeatureSettings,
    val refreshToolbar: () -> Unit,
    val refreshFolders: () -> Unit,
    val refreshTranslation: (FeatureSettings.TranslationChange) -> Unit,
) {
    fun routes() = buildMap<String, (ActivityProxyHook) -> Activity> {
        put(MAIN) { BetterOutlookSettingsActivity(it, this@SettingsPages) }
        put(TRANSLATION) { TranslationSettingsActivity(it, this@SettingsPages) }
        TranslationProvider.entries.forEach { provider ->
            put(engine(provider)) { EngineSettingsActivity(it, this@SettingsPages, provider) }
        }
    }

    companion object {
        const val MAIN = "${BuildConfig.APPLICATION_ID}.settings"
        const val TRANSLATION = "$MAIN.translation"
        fun engine(provider: TranslationProvider<*>) = "$TRANSLATION.${provider.id}"
    }
}
