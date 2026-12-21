package br.com.salarycontroller.updates

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class UpdateClient {
    @Throws(IOException::class)
    fun fetchManifest(
        baseUrl: String,
        connectTimeoutMs: Int = UpdateLimits.MANIFEST_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = UpdateLimits.MANIFEST_READ_TIMEOUT_MS
    ): UpdateManifest {
        val connection = open("$baseUrl/latest.json", connectTimeoutMs, readTimeoutMs)
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("Servidor de atualização respondeu HTTP $code.")
            }
            val bytes = connection.inputStream.use { readLimited(it, UpdateLimits.MAX_MANIFEST_BYTES) }
            return UpdateManifest.parse(String(bytes, Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    @Throws(IOException::class)
    fun downloadApk(
        baseUrl: String,
        manifest: UpdateManifest,
        destination: File,
        onProgress: (Long, Long?) -> Unit = { _, _ -> }
    ): File {
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Não foi possível criar a pasta de atualização.")
        }
        if (destination.exists()) destination.delete()
        val connection = open("$baseUrl/${manifest.apkFile}")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("Servidor de atualização respondeu HTTP $code.")
            }
            val contentLength = connection.contentLengthLong
            if (contentLength > UpdateLimits.MAX_APK_BYTES) {
                throw IOException("O APK de atualização é grande demais.")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > UpdateLimits.MAX_APK_BYTES) {
                                throw IOException("O APK de atualização é grande demais.")
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            onProgress(total, contentLength.takeIf { it > 0 } ?: manifest.sizeBytes)
                        }
                        output.fd.sync()
                    }
                }
                if (manifest.sizeBytes != null && total != manifest.sizeBytes) {
                    throw IllegalArgumentException("O tamanho do APK não corresponde aos metadados.")
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(manifest.sha256, ignoreCase = true)) {
                    throw IllegalArgumentException("O SHA-256 do APK não corresponde aos metadados.")
                }
                return destination
            } catch (e: Exception) {
                if (destination.exists()) destination.delete()
                throw e
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(
        url: String,
        connectTimeoutMs: Int = UpdateLimits.CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = UpdateLimits.READ_TIMEOUT_MS
    ): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Accept", "*/*")
        return connection
    }

    @Throws(IOException::class)
    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            if (output.size() + read > limit) throw IOException("Resposta do servidor grande demais.")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
