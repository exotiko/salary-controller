package br.com.salarycontroller.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class LocalServerDiscoveryTest {
    @Test
    fun parsesValidDiscoveryIdentityAndRejectsInvalidResponses() {
        val valid = DiscoveryProtocol.parseIdentity(
            "http://192.168.0.10:8080/",
            """{"service":"salary-controller","protocol":1,"serverId":"server-1"}"""
        )
        assertNotNull(valid)
        assertEquals("http://192.168.0.10:8080", valid!!.baseUrl)
        assertEquals("server-1", valid.serverId)
        assertEquals(1, valid.protocol)

        val invalid = listOf(
            "not json",
            """{"service":"other","protocol":1,"serverId":"server-1"}""",
            """{"protocol":1,"serverId":"server-1"}""",
            """{"service":"salary-controller","serverId":"server-1"}""",
            """{"service":"salary-controller","protocol":"1","serverId":"server-1"}""",
            """{"service":"salary-controller","protocol":2,"serverId":"server-1"}""",
            """{"service":"salary-controller","protocol":1.5,"serverId":"server-1"}""",
            """{"service":"salary-controller","protocol":1,"serverId":""}""",
            """{"service":"salary-controller","protocol":1,"serverId":"has space"}""",
            """{"service":"salary-controller","protocol":1}"""
        )
        for (json in invalid) {
            assertNull(json, DiscoveryProtocol.parseIdentity("http://192.168.0.10:8080", json))
        }
        assertNull(
            DiscoveryProtocol.parseIdentity(
                "http://8.8.8.8:8080",
                """{"service":"salary-controller","protocol":1,"serverId":"server-1"}"""
            )
        )
    }

    @Test
    fun generatesSubnetCandidatesFor24And25AndCapsWiderPrefixesTo24() {
        val slash24 = DiscoveryProtocol.subnetCandidates("192.168.0.23", 24)
        assertEquals(253, slash24.size)
        assertEquals("192.168.0.1", slash24.first())
        assertEquals("192.168.0.254", slash24.last())
        assertFalse("192.168.0.23" in slash24)
        assertEquals(slash24.sortedBy { it.split('.').last().toInt() }, slash24)

        val slash25 = DiscoveryProtocol.subnetCandidates("192.168.0.130", 25)
        assertEquals(253, slash25.size)
        assertEquals("192.168.0.1", slash25.first())
        assertEquals("192.168.0.254", slash25.last())
        assertFalse("192.168.0.130" in slash25)
        assertTrue(slash25.all { it.startsWith("192.168.0.") })

        val slash16 = DiscoveryProtocol.subnetCandidates("10.1.5.23", 16)
        assertEquals(253, slash16.size)
        assertEquals("10.1.5.1", slash16.first())
        assertEquals("10.1.5.254", slash16.last())
        assertFalse("10.1.5.23" in slash16)
        assertTrue(slash16.all { it.startsWith("10.1.5.") })

        assertEquals(253, DiscoveryProtocol.subnetCandidates("192.168.0.23", 32).size)
        assertEquals(
            254,
            DiscoveryProtocol.subnetCandidates("192.168.0.0", 31).size
        )
        assertTrue(
            "server host must remain a candidate even when Android reports /30",
            "192.168.15.3" in DiscoveryProtocol.subnetCandidates("192.168.15.2", 30)
        )
    }

    @Test
    fun probesCandidatesInBatchesWithBoundedConcurrencyAndDeduplicatesByServerId() {
        val probed = ConcurrentHashMap.newKeySet<String>()
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val discovery = LocalServerDiscovery(
            network = wifi("192.168.0.23", 24),
            probe = { baseUrl ->
                probed.add(baseUrl)
                val current = active.incrementAndGet()
                maxActive.accumulateAndGet(current, ::maxOf)
                try {
                    Thread.sleep(2)
                } finally {
                    active.decrementAndGet()
                }
                when (baseUrl) {
                    "http://192.168.0.10:8080" ->
                        DiscoveredServer(baseUrl, "server-a")
                    "http://192.168.0.11:8080" ->
                        DiscoveredServer(baseUrl, "server-a")
                    "http://192.168.0.12:8080" ->
                        DiscoveredServer(baseUrl, "server-b")
                    else -> null
                }
            },
            batchSize = 4
        )

        val servers = discovery.findAll()
        assertEquals(listOf("server-a", "server-b"), servers.map { it.serverId })
        assertEquals(
            listOf("http://192.168.0.10:8080", "http://192.168.0.12:8080"),
            servers.map { it.baseUrl }
        )
        assertEquals(253, probed.size)
        assertTrue(probed.all { it.startsWith("http://192.168.0.") && it.endsWith(":8080") })
        assertTrue("max concurrency was ${maxActive.get()}", maxActive.get() <= 4)
    }

    @Test
    fun findFirstStopsAfterFirstValidServerInsteadOfScanningTheWholeSubnet() {
        val probed = ConcurrentHashMap.newKeySet<String>()
        val discovery = LocalServerDiscovery(
            network = wifi("192.168.15.2", 24),
            probe = { baseUrl ->
                probed.add(baseUrl)
                if (baseUrl == "http://192.168.15.3:8080") {
                    DiscoveredServer(baseUrl, "server-1")
                } else {
                    null
                }
            }
        )
        val found = discovery.findFirst()
        assertEquals("http://192.168.15.3:8080", found?.baseUrl)
        assertTrue("http://192.168.15.3:8080" in probed)
        assertTrue("expected only the first batch, got ${probed.size}", probed.size <= 16)
    }

    @Test
    fun findAllReturnsEmptyWhenNoServerAnswersAndPinnedReturnsNull() {
        val discovery = LocalServerDiscovery(
            network = wifi("192.168.15.2", 24),
            probe = { null },
            batchSize = 32
        )
        assertTrue(discovery.findAll().isEmpty())
        assertNull(discovery.findFirst())
        assertNull(discovery.findPinned("server-1", null))
    }

    @Test
    fun legacyHintUrlIsProbedBeforeSubnetSweepAndNonLocalHintsAreIgnored() {
        val probes = ConcurrentHashMap.newKeySet<String>()
        val discovery = LocalServerDiscovery(
            network = wifi("10.0.0.5", 24),
            probe = { baseUrl ->
                probes.add(baseUrl)
                if (baseUrl == "http://192.168.15.3:8080") {
                    DiscoveredServer(baseUrl, "server-1")
                } else {
                    null
                }
            },
            hintUrls = listOf("http://192.168.15.3:8080/", "http://8.8.8.8:8080")
        )
        val found = discovery.findFirst()
        assertEquals("http://192.168.15.3:8080", found?.baseUrl)
        assertEquals(setOf("http://192.168.15.3:8080"), probes)
    }

    @Test
    fun doesNotProbeWhenNotOnWifi() {
        val probes = AtomicInteger(0)
        val discovery = LocalServerDiscovery(
            network = { null },
            probe = {
                probes.incrementAndGet()
                DiscoveredServer(it, "server-a")
            },
            hintUrls = listOf("http://192.168.15.3:8080")
        )
        assertFalse(discovery.isOnWifi())
        assertTrue(discovery.findAll().isEmpty())
        assertNull(discovery.findFirst())
        assertNull(discovery.validateCached("http://192.168.0.10:8080", "server-a"))
        assertNull(discovery.findPinned("server-a", "http://192.168.0.10:8080"))
        assertEquals(0, probes.get())
    }

    @Test
    fun cachedIdentityMatchIsUsedWithoutSweeping() {
        val probed = ArrayList<String>()
        val discovery = LocalServerDiscovery(
            network = wifi("192.168.0.23", 24),
            probe = { baseUrl ->
                probed.add(baseUrl)
                if (baseUrl == "http://192.168.0.50:8080") {
                    DiscoveredServer(baseUrl, "server-a")
                } else {
                    null
                }
            }
        )
        val cached = discovery.validateCached("http://192.168.0.50:8080/", "server-a")
        assertNotNull(cached)
        assertEquals("http://192.168.0.50:8080", cached!!.baseUrl)
        assertEquals(listOf("http://192.168.0.50:8080"), probed)

        val nonLocalProbes = ArrayList<String>()
        val filtered = LocalServerDiscovery(
            network = wifi("192.168.0.23", 24),
            probe = { nonLocalProbes.add(it); DiscoveredServer(it, "server-a") }
        )
        assertNull(filtered.validateCached("http://8.8.8.8:8080", "server-a"))
        assertTrue(nonLocalProbes.isEmpty())
    }

    @Test
    fun cachePointingAtDifferentServerTriggersSweepAndPinnedMismatchReturnsNull() {
        val probed = ConcurrentHashMap.newKeySet<String>()
        val discovery = LocalServerDiscovery(
            network = wifi("192.168.0.23", 24),
            probe = { baseUrl ->
                probed.add(baseUrl)
                when (baseUrl) {
                    "http://192.168.0.50:8080" -> DiscoveredServer(baseUrl, "other-server")
                    "http://192.168.0.60:8080" -> DiscoveredServer(baseUrl, "server-a")
                    else -> null
                }
            }
        )
        val pinned = discovery.findPinned("server-a", "http://192.168.0.50:8080")
        assertNotNull(pinned)
        assertEquals("http://192.168.0.60:8080", pinned!!.baseUrl)
        assertTrue("http://192.168.0.50:8080" in probed)
        assertTrue("http://192.168.0.60:8080" in probed)
        assertTrue(probed.size > 1)

        val noMatch = LocalServerDiscovery(
            network = wifi("192.168.0.23", 24),
            probe = { baseUrl -> DiscoveredServer(baseUrl, "other-server") }
        )
        assertNull(noMatch.findPinned("server-a", "http://192.168.0.50:8080"))
    }

    private fun wifi(address: String, prefixLength: Int) = object : DiscoveryNetwork {
        override fun currentWifiIpv4(): WifiIpv4 = WifiIpv4(address, prefixLength)
    }
}
