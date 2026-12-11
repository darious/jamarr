package com.jamarr.android.upnp.transport

import java.io.ByteArrayInputStream
import java.io.EOFException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpMessageReaderTest {

    private fun reader(raw: String, limits: HttpLimits = HttpLimits()) =
        HttpMessageReader(ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)), limits)

    private fun status(raw: String, limits: HttpLimits = HttpLimits()): Int = try {
        val r = reader(raw, limits)
        r.readBody(r.readRequestHead())
        fail("expected rejection")
        0
    } catch (e: HttpProtocolException) {
        e.status
    }

    @Test
    fun parsesNotifyWithContentLength() {
        val body = "<e:propertyset/>"
        val r = reader(
            "NOTIFY /upnp/event/cb HTTP/1.1\r\nHOST: 127.0.0.1:1\r\nnt: upnp:event\r\nNTS:upnp:propchange\r\n" +
                "SID: uuid:1\r\nSEQ: 0\r\nContent-Length: ${body.length}\r\n\r\n$body",
        )
        val head = r.readRequestHead()
        assertEquals("NOTIFY", head.method)
        assertEquals("/upnp/event/cb", head.target)
        assertEquals(1, head.minorVersion)
        assertEquals("upnp:event", head.first("NT"))
        assertEquals("upnp:propchange", head.first("nts"))
        assertEquals(body, String(r.readBody(head)))
    }

    @Test
    fun acceptsBareLineFeedsLeadingBlankLineAndFoldedHeaders() {
        val r = reader("\nGET / HTTP/1.0\nX-Long: a\n  b\nContent-Length: 0\n\n")
        val head = r.readRequestHead()
        assertEquals(0, head.minorVersion)
        assertEquals("a b", head.first("x-long"))
        assertEquals(0, r.readBody(head).size)
    }

    @Test
    fun decodesChunkedBodiesAndDropsTrailers() {
        val r = reader(
            "NOTIFY /cb HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n" +
                "5;ext=1\r\nhello\r\n6\r\n world\r\n0\r\nX-Trailer: t\r\n\r\n",
        )
        val head = r.readRequestHead()
        assertTrue(head.isChunked)
        assertArrayEquals("hello world".toByteArray(), r.readBody(head))
    }

    @Test
    fun rejectsMalformedRequests() {
        assertEquals(400, status("NOTIFY\r\n\r\n"))
        assertEquals(400, status("NOTIFY /cb HTTP/1.1\r\nno-colon-here\r\n\r\n"))
        assertEquals(400, status("NOTIFY /cb HTTP/1.1\r\nBad Name: x\r\n\r\n"))
        assertEquals(400, status("NOTIFY /cb HTTP/1.1\r\nContent-Length: 4\r\nContent-Length: 5\r\n\r\nabcde"))
        assertEquals(400, status("NOTIFY /cb HTTP/1.1\r\nContent-Length: -1\r\n\r\n"))
        assertEquals(400, status("NOTIFY /cb HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n"))
        assertEquals(501, status("NOTIFY /cb HTTP/1.1\r\nTransfer-Encoding: gzip\r\n\r\n"))
        assertEquals(505, status("NOTIFY /cb HTTP/2.0\r\n\r\n"))
    }

    @Test
    fun enforcesSizeLimits() {
        val limits = HttpLimits(maxLineBytes = 64, maxHeaderBytes = 256, maxHeaderCount = 4, maxBodyBytes = 16)
        assertEquals(431, status("NOTIFY /${"a".repeat(100)} HTTP/1.1\r\n\r\n", limits))
        assertEquals(431, status("NOTIFY / HTTP/1.1\r\n" + "A: b\r\n".repeat(5) + "\r\n", limits))
        val manyHeaders = limits.copy(maxHeaderCount = 100)
        assertEquals(431, status("NOTIFY / HTTP/1.1\r\n" + "X-${"h".repeat(40)}: v\r\n".repeat(6) + "\r\n", manyHeaders))
        assertEquals(413, status("NOTIFY / HTTP/1.1\r\nContent-Length: 17\r\n\r\n", limits))
        assertEquals(
            413,
            status("NOTIFY / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n10\r\n${"x".repeat(16)}\r\n1\r\ny\r\n0\r\n\r\n", limits),
        )
    }

    @Test
    fun parsesResponsesWithReasonlessStatusAndCloseDelimitedBody() {
        val r = reader("HTTP/1.1 200\r\nSID: uuid:1\r\n\r\n<x/>")
        val head = r.readResponseHead()
        assertEquals(200, head.status)
        assertEquals("", head.reason)
        assertEquals("uuid:1", head.first("sid"))
        assertEquals("<x/>", String(r.readBody(head, toEof = true)))

        val err = reader("HTTP/1.0 500 Internal Server Error\r\nContent-Length: 2\r\n\r\nokEXTRA")
        val errHead = err.readResponseHead()
        assertEquals(0, errHead.minorVersion)
        assertEquals("Internal Server Error", errHead.reason)
        assertEquals("ok", String(err.readBody(errHead, toEof = true)))
    }

    @Test
    fun closeDelimitedBodiesAreBounded() {
        val r = reader("HTTP/1.1 200 OK\r\n\r\n" + "x".repeat(100), HttpLimits(maxBodyBytes = 50))
        try {
            r.readBody(r.readResponseHead(), toEof = true)
            fail("expected rejection")
        } catch (e: HttpProtocolException) {
            assertEquals(413, e.status)
        }
        assertEquals(400, runCatching { reader("HTTP/1.1 2x0 OK\r\n\r\n").readResponseHead() }
            .exceptionOrNull().let { (it as HttpProtocolException).status })
    }

    @Test(expected = EOFException::class)
    fun truncatedBodyIsAnEof() {
        val r = reader("NOTIFY / HTTP/1.1\r\nContent-Length: 10\r\n\r\nabc")
        r.readBody(r.readRequestHead())
    }
}
