package io.github.buffcow.betteroutlook.hook.activity

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.SystemClock
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.logError
import java.util.WeakHashMap

/**
 * Creates module pages inside a private, standard-launch Outlook component. The explicit
 * action is the entire route, so recreation needs no module Parcelable or originating Activity.
 * Normal launches of the same component must still go through Outlook's own factory.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:28</p>
 */
internal class ActivityProxyHook(
    private val hooks: HookRegistry,
    routes: Map<String, (ActivityProxyHook) -> Activity>,
) : HookInstaller() {
    private val factories = routes.toMap()
    private val pages = WeakHashMap<Activity, String>()
    private val pending = mutableMapOf<String, Long>()
    private var installed = false
    private var stopped = false

    override fun install() {
        val create = Instrumentation::class.java.getDeclaredMethod(
            "newActivity", ClassLoader::class.java, String::class.java, Intent::class.java,
        )
        hooks.intercept("settings.activity.create", create) { chain ->
            if (chain.args[1] != SHELL) return@intercept chain.proceed()
            val intent = chain.args[2] as? Intent
            val route = intent?.takeIf { it.component == component }?.action
            if (route == null) return@intercept chain.proceed()
            instantiate(route) ?: chain.proceed()
        }
        synchronized(this) { installed = true }
    }

    @Synchronized
    private fun instantiate(route: String): Activity? {
        if (stopped) return null
        val factory = factories[route] ?: return null
        pending.remove(route)
        return runCatching { factory(this).also { pages[it] = route } }
            .onFailure { logError("Unable to instantiate settings page", it) }.getOrNull()
    }

    /** Returns false when the caller should use its compatibility fallback. */
    fun start(owner: Activity, route: String): Boolean {
        if (owner.run { isFinishing || isDestroyed }) return true
        synchronized(this) {
            if (stopped) return true
            if (!installed || route !in factories) return false
            val now = SystemClock.uptimeMillis()
            if ((pending[route] ?: 0L) > now) return true
            // A launch silently dropped by the host must not block hot reload indefinitely.
            pending[route] = now + LAUNCH_TIMEOUT_MS
        }
        return runCatching {
            with(owner.packageManager.getActivityInfo(component, 0)) {
                check(enabled && !exported && processName == component.packageName)
                check(launchMode == ActivityInfo.LAUNCH_MULTIPLE && targetActivity == null)
            }
            owner.startActivity(Intent(route).setComponent(component))
            true
        }.getOrElse {
            synchronized(this) { pending.remove(route) }
            logError("Unable to launch private settings component", it)
            false
        }
    }

    @Synchronized
    fun release(page: Activity) {
        val route = pages.remove(page) ?: return
        if (page.isChangingConfigurations && !page.isFinishing) {
            pending[route] = SystemClock.uptimeMillis() + LAUNCH_TIMEOUT_MS
        }
    }

    @Synchronized
    fun stopIfIdle(stopOthers: () -> Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (pages.isNotEmpty() || pending.values.any { it > now } || !stopOthers()) return false
        stopped = true
        return true
    }

    private companion object {
        const val SHELL = "com.microsoft.office.outlook.today.ui.settings.OutlookTodaySettingsActivity"
        val component = ComponentName("com.microsoft.office.outlook", SHELL)
        const val LAUNCH_TIMEOUT_MS = 15_000L
    }
}
