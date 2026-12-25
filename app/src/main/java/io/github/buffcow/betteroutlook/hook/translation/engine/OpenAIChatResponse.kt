package io.github.buffcow.betteroutlook.hook.translation.engine

import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.network.RequestDeadline
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONObject
import java.io.BufferedReader
import java.io.EOFException
import java.io.IOException
import java.io.Reader

/**
 * Decodes a Chat Completions reply as a single indexed JSON object. SSE frames can split
 * anywhere in a key, escape or value. Only complete strings reach the provisional preview.
 * A batch becomes authoritative only after the object and stream have both ended cleanly.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 16:43</p>
 */
internal class OpenAIChatResponse(
    private val offset: Int,
    private val count: Int,
    private val preview: (Int, String) -> Unit,
    private val deadline: RequestDeadline,
) {
    class UnsupportedStream : Exception()

    var streamed = false
        private set

    fun decode(input: BufferedReader): List<String> = try {
        decodeResponse(input)
    } catch (_: MalformedJsonException) {
        throw TranslationFailure.invalid()
    } catch (_: EOFException) {
        throw TranslationFailure.invalid()
    } catch (_: IllegalStateException) {
        throw TranslationFailure.invalid()
    } catch (error: IOException) {
        // A generation has already started. Do not automatically bill for another one on disconnect.
        if (streamed) throw TranslationClient.failure(error)
        throw error
    }

    private fun decodeResponse(input: BufferedReader): List<String> {
        // Some compatible gateways ignore stream=true or send an incorrect Content-Type.
        streamed = firstChar(input) != '{'
        val content = if (streamed) {
            DeltaReader(input).buffered()
        } else {
            deadline.regularResponse()
            val raw = input.readText()
            if (raw.length > MAX_CONTENT) throw TranslationFailure.invalid()
            val response = JSONObject(raw)
            checkError(response)
            val choice = response.getJSONArray("choices").getJSONObject(0)
            checkFinish(choice)
            val text = choice.getJSONObject("message").get("content") as? String ?: throw TranslationFailure.invalid()
            if (text.length > MAX_CONTENT) throw TranslationFailure.invalid()
            text.reader().buffered()
        }
        // Preserve support for models that wrap the answer in a Markdown fence.
        val json = if (firstChar(content) == '`') {
            content.readText().trim().removePrefix("```json")
                .removePrefix("```").removeSuffix("```").trim().reader()
        } else content
        return readObject(JsonReader(json))
    }

    private fun firstChar(input: BufferedReader): Char {
        while (true) {
            input.mark(1)
            val value = input.read()
            if (value < 0) throw TranslationFailure.invalid()
            val char = value.toChar()
            if (char != '\uFEFF' && !char.isWhitespace()) {
                input.reset()
                return char
            }
        }
    }

    private fun readObject(json: JsonReader): List<String> = with(json) {
        val values = arrayOfNulls<String>(count)
        beginObject()
        while (hasNext()) {
            val key = nextName()
            val id = key.toIntOrNull() ?: throw TranslationFailure.invalid()
            val index = id - offset
            if (key != id.toString() || index !in values.indices || values[index] != null ||
                peek() != JsonToken.STRING
            ) throw TranslationFailure.invalid()
            val value = nextString()
            TranslationEngine.checkedOutputSize(0, value)
            values[index] = value
            if (streamed) preview(index, value)
        }
        endObject()
        if (peek() != JsonToken.END_DOCUMENT) throw TranslationFailure.invalid()
        values.map { it ?: throw TranslationFailure.invalid() }
    }

    private fun checkError(response: JSONObject) {
        if (!response.has("error") || response.isNull("error")) return
        if (rejectsStreaming(response)) throw UnsupportedStream()
        throw TranslationFailure.invalid()
    }

    private fun checkFinish(choice: JSONObject): Boolean {
        if (choice.isNull("finish_reason")) return false
        return when (choice.optString("finish_reason")) {
            "stop" -> true
            "length" -> throw TranslationFailure(R.string.translation_error_truncated)
            else -> throw TranslationFailure.invalid()
        }
    }

    /** Supply only assistant text to the JSON tokenizer. Role, usage and reasoning are not translations. */
    private inner class DeltaReader(private val input: BufferedReader) : Reader() {
        private var chunk = ""
        private var position = 0
        private var total = 0
        private var finished = false

        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (position == chunk.length) {
                if (finished) return -1
                val data = event()
                if (data.trim() == "[DONE]") {
                    finished = true
                    return -1
                }
                val response = JSONObject(data)
                if (total == 0) checkError(response) else if (!response.isNull("error")) throw TranslationFailure.invalid()
                val choices = response.getJSONArray("choices")
                if (choices.length() == 0) continue
                val choice = choices.getJSONObject(0)
                if (choice.optInt("index", 0) != 0) throw TranslationFailure.invalid()
                finished = checkFinish(choice)
                val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
                if (delta == null || delta.isNull("content")) continue
                chunk = delta.get("content") as? String ?: throw TranslationFailure.invalid()
                if (chunk.isNotBlank()) deadline.contentReceived()
                position = 0
                total += chunk.length
                if (total > MAX_CONTENT) throw TranslationFailure.invalid()
            }
            val size = minOf(length, chunk.length - position)
            chunk.toCharArray(buffer, offset, position, position + size)
            position += size
            return size
        }

        private fun event(): String {
            val data = StringBuilder()
            while (true) {
                val line = input.readLine()
                if (line == null) {
                    if (data.isNotEmpty()) return data.toString()
                    throw TranslationFailure.invalid()
                }
                if (line.isEmpty()) {
                    if (data.isNotEmpty()) return data.toString()
                } else if (line.startsWith("data:")) {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.substring(5).removePrefix(" "))
                    if (data.length > MAX_CONTENT) throw TranslationFailure.invalid()
                }
            }
        }

        override fun close() = Unit
    }

    companion object {
        private const val MAX_CONTENT = 512_000
        private val unsupportedCodes = setOf("unsupported_parameter", "unknown_parameter", "extra_forbidden")
        private val separators = Regex("""[\s"`':]+""")
        private const val STREAM = """\b(?:stream(?:ing)?|text/event-stream)\b"""
        private val rejection = Regex(
            """$STREAM (?:parameter |mode )?(?:is )?(?:not supported|unsupported|not allowed|disabled|must be false|not acceptable)\b""" +
                    """|\b(?:does not support|do not support|unsupported|unknown|unrecognized|unexpected) """ +
                    """(?:parameter |field |argument )?$STREAM(?! options?\b)""" +
                    """|不支持流式|流式(?:输出|传输|响应)?(?:不支持|已禁用)"""
        )

        fun rejectsStreaming(detail: String?): Boolean {
            val text = detail?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            if (text.startsWith("[")) return false
            if (!text.startsWith("{")) return explicitRejection(text)
            val response = runCatching { JSONObject(text) }.getOrNull() ?: return false
            return rejectsStreaming(response)
        }

        // Inspect only the error fields. A validation response may echo the entire input,
        // including stream=true and arbitrary text from the original message.
        private fun rejectsStreaming(response: JSONObject): Boolean {
            val error = response.optJSONObject("error") ?: response
            return with(error) {
                val param = opt("param") as? String
                if (!param.isNullOrBlank() && param != "stream") return false
                if (param == "stream" && optString("code") in unsupportedCodes) return true
                val issues = optJSONArray("detail")
                if (issues != null && issues.length() == 1) {
                    val issue = issues.optJSONObject(0) ?: return false
                    val path = issue.optJSONArray("loc") ?: return false
                    return path.optString(path.length() - 1) == "stream" && issue.optString("type") in unsupportedCodes
                }
                val message = opt("message") as? String ?: opt("error") as? String ?: opt("detail") as? String
                message != null && explicitRejection(message)
            }
        }

        private fun explicitRejection(message: String): Boolean {
            val normalized = message.lowercase().replace(separators, " ")
            return rejection.containsMatchIn(normalized)
        }
    }
}
