package io.github.buffcow.betteroutlook.hook.markread

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.logError
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * Resolves the current mail list's folder and owns its native confirmation until dismissal.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/19 17:55</p>
 */
internal class MarkReadDialog(loader: ClassLoader, resolver: DexKitResolver, private val refresh: () -> Unit) {
    private val target = loader.loadClass(
        "com.microsoft.office.outlook.mailui.actions.composable.MarkReadTarget"
    )
    private val single = loader.loadClass($$"$${target.name}$SingleFolder").constructors.single()
    private val all = loader.loadClass($$"$${target.name}$AllAccountsFolder").constructors.single()
    val list: Class<*> = loader.loadClass("com.microsoft.office.outlook.ui.mail.conversation.list.ConversationListFragment")
    private val model = list.findMethod("getConversationListViewModel")
    private val activity = list.findMethod("getActivity")
    private val manager = list.findMethod("getFolderManager")

    // Resolve host descriptors before the installation's DexKit bridge closes.
    private val prompt = NativeMarkReadPrompt(loader, list, resolver)
    private val current = manager.returnType.findMethod("getCurrentFolderSelection", Integer.TYPE)
    private val selection = current.returnType
    private val getFolders = manager.returnType.findMethod("getFolders", selection)
    private val unread = manager.returnType.findMethod("getUnreadCountForFolderSelection", 4)
    private val isAllAccount = loader.loadClass("com.microsoft.office.outlook.olmcore.model.AllAccountIdKt")
        .findMethod("isAllAccount", 1)
    private val fragments = WeakHashMap<Any, WeakReference<Any>>()
    private val getters = mutableMapOf<Pair<Class<*>, String>, Method>()
    private val dialogs = mutableMapOf<Any, View>()
    private val unreadCounts = mutableMapOf<WeakReference<Any>, () -> Int>()
    private var stopped = false

    fun bind(fragment: Any) {
        val viewModel = requireNotNull(model.invokeUnwrapped(fragment))
        fragments[viewModel] = WeakReference(fragment)
    }

    fun unbind(fragment: Any) {
        fragments.values.removeAll { it.get() === fragment }
        dialogs[fragment]?.let { dismiss(fragment, it) }
    }

    // No callback from the old class loader may survive an accepted hot reload.
    fun stop(): Boolean = synchronized(dialogs) {
        if (dialogs.isNotEmpty()) return@synchronized false
        stopped = true
        true
    }

    // Both visibility and the actual click take a fresh snapshot. Never cache a target
    // across a folder change, or replace a missing folder ID with an all-accounts operation.
    fun confirmation(viewModel: Any, taskId: Int, classicNavigation: Any?): (() -> Unit)? {
        val fragment = fragments[viewModel]?.get() ?: return null
        val ui = activeListState(fragment, viewModel, classicNavigation) ?: return null
        val owner = activity.invokeUnwrapped(fragment) as? Activity ?: return null
        if (owner.run { isFinishing || isDestroyed || this.taskId != taskId }) return null
        val folders = manager.invokeUnwrapped(fragment) ?: return null
        val selected = current.invokeUnwrapped(folders, taskId) ?: return null
        val account = selected.read("getAccountId") ?: return null
        val id = selected.read("getFolderId")
        val merged = selected.read("isAllAccounts") == true
        if (merged != isAllAccount.invokeUnwrapped(null, account) || merged != (id == null)) return null
        if (id != null && id.read("getAccountId") != account) return null
        if (ui.run { read("getAccountId") != account || read("getFolderId") != id }) return null

        val type = ui.read("getFolderType") as? Enum<*> ?: return null
        if (type.name in EXCLUDED_TYPES || selected.read("getGroupId") != null) return null
        if (merged && selected.read("getAllAccountsFolderType") != type) return null
        val matches = getFolders.invokeUnwrapped(folders, selected) as List<*>
        val folder = matches.firstOrNull() ?: return null
        if (!merged && (matches.size != 1 || folder.read("getFolderId") != id)) return null
        if (!matches.all { it != null && it.supportsMarkRead(type) }) return null

        // Hx counts Other separately when Focused Inbox is active. Both tabs are affected.
        val focused = ui.read("getFocusEnabled") as Boolean
        val spam = type.name == "Spam"
        val count = if (spam) spamUnreadCount(matches) else unreadCount(folders, selected, focused)
        if (count <= 0) return null
        val name = folder.read("getName") as? String ?: return null
        return open@{
            if (fragment in dialogs) return@open
            val scope = if (merged) all.newInstance(type) else single.newInstance(id)
            val root = requireNotNull(owner.findViewById<ViewGroup>(android.R.id.content))
            val host = prompt.compose.createHost(owner)
            synchronized(dialogs) {
                check(!stopped && fragment !in dialogs)
                dialogs[fragment] = host
            }
            try {
                val inbox = type.name == "Inbox"
                prompt.render(host, fragment, account, inbox, name, scope) { confirmed ->
                    if (!dismiss(fragment, host) || !confirmed) return@render false
                    if (fragments[viewModel]?.get() !== fragment) return@render false
                    if (activeListState(fragment, viewModel, classicNavigation) == null) return@render false
                    if (current.invokeUnwrapped(folders, taskId) != selected) return@render false
                    if (spam) {
                        // Recheck after the dialog. Only pass the count to Outlook's IO coroutine.
                        val remaining = spamUnreadCount(getFolders.invokeUnwrapped(folders, selected) as List<*>)
                        if (remaining <= 0) return@render false
                        rememberUnreadCount(scope) { remaining }
                    } else if (inbox && focused) {
                        rememberUnreadCount(scope) { unreadCount(folders, selected, focused) }
                    }
                    true
                }
                // Compose opens a separate dialog window. Its owner needs no space in the list.
                root.addView(host, 0, 0)
            } catch (error: Throwable) {
                dismiss(fragment, host)
                throw error
            }
        }
    }

