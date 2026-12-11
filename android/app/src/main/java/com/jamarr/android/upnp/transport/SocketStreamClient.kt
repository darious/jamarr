package com.jamarr.android.upnp.transport

import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import org.jupnp.model.ServerClientTokens
import org.jupnp.model.message.StreamRequestMessage
import org.jupnp.model.message.StreamResponseMessage
import org.jupnp.model.message.UpnpHeaders
import org.jupnp.model.message.UpnpRequest
import org.jupnp.model.message.UpnpResponse
import org.jupnp.model.message.header.UpnpHeader
import org.jupnp.transport.spi.AbstractStreamClient
import org.jupnp.transport.spi.AbstractStreamClientConfiguration
import org.slf4j.LoggerFactory

/**
 * jUPnP stream-client settings. Defaults match the Jetty client config jUPnP's
 * own `AndroidUpnpServiceConfiguration` used (10 s timeout, 5 retries within
 * 10 min), and so does the User-Agent: Synology and some Samsung TVs only
 * return the right protocolInfo when it names Android.
 */
class SocketStreamClientConfiguration(
    requestExecutorService: ExecutorService,
    private val osName: String? = null,
    private val osVersion: String? = null,
    timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
) : AbstractStreamClientConfiguration(requestExecutorService, timeoutSeconds) {

    /** Response size limits; the body cap matches Jetty's buffered response (2 MiB). */
    val limits: HttpLimits = HttpLimits(maxBodyBytes = MAX_RESPONSE_BYTES)

    override fun getUserAgentValue(majorVersion: Int, minorVersion: Int): String {
        val tokens = ServerClientTokens(majorVersion, minorVersion)
        if (osName != null) tokens.osName = osName
        if (osVersion != null) tokens.osVersion = osVersion
        return tokens.toString()
    }

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 10
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }
}

/**
 * jUPnP [org.jupnp.transport.spi.StreamClient] on plain sockets: device and
 * service description GETs, SOAP action POSTs, GENA SUBSCRIBE/UNSUBSCRIBE.
 *
 * Why not OkHttp: on Android, OkHttp (like HttpURLConnection) enforces the
 * Network Security Policy, and release builds forbid cleartext, so every
 * `http://<renderer>` call would be refused. UPnP is cleartext-only by
 * design; Jetty's client used raw sockets too, and so does this.
 *
 * Behaviour follows jUPnP's Jetty client: one request per connection with
 * `Connection: close`, the message's HTTP minor version, its headers as
 * given, `Host` and the configured `User-Agent` added when missing, no
 * redirects, no retries. [AbstractStreamClient] owns the timing: it runs the
 * call on the configured executor, waits `timeoutSeconds`, and on timeout or
 * interrupt calls [abort], which closes the socket. The socket's own connect
 * and read timeouts sit a few seconds behind that as a safety net.
 */
