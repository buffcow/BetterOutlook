package io.github.buffcow.betteroutlook.dexkit

import android.graphics.drawable.Drawable
import android.view.Menu
import android.view.MenuItem
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.logError
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Resolves the classic toolbar's contribution fields and Outlook-owned menu listener.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 10:24</p>
 */
internal class ClassicToolbarTargets(private val composer: Class<*>, resolver: DexKitResolver) {
    val host: Field = resolver.declaredField("toolbar.host.v1", composer) { type, modifiers ->
        !Modifier.isStatic(modifiers) &&
                type.name == "com.microsoft.office.outlook.platform.sdk.host.ToolbarMenuContributionHost"
    }
    val entries: Field = resolver.declaredField("toolbar.entries.v1", composer) { type, modifiers ->
        !Modifier.isStatic(modifiers) && Map::class.java.isAssignableFrom(type)
    }

    private val loader = requireNotNull(composer.classLoader)
    val listener = implementation(resolver, "toolbar.listener.v1", MenuItem.OnMenuItemClickListener::class.java, composer)

    // The full constructor stores the normal icon tint first, then the overflow tint.
    // That order is version-specific. Delegate the choice to Outlook's non-overflow branch.
    val renderIcon: ((Any, Any, MenuItem, Drawable) -> Unit)? = runCatching {
        val renderer = implementation(
            resolver, "toolbar.imageTarget.v1",
            loader.loadClass("com.microsoft.office.outlook.platform.sdkmanager.PartnerSdkImageTarget"),
            Boolean::class.java, composer,
            loader.loadClass("com.microsoft.office.outlook.platform.sdk.Image"), MenuItem::class.java,
        )
        val setDrawable = renderer.declaringClass.findMethod("setDrawable", Drawable::class.java)
        fun render(owner: Any, image: Any, item: MenuItem, drawable: Drawable) {
            val target = renderer.newInstance(false, owner, image, item)
            setDrawable.invokeUnwrapped(target, drawable)
        }
        ::render
    }.onFailure { logError("Unable to resolve Outlook's toolbar icon renderer", it) }.getOrNull()

    private fun implementation(
        resolver: DexKitResolver,
        key: String,
        contract: Class<*>,
        vararg parameters: Class<*>,
    ): Constructor<*> {
        val signature = parameters.map { it.name }
        val fromCallback = DexKitFinder("menu callback") {
            // The composer constructs a menu callback which in turn installs the click listener.
            val callback = getClassData(composer)?.methods.orEmpty()
                .filter { it.paramTypeNames.firstOrNull() == Menu::class.java.name }
                .flatMap { it.invokes }.distinctBy { it.descriptor }.singleOrNull {
                    it.isConstructor && it.paramTypeNames.take(2) == listOf(composer.name, Menu::class.java.name)
                } ?: return@DexKitFinder null
            getClassData(callback.className)?.methods.orEmpty().filter { it.name == "invoke" }
                .flatMap { it.invokes }.distinctBy { it.descriptor }.singleOrNull {
                    it.isConstructor && it.paramTypeNames == signature &&
                            contract.isAssignableFrom(loader.loadClass(it.className))
                }?.descriptor?.substringBefore("->")
        }
        val fromContract = DexKitFinder("toolbar interface and constructor") {
            findClass {
                searchPackages(composer.name.substringBeforeLast('.'))
                matcher {
                    addInterface(contract.name)
                    addMethod {
                        name = "<init>"
                        paramTypes(signature)
                    }
                }
            }.singleOrNull()?.descriptor
        }
        return resolver.type(
            key,
            {
                contract.isAssignableFrom(this) && !Modifier.isAbstract(modifiers) &&
                        constructors.any { it.parameterTypes.contentEquals(parameters) }
            },
            fromCallback,
            fromContract,
        ).getConstructor(*parameters)
    }
}
