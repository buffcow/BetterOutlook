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
internal class SettingsTargets(private val loader: ClassLoader, resolver: DexKitResolver) {
    val titleText: Method = loader.loadClass(ITEMS)
        .declaredMethods.single { with(it) { name.startsWith("SettingsTitleText-") && parameterCount == 7 } }
    private val modifier = titleText.parameterTypes[1]
    private val composer = titleText.parameterTypes[4]

    val column = resolver.method(
        "settings.column.v1",
        {
            Modifier.isStatic(modifiers) && returnType == Void.TYPE && parameterTypes.run {
                size == 13 && this[0] == modifier && this[3] == Boolean::class.java &&
                        this[7] == Boolean::class.java && this[9].accepts(1) && this[10] == composer &&
                        takeLast(2).all { it == Int::class.java }
            }
        },
        columnFrom(FEED, "FeedItems"),
        columnFrom(APPS, "MicrosoftApps"),
        columnFrom(MAIL, "ConversationList"),
    )

    val item = resolver.method(
        "settings.item.v1",
        {
            declaringClass.isInterface && !Modifier.isStatic(modifiers) && returnType == Void.TYPE &&
                    parameterTypes.run {
                        size == 3 && this[0] == Any::class.java && this[1] == Any::class.java && this[2].accepts(3)
                    }
        },
        itemFrom(FEED, "FeedItems"),
        itemFrom(MAIL, "separatedConversationItems"),
        itemFrom(MAIL, "ConversationList"),
    )

    val text = resolver.method(
        "settings.text.v1",
        {
            Modifier.isStatic(modifiers) && returnType == Void.TYPE && parameterTypes.run {
                size == 21 && this[0] == String::class.java && this[1] == modifier && this[17] == composer &&
                        joinToString(" ") { if (it.isPrimitive) it.name else "_" } ==
                        "_ _ long long _ _ _ long _ _ long int boolean int int _ _ _ int int int"
            }
        },
        textFrom(FEED, "FilteredEmpty"),
        textFrom(ITEMS, "SettingsListItemCheckbox"),
        textFrom(APPS, "MicrosoftAppItem"),
    )

    val emptyModifier = runCatching {
        resolver.field(
            "settings.modifier.v1",
            { Modifier.isStatic(modifiers) && declaringClass == type && modifier.isAssignableFrom(type) },
            modifierFrom(FEED, "FilteredEmpty"),
            modifierFrom(ITEMS, "SettingsListItemFooter"),
            modifierFrom(APPS, "MicrosoftApps"),
        )
    }.onFailure { logError("Unable to resolve the default Compose modifier", it) }.getOrNull()

    private fun Class<*>.accepts(arity: Int) = isInterface && methods.any {
        it.name == "invoke" && it.parameterCount == arity
    }

    private fun columnFrom(owner: String, prefix: String) = callFrom(owner, prefix, 13) {
        this[0] == modifier.name && this[3] == "boolean" && this[10] == composer.name
    }

    private fun itemFrom(owner: String, prefix: String) = callFrom(owner, prefix, 3) {
        this[0] == "java.lang.Object" && this[1] == "java.lang.Object" &&
                runCatching { loader.loadClass(this[2]).accepts(3) }.getOrDefault(false)
    }

    private fun textFrom(owner: String, prefix: String) = callFrom(owner, prefix, 21) {
        this[0] == "java.lang.String" && this[1] == modifier.name && this[17] == composer.name
    }

    private fun modifierFrom(owner: String, prefix: String) = DexKitFinder("$owner.$prefix") {
        callers(owner, prefix).flatMap { it.usingFields }.map { it.field }
            .distinctBy { it.descriptor }.singleOrNull {
                it.className == it.typeName && modifier.isAssignableFrom(loader.loadClass(it.typeName))
            }?.descriptor
    }

    private fun DexKitBridge.callers(owner: String, prefix: String): List<MethodData> =
        getClassData(owner)?.methods.orEmpty().filter { it.name.startsWith(prefix) }

    private fun callFrom(
        owner: String,
        prefix: String,
        count: Int,
        matches: List<String>.() -> Boolean,
    ) = DexKitFinder("$owner.$prefix") {
        callers(owner, prefix).flatMap { it.invokes }.distinctBy { it.descriptor }.singleOrNull {
            it.paramCount == count && it.returnTypeName == "void" && it.paramTypeNames.matches()
        }?.descriptor
    }

    private companion object {
        const val FEED = "com.microsoft.office.outlook.today.ui.myoutlook.MyOutlookFeedListKt"
        const val APPS = "com.microsoft.office.outlook.settingsui.compose.MicrosoftAppsKt"
        const val MAIL = "com.microsoft.office.outlook.ui.mail.conversation.list.ConversationListKt"
        const val ITEMS = "com.microsoft.office.outlook.settingsui.compose.ui.SettingsListItemKt"
    }
}
