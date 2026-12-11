package com.jamarr.android.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceSignInTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun startSendsTheClientNameAndReadsTheCodes() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).body(
                """{"device_code":"secret","user_code":"K7Q-4MX","verification_path":"/activate","expires_in":600,"interval":5}""",
            ).build(),
        )
        val started = JamarrApiClient().startDeviceSignIn(server.url("/").toString(), "Jamarr TV · BRAVIA")

        assertEquals("secret", started.deviceCode)
        assertEquals("K7Q-4MX", started.userCode)
        assertEquals(5, started.interval)
        val request = server.takeRequest()
        assertEquals("/api/auth/device/start", request.url.encodedPath)
        assertTrue(request.body!!.utf8().contains("Jamarr TV · BRAVIA"))
    }

    @Test
    fun pollMapsEachServerAnswer() = runTest {
        val url = server.url("/").toString()
        server.enqueue(MockResponse.Builder().code(202).body("""{"status":"authorization_pending"}""").build())
        server.enqueue(MockResponse.Builder().code(429).body("""{"detail":"slow_down"}""").build())
        server.enqueue(MockResponse.Builder().code(403).body("""{"detail":"access_denied"}""").build())
        server.enqueue(MockResponse.Builder().code(410).body("""{"detail":"expired_token"}""").build())
        val client = JamarrApiClient()

        assertEquals(DevicePoll.Pending, client.pollDeviceSignIn(url, "secret"))
        assertEquals(DevicePoll.SlowDown, client.pollDeviceSignIn(url, "secret"))
        assertEquals(DevicePoll.Denied, client.pollDeviceSignIn(url, "secret"))
        assertEquals(DevicePoll.Expired, client.pollDeviceSignIn(url, "secret"))
    }

    @Test
    fun anApprovedPollKeepsTheRefreshCookie() = runTest {
        val saved = mutableListOf<Cookie>()
        val jar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { saved += cookies }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
        }
        server.enqueue(
            MockResponse.Builder().code(200)
                .addHeader("Set-Cookie", "jamarr_refresh=abc; Path=/api; HttpOnly")
                .body("""{"access_token":"tok","username":"alice","display_name":"Alice"}""")
                .build(),
        )

        val result = JamarrApiClient(cookieJar = jar).pollDeviceSignIn(server.url("/").toString(), "secret")

        assertEquals(DevicePoll.Approved("tok", "alice", "Alice"), result)
        assertEquals("jamarr_refresh", saved.single().name)
    }
}
