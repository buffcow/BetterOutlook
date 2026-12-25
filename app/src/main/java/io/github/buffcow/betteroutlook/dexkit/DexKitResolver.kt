package io.github.buffcow.betteroutlook.dexkit

import android.content.pm.ApplicationInfo
import android.util.AtomicFile
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.io.Closeable
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Properties

/**
 * Resolves and caches Outlook DEX descriptors for one main-process hook installation.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 10:23</p>
 */
internal class DexKitResolver(
    private val loader: ClassLoader,
    private val info: ApplicationInfo?,
) : Closeable {
    private val cache = info?.let { AtomicFile(File(it.dataDir, "cache/betteroutlook-dexkit.properties")) }
    private val descriptors = Properties()
    private var dirty = false
    private var closed = false
    private val bridge = lazy {
        System.loadLibrary("dexkit")
        val host = info
        if (host != null && host.splitSourceDirs.isNullOrEmpty()) {
            DexKitBridge.create(host.sourceDir)
        } else {
            DexKitBridge.create(loader, true)
        }
    }

    init {
        // The main process is the only writer. Invalidate all targets on base or split replacement.
        val file = cache
        if (info != null && file != null) {
            val fingerprint = with(info) {
                (listOf(sourceDir) + splitSourceDirs.orEmpty()).sorted().joinToString("|") {
                    with(File(it)) { "$it:${length()}:${lastModified()}" }
                }
            }
            runCatching {
                file.openRead().use { descriptors.load(it) }
            }.onFailure {
                descriptors.clear()
                if (it !is java.io.FileNotFoundException) logError("Unable to read DexKit cache", it)
            }
            if (descriptors.getProperty("apk") != fingerprint) {
                descriptors.clear()
                descriptors.setProperty("apk", fingerprint)
            }
        }
    }

    fun method(key: String, validate: Method.() -> Boolean, find: DexKitBridge.() -> String): Method =
        resolve("method.$key", { DexMethod(it).getMethodInstance(loader) }, validate, find)
            .apply { isAccessible = true }

    fun field(key: String, validate: Field.() -> Boolean, find: DexKitBridge.() -> String): Field =
        resolve("field.$key", { DexField(it).getFieldInstance(loader) }, validate, find)
            .apply { isAccessible = true }

    fun type(key: String, validate: Class<*>.() -> Boolean, find: DexKitBridge.() -> String): Class<*> =
        resolve("class.$key", { DexClass(it).getInstance(loader) }, validate, find)

    private fun <T : Any> resolve(
        key: String,
        load: (String) -> T,
        validate: T.() -> Boolean,
        find: DexKitBridge.() -> String,
    ): T {
        check(!closed)
        descriptors.getProperty(key)?.let { descriptor ->
            runCatching { load(descriptor).takeIf(validate) }.getOrNull()?.let { return it }
            descriptors.remove(key)
            dirty = true
        }
        return try {
            val descriptor = bridge.value.find()
            val result = load(descriptor)
            check(result.validate())
            descriptors.setProperty(key, descriptor)
            dirty = true
            logDebug("Resolved $key via DexKit: $descriptor")
            result
        } catch (error: Throwable) {
            throw IllegalStateException("Unable to resolve $key", error)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (bridge.isInitialized()) {
            runCatching { bridge.value.close() }.onFailure { logError("Unable to close DexKit", it) }
        }
        if (!dirty) return
        val file = cache ?: return
        runCatching {
            with(file) {
                val output = startWrite()
                try {
                    descriptors.store(output, "BetterOutlook")
                    finishWrite(output)
                } catch (error: Throwable) {
                    failWrite(output)
                    throw error
                }
            }
        }.onFailure { logError("Unable to save DexKit cache", it) }
    }
}
