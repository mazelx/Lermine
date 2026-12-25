package fr.famille.lermine

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Minimal HTTP/1.1 server for tests (the JDK's com.sun server is not on the Android test classpath). */
class TinyHttpServer(private val handler: (path: String, range: String?) -> Response) : Closeable {
    class Response(val code: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap())

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    client.use { c ->
                        val reader = c.getInputStream().bufferedReader()
                        val path = reader.readLine()?.split(" ")?.getOrNull(1) ?: return@use
                        var range: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
                        }
                        val r = handler(path, range)
                        val head = buildString {
                            append("HTTP/1.1 ${r.code} X\r\n")
                            append("Content-Length: ${r.body.size}\r\n")
                            append("Connection: close\r\n")
                            r.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("\r\n")
                        }
                        val out = c.getOutputStream()
                        out.write(head.toByteArray())
                        out.write(r.body)
                        out.flush()
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}
