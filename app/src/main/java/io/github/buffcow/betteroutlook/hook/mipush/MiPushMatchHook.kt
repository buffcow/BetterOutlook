package io.github.buffcow.betteroutlook.hook.mipush

import android.app.NotificationManager
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.buffcow.betteroutlook.dexkit.DexKitFinder
import io.github.buffcow.betteroutlook.dexkit.DexKitResolver
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import org.luckypray.dexkit.result.FieldUsingType
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Dismisses individually matched Mi Push notifications for visible Outlook messages.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/31 09:37</p>
 */
internal class MiPushMatchHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val resolver: DexKitResolver,
) : HookInstaller() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS, ArrayBlockingQueue(32))
    private val matches = MiPushMatcher(loader)
    private val metadata = WeakHashMap<Any, String>()
    private val visible = WeakHashMap<View, Pair<Any, Any>>()

    // Avoid scheduling work for every message on devices that never receive Mi Push deliveries.
    @Volatile
    private var receivedPush = false

    override fun install() {
        val receiver = try {
            loader.loadClass("com.microsoft.office.outlook.push.xiaomi.MiPushMessageReceiver")
        } catch (_: ClassNotFoundException) {
            return
        }
        installMetadataHook()
        installDeliveryHook(receiver)
        installReaderHooks()
        logDebug("Installed Mi Push notification cleanup")
    }

    private fun metadataIdGetter(generate: Method): Method {
        // The SDK posts the metadata ID as message_id, but getMessageId() prefers the envelope ID.
        // Several zero-argument methods named a differ only in their DEX return type.
        val metaType = generate.parameterTypes[1]
        return resolver.method(
            "mipush.metadata.id.v1",
            {
                declaringClass == metaType && !Modifier.isStatic(modifiers) &&
                        parameterCount == 0 && returnType == String::class.java
            },
            DexKitFinder("required metadata ID read by generateMessage") {
                val methods = getClassData(metaType)?.methods ?: return@DexKitFinder null
                // The required-ID check reads exactly the field exposed by the ID getter.
                val check = methods.singleOrNull {
                    with(it) {
                        paramCount == 0 && returnTypeName == "void" &&
                                usingStrings.any { value -> value.contains("Required field 'id' was not present") }
                    }
                } ?: return@DexKitFinder null
                val idField = check.usingFields.filter { it.usingType == FieldUsingType.Read }
                    .map { it.field }.distinctBy { it.descriptor }.singleOrNull {
                        with(it) { className == metaType.name && typeName == String::class.java.name }
                    } ?: return@DexKitFinder null
                val calls = getMethodData(generate)?.invokes.orEmpty().map { it.descriptor }
                methods.singleOrNull {
                    with(it) {
                        paramCount == 0 && returnTypeName == String::class.java.name && descriptor in calls &&
                                usingFields.singleOrNull()?.run {
                                    usingType == FieldUsingType.Read && field.descriptor == idField.descriptor
                                } == true
                    }
                }?.descriptor
            },
        )
    }

    private fun installMetadataHook() {
        val generate = loader.loadClass("com.xiaomi.mipush.sdk.PushMessageHelper").findMethod("generateMessage", 3)
        val id = metadataIdGetter(generate)
        hooks.intercept("mail.mipush.metadata", generate) { chain ->
            val result = chain.proceed()
            if (result != null && chain.args[2] == false) observe("metadata") {
                val meta = chain.args[1] ?: return@observe
                val key = id.invokeUnwrapped(meta) as? String ?: return@observe
                synchronized(metadata) { metadata[result] = key }
            }
            result
        }
    }

    private fun installDeliveryHook(receiver: Class<*>) {
        // The SDK base class routes these intents asynchronously to the Outlook receiver.
        val arrived = receiver.findMethod("onNotificationMessageArrived", 2)
        val (id, content) = with(arrived.parameterTypes[1]) {
            findMethod("getMessageId") to findMethod("getContent")
        }
        hooks.intercept("mail.mipush.arrived", arrived) { chain ->
            val result = chain.proceed()
            observe("delivery") {
                val push = chain.args[1] ?: return@observe
                val meta = synchronized(metadata) { metadata.remove(push) }
                val sdk = id.invokeUnwrapped(push) as? String
                val payload = content.invokeUnwrapped(push) as? String
                enqueue("decode") { matches.arrived(meta, sdk, payload) }
                receivedPush = true
            }
            result
        }
    }

    private fun installReaderHooks() {
        val type = loader.loadClass("com.microsoft.office.outlook.renderer.webview.MessageRenderingWebViewV2")
        val (account, message) = with(type) { findMethod("getAccountId") to findMethod("getMessageId") }
        val (accounts, mail) = with(type) { findMethod("getAccountManager") to findMethod("getMailManager") }
        val (state, preRendering) = with(type) { findMethod("getCurrentState") to findMethod("isForPreRendering") }
        val page = loader.loadClass("com.acompli.acompli.ui.conversation.v3.ConversationFragmentV3")
        val pageVisible = page.findMethod("getUserVisibleHint")

        // Adjacent pages can be attached while the pager is moving. Within the active page,
        // check each visible body independently, including older messages in the same thread.
        fun isActivePage(view: View): Boolean {
            val tagId = view.context.outlookResourceId("fragment_container_view_tag", "id")
            if (tagId == 0) return false
            val fragment = generateSequence(view) { it.parent as? View }
                .mapNotNull { it.getTag(tagId) }
                .firstOrNull(page::isInstance) ?: return false
            return pageVisible.invokeUnwrapped(fragment) == true
        }

        fun inspect(view: View) = with(view) {
            if (!isAttachedToWindow || !isShown || !hasWindowFocus() || !getGlobalVisibleRect(Rect())) return
            if (preRendering.invokeUnwrapped(this) != false) return
            if ((state.invokeUnwrapped(this) as? Enum<*>)?.name !in READING_STATES) return
            val accountId = account.invokeUnwrapped(this) ?: return
            val messageId = message.invokeUnwrapped(this) ?: return
            val key = accountId to messageId
            if (visible[this] == key || !isActivePage(this)) return
            val accountManager = accounts.invokeUnwrapped(this) ?: return
            val mailManager = mail.invokeUnwrapped(this) ?: return
            val app = context.applicationContext
            enqueue("reader") {
                val target = matches.opened(app, accountManager, accountId, mailManager, messageId)
                if (target != null) dismiss(app, target)
            }
            visible[this] = key
        }

        // Completion can run off the UI thread. Recheck the current binding after layout,
        // including cached bodies that attach without another render callback.
        fun schedule(view: View, detach: Boolean): Unit = with(main) {
            removeCallbacksAndMessages(view)
            if (detach) {
                visible.remove(view)
                return
            }
            observe("schedule") {
                val check = Runnable { observe("visibility") { inspect(view) } }
                postDelayed(check, view, 250L)
                // Recheck once after the opening animation if the window was still unfocused.
                postDelayed(check, view, 1000L)
            }
        }

        fun watch(event: String, method: String, count: Int, detach: Boolean = false) {
            hooks.intercept("mail.mipush.reader.$event", type.findMethod(method, count)) { chain ->
                val result = chain.proceed()
                if (!receivedPush) return@intercept result
                val view = chain.thisObject as? View ?: return@intercept result
                schedule(view, detach)
                result
            }
        }
        watch("attach", "onAttachedToWindow", 0)
        watch("detach", "onDetachedFromWindow", 0, detach = true)
        watch("complete", "onRenderingComplete", 1)
        watch("ready", "onChangedToComplete", 2)
        watch("preRender", "setIsForPreRendering", 1)
    }

    private fun dismiss(app: Context, target: MiPushMatcher.Active) {
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        if (!matches.stillActive(app, target)) return
        observe("cancel") {
            with(target) { manager.cancel(tag, slot) }
            // Cancellation is asynchronous. Only observe the result, even if the slot is still occupied.
            main.postDelayed({ verifyDismissal(app, target) }, 600L)
        }
    }

    private fun verifyDismissal(app: Context, target: MiPushMatcher.Active) {
        observe("verify") {
            enqueue("verify") {
                if (matches.stillActive(app, target)) {
                    logError("[MiPushMatch] Notification still active after cancellation")
                }
            }
        }
    }

    private fun enqueue(stage: String, block: () -> Unit) {
        worker.execute { observe(stage, block) }
    }

    private inline fun observe(stage: String, block: () -> Unit) {
        if (worker.isShutdown) return
        runCatching {
            if (settings.dismissMiPush) block()
        }.onFailure {
            // Host exceptions can contain the complete push payload.
            logError("[MiPushMatch] $stage failed (${it.javaClass.simpleName})")
        }
    }

    fun stop() {
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private companion object {
        val READING_STATES = setOf("Visible", "Complete")
    }
}
