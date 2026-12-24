package io.github.buffcow.betteroutlook.hook.translation.config

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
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
internal object TranslationCredential {
    private const val ALIAS = "${BuildConfig.APPLICATION_ID}.translation.v1"
    private const val PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12

    fun decrypt(encrypted: String, endpoint: URL): String = runCatching {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, secret(false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            updateAAD(endpoint.toExternalForm().toByteArray())
            doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString()
        }
    }.getOrElse { throw keyError() }

    fun validateKey(key: String) {
        if (key.any { it.code !in 33..126 }) {
            throw TranslationFailure(R.string.translation_error_key_format)
        }
    }

    fun encrypt(key: String, endpoint: URL): String {
        validateKey(key)
        return runCatching {
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.ENCRYPT_MODE, secret(true))
                updateAAD(endpoint.toExternalForm().toByteArray())
                val nonce = requireNotNull(iv)
                check(nonce.size == IV_SIZE)
                Base64.encodeToString(nonce + doFinal(key.toByteArray()), Base64.NO_WRAP)
            }
        }.getOrElse { throw keyError() }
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
