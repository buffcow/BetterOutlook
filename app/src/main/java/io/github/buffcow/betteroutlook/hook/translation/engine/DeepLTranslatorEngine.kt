package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.config.TranslationCredential
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Translates ordered plain-text segments through the official DeepL API. The key suffix selects
 * the service when editing, so a saved engine can check the cache without decrypting the key.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 11:31</p>
 */
internal class DeepLTranslatorEngine private constructor(
    private val freeApi: Boolean,
    private val encrypted: String,
) : TranslationEngine(Companion, maxSegments = 50, maxCharacters = 40_000) {
    private val endpoint = endpointFor(freeApi)

    override fun cacheParameters(target: TranslationLanguage) =
        listOf(endpoint.toExternalForm(), targetCode(target), encrypted)

    override fun sameConfiguration(other: TranslationEngine?) =
        other is DeepLTranslatorEngine && other.freeApi == freeApi && other.encrypted == encrypted

    fun decryptKey(): String = TranslationCredential.decrypt(encrypted, endpoint)

    override fun requestHeaders() = authorization(decryptKey())

    private fun targetCode(target: TranslationLanguage) = when (target) {
        TranslationLanguage.ENGLISH -> "EN-US"
        TranslationLanguage.FILIPINO -> "TL"
        // DeepL exposes a single Serbian target without a script selector.
        TranslationLanguage.SERBIAN_CYRILLIC, TranslationLanguage.SERBIAN_LATIN -> "SR"
        else -> target.tag.uppercase()
    }

    override fun translateBatch(
        task: TranslationClient.Task,
        headers: Map<String, String>,
        texts: List<String>,
        offset: Int,
        target: TranslationLanguage,
        preview: (Int, String) -> Unit,
    ): List<String> {
        val payload = JSONObject().apply {
            put("text", JSONArray(texts))
            put("target_lang", targetCode(target))
        }.toString()
        // DeepL counts the entire UTF-8 JSON body. Let the existing batch splitter handle
        // unusually large escaped strings before sending any part of this request.
        if (payload.toByteArray().size > MAX_REQUEST_BYTES) {
            throw TranslationFailure(R.string.translation_error_too_long)
        }
        val response = JSONObject(task.request(endpoint, headers, payload, ::httpError)).getJSONArray("translations")
        if (response.length() != texts.size) throw TranslationFailure.invalid()
        return List(texts.size) { index ->
            task.ensureActive()
            response.getJSONObject(index).opt("text") as? String ?: throw TranslationFailure.invalid()
        }
    }

    /** Account totals and the optional separate cap on this key. A null limit means no configured cap. */
    class Usage(val used: Long, val limit: Long?, val keyUsed: Long?, val keyLimit: Long?)

    override fun writeTo(editor: SharedPreferences.Editor) {
        editor.putBoolean(FREE_API, freeApi).putString(KEY, encrypted)
    }

    companion object : TranslationProvider<DeepLTranslatorEngine>(
        "deepl", R.string.translation_engine_deepl, R.string.translation_deepl_notice,
    ) {
        private const val MAX_REQUEST_BYTES = 128 * 1024
        private const val NO_LIMIT = 1_000_000_000_000L
        private const val FREE_API = "translation_deepl_free_api"
        private const val KEY = "translation_deepl_key_encrypted"
        private val freeEndpoint = URL("https://api-free.deepl.com/v2/translate")
        private val standardEndpoint = URL("https://api.deepl.com/v2/translate")

        private fun endpointFor(freeApi: Boolean) = if (freeApi) freeEndpoint else standardEndpoint

        private fun usesFreeApi(key: String): Boolean {
            if (key.isEmpty()) throw TranslationFailure(R.string.translation_error_deepl_key)
            return key.endsWith(":fx")
        }

        private fun authorization(key: String) = mapOf("Authorization" to "DeepL-Auth-Key $key")

        private fun httpError(code: Int) = when (code) {
            401, 403 -> TranslationFailure(R.string.translation_error_auth)
            429 -> TranslationFailure(R.string.translation_error_deepl_limit)
            456 -> TranslationFailure(R.string.translation_error_deepl_quota)
            else -> TranslationFailure.http(code)
        }

        /** Reads the current billing period using the key in the editor, without saving it or sending text. */
        fun usage(task: TranslationClient.Task, key: String): Usage {
            TranslationCredential.validateKey(key)
            val url = URL(endpointFor(usesFreeApi(key)), "/v2/usage")
            val response = JSONObject(task.request(url, authorization(key), httpError = ::httpError))
            fun count(name: String) = response.opt(name)?.toString()?.toLongOrNull()?.takeIf { it >= 0 }
            val used = count("character_count") ?: throw TranslationFailure.invalid()
            val limit = count("character_limit") ?: throw TranslationFailure.invalid()
            return Usage(
                used, limit.takeUnless { it == NO_LIMIT },
                count("api_key_character_count"), count("api_key_character_limit")?.takeUnless { it == NO_LIMIT },
            )
        }

        override fun load(store: SharedPreferences): DeepLTranslatorEngine? = with(store) {
            if (!contains(FREE_API)) return null
            val encrypted = getString(KEY, null)?.takeIf { it.isNotEmpty() } ?: return null
            DeepLTranslatorEngine(getBoolean(FREE_API, false), encrypted)
        }

        override fun clear(editor: SharedPreferences.Editor) {
            editor.remove(FREE_API).remove(KEY)
        }

        fun fromInput(key: String, previous: DeepLTranslatorEngine?): DeepLTranslatorEngine {
            val freeApi = usesFreeApi(key)
            val saved = previous?.takeIf { it.freeApi == freeApi }?.encrypted
            val encrypted = TranslationCredential.encrypt(key, endpointFor(freeApi), saved)
            return DeepLTranslatorEngine(freeApi, encrypted)
        }
    }
}
