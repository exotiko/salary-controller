package br.com.salarycontroller.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import br.com.salarycontroller.updates.ServerAddress
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

const val DISCOVERY_PORT = 8080

data class DiscoveredServer(
    @JvmField val baseUrl: String,
    @JvmField val serverId: String,
    @JvmField val protocol: Int = DiscoveryProtocol.PROTOCOL
)

data class WifiIpv4(
    @JvmField val address: String,
    @JvmField val prefixLength: Int
)

fun interface DiscoveryNetwork {
    /** Returns the phone's current IPv4 address/prefix on Wi-Fi, or null when not on Wi-Fi. */
    fun currentWifiIpv4(): WifiIpv4?
}

fun interface CandidateProbe {
    /** Probes one local base URL (for example http://192.168.0.10:8080) for /discover. */
    fun probe(baseUrl: String): DiscoveredServer?
}

interface ServerDiscovery {
    fun isOnWifi(): Boolean

    fun findAll(): List<DiscoveredServer>

    fun findFirst(): DiscoveredServer? = findAll().firstOrNull()

    fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer?

    fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer?
}

object DiscoveryProtocol {
    const val PORT = DISCOVERY_PORT
    const val PROTOCOL = 1
    const val SERVICE = "salary-controller"
    const val PATH = "/discover"
    const val MAX_RESPONSE_BYTES = 4096
    private val SERVER_ID_REGEX = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    /** Validates a /discover JSON response and returns the discovered server, or null when invalid. */
    fun parseIdentity(baseUrl: String, json: String): DiscoveredServer? {
        val normalizedBase = try {
            ServerAddress.normalizeAndValidate(baseUrl)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        if (root.optString("service", "") != SERVICE) return null
        val protocolValue = root.opt("protocol")
        if (protocolValue !is Number) return null
        if (protocolValue.toDouble() != PROTOCOL.toDouble()) return null
        val serverId = root.optString("serverId", "").trim()
        if (!SERVER_ID_REGEX.matches(serverId)) return null
        return DiscoveredServer(normalizedBase, serverId, PROTOCOL)
    }

    /**
     * Returns host addresses to probe on [PORT] in ascending order, excluding the phone's own IP.
     * Always uses the phone's /24: some devices report /30-/32 masks even though the LAN server
     * is reachable through the same local /24, which would otherwise leave no useful candidates.
     */
    fun subnetCandidates(localIpv4: String, prefixLength: Int): List<String> {
        require(prefixLength in 0..32) { "Invalid IPv4 prefix length: $prefixLength" }
        val ownIp = parseIpv4(localIpv4).toLong() and 0xFFFFFFFFL
        val network = ownIp and 0xFFFFFF00L
        val result = ArrayList<String>(254)
        var current = network + 1
        while (current < network + 255) {
            if (current != ownIp) result.add(formatIpv4(current))
            current++
        }
        return result
    }

    private fun parseIpv4(value: String): Int {
        val parts = value.trim().split('.')
        require(parts.size == 4) { "Invalid IPv4 address: $value" }
        var result = 0
        for (part in parts) {
            require(part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' }) {
                "Invalid IPv4 address: $value"
            }
            val octet = part.toIntOrNull() ?: throw IllegalArgumentException("Invalid IPv4 address: $value")
            require(octet in 0..255) { "Invalid IPv4 address: $value" }
            result = (result shl 8) or octet
        }
        return result
    }

    private fun formatIpv4(value: Long): String =
        "${(value shr 24) and 0xFF}.${(value shr 16) and 0xFF}.${(value shr 8) and 0xFF}.${value and 0xFF}"
}

class HttpDiscoveryProbe(
    private val connectTimeoutMs: Int = 1500,
    private val readTimeoutMs: Int = 2000
) : CandidateProbe {
    override fun probe(baseUrl: String): DiscoveredServer? {
        val normalizedBase = try {
            ServerAddress.normalizeAndValidate(baseUrl)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val connection = try {
            URL(normalizedBase + DiscoveryProtocol.PATH).openConnection() as? HttpURLConnection
        } catch (e: Exception) {
            null
        } ?: return null
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = readLimited(connection.inputStream, DiscoveryProtocol.MAX_RESPONSE_BYTES) ?: return null
            DiscoveryProtocol.parseIdentity(normalizedBase, String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray? {
        input.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) break
                if (output.size() + read > limit) return null
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}

class AndroidDiscoveryNetwork(context: Context) : DiscoveryNetwork {
    private val appContext = context.applicationContext

    override fun currentWifiIpv4(): WifiIpv4? {
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = connectivity.activeNetwork ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val linkProperties = connectivity.getLinkProperties(network) ?: return null
        for (linkAddress in linkProperties.linkAddresses) {
            val address = linkAddress.address
            if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                val host = address.hostAddress ?: continue
                if (host.count { it == '.' } == 3) {
                    return WifiIpv4(host, linkAddress.prefixLength)
                }
            }
        }
        return null
    }
}

/**
 * Finds the local server by directly probing HTTP /discover on port 8080 in small batches,
 * instead of opening hundreds of TCP connections at once. Early exit happens as soon as
 * the requested server (or the first valid server for update checks) answers.
 */
class LocalServerDiscovery(
    private val network: DiscoveryNetwork,
    private val probe: CandidateProbe,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val hintUrls: List<String> = emptyList()
) : ServerDiscovery {
    constructor(context: Context) : this(
        AndroidDiscoveryNetwork(context),
        HttpDiscoveryProbe(),
        DEFAULT_BATCH_SIZE,
        LegacyServerHints.read(context)
    )

    override fun isOnWifi(): Boolean = network.currentWifiIpv4() != null

    private fun probeHintUrls(): List<DiscoveredServer> {
        if (hintUrls.isEmpty()) return emptyList()
        val found = ArrayList<DiscoveredServer>()
        for (raw in hintUrls) {
            val normalized = try {
                ServerAddress.normalizeAndValidate(raw)
            } catch (e: IllegalArgumentException) {
                continue
            }
            probe.probe(normalized)?.let { found.add(it) }
        }
        return found.distinctBy { it.serverId }
    }

    private fun candidateHosts(): List<String>? {
        val wifi = network.currentWifiIpv4() ?: return null
        return try {
            DiscoveryProtocol.subnetCandidates(wifi.address, wifi.prefixLength)
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun probeHosts(
        hosts: List<String>,
        stopOn: ((DiscoveredServer) -> Boolean)? = null
    ): List<DiscoveredServer> {
        if (hosts.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(batchSize.coerceAtLeast(1), hosts.size)) { runnable ->
            Thread(runnable, "local-server-discovery").apply { isDaemon = true }
        }
        val completion = ExecutorCompletionService<DiscoveredServer?>(pool)
        val futures = ArrayList<Future<DiscoveredServer?>>(hosts.size)
        try {
            for (ip in hosts) {
                futures.add(completion.submit(Callable { probe.probe("http://$ip:$DISCOVERY_PORT") }))
            }
            val found = ArrayList<DiscoveredServer>()
            var remaining = hosts.size
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_BATCH_MS.toLong())
            while (remaining > 0) {
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
                if (remainingMs <= 0) break
                val future = completion.poll(minOf(remainingMs, 1000L), TimeUnit.MILLISECONDS) ?: continue
                remaining--
                val server = try {
                    future.get()
                } catch (e: Exception) {
                    null
                } ?: continue
                found.add(server)
                if (stopOn != null && stopOn(server)) break
            }
            return found.sortedBy { it.baseUrl }
        } finally {
            for (future in futures) future.cancel(true)
            pool.shutdownNow()
        }
    }

    private fun probeInBatches(
        candidates: List<String>,
        stopOn: ((DiscoveredServer) -> Boolean)? = null
    ): List<DiscoveredServer> {
        val found = ArrayList<DiscoveredServer>()
        for (batch in candidates.chunked(batchSize.coerceAtLeast(1))) {
            val batchFound = probeHosts(batch, stopOn)
            found.addAll(batchFound)
            if (stopOn != null) {
                val match = batchFound.firstOrNull(stopOn)
                if (match != null) return listOf(match)
            }
        }
        return found.distinctBy { it.serverId }.sortedBy { it.baseUrl }
    }

    override fun findAll(): List<DiscoveredServer> {
        if (!isOnWifi()) return emptyList()
        val hints = probeHintUrls()
        val candidates = candidateHosts() ?: return hints
        val scanned = if (candidates.isEmpty()) emptyList() else probeInBatches(candidates)
        return (hints + scanned).distinctBy { it.serverId }.sortedBy { it.baseUrl }
    }

    override fun findFirst(): DiscoveredServer? {
        if (!isOnWifi()) return null
        probeHintUrls().firstOrNull()?.let { return it }
        val candidates = candidateHosts() ?: return null
        if (candidates.isEmpty()) return null
        return probeInBatches(candidates) { true }.firstOrNull()
    }

    override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? {
        if (cachedUrl.isNullOrBlank() || expectedServerId.isBlank()) return null
        if (!isOnWifi()) return null
        val normalized = try {
            ServerAddress.normalizeAndValidate(cachedUrl)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return probe.probe(normalized)?.takeIf { it.serverId == expectedServerId }
    }

    override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? {
        if (pinnedServerId.isBlank()) return null
        if (!isOnWifi()) return null
        validateCached(cachedUrl, pinnedServerId)?.let { return it }
        probeHintUrls().firstOrNull { it.serverId == pinnedServerId }?.let { return it }
        val candidates = candidateHosts() ?: return null
        if (candidates.isEmpty()) return null
        return probeInBatches(candidates) { it.serverId == pinnedServerId }
            .firstOrNull { it.serverId == pinnedServerId }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 16
        private const val MAX_BATCH_MS = 20_000L
    }
}

/** Reads server addresses saved by the old manual-address UI so upgrades can find their server immediately. */
object LegacyServerHints {
    private val SOURCES = listOf(
        "app_updates" to "server_url",
        "app_sync" to "server_url"
    )

    fun read(context: Context): List<String> {
        val result = LinkedHashSet<String>()
        for ((preferencesName, key) in SOURCES) {
            val raw = context.applicationContext
                .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
                .getString(key, null)
                ?: continue
            try {
                result.add(ServerAddress.normalizeAndValidate(raw))
            } catch (e: IllegalArgumentException) {
                // Ignore stale invalid addresses.
            }
        }
        return result.toList()
    }
}
