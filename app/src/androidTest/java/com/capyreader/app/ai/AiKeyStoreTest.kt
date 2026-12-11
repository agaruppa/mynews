package com.capyreader.app.ai

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Robolectric does not implement the Android Keystore, so this runs as an instrumented test.
 */
@RunWith(AndroidJUnit4::class)
class AiKeyStoreTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var keyStore: AiKeyStore

    @Before
    fun setup() {
        keyStore = AiKeyStore(context)
        keyStore.delete()
    }

    @Test
    fun saveAndRead() {
        keyStore.save("sk-test-abcd")

        assertEquals(expected = "sk-test-abcd", actual = keyStore.read())
    }

    @Test
    fun saveThenDelete() {
        keyStore.save("sk-test-abcd")

        keyStore.delete()

        assertNull(keyStore.read())
        assertFalse(keyStore.hasKey)
    }

    @Test
    fun ciphertextIsNotTheKey() {
        keyStore.save("sk-test-abcd")

        val preferences = context.getSharedPreferences(
            AiKeyStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        val stored = preferences.getString(AiKeyStore.CIPHERTEXT, null).orEmpty()

        assertNotEquals("sk-test-abcd", stored)
        assertFalse(stored.contains("sk-test-abcd"))
    }

    @Test
    fun maskedShowsOnlyTail() {
        keyStore.save("sk-test-abcd")

        assertEquals(expected = "••••abcd", actual = keyStore.masked())
    }

    @Test
    fun maskedIsNullWithoutKey() {
        assertNull(keyStore.masked())
    }
}
