package com.jamarr.android.upnp.transport

import java.net.InetAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.jupnp.UpnpServiceImpl
import org.jupnp.controlpoint.SubscriptionCallback
import org.jupnp.model.action.ActionInvocation
import org.jupnp.model.gena.CancelReason
import org.jupnp.model.gena.GENASubscription
import org.jupnp.model.message.UpnpResponse
import org.jupnp.model.meta.RemoteDevice
import org.jupnp.model.meta.RemoteDeviceIdentity
import org.jupnp.model.meta.RemoteService
import org.jupnp.model.types.UDAServiceType
import org.jupnp.model.types.UDN
import org.jupnp.protocol.RetrieveRemoteDescriptors
import org.jupnp.support.avtransport.callback.GetTransportInfo
import org.jupnp.support.model.TransportInfo
import org.jupnp.support.model.TransportState

/**
 * The app's jUPnP configuration, end to end over loopback: a control point
 * fetches a fake renderer's descriptions (stream client GET), invokes a SOAP
 * action (POST), subscribes to AVTransport events (SUBSCRIBE), receives a
 * NOTIFY through the built-in stream server, and unsubscribes.
 * No SSDP, no multicast, no real devices.
 */
class JupnpTransportEndToEndTest {

    private val udn = "uuid:00000000-0000-0000-0000-000000000393"
    private val sid = "uuid:sub-393"
    private val renderer = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private lateinit var upnp: UpnpServiceImpl
    private val http = OkHttpClient()

    private val deviceXml = """<?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Fake Renderer</friendlyName>
            <manufacturer>Jamarr Tests</manufacturer>
            <modelName>Fake</modelName>
            <UDN>$udn</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                <SCPDURL>/avt.xml</SCPDURL>
                <controlURL>/avt/control</controlURL>
                <eventSubURL>/avt/event</eventSubURL>
              </service>
            </serviceList>
          </device>
        </root>"""

    private fun arg(name: String, direction: String, variable: String) =
        "<argument><name>$name</name><direction>$direction</direction>" +
            "<relatedStateVariable>$variable</relatedStateVariable></argument>"

    private fun variable(name: String, type: String, events: Boolean = false) =
        "<stateVariable sendEvents=\"${if (events) "yes" else "no"}\"><name>$name</name><dataType>$type</dataType></stateVariable>"

    private val scpdXml = "<?xml version=\"1.0\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">" +
        "<specVersion><major>1</major><minor>0</minor></specVersion>" +
        "<actionList><action><name>GetTransportInfo</name><argumentList>" +
        arg("InstanceID", "in", "A_ARG_TYPE_InstanceID") +
        arg("CurrentTransportState", "out", "TransportState") +
        arg("CurrentTransportStatus", "out", "TransportStatus") +
        arg("CurrentSpeed", "out", "TransportPlaySpeed") +
        "</argumentList></action></actionList><serviceStateTable>" +
        variable("LastChange", "string", events = true) +
        variable("TransportState", "string") +
        variable("TransportStatus", "string") +
        variable("TransportPlaySpeed", "string") +
        variable("A_ARG_TYPE_InstanceID", "ui4") +
        "</serviceStateTable></scpd>"

    private val soapReply = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
        "<u:GetTransportInfoResponse xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
        "<CurrentTransportState>PLAYING</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus>" +
        "<CurrentSpeed>1</CurrentSpeed></u:GetTransportInfoResponse></s:Body></s:Envelope>"

    private fun xml(body: String) = MockResponse.Builder()
        .addHeader("Content-Type", "text/xml; charset=\"utf-8\"")
        .body(body)
        .build()

