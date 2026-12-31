package io.github.buffcow.betteroutlook

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.Process
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.hook.InboxAdsHook
import io.github.buffcow.betteroutlook.hook.MessageScrollingHook
import io.github.buffcow.betteroutlook.hook.PreferMarkReadHook
import io.github.buffcow.betteroutlook.hook.SpamUnreadHook
import io.github.buffcow.betteroutlook.hook.markread.MarkAllReadHook
import io.github.buffcow.betteroutlook.hook.mipush.MiPushMatchHook
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.SettingsHook
import io.github.buffcow.betteroutlook.hook.translation.MailTranslationHook
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * @author qingyu
 * <p>Create on 2026/07/27 14:30</p>
 */
class MainModule : XposedModule() {

    private var processName: String? = null
    private var markAllReadHook: MarkAllReadHook? = null
    private var miPushMatchHook: MiPushMatchHook? = null
    private var settingsHook: SettingsHook? = null
    private var translationHook: MailTranslationHook? = null
    private var activeDescriptors: DexKitResolver.Snapshot? = null

    @Volatile
    private var outlookClassLoader: ClassLoader? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        super.onModuleLoaded(param)
        initialize(param)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        super.onPackageReady(param)
        if (!shouldInstallHooks(param)) {
            return
        }
        logPackageReady(param)
        installHooks(param.classLoader, info = param.applicationInfo)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        val loader = outlookClassLoader ?: return false
        if (getApiVersion() < API_102 || processName != OUTLOOK_PACKAGE) return false
        val snapshot = activeDescriptors ?: return false

        // The old loader still owns libdexkit during onHotReloaded. Check the same disk cache
        // the new generation will see before retiring any callbacks or stopping any workers.
        val reusable = runCatching {
            DexKitResolver(loader, loader.outlookApplication().applicationInfo, allowScan = false).use {
                it.canRestore(snapshot)
            }
        }.onFailure { logError("Unable to verify DexKit targets before hot reload", it) }.getOrDefault(false)
        if (!reusable) {
            logDebug("Hot reload declined: DexKit targets need a cold start")
            return false
        }

        // Keep the active generation until Outlook's confirmation callbacks have been released.
        val settings = settingsHook ?: return false
        val translation = translationHook ?: return false
        if (!settings.stopIfIdle { translation.stopIfIdle { markAllReadHook?.stop() != false } }) {
            logDebug("Hot reload declined: settings, translation or mark-read confirmation is still active")
            return false
        }
        miPushMatchHook?.stop()
        miPushMatchHook = null
        translationHook = null
        settingsHook = null
        markAllReadHook = null
        // Only pass Outlook's loader. Objects from this module would retain the old generation.
        param.setSavedInstanceState(loader)
        return true
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        if (getApiVersion() < API_102) return

        // The framework skips the startup callbacks. The default reload callback unhooks everything.
        initialize(param)
        with(param) {
            val loader = savedInstanceState as? ClassLoader
            val oldHooks = oldHookHandles
            if (processName != OUTLOOK_PACKAGE || loader == null) {
                HookRegistry(oldHooks).removeObsoleteHooks()
                logError("Missing Outlook process or class loader on hot reload, restart Outlook")
                return
            }
            logDebug("Hot reload: pid=${Process.myPid()}, oldHooks=${oldHooks.size}")
            installHooks(loader, oldHooks)
        }
    }

    private fun initialize(param: XposedModuleInterface.ModuleLoadedParam) {
        xposedModule = this
        processName = param.processName
    }

    private fun shouldInstallHooks(
        param: XposedModuleInterface.PackageReadyParam,
    ): Boolean {
        return param.run {
            if (!isFirstPackage || packageName != OUTLOOK_PACKAGE) {
                return@run false
            }
            if (this@MainModule.processName != OUTLOOK_PACKAGE) {
                logDebug("skipped process: ${this@MainModule.processName}")
                return@run false
            }
            true
        }
    }

    private fun logPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        param.run {
            logDebug(
                "Target package ready: package=$packageName, " +
                        "process=${this@MainModule.processName}, " +
                        "pid=${Process.myPid()}, " +
                        "module=${System.identityHashCode(this@MainModule)}, " +
                        "classLoader=${System.identityHashCode(classLoader)}",
            )
        }
    }

    private fun installHooks(
        classLoader: ClassLoader,
        oldHooks: List<HookHandle> = emptyList(),
        info: ApplicationInfo? = null,
    ) {
        val hooks = HookRegistry(oldHooks)
        var activeResolver: DexKitResolver? = null
        try {
            val settings = FeatureSettings(classLoader)
            // Only package startup provides ApplicationInfo. Reload never loads the native library.
            val host = info ?: runCatching { classLoader.outlookApplication().applicationInfo }
                .onFailure { logError("Unable to locate the Outlook cache during hot reload", it) }.getOrNull()
            val resolver = DexKitResolver(classLoader, host, allowScan = info != null)
            activeResolver = resolver
            installHookSafely(InboxAdsHook(classLoader, hooks, settings, resolver))
            installHookSafely(PreferMarkReadHook(classLoader, hooks, settings))
            installHookSafely(MessageScrollingHook(classLoader, hooks, settings))
            miPushMatchHook = MiPushMatchHook(classLoader, hooks, settings, resolver).also(::installHookSafely)
            val markRead = MarkAllReadHook(classLoader, hooks, settings, resolver)
            markAllReadHook = markRead.also(::installHookSafely)
            val spam = SpamUnreadHook(classLoader, hooks, settings, markRead::scheduleRefresh).also(::installHookSafely)
            val translation = MailTranslationHook(classLoader, hooks, settings) { bar ->
                settingsHook?.openTranslation(bar)
            }
            translationHook = translation.also(::installHookSafely)
            settingsHook = SettingsHook(
                classLoader, hooks, settings, resolver, markRead::onSettingChanged, spam::onSettingChanged,
                translation::onSettingChanged,
            ).also(::installHookSafely)
        } finally {
            activeResolver?.run {
                close()
                activeDescriptors = snapshot()
            }
            hooks.removeObsoleteHooks()
        }
        // Publish only after installation so a reload cannot take over during startup.
        outlookClassLoader = classLoader
    }

    private fun installHookSafely(installer: HookInstaller) {
        runCatching(installer::install).onFailure {
            logError("${installer.javaClass.simpleName} hook installation failed; ignored", it)
        }
    }

    companion object {
        private const val OUTLOOK_PACKAGE = "com.microsoft.office.outlook"
    }
}

internal lateinit var xposedModule: XposedModule
    private set

/** Resolves the host application after AttachContextStep publishes it. A failed lookup can be retried. */
internal fun ClassLoader.outlookApplication(): Application =
    loadClass("com.microsoft.office.outlook.perfkv.PerfKV")
        .findMethod("getApplication").invokeUnwrapped(null) as Application
