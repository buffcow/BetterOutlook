package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.OutlookCompose
import io.github.buffcow.betteroutlook.logError

/**
 * Displays BetterOutlook switches in Outlook's themed alert dialog inside the settings window.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 17:39</p>
 */
internal class NativeSettingsDialog(
    loader: ClassLoader,
    private val compose: OutlookCompose,
    private val settings: FeatureSettings,
    private val refreshToolbar: () -> Unit,
    private val refreshFolders: () -> Unit,
) {
    private val alert = loader.loadClass("com.microsoft.office.outlook.uicomposekit.ui.dialogs.OutlookAlertDialogKt")
        .findMethod("OutlookAlertDialog", 10)
    private val button = loader.loadClass("com.microsoft.office.outlook.uicomposekit.ui.dialogs.OutlookDialogButton")
        .constructors.single { it.parameterCount == 6 }
    private val text = loader.loadClass("f3.im").findMethod("d", 21)

    // Outlook 5.2648.2's LazyColumn and LazyListScope.item keep the rows scrollable without
    // the fixed 24 dp spacing between sections in DiagnosticsColumn.
    private val column = loader.loadClass("e2.e").findMethod("b", 13)
    private val item = loader.loadClass("e2.i0").findMethod("h", 3)
    private val columnModifier by lazy {
        loader.runCatching { rowInsets() }
            .onFailure { logError("Unable to align switches with the dialog title", it) }.getOrNull()
    }

    private fun ClassLoader.rowInsets(): Any? {
        val modifier = loadClass($$"c4.k$a").getField("a").get(null)
        // Let the native list items use the dialog's existing insets for their 16 dp side padding.
        val outset = loadClass("com.microsoft.office.outlook.today.ui.myoutlook.MyOutlookPostFooterKt")
            .declaredMethods.single { method ->
                with(method) { name.startsWith("outset-") && parameterCount == 4 }
            }
        return outset.invokeUnwrapped(null, modifier, 16f, 16f, 0f)
    }

    private val toggle = loader.loadClass("com.microsoft.office.outlook.settingsui.compose.ui.SettingsListItemKt")
        .declaredMethods.single { method ->
            with(method) {
                name == "SettingsListItemToggle" && parameterCount == 17 && parameterTypes[2] == String::class.java
            }
        }.apply { isAccessible = true }
    private val hosts = mutableMapOf<Activity, View>()

    fun show(owner: Activity) {
        val root = with(owner) {
            if (this in hosts || isFinishing || isDestroyed) return
            requireNotNull(findViewById<ViewGroup>(android.R.id.content))
        }
        settings.attach(owner)
        val host = compose.createHost(owner)
        hosts[owner] = host
        try {
            renderDialog(owner, host)
            root.addView(host, 0, 0)
        } catch (error: Throwable) {
            dismiss(owner)
            throw error
        }
    }

    fun dismiss(owner: Activity) {
        val host = hosts.remove(owner) ?: return
        runCatching {
            (host.parent as? ViewGroup)?.removeView(host)
            compose.dispose(host)
        }.onFailure { logError("Unable to dispose BetterOutlook settings", it) }
    }

    private fun renderDialog(owner: Activity, host: View): Unit = with(compose) {
        val chinese = owner.resources.configuration.locales[0]?.language == "zh"
        val onDismiss = callback(alert.parameterTypes[0]) {
            if (hosts[owner] === host) dismiss(owner)
        }
        val close = button.newInstance(if (chinese) "关闭" else "Close", onDismiss, 0L, false, 12, null)
        val title = callback(alert.parameterTypes[3]) {
            // Material Text with OutlookAlertDialog's inherited title typography and color.
            text.invokeUnwrapped(
                null, "BetterOutlook", null, 0L, 0L, null, null, null, 0L, null, null, 0L,
                0, false, 0, 0, null, null, it[0], 0, 0, 0x3FFFE
            )
        }

        // Replacing ComposeView's content updates the existing dialog without opening another window.
        fun change(update: () -> Unit) {
            if (hosts[owner] !== host) return
            runCatching(update).onFailure {
                logError("Unable to update BetterOutlook settings", it)
                dismiss(owner)
                return
            }
            // All Outlook windows share the same switches.
            hosts.toMap().forEach { (activity, view) ->
                runCatching { renderDialog(activity, view) }.onFailure {
                    logError("Unable to refresh BetterOutlook settings", it)
                    dismiss(activity)
                }
            }
        }

        val rows = callback(column.parameterTypes[9]) { args ->
            val scope = requireNotNull(args[0])
            row(scope, if (chinese) "收件箱去广告" else "Block inbox ads", settings.blockAds) { checked ->
                change { settings.blockAds = checked }
            }
            row(scope, if (chinese) "一键全部已读" else "Mark all as read", settings.markAllRead) { checked ->
                change {
                    settings.markAllRead = checked
                    refreshToolbar()
                }
            }
            val spamLabel = if (chinese) "垃圾邮件仅显示未读数量" else "Show only unread count for Junk Email"
            row(scope, spamLabel, settings.spamUnreadOnly) { checked ->
                change {
                    settings.spamUnreadOnly = checked
                    refreshFolders()
                }
            }
            val readLabel = if (chinese) "多选时优先标为已读" else "Prefer Mark as Read for mixed selections"
            row(scope, readLabel, settings.preferMarkRead) { checked ->
                change { settings.preferMarkRead = checked }
            }
        }
        val body = callback(alert.parameterTypes[5]) {
            // The message slot is a Box. Use the default zero content padding and top arrangement.
            val modifier = columnModifier
            val defaults = if (modifier == null) 0x1FF else 0x1FE
            column.invokeUnwrapped(
                null, modifier, null, null, false, null, null, null, true, null, rows, it[0], 0, defaults
            )
        }
        render(host) { composer ->
            // Default modifier, dialog properties and hero icon.
            alert.invokeUnwrapped(null, onDismiss, listOf(close), null, title, null, body, null, composer, 0, 84)
        }
    }

    private fun row(scope: Any, label: String, checked: Boolean, onChange: (Boolean) -> Unit): Unit = with(compose) {
        val onCheckedChange = callback(toggle.parameterTypes[1]) { onChange(it[0] as Boolean) }
        val content = callback(item.parameterTypes[2]) { args ->
            // Supply checked, onCheckedChange and title. Outlook owns row semantics and switch styling.
            toggle.invokeUnwrapped(
                null, checked, onCheckedChange, label, null, null, true, true, null, null, null, null,
                null, null, args[1], 0, 0, 0x1FF8
            )
        }
        item.invokeUnwrapped(scope, null, null, content)
    }
}
