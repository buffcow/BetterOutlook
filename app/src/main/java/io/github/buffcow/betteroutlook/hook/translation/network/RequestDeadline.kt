package io.github.buffcow.betteroutlook.hook.translation.network

import android.os.SystemClock
import io.github.buffcow.betteroutlook.R
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * Bounds one AI HTTP exchange even when the server keeps its socket alive with SSE comments.
 * The request worker owns this guard and joins its watchdog before returning its concurrency slot.
 * Only decoded assistant content advances the optional idle deadline.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:07</p>
 */
internal class RequestDeadline(totalMillis: Long, private val idleMillis: Long?) {
    private val started = SystemClock.elapsedRealtime()
    private val end = started + totalMillis
    private val completed = CountDownLatch(1)
    private var watchdog: Thread? = null

    @Volatile
    private var nextContent = idleMillis?.let { started + it } ?: end

    private fun remaining() = minOf(end, nextContent) - SystemClock.elapsedRealtime()

    fun regularResponse() {
        checkTime()
        nextContent = end
    }

    fun contentReceived() {
        val interval = idleMillis ?: return
        val now = SystemClock.elapsedRealtime()
        // A late chunk cannot revive an already expired request.
        if (now >= minOf(end, nextContent)) throw TranslationFailure(R.string.translation_error_timeout)
        nextContent = now + interval
    }

    fun start(connection: HttpsURLConnection) {
        watchdog = thread(name = "BetterOutlook-AI-Deadline") {
            while (true) {
                val wait = remaining()
                if (wait <= 0L) {
                    runCatching { connection.disconnect() }
                    break
                }
                if (completed.await(wait, TimeUnit.MILLISECONDS)) break
            }
        }
    }

    fun checkTime() {
        if (remaining() <= 0L) throw TranslationFailure(R.string.translation_error_timeout)
    }

    fun finish() {
        completed.countDown()
        watchdog?.join()
        // Disconnect may have surfaced as EOF, an I/O error or a truncated response. Report
        // the deadline instead, without letting the transport retry the expired generation.
        checkTime()
    }
}
