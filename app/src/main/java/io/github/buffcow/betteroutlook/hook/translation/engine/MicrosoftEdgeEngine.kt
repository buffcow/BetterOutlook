package io.github.buffcow.betteroutlook.hook.translation.engine

import android.content.SharedPreferences
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONArray
import java.net.URL

/**
 * Uses the keyless Microsoft Edge translation endpoint without accessing saved credentials.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:47</p>
 */
internal class MicrosoftEdgeEngine private constructor() : MicrosoftTranslationEngine(
    Companion,
    { code -> URL("https://edge.microsoft.com/translate/translatetext?to=$code&isEnterpriseClient=false") },
    // Edge takes plain strings instead of v3 objects. Keep its batches smaller.
    maxSegments = 100,
    maxCharacters = 20_000,
) {
    override fun encode(texts: List<String>) = JSONArray(texts)

    override fun acceptsTarget(target: TranslationLanguage, actual: String) =
        super.acceptsTarget(target, actual) || when (target) {
            TranslationLanguage.SIMPLIFIED_CHINESE -> actual.equals("zh-CHS", ignoreCase = true)
            TranslationLanguage.TRADITIONAL_CHINESE -> actual.equals("zh-CHT", ignoreCase = true)
            else -> false
        }

    override fun httpError(code: Int) = when (code) {
        429 -> TranslationFailure(R.string.translation_error_edge_limit)
        else -> TranslationFailure(R.string.translation_error_edge, code)
    }

    companion object : TranslationProvider<MicrosoftEdgeEngine>(
        "microsoft_edge", R.string.translation_engine_edge, R.string.translation_edge_notice,
    ) {
        // This engine has no user fields. Only its selection is stored in preferences.
        private val instance by lazy { MicrosoftEdgeEngine() }

        override fun load(store: SharedPreferences): MicrosoftEdgeEngine = instance
    }
}
