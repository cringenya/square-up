package squareup.mobile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AddressTest {
    @Test
    fun acceptsEmulatorLanAndHttpsAddresses() {
        assertEquals("http://10.0.2.2:8080", normalizeAddress(" http://10.0.2.2:8080/square-up/ "))
        assertEquals("http://192.168.1.10:8080", normalizeAddress("http://192.168.1.10:8080"))
        assertEquals("https://example.org", normalizeAddress("https://example.org/"))
    }

    @Test
    fun rejectsCredentialsAndUnrelatedPaths() {
        for (input in listOf("localhost:8080", "file:///tmp", "https://a:b@example.org", "https://example.org/v1", "https://example.org?x=1", "https://example.org/#x")) {
            assertNull(normalizeAddress(input), input)
        }
    }
}
