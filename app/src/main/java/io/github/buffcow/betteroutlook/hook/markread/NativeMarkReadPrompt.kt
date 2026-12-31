package io.github.buffcow.betteroutlook.hook.markread

import android.view.View
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.OutlookCompose
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Modifier

/**
 * Hosts Outlook's themed confirmation in the mail list window and uses the tab's
 * ViewModelProvider to run the same confirmed action as the folder menu.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 16:25</p>
 */
internal class NativeMarkReadPrompt(loader: ClassLoader, list: Class<*>, resolver: DexKitResolver) {
    private val dialog = loader.loadClass(
        "com.microsoft.office.outlook.mailui.actions.composable.MarkFolderReadConfirmDialogKt"
    ).findMethod("MarkFolderReadConfirmDialog", 9)
    private val viewModel = loader.loadClass(
        "com.microsoft.office.outlook.mailui.actions.composable.MarkFolderReadDialogViewModel"
    )
    private val confirm = viewModel.findMethod("confirmMarkRead", 1)
    private val provider = list.findMethod("getTabViewModelProvider")
    private val getModel = resolver.declaredMethod("markRead.getModel.v1", listOf(provider.returnType), 1) {
        !Modifier.isStatic(modifiers) && parameterTypes[0] == Class::class.java && returnType.isAssignableFrom(viewModel)
    }
    private val content = resolver.lambda("markRead.content.v1", dialog.declaringClass, dialog.name, 5) {
        !returnType.isPrimitive && parameterTypes.run {
            this[0] == Boolean::class.java && this[1] == Boolean::class.java && this[2] == String::class.java &&
                    this[3] == dialog.parameterTypes[6] && this[4] == Int::class.java
        }
    }

    val compose = OutlookCompose(loader, content.returnType, resolver)

    fun render(
        host: View,
        fragment: Any,
        account: Any,
        inbox: Boolean,
        name: String,
        target: Any,
        finish: (Boolean) -> Boolean,
    ) = with(compose) {
        val model = requireNotNull(getModel.invokeUnwrapped(provider.invokeUnwrapped(fragment), viewModel))
        val actionType = dialog.parameterTypes[3]
        val onConfirm = callback(actionType) {
            runCatching {
                if (finish(true)) confirm.invokeUnwrapped(model, target)
            }.onFailure { logError("Unable to confirm mark as read", it) }
        }
        val onDismiss = callback(actionType) { finish(false) }
        compose.render(host) { composer ->
            // Match MailDrawerFragment.m1 in 5.2648.2. Mask 32 supplies the default Modifier.
            dialog.invokeUnwrapped(null, account, inbox, name, onConfirm, onDismiss, null, composer, 0, 32)
        }
    }
}
