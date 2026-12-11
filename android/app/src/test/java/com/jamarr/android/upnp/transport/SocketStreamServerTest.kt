package com.jamarr.android.upnp.transport

import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jupnp.model.message.StreamRequestMessage
import org.jupnp.model.message.StreamResponseMessage
import org.jupnp.model.message.UpnpRequest
import org.jupnp.model.message.UpnpResponse
import org.jupnp.protocol.ProtocolFactory
import org.jupnp.protocol.ReceivingSync
import org.jupnp.transport.Router
import org.jupnp.transport.spi.UpnpStream

class SocketStreamServerTest {

    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val jupnpExecutor = Executors.newCachedThreadPool()
    private val received = CopyOnWriteArrayList<StreamRequestMessage>()
    private val sent = CopyOnWriteArrayList<StreamResponseMessage?>()

    /** What the fake jUPnP protocol answers; null = no response (404). */
    @Volatile private var respond: (StreamRequestMessage) -> StreamResponseMessage? = {
        StreamResponseMessage(UpnpResponse.Status.OK)
    }

    private var server: SocketStreamServer? = null
    private var acceptThread: Thread? = null

    /** The parts of jUPnP's ProtocolFactory/Router the stream server touches. */
    private val protocolFactory = proxy<ProtocolFactory> { method, args ->
        when (method) {
            "createReceivingSync" -> RecordingProtocol(args[0] as StreamRequestMessage)
            else -> throw UnsupportedOperationException(method)
        }
    }

    private val router = proxy<Router> { method, args ->
        when (method) {
            "getProtocolFactory" -> protocolFactory
            "isEnabled" -> true
            "received" -> (args[0] as? UpnpStream)?.let { jupnpExecutor.execute(it) }
            else -> throw UnsupportedOperationException(method)
        }
    }

    private inner class RecordingProtocol(input: StreamRequestMessage) :
        ReceivingSync<StreamRequestMessage, StreamResponseMessage>(null, input) {
        override fun executeSync(): StreamResponseMessage? {
            received += inputMessage
            return respond(inputMessage)
        }

        override fun responseSent(responseMessage: StreamResponseMessage?) {
            sent += responseMessage
        }
    }

    private inline fun <reified T> proxy(crossinline handler: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, args ->
            when (m.name) {
                "toString" -> "fake ${T::class.java.simpleName}"
                "hashCode" -> 0
                "equals" -> false
                else -> handler(m.name, args ?: emptyArray())
            }
        } as T

    private fun start(config: SocketStreamServerConfiguration = SocketStreamServerConfiguration()): Int {
        val s = SocketStreamServer(config)
        s.init(loopback, router)
        server = s
        acceptThread = Thread(s, "test-accept").apply { start() }
        return s.port
    }

    @After
    fun tearDown() {
        server?.stop()
        acceptThread?.join(2_000)
        jupnpExecutor.shutdownNow()
    }

