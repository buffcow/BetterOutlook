package io.github.buffcow.betteroutlook.hook.translation

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import java.net.URI
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Binds the saved credential to its HTTPS endpoint. Only ciphertext and non-secret fields
 * are persisted in Outlook's preferences. All keystore work runs on the request thread.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:57</p>
 */
internal class TranslationConfig private constructor(
    val address: String,
    val model: String,
    private val encrypted: String,
    val engine: Engine = Engine.OPEN_AI,
    val region: String = "",
) {
    enum class Engine(val id: String, @param:StringRes val title: Int) {
        MICROSOFT_EDGE("microsoft_edge", R.string.translation_engine_edge),
        MICROSOFT("microsoft", R.string.translation_engine_microsoft),
        OPEN_AI("openai", R.string.translation_engine_ai),
    }

    val endpoint: URL
        get() = when (engine) {
            Engine.OPEN_AI -> endpointFor(address)
            Engine.MICROSOFT, Engine.MICROSOFT_EDGE -> URL(address)
        }

    fun apiKey(): String = runCatching {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, secret(false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            updateAAD(endpoint.toExternalForm().toByteArray())
            doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString()
        }
    }.getOrElse { throw keyError() }

    companion object {
        // This engine has no user fields. Only its selection is stored in preferences.
        val microsoftEdge = TranslationConfig(
            address = "https://edge.microsoft.com/translate/translatetext?to=zh-Hans&isEnterpriseClient=false",
            model = "",
            encrypted = "",
            engine = Engine.MICROSOFT_EDGE,
        )
        private const val MICROSOFT_URL =
            "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=zh-Hans&textType=plain"
        private const val MICROSOFT_KEY = "translation_microsoft_key_encrypted"
        private const val REGION = "translation_microsoft_region"
        private const val ENGINE = "translation_engine"

        // Keep the original OpenAI fields and endpoint AAD for existing installations.
        private const val ADDRESS = "translation_api_address"
        private const val MODEL = "translation_model"
        private const val KEY = "translation_key_encrypted"
        private const val ALIAS = "io.github.buffcow.betteroutlook.translation.v1"
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12

        fun selected(store: SharedPreferences?): Engine {
            val id = store?.getString(ENGINE, null)
            return Engine.entries.firstOrNull { it.id == id } ?: Engine.MICROSOFT_EDGE
        }

        fun load(store: SharedPreferences, engine: Engine): TranslationConfig? = with(store) {
            when (engine) {
                Engine.OPEN_AI -> TranslationConfig(
                    getString(ADDRESS, null) ?: return@with null,
                    getString(MODEL, null) ?: return@with null,
                    getString(KEY, null) ?: return@with null,
                )

                Engine.MICROSOFT -> TranslationConfig(
                    MICROSOFT_URL, "", getString(MICROSOFT_KEY, null) ?: return@with null,
                    engine, getString(REGION, "").orEmpty(),
                )

                Engine.MICROSOFT_EDGE -> microsoftEdge
            }
        }

        fun clear(store: SharedPreferences, engine: Engine) {
            with(store.edit()) {
                when (engine) {
                    Engine.OPEN_AI -> remove(ADDRESS).remove(MODEL).remove(KEY)
                    Engine.MICROSOFT -> remove(MICROSOFT_KEY).remove(REGION)
                    Engine.MICROSOFT_EDGE -> return
                }
                // Do not silently route subsequent mail to the other saved service.
                apply()
            }
        }

        // Discovery works before a model has been selected. Check the original chat URL
        // before reusing a saved credential and derive the sibling URL from that exact path.
        fun modelAccess(address: String, key: String, saved: TranslationConfig?): Pair<URL, String> {
            val chat = validatedEndpoint(address, key, saved).toExternalForm()
            val models = URL(chat.removeSuffix("/chat/completions") + "/models")
            return models to key.ifEmpty { requireNotNull(saved).apiKey() }
        }

        private fun validatedEndpoint(address: String, key: String, saved: TranslationConfig?): URL {
            val endpoint = endpointFor(address)
            if (key.isEmpty() && (saved?.engine != Engine.OPEN_AI ||
                        endpoint.toExternalForm() != saved.endpoint.toExternalForm())
            ) {
                throw TranslationFailure(R.string.translation_error_key_for_url)
            }
            validateKey(key)
            return endpoint
        }

        fun fromInput(address: String, model: String, key: String, saved: TranslationConfig?): TranslationConfig {
            val endpoint = validatedEndpoint(address, key, saved)
            if (model.isBlank() || model.any { it.isISOControl() }) {
                throw TranslationFailure(R.string.translation_error_model)
            }
            if (key.isEmpty()) return TranslationConfig(address, model, requireNotNull(saved).encrypted)
            return TranslationConfig(address, model, encrypt(key, endpoint))
        }

        fun microsoft(region: String, key: String, saved: TranslationConfig?): TranslationConfig {
            val location = region.lowercase().let { if (it == "global") "" else it }
            if (!location.matches(Regex("[a-z0-9-]{0,64}"))) {
                throw TranslationFailure(R.string.translation_error_region)
            }
            validateKey(key)
            val encrypted = when {
                key.isNotEmpty() -> encrypt(key, URL(MICROSOFT_URL))
                saved?.engine == Engine.MICROSOFT -> saved.encrypted
                else -> throw TranslationFailure(R.string.translation_error_azure_key)
            }
            return TranslationConfig(MICROSOFT_URL, "", encrypted, Engine.MICROSOFT, location)
        }

        private fun validateKey(key: String) {
            if (key.any { it.code !in 33..126 }) {
                throw TranslationFailure(R.string.translation_error_key_format)
            }
        }

        private fun encrypt(key: String, endpoint: URL): String = runCatching {
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.ENCRYPT_MODE, secret(true))
                updateAAD(endpoint.toExternalForm().toByteArray())
                val nonce = requireNotNull(iv)
                check(nonce.size == IV_SIZE)
                Base64.encodeToString(nonce + doFinal(key.toByteArray()), Base64.NO_WRAP)
            }
        }.getOrElse { throw keyError() }

        private fun endpointFor(address: String): URL = runCatching {
            val uri = URI(address)
            with(uri) {
                require(scheme.equals("https", true) && !host.isNullOrEmpty() && rawUserInfo == null)
                require(rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535))
                val base = address.trimEnd('/')
                val suffix = when {
                    rawPath.isNullOrBlank() || rawPath == "/" -> "/v1/chat/completions"
                    base.endsWith("/chat/completions") -> ""
                    else -> "/chat/completions"
                }
                URL(base + suffix)
            }
        }.getOrElse {
            throw TranslationFailure(R.string.translation_error_url)
        }

        @Synchronized
        private fun secret(create: Boolean): SecretKey {
            val existing = KeyStore.getInstance(PROVIDER).run {
                load(null, null)
                getKey(ALIAS, null) as? SecretKey
            }
            if (existing != null) return existing
            check(create)
            val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
                init(spec)
                generateKey()
            }
        }

        private fun keyError() = TranslationFailure(R.string.translation_error_key_unavailable)
    }

    fun writeTo(editor: SharedPreferences.Editor) {
        with(editor) {
            putString(ENGINE, engine.id)
            when (engine) {
                Engine.OPEN_AI -> putString(ADDRESS, address).putString(MODEL, model).putString(KEY, encrypted)
                Engine.MICROSOFT -> putString(REGION, region).putString(MICROSOFT_KEY, encrypted)
                Engine.MICROSOFT_EDGE -> Unit
            }
        }
    }
}
