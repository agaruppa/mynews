package com.capyreader.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.jocmp.capy.logging.CapyLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the AI provider API key encrypted with an AES-256-GCM key held by the Android Keystore.
 *
 * Only `base64(iv):base64(ciphertext)` is written to a separate, non-backed-up preferences file.
 * The key itself never reaches logs: callers get [masked] for anything that is displayed or logged.
 */
class AiKeyStore(context: Context) : AiKeyStorage {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override val hasKey: Boolean
        get() = read() != null

    override fun save(key: String) {
        val trimmed = key.trim()

        if (trimmed.isEmpty()) {
            delete()
            return
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())

        val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))

        val stored = buildString {
            append(Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            append(SEPARATOR)
            append(Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }

        preferences.edit().putString(CIPHERTEXT, stored).apply()
    }

    override fun read(): String? {
        val stored = preferences.getString(CIPHERTEXT, null) ?: return null

        val parts = stored.split(SEPARATOR)

        if (parts.size != 2) {
            delete()
            return null
        }

        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(TAG_LENGTH_BITS, iv),
            )

            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            // The Keystore key was invalidated (lock-screen change, restore on another device).
            // Drop the undecryptable value and let the user enter the key again.
            CapyLog.warn("ai_key_decrypt_failed", mapOf("error_type" to e::class.simpleName))
            delete()
            null
        }
    }

    override fun delete() {
        preferences.edit().remove(CIPHERTEXT).apply()
    }

    /**
     * Never expose the stored key: only the last four characters, prefixed with bullets.
     */
    override fun masked(): String? {
        val key = read() ?: return null

        if (key.length <= MASKED_TAIL_LENGTH) {
            return MASK
        }

        return MASK + key.takeLast(MASKED_TAIL_LENGTH)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry

        if (existing != null) {
            return existing.secretKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )

        val spec = KeyGenParameterSpec
            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .build()

        generator.init(spec)

        return generator.generateKey()
    }

    companion object {
        internal const val PREFERENCES_NAME = "ai_secrets"
        internal const val KEY_ALIAS = "mynews_ai_key"
        internal const val CIPHERTEXT = "ai_api_key"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val TAG_LENGTH_BITS = 128
        private const val SEPARATOR = ":"
        private const val MASK = "••••"
        private const val MASKED_TAIL_LENGTH = 4
    }
}
