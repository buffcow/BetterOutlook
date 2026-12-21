package io.github.buffcow.betteroutlook.hook.markread

import android.content.Context
import android.util.AttributeSet
import android.view.View
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * Hosts Outlook's themed confirmation in the mail list window and uses the tab's
 * ViewModelProvider to run the same confirmed action as the folder menu.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 16:25</p>
 */
internal class NativeMarkReadPrompt(loader: ClassLoader, list: Class<*>) {
    private val composeView = loader.loadClass("androidx.compose.ui.platform.ComposeView")
    private val create = composeView.getConstructor(Context::class.java, AttributeSet::class.java)
    private val setContent = composeView.findMethod("setContent", 1)
    private val disposeComposition = composeView.findMethod("disposeComposition")
    private val theme = loader.loadClass("com.microsoft.office.outlook.uicomposekit.theme.OutlookThemeKt")
        .findMethod("OutlookTheme", 3)
    private val dialog = loader.loadClass(
        "com.microsoft.office.outlook.mailui.actions.composable.MarkFolderReadConfirmDialogKt"
    ).findMethod("MarkFolderReadConfirmDialog", 9)
    private val viewModel = loader.loadClass(
        "com.microsoft.office.outlook.mailui.actions.composable.MarkFolderReadDialogViewModel"
    )
    private val confirm = viewModel.findMethod("confirmMarkRead", 1)
    private val provider = list.findMethod("getTabViewModelProvider")
    private val getModel = provider.returnType.declaredMethods.single { method ->
        with(method) {
            !Modifier.isStatic(modifiers) && parameterTypes.contentEquals(arrayOf(Class::class.java)) &&
                    returnType.isAssignableFrom(viewModel)
        }
    }.apply { isAccessible = true }

    // Outlook ships its own Kotlin runtime. Discover its Unit singleton and function types
    // from the compiled dialog instead of passing module lambdas across class loaders.
    private val unit = dialog.declaringClass.findMethod($$"MarkFolderReadConfirmDialog$lambda$0", 5)
        .returnType.run {
            fields.single { it.type == this && Modifier.isStatic(it.modifiers) }.get(null)
        }

    fun createHost(context: Context): View = (create.newInstance(context, null) as View).apply {
        // Keep the temporary composition's saved-state key separate from Outlook's other views.
        id = View.generateViewId()
        isSaveEnabled = false
    }

    fun dispose(host: View) {
        disposeComposition.invokeUnwrapped(host)
    }

    fun render(
        host: View,
        fragment: Any,
        account: Any,
        inbox: Boolean,
        name: String,
        target: Any,
        finish: (Boolean) -> Boolean,
    ) {
        val model = requireNotNull(getModel.invokeUnwrapped(provider.invokeUnwrapped(fragment), viewModel))
        val actionType = dialog.parameterTypes[3]
        val onConfirm = callback(actionType) {
            runCatching {
                if (finish(true)) confirm.invokeUnwrapped(model, target)
            }.onFailure { logError("Unable to confirm mark as read", it) }
        }
        val onDismiss = callback(actionType) { finish(false) }
        val contentType = setContent.parameterTypes.single()
        val content = callback(contentType) { args ->
            // Match MailDrawerFragment.m1 in 5.2648.2. Mask 32 supplies the default Modifier.
            dialog.invokeUnwrapped(null, account, inbox, name, onConfirm, onDismiss, null, args[0], 0, 32)
        }
        val themed = callback(contentType) { args ->
            theme.invokeUnwrapped(null, content, args[0], 0)
        }
        setContent.invokeUnwrapped(host, themed)
    }

    private fun callback(type: Class<*>, block: (Array<out Any?>) -> Unit): Any {
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> {
                    block(args ?: emptyArray())
                    unit
                }

                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "BetterOutlook mark-read callback"
                else -> error("Unexpected callback method: " + method.name)
            }
        }
    }
}
