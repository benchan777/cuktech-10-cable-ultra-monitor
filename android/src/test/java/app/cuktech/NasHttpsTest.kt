package app.cuktech

import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.junit.Assert.*
import org.junit.Test

// Local TLS fixture. No NAS, network credentials or permanent test keys required.
class NasHttpsTest {
    @Test
    fun onlyTheVerifiedCertificateCanReceiveRequests() {
        val temp = java.nio.file.Files.createTempDirectory("nas-tls-test").toFile()
        val file = File(temp, "test.p12")
        val password = UUID.randomUUID().toString()
        try {
            val keytool = File(System.getProperty("java.home"), "bin/keytool")
            val process =
                ProcessBuilder(
                        keytool.path,
                        "-genkeypair",
                        "-alias",
                        "nas",
                        "-keystore",
                        file.path,
                        "-storetype",
                        "PKCS12",
                        "-storepass",
                        password,
                        "-keyalg",
                        "RSA",
                        "-validity",
                        "1",
                        "-dname",
                        "CN=test.invalid",
                    )
                    .start()
            assertEquals(0, process.waitFor())
            val keys = KeyStore.getInstance("PKCS12")
            file.inputStream().use { keys.load(it, password.toCharArray()) }
            val pin =
                MessageDigest.getInstance("SHA-256")
                    .digest(keys.getCertificate("nas").encoded)
                    .hex()
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            km.init(keys, password.toCharArray())
            val context = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
            context.serverSocketFactory.createServerSocket().use { server ->
                server.bind(InetSocketAddress("127.0.0.1", 0))
                val requests = AtomicInteger()
                val headers = java.util.concurrent.ConcurrentLinkedQueue<String>()
                kotlin.concurrent.thread(isDaemon = true) {
                    while (!server.isClosed) {
                        try {
                            server.accept().use handle@{ socket ->
                                socket.soTimeout = 30000
                                val input = socket.getInputStream().bufferedReader()
                                var contentLength = 0
                                while (true) {
                                    val line = input.readLine() ?: return@handle
                                    if (line.isEmpty()) break
                                    headers.add(line)
                                    if (line.startsWith("Content-Length:", true))
                                        contentLength = line.substringAfter(":").trim().toInt()
                                }
                                requests.incrementAndGet()
                                val body = buildString {
                                    repeat(contentLength) { append(input.read().toChar()) }
                                }
                                val response =
                                    if ("redirect" in body)
                                        "302 Found\r\nLocation: /webapi/entry.cgi\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                    else
                                        "200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                                socket.getOutputStream().apply {
                                    write("HTTP/1.1 $response".toByteArray())
                                    flush()
                                }
                            }
                        } catch (_: java.io.IOException) {
                            // A rejected certificate terminates the handshake before any HTTP
                            // request.
                        }
                    }
                }
                fun client(hash: String) =
                    NasHttps(
                        NasTarget("127.0.0.1", server.localPort.toString(), "tester", "/data", hash)
                            .validated()
                    )
                val address =
                    NasTarget("127.0.0.1", server.localPort.toString(), "", "", "").endpoint()
                val inspection = retrieveCertificate(address)
                assertEquals(pin.lowercase(), inspection.hash)
                assertEquals(address, inspection.address)
                assertTrue(headers.isEmpty())
                val body = mapOf("passwd" to "dummy + value")
                for (hash in listOf("", "0".repeat(64))) {
                    assertThrows(java.io.IOException::class.java) {
                        client(hash).send("entry.cgi", body, null)
                    }
                }
                assertEquals(0, requests.get())
                val valid = client(pin)
                assertEquals(
                    "passwd=dummy+%2B+value",
                    valid.send("entry.cgi", body, null).decodeToString(),
                )
                assertThrows(NasError::class.java) {
                    valid.send("entry.cgi", mapOf("method" to "redirect"), null)
                }
                assertFalse(headers.any { it.startsWith("Cookie:", true) })
                val posted =
                    valid
                        .send(
                            "entry.cgi",
                            mapOf("_sid" to "test-id", "SynoToken" to "testtoken"),
                            "test.txt" to byteArrayOf(65),
                        )
                        .decodeToString()
                assertTrue(headers.any { it.equals("Cookie: id=test-id", true) })
                assertTrue(headers.any { it.equals("X-SYNO-TOKEN: testtoken", true) })
                assertFalse(posted.contains("test-id"))
                assertEquals(3, requests.get())
            }
        } finally {
            file.delete()
            temp.delete()
        }
    }
}
