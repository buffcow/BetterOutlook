package io.github.buffcow.betteroutlook.hook.translation.config

import android.util.Base64
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import java.net.URL

/**
 * Binds the saved credential to its HTTPS endpoint. Only ciphertext and non-secret fields
 * are persisted in Outlook's preferences. All keystore work runs on the request thread.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:57</p>
 */
internal object TranslationCredential {
    private const val ALIAS = "${BuildConfig.APPLICATION_ID}.translation.v1"
    private val cipher = TranslationCipher(ALIAS)

    fun decrypt(encrypted: String, endpoint: URL): String = runCatching {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        cipher.decrypt(bytes, endpoint.toExternalForm()).decodeToString()
    }.getOrElse { throw keyError() }

    fun validateKey(key: String) {
        if (key.any { it.code !in 33..126 }) {
            throw TranslationFailure(R.string.translation_error_key_format)
        }
    }

    fun encrypt(key: String, endpoint: URL, previous: String?): String {
        validateKey(key)
        // The ciphertext contributes to the translation cache key. Keep it only when
        // authenticated for this endpoint and the supplied key has not changed.
        if (previous != null && runCatching { decrypt(previous, endpoint) }.getOrNull() == key) {
            return previous
        }
        return runCatching {
            val bytes = cipher.encrypt(key.toByteArray(), endpoint.toExternalForm())
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrElse { throw keyError() }
    }

    private fun keyError() = TranslationFailure(R.string.translation_error_key_unavailable)
}
