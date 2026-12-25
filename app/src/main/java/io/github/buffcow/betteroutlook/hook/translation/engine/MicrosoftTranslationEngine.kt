package io.github.buffcow.betteroutlook.hook.translation.engine

import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import org.json.JSONArray
import java.net.URL

/**
 * Shares Microsoft response validation while each service supplies its own request format and errors.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:47</p>
 */
internal abstract class MicrosoftTranslationEngine(
    provider: TranslationProvider<*>,
    private val endpoint: (String) -> URL,
    maxSegments: Int,
    maxCharacters: Int,
) : TranslationEngine(provider, maxSegments, maxCharacters) {
    private fun endpointFor(target: TranslationLanguage) =
        endpoint(if (target == TranslationLanguage.BRAZILIAN_PORTUGUESE) "pt" else target.tag)

    override fun cacheParameters(target: TranslationLanguage) = listOf(endpointFor(target).toExternalForm())

    protected abstract fun encode(texts: List<String>): JSONArray

    protected abstract fun httpError(code: Int): TranslationFailure

    protected open fun acceptsTarget(target: TranslationLanguage, actual: String) =
        actual.equals(target.tag, ignoreCase = true) ||
                (target == TranslationLanguage.BRAZILIAN_PORTUGUESE && actual.equals("pt", ignoreCase = true))

    final override fun translateBatch(
        task: TranslationClient.Task,
        headers: Map<String, String>,
        texts: List<String>,
        offset: Int,
        target: TranslationLanguage,
        preview: (Int, String) -> Unit,
    ): List<String> {
        val response = JSONArray(task.request(endpointFor(target), headers, encode(texts).toString(), ::httpError))
        if (response.length() != texts.size) throw TranslationFailure.invalid()
        return List(texts.size) { index ->
            task.ensureActive()
            with(response.getJSONObject(index).getJSONArray("translations").getJSONObject(0)) {
                if (!acceptsTarget(target, optString("to"))) throw TranslationFailure.invalid()
                opt("text") as? String ?: throw TranslationFailure.invalid()
            }
        }
    }
}
