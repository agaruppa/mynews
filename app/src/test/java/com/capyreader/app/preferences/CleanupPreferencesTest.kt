package com.capyreader.app.preferences

import androidx.preference.PreferenceManager
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.backup.BackupValue
import com.capyreader.app.backup.SettingsBackup
import com.jocmp.capy.articles.CleanupOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 0.5.58: Settings → «Очистка статей». The switches shape the one pass over the article the owner
 * opened; they default to on, and they are ordinary preferences, so the backup carries them.
 */
@RunWith(RobolectricTestRunner::class)
class CleanupPreferencesTest {
    private lateinit var appPreferences: AppPreferences

    @Before
    fun setUp() {
        appPreferences = AppPreferences(RuntimeEnvironment.getApplication()).also {
            it.clearAll()
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `the clean-up is on out of the box and every group is taken`() {
        assertEquals(CleanupOptions.DEFAULT, appPreferences.cleanupOptions)
        assertEquals(
            CleanupOptions(
                enabled = true,
                share = true,
                subscribe = true,
                related = true,
                navigation = true,
                shortBlocks = true,
            ),
            appPreferences.cleanupOptions,
        )
    }

    @Test
    fun `each switch reaches the options the reader and the translator read`() {
        appPreferences.cleanupShare.set(false)
        assertFalse(appPreferences.cleanupOptions.share)
        assertTrue(appPreferences.cleanupOptions.subscribe)

        appPreferences.cleanupSubscribe.set(false)
        appPreferences.cleanupRelated.set(false)
        appPreferences.cleanupNavigation.set(false)
        appPreferences.cleanupShortBlocks.set(false)

        assertEquals(
            CleanupOptions(
                enabled = true,
                share = false,
                subscribe = false,
                related = false,
                navigation = false,
                shortBlocks = false,
            ),
            appPreferences.cleanupOptions,
        )
    }

    @Test
    fun `the master switch turns the whole clean-up off`() {
        appPreferences.cleanupEnabled.set(false)

        assertFalse(appPreferences.cleanupOptions.enabled)
    }

    @Test
    fun `the backup carries the clean-up keys without a line of code`() {
        appPreferences.cleanupEnabled.set(false)
        appPreferences.cleanupRelated.set(false)
        appPreferences.cleanupShortBlocks.set(true)

        val backup = SettingsBackup(
            context = RuntimeEnvironment.getApplication(),
            aiKeyStorage = EmptyKeyStorage(),
        )

        val exported = backup.exportPayload().preferences

        assertEquals(BackupValue.BOOLEAN, exported[CleanupPreferenceKeys.ENABLED]?.type)
        assertEquals("false", exported[CleanupPreferenceKeys.ENABLED]?.value)
        assertEquals(BackupValue.BOOLEAN, exported[CleanupPreferenceKeys.RELATED]?.type)
        assertEquals("false", exported[CleanupPreferenceKeys.RELATED]?.value)
        assertEquals("true", exported[CleanupPreferenceKeys.SHORT_BLOCKS]?.value)
        assertFalse(CleanupPreferenceKeys.ENABLED in SettingsBackup.EXCLUDED_KEYS)
        assertFalse(CleanupPreferenceKeys.SHORT_BLOCKS in SettingsBackup.EXCLUDED_KEYS)

        // The keys land in the same SharedPreferences the backup reads, nothing else to wire.
        val stored = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
        assertEquals(false, stored.getBoolean(CleanupPreferenceKeys.ENABLED, true))
    }

    private class EmptyKeyStorage : AiKeyStorage {
        override val hasKey: Boolean = false

        override fun save(key: String) = Unit

        override fun read(): String? = null

        override fun delete() = Unit

        override fun masked(): String? = null
    }
}
