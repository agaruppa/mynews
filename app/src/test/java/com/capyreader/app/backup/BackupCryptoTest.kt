package com.capyreader.app.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupCryptoTest {
    private val payload = """{"preferences":{"theme_mode":{"type":"string","value":"dark"}}}"""

    private fun encrypt(password: String = "correct horse battery"): ByteArray {
        return BackupCrypto.encrypt(payload.toByteArray(Charsets.UTF_8), password)
    }

    @Test
    fun roundTrip() {
        val file = encrypt()
        val plain = BackupCrypto.decrypt(file, "correct horse battery")

        assertEquals(payload, String(plain, Charsets.UTF_8))
    }

    @Test
    fun headerNamesTheFormatAndTheVersion() {
        val file = encrypt()
        val header = String(file, 0, BackupCrypto.MAGIC.length, Charsets.US_ASCII)

        assertEquals("MYNEWSBACKUP1", header)
        assertTrue(file.size > BackupCrypto.MAGIC.length + 16 + 12 + 4)
    }

    @Test
    fun thePayloadIsNotInTheFile() {
        val file = encrypt()
        val text = String(file, Charsets.ISO_8859_1)

        assertFalse(text.contains("theme_mode"))
        assertFalse(text.contains("dark"))
    }

    @Test
    fun twoFilesWithTheSamePasswordDiffer() {
        val first = encrypt()
        val second = encrypt()

        // a fresh salt and a fresh IV every time: the same payload never encrypts to the same bytes
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun wrongPasswordIsRefused() {
        val file = encrypt()

        try {
            BackupCrypto.decrypt(file, "wrong password")
            fail("a wrong password must not open the file")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.WRONG_PASSWORD_OR_DAMAGED, e.failure)
        }
    }

    @Test
    fun truncatedFileIsRefused() {
        val file = encrypt()
        val cut = file.copyOfRange(0, file.size - 4)

        try {
            BackupCrypto.decrypt(cut, "correct horse battery")
            fail("a cut file must not open")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.WRONG_PASSWORD_OR_DAMAGED, e.failure)
        }
    }

    @Test
    fun fileShorterThanTheHeaderIsNotABackup() {
        val file = encrypt()
        val cut = file.copyOfRange(0, 10)

        try {
            BackupCrypto.decrypt(cut, "correct horse battery")
            fail("a stub must not open")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.NOT_A_BACKUP, e.failure)
        }
    }

    @Test
    fun anotherFileIsNotABackup() {
        val foreign = "<?xml version=\"1.0\"?><opml version=\"1.1\"></opml>".toByteArray()

        try {
            BackupCrypto.decrypt(foreign, "correct horse battery")
            fail("an OPML file must not open as a backup")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.NOT_A_BACKUP, e.failure)
        }
    }

    @Test
    fun anotherFormatVersionIsReportedAsSuch() {
        val file = encrypt()
        val magic = "MYNEWSBACKUP9".toByteArray(Charsets.US_ASCII)
        magic.copyInto(file, 0)

        try {
            BackupCrypto.decrypt(file, "correct horse battery")
            fail("a newer format version must not open")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.NEWER_VERSION, e.failure)
        }
    }

    @Test
    fun aChangedHeaderByteIsReportedAsDamaged() {
        val file = encrypt()
        // one bit of the salt: the key derived from it is another key, and the header is the AAD
        file[BackupCrypto.MAGIC.length] = (file[BackupCrypto.MAGIC.length].toInt() xor 0x01).toByte()

        try {
            BackupCrypto.decrypt(file, "correct horse battery")
            fail("a changed salt must not open")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertEquals(BackupCrypto.Failure.WRONG_PASSWORD_OR_DAMAGED, e.failure)
        }
    }

    @Test
    fun anEmptyPayloadRoundTrips() {
        val empty = BackupCrypto.encrypt(ByteArray(0), "correct horse battery")

        assertArrayEquals(ByteArray(0), BackupCrypto.decrypt(empty, "correct horse battery"))
    }
}