    private fun exchange(port: Int, raw: String, timeoutMs: Int = 5_000): String =
        Socket(loopback, port).use { socket ->
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write(raw.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            readAll(socket)
        }

    private fun readAll(socket: Socket): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            while (true) {
                val n = socket.getInputStream().read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        } catch (_: java.net.SocketException) {
            // reset after an early rejection: keep what arrived
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    private fun statusOf(response: String): Int = response.substringBefore("\r\n").split(' ')[1].toInt()

    private val lastChange =
        "&lt;Event xmlns=&quot;urn:schemas-upnp-org:metadata-1-0/AVT/&quot;&gt;&lt;InstanceID val=&quot;0&quot;&gt;" +
            "&lt;TransportState val=&quot;PLAYING&quot;/&gt;&lt;/InstanceID&gt;&lt;/Event&gt;"
    private val propertySet = "<?xml version=\"1.0\"?><e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\">" +
        "<e:property><LastChange>$lastChange</LastChange></e:property></e:propertyset>"

    private fun notify(path: String, body: String = propertySet, extra: String = ""): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        return "NOTIFY $path HTTP/1.1\r\nHOST: 127.0.0.1\r\nCONTENT-TYPE: text/xml; charset=\"utf-8\"\r\n" +
            "NT: upnp:event\r\nNTS: upnp:propchange\r\nSID: uuid:sub-1\r\nSEQ: 7\r\n$extra" +
            "Content-Length: ${bytes.size}\r\n\r\n" + String(bytes, Charsets.ISO_8859_1)
    }

    @Test
    fun notifyReachesJupnpWithHeadersAndBodyAndGetsItsResponse() {
        respond = { StreamResponseMessage(UpnpResponse(200, "OK")).apply { headers.add("X-Reply", "yes") } }
        val port = start()

        val response = exchange(port, notify("/upnp/dev/uuid:x/svc/upnp-org/AVTransport/event/cb?q=1"))

        assertEquals(200, statusOf(response))
        // jUPnP normalises header names (X-reply); HTTP names are case-insensitive.
        assertTrue(response, response.contains("x-reply: yes\r\n", ignoreCase = true))
        assertTrue(response.contains("Content-Length: 0\r\n"))
        assertTrue(response.contains("Connection: close\r\n"))
        assertTrue(response.contains("\r\nDate: "))

        val request = received.single()
        assertEquals(UpnpRequest.Method.NOTIFY, request.operation.method)
        assertEquals("/upnp/dev/uuid:x/svc/upnp-org/AVTransport/event/cb", request.uri.toString())
        assertEquals(1, request.operation.httpMinorVersion)
        assertEquals("uuid:sub-1", request.headers.getFirstHeader("sid"))
        assertEquals("upnp:event", request.headers.getFirstHeader("NT"))
        assertEquals("upnp:propchange", request.headers.getFirstHeader("Nts"))
        assertEquals("7", request.headers.getFirstHeader("SEQ"))
        assertTrue(request.isContentTypeTextUDA)
        assertEquals(propertySet, request.bodyString)
        assertNotNull(request.connection)
        assertEquals(loopback, request.connection.remoteAddress)
        // jUPnP is told the response went out.
        waitUntil { sent.size == 1 }
    }

    @Test
    fun garbageAfterTheCallbackPathIsEscapedNotRefused() {
        val port = start()
        val path = "/upnp/dev/x/svc/upnp-org/RenderingControl/event/cb><http://192.0.2.1:1/upnp/dev/x/event/cb"

        assertEquals(200, statusOf(exchange(port, notify(path))))

        val uri = received.single().uri
        assertTrue(uri.toString(), uri.path.contains("/event/cb><http://"))
        assertEquals("/a/b", SocketStreamServer.requestUri("http://192.0.2.1:9/a/b?c").toString())
        assertEquals("/", SocketStreamServer.requestUri("http://192.0.2.1:9").toString())
    }

    @Test
    fun chunkedNotifyAndExpectContinueAreAccepted() {
        val port = start()
        val body = "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"/>"
        val raw = "NOTIFY /cb HTTP/1.1\r\nContent-Type: text/xml\r\nTransfer-Encoding: chunked\r\n" +
            "Expect: 100-continue\r\n\r\n${body.length.toString(16)}\r\n$body\r\n0\r\n\r\n"

        val response = exchange(port, raw)

        assertTrue(response, response.startsWith("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 "))
        assertEquals(body, received.single().bodyString)
    }

    @Test
    fun responseBodyIsWrittenWithLength() {
        respond = { StreamResponseMessage("<root>ü</root>") }
        val port = start()

        val response = exchange(port, "GET /upnp/dev/x/desc HTTP/1.1\r\nHost: h\r\n\r\n")

        val bytes = "<root>ü</root>".toByteArray(Charsets.UTF_8)
        assertEquals(200, statusOf(response))
        assertTrue(response.contains("Content-Length: ${bytes.size}\r\n"))
        assertTrue(response.endsWith(String(bytes, Charsets.ISO_8859_1)))
    }

    @Test
    fun noResponseFromJupnpIs404AndProtocolErrorsAre500() {
        val port = start()
        respond = { null }
        assertEquals(404, statusOf(exchange(port, "GET /nothing HTTP/1.1\r\n\r\n")))
        respond = { throw IllegalStateException("boom") }
        assertEquals(500, statusOf(exchange(port, "GET /boom HTTP/1.1\r\n\r\n")))
        respond = { StreamResponseMessage(UpnpResponse.Status.OK) }
        assertEquals(200, statusOf(exchange(port, "GET /ok HTTP/1.1\r\n\r\n")))
    }

    @Test
    fun malformedAndOversizedRequestsAreRejectedAndTheServerKeepsServing() {
        val port = start(SocketStreamServerConfiguration(limits = HttpLimits(maxBodyBytes = 1024)))

        assertEquals(400, statusOf(exchange(port, "garbage\r\n\r\n")))
        assertEquals(400, statusOf(exchange(port, "NOTIFY not-a-path HTTP/1.1\r\n\r\n")))
        assertEquals(501, statusOf(exchange(port, "DELETE /cb HTTP/1.1\r\n\r\n")))
        assertEquals(505, statusOf(exchange(port, "NOTIFY /cb HTTP/3\r\n\r\n")))
        assertEquals(413, statusOf(exchange(port, notify("/cb", body = "x".repeat(4096)))))
        assertEquals(431, statusOf(exchange(port, "NOTIFY /cb HTTP/1.1\r\nX: ${"y".repeat(20_000)}\r\n\r\n")))
        assertTrue("nothing reached jUPnP", received.isEmpty())

        assertEquals(200, statusOf(exchange(port, notify("/cb"))))
        assertEquals(1, received.size)
    }

    @Test
    fun slowPeersAreCutOffByReadTimeoutAndRequestDeadline() {
        val port = start(SocketStreamServerConfiguration(readTimeoutMillis = 300, requestDeadlineMillis = 1_000))

        // Stalls mid-headers.
        val stalled = Socket(loopback, port).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write("NOTIFY /cb HTTP/1.1\r\nSID: x".toByteArray())
            readAll(s)
        }
        assertEquals(408, statusOf(stalled))

        // Dribbles a byte at a time, each inside the read timeout.
        val started = System.nanoTime()
        val dribbled = Socket(loopback, port).use { s ->
            s.soTimeout = 5_000
            val out = s.getOutputStream()
            for (c in "NOTIFY /cb HTTP/1.1\r\nX-Slow: ${"z".repeat(100)}") {
                if (s.getInputStream().available() > 0) break // the server has answered
                out.write(c.code)
                out.flush()
                Thread.sleep(100)
            }
            readAll(s)
        }
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertEquals(408, statusOf(dribbled))
        assertTrue("cut after $elapsed ms", elapsed < 4_000)

        assertEquals(200, statusOf(exchange(port, notify("/cb"))))
    }

