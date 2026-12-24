package com.jocmp.capy.translation

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LlmProvidersTest {
    @Test
    fun everyKnownProviderIsUsable() {
        LlmProvider.entries.filterNot { it.isCustom }.forEach { provider ->
            assertTrue(provider.baseUrl.isNotEmpty(), "${provider.id} has no base URL")
            assertTrue(provider.models.isNotEmpty(), "${provider.id} has no models")
            assertTrue(provider.displayName.isNotEmpty(), "${provider.id} has no name")
        }
    }

    @Test
    fun baseURLsAreAlreadyNormalized() {
        LlmProvider.entries.forEach { provider ->
            if (provider.isCustom) return@forEach

            assertEquals(
                expected = provider.baseUrl,
                actual = normalizeEndpoint(provider.baseUrl),
                message = "${provider.id} would be rewritten",
            )
        }
    }

    @Test
    fun deepSeekIsTheFirstEntryWithItsOwnModel() {
        assertEquals("https://api.deepseek.com/v1", LlmProvider.DEEPSEEK.baseUrl)
        assertEquals("deepseek-chat", LlmProvider.DEEPSEEK.models.first())
    }

    @Test
    fun customIsTheFallback() {
        assertEquals(LlmProvider.CUSTOM, LlmProvider.fromId(""))
        assertEquals(LlmProvider.CUSTOM, LlmProvider.fromId("nope"))
        assertEquals(LlmProvider.CUSTOM, LlmProvider.fromEndpoint(""))
        assertEquals(LlmProvider.CUSTOM, LlmProvider.fromEndpoint("https://example.com/v1"))
        assertTrue(LlmProvider.CUSTOM.models.isEmpty())
        assertTrue(LlmProvider.CUSTOM.baseUrl.isEmpty())
    }

    @Test
    fun fromIdRoundTrips() {
        LlmProvider.entries.forEach { provider ->
            assertEquals(provider, LlmProvider.fromId(provider.id))
        }
    }

    @Test
    fun fromEndpointMatchesTheSavedAddress() {
        LlmProvider.entries.filterNot { it.isCustom }.forEach { provider ->
            assertEquals(provider, LlmProvider.fromEndpoint(provider.baseUrl))
        }

        assertEquals(
            expected = LlmProvider.DEEPSEEK,
            actual = LlmProvider.fromEndpoint("https://api.deepseek.com"),
        )
        assertEquals(
            expected = LlmProvider.GROQ,
            actual = LlmProvider.fromEndpoint("https://api.groq.com/openai/v1/"),
        )
    }

    @Test
    fun onlyCustomIsCustom() {
        assertTrue(LlmProvider.CUSTOM.isCustom)
        assertFalse(LlmProvider.DEEPSEEK.isCustom)
    }
}
