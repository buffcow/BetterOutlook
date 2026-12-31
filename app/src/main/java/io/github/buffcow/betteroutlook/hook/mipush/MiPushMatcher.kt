package io.github.buffcow.betteroutlook.hook.mipush

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Process
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Correlates a bounded history of Mi Push deliveries with Outlook mailbox and message IDs.
 * All access is confined to the notification worker. History resets on process restart or hot reload.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/31 09:38</p>
 */
internal class MiPushMatcher(private val loader: ClassLoader) {
    private data class Mail(val mailbox: UUID, val serverId: ByteBuffer)
    private data class Delivery(val meta: String?, val sdk: String?, val count: Int, val items: List<Mail>)
    internal data class Active(
        val slot: Int,
        val tag: String?,
        val pushId: String,
        val postTime: Long,
    )

    private val history = ArrayDeque<Delivery>()

    fun arrived(metadataId: String?, sdkId: String?, content: String?) {
        val meta = metadataId?.takeIf { it.isNotBlank() }
        val sdk = sdkId?.takeIf { it.isNotBlank() }
        if (content.isNullOrBlank()) return
        val payload = JSONObject(content)
        fun field(name: String) = payload.opt(name) as? String
        val message = field("HxMessage") ?: field("Message") ?: return

        // Mirror HxPushNotificationsManager.deserialize(Map) without dispatching any app actions.
        val (mailbox, items) = with(loader.loadClass("com.microsoft.office.outlook.hx.HxPushNotification")) {
            val push = findMethod("deserialize", 4).invokeUnwrapped(
                null, message, field("encrypted"), field("symmetricKeyAndSigningKey"), field("publicKeyId"),
            ) ?: return
            val box = findMethod("getAccountId").invokeUnwrapped(push) as? UUID
            val entries = findMethod("getMessageNotifications").invokeUnwrapped(push) as? List<*>
            box to entries.orEmpty()
        }
        val mails = items.mapNotNull { item ->
            if (item == null || mailbox == null) return@mapNotNull null
            val bytes = item.javaClass.findMethod("getMessageServerId").invokeUnwrapped(item) as? ByteArray
            mailKey(mailbox, bytes)
        }
        val delivery = Delivery(meta, sdk, items.size, mails)
        if (delivery !in history) {
            if (history.size == 64) history.removeFirst()
            history.addLast(delivery)
        }
    }

    fun opened(app: Context, accounts: Any, accountId: Any, manager: Any, messageId: Any): Active? {
        if (history.isEmpty()) return null
        val account = accounts.javaClass.findMethod("getAccountFromId", 1).invokeUnwrapped(accounts, accountId)
        val mailbox = account?.javaClass?.findMethod("getMailboxUuid")?.invokeUnwrapped(account) as? UUID
        val immutable = manager.javaClass.findMethod("getMessageImmutableServerId", 1)
            .invokeUnwrapped(manager, messageId)
        val bytes = immutable?.javaClass?.findMethod("getId")?.invokeUnwrapped(immutable) as? ByteArray
        val mail = mailKey(mailbox, bytes) ?: return null
        // Require a one-to-one mapping in both directions before querying Android.
        val delivery = history.singleOrNull { mail in it.items } ?: return null
        val pushId = with(delivery) {
            if (count != 1 || (sdk != null && sdk != meta)) return null
            meta ?: return null
        }
        if (history.count { it.meta == pushId } != 1) return null
        return activeNotification(app, pushId)
    }

    // A later push can reuse the same Android tag and ID. Never follow the replacement.
    fun stillActive(app: Context, target: Active): Boolean {
        return activeNotification(app, target.pushId) == target
    }

    private fun mailKey(mailbox: UUID?, bytes: ByteArray?): Mail? {
        if (mailbox == null || mailbox == UUID(0, 0) || bytes == null || bytes.isEmpty()) return null
        // ByteBuffer equality compares the complete byte sequence.
        return Mail(mailbox, ByteBuffer.wrap(bytes.copyOf()))
    }

    private fun activeNotification(app: Context, pushId: String): Active? {
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val match = manager.activeNotifications.singleOrNull { entry ->
            with(entry) {
                packageName == app.packageName && opPkg == "com.xiaomi.xmsf" && user == Process.myUserHandle() &&
                        notification.extras.getString("message_id") == pushId
            }
        } ?: return null
        return with(match) {
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
            Active(id, tag, pushId, postTime)
        }
    }
}