    private fun activeListState(fragment: Any, viewModel: Any, classicNavigation: Any?): Any? {
        with(fragment) {
            if (read("isResumed") != true || read("isVisible") != true || read("isMenuVisible") != true) return null
            if ((read("getView") as? View)?.isShown != true) return null
        }
        // Classic navigation can show a secondary destination unrelated to the selected conversation.
        classicNavigation?.run {
            if (read("getActiveNavigationId") != MAIL_NAVIGATION_ID) return null
            if (read("isDetailPaneVisible")?.read("getValue") != false) return null
            // Match Outlook's DetailNavigationAwareVisibility during the return transition.
            if (read("isUiIdle")?.read("getValue") != true) return null
        }
        // The Compose toolbar derives detail visibility from this index one composition later.
        // Read the source directly so a fast click cannot act on a folder behind the reading pane.
        return with(viewModel) {
            val opened = read("getOpenedConversationDataState")?.read("getValue") ?: return null
            with(opened) {
                if (read("getOpenedConversationIndex") != -1 || read("getOpenedConversationIdBundle") != null) return null
            }
            read("getUiState")?.read("getValue")?.takeIf { it.read("getInActionMode") == false }
        }
    }

    // HxFolder.getUnreadCount() returns DisplayCount, which includes read mail in Junk Email.
    // Use each account's underlying HxView regardless of the folder badge preference.
    private fun spamUnreadCount(matches: List<*>): Int = matches.sumOf { folder ->
        val view = folder?.read("getHxView") ?: return@sumOf 0
        (view.read("getUnreadCount") as Int).coerceAtLeast(0)
    }

    private fun unreadCount(folders: Any, selected: Any, focused: Boolean): Int {
        return unread.invokeUnwrapped(folders, selected, false, focused, false) as Int
    }

    // Outlook computes the snackbar count on its IO coroutine immediately before marking.
    @Synchronized
    private fun rememberUnreadCount(scope: Any, lookup: () -> Int) {
        with(unreadCounts) {
            keys.removeAll { it.get() == null }
            put(WeakReference(scope), lookup)
        }
    }

    // Match by identity so a drawer action for the same folder cannot consume this lookup.
    fun takeUnreadCount(scope: Any): Int? {
        val lookup = synchronized(this) {
            with(unreadCounts) {
                val key = keys.firstOrNull { it.get() === scope } ?: return null
                remove(key)
            }
        }
        return lookup?.invoke()
    }

    // Settings may be open in another window while a toolbar confirmation is pending.
    fun dismissAll() {
        dialogs.toMap().forEach { (fragment, host) -> dismiss(fragment, host) }
    }

    private fun dismiss(fragment: Any, host: View): Boolean {
        if (dialogs[fragment] !== host) return false
        try {
            (host.parent as? ViewGroup)?.removeView(host)
            prompt.compose.dispose(host)
        } catch (error: Throwable) {
            logError("Unable to dispose the mark-read confirmation", error)
        } finally {
            synchronized(dialogs) { dialogs.remove(fragment) }
            refresh()
        }
        return true
    }

    private fun Any.supportsMarkRead(type: Enum<*>): Boolean {
        return read("getFolderType") == type && read("isOnlineArchive") == false && read("isGroupFolder") == false
    }

    private fun Any.read(name: String): Any? {
        val method = getters.getOrPut(javaClass to name) { javaClass.findMethod(name) }
        return method.invokeUnwrapped(this)
    }

    private companion object {
        const val MAIL_NAVIGATION_ID = "MailCoreNavigationAppContributionV2"
        val EXCLUDED_TYPES = setOf("Outbox", "OnlineArchive", "GroupMail", "People", "Root")
    }
}
