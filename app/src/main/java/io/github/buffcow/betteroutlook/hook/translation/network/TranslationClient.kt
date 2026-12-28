/**
 * Runs cancellable OpenAI-compatible chat, Microsoft Translator, Google Translate and DeepL requests.
 * Exposes only sanitized errors to the UI.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:58</p>
 */
package io.github.buffcow.betteroutlook.hook.translation.network

import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.resource.ModuleResources
import org.json.JSONException
import java.io.BufferedReader
import java.io.FilterReader
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

internal class TranslationFailure(
    @param:StringRes private val messageId: Int,
    private vararg val args: Any,
) : Exception() {
    var status: Int? = null
        private set
    var retryAfterMillis: Long? = null
        private set
    val oversized
        get() = status == 413 || messageId == R.string.translation_error_truncated ||
                messageId == R.string.translation_error_too_long
    val invalidResponse get() = messageId == R.string.translation_error_response

    fun withResponse(code: Int, delay: Long?) = apply {
        status = code
        retryAfterMillis = delay
    }

    fun description(strings: ModuleResources) = strings.getString(messageId, *args)

    companion object {
        fun invalid() = TranslationFailure(R.string.translation_error_response)

        fun http(code: Int) = when (code) {
            429 -> TranslationFailure(R.string.translation_error_quota)
            else -> TranslationFailure(R.string.translation_error_http, code)
        }
    }
}

internal class TranslationClient {
    private val main = Handler(Looper.getMainLooper())
    private var running = 0
    private var stopped = false

    // A short-lived thread avoids retaining the old module through an idle executor.
    @Synchronized
    fun <T> submit(work: Task.() -> T, done: (Result<T>) -> Unit): Task {
        check(!stopped)
        val task = Task()
        running++
        try {
            thread(name = "BetterOutlook-Translation") {
                val result = runCatching { task.work() }.recoverCatching { throw failure(it) }
                main.post {
                    try {
                        if (!task.cancelled) done(result)
                    } finally {
                        synchronized(this@TranslationClient) { running-- }
                    }
                }
            }
        } catch (error: Throwable) {
            running--
            throw error
        }
        return task
    }

    @Synchronized
    fun stopIfIdle(stopOthers: () -> Boolean): Boolean {
        if (running != 0 || !stopOthers()) return false
        stopped = true
        return true
    }

    class Task {
        private val cancellation = CountDownLatch(1)

        @Volatile
        var cancelled = false
            private set

        private val connections = ConcurrentHashMap.newKeySet<HttpsURLConnection>()

        fun cancel() {
            cancelled = true
            stopRequests()
        }

        /** Stop sibling I/O after a fatal batch error without suppressing the error callback. */
        fun stopRequests() {
            cancellation.countDown()
            connections.forEach { runCatching { it.disconnect() } }
        }

        /** Wait on the worker only. A canceled view must never start the next attempt. */
        fun delayRetry(millis: Long) {
            cancellation.await(millis, TimeUnit.MILLISECONDS)
            ensureRequestActive()
        }

        fun ensureActive() {
            if (cancelled) throw CancellationException()
        }

        private fun ensureRequestActive() {
            if (cancelled || cancellation.count == 0L) throw CancellationException()
        }

        fun request(
            endpoint: URL,
            headers: Map<String, String>,
            body: String? = null,
            httpError: (Int) -> TranslationFailure = { TranslationFailure.http(it) },
        ): String = request(endpoint, headers, body, { code, _ -> httpError(code) }, acceptStream = false) { reader ->
            reader.readText()
        }

        /** Decode within the connection lifetime. Limit the wire envelope independently of model output. */
        fun <T> request(
            endpoint: URL,
            headers: Map<String, String>,
            body: String?,
            httpError: (Int, String?) -> TranslationFailure,
            acceptStream: Boolean,
            deadline: RequestDeadline? = null,
            decode: (BufferedReader) -> T,
        ): T {
            ensureRequestActive()
            val payload = body?.toByteArray()
            val http = endpoint.openConnection() as HttpsURLConnection
            connections.add(http)
            try {
                deadline?.start(http)
                return with(http) {
                    ensureRequestActive()
                    requestMethod = if (payload == null) "GET" else "POST"
                    instanceFollowRedirects = false
                    useCaches = false
                    connectTimeout = 15_000
                    readTimeout = if (payload == null) 15_000 else 60_000
                    // Engines that submit form data override the JSON default in their headers.
                    if (payload != null) setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    headers.forEach { (name, value) -> setRequestProperty(name, value) }
                    setRequestProperty("Accept", if (acceptStream) "text/event-stream, application/json" else "application/json")
                    if (payload != null) {
                        doOutput = true
                        setFixedLengthStreamingMode(payload.size)
                        outputStream.use {
                            ensureRequestActive()
                            deadline?.checkTime()
                            it.write(payload)
                        }
                    }
                    val code = responseCode
                    if (code !in 200..299) {
                        val delay = getHeaderField("Retry-After")?.trim()?.let { header ->
                            header.toLongOrNull()?.takeIf { it >= 0 }?.let(TimeUnit.SECONDS::toMillis)
                                ?: getHeaderFieldDate("Retry-After", -1L).takeIf { it >= 0 }
                                    ?.let { (it - System.currentTimeMillis()).coerceAtLeast(0L) }
                        }
                        // Inspect only a bounded validation error. Never log or retain a gateway's
                        // diagnostic body, which can include a copy of the request.
                        val detail = if (acceptStream && code in STREAM_VALIDATION_CODES) {
                            runCatching {
                                errorStream?.reader(Charsets.UTF_8)?.use { reader ->
                                    val buffer = CharArray(4096)
                                    var used = 0
                                    while (used < buffer.size) {
                                        deadline?.checkTime()
                                        val count = reader.read(buffer, used, buffer.size - used)
                                        if (count <= 0) break
                                        used += count
                                    }
                                    String(buffer, 0, used)
                                }
                            }.getOrNull()
                        } else null
                        throw httpError(code, detail).withResponse(code, delay)
                    }
                    // Catalogs can include descriptions and pricing for every model.
                    val maxChars = when {
                        payload == null -> 4_000_000
                        acceptStream -> 8_000_000
                        else -> 512_000
                    }
                    val limited = object : FilterReader(inputStream.reader(Charsets.UTF_8)) {
                        private var remaining = maxChars

                        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                            ensureRequestActive()
                            deadline?.checkTime()
                            val count = super.read(buffer, offset, length)
                            if (count > remaining) throw TranslationFailure.invalid()
                            if (count > 0) remaining -= count
                            return count
                        }
                    }
                    BufferedReader(limited, 4096).use(decode)
                }
            } finally {
                connections.remove(http)
                try {
                    http.disconnect()
                } finally {
                    deadline?.finish()
                }
            }
        }
    }

    companion object {
        private val STREAM_VALIDATION_CODES = setOf(400, 406, 415, 422, 501)

        fun failure(error: Throwable): TranslationFailure = when (error) {
            is TranslationFailure -> error
            is JSONException -> TranslationFailure.invalid()
            is SocketTimeoutException -> TranslationFailure(R.string.translation_error_timeout)
            is SSLException -> TranslationFailure(R.string.translation_error_tls)
            is IOException -> TranslationFailure(R.string.translation_error_network)
            else -> TranslationFailure(R.string.translation_error_request)
        }
    }
}
