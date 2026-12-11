package com.jamarr.android.upnp.transport

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** A message that broke the protocol or a limit; a server answers with [status]. */
class HttpProtocolException(val status: Int, message: String) : IOException(message)

/** Header lines in arrival order, names as sent; lookups ignore case. */
open class HttpHead(val headers: List<Pair<String, String>>) {
    fun values(name: String): List<String> =
        headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    fun first(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    val isChunked: Boolean
        get() = values("Transfer-Encoding").flatMap { it.split(',') }
            .lastOrNull { it.isNotBlank() }?.trim()?.equals("chunked", ignoreCase = true) == true

    val expectsContinue: Boolean
        get() = first("Expect")?.trim()?.equals("100-continue", ignoreCase = true) == true
}

class HttpRequestHead(
    val method: String,
    val target: String,
    /** 0 for HTTP/1.0, 1 for HTTP/1.1. */
    val minorVersion: Int,
    headers: List<Pair<String, String>>,
) : HttpHead(headers)

class HttpResponseHead(
    val minorVersion: Int,
    val status: Int,
    val reason: String,
    headers: List<Pair<String, String>>,
) : HttpHead(headers)

/** Size limits for one message. */
data class HttpLimits(
    val maxLineBytes: Int = 8 * 1024,
    val maxHeaderBytes: Int = 32 * 1024,
    val maxHeaderCount: Int = 100,
    val maxBodyBytes: Int = 1024 * 1024,
)

/**
 * Minimal, bounded HTTP/1.x reader for jUPnP's transport, both directions.
 *
 * Accepts what UPnP devices send: CRLF or bare-LF line ends, obsolete header
 * folding, `Content-Length`, `Transfer-Encoding: chunked`, and (responses
 * only) close-delimited bodies. Anything past [HttpLimits] fails with
 * [HttpProtocolException] (400/413/431/501/505) before more input is buffered.
 * [beforeRead] runs before every blocking read so the caller can enforce a
 * whole-message deadline.
 */
class HttpMessageReader(
    private val input: InputStream,
    private val limits: HttpLimits = HttpLimits(),
    private val beforeRead: () -> Unit = {},
) {
    private val buffer = ByteArray(8192)
    private var pos = 0
    private var end = 0

    fun readRequestHead(): HttpRequestHead {
        val parts = startLine().split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size != 3) throw HttpProtocolException(400, "Malformed request line")
        val (method, target, version) = parts
        if (!method.all { it.isTokenChar() }) throw HttpProtocolException(400, "Malformed method")
        return HttpRequestHead(method, target, minorVersion(version), readHeaderBlock())
    }

    fun readResponseHead(): HttpResponseHead {
        val line = startLine()
        val version = line.substringBefore(' ')
        val rest = line.substringAfter(' ', "").trimStart()
        val code = rest.substringBefore(' ')
        if (code.length != 3 || !code.all { it in '0'..'9' }) throw HttpProtocolException(400, "Malformed status line")
        return HttpResponseHead(
            minorVersion(version),
            code.toInt(),
            rest.substringAfter(' ', "").trim(),
            readHeaderBlock(),
        )
    }

    /**
     * Reads the body [head] declares. With neither length nor chunking a
     * request has no body, while a response ([toEof]) runs to end of stream.
     */
    fun readBody(head: HttpHead, toEof: Boolean = false): ByteArray {
        if (head.values("Transfer-Encoding").isNotEmpty()) {
            if (!head.isChunked) throw HttpProtocolException(501, "Unsupported transfer coding")
            return readChunked()
        }
        val lengths = head.values("Content-Length").flatMap { it.split(',') }.map { it.trim() }.distinct()
        if (lengths.isEmpty()) return if (toEof) readToEof() else ByteArray(0)
        if (lengths.size > 1) throw HttpProtocolException(400, "Conflicting Content-Length")
        val length = lengths.single()
        if (length.isEmpty() || !length.all { it in '0'..'9' } || length.length > 12) {
            throw HttpProtocolException(400, "Malformed Content-Length")
        }
        val n = length.toLong()
        if (n > limits.maxBodyBytes) throw HttpProtocolException(413, "Body too large")
        return readExactly(n.toInt())
    }

