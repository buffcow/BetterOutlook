/**
 * Runs cancellable OpenAI-compatible chat and Microsoft Translator requests.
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
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CancellationException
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
    val oversized get() = status == 413 || messageId == R.string.translation_error_truncated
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

        @Volatile
        private var connection: HttpsURLConnection? = null

        fun cancel() {
            cancelled = true
            cancellation.countDown()
            runCatching { connection?.disconnect() }
        }

        /** Wait on the worker only. A canceled view must never start the next attempt. */
        fun delayRetry(millis: Long) {
            cancellation.await(millis, TimeUnit.MILLISECONDS)
            ensureActive()
        }

        fun ensureActive() {
            if (cancelled) throw CancellationException()
        }

        fun request(
            endpoint: URL,
            headers: Map<String, String>,
            json: String? = null,
            httpError: (Int) -> TranslationFailure = { TranslationFailure.http(it) },
        ): String {
            ensureActive()
            val payload = json?.toByteArray()
            val http = endpoint.openConnection() as HttpsURLConnection
            connection = http
            try {
                return with(http) {
                    ensureActive()
                    requestMethod = if (payload == null) "GET" else "POST"
                    instanceFollowRedirects = false
                    useCaches = false
                    connectTimeout = 15_000
                    readTimeout = if (payload == null) 15_000 else 60_000
                    headers.forEach { (name, value) -> setRequestProperty(name, value) }
                    setRequestProperty("Accept", "application/json")
                    if (payload != null) {
                        doOutput = true
                        setFixedLengthStreamingMode(payload.size)
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        outputStream.use {
                            ensureActive()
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
                        throw httpError(code).withResponse(code, delay)
                    }
                    // Catalogs can include descriptions and pricing for every model.
                    val maxChars = if (payload == null) 4_000_000 else 512_000
                    val data = StringBuilder()
                    inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val buffer = CharArray(4096)
                        while (true) {
                            ensureActive()
                            val size = reader.read(buffer)
                            if (size < 0) break
                            if (data.length + size > maxChars) throw TranslationFailure.invalid()
                            data.appendRange(buffer, 0, size)
                        }
                    }
                    data.toString()
                }
            } finally {
                connection = null
                http.disconnect()
            }
        }
    }

    companion object {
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
