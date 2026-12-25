package io.github.buffcow.betteroutlook.dexkit

import android.content.res.ColorStateList
import android.view.Menu
import android.view.MenuItem
import io.github.buffcow.betteroutlook.logError
import org.luckypray.dexkit.result.FieldUsingType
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
internal class ClassicToolbarTargets(type: Class<*>, resolver: DexKitResolver) {
    private val fields = type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
    val host: Field = fields.single {
        it.type.name == "com.microsoft.office.outlook.platform.sdk.host.ToolbarMenuContributionHost"
    }.apply { isAccessible = true }
    val entries: Field = fields.single { Map::class.java.isAssignableFrom(it.type) }.apply { isAccessible = true }

    private val listenerType = MenuItem.OnMenuItemClickListener::class.java
    val listener: Constructor<out Any?> = resolver.type("toolbar.listener.v1", {
        listenerType.isAssignableFrom(this) && getConstructor(type).parameterCount == 1
    }) {
        // The composer constructs a menu callback which in turn installs the click listener.
        val callback = requireNotNull(getClassData(type)).methods
            .filter { it.paramTypeNames.firstOrNull() == Menu::class.java.name }
            .flatMap { it.invokes }.single {
                it.isConstructor && it.paramTypeNames.take(2) == listOf(type.name, Menu::class.java.name)
            }
        val loader = requireNotNull(type.classLoader)
        requireNotNull(getClassData(callback.className)).methods.filter { it.name == "invoke" }
            .flatMap { it.invokes }.distinctBy { it.descriptor }.single {
                it.isConstructor && it.paramTypeNames == listOf(type.name) &&
                        listenerType.isAssignableFrom(loader.loadClass(it.className))
            }.descriptor.substringBefore("->")
    }.getConstructor(type)

    val tint = runCatching {
        resolver.field("toolbar.tint.v1", {
            declaringClass == host.declaringClass && this.type == ColorStateList::class.java &&
                    !Modifier.isStatic(modifiers)
        }) {
            // The full constructor stores the normal icon tint first, then the overflow tint.
            val colors = List(2) { ColorStateList::class.java.name }
            val constructor = requireNotNull(getClassData(type)).methods.single {
                it.isConstructor && it.paramTypeNames.takeLast(2) == colors
            }
            constructor.usingFields.filter {
                it.usingType == FieldUsingType.Write && it.field.className == type.name &&
                        it.field.typeName == ColorStateList::class.java.name
            }.also { check(it.size == 2) }.first().field.descriptor
        }
    }.onFailure { logError("Unable to resolve the classic toolbar icon tint", it) }.getOrNull()
}
