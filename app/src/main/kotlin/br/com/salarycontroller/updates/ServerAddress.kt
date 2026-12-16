package br.com.salarycontroller.updates

import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException

/** Normalizes and restricts update server addresses to the local network. */
object ServerAddress {
    @JvmStatic
    fun normalizeAndValidate(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("Informe o endereço do servidor local.")
        val candidate = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val uri: URI = try {
            URI(candidate)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException("Endereço do servidor inválido.")
        }
        if (!"http".equals(uri.scheme, ignoreCase = true)) {
            throw IllegalArgumentException("Use um endereço HTTP da rede local.")
        }
        if (uri.rawUserInfo != null) throw IllegalArgumentException("O endereço não pode conter usuário ou senha.")
        if (uri.rawQuery != null || uri.rawFragment != null) {
            throw IllegalArgumentException("O endereço não pode conter parâmetros ou fragmentos.")
        }
        val path = uri.rawPath
        if (path != null && path.isNotEmpty() && path != "/") {
            throw IllegalArgumentException("Informe apenas o endereço do servidor e a porta.")
        }
        val authority = uri.rawAuthority ?: throw IllegalArgumentException("Endereço do servidor inválido.")
        if (authority.contains('@')) throw IllegalArgumentException("O endereço não pode conter usuário ou senha.")

        val host: String
        val portText: String?
        if (authority.startsWith("[")) {
            val closing = authority.indexOf(']')
            if (closing <= 1) throw IllegalArgumentException("Endereço do servidor inválido.")
            host = authority.substring(1, closing)
            val rest = authority.substring(closing + 1)
            if (rest.isEmpty()) {
                portText = null
            } else if (rest.startsWith(":")) {
                portText = rest.substring(1)
            } else {
                throw IllegalArgumentException("Endereço do servidor inválido.")
            }
            if (!isValidIpv6(host)) {
                throw IllegalArgumentException("Use um endereço IPv6 local válido.")
            }
        } else {
            val colon = authority.indexOf(':')
            if (colon >= 0) {
                if (authority.indexOf(':', colon + 1) >= 0) {
                    throw IllegalArgumentException("Coloque endereços IPv6 entre colchetes.")
                }
                host = authority.substring(0, colon)
                portText = authority.substring(colon + 1)
            } else {
                host = authority
                portText = null
            }
            if (host.isEmpty()) throw IllegalArgumentException("Endereço do servidor inválido.")
            if (!isLocalIpv4(host) && !isLocalHostname(host) && !isValidIpv6(host)) {
                throw IllegalArgumentException("Use apenas um endereço da rede local.")
            }
            if (isValidIpv6(host)) {
                // Bare IPv6 literal cannot be rebuilt unambiguously; require brackets.
                throw IllegalArgumentException("Coloque endereços IPv6 entre colchetes.")
            }
        }

        val port = if (portText == null) {
            80
        } else {
            if (portText.isEmpty() || !Regex("[0-9]{1,5}").matches(portText)) {
                throw IllegalArgumentException("Porta do servidor inválida.")
            }
            val parsed = portText.toIntOrNull() ?: throw IllegalArgumentException("Porta do servidor inválida.")
            if (parsed !in 1..65535) throw IllegalArgumentException("Porta do servidor inválida.")
            parsed
        }
        val displayHost = if (host.contains(':')) "[${host.lowercase()}]" else host.lowercase()
        return if (portText == null) "http://$displayHost" else "http://$displayHost:$port"
    }

    private fun isLocalIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return false
            val value = part.toIntOrNull() ?: return false
            if (value !in 0..255) return false
            octets[i] = value
        }
        val first = octets[0]
        val second = octets[1]
        return first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            first == 127 ||
            (first == 169 && second == 254)
    }

    private fun isValidIpv6(host: String): Boolean {
        if (!host.contains(':')) return false
        if (host.contains('%') || !Regex("[0-9a-fA-F:.]+").matches(host)) return false
        val address = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            return false
        }
        if (address !is Inet6Address) return false
        val bytes = address.address
        if (bytes.size != 16) return false
        val loopback = bytes.dropLast(1).all { it == 0.toByte() } && bytes.last() == 1.toByte()
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        val linkLocal = first == 0xFE && (second and 0xC0) == 0x80
        val uniqueLocal = (first and 0xFE) == 0xFC
        return loopback || linkLocal || uniqueLocal
    }

    private fun isLocalHostname(host: String): Boolean {
        val lower = host.lowercase()
        if (lower != "localhost" && !lower.endsWith(".local")) return false
        if (lower.length > 253) return false
        val labels = lower.split('.')
        return labels.all { label ->
            label.isNotEmpty() &&
                label.length <= 63 &&
                label.first().isLetterOrDigit() &&
                label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }
}
