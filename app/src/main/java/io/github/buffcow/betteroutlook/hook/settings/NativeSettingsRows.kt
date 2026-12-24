package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.view.View
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.OutlookCompose
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.outlookResourceId

/**
 * Renders Outlook's native settings rows in Compose lists and Android dialogs.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 16:26</p>
 */
internal class NativeSettingsRows(loader: ClassLoader, private val compose: OutlookCompose) {
    val items: Class<*> = loader.loadClass("com.microsoft.office.outlook.settingsui.compose.ui.SettingsListItemKt")
    private val text = loader.loadClass("f3.im").findMethod("d", 21)
    private val primaryText = runCatching { resolvePrimaryText(loader) }
        .onFailure { logError("Unable to resolve Outlook's primary text color", it) }.getOrNull()

    // Use the composable title overload. The String overload inherits the dialog's content color.
    private val toggle = items.declaredMethods.single { method ->
        with(method) {
            name == "SettingsListItemToggle" && parameterCount == 16 && parameterTypes[2] == parameterTypes[8]
        }
    }.apply { isAccessible = true }

    private fun resolvePrimaryText(loader: ClassLoader): (Any?) -> Long {
        val theme = loader.loadClass("com.microsoft.office.outlook.uicomposekit.theme.OutlookTheme")
        val instance = theme.getField("INSTANCE").get(null)
        val colors = theme.findMethod("getSemanticColors", 2)
        val primary = colors.returnType.declaredMethods.single {
            with(it) { name.startsWith("getPrimaryText-") && parameterCount == 0 && returnType == Long::class.java }
        }
        // Resolve on each composition so the title follows Outlook's light and dark themes.
        return { composer -> primary.invokeUnwrapped(colors.invokeUnwrapped(instance, composer, 6)) as Long }
    }

    fun titleColor(composer: Any?): Long? = primaryText?.invoke(composer)

    fun drawText(value: String, composer: Any?, color: Long? = null) {
        text.invokeUnwrapped(
            null, value, null, color ?: 0L, 0L, null, null, null, 0L, null, null, 0L,
            0, false, 0, 0, null, null, composer, 0, 0, if (color == null) 0x3FFFE else 0x3FFFA
        )
    }

    fun drawToggle(
        composer: Any?,
        label: String,
        checked: Boolean,
        summary: String?,
        enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): Unit = with(compose) {
        val onCheckedChange = callback(toggle.parameterTypes[1]) { if (enabled) onChange(it[0] as Boolean) }
        val title = callback(toggle.parameterTypes[2]) {
            drawText(label, it[0], if (enabled) titleColor(it[0]) else null)
        }
        // Parameter 8 is the visible secondaryText slot. Parameter 9 only sets accessibility semantics
        // in the String overload, and is trailing content in this overload.
        val secondaryText = summary?.let { value ->
            callback(toggle.parameterTypes[8]) { drawText(value, it[0]) }
        }
        // Keep parameter 5 explicit so a busy form can disable the row without hiding its switch.
        val defaults = if (secondaryText == null) 0xFD8 else 0xED8
        // Supply checked, onCheckedChange and title. Outlook owns row semantics and switch styling.
        toggle.invokeUnwrapped(
            null, checked, onCheckedChange, title, null, null, enabled, true, null, secondaryText,
            null, null, null, composer, 0, 0, defaults
        )
    }

    fun attachDialogOwners(owner: Activity, decor: View) {
        // A platform AlertDialog has its own window. Compose looks up the owners before its first draw.
        val source = owner.window.decorView
        listOf("view_tree_lifecycle_owner", "view_tree_saved_state_registry_owner", "view_tree_view_model_store_owner")
            .forEach { name ->
                val id = owner.outlookResourceId(name, "id")
                if (id != 0) decor.setTag(id, source.getTag(id) ?: owner)
            }
    }

    /** Holds the unsaved value locally so updating a switch leaves the rest of the form intact. */
    inner class SwitchRow(
        owner: Activity,
        private val label: String,
        checked: Boolean,
        private val summary: String? = null,
        private val onChange: (Boolean) -> Unit = {},
    ) {
        val view = compose.createHost(owner)
        private var disposed = false
        var isChecked = checked
            private set
        var isEnabled = true
            set(value) {
                if (disposed || field == value) return
                field = value
                render()
            }

        init {
            render()
        }

        private fun render() {
            compose.render(view) { composer ->
                drawToggle(composer, label, isChecked, summary, isEnabled) { value ->
                    if (!disposed && isEnabled && value != isChecked) {
                        isChecked = value
                        render()
                        onChange(value)
                    }
                }
            }
        }

        fun dispose() {
            disposed = true
            runCatching { compose.dispose(view) }.onFailure { logError("Unable to dispose settings toggle", it) }
        }
    }
}
