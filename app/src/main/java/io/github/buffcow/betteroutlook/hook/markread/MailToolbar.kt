package io.github.buffcow.betteroutlook.hook.markread

import android.app.Activity
import android.content.Context
import android.view.Menu
import android.view.MenuItem
import io.github.buffcow.betteroutlook.dexkit.ClassicToolbarTargets
import io.github.buffcow.betteroutlook.extension.findField
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Adds an Outlook-owned action to the conversation list's Compose and classic toolbars.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/19 17:55</p>
 */
internal class MailToolbar(
    private val loader: ClassLoader,
    private val dialog: MarkReadDialog,
    private val settings: FeatureSettings,
) {
    private val hostType = loader.loadClass(
        "com.microsoft.office.outlook.ui.mail.conversation.contribution.actions." +
                "ConversationListToolbarMenuItemContributionHost"
    )
    private val navigation = hostType.findMethod("getNavigationAppHost")
    private val taskId = navigation.returnType.findMethod("getAppTaskId")
    private val uiState = hostType.findMethod("getUiState")
    private val value = uiState.returnType.findMethod("getValue")
    private val viewModel = hostType.findField("viewModel")
    private val application = viewModel.type.findMethod("getApplication")
    private val label = loader.loadClass($$"com.microsoft.office.outlook.uistrings.R$string")
        .findField("mark_folder_read").getInt(null)

    // This concrete SDK contribution supplies a drawable, title and mutable enabled flow.
    // Its default click is a no-op. Only instances we created are handled by the click hook.
    private val action = loader.loadClass("com.microsoft.office.outlook.platform.ui.PreviewTopAppBarContribution")
    private val constructor = action.declaredConstructors.single { !it.isSynthetic }.apply {
        isAccessible = true
    }
    private val target = constructor.parameterTypes[2].getField("NavToolbar").get(null)
    val click = action.findMethod("executeClickAction", 1)
    private val getIcon by lazy { action.findMethod("getIcon") }
    private val buttons = WeakHashMap<Any, Button>()

    // Keep the contribution alive while hidden, without retaining the toolbar or its host.
    private class Button(val task: Int, val entry: Any, item: MenuItem?, list: MutableList<Any>?) {
        private val menuItem = WeakReference(item)
        val actions = WeakReference(list)

        fun setVisible(visible: Boolean) {
            menuItem.get()?.run {
                if (isVisible != visible) isVisible = visible
                return
            }
            actions.get()?.run {
                val index = indexOfFirst { it === entry }
                // Insert at the front so the action stays in the pinned group when items overflow.
                if (visible && index < 0) add(0, entry)
                if (!visible && index >= 0) removeAt(index)
            }
        }
    }

    private fun Context.icon(): Int = outlookResourceId(
        "ic_fluent_mail_read_24_regular", "drawable"
    ).also { check(it != 0) { "Missing Outlook mark-read icon" } }

    private fun create(
        host: Any,
        context: Context,
        icon: Int,
        item: MenuItem? = null,
        actions: MutableList<Any>? = null,
    ): Any {
        settings.attach(context)
        val task = taskId.invokeUnwrapped(navigation.invokeUnwrapped(host)) as Int
        val entry = constructor.newInstance(icon, context.getString(label), target, true)
        buttons[host] = Button(task, entry, item, actions)
        return entry
    }

    private val composeHost by lazy {
        loader.loadClass("com.microsoft.office.outlook.platform.ui.PartnerTopAppBarComposer").findField("host")
    }

    // Outlook clears and repopulates this SnapshotStateList on every visibility change.
    @Suppress("UNCHECKED_CAST")
    fun compose(composer: Any, actions: Any) {
        val host = composeHost.get(composer) ?: return
        if (!hostType.isInstance(host)) return
        if (buttons[host]?.actions?.get() !== actions) {
            val context = application.invokeUnwrapped(viewModel.get(host)) as Context
            create(host, context, context.icon(), actions = actions as MutableList<Any>)
        }
        update(host)
    }

    // The classic partner composer dispatches menu IDs through its own map and listener.
    // Keeping Outlook's listener also avoids retaining this module across hot reloads.
    @Suppress("UNCHECKED_CAST")
    fun classic(targets: ClassicToolbarTargets, composer: Any, activity: Activity, menu: Menu) {
        val host = targets.host.get(composer) ?: return
        if (!hostType.isInstance(host)) return
        val entries = targets.entries.get(composer) as MutableMap<Int, Any>
        val listener = targets.listener.newInstance(composer) as MenuItem.OnMenuItemClickListener
        val icon = activity.icon()
        val item = with(menu) {
            findItem(label) ?: add(Menu.NONE, label, Menu.NONE, label).apply { isVisible = false }
        }
        item.apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            setOnMenuItemClickListener(listener)
        }
        val entry = create(host, activity, icon, item)
        entries[label] = entry
        val rendered = runCatching {
            targets.renderIcon?.invoke(
                composer,
                requireNotNull(getIcon.invokeUnwrapped(entry)),
                item,
                requireNotNull(activity.getDrawable(icon)).mutate(),
            )
        }.onFailure { logError("Unable to render Outlook's mark-read icon", it) }.getOrNull()
        if (rendered == null) item.setIcon(icon)
        update(host)
    }

    fun refresh() {
        buttons.keys.toList().forEach { update(it) }
    }

    fun onClick(host: Any, entry: Any): Boolean {
        if (buttons[host]?.entry !== entry) return false
        update(host, open = true)
        return true
    }

    private fun update(host: Any, open: Boolean = false) {
        val button = buttons[host] ?: return
        if (!settings.markAllRead) {
            button.setVisible(false)
            return
        }
        val confirm = runCatching {
            val ui = value.invokeUnwrapped(uiState.invokeUnwrapped(host)) ?: return@runCatching null
            val model = viewModel.get(host) ?: return@runCatching null
            dialog.confirmation(model, button.task, ui)
        }.onFailure { logError("Unable to resolve the current mark-read folder", it) }.getOrNull()
        button.setVisible(confirm != null)
        if (open) confirm?.invoke()
    }
}
