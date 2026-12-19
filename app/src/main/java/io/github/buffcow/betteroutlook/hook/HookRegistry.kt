package io.github.buffcow.betteroutlook.hook

import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.xposedModule
import io.github.libxposed.api.XposedInterface.API_102
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Executable

/**
 * Installs one generation of hooks and tracks old handles until replacement or removal.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/19 17:08</p>
 */
internal class HookRegistry(oldHooks: List<HookHandle>) {

    private val remaining = oldHooks.toMutableList()

    fun intercept(hookId: String, target: Executable, hooker: Hooker): HookHandle {
        with(xposedModule) {
            if (getApiVersion() < API_102) {
                return hook(target).intercept(hooker)
            }

            // IDs are scoped to an executable. A changed target needs a new registration.
            val index = remaining.indexOfFirst { handle ->
                with(handle) { id == hookId && executable == target }
            }
            if (index >= 0) {
                val replacement = try {
                    remaining[index].replaceHook(hooker)
                } catch (error: IllegalStateException) {
                    // A stale handle can no longer be replaced. The same ID still prevents duplicates.
                    logError("Stale handle for $hookId, registering by ID", error)
                    null
                }
                remaining.removeAt(index)
                if (replacement != null) {
                    logDebug("Atomically replaced hook $hookId")
                    return replacement
                }
            }
            return hook(target).setId(hookId).intercept(hooker)
        }
    }

    fun removeObsoleteHooks() {
        remaining.forEach { handle ->
            runCatching(handle::unhook).onFailure {
                logError("Failed to remove old hook on ${handle.executable}", it)
            }
        }
        remaining.clear()
    }
}
