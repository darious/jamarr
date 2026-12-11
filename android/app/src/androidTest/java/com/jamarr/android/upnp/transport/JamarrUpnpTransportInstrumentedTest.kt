package com.jamarr.android.upnp.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.jupnp.UpnpServiceImpl
import org.jupnp.model.message.StreamRequestMessage
import org.jupnp.model.message.UpnpRequest

/**
 * The app's jUPnP configuration on ART with no Jetty on the classpath: the
 * service starts on the device's real interfaces (Android network address
 * factory), the stream client fetches over loopback, and the stream server
 * hands a request to jUPnP. Sends no SSDP search and talks to no device.
 */
@RunWith(AndroidJUnit4::class)
class JamarrUpnpTransportInstrumentedTest {

    @Test
    fun transportRunsOnArtWithoutJetty() {
        assertTrue(
            "Jetty must not be on the classpath",
            runCatching { Class.forName("org.eclipse.jetty.client.HttpClient") }.isFailure,
        )

        val upnp = UpnpServiceImpl(JamarrUpnpServiceConfiguration())
        try {
            upnp.startup()
            val servers = upnp.router.getActiveStreamServers(null)
            assumeTrue("no usable network interface on this device", servers.isNotEmpty())
            val server = servers.first()
            assertTrue(server.port > 0)

            // Stream client: a description-style GET, with jUPnP's Android User-Agent.
            MockWebServer().use { fake ->
                fake.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/xml").body("<root/>").build())
                fake.start(InetAddress.getByName("127.0.0.1"), 0)
                val response = upnp.router.send(
                    StreamRequestMessage(UpnpRequest.Method.GET, URI("http://127.0.0.1:${fake.port}/desc.xml")),
                )
                assertEquals(200, response.operation.statusCode)
                assertEquals("<root/>", response.bodyString)
                assertTrue(fake.takeRequest().headers["User-Agent"]!!.startsWith("Android/"))
            }

            // Stream server: a POST outside the control namespace is a valid
            // request jUPnP has no protocol for, so jUPnP itself answers 501.
            Socket(server.address, server.port).use { socket ->
                socket.soTimeout = 10_000
                socket.getOutputStream().write("POST /upnp/nothing HTTP/1.1\r\nContent-Length: 0\r\n\r\n".toByteArray())
                val statusLine = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine()
                assertTrue(statusLine, statusLine.startsWith("HTTP/1.1 501 "))
            }
        } finally {
            upnp.shutdown()
        }
    }
}
