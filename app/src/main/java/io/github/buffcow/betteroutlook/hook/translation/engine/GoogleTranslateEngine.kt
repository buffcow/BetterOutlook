package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import io.github.buffcow.betteroutlook.hook.translation.network.translationEndpoint
import org.json.JSONArray
import java.net.URL
import java.net.URLEncoder

/**
 * Translates ordered message segments through Google's unofficial keyless translation endpoint.
 * A custom server must implement the same form POST and ordered response format.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 15:16</p>
 */
internal class GoogleTranslateEngine private constructor(val address: String?) : TranslationEngine(
    Companion, maxSegments = 50, maxCharacters = 4_000,
) {
    private val endpoint by lazy {
        translationEndpoint(address ?: "https://translate.googleapis.com", "/translate_a/t").toExternalForm()
    }

    override fun writeTo(editor: SharedPreferences.Editor) {
        if (address == null) clear(editor) else editor.putString(ADDRESS, address)
    }

    override fun sameConfiguration(other: TranslationEngine?) =
        other is GoogleTranslateEngine && endpoint == other.endpoint

    override fun testConnection(task: TranslationClient.Task, target: TranslationLanguage) {
        if (address == null) return super.testConnection(task, target)
        val samples = if (target == TranslationLanguage.ENGLISH) {
            listOf("Bonjour !", "Merci beaucoup.")
        } else {
            listOf("Hello, how are you?", "Thank you very much.")
        }
        // Keep both q fields in one POST. Splitting a rejected batch would hide an incompatible proxy.
        val results = BatchSender(task, target).send(samples, offset = 0) { _, _ -> }
        if (results[0].trim() == results[1].trim()) throw TranslationFailure.invalid()
    }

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
        return URL("$endpoint?client=dict-chrome-ex&sl=auto&tl=$code")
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
                301, 302, 303, 307, 308 -> if (address == null) {
                    TranslationFailure(R.string.translation_error_google_redirect, code)
                } else {
                    TranslationFailure(R.string.translation_error_server_redirect, code)
                }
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
        "google", R.string.translation_engine_google, R.string.translation_google_notice, { GoogleTranslateEngine(null) },
    ) {
        private const val ADDRESS = "translation_google_address"

        override fun load(store: SharedPreferences): GoogleTranslateEngine =
            store.getString(ADDRESS, null)?.let(::GoogleTranslateEngine) ?: defaultEngine

        override fun clear(editor: SharedPreferences.Editor) {
            editor.remove(ADDRESS)
        }

        /** Validate before both testing and saving. Only an explicit reset restores direct requests. */
        fun fromInput(address: String): GoogleTranslateEngine {
            if (address.isBlank()) return defaultEngine
            val engine = GoogleTranslateEngine(address.trim())
            return if (engine.sameConfiguration(defaultEngine)) defaultEngine else engine
        }
    }
}
