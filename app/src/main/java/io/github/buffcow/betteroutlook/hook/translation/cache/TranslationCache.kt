package io.github.buffcow.betteroutlook.hook.translation.cache

import android.content.Context
import android.os.Parcel
import android.os.Parcelable
import android.util.Base64
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.hook.translation.config.TranslationCipher
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Reuses complete translations for one message and engine across reading sessions.
 * File I/O and encryption run on translation workers. No network call holds the cache lock.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 16:59</p>
 */
internal class TranslationCache(
    private val context: Context,
    private val account: Any,
    private val messageId: Any,
    private val engine: TranslationEngine,
    private val target: TranslationLanguage,
) {
    // Capture this before extracting the body so a clear also invalidates pending requests.
    private val startedAtGeneration = generation.get()

    fun translate(task: TranslationClient.Task, texts: List<String>): List<String> {
        task.ensureActive()
        val file = runCatching { File(directory(context), key(texts)) }.getOrElse {
            logError("Unable to identify translation cache entry")
            return engine.translate(task, texts, target)
        }
        read(file, texts.size, startedAtGeneration)?.let {
            logDebug("Translation cache hit")
            return it
        }

        val result = engine.translate(task, texts, target)
        task.ensureActive()
        // A full disk, missing keystore or evicted directory must never discard a valid translation.
        runCatching {
            val bytes = cipher.encrypt(JSONArray(result).toString().toByteArray(), file.name)
            synchronized(Companion) {
                if (startedAtGeneration == generation.get() && !task.cancelled) write(file, bytes)
            }
        }.onFailure { logError("Unable to cache translation") }
        return result
    }

    // Outlook's AccountId and MessageId are Parcelable. Hash their values and the ordered,
    // length-delimited segments, excluding the per-render run ID and the display mode.
    private fun key(texts: List<String>): String = Parcel.obtain().run {
        try {
            writeString("v1:${target.tag}")
            writeParcelable(account as Parcelable, 0)
            writeParcelable(messageId as Parcelable, 0)
            writeString(engine.provider.id)
            writeStringList(engine.cacheParameters(target))
            writeStringList(texts)
            val digest = MessageDigest.getInstance("SHA-256").digest(marshall())
            Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } finally {
            recycle()
        }
    }

    companion object {
        private const val MAX_FILES = 200
        private const val MAX_BYTES = 10L * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 1024 * 1024
        private val validAge = 0L until TimeUnit.DAYS.toMillis(7)
        private val cipher = TranslationCipher("${BuildConfig.APPLICATION_ID}.translation.cache.v1")

        private val generation = AtomicLong()

        /** Stop pending requests from reading or populating the cache without deleting saved translations. */
        fun invalidatePending() {
            generation.incrementAndGet()
        }

        private fun directory(context: Context) = File(context.cacheDir, "${BuildConfig.APPLICATION_ID}.translations")

        @Synchronized
        private fun read(file: File, count: Int, startedAt: Long): List<String>? = runCatching {
            if (startedAt != generation.get()) return null
            with(file) {
                if (!isFile) return null
                check(System.currentTimeMillis() - lastModified() in validAge)
                check(length() in 1L..MAX_ENTRY_BYTES.toLong())
                val json = JSONArray(cipher.decrypt(readBytes(), name).decodeToString())
                check(json.length() == count)
                var size = 0
                List(count) { index ->
                    val text = json.get(index) as String
                    size = TranslationEngine.checkedOutputSize(size, text)
                    text
                }
            }
        }.onFailure { runCatching { file.delete() } }.getOrNull()

        private fun write(file: File, bytes: ByteArray) {
            if (bytes.size > MAX_ENTRY_BYTES) return
            val dir = requireNotNull(file.parentFile)
            with(dir) { check(isDirectory || mkdirs()) }
            // One writer at a time. A process exit can only leave an encrypted staging file.
            File(dir, "pending").run {
                try {
                    writeBytes(bytes)
                    check(renameTo(file))
                } finally {
                    delete()
                }
            }
            trim(dir)
        }

        private fun trim(directory: File) {
            val now = System.currentTimeMillis()
            val entries = directory.listFiles()?.associateWith { it.lastModified() } ?: return
            var count = 0
            var bytes = 0L
            for ((entry, created) in entries.entries.sortedByDescending { it.value }) {
                val size = entry.length()
                if (now - created !in validAge || count >= MAX_FILES || bytes + size > MAX_BYTES) {
                    entry.delete()
                } else {
                    count++
                    bytes += size
                }
            }
        }

        /** Removes only BetterOutlook translations. Report failures instead of claiming a partial clear succeeded. */
        @Synchronized
        fun clear(context: Context) {
            invalidatePending()
            with(directory(context)) {
                if (!exists()) return
                checkNotNull(listFiles()).forEach { it.delete() }
                check(checkNotNull(listFiles()).isEmpty())
            }
        }
    }
}
