package com.capyreader.app.translation

import com.google.mlkit.common.MlKitException
import com.jocmp.capy.translation.TranslationError
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 0.5.2 crash, reproduced without ML Kit and without an emulator.
 *
 * Translation.getClient threw
 *   `NullPointerException: Attempt to read from field 'aq8 u97.c' on a null object reference`
 * while the translator was being created, the exception travelled out of the coroutine and the
 * app was closed. Every ML Kit call now goes through [mlKitGuard], so the very same exception has
 * to come back as [TranslationError.LOCAL_MODEL] and be shown as a snackbar.
 */
class MlKitGuardTest {
    /** The exception from the crash log, verbatim. */
    private fun crashFromGetClient() = NullPointerException(
        "Attempt to read from field 'aq8 u97.c' on a null object reference"
    )

    @Test
    fun nullFactoryFromGetClientBecomesLocalModelError() = runBlocking {
        val crash = crashFromGetClient()

        val result = mlKitGuard<Unit> { throw crash }

        assertTrue(result.isFailure)
        assertSame(crash, result.exceptionOrNull())
        assertEquals(TranslationError.LOCAL_MODEL, mlKitError(result.exceptionOrNull()!!))
    }

    @Test
    fun renamedLambdaMethodsAreReturnedNotThrown() = runBlocking {
        val result = mlKitGuard<Unit> {
            throw NoSuchMethodError("no onSuccess(Ljava/lang/Object;)V")
        }

        assertTrue(result.isFailure)
        assertEquals(TranslationError.LOCAL_MODEL, mlKitError(result.exceptionOrNull()!!))
    }

    @Test
    fun uninitialisedMlKitIsReturnedNotThrown() = runBlocking {
        val result = mlKitGuard<Unit> {
            throw IllegalStateException("MlKitContext has not been initialized")
        }

        assertTrue(result.isFailure)
        assertEquals(TranslationError.LOCAL_MODEL, mlKitError(result.exceptionOrNull()!!))
    }

    @Test
    fun failedModelDownloadStaysANetworkError() {
        // Built by mockk: the real constructor of MlKitException goes through
        // android.text.TextUtils, which is not available off-device.
        val failure = mockk<MlKitException>(relaxed = true)

        assertEquals(TranslationError.NETWORK, mlKitError(failure))
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsRethrown(): Unit = runBlocking {
        mlKitGuard<Unit> { throw CancellationException("the reader left the article") }
    }

    @Test
    fun successIsPassedThrough() = runBlocking {
        assertEquals(7, mlKitGuard { 7 }.getOrNull())
    }
}
