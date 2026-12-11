package com.capyreader.app.ai

/**
 * The saved provider key, as the settings screen and the reader see it. [AiKeyStore] is the real
 * implementation (Android Keystore); tests substitute a fake, since the emulated Keystore is not
 * available in a JVM test.
 */
interface AiKeyStorage {
    val hasKey: Boolean

    fun save(key: String)

    fun read(): String?

    fun delete()

    /**
     * Never the key itself: only the last four characters behind bullets.
     */
    fun masked(): String?
}
