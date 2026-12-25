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
 * Reuses complete paragraph translations within an account and engine across reading sessions.
 * File I/O and encryption run on translation workers. No network call holds the cache lock.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 16:59</p>
 */
internal class TranslationCache(
    private val context: Context,
    private val account: Any,
    private val engine: TranslationEngine,
    private val target: TranslationLanguage,
) {
    // Capture this before extracting the body so a clear also invalidates pending requests.
    private val startedAtGeneration = generation.get()

    private val file by lazy { File(directory(context), key(null)) }

    fun read(sources: Set<List<String>>): Map<List<String>, List<String>> = runCatching {
        if (sources.isEmpty() || startedAtGeneration != generation.get()) return emptyMap()
        val entries = synchronized(Companion) { load(file) }
        if (entries.isEmpty()) return emptyMap()
        val hits = buildMap {
            for (source in sources) {
                val entry = entries[key(source)] ?: continue
                if (entry.values.size == source.size) put(source, entry.values)
            }
        }
        if (startedAtGeneration != generation.get()) return emptyMap()
        if (hits.isNotEmpty()) logDebug("Translation cache hit")
        hits
    }.getOrElse {
        logError("Unable to identify translation cache entry")
        emptyMap()
    }

    fun write(task: TranslationClient.Task, fresh: Map<List<String>, List<String>>) {
        // A full disk, missing keystore or evicted directory must never discard a valid translation.
        runCatching {
            if (startedAtGeneration != generation.get() || task.cancelled) return
            val now = System.currentTimeMillis()
            val additions = fresh.map { (source, values) -> key(source) to Entry(now, values) }
            synchronized(Companion) {
                if (startedAtGeneration != generation.get() || task.cancelled) return
                // Merge under the lock so simultaneous translations do not erase each other.
                val entries = load(file).apply { putAll(additions) }
                val data = StringBuilder("[")
                var size = 2
                for ((hash, entry) in entries.entries.sortedByDescending { it.value.created }) {
                    val row = JSONArray().put(hash).put(entry.created).put(JSONArray(entry.values)).toString()
                    size += row.toByteArray().size + 1
                    if (size > MAX_ENTRY_BYTES - 64) break
                    if (data.length > 1) data.append(',')
                    data.append(row)
                }
                val bytes = cipher.encrypt(data.append(']').toString().toByteArray(), file.name)
                if (startedAtGeneration == generation.get() && !task.cancelled) write(file, bytes)
            }
        }.onFailure { logError("Unable to cache translation") }
    }

    // Outlook's AccountId and MessageId are Parcelable. Hash only the account for the file,
    // then the ordered, length-delimited segments, excluding the per-render run ID and the display mode.
    private fun key(texts: List<String>?): String = Parcel.obtain().run {
        try {
            if (texts == null) {
                writeString("v2:${target.tag}")
                writeParcelable(account as Parcelable, 0)
                writeString(engine.provider.id)
                writeStringList(engine.cacheParameters(target))
            } else {
                writeStringList(texts)
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(marshall())
            Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } finally {
            recycle()
        }
    }

    private data class Entry(val created: Long, val values: List<String>)

    companion object {
        private const val MAX_FILES = 200
        private const val MAX_BYTES = 10L * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 3 * 1024 * 1024
        private val validAge = 0L until TimeUnit.DAYS.toMillis(7)
        private val cipher = TranslationCipher("${BuildConfig.APPLICATION_ID}.translation.cache.v1")

        private val generation = AtomicLong()

        /** Stop pending requests from reading or populating the cache without deleting saved translations. */
        fun invalidatePending() {
            generation.incrementAndGet()
        }

        private fun directory(context: Context) = File(context.cacheDir, "${BuildConfig.APPLICATION_ID}.translations")

        private fun load(file: File): MutableMap<String, Entry> = runCatching {
            with(file) {
                if (!isFile) return mutableMapOf()
                val now = System.currentTimeMillis()
                check(now - lastModified() in validAge)
                check(length() in 1L..MAX_ENTRY_BYTES.toLong())
                val json = JSONArray(cipher.decrypt(readBytes(), name).decodeToString())
                val entries = mutableMapOf<String, Entry>()
                for (index in 0 until json.length()) {
                    val row = json.getJSONArray(index)
                    val created = row.getLong(1)
                    if (now - created !in validAge) continue
                    val values = row.getJSONArray(2)
                    val texts = List(values.length()) { values.get(it) as String }
                    texts.fold(0, TranslationEngine::checkedOutputSize)
                    entries[row.getString(0)] = Entry(created, texts)
                }
                entries
            }
        }.getOrElse {
            runCatching { file.delete() }
            mutableMapOf()
        }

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

        /** Returns true when at least one cached translation file exists on disk. */
        @Synchronized
        fun hasEntries(context: Context): Boolean = runCatching {
            val dir = directory(context)
            dir.isDirectory && dir.listFiles()?.isNotEmpty() == true
        }.getOrDefault(false)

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
