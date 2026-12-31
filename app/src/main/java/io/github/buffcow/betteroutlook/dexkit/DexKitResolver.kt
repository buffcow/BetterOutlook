package io.github.buffcow.betteroutlook.dexkit

import android.content.pm.ApplicationInfo
import android.util.AtomicFile
import io.github.buffcow.betteroutlook.logError
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.io.Closeable
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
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
        // Remember a failed load for this installation so other hooks can use their cached targets.
        runCatching {
            System.loadLibrary("dexkit")
            if (info != null && info.splitSourceDirs.isNullOrEmpty()) {
                DexKitBridge.create(info.sourceDir)
            } else {
                DexKitBridge.create(loader, true)
            }
        }.onFailure { logError("Unable to initialize DexKit", it) }.getOrNull()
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

    fun method(key: String, validate: Method.() -> Boolean, vararg finders: DexKitFinder): Method =
        resolve("method.$key", { DexMethod(it).getMethodInstance(loader) }, validate, finders)
            .apply { isAccessible = true }

    fun field(key: String, validate: Field.() -> Boolean, vararg finders: DexKitFinder): Field =
        resolve("field.$key", { DexField(it).getFieldInstance(loader) }, validate, finders)
            .apply { isAccessible = true }

    fun type(key: String, validate: Class<*>.() -> Boolean, vararg finders: DexKitFinder): Class<*> =
        resolve("class.$key", { DexClass(it).getInstance(loader) }, validate, finders)

    // Resolve only members of the anchored host types. Apply the same signature checks to
    // DEX candidates and cached descriptors, including methods that differ only by return type.
    fun declaredMethod(
        key: String,
        owners: List<Class<*>>,
        arity: Int,
        prefix: String = "",
        matches: Method.() -> Boolean,
    ): Method {
        val valid: Method.() -> Boolean = {
            declaringClass in owners && parameterCount == arity && name.startsWith(prefix) && matches()
        }
        return method(key, valid, DexKitFinder("declaring types and method signature") {
            owners.flatMap { getClassData(it)?.methods ?: return@DexKitFinder null }.singleOrNull {
                with(it) {
                    isMethod && paramCount == arity && name.startsWith(prefix) && getMethodInstance(loader).valid()
                }
            }?.descriptor
        })
    }

    // Kotlin numbers nested lambdas by source order. Only the enclosing function name is stable.
    fun lambda(
        key: String,
        owner: Class<*>,
        function: String,
        arity: Int,
        matches: Method.() -> Boolean,
    ): Method = declaredMethod(key, listOf(owner), arity, $$"$${function}$lambda$") {
        Modifier.isStatic(modifiers) && matches()
    }

    fun declaredField(
        key: String,
        owner: Class<*>,
        matches: (type: Class<*>, modifiers: Int) -> Boolean,
    ): Field {
        val valid: Field.() -> Boolean = { declaringClass == owner && matches(type, modifiers) }
        return field(key, valid, DexKitFinder("declaring type and field signature") {
            getClassData(owner)?.fields?.singleOrNull {
                with(it) { matches(getTypeInstance(loader), modifiers) }
            }?.descriptor
        })
    }

    private fun <T : Any> resolve(
        key: String,
        load: (String) -> T,
        validate: T.() -> Boolean,
        finders: Array<out DexKitFinder>,
    ): T {
        check(!closed)
        fun candidate(descriptor: String): T? = runCatching {
            load(descriptor).takeIf(validate)
        }.getOrNull()

        // Validate each descriptor on demand so a warm cache never loads the native library.
        descriptors.getProperty(key)?.let { saved ->
            candidate(saved)?.let { return it }
            descriptors.remove(key)
            dirty = true
        }

        val activeBridge = bridge.value ?: error("DexKit unavailable for $key")
        for (finder in finders) {
            val descriptor = runCatching { finder.find(activeBridge) }
                .onFailure { logError("DexKit $key lookup failed via ${finder.name}", it) }
                .getOrNull() ?: continue
            val result = candidate(descriptor) ?: continue
            descriptors.setProperty(key, descriptor)
            dirty = true
            return result
        }
        error("No validated DexKit match for $key")
    }

    override fun close() {
        if (closed) return
        closed = true
        if (bridge.isInitialized()) {
            runCatching { bridge.value?.close() }.onFailure { logError("Unable to close DexKit bridge", it) }
        }
        if (!dirty) return
        val file = cache ?: return
        runCatching { writeCache(file) }.onFailure { logError("Unable to save DexKit cache", it) }
    }

    private fun writeCache(file: AtomicFile) = with(file) {
        val output = startWrite()
        try {
            descriptors.store(output, "BetterOutlook")
            finishWrite(output)
        } catch (error: Throwable) {
            failWrite(output)
            throw error
        }
    }
}
