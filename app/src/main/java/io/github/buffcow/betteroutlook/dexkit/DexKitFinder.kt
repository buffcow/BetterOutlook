package io.github.buffcow.betteroutlook.dexkit

import org.luckypray.dexkit.DexKitBridge

/**
 * One named lookup in an ordered list of strategies for the same target.
 *
 * [find] must return a unique Dalvik descriptor or null. The resolver owns the shared bridge,
 * validates each candidate and continues with the next finder on ambiguity or failure.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 11:25</p>
 */
internal class DexKitFinder(
    val name: String,
    val find: DexKitBridge.() -> String?,
)
