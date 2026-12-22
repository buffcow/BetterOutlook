package io.github.buffcow.betteroutlook.hook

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
) : HookInstaller() {

    override fun install() {
        // Outlook obfuscates both dependencies. Limit lookup to the ad view model's own services.
        val candidates = classLoader.loadClass("${ADS_PACKAGE}ConversationListAdsViewModel")
            .declaredConstructors.single { !it.isSynthetic }
            .parameterTypes
            .filter { it.name.startsWith(ADS_PACKAGE) }
            .distinct()
            .flatMap { it.declaredMethods.asList() }
            .filter { method ->
                with(method) {
                    parameterCount == 4 && Modifier.isPublic(modifiers) && !Modifier.isStatic(modifiers)
                }
            }

        // AdPolicyChecker.d(isInbox, isFolderEmpty, focusEnabled, focused) in 5.2648.2.
        block("placement", candidates) {
            returnType == Boolean::class.javaPrimitiveType &&
                    parameterTypes.all { it == Boolean::class.javaPrimitiveType }
        }

        // AdManager.fetchAdIfRequired is a suspend function. False is its immediate no-fetch result.
        block("fetch", candidates) {
            val (source, limit, trigger, continuation) = parameterTypes
            returnType == Any::class.java &&
                    source.isEnum && limit == Int::class.javaPrimitiveType && trigger.isEnum &&
                    continuation.getMethod("resumeWith", Any::class.java).returnType == Void.TYPE
        }
    }

    private fun block(label: String, candidates: List<Method>, matches: Method.() -> Boolean) {
        runCatching {
            val target = candidates.singleOrNull(matches)
                ?: error("Expected a unique inbox ad $label method")
            val handle = hooks.intercept("inbox.ads.$label", target) { chain ->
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
