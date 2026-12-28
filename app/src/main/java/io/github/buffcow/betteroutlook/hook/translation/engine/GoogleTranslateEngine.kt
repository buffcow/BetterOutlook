package io.github.buffcow.betteroutlook.hook.translation.engine

import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONArray
import java.net.URL
import java.net.URLEncoder

/**
 * Translates ordered message segments through Google's unofficial keyless translation endpoint.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 15:16</p>
 */
internal class GoogleTranslateEngine private constructor() : TranslationEngine(
    Companion, maxSegments = 50, maxCharacters = 4_000,
) {
    private fun endpointFor(target: TranslationLanguage): URL {
        val code = when (target) {
            TranslationLanguage.SIMPLIFIED_CHINESE -> "zh-CN"
            TranslationLanguage.TRADITIONAL_CHINESE -> "zh-TW"
            TranslationLanguage.FILIPINO -> "tl"
            TranslationLanguage.HEBREW -> "iw"
            TranslationLanguage.NORWEGIAN -> "no"
            TranslationLanguage.BRAZILIAN_PORTUGUESE -> "pt"
            // Google offers a single Serbian target without a script selector.
            TranslationLanguage.SERBIAN_CYRILLIC, TranslationLanguage.SERBIAN_LATIN -> "sr"
            else -> target.tag
        }
        return URL("https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=$code")
    }

    override fun cacheParameters(target: TranslationLanguage) = listOf(endpointFor(target).toExternalForm())

    override fun requestHeaders() = mapOf(
        "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
        // Google can redirect the default Dalvik user agent to an interactive verification page.
        "User-Agent" to "BetterOutlook/${BuildConfig.VERSION_NAME} (Android)",
    )

    override fun translateBatch(
        task: TranslationClient.Task,
        headers: Map<String, String>,
        texts: List<String>,
        offset: Int,
        target: TranslationLanguage,
        preview: (Int, String) -> Unit,
    ): List<String> {
        // Each q field maps to one [translation, detected language] pair in input order.
        val body = texts.joinToString("&") { "q=${URLEncoder.encode(it, "UTF-8")}" }
        val response = task.request(endpointFor(target), headers, body) { code ->
            when (code) {
                302 -> TranslationFailure(R.string.translation_error_google_redirect, code)
                429 -> TranslationFailure(R.string.translation_error_google_limit)
                else -> TranslationFailure(R.string.translation_error_google, code)
            }
        }
        return JSONArray(response).run {
            if (length() != texts.size) throw TranslationFailure.invalid()
            List(texts.size) { index ->
                task.ensureActive()
                getJSONArray(index).opt(0) as? String ?: throw TranslationFailure.invalid()
            }
        }
    }

    companion object : TranslationProvider.Keyless<GoogleTranslateEngine>(
        "google", R.string.translation_engine_google, R.string.translation_google_notice, ::GoogleTranslateEngine,
    )
}
