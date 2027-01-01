package app.clingy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushRelayClientTest {
    @Test
    fun acceptsValidHttpsBaseUrlsAndNormalizesTrailingSlash() {
        assertEquals(
            "https://relay.example.workers.dev",
            PushRelayClient.normalizeHttpsBaseUrl("  https://relay.example.workers.dev/  ")
        )
        assertEquals(
            "https://relay.example.workers.dev/sub",
            PushRelayClient.normalizeHttpsBaseUrl("https://relay.example.workers.dev/sub/")
        )
    }

    @Test
    fun rejectsInsecureOrMalformedBaseUrls() {
        val rejected = listOf(
            "",
            "   ",
            "http://relay.example.workers.dev",
            "https://user:pass@relay.example.workers.dev",
            "https://relay.example.workers.dev?foo=bar",
            "https://relay.example.workers.dev#frag",
            "https://relay.example.workers.dev/with space",
            "https://",
            "ftp://relay.example.workers.dev"
        )
        for (value in rejected) {
            assertNull("Expected rejection for: $value", PushRelayClient.normalizeHttpsBaseUrl(value))
        }
    }
}
