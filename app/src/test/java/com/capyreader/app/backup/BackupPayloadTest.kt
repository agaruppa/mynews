package com.capyreader.app.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupPayloadTest {
    private val payload = BackupPayload(
        appVersion = "0.5.56",
        createdAt = "2026-12-24T12:00:00Z",
        preferences = mapOf(
            "theme_mode" to BackupValue(BackupValue.STRING, "dark"),
            "article_font_size" to BackupValue(BackupValue.INT, "20"),
            "maintenance_last_run_at" to BackupValue(BackupValue.LONG, "1700000000000"),
            "article_line_height" to BackupValue(BackupValue.FLOAT, "1.6"),
            "refresh_on_open" to BackupValue(BackupValue.BOOLEAN, "true"),
            "breaking_news_sources" to BackupValue(
                BackupValue.STRING_SET,
                items = listOf("https://a.example/rss", "https://b.example/rss"),
            ),
        ),
        secrets = mapOf(SettingsBackup.SECRET_AI_KEY to "sk-test-key"),
    )

    @Test
    fun encodeAndDecode() {
        val text = BackupPayloadCodec.encode(payload)
        val back = BackupPayloadCodec.decode(text)

        assertEquals(payload, back)
    }

    @Test
    fun theJsonCarriesTheFormatAndTheCounts() {
        val text = BackupPayloadCodec.encode(payload)

        assertTrue(text.contains("\"format\": 1"))
        assertTrue(text.contains("theme_mode"))
        assertTrue(text.contains("sk-test-key"))
        assertEquals(6, payload.settingsCount)
        assertEquals(listOf("ai_api_key"), payload.secretNames)
    }

    @Test
    fun unknownKeysAreIgnored() {
        val text = """{"format":1,"app_version":"0.6.0","something_new":42,"preferences":{}}"""

        val back = BackupPayloadCodec.decode(text)

        assertEquals("0.6.0", back.appVersion)
        assertEquals(0, back.settingsCount)
    }

    @Test
    fun garbageIsNotAPayload() {
        try {
            BackupPayloadCodec.decode("not json at all")
            fail("garbage must not decode")
        } catch (e: Throwable) {
            // expected: the screen reports a damaged file
        }
    }

    @Test
    fun preferencesKeepTheirTypes() {
        val boolean = SettingsBackup.toBackupValue(true)
        val int = SettingsBackup.toBackupValue(7)
        val long = SettingsBackup.toBackupValue(7L)
        val float = SettingsBackup.toBackupValue(1.5f)
        val set = SettingsBackup.toBackupValue(setOf("b", "a"))

        assertEquals(BackupValue(BackupValue.BOOLEAN, "true"), boolean)
        assertEquals(BackupValue(BackupValue.INT, "7"), int)
        assertEquals(BackupValue(BackupValue.LONG, "7"), long)
        assertEquals(BackupValue(BackupValue.FLOAT, "1.5"), float)
        assertEquals(
            BackupValue(BackupValue.STRING_SET, items = listOf("a", "b")),
            set,
        )
    }

    @Test
    fun theAccountAndTheCachesAreLeftOut() {
        assertTrue("account_id" in SettingsBackup.EXCLUDED_KEYS)
        assertTrue("breaking_news_cache" in SettingsBackup.EXCLUDED_KEYS)
        assertTrue("title_pass_report" in SettingsBackup.EXCLUDED_KEYS)
        assertTrue("markdown_export_tree" in SettingsBackup.EXCLUDED_KEYS)
        assertTrue("theme_mode" !in SettingsBackup.EXCLUDED_KEYS)
    }
}
