package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.OutlookCompose
import io.github.buffcow.betteroutlook.hook.translation.ui.TranslationSettingsDialog
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.outlookResourceId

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
    private val refreshTranslation: () -> Unit,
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

    private val items = loader.loadClass("com.microsoft.office.outlook.settingsui.compose.ui.SettingsListItemKt")
    private val toggle = items.declaredMethods.single { method ->
        with(method) {
            name == "SettingsListItemToggle" && parameterCount == 17 && parameterTypes[2] == String::class.java
        }
    }.apply { isAccessible = true }
    private val navigation = items.findMethod("SettingsListItem", 12)
    private val titleText = items.declaredMethods.single {
        with(it) { name.startsWith("SettingsTitleText-") && parameterCount == 7 }
    }
    private val rowIcon = items.declaredMethods.singleOrNull {
        with(it) { name.startsWith("SettingsListItemIcon-") && parameterCount == 9 }
    }
    private val hosts = mutableMapOf<Activity, View>()
    private val editors = mutableMapOf<Activity, TranslationSettingsDialog>()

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
        editors.remove(owner)?.dismiss()
        val host = hosts.remove(owner) ?: return
        runCatching {
            (host.parent as? ViewGroup)?.removeView(host)
            compose.dispose(host)
        }.onFailure { logError("Unable to dispose BetterOutlook settings", it) }
    }

    private fun renderDialog(owner: Activity, host: View): Unit = with(compose) {
        // Only one level is visible, including when another settings window changes a switch.
        if (owner in editors) {
            render(host) { }
            return@with
        }
        val strings = ModuleResources.from(owner)
        val onDismiss = callback(alert.parameterTypes[0]) {
            if (hosts[owner] === host && owner !in editors) dismiss(owner)
        }
        val close = button.newInstance(strings[R.string.settings_close], onDismiss, 0L, false, 12, null)
        val configure = callback(navigation.parameterTypes[1]) {
            if (hosts[owner] === host && owner !in editors) {
                runCatching {
                    val editor = TranslationSettingsDialog(owner, settings, refreshTranslation)
                    editors[owner] = editor
                    editor.show {
                        if (editors.remove(owner) === editor && hosts[owner] === host &&
                            owner.run { !isFinishing && !isDestroyed }
                        ) {
                            runCatching { renderDialog(owner, host) }.onFailure { dismiss(owner) }
                        }
                    }
                    render(host) { }
                }.onFailure {
                    editors.remove(owner)?.dismiss()
                    logError("Unable to open translation settings")
                }
            }
        }
        val title = callback(alert.parameterTypes[3]) {
            // Material Text with OutlookAlertDialog's inherited title typography and color.
            drawText(strings[R.string.app_name], it[0])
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
            row(scope, strings[R.string.settings_block_ads], settings.blockAds) { checked ->
                change { settings.blockAds = checked }
            }
            row(
                scope, strings[R.string.settings_mark_all_read], settings.markAllRead,
                strings[R.string.settings_mark_all_read_summary],
            ) { checked ->
                change {
                    settings.markAllRead = checked
                    refreshToolbar()
                }
            }
            row(scope, strings[R.string.settings_spam_unread_only], settings.spamUnreadOnly) { checked ->
                change {
                    settings.spamUnreadOnly = checked
                    refreshFolders()
                }
            }
            row(
                scope, strings[R.string.settings_prefer_mark_read], settings.preferMarkRead,
                strings[R.string.settings_prefer_mark_read_summary],
            ) { checked ->
                change { settings.preferMarkRead = checked }
            }
            row(
                scope, strings[R.string.settings_fix_message_scrolling], settings.fixMessageScrolling,
                strings[R.string.settings_fix_message_scrolling_summary],
            ) { checked ->
                change { settings.fixMessageScrolling = checked }
            }
            translationRow(scope, owner, strings[R.string.settings_translation], configure)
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

    private fun translationRow(scope: Any, owner: Activity, label: String, open: Any): Unit = with(compose) {
        val icon = with(owner) {
            val direction = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) "left" else "right"
            outlookResourceId("ic_fluent_chevron_${direction}_20_regular", "drawable")
        }
        val title = callback(navigation.parameterTypes[8]) {
            titleText.invokeUnwrapped(null, label, null, 0L, null, it[0], 0, 14)
        }
        val trailing = callback(navigation.parameterTypes[6]) {
            if (icon != 0 && rowIcon != null) {
                rowIcon.invokeUnwrapped(null, icon, null, false, null, null, 0L, it[0], 0, 62)
            } else {
                drawText("›", it[0])
            }
        }
        val content = callback(item.parameterTypes[2]) {
            // Only onClick, trailing content and title are explicit in Outlook 5.2648.2.
            navigation.invokeUnwrapped(null, null, open, true, null, null, null, trailing, null, title, it[1], 0, 0xBD)
        }
        item.invokeUnwrapped(scope, null, null, content)
    }

    private fun drawText(value: String, composer: Any?) {
        text.invokeUnwrapped(
            null, value, null, 0L, 0L, null, null, null, 0L, null, null, 0L,
            0, false, 0, 0, null, null, composer, 0, 0, 0x3FFFE
        )
    }

    private fun row(
        scope: Any,
        label: String,
        checked: Boolean,
        summary: String? = null,
        onChange: (Boolean) -> Unit,
    ): Unit = with(compose) {
        val onCheckedChange = callback(toggle.parameterTypes[1]) { onChange(it[0] as Boolean) }
        // Parameter 8 is the visible secondaryText slot. Parameter 9 only sets accessibility semantics.
        val secondaryText = summary?.let { value ->
            callback(toggle.parameterTypes[8]) { drawText(value, it[0]) }
        }
        val defaults = if (secondaryText == null) 0x1FF8 else 0x1EF8
        val content = callback(item.parameterTypes[2]) { args ->
            // Supply checked, onCheckedChange and title. Outlook owns row semantics and switch styling.
            toggle.invokeUnwrapped(
                null, checked, onCheckedChange, label, null, null, true, true, null, secondaryText, null, null,
                null, null, args[1], 0, 0, defaults
            )
        }
        item.invokeUnwrapped(scope, null, null, content)
    }
}
