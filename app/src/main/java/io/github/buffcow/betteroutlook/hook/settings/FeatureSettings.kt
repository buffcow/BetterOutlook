package io.github.buffcow.betteroutlook.hook.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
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
    private val applicationStore by lazy {
        runCatching {
            val application = loader.loadClass("com.microsoft.office.outlook.perfkv.PerfKV")
                .findMethod("getApplication").invokeUnwrapped(null) as Context
            open(application)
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

    private companion object {
        const val BLOCK_ADS = "block_inbox_ads"
        const val MARK_ALL_READ = "mark_all_read"
        const val SPAM_UNREAD_ONLY = "spam_unread_only"
        const val PREFER_MARK_READ = "prefer_mark_read"
    }
}
