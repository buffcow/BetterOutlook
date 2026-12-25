package io.github.buffcow.betteroutlook.dexkit

import io.github.buffcow.betteroutlook.logError
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Identifies the Compose primitives used by Outlook's feed and native settings dialogs.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 10:24</p>
 */
internal class SettingsTargets(loader: ClassLoader, resolver: DexKitResolver) {
    val titleText: Method = loader.loadClass("com.microsoft.office.outlook.settingsui.compose.ui.SettingsListItemKt")
        .declaredMethods.single { with(it) { name.startsWith("SettingsTitleText-") && parameterCount == 7 } }
    private val modifier = titleText.parameterTypes[1]
    private val composer = titleText.parameterTypes[4]

    val column = resolver.method("settings.column.v1", {
        Modifier.isStatic(modifiers) && returnType == Void.TYPE && parameterTypes.run {
            size == 13 && this[0] == modifier && this[3] == Boolean::class.java &&
                    this[7] == Boolean::class.java && this[9].accepts(1) && this[10] == composer &&
                    takeLast(2).all { it == Int::class.java }
        }
    }) {
        feedCall("FeedItems", 13) { this[0] == modifier.name && this[3] == "boolean" && this[10] == composer.name }
    }

    val item = resolver.method("settings.item.v1", {
        declaringClass.isInterface && !Modifier.isStatic(modifiers) && returnType == Void.TYPE && parameterTypes.run {
            size == 3 && this[0] == Any::class.java && this[1] == Any::class.java && this[2].accepts(3)
        }
    }) {
        feedCall("FeedItems", 3) {
            this[0] == "java.lang.Object" && this[1] == "java.lang.Object" &&
                    runCatching { loader.loadClass(this[2]).accepts(3) }.getOrDefault(false)
        }
    }

    val text = resolver.method("settings.text.v1", {
        Modifier.isStatic(modifiers) && returnType == Void.TYPE && parameterTypes.run {
            size == 21 && this[0] == String::class.java && this[1] == modifier && this[17] == composer &&
                    joinToString(" ") { if (it.isPrimitive) it.name else "_" } ==
                    "_ _ long long _ _ _ long _ _ long int boolean int int _ _ _ int int int"
        }
    }) {
        feedCall("FilteredEmpty", 21) {
            this[0] == "java.lang.String" && this[1] == modifier.name && this[17] == composer.name
        }
    }

    val emptyModifier = runCatching {
        resolver.field("settings.modifier.v1", {
            Modifier.isStatic(modifiers) && declaringClass == type && modifier.isAssignableFrom(type)
        }) {
            feedMethods("FilteredEmpty").flatMap { it.usingFields }.map { it.field }
                .distinctBy { it.descriptor }.single {
                    it.className == it.typeName && modifier.isAssignableFrom(loader.loadClass(it.typeName))
                }.descriptor
        }
    }.onFailure { logError("Unable to resolve the default Compose modifier", it) }.getOrNull()

    private fun Class<*>.accepts(arity: Int) = isInterface && methods.any {
        it.name == "invoke" && it.parameterCount == arity
    }

    private fun DexKitBridge.feedMethods(prefix: String): List<MethodData> =
        requireNotNull(getClassData("com.microsoft.office.outlook.today.ui.myoutlook.MyOutlookFeedListKt"))
            .methods.filter { it.name.startsWith(prefix) }

    private fun DexKitBridge.feedCall(prefix: String, count: Int, matches: List<String>.() -> Boolean): String =
        feedMethods(prefix).flatMap { it.invokes }.distinctBy { it.descriptor }.single {
            it.paramCount == count && it.returnTypeName == "void" && it.paramTypeNames.matches()
        }.descriptor
}
