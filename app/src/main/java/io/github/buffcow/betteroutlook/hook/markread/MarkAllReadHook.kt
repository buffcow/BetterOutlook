package io.github.buffcow.betteroutlook.hook.markread

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Menu
import io.github.buffcow.betteroutlook.dexkit.ClassicToolbarTargets
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Method

/**
 * Connects mail toolbar actions to Outlook's native mark-folder-read dialog and folder updates.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/19 17:56</p>
 */
internal class MarkAllReadHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val resolver: DexKitResolver,
) : HookInstaller() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var toolbar: MailToolbar
    private lateinit var dialog: MarkReadDialog

    @Volatile
    private var stopped = false

    private val refresh = Runnable {
        if (!stopped) {
            runCatching { toolbar.refresh() }
                .onFailure { logError("Unable to refresh mark-read actions", it) }
        }
    }

    override fun install() {
        dialog = MarkReadDialog(loader, ::scheduleRefresh)
        toolbar = MailToolbar(loader, dialog, settings)
        bindList()
        observeMail()
        installActions()
    }

    private fun bindList() {
        // In the Compose scaffold, t1(false, true) normally defers the dialog's state
        // until the first swipe. The list owns its own confirmation so the drawer can stay lazy.
        with(dialog.list) {
            after("created", findMethod("onViewCreated", 2)) { fragment, _ ->
                dialog.bind(requireNotNull(fragment))
                scheduleRefresh()
            }
            after("resume", findMethod("onResume")) { fragment, _ ->
                dialog.bind(requireNotNull(fragment))
                scheduleRefresh()
            }
            after("pause", findMethod("onPause")) { _, _ -> scheduleRefresh() }
            after("secondaryPane", findMethod("onSecondaryViewVisibilityChanged", 2)) { _, _ -> scheduleRefresh() }
            after("destroy", findMethod("onDestroyView")) { fragment, _ ->
                dialog.unbind(requireNotNull(fragment))
                scheduleRefresh()
            }
        }
    }

    private fun observeMail() {
        val changes = loader.loadClass("com.microsoft.office.outlook.hx.managers.MailListenersNotifier")
        val pane = loader.loadClass(
            "com.microsoft.office.outlook.mailui.foldernav.viewmodel.AbstractFolderPaneViewModel"
        )
        val confirmation = loader.loadClass(
            "com.microsoft.office.outlook.mailui.actions.composable.MarkFolderReadDialogViewModel"
        )
        val list = loader.loadClass("com.microsoft.office.outlook.mailui.hxsupport.ConversationListViewModel")
        // Opening a conversation can keep the list resumed and leave its folder unchanged.
        after("conversation", list.findMethod("setOpenedConversationData", 1)) { _, _ -> scheduleRefresh() }
        after("actionMode", list.findMethod("setInActionMode", 1)) { _, _ -> scheduleRefresh() }
        after("selection", list.findMethod($$"folderSelectionListener$lambda$0", 5)) { _, _ -> scheduleRefresh() }
        after("contents", changes.findMethod("handleMessageListEntryChanges", 4)) { _, _ -> scheduleRefresh() }
        // The other inbox tab can receive mail without changing the visible collection.
        after("folders", pane.findMethod("setViewAndFavoritesList", 3)) { _, _ -> scheduleRefresh() }
        after("result", confirmation.findMethod("queueMarkAllReadSnackbar", 2)) { _, _ -> scheduleRefresh() }
        after("loaded", list.findMethod("publishCollectionUiState", 3)) { _, _ -> scheduleRefresh() }

        // Outlook 5.2648.2 always passes isFocusedInboxEnabled=false here, omitting Other.
        runCatching {
            val count = confirmation.findMethod("computeUnreadCountForTarget", 1)
            hooks.intercept("mail.markRead.unreadCount", count) { chain ->
                val total = runCatching {
                    if (stopped) null else dialog.takeUnreadCount(requireNotNull(chain.args[0]))
                }.onFailure { logError("Unable to count unread messages for the mark-read action", it) }.getOrNull()
                total ?: chain.proceed()
            }
        }.onFailure { logError("Unable to install mark-read count hook", it) }
    }

    private fun installActions() {
        hooks.intercept("mail.markRead.click", toolbar.click) { chain ->
            val handled = !stopped && runCatching {
                toolbar.onClick(requireNotNull(chain.args[0]), requireNotNull(chain.thisObject))
            }.getOrElse {
                logError("Unable to show Outlook's mark-read dialog", it)
                false
            }
            if (handled) null else chain.proceed()
        }

        runCatching {
            val composer = loader.loadClass("com.microsoft.office.outlook.platform.ui.PartnerTopAppBarComposer")
            after("compose", composer.findMethod($$"getTopAppBarActions$lambda$1$0", 4)) { _, args ->
                toolbar.compose(requireNotNull(args[2]), requireNotNull(args[0]))
            }
            logDebug("Installed Compose mark-read action")
        }.onFailure { logError("Unable to install Compose mark-read action", it) }

        runCatching {
            val navigation = loader.loadClass(
                "com.microsoft.office.outlook.platform.navigation.NavigationToolbarMenuComposerKt"
            )
            val menu = navigation.findMethod($$"compose$lambda$0", 3)
            val targets = ClassicToolbarTargets(menu.parameterTypes[0], resolver)
            // Outlook applies MenuItem visibility just after this predicate returns. Post one
            // refresh for the batch. Compose already calls us after rebuilding its action list.
            after("menuItemVisibility", toolbar.itemVisible) { host, _ ->
                if (host != null && toolbar.hasClassicMenu(host)) scheduleRefresh()
            }
            after("menu", menu) { _, args ->
                toolbar.classic(targets, requireNotNull(args[0]), args[1] as Activity, args[2] as Menu)
            }
            logDebug("Installed classic mark-read action")
        }.onFailure { logError("Unable to install classic mark-read action", it) }
    }

    private fun after(id: String, method: Method, callback: (Any?, List<Any?>) -> Unit) {
        hooks.intercept("mail.markRead.$id", method) { chain ->
            val result = chain.proceed()
            if (!stopped) {
                runCatching { callback(chain.thisObject, chain.args) }
                    .onFailure { logError("Mark-read hook failed ($id)", it) }
            }
            result
        }
    }

    fun onSettingChanged() {
        if (!settings.markAllRead && ::dialog.isInitialized) dialog.dismissAll()
        scheduleRefresh()
    }

    // Hx can deliver several notifications for one operation from a background thread.
    @Synchronized
    fun scheduleRefresh() {
        with(main) {
            if (!stopped && ::toolbar.isInitialized && !hasCallbacks(refresh)) post(refresh)
        }
    }

    @Synchronized
    fun stop(): Boolean {
        if (::dialog.isInitialized && !dialog.stop()) return false
        stopped = true
        main.removeCallbacks(refresh)
        return true
    }
}