    @Test
    fun saturatedServerRefusesExtraConnectionsWith503() {
        val port = start(SocketStreamServerConfiguration(maxConnections = 1, readTimeoutMillis = 3_000))
        Socket(loopback, port).use { idle ->
            idle.getOutputStream().write("NOTIFY /cb HTTP/1.1\r\n".toByteArray())
            Thread.sleep(200) // let the only worker pick it up
            // Refused before anything is read, so send nothing: unread input
            // would turn the close into a reset.
            val refused = Socket(loopback, port).use { s ->
                s.soTimeout = 5_000
                readAll(s)
            }
            assertEquals(503, statusOf(refused))
        }
    }

    @Test
    fun stopReleasesThePortAndOpenConnections() {
        val port = start()
        val idle = Socket(loopback, port)
        idle.getOutputStream().write("NOTIFY /cb HTTP/1.1\r\n".toByteArray())
        Thread.sleep(200)

        server!!.stop()
        acceptThread!!.join(2_000)
        assertFalse("accept loop ended", acceptThread!!.isAlive)

        idle.soTimeout = 2_000
        val read = try {
            idle.getInputStream().read()
        } catch (_: SocketTimeoutException) {
            -2
        } catch (_: java.net.SocketException) {
            -1
        }
        assertEquals("open connection closed by stop()", -1, read)
        idle.close()

        ServerSocket().use { rebound ->
            rebound.bind(InetSocketAddress(loopback, port))
            assertEquals(port, rebound.localPort)
        }
        server!!.stop() // idempotent
    }

    @Test(expected = org.jupnp.transport.spi.InitializationException::class)
    fun bindFailureIsAnInitializationException() {
        ServerSocket().use { taken ->
            taken.bind(InetSocketAddress(loopback, 0))
            SocketStreamServer(SocketStreamServerConfiguration(port = taken.localPort)).init(loopback, router)
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("condition not met")
            Thread.sleep(10)
        }
    }
}
