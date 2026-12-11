package com.jamarr.android.upnp.transport

import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.jupnp.model.message.StreamRequestMessage
import org.jupnp.model.message.UpnpHeaders
import org.jupnp.model.message.UpnpRequest
import org.jupnp.model.message.header.UpnpHeader

class SocketStreamClientTest {

    private lateinit var server: MockWebServer
    private lateinit var executor: ExecutorService
    private lateinit var client: SocketStreamClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        executor = Executors.newCachedThreadPool()
        client = SocketStreamClient(SocketStreamClientConfiguration(executor, "Android", "16", timeoutSeconds = 2))
    }

    @After
    fun tearDown() {
        client.stop()
        executor.shutdownNow()
        server.close()
    }

    private fun uri(path: String): URI = server.url(path).toUri()

    private fun request(method: UpnpRequest.Method, path: String, vararg headers: Pair<String, String>) =
        StreamRequestMessage(method, uri(path)).apply {
            this.headers = UpnpHeaders().apply { headers.forEach { (k, v) -> add(k, v) } }
        }

    @Test
    fun getDescriptionMapsStatusHeadersAndBody() {
        val xml = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><x>é</x></root>"
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Content-Type", "text/xml; charset=\"utf-8\"")
                .addHeader("X-Custom", "a")
                .addHeader("x-custom", "b")
                .body(xml)
                .build(),
        )

        val response = client.sendRequest(request(UpnpRequest.Method.GET, "/desc.xml"))

        assertNotNull(response)
        assertEquals(200, response!!.operation.statusCode)
        assertEquals(xml, response.bodyString)
        assertTrue(response.isContentTypeTextUDA)
        // jUPnP headers are case-insensitive and keep repeated values.
        assertEquals(listOf("a", "b"), response.headers["X-CUSTOM"])

        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/desc.xml", recorded.url.encodedPath)
        assertEquals("close", recorded.headers["Connection"])
        assertEquals("${server.hostName}:${server.port}", recorded.headers["Host"])
        val agent = recorded.headers["User-Agent"]!!
        assertTrue(agent, agent.startsWith("Android/16 UPnP/1.0 "))
    }

    @Test
    fun postSoapActionSendsHeadersAndBodyVerbatim() {
        val envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope><s:Body><u:Play/></s:Body></s:Envelope>"
        val reply = "<s:Envelope><s:Body><u:PlayResponse/></s:Body></s:Envelope>"
        server.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "text/xml; charset=\"utf-8\"").body(reply).build(),
        )
        val message = request(
            UpnpRequest.Method.POST,
            "/AVTransport/control",
            "Content-Type" to "text/xml; charset=\"utf-8\"",
            "SOAPACTION" to "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"",
            "User-Agent" to "Custom/1.0",
        )
        message.setBody(envelope)

        val response = client.sendRequest(message)

        assertEquals(200, response!!.operation.statusCode)
        assertEquals(reply, response.bodyString)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("text/xml; charset=\"utf-8\"", recorded.headers["Content-Type"])
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#Play\"", recorded.headers["soapaction"])
        // An explicit User-Agent on the message wins over the configured one.
        assertEquals("Custom/1.0", recorded.headers["User-Agent"])
        assertEquals(envelope.toByteArray().size.toString(), recorded.headers["Content-Length"])
        assertEquals(envelope, recorded.body!!.utf8())
    }

    @Test
    fun subscribeAndUnsubscribeCarryGenaHeadersWithoutBody() {
        server.enqueue(
            MockResponse.Builder()
                .addHeader("SID", "uuid:sub-1")
                .addHeader("TIMEOUT", "Second-1800")
                .build(),
        )
        server.enqueue(MockResponse.Builder().build())

        val subscribe = request(
            UpnpRequest.Method.SUBSCRIBE,
            "/AVTransport/event",
            "CALLBACK" to "<http://127.0.0.1:4004/upnp/dev/x/svc/upnp-org/AVTransport/event/cb>",
            "NT" to "upnp:event",
            "TIMEOUT" to "Second-1800",
        )
        val subscribed = client.sendRequest(subscribe)!!
        assertEquals(200, subscribed.operation.statusCode)
        assertEquals("uuid:sub-1", subscribed.headers.getFirstHeader(UpnpHeader.Type.SID).string)
        assertEquals("Second-1800", subscribed.headers.getFirstHeader("timeout"))

        val unsubscribe = request(UpnpRequest.Method.UNSUBSCRIBE, "/AVTransport/event", "SID" to "uuid:sub-1")
        assertEquals(200, client.sendRequest(unsubscribe)!!.operation.statusCode)

        val sub = server.takeRequest()
        assertEquals("SUBSCRIBE", sub.method)
        assertEquals("<http://127.0.0.1:4004/upnp/dev/x/svc/upnp-org/AVTransport/event/cb>", sub.headers["CALLBACK"])
        assertEquals("upnp:event", sub.headers["NT"])
        assertEquals("Second-1800", sub.headers["TIMEOUT"])
        assertEquals(0L, sub.bodySize)
        assertNull(sub.headers["Content-Type"])

        val unsub = server.takeRequest()
        assertEquals("UNSUBSCRIBE", unsub.method)
        assertEquals("uuid:sub-1", unsub.headers["SID"])
        assertEquals(0L, unsub.bodySize)
    }

    @Test
    fun errorStatusIsMappedNotSwallowed() {
        val fault = "<s:Envelope><s:Body><s:Fault><detail>701</detail></s:Fault></s:Body></s:Envelope>"
        server.enqueue(
            MockResponse.Builder().code(500).addHeader("Content-Type", "text/xml").body(fault).build(),
        )
        server.enqueue(MockResponse.Builder().code(412).build())

        val soap = client.sendRequest(request(UpnpRequest.Method.POST, "/control"))!!
        assertEquals(500, soap.operation.statusCode)
        assertTrue(soap.operation.isFailed)
        assertEquals(fault, soap.bodyString)

        val gena = client.sendRequest(request(UpnpRequest.Method.SUBSCRIBE, "/event"))!!
        assertEquals(412, gena.operation.statusCode)
        assertFalse(gena.hasBody())
    }

    @Test
    fun chunkedAndCloseDelimitedResponsesAreRead() {
        val xml = "<root>" + "x".repeat(10_000) + "</root>"
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/xml").chunkedBody(xml, 1000).build())
        assertEquals(xml, client.sendRequest(request(UpnpRequest.Method.GET, "/chunked"))!!.bodyString)

        // HTTP/1.0 style: no length, body ends when the device closes.
        val raw = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val device = Thread {
            raw.accept().use { s ->
                val reader = HttpMessageReader(s.getInputStream())
                reader.readRequestHead()
                s.getOutputStream().write("HTTP/1.0 200 OK\r\nContent-Type: text/xml\r\n\r\n<root/>".toByteArray())
            }
        }.apply { start() }
        val message = StreamRequestMessage(UpnpRequest.Method.GET, URI("http://127.0.0.1:${raw.localPort}/d.xml"))
        message.operation.httpMinorVersion = 0
        val response = client.sendRequest(message)!!
        device.join(5_000)
        raw.close()
        assertEquals(200, response.operation.statusCode)
        assertEquals("<root/>", response.bodyString)
    }

    @Test
    fun requestsKeepTheMessagesHttpVersionAndAQuery() {
        server.enqueue(MockResponse.Builder().build())
        val message = request(UpnpRequest.Method.GET, "/desc.xml?a=1&b=%20")
        message.operation.httpMinorVersion = 0

        client.sendRequest(message)

        val recorded = server.takeRequest()
        assertEquals("GET /desc.xml?a=1&b=%20 HTTP/1.0", recorded.requestLine)
        assertEquals("${server.hostName}:${server.port}", recorded.headers["Host"])
    }

    @Test
    fun redirectsAreReturnedNotFollowed() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/elsewhere").build())

        val response = client.sendRequest(request(UpnpRequest.Method.GET, "/desc.xml"))!!

        assertEquals(302, response.operation.statusCode)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun slowResponseTimesOutAndReturnsNull() {
        server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).body("late").build())

        val started = System.nanoTime()
        val response = client.sendRequest(request(UpnpRequest.Method.GET, "/slow"))
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertNull(response)
        assertTrue("took $elapsedMs ms", elapsedMs in 1_500..6_000)
    }

    @Test
    fun oversizedResponseIsAFailedRequest() {
        val big = Buffer().write(ByteArray(SocketStreamClientConfiguration.MAX_RESPONSE_BYTES + 1))
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/xml").body(big).build())

        assertNull(client.sendRequest(request(UpnpRequest.Method.GET, "/huge")))
    }

    @Test
    fun connectionRefusedReturnsNull() {
        val port = ServerSocket(0).use { it.localPort }
        val message = StreamRequestMessage(UpnpRequest.Method.GET, URI("http://127.0.0.1:$port/desc.xml"))

        assertNull(client.sendRequest(message))
    }

    @Test
    fun httpsIsRefusedBeforeAnyRequest() {
        val message = StreamRequestMessage(UpnpRequest.Method.GET, URI("https://127.0.0.1:${server.port}/x"))

        assertNull(client.sendRequest(message))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun interruptingTheCallerAbortsTheRequest() {
        server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).build())
        val caller = Thread.currentThread()
        val interrupter = Thread {
            Thread.sleep(300)
            caller.interrupt()
        }
        interrupter.start()

        val thrown = runCatching { client.sendRequest(request(UpnpRequest.Method.GET, "/slow")) }.exceptionOrNull()

        interrupter.join()
        Thread.interrupted()
        assertTrue(thrown is InterruptedException)
    }
}