    @Before
    fun setUp() {
        renderer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when ("${request.method} ${request.url.encodedPath}") {
                    "GET /desc.xml" -> xml(deviceXml)
                    "GET /avt.xml" -> xml(scpdXml)
                    "POST /avt/control" -> xml(soapReply)
                    "SUBSCRIBE /avt/event" -> MockResponse.Builder()
                        .addHeader("SID", sid)
                        .addHeader("TIMEOUT", "Second-1800")
                        .build()
                    "UNSUBSCRIBE /avt/event" -> MockResponse.Builder().build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        renderer.start(InetAddress.getByName("127.0.0.1"), 0)
        upnp = UpnpServiceImpl(LoopbackUpnpConfiguration())
        upnp.startup()
    }

    @After
    fun tearDown() {
        upnp.shutdown()
        renderer.close()
    }

    private fun hydrateRenderer(): RemoteService {
        val identity = RemoteDeviceIdentity(
            UDN.valueOf(udn.removePrefix("uuid:")),
            1800,
            URL(renderer.url("/desc.xml").toString()),
            null,
            InetAddress.getByName("127.0.0.1"),
        )
        RetrieveRemoteDescriptors(upnp, RemoteDevice(identity)).run()
        val device = upnp.registry.getRemoteDevice(identity.udn, true)
        assertNotNull("renderer described and registered", device)
        return device!!.findService(UDAServiceType("AVTransport")) as RemoteService
    }

    private fun notify(callback: String, sid: String, seq: Int, lastChange: String): okhttp3.Response {
        val body = "<?xml version=\"1.0\"?><e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\">" +
            "<e:property><LastChange>${escape(lastChange)}</LastChange></e:property></e:propertyset>"
        val request = Request.Builder()
            .url(callback)
            .method("NOTIFY", body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .header("NT", "upnp:event")
            .header("NTS", "upnp:propchange")
            .header("SID", sid)
            .header("SEQ", seq.toString())
            .build()
        return http.newCall(request).execute()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    @Test
    fun describeInvokeSubscribeNotifyAndUnsubscribe() {
        val avt = hydrateRenderer()
        assertTrue(requests.any { it.method == "GET" && it.url.encodedPath == "/desc.xml" })
        assertTrue(requests.any { it.method == "GET" && it.url.encodedPath == "/avt.xml" })

        // SOAP action through the support library, as UpnpDeviceController does.
        val info = CountDownLatch(1)
        var state: TransportState? = null
        upnp.controlPoint.execute(object : GetTransportInfo(avt) {
            override fun received(invocation: ActionInvocation<*>, transportInfo: TransportInfo) {
                state = transportInfo.currentTransportState
                info.countDown()
            }

            override fun failure(invocation: ActionInvocation<*>, operation: UpnpResponse?, defaultMsg: String?) {
                info.countDown()
            }
        })
        assertTrue(info.await(10, TimeUnit.SECONDS))
        assertEquals(TransportState.PLAYING, state)
        val soap = requests.single { it.method == "POST" }
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo\"", soap.headers["SOAPACTION"])
        assertTrue(soap.headers["Content-Type"]!!.startsWith("text/xml"))

        // GENA subscription.
        val established = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val eventLatch = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val callback = object : SubscriptionCallback(avt, 1800) {
            override fun failed(s: GENASubscription<*>?, r: UpnpResponse?, e: Exception?, msg: String?) {}
            override fun established(s: GENASubscription<*>) = established.countDown()
            override fun ended(s: GENASubscription<*>, reason: CancelReason?, r: UpnpResponse?) = ended.countDown()
            override fun eventsMissed(s: GENASubscription<*>, n: Int) {}
            override fun eventReceived(s: GENASubscription<*>) {
                events += s.currentValues["LastChange"].toString()
                eventLatch.countDown()
            }
        }
        upnp.controlPoint.execute(callback)
        assertTrue("subscription established", established.await(10, TimeUnit.SECONDS))

        val subscribe = requests.single { it.method == "SUBSCRIBE" }
        assertEquals("upnp:event", subscribe.headers["NT"])
        assertEquals("Second-1800", subscribe.headers["TIMEOUT"])
        val callbackUrl = subscribe.headers["CALLBACK"]!!.removePrefix("<").removeSuffix(">")
        assertTrue(callbackUrl, callbackUrl.startsWith("http://127.0.0.1:") && callbackUrl.contains("/upnp/"))

        // A NOTIFY for someone else's subscription is refused by jUPnP...
        notify(callbackUrl, "uuid:not-ours", 0, "<Event/>").use { assertEquals(412, it.code) }

        // ...and the renderer's own reaches the callback.
        val lastChange = "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/AVT/\"><InstanceID val=\"0\">" +
            "<TransportState val=\"PLAYING\"/></InstanceID></Event>"
        notify(callbackUrl, sid, 0, lastChange).use { assertEquals(200, it.code) }
        assertTrue("eventReceived fired", eventLatch.await(10, TimeUnit.SECONDS))
        assertTrue(events.single(), events.single().contains("TransportState val=\"PLAYING\""))

        callback.end()
        assertTrue("subscription ended", ended.await(10, TimeUnit.SECONDS))
        val unsubscribe = requests.single { it.method == "UNSUBSCRIBE" }
        assertEquals(sid, unsubscribe.headers["SID"])
    }
}
