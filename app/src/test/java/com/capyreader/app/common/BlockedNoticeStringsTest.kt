package com.capyreader.app.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * B: the notice a site that closed its door gets is interface text, and both default locales must
 * carry it. [StringParityTest] already holds the two sets to the same keys; this test names the
 * three keys of the notice, so a rename or a lost translation fails on its own name.
 */
class BlockedNoticeStringsTest {
    @Test
    fun bothDefaultLocalesCarryTheBlockedNotice() {
        for (locale in LOCALES) {
            val values = readStrings(locale)

            for (key in KEYS) {
                val value = values[key]

                assertTrue("$locale has no <string name=\"$key\">", value != null)
                assertTrue("$locale/$key is blank", value.orEmpty().isNotBlank())
            }
        }
    }

    @Test
    fun theRussianNoticeIsNotWordForWordEnglish() {
        val english = readStrings(ENGLISH)
        val russian = readStrings(RUSSIAN)

        assertEquals(
            "the Russian notice repeats the English text",
            emptyList<String>(),
            KEYS.filter { english[it] == russian[it] },
        )
    }

    private fun readStrings(path: String): Map<String, String> {
        val file = File(resDirectory, path)

        check(file.isFile) { "Missing strings file: ${file.absolutePath}" }

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val values = linkedMapOf<String, String>()

        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element

            values[element.getAttribute("name")] = element.textContent.trim()
        }

        check(values.isNotEmpty()) { "No <string> entries in ${file.absolutePath}" }

        return values
    }

    private companion object {
        const val ENGLISH = "values/strings.xml"
        const val RUSSIAN = "values-ru/strings.xml"

        val LOCALES = listOf(ENGLISH, RUSSIAN)

        val KEYS = listOf(
            "reader_blocked_title",
            "reader_blocked_message",
            "reader_blocked_message_cloudflare",
        )

        /** Unit tests start in the module directory; a run from the root walks up to the settings. */
        val resDirectory: File = run {
            val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
            val root = generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile }
                ?: error("No settings.gradle.kts above ${start.absolutePath}")
            val candidates = listOf(
                File(root, "app/src/main/res"),
                File(root, "src/main/res"),
            )

            candidates.firstOrNull { File(it, ENGLISH).isFile }
                ?: error("No src/main/res/values/strings.xml under ${root.absolutePath}")
        }
    }
}
