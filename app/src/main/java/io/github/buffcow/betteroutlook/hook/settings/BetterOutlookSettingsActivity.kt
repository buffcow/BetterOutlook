package io.github.buffcow.betteroutlook.hook.settings

import android.os.Bundle
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook

/**
 * Shows account-wide Outlook enhancements and forwards live changes to the affected hooks.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:31</p>
 */
internal class BetterOutlookSettingsActivity(
    proxy: ActivityProxyHook,
    pages: SettingsPages,
) : BaseSettingsActivity(proxy, pages, R.string.app_name) {
    override fun buildPage(state: Bundle?) {
        with(list) {
            section(R.string.settings_inbox)
            toggle("mail_prohibited", R.string.settings_block_ads, checked = settings::blockAds) {
                settings.blockAds = it
            }
            toggle(
                "mail_checkmark", R.string.settings_mark_all_read, R.string.settings_mark_all_read_summary,
                settings::markAllRead,
            ) {
                settings.markAllRead = it
                pages.refreshToolbar()
            }
            toggle("folder_prohibited", R.string.settings_spam_unread_only, checked = settings::spamUnreadOnly) {
                settings.spamUnreadOnly = it
                pages.refreshFolders()
            }
            toggle(
                "mail_read", R.string.settings_prefer_mark_read, R.string.settings_prefer_mark_read_summary,
                settings::preferMarkRead,
            ) {
                settings.preferMarkRead = it
            }
            section(R.string.settings_reading)
            toggle(
                "swipe_right", R.string.settings_fix_message_scrolling, R.string.settings_fix_message_scrolling_summary,
                settings::fixMessageScrolling,
            ) {
                settings.fixMessageScrolling = it
            }
            toggle(
                "alert_off", R.string.settings_dismiss_mi_push, R.string.settings_dismiss_mi_push_summary,
                settings::dismissMiPush,
            ) {
                settings.dismissMiPush = it
            }
            navigate(
                "local_language", R.string.settings_translation,
                summary = {
                    if (settings.translationEnabled) strings[settings.translationProvider.title] else strings[R.string.settings_off]
                },
                summaryColor = { if (settings.translationEnabled) accent else secondary },
            ) { open(SettingsPages.TRANSLATION) }
        }
    }
}
