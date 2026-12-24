package com.capyreader.app.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class AppLanguageTest {
    @Test
    fun `system language comes first and is the empty tag`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.options.first())
        assertEquals(AppLanguage.languageTags.size + 1, AppLanguage.options.size)
    }

    @Test
    fun `empty and unknown values fall back to the system language`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.normalize(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.normalize(""))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.normalize("   "))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.normalize("xx"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.normalize("ru-RU"))
    }

    @Test
    fun `a known tag is kept whatever the case`() {
        assertEquals("ru", AppLanguage.normalize("ru"))
        assertEquals("ru", AppLanguage.normalize("RU"))
        assertEquals("ru", AppLanguage.normalize(" ru "))
        assertEquals("pt-BR", AppLanguage.normalize("pt-br"))
        assertEquals("zh-CN", AppLanguage.normalize("zh-cn"))
        assertEquals("sr-Latn", AppLanguage.normalize("SR-LATN"))
    }

    @Test
    fun `no duplicate tags and every tag parses into a language`() {
        assertEquals(AppLanguage.languageTags.size, AppLanguage.languageTags.toSet().size)

        AppLanguage.languageTags.forEach { tag ->
            val locale = Locale.forLanguageTag(tag)
            assertTrue("$tag has no language", locale.language.isNotBlank())
        }
    }

    @Test
    fun `languages are named in themselves`() {
        assertEquals("Русский", AppLanguage.displayName("ru", "System language"))
        assertEquals("Українська", AppLanguage.displayName("uk", "System language"))
        assertEquals("Deutsch", AppLanguage.displayName("de", "System language"))
        assertEquals("English", AppLanguage.displayName("en", "System language"))
        assertEquals("System language", AppLanguage.displayName(AppLanguage.SYSTEM, "System language"))
    }

    @Test
    fun `locale of the system choice is null`() {
        assertNull(AppLanguage.localeOf(AppLanguage.SYSTEM))
        assertEquals("ru", AppLanguage.localeOf("ru")?.language)
        assertEquals("BR", AppLanguage.localeOf("pt-BR")?.country)
    }

    /**
     * The picker must not offer a language this build has no strings for, and must not hide one it
     * does have. The `values-ca` folder holds 17 of 629 strings and is left out on purpose.
     */
    @Test
    fun `every translated folder is in the list`() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
        assumeTrue("res directory is not visible from the test", resDir != null)

        val folders = resDir!!.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").isFile }
            .filter { it.name != "values-ca" && !it.name.contains("night") }
            .map { folderToTag(it.name.removePrefix("values-")) }
            .toSet()

        assertEquals(folders, AppLanguage.languageTags.filter { it != "en" }.toSet())
    }

    @Test
    fun `the Russian file carries every English string`() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
        assumeTrue("res directory is not visible from the test", resDir != null)

        val english = stringNames(File(resDir!!, "values/strings.xml"))
        val russian = stringNames(File(resDir, "values-ru/strings.xml"))

        assertTrue(english.isNotEmpty())
        assertEquals(emptySet<String>(), english - russian)
    }

    private fun folderToTag(folder: String): String {
        // `values-nb-rNO` is plain Norwegian in this build; `values-b+sr+Latn` is the script form.
        if (folder == "nb-rNO") {
            return "nb"
        }

        return folder
            .replace(Regex("^b\\+"), "")
            .replace("+", "-")
            .replace(Regex("-r([A-Z]{2})$"), "-$1")
    }

    private fun stringNames(file: File): Set<String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val names = mutableSetOf<String>()

        for (index in 0 until nodes.length) {
            val name = nodes.item(index).attributes?.getNamedItem("name")?.nodeValue

            if (name != null) {
                names.add(name)
            }
        }

        return names
    }
}
