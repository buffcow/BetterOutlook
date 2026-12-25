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
    private val allowScan: Boolean,
) : Closeable {
    private val cache = info?.let { AtomicFile(File(it.dataDir, "cache/betteroutlook-dexkit.properties")) }
    private val descriptors = Properties()
    private val resolved = mutableMapOf<String, String>()
    private var dirty = false
    private var closed = false
    private val bridge = lazy {
        check(allowScan) { "Native DexKit scans require a cold start" }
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

    // Compare only the descriptors actually used by this generation, including optional targets
    // that resolved successfully. A new resolver has already checked the current APK fingerprint.
    fun snapshot(): Map<String, String> = resolved.toMap()

    fun canRestore(snapshot: Map<String, String>): Boolean =
        snapshot.isNotEmpty() && snapshot.all { (key, descriptor) -> descriptors.getProperty(key) == descriptor }

    fun method(key: String, validate: Method.() -> Boolean, vararg finders: DexKitFinder): Method =
        resolve("method.$key", { DexMethod(it).getMethodInstance(loader) }, validate, finders)
            .apply { isAccessible = true }

    fun field(key: String, validate: Field.() -> Boolean, vararg finders: DexKitFinder): Field =
        resolve("field.$key", { DexField(it).getFieldInstance(loader) }, validate, finders)
            .apply { isAccessible = true }

    fun type(key: String, validate: Class<*>.() -> Boolean, vararg finders: DexKitFinder): Class<*> =
        resolve("class.$key", { DexClass(it).getInstance(loader) }, validate, finders)

    private fun <T : Any> resolve(
        key: String,
        load: (String) -> T,
        validate: T.() -> Boolean,
        finders: Array<out DexKitFinder>,
    ): T {
        check(!closed)
        fun candidate(descriptor: String): T? = runCatching {
            load(descriptor).takeIf(validate)
        }.getOrNull()?.also { resolved[key] = descriptor }

        descriptors.getProperty(key)?.let { descriptor ->
            candidate(descriptor)?.let { return it }
            if (!allowScan) error("Invalid cached target $key, restart Outlook")
            descriptors.remove(key)
            dirty = true
        }
        check(allowScan) { "No cached target for $key, restart Outlook" }
        val activeBridge = bridge.value
        for (finder in finders) {
            val descriptor = runCatching { finder.find(activeBridge) }
                .onFailure { logError("DexKit $key lookup failed via ${finder.name}", it) }
                .getOrNull() ?: continue
            val result = candidate(descriptor)
            if (result == null) {
                logDebug("Rejected $key candidate from ${finder.name}: $descriptor")
                continue
            }
            descriptors.setProperty(key, descriptor)
            dirty = true
            logDebug("Resolved $key via ${finder.name}: $descriptor")
            return result
        }
        error("No validated DexKit match for $key")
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
