package io.github.buffcow.betteroutlook.hook

import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Blocks native inbox ad placement and fetching in Outlook's conversation list.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/19 17:02</p>
 */
internal class InboxAdsHook(
    private val classLoader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val resolver: DexKitResolver,
) : HookInstaller() {

    override fun install() {
        // Outlook obfuscates both dependencies. Limit lookup to the ad view model's own services.
        val services = classLoader.loadClass("${ADS_PACKAGE}ConversationListAdsViewModel")
            .declaredConstructors.single { !it.isSynthetic }
            .parameterTypes
            .filter { it.name.startsWith(ADS_PACKAGE) }
            .distinct()

        // AdPolicyChecker.d(isInbox, isFolderEmpty, focusEnabled, focused) in 5.2648.2.
        block("placement", services) {
            returnType == Boolean::class.javaPrimitiveType &&
                    parameterTypes.all { it == Boolean::class.javaPrimitiveType }
        }

        // AdManager.fetchAdIfRequired is a suspend function. False is its immediate no-fetch result.
        block("fetch", services) {
            val (source, limit, trigger, continuation) = parameterTypes
            returnType == Any::class.java &&
                    source.isEnum && limit == Int::class.javaPrimitiveType && trigger.isEnum &&
                    continuation.getMethod("resumeWith", Any::class.java).returnType == Void.TYPE
        }
    }

    private fun block(label: String, services: List<Class<*>>, matches: Method.() -> Boolean) {
        runCatching {
            val hookId = "inbox.ads.$label"
            val target = resolver.declaredMethod("$hookId.v1", services, 4) {
                Modifier.isPublic(modifiers) && !Modifier.isStatic(modifiers) && matches()
            }
            val handle = hooks.intercept(hookId, target) { chain ->
                if (settings.blockAds) false else chain.proceed()
            }
            logDebug("Installed inbox ad $label hook on ${handle.executable}")
        }.onFailure {
            logError("Failed to install inbox ad $label hook", it)
        }
    }

    private companion object {
        const val ADS_PACKAGE = "com.acompli.acompli.ads."
    }
}
