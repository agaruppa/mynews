package com.capyreader.app.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The container of a My News settings backup: a plain header, then one AES-256-GCM ciphertext.
 *
 * ```
 * "MYNEWSBACKUP1" | salt (16) | iv (12) | iterations (4, big-endian) | ciphertext + tag (16)
 * ```
 *
 * The key is derived from the password with PBKDF2-HMAC-SHA256 ([ITERATIONS] rounds, a random
 * 16-byte salt), never stored anywhere: without the password the file cannot be opened. The whole
 * header is passed to the cipher as additional authenticated data, so a flipped byte in the salt,
 * the IV or the iteration count is reported as a damaged file instead of a wrong password.
 *
 * Pure JVM on purpose: the tests drive it without an Android device.
 */
object BackupCrypto {
    /** The header that names the format and its version ("1"). */
    const val MAGIC = "MYNEWSBACKUP1"

    /** The part of the header that names the format without the version digit. */
    const val MAGIC_PREFIX = "MYNEWSBACKUP"

    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val ITERATIONS = 200_000

    private const val ITERATIONS_BYTES = 4
    private const val HEADER_BYTES = MAGIC.length + SALT_BYTES + IV_BYTES + ITERATIONS_BYTES
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_ALGORITHM = "AES"
    private const val DERIVATION = "PBKDF2WithHmacSHA256"

    /** Why a file could not be opened, in the words the screen shows. */
    enum class Failure {
        /** Not a My News backup at all, or cut off before the header ends. */
        NOT_A_BACKUP,

        /** Written by a newer My News: this build does not know its format. */
        NEWER_VERSION,

        /** The password is wrong, or the file was changed after it was written. */
        WRONG_PASSWORD_OR_DAMAGED,
    }

    class InvalidBackupException(val failure: Failure) : Exception(failure.name)

    fun encrypt(
        payload: ByteArray,
        password: String,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val header = header(salt, iv, ITERATIONS)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            secretKey(password, salt, ITERATIONS),
            GCMParameterSpec(TAG_BITS, iv),
        )
        cipher.updateAAD(header)

        return header + cipher.doFinal(payload)
    }

    fun decrypt(file: ByteArray, password: String): ByteArray {
        if (file.size < HEADER_BYTES) {
            throw InvalidBackupException(Failure.NOT_A_BACKUP)
        }

        val magic = String(file, 0, MAGIC.length, Charsets.US_ASCII)

        if (!magic.startsWith(MAGIC_PREFIX)) {
            throw InvalidBackupException(Failure.NOT_A_BACKUP)
        }

        if (magic != MAGIC) {
            throw InvalidBackupException(Failure.NEWER_VERSION)
        }

        val header = file.copyOfRange(0, HEADER_BYTES)
        val salt = file.copyOfRange(MAGIC.length, MAGIC.length + SALT_BYTES)
        val iv = file.copyOfRange(
            MAGIC.length + SALT_BYTES,
            MAGIC.length + SALT_BYTES + IV_BYTES,
        )
        val iterations = readIterations(file)

        if (iterations <= 0) {
            throw InvalidBackupException(Failure.WRONG_PASSWORD_OR_DAMAGED)
        }

        val ciphertext = file.copyOfRange(HEADER_BYTES, file.size)

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(password, salt, iterations),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw InvalidBackupException(Failure.WRONG_PASSWORD_OR_DAMAGED)
        }
    }

    private fun header(salt: ByteArray, iv: ByteArray, iterations: Int): ByteArray {
        val header = ByteArray(HEADER_BYTES)
        val magic = MAGIC.toByteArray(Charsets.US_ASCII)
        magic.copyInto(header, 0)
        salt.copyInto(header, MAGIC.length)
        iv.copyInto(header, MAGIC.length + SALT_BYTES)
        writeIterations(header, MAGIC.length + SALT_BYTES + IV_BYTES, iterations)
        return header
    }

    private fun writeIterations(target: ByteArray, at: Int, iterations: Int) {
        target[at] = (iterations ushr 24 and 0xFF).toByte()
        target[at + 1] = (iterations ushr 16 and 0xFF).toByte()
        target[at + 2] = (iterations ushr 8 and 0xFF).toByte()
        target[at + 3] = (iterations and 0xFF).toByte()
    }

    private fun readIterations(file: ByteArray): Int {
        val at = MAGIC.length + SALT_BYTES + IV_BYTES
        return ((file[at].toInt() and 0xFF) shl 24) or
            ((file[at + 1].toInt() and 0xFF) shl 16) or
            ((file[at + 2].toInt() and 0xFF) shl 8) or
            (file[at + 3].toInt() and 0xFF)
    }

    private fun secretKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        val derived = SecretKeyFactory.getInstance(DERIVATION).generateSecret(spec).encoded
        return SecretKeySpec(derived, KEY_ALGORITHM)
    }
}
