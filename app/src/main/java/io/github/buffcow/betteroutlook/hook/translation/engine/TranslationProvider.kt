package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import androidx.annotation.StringRes

/**
 * Identifies an engine in both menus and restores its configuration without decrypting credentials.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:46</p>
 */
internal abstract class TranslationProvider<out T : TranslationEngine>(
    val id: String,
    @param:StringRes val title: Int,
    @param:StringRes val notice: Int,
) {
    /** Returns a configured engine, or null when the user has yet to supply required settings. */
    abstract fun load(store: SharedPreferences): T?

    /** Removes only this provider's saved fields. The caller commits the edit. */
    open fun clear(editor: SharedPreferences.Editor) = Unit

    /** Shares a stateless default engine. Providers with optional settings can load a separate configuration. */
    abstract class Keyless<T : TranslationEngine>(
        id: String,
        @StringRes title: Int,
        @StringRes notice: Int,
        create: () -> T,
    ) : TranslationProvider<T>(id, title, notice) {
        // This engine has no user fields. Only its selection is stored in preferences.
        protected val defaultEngine by lazy(create)

        override fun load(store: SharedPreferences): T = defaultEngine
    }

    companion object {
        // Both UI surfaces use this order. Persist stable IDs so reordering cannot change a selection.
        val entries: List<TranslationProvider<*>> by lazy {
            listOf(
                MicrosoftEdgeEngine,
                GoogleTranslateEngine,
                AzureTranslatorEngine,
                OpenAICompatibleEngine,
                DeepLTranslatorEngine,
            )
        }

        /** Resolves the persisted provider ID. Unconfigured installations use keyless Microsoft translation. */
        fun selected(id: String?): TranslationProvider<*> =
            entries.firstOrNull { it.id == id } ?: MicrosoftEdgeEngine
    }
}