    private fun startLine(): String {
        var line = readLine(limits.maxLineBytes) ?: throw EOFException("Connection closed before message")
        // RFC 9112 2.2: ignore at least one empty line before the start line.
        var skipped = 0
        while (line.isEmpty()) {
            if (++skipped > 4) throw HttpProtocolException(400, "Empty message")
            line = readLine(limits.maxLineBytes) ?: throw EOFException("Connection closed before message")
        }
        return line
    }

    private fun minorVersion(version: String): Int = when (version.uppercase()) {
        "HTTP/1.1" -> 1
        "HTTP/1.0" -> 0
        else -> throw HttpProtocolException(505, "Unsupported HTTP version")
    }

    private fun readHeaderBlock(): List<Pair<String, String>> {
        val headers = ArrayList<Pair<String, String>>()
        var total = 0
        while (true) {
            val line = readLine(limits.maxLineBytes) ?: throw EOFException("Connection closed in headers")
            total += line.length + 2
            if (total > limits.maxHeaderBytes) throw HttpProtocolException(431, "Headers too large")
            if (line.isEmpty()) return headers
            if (line[0] == ' ' || line[0] == '\t') {
                // obs-fold: a continuation of the previous header's value.
                val last = headers.removeLastOrNull() ?: throw HttpProtocolException(400, "Malformed header")
                headers += last.first to (last.second + " " + line.trim())
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) throw HttpProtocolException(400, "Malformed header")
            val name = line.substring(0, colon)
            if (!name.all { it.isTokenChar() }) throw HttpProtocolException(400, "Malformed header name")
            if (headers.size >= limits.maxHeaderCount) throw HttpProtocolException(431, "Too many headers")
            headers += name to line.substring(colon + 1).trim()
        }
    }

    private fun readChunked(): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(limits.maxLineBytes) ?: throw EOFException("Connection closed in chunk size")
            val hex = sizeLine.substringBefore(';').trim()
            if (hex.isEmpty() || hex.length > 8 || !hex.all { it.isHexDigit() }) {
                throw HttpProtocolException(400, "Malformed chunk size")
            }
            val size = hex.toLong(16)
            if (size == 0L) break
            if (out.size() + size > limits.maxBodyBytes) throw HttpProtocolException(413, "Body too large")
            out.write(readExactly(size.toInt()))
            val crlf = readLine(limits.maxLineBytes) ?: throw EOFException("Connection closed after chunk")
            if (crlf.isNotEmpty()) throw HttpProtocolException(400, "Malformed chunk terminator")
        }
        readHeaderBlock() // trailers: bounded like headers, then dropped
        return out.toByteArray()
    }

    private fun readToEof(): ByteArray {
        val out = ByteArrayOutputStream()
        while (pos < end || fill()) {
            if (out.size() + (end - pos) > limits.maxBodyBytes) throw HttpProtocolException(413, "Body too large")
            out.write(buffer, pos, end - pos)
            pos = end
        }
        return out.toByteArray()
    }

    private fun readExactly(n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            if (pos == end && !fill()) throw EOFException("Connection closed in body")
            val count = minOf(n - off, end - pos)
            System.arraycopy(buffer, pos, out, off, count)
            pos += count
            off += count
        }
        return out
    }

    /** One line without its terminator (CRLF or LF), or null at a clean EOF. */
    private fun readLine(max: Int): String? {
        val sb = StringBuilder()
        while (true) {
            if (pos == end && !fill()) {
                if (sb.isEmpty()) return null
                throw EOFException("Connection closed mid-line")
            }
            val b = buffer[pos++].toInt() and 0xff
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                return sb.toString()
            }
            if (sb.length >= max) throw HttpProtocolException(431, "Line too long")
            sb.append(b.toChar()) // ISO-8859-1, as HTTP/1.1 field values are
        }
    }

    private fun fill(): Boolean {
        beforeRead()
        val n = input.read(buffer, 0, buffer.size)
        if (n <= 0) return false
        pos = 0
        end = n
        return true
    }

    private companion object {
        fun Char.isTokenChar(): Boolean =
            this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this in "!#$%&'*+-.^_`|~"

        fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }
}
