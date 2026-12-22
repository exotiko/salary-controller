package br.com.salarycontroller.updates

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class UpdateClientTest {
    private var server: TestHttpServer? = null
    private val tempFiles = ArrayList<File>()

    @After
    fun tearDown() {
        server?.close()
        tempFiles.forEach { it.delete() }
    }

    @Test
    fun fetchesManifestAndDownloadsVerifiedApk() {
        val apkBytes = "valid apk payload".toByteArray()
        val sha = UpdateVerifier.sha256Hex(apkBytes)
        val manifestJson = """{"versionCode":2,"versionName":"1.1.0","apkFile":"app-update.apk","sha256":"$sha","sizeBytes":${apkBytes.size},"notes":"Nova versão"}""".toByteArray()
        val local = TestHttpServer(
            mapOf("/latest.json" to manifestJson, "/app-update.apk" to apkBytes)
        )
        server = local
        val baseUrl = "http://127.0.0.1:${local.port}"
        val client = UpdateClient()

        val manifest = client.fetchManifest(baseUrl)
        assertEquals(2L, manifest.versionCode)
        assertEquals("1.1.0", manifest.versionName)
        assertEquals("app-update.apk", manifest.apkFile)

        val destination = Files.createTempFile("update-download", ".apk").toFile()
        tempFiles.add(destination)
        val progress = CopyOnWriteArrayList<Pair<Long, Long?>>()
        val result = client.downloadApk(baseUrl, manifest, destination) { done, total ->
            progress.add(done to total)
        }
        assertEquals(destination, result)
        assertArrayEquals(apkBytes, destination.readBytes())
        assertTrue(progress.isNotEmpty())
        assertEquals(apkBytes.size.toLong(), progress.last().first)
    }

    @Test
    fun rejectsCorruptedApkAndDeletesDownload() {
        val apkBytes = "real payload".toByteArray()
        val manifestJson = """{"versionCode":2,"versionName":"1.1.0","apkFile":"app.apk","sha256":"${"a".repeat(64)}","sizeBytes":${apkBytes.size}}""".toByteArray()
        val local = TestHttpServer(mapOf("/latest.json" to manifestJson, "/app.apk" to apkBytes))
        server = local
        val destination = Files.createTempFile("update-corrupt", ".apk").toFile()
        tempFiles.add(destination)
        val manifest = UpdateManifest.parse(String(manifestJson, Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateClient().downloadApk("http://127.0.0.1:${local.port}", manifest, destination)
        }
        assertFalse(destination.exists())
    }

    @Test
    fun rejectsSizeMismatchAndHttpErrors() {
        val apkBytes = "payload".toByteArray()
        val sha = UpdateVerifier.sha256Hex(apkBytes)
        val manifestJson = """{"versionCode":2,"versionName":"1.1.0","apkFile":"app.apk","sha256":"$sha","sizeBytes":${apkBytes.size + 5}}""".toByteArray()
        val local = TestHttpServer(mapOf("/latest.json" to manifestJson, "/app.apk" to apkBytes))
        server = local
        val manifest = UpdateManifest.parse(String(manifestJson, Charsets.UTF_8))
        val destination = Files.createTempFile("update-size", ".apk").toFile()
        tempFiles.add(destination)
        val client = UpdateClient()
        assertThrows(IllegalArgumentException::class.java) {
            client.downloadApk("http://127.0.0.1:${local.port}", manifest, destination)
        }
        assertFalse(destination.exists())

        val missing = TestHttpServer(emptyMap())
        server = missing
        assertThrows(IOException::class.java) {
            UpdateClient().fetchManifest("http://127.0.0.1:${missing.port}")
        }
    }

    @Test
    fun fetchManifestHonorsBoundedTimeoutForSlowServer() {
        val manifestJson = """{"versionCode":2,"versionName":"1.1.0","apkFile":"app.apk","sha256":"${"a".repeat(64)}"}""".toByteArray()
        val local = TestHttpServer(mapOf("/latest.json" to manifestJson), delayMs = 400)
        server = local
        val error = assertThrows(IOException::class.java) {
            UpdateClient().fetchManifest(
                "http://127.0.0.1:${local.port}",
                connectTimeoutMs = 250,
                readTimeoutMs = 120
            )
        }
        assertTrue(error !is IllegalArgumentException)
    }

    private class TestHttpServer(
        private val routes: Map<String, ByteArray>,
        private val delayMs: Long = 0
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val thread: Thread
        @Volatile
        private var closed = false
        val port: Int get() = socket.localPort

        init {
            thread = Thread {
                while (!closed) {
                    try {
                        socket.accept().use { client ->
                            val reader = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            val requestLine = reader.readLine() ?: return@use
                            while (true) {
                                val line = reader.readLine()
                                if (line.isNullOrEmpty()) break
                            }
                            val path = requestLine.split(" ").getOrNull(1) ?: "/"
                            val body = routes[path]
                            if (delayMs > 0) Thread.sleep(delayMs)
                            val output = client.getOutputStream()
                            if (body == null) {
                                output.write(
                                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(Charsets.ISO_8859_1)
                                )
                            } else {
                                val header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
                                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                output.write(header.toByteArray(Charsets.ISO_8859_1))
                                output.write(body)
                            }
                            output.flush()
                        }
                    } catch (e: Exception) {
                        if (!closed) continue
                    }
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        override fun close() {
            closed = true
            try {
                socket.close()
            } catch (e: Exception) {
            }
            thread.join(1000)
        }
    }
}
