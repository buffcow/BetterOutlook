package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.content.ContextWrapper
import android.view.View
import android.widget.Toast
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.dexkit.SettingsTargets
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.hook.OutlookCompose
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import java.util.WeakHashMap

/**
 * Adds a native More entry to the root settings list and handles clicks only on that entry.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 17:39</p>
 */
internal class SettingsHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val resolver: DexKitResolver,
    private val refreshToolbar: () -> Unit,
    private val refreshFolders: () -> Unit,
    private val refreshTranslation: (FeatureSettings.TranslationChange) -> Unit,
) : HookInstaller() {
    private val entries = WeakHashMap<Activity, Any>()
    private val pages = SettingsPages(settings, refreshToolbar, refreshFolders, refreshTranslation)
    private val proxy = ActivityProxyHook(hooks, pages.routes())
    private var fallbackDialog: Lazy<NativeSettingsDialog>? = null
    private var stopped = false

    override fun install() = with(loader) {
        // Install before resolving the entry so Android can also recreate pages directly.
        runCatching(proxy::install).onFailure { logError("Settings Activity proxy unavailable", it) }
        val layout = loadClass("${PACKAGE}ui.SettingsListLayoutKt")
        val clickId = "settings.click"
        val click = resolver.lambda("$clickId.v1", layout, "SettingsListLayout", 2) {
            !returnType.isPrimitive && parameterTypes.run {
                this[0].name == "${PACKAGE}viewmodels.SettingsBaseViewModel" && this[1].name == "${PACKAGE}Component"
            }
        }
        val compose = OutlookCompose(loader, click.returnType, resolver)
        // Resolve fallback descriptors while the startup resolver is still open. A change to
        // Outlook's dialog implementation must never prevent the Activity entry from working.
        val fallback = runCatching { SettingsTargets(loader, resolver) }
            .onFailure { logError("Settings dialog fallback unavailable", it) }.getOrNull()
        val dialog = lazy {
            NativeSettingsDialog(
                loader, compose, checkNotNull(fallback), settings, refreshToolbar, refreshFolders, refreshTranslation,
            )
        }
        fallbackDialog = dialog
        val destroy = loadClass("com.microsoft.office.outlook.ui.settings.SettingsActivityV2")
            .findMethod("onMAMDestroy")
        val localActivity = loadClass("${PACKAGE}hosts.SettingsHostKt")
            .findMethod($$"access$getLocalActivity", 2)
        val list = loadClass("${PACKAGE}componenthelpers.ComponentManager")
            .findMethod("getComponentList", 5)
        val root = list.parameterTypes[0].getField("SETTINGS")
        val constructor = loadClass("${PACKAGE}SettingComponent")
            .constructors.single { it.parameterCount == 20 }
        val parameters = constructor.parameterTypes
        val more = parameters[0].getField("MORE")
        val drawIcon = loadClass("${PACKAGE}ui.SettingsListItemKt").declaredMethods.singleOrNull { method ->
            with(method) { name.startsWith("SettingsListItemIcon-") && parameterCount == 9 }
        }?.apply { isAccessible = true }

        fun newEntry(owner: Activity): Any {
            val drawable = owner.outlookResourceId("ic_fluent_options_24_regular", "drawable")
            val name = ModuleResources.from(owner)[R.string.app_name]
            val title = compose.function(parameters[1]) { name }
            val icon = if (drawable == 0 || drawIcon == null) null else compose.callback(parameters[8]) { args ->
                // Match the Help entry's default icon size and theme tint.
                drawIcon.invokeUnwrapped(null, drawable, null, false, null, null, 0L, args[0], 0, 62)
            }
            // Kotlin defaults supply native titleContent from titleString, visibility and styling.
            // Only category, titleString, icon and the private deepLinkUri are explicit.
            return constructor.newInstance(
                more.get(null), title, null, null, null, null, null, null, icon, null, false, null,
                "${BuildConfig.APPLICATION_ID}/settings", null, null, null, false, null, 0x3EEFC, null
            )
        }

        hooks.intercept("settings.destroy", destroy) { chain ->
            val owner = chain.thisObject as Activity
            if (dialog.isInitialized()) dialog.value.dismiss(owner)
            try {
                chain.proceed()
            } finally {
                synchronized(entries) { entries.remove(owner) }
            }
        }
        hooks.intercept(clickId, click) { chain ->
            val component = chain.args[1]
            val owner = synchronized(entries) {
                entries.entries.firstOrNull { it.value === component }?.key
            }
            if (owner == null) {
                chain.proceed()
            } else {
                runCatching {
                    if (!proxy.start(owner, SettingsPages.MAIN)) dialog.value.show(owner)
                }
                    .onFailure { logError("Unable to show BetterOutlook settings", it) }
                compose.unit
            }
        }

        // SettingsPane requests this filtered list only when not searching. Leave the cached
        // components, search index and Outlook navigation graph untouched.
        hooks.intercept("settings.more", list) { chain ->
            val result = chain.proceed()
            if (chain.args[0] !== root.get(null) || result !is List<*>) return@intercept result
            runCatching {
                val owner = localActivity.invokeUnwrapped(null, chain.args[2], 0) as? Activity
                    ?: return@runCatching result
                if (!destroy.declaringClass.isInstance(owner) || owner.isDestroyed) return@runCatching result
                val entry = synchronized(entries) {
                    if (stopped) return@runCatching result
                    entries.getOrPut(owner) { newEntry(owner) }
                }
                // SettingsListLayout groups by category, preserving order within each group.
                if (result.any { it === entry }) result else result + entry
            }.getOrElse {
                logError("Unable to add BetterOutlook to More", it)
                result
            }
        }
        logDebug("Installed BetterOutlook settings entry")
    }

    /** Opens the translation page in the task that owns the message, even in multi-window mode. */
    fun openTranslation(anchor: View) {
        if (!anchor.isAttachedToWindow) return
        runCatching {
            val owner = checkNotNull(findOwner(anchor))
            if (!proxy.start(owner, SettingsPages.TRANSLATION)) {
                synchronized(entries) {
                    if (!stopped) checkNotNull(fallbackDialog).value.showTranslation(owner)
                }
            }
        }.onFailure {
            logError("Unable to open translation settings from the message", it)
            val context = anchor.context
            Toast.makeText(context, ModuleResources.from(context)[R.string.settings_open_failed], Toast.LENGTH_SHORT).show()
        }
    }

    private fun findOwner(anchor: View): Activity? {
        // A recycled message body can have an application context inside an Activity-owned column.
        for (view in generateSequence(anchor) { it.parent as? View }) {
            var context = view.context
            while (context is ContextWrapper) {
                if (context is Activity) return context
                val base = context.baseContext
                if (base === context) break
                context = base
            }
        }
        return null
    }

    // The screen remembers our title callback even after the dialog closes. Do not allow a new
    // entry between the reload check and stopping the other hooks, or stop either one on refusal.
    fun stopIfIdle(stopOthers: () -> Boolean): Boolean = synchronized(entries) {
        val dialog = fallbackDialog
        if (dialog != null && dialog.isInitialized() && dialog.value.hasEditors) return@synchronized false
        if (entries.isNotEmpty() || !proxy.stopIfIdle(stopOthers)) return@synchronized false
        stopped = true
        true
    }

    private companion object {
        const val PACKAGE = "com.microsoft.office.outlook.settingsui.compose."
    }
}
