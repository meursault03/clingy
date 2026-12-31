package app.clingy.data

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun rejectsWrongDigestTruncationExtraBytesAndMislabelledVersions() = runTest {
        val update = AppUpdate("0.4.0", 40000, 3, digest)
        val output = ByteArrayOutputStream()
        update.copyVerified("abc".byteInputStream(), output)
        assertEquals("abc", output.toString())
        for (bad in listOf("ab", "abcd", "abd")) {
            assertTrue(runCatching { update.copyVerified(bad.byteInputStream(), ByteArrayOutputStream()) }.isFailure)
        }
        assertThrows(IllegalArgumentException::class.java) { update.copy(code = 30000) }
        assertThrows(IllegalArgumentException::class.java) { update.copy(sha256 = "wrong") }
    }
}
