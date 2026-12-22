package io.github.buffcow.betteroutlook.hook

import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError

/**
 * Prefers Outlook's Mark as Read action for mixed selections in mail lists and search results.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/22 17:18</p>
 */
internal class PreferMarkReadHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
) : HookInstaller() {

    override fun install() = with(loader) {
        val markRead = loadClass("${ACTIONS}MarkAsReadActionBarContribution")
        val markUnread = loadClass("${ACTIONS}MarkAsUnreadActionBarContribution")
        val base = loadClass("${ACTIONS}AbstractItemStateConditionalActionBarContribution")
        val (visible, host, activeSelection) = with(base) {
            Triple(findMethod("isVisible", 1), findMethod("getHost"), findMethod("activeSelectionOrNull", 1))
        }
        val (selection, target) = with(activeSelection) {
            returnType.findMethod("getSelection") to parameterTypes.single().findMethod("getActionTarget")
        }
        val isRead = markRead.findMethod("isItemStateApplicable", 2).parameterTypes.first().findMethod("isRead")

        fun isMixedSelection(action: Any): Boolean {
            val owner = host.invokeUnwrapped(action) ?: return false
            when ((target.invokeUnwrapped(owner) as? Enum<*>)?.name) {
                "MessageListSelectionMode", "SearchMailListSelectionMode" -> Unit
                else -> return false
            }
            val state = activeSelection.invokeUnwrapped(action, owner) ?: return false
            val items = selection.invokeUnwrapped(state) as? Collection<*> ?: return false
            if (items.size < 2) return false
            with(items.iterator()) {
                val firstRead = isRead.invokeUnwrapped(next()) as Boolean
                while (hasNext()) {
                    if (isRead.invokeUnwrapped(next()) != firstRead) return true
                }
            }
            return false
        }

        // The shared suspend method also controls unrelated actions. Only complete it directly
        // for these two buttons. Outlook still checks eligibility and executes the selected action.
        hooks.intercept("mail.selection.preferMarkRead", visible) { chain ->
            val action = chain.thisObject ?: return@intercept chain.proceed()
            val show = when (action.javaClass) {
                markRead -> true
                markUnread -> false
                else -> return@intercept chain.proceed()
            }
            val preferRead = runCatching {
                settings.preferMarkRead && isMixedSelection(action)
            }.onFailure { logError("Unable to inspect the mail selection", it) }.getOrDefault(false)
            if (preferRead) show else chain.proceed()
        }
        logDebug("Installed Mark as Read preference for mixed selections")
    }

    private companion object {
        const val ACTIONS = "com.microsoft.office.outlook.mailui.actions.contributions.dynamicactionbar."
    }
}
