package io.github.buffcow.betteroutlook.hook.translation.config

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects translation data with an Android Keystore key scoped to its purpose.
 * Each payload includes its nonce and authenticates the caller's storage identity.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 16:58</p>
 */
internal class TranslationCipher(private val alias: String) {
    fun encrypt(data: ByteArray, identity: String): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.ENCRYPT_MODE, secret(true))
        updateAAD(identity.toByteArray())
        val nonce = requireNotNull(iv)
        check(nonce.size == IV_SIZE)
        nonce + doFinal(data)
    }

    fun decrypt(data: ByteArray, identity: String): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.DECRYPT_MODE, secret(false), GCMParameterSpec(128, data, 0, IV_SIZE))
        updateAAD(identity.toByteArray())
        doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }

    @Synchronized
    private fun secret(create: Boolean): SecretKey {
        val existing = KeyStore.getInstance(PROVIDER).run {
            load(null, null)
            getKey(alias, null) as? SecretKey
        }
        if (existing != null) return existing
        check(create)
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(alias, purposes)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