class SocketStreamClient(
    private val configuration: SocketStreamClientConfiguration,
) : AbstractStreamClient<SocketStreamClientConfiguration, SocketStreamClient.Exchange>() {

    private val log = LoggerFactory.getLogger(SocketStreamClient::class.java)
    private val inFlight: MutableSet<Exchange> = Collections.newSetFromMap(ConcurrentHashMap())
    @Volatile private var stopped = false

    /** One request on its own connection; [abort] may come from any thread. */
    class Exchange internal constructor(
        val message: StreamRequestMessage,
        val host: String,
        val port: Int,
    ) {
        @Volatile internal var socket: Socket? = null
        @Volatile internal var aborted = false

        internal fun abort() {
            aborted = true
            socket?.let { runCatching { it.close() } }
        }
    }

    override fun getConfiguration(): SocketStreamClientConfiguration = configuration

    override fun createRequest(requestMessage: StreamRequestMessage): Exchange? {
        val operation = requestMessage.operation
        if (operation.method !in SUPPORTED_METHODS) {
            log.warn("Unsupported HTTP method for UPnP stream client: {}", operation.httpMethodName)
            return null
        }
        val uri: URI = operation.uri
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")
        if (!uri.scheme.equals("http", ignoreCase = true) || host.isNullOrEmpty()) {
            log.debug("Cannot create request because URI '{}' is invalid", uri)
            return null
        }
        return Exchange(requestMessage, host, if (uri.port == -1) 80 else uri.port)
    }

    override fun createCallable(
        requestMessage: StreamRequestMessage,
        request: Exchange,
    ): Callable<StreamResponseMessage> = Callable {
        log.trace("Sending HTTP request: {}", requestMessage)
        execute(request)
    }

    private fun execute(exchange: Exchange): StreamResponseMessage {
        if (stopped) throw IOException("Stream client stopped")
        val safetyMillis = (configuration.timeoutSeconds + SAFETY_MARGIN_SECONDS) * 1000
        Socket().use { socket ->
            exchange.socket = socket
            inFlight += exchange
            try {
                if (exchange.aborted || stopped) throw IOException("Request aborted")
                socket.soTimeout = safetyMillis
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(exchange.host, exchange.port), safetyMillis)

                val body = requestBody(exchange.message)
                val out = BufferedOutputStream(socket.getOutputStream(), 8192)
                out.write(requestHead(exchange, body))
                if (body != null) out.write(body)
                out.flush()

                val reader = HttpMessageReader(socket.getInputStream(), configuration.limits)
                var head = reader.readResponseHead()
                while (head.status in 100..199) head = reader.readResponseHead() // e.g. a stray 100 Continue
                val bytes = if (head.status == 204 || head.status == 304) {
                    ByteArray(0)
                } else {
                    reader.readBody(head, toEof = true)
                }
                return toResponseMessage(head, bytes)
            } finally {
                inFlight -= exchange
            }
        }
    }

    private fun requestBody(message: StreamRequestMessage): ByteArray? = when (message.operation.method) {
        UpnpRequest.Method.POST, UpnpRequest.Method.NOTIFY -> message.bodyBytes ?: ByteArray(0)
        else -> null
    }

    private fun requestHead(exchange: Exchange, body: ByteArray?): ByteArray {
        val message = exchange.message
        val operation = message.operation
        val uri = operation.uri
        val target = (uri.rawPath?.ifEmpty { null } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
        val minor = if (operation.httpMinorVersion == 0) 0 else 1
        val sb = StringBuilder()
        sb.append(operation.httpMethodName).append(' ').append(target).append(" HTTP/1.").append(minor).append("\r\n")

        var hasHost = false
        for ((name, values) in message.headers) {
            val lower = name.lowercase()
            if (lower in FRAMING_HEADERS) continue // framed here
            if (lower == "host") hasHost = true
            for (value in values) sb.append(clean(name)).append(": ").append(clean(value)).append("\r\n")
        }
        if (!hasHost) {
            val hostLiteral = if (exchange.host.contains(':')) "[${exchange.host}]" else exchange.host
            sb.append("Host: ").append(hostLiteral)
            if (exchange.port != 80) sb.append(':').append(exchange.port)
            sb.append("\r\n")
        }
        if (!message.headers.containsKey(UpnpHeader.Type.USER_AGENT)) {
            sb.append("User-Agent: ")
                .append(clean(configuration.getUserAgentValue(message.udaMajorVersion, message.udaMinorVersion)))
                .append("\r\n")
        }
        if (body != null) sb.append("Content-Length: ").append(body.size).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun toResponseMessage(head: HttpResponseHead, bytes: ByteArray): StreamResponseMessage {
        val message = StreamResponseMessage(UpnpResponse(head.status, head.reason))
        message.operation.httpMinorVersion = head.minorVersion
        val headers = UpnpHeaders()
        for ((name, value) in head.headers) headers.add(name, value)
        message.headers = headers
        if (bytes.isEmpty()) {
            log.trace("HTTP response message has no entity")
        } else {
            message.setBodyCharacters(bytes)
        }
        return message
    }

    override fun abort(request: Exchange) {
        request.abort()
    }

    override fun onFinally(request: Exchange) {
        // AbstractStreamClient is done with the request, whatever happened.
        request.abort()
    }

    override fun logExecutionException(t: Throwable?): Boolean = false

    override fun stop() {
        log.trace("Shutting down UPnP stream client")
        stopped = true
        inFlight.toList().forEach { it.abort() }
    }

    private companion object {
        const val SAFETY_MARGIN_SECONDS = 5
        val FRAMING_HEADERS = setOf("content-length", "transfer-encoding", "connection")
        val SUPPORTED_METHODS = setOf(
            UpnpRequest.Method.GET,
            UpnpRequest.Method.POST,
            UpnpRequest.Method.NOTIFY,
            UpnpRequest.Method.SUBSCRIBE,
            UpnpRequest.Method.UNSUBSCRIBE,
        )

        fun clean(value: String): String = value.replace('\r', ' ').replace('\n', ' ')
    }
}
