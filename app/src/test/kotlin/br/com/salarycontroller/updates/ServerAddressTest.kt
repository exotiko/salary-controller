package br.com.salarycontroller.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerAddressTest {
    @Test
    fun acceptsPrivateAndLocalAddressesAndNormalizesThem() {
        assertEquals("http://192.168.0.10:8080", ServerAddress.normalizeAndValidate("192.168.0.10:8080"))
        assertEquals("http://192.168.0.10:8080", ServerAddress.normalizeAndValidate("  http://192.168.0.10:8080/  "))
        assertEquals("http://10.0.0.5", ServerAddress.normalizeAndValidate("http://10.0.0.5"))
        assertEquals("http://172.16.0.1:9000", ServerAddress.normalizeAndValidate("172.16.0.1:9000"))
        assertEquals("http://172.31.255.254", ServerAddress.normalizeAndValidate("172.31.255.254"))
        assertEquals("http://127.0.0.1:8080", ServerAddress.normalizeAndValidate("127.0.0.1:8080"))
        assertEquals("http://169.254.1.1:8080", ServerAddress.normalizeAndValidate("169.254.1.1:8080"))
        assertEquals("http://localhost:8080", ServerAddress.normalizeAndValidate("localhost:8080"))
        assertEquals("http://my-pc.local:8080", ServerAddress.normalizeAndValidate("My-PC.local:8080"))
        assertEquals("http://[::1]:8080", ServerAddress.normalizeAndValidate("http://[::1]:8080"))
        assertEquals("http://[fe80::1]:8080", ServerAddress.normalizeAndValidate("http://[fe80::1]:8080"))
        assertEquals("http://[fd00::10]:8080", ServerAddress.normalizeAndValidate("http://[fd00::10]:8080"))
    }

    @Test
    fun rejectsPublicAndMalformedAddresses() {
        val invalid = listOf(
            "",
            "http://8.8.8.8:8080",
            "http://example.com:8080",
            "192.168.1.1.evil.com:8080",
            "http://192.168.0.10@evil.com:8080",
            "http://192.168.0.10:8080/latest.json",
            "http://192.168.0.10:8080?x=1",
            "http://192.168.0.10:8080#frag",
            "https://192.168.0.10:8080",
            "ftp://192.168.0.10:8080",
            "http://0.0.0.0:8080",
            "http://224.0.0.1:8080",
            "http://256.168.0.1:8080",
            "http://192.168.0.10:0",
            "http://192.168.0.10:65536",
            "http://192.168.0.10:abc",
            "http://192.168.0.10:",
            "http://::1:8080",
            "http://[2001:db8::1]:8080",
            "http://notlocal",
            "http://local",
            "http://foo.local.evil.com:8080"
        )
        for (address in invalid) {
            assertThrows(address, IllegalArgumentException::class.java) {
                ServerAddress.normalizeAndValidate(address)
            }
        }
    }
}
