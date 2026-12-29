package io.github.buffcow.betteroutlook.hook

import io.github.buffcow.betteroutlook.extension.findField
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * Shows the unread count for Junk Email in Outlook's folder pane and Favorites.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/22 10:56</p>
 */
internal class SpamUnreadHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val refreshMarkRead: () -> Unit,
) : HookInstaller() {
    private val panes = WeakHashMap<Any, Method>()

    override fun install() = with(loader) {
        val pane = loadClass("${OUTLOOK}mailui.hxsupport.HxFolderPaneViewModel")
        val mapper = loadClass("${pane.name}Kt")
        val (folder, favorite) = with(mapper) {
            findMethod("toFolder", 6) to findMethod("toFolderForFavorite", 5)
        }
        val view = folder.parameterTypes.first()
        val unread = view.findMethod("getUnreadCount")
        val (type, count) = with(folder.returnType) {
            check(isAssignableFrom(favorite.returnType))
            findMethod("getFolderType") to findField("count")
        }
        val spam = type.returnType.getField("Spam").get(null)
        check(count.type == Long::class.javaPrimitiveType)

        fun mapCount(id: String, target: Method) {
            hooks.intercept("mail.spam.$id", target) { chain ->
                val row = chain.proceed()
                // Both mappers allocate a fresh row. Change only that snapshot, before Outlook
                // compares it with the previous list. HxView and its other consumers stay untouched.
                if (row != null) {
                    runCatching {
                        if (type.invokeUnwrapped(row) === spam && settings.spamUnreadOnly) {
                            val value = unread.invokeUnwrapped(chain.args[0]) as Int
                            count.setLong(row, value.coerceAtLeast(0).toLong())
                        }
                    }.onFailure { logError("Unable to set the Junk Email badge ($id)", it) }
                }
                row
            }
        }

        mapCount("folder", folder)
        mapCount("favorite", favorite)
        trackPanes(pane)
        val change = loadClass("${OUTLOOK}hx.HxCollectionChange")
        val (properties, changedObject) = with(change) {
            findMethod("getObjectChanges") to findMethod("getObject")
        }
        val folderType = loadClass("${OUTLOOK}hx.HxHelper").findMethod("translateHxTypeToFolderType", view)
        hooks.intercept("mail.spam.refresh", pane.findMethod("refreshNeeded", change)) { chain ->
            // DisplayCount stays constant when a message is read. Keep Outlook's normal event
            // batching and let its notification-end handler reload the pane once per batch.
            val needed = chain.proceed()
            if (needed == true) return@intercept needed
            val updateBadge = settings.spamUnreadOnly
            if (!updateBadge && !settings.markAllRead) return@intercept needed
            runCatching {
                val event = chain.args[0]
                val changed = properties.invokeUnwrapped(event) as? IntArray
                if (changed == null || UNREAD_COUNT !in changed) return@runCatching false
                val source = changedObject.invokeUnwrapped(event)
                // Some notifications carry only the property IDs. Reload to resolve the folder.
                if (source != null && (!view.isInstance(source) || folderType.invokeUnwrapped(null, source) !== spam)) {
                    return@runCatching false
                }
                // With the total-count badge, the pane skips reloading and won't refresh the toolbar.
                if (!updateBadge) refreshMarkRead()
                updateBadge
            }.getOrElse {
                logError("Unable to check Junk Email count changes", it)
                needed
            }
        }
        logDebug("Installed Junk Email unread badges")
    }

    private fun trackPanes(pane: Class<*>): Unit = with(pane) {
        val reload = findMethod("reload", java.lang.Boolean.TYPE)
        hooks.intercept("mail.spam.pane", reload) { chain ->
            synchronized(panes) { panes[requireNotNull(chain.thisObject)] = reload }
            chain.proceed()
        }
        hooks.intercept("mail.spam.clear", findMethod("onCleared")) { chain ->
            synchronized(panes) { panes.remove(requireNotNull(chain.thisObject)) }
            chain.proceed()
        }
    }

    fun onSettingChanged() {
        val active = synchronized(panes) { panes.toMap() }
        active.forEach { (owner, reload) ->
            runCatching { reload.invokeUnwrapped(owner, true) }
                .onFailure { logError("Unable to reload the folder pane", it) }
        }
    }

    private companion object {
        const val OUTLOOK = "com.microsoft.office.outlook."
        const val UNREAD_COUNT = 134
    }
}
