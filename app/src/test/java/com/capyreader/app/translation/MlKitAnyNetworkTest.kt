package com.capyreader.app.translation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P7 asked ML Kit to download the language model over Wi-Fi only. The owner's phone has no Wi-Fi at
 * all — it runs on mobile data — so the download waited for a network that never came, the model was
 * never fetched, translation never worked, and the journal had not one line about the download to
 * say so.
 *
 * The engine source is read as text, the way [com.capyreader.app.common.StringParityTest] reads the
 * string resources, so a `requireWifi()` that comes back fails this test instead of quietly
 * disabling translation on a phone without Wi-Fi.
 */
class MlKitAnyNetworkTest {
    @Test
    fun theModelDownloadDoesNotRequireWifi() {
        val engine = File(
            System.getProperty("user.dir") +
                "/src/main/java/com/capyreader/app/translation/MlKitTranslationEngine.kt"
        )

        if (!engine.isFile) {
            // A missing source is a failure, never a skip: a test that cannot look at the file
            // would pass on the very defect it exists to catch.
            throw AssertionError(
                "Cannot read the engine source at ${engine.absolutePath}. Unit tests are expected " +
                    "to start in the app module directory (user.dir=${System.getProperty("user.dir")})."
            )
        }

        val source = engine.readText()

        assertTrue(
            "No downloadModelIfNeeded in ${engine.absolutePath}: the file read is not the engine.",
            source.contains("downloadModelIfNeeded")
        )

        assertFalse(
            "MlKitTranslationEngine.kt asks for Wi-Fi again (requireWifi). On a phone whose only " +
                "connection is mobile data the language model is then never downloaded and " +
                "translation never works.",
            source.contains("requireWifi")
        )
    }
}
