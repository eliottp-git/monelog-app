package com.monelog.app.assistant

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Scrambles short secrets before they are saved. */
interface KeyVault {
    fun encrypt(text: String): String
    /** Null when [stored] can no longer be read, so the secret has to be entered again. */
    fun decrypt(stored: String): String?
}

/**
 * Encrypts with a key made and held by the Android Keystore. The app can ask Android to use that key
 * but can never read it, so a copy of the app's files is not enough to recover a secret.
 */
class KeystoreVault(private val alias: String = "monelog_assistant") : KeyVault {
    private fun existingKey() = KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(alias, null) as? SecretKey

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        generateKey()
    }

    /** "iv:ciphertext"; Android picks a new random iv every time. */
    override fun encrypt(text: String): String {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        val out = c.doFinal(text.toByteArray())
        return Base64.getEncoder().run { encodeToString(c.iv) + ":" + encodeToString(out) }
    }

    override fun decrypt(stored: String): String? = runCatching {
        val (iv, data) = stored.split(':').map { Base64.getDecoder().decode(it) }
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, existingKey() ?: return null, GCMParameterSpec(128, iv))
        String(c.doFinal(data))
    }.getOrNull()

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
