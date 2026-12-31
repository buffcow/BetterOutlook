package io.github.buffcow.betteroutlook.hook

import android.content.Context
import android.util.AttributeSet
import android.view.View
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * Hosts themed Compose content and adapts Kotlin callbacks to Outlook's class loader.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/21 17:38</p>
 */
internal class OutlookCompose(loader: ClassLoader, unitType: Class<*>, resolver: DexKitResolver) {
    // The settings list entry needs only callback adapters when the Activity proxy is available.
    private val composeView by lazy { loader.loadClass("androidx.compose.ui.platform.ComposeView") }
    private val create by lazy { composeView.getConstructor(Context::class.java, AttributeSet::class.java) }
    private val setContent by lazy { composeView.findMethod("setContent", 1) }
    private val disposeComposition by lazy { composeView.findMethod("disposeComposition") }
    private val theme by lazy {
        loader.loadClass("com.microsoft.office.outlook.uicomposekit.theme.OutlookThemeKt")
            .findMethod("OutlookTheme", 3)
    }

    // Outlook ships its own Kotlin runtime. Discover its Unit singleton and function types
    // from the compiled dialog instead of passing module lambdas across class loaders.
    private val singleton = resolver.declaredField("compose.unit.v1", unitType) { type, modifiers ->
        type == unitType && Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers)
    }
    val unit: Any by lazy { requireNotNull(singleton.get(null)) }

    fun createHost(context: Context): View = (create.newInstance(context, null) as View).apply {
        // Keep the temporary composition's saved-state key separate from Outlook's other views.
        id = View.generateViewId()
        isSaveEnabled = false
    }

    fun dispose(host: View) {
        disposeComposition.invokeUnwrapped(host)
    }

    fun render(host: View, draw: (composer: Any) -> Unit) {
        val type = setContent.parameterTypes.single()
        val content = callback(type) { draw(requireNotNull(it[0])) }
        val themed = callback(type) { theme.invokeUnwrapped(null, content, it[0], 0) }
        setContent.invokeUnwrapped(host, themed)
    }

    fun callback(type: Class<*>, block: (Array<out Any?>) -> Unit): Any = function(type) {
        block(it)
        unit
    }

    fun function(type: Class<*>, block: (Array<out Any?>) -> Any): Any {
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> block(args ?: emptyArray())
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "BetterOutlook callback"
                else -> error("Unexpected callback method: " + method.name)
            }
        }
    }
}
