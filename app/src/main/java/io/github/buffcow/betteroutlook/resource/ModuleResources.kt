package io.github.buffcow.betteroutlook.resource

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.xposedModule

/**
 * Resolves BetterOutlook strings for one Outlook UI using the host's configuration.
 * Module IDs must be resolved before passing text to views owned by Outlook.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 17:16</p>
 */
internal class ModuleResources private constructor(private val resources: Resources) {
    operator fun get(@StringRes id: Int): String = getString(id)

    fun getString(@StringRes id: Int, vararg args: Any): String = runCatching {
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
    }.getOrElse {
        logError("Unable to resolve module string 0x${id.toString(16)}", it)
        Resources.getSystem().getString(android.R.string.unknownName)
    }

    companion object {
        // Both startup and onHotReloaded install a fresh xposedModule. Never retain an APK
        // path, a host Activity or a resource table across UI sessions or module generations.
        fun from(host: Context): ModuleResources = with(host) {
            val configuration = Configuration(resources.configuration)
            ModuleResources(packageManager.getResourcesForApplication(xposedModule.moduleApplicationInfo, configuration))
        }
    }
}
