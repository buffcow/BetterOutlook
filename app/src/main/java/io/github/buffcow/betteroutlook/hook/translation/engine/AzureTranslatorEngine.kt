package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.config.TranslationCredential
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Translates through Azure Translator v3 using a subscription key and an optional resource region.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:47</p>
 */
internal class AzureTranslatorEngine private constructor(
    val region: String,
    private val encrypted: String,
) : MicrosoftTranslationEngine(Companion, Companion::endpoint, maxSegments = 512, maxCharacters = 40_000) {
    override fun cacheParameters(target: TranslationLanguage) = super.cacheParameters(target) + listOf(region, encrypted)

    override fun sameConfiguration(other: TranslationEngine?) =
        other is AzureTranslatorEngine && other.region == region && other.encrypted == encrypted

    fun decryptKey(): String = TranslationCredential.decrypt(encrypted, credentialEndpoint)

    override fun requestHeaders() = buildMap {
        put("Ocp-Apim-Subscription-Key", decryptKey())
        if (region.isNotEmpty()) put("Ocp-Apim-Subscription-Region", region)
    }

    // The former document limits (512 segments, 40k characters) fit a single v3 request.
    override fun encode(texts: List<String>) = JSONArray().apply {
        texts.forEach { put(JSONObject().put("Text", it)) }
    }

    override fun httpError(code: Int) = when (code) {
        401, 403 -> TranslationFailure(R.string.translation_error_azure_auth)
        else -> TranslationFailure.http(code)
    }

    override fun writeTo(editor: SharedPreferences.Editor) {
        editor.putString(REGION, region).putString(KEY, encrypted)
    }

    companion object : TranslationProvider<AzureTranslatorEngine>(
        "microsoft", R.string.translation_engine_microsoft, R.string.translation_azure_notice,
    ) {
        private fun endpoint(code: String) = URL(
            "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=$code&textType=plain"
        )

        // The original URL is authenticated data for saved keys. Only the request URL varies by language.
        private val credentialEndpoint = endpoint(TranslationLanguage.SIMPLIFIED_CHINESE.tag)
        private const val KEY = "translation_microsoft_key_encrypted"
        private const val REGION = "translation_microsoft_region"

        override fun load(store: SharedPreferences): AzureTranslatorEngine? = with(store) {
            AzureTranslatorEngine(getString(REGION, "").orEmpty(), getString(KEY, null) ?: return null)
        }

        override fun clear(editor: SharedPreferences.Editor) {
            editor.remove(KEY).remove(REGION)
        }

        fun fromInput(region: String, key: String, previous: AzureTranslatorEngine?): AzureTranslatorEngine {
            val location = region.lowercase().let { if (it == "global") "" else it }
            if (!location.matches(Regex("[a-z0-9-]{0,64}"))) {
                throw TranslationFailure(R.string.translation_error_region)
            }
            if (key.isEmpty()) throw TranslationFailure(R.string.translation_error_azure_key)
            val encrypted = TranslationCredential.encrypt(key, credentialEndpoint, previous?.encrypted)
            return AzureTranslatorEngine(location, encrypted)
        }
    }
}
