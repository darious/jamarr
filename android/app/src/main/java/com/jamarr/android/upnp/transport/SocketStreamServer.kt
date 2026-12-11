package com.jamarr.android.upnp.transport

import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.jupnp.model.message.Connection
import org.jupnp.model.message.StreamRequestMessage
import org.jupnp.model.message.StreamResponseMessage
import org.jupnp.model.message.UpnpHeaders
import org.jupnp.model.message.UpnpMessage
import org.jupnp.model.message.UpnpRequest
import org.jupnp.protocol.ProtocolFactory
import org.jupnp.transport.Router
import org.jupnp.transport.spi.InitializationException
import org.jupnp.transport.spi.StreamServer
import org.jupnp.transport.spi.StreamServerConfiguration
import org.jupnp.transport.spi.UpnpStream
import org.slf4j.LoggerFactory

/** Port and limits for [SocketStreamServer]. Port 0 = ephemeral. */
class SocketStreamServerConfiguration(
    val port: Int = 0,
    val limits: HttpLimits = HttpLimits(),
    /** Longest gap between two reads of one request. */
    val readTimeoutMillis: Int = 10_000,
    /** Longest a whole request (head + body) may take to arrive. */
    val requestDeadlineMillis: Int = 30_000,
    /** Longest jUPnP may take to answer; jUPnP's servlet default. */
    val processingTimeoutSeconds: Int = 60,
    /** Connections handled at once; more are answered 503. */
    val maxConnections: Int = 8,
    val backlog: Int = 50,
) : StreamServerConfiguration {
    override fun getListenPort(): Int = port
}

/**
 * jUPnP [StreamServer] on a plain [ServerSocket], replacing jUPnP's Jetty
 * servlet container. Its job on a control point is receiving GENA NOTIFY
 * event callbacks from renderers; anything else jUPnP routes the same way.
 *
 * - [run] is the accept loop, executed by jUPnP's stream-server executor
 *   (the Router does that after [init], as with every StreamServer).
 * - Each connection is read on a small bounded pool ([SocketStreamServerConfiguration.maxConnections]);
 *   when it is full the connection gets 503 at once instead of queueing.
 * - A request is parsed with hard limits ([HttpMessageReader]) and a per-read
 *   timeout plus a whole-request deadline, so a slow or hostile LAN peer
 *   cannot pin a thread or memory.
 * - The parsed request goes to jUPnP exactly as its servlet transport does:
 *   wrapped in an [UpnpStream] and handed to [Router.received], which runs
 *   the protocol on jUPnP's sync executor; the connection thread waits for it
 *   (bounded) and the stream writes the response.
 * - One request per connection, always answered with `Connection: close`.
 * - [stop] closes the listening socket (freeing the port), every open
 *   connection, and the pool.
 */
class SocketStreamServer(
    private val configuration: SocketStreamServerConfiguration,
) : StreamServer<SocketStreamServerConfiguration> {

    private val log = LoggerFactory.getLogger(SocketStreamServer::class.java)

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var router: Router? = null
    @Volatile private var stopped = false
    private val connections: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())
    private val workers = ThreadPoolExecutor(
        0,
        configuration.maxConnections,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        daemonThreads("jamarr-upnp-stream"),
    )

    override fun getConfiguration(): SocketStreamServerConfiguration = configuration

    @Synchronized
    override fun init(bindAddress: InetAddress, router: Router) {
        if (stopped) throw InitializationException("Stream server already stopped")
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(bindAddress, configuration.port), configuration.backlog)
        } catch (e: IOException) {
            runCatching { socket.close() }
            // RouterImpl drops the address when the cause is a BindException.
            throw InitializationException("Could not bind stream server to $bindAddress:${configuration.port}", e)
        }
        this.router = router
        serverSocket = socket
        log.debug("UPnP stream server listening on {}:{}", bindAddress.hostAddress, socket.localPort)
    }

    override fun getPort(): Int = serverSocket?.localPort ?: -1

    override fun run() {
        val socket = serverSocket ?: return
        while (!stopped && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (stopped || socket.isClosed) break
                log.warn("Stream server accept failed: {}", e.message)
                // Out of file descriptors and the like: don't spin.
                runCatching { Thread.sleep(ACCEPT_BACKOFF_MILLIS) }
                continue
            }
            connections += client
            if (stopped) {
                close(client)
                break
            }
            try {
                workers.execute { handle(client) }
            } catch (e: RejectedExecutionException) {
                log.info("Stream server busy, refusing connection from {}", client.inetAddress)
                runCatching { writeStatus(client.getOutputStream(), 503, "Service Unavailable") }
                close(client)
            } catch (e: Exception) {
                log.warn("Stream server could not dispatch a connection", e)
                close(client)
            }
        }
        log.debug("UPnP stream server accept loop ended")
    }

    @Synchronized
    override fun stop() {
        if (stopped) return
        stopped = true
        serverSocket?.let { runCatching { it.close() } }
        connections.toList().forEach { close(it) }
        workers.shutdownNow()
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = configuration.readTimeoutMillis
            socket.tcpNoDelay = true
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(configuration.requestDeadlineMillis.toLong())
            val reader = HttpMessageReader(socket.getInputStream(), configuration.limits) {
                val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (left <= 0) throw SocketTimeoutException("Request deadline exceeded")
                socket.soTimeout = minOf(configuration.readTimeoutMillis.toLong(), left).toInt()
            }
            val out = socket.getOutputStream()
            val request = try {
                readRequest(reader, out)
            } catch (e: HttpProtocolException) {
                log.debug("Rejecting request from {}: {} {}", socket.inetAddress, e.status, e.message)
                writeStatus(out, e.status, reasonFor(e.status))
                lingeringClose(socket)
                return
            } catch (e: SocketTimeoutException) {
                log.debug("Request from {} timed out", socket.inetAddress)
                runCatching { writeStatus(out, 408, "Request Timeout") }
                lingeringClose(socket)
                return
            }
            dispatch(socket, request, out)
        } catch (e: IOException) {
            log.trace("Stream server connection error: {}", e.message)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            // Never let a peer's request kill a pool thread: on Android an
            // uncaught exception takes the whole app down.
            log.warn("Unexpected error handling UPnP stream request", e)
        } finally {
            close(socket)
        }
    }

    private fun readRequest(reader: HttpMessageReader, out: OutputStream): StreamRequestMessage {
        val head = reader.readRequestHead()
        val method = UpnpRequest.Method.getByHttpName(head.method)
        if (method == UpnpRequest.Method.UNKNOWN) throw HttpProtocolException(501, "Method not supported")
        val uri = requestUri(head.target)

        val hasBody = head.isChunked || head.values("Content-Length").any { it.trim() != "0" }
        if (hasBody && head.expectsContinue && head.minorVersion == 1) {
            out.write(CONTINUE)
            out.flush()
        }
        // Read even a GET body (unread input turns the close into a reset),
        // then drop it as ServletUpnpStream does.
        val body = reader.readBody(head).takeUnless { method == UpnpRequest.Method.GET } ?: ByteArray(0)

        val message = StreamRequestMessage(method, uri)
        message.operation.httpMinorVersion = head.minorVersion
        val headers = UpnpHeaders()
        for ((name, value) in head.headers) headers.add(name, value)
        message.headers = headers
        if (body.isNotEmpty()) {
            if (message.isContentTypeMissingOrText) {
                message.setBodyCharacters(body)
            } else {
                message.setBody(UpnpMessage.BodyType.BYTES, body)
            }
        }
        return message
    }

    private fun dispatch(socket: Socket, request: StreamRequestMessage, out: OutputStream) {
        val router = router
        val enabled = router != null && runCatching { router.isEnabled }.getOrDefault(false)
        if (!enabled) {
            writeStatus(out, 503, "Service Unavailable")
            return
        }
        val responder = Responder(out)
        val stream = SocketUpnpStream(router.protocolFactory, request, socket, responder)
        request.connection = stream.connection
        router.received(stream)
        if (!stream.await(configuration.processingTimeoutSeconds.toLong())) {
            log.warn("UPnP stream processing timed out after {} s: {}", configuration.processingTimeoutSeconds, request)
            if (responder.claim()) runCatching { writeStatus(out, 500, "Internal Server Error") }
        }
    }

    /**
     * After an early rejection the peer may still be sending; closing with
     * unread input makes the kernel answer with RST, which can destroy the
     * error response before the peer reads it. Half-close, then discard
     * input for a bounded time and amount.
     */
    private fun lingeringClose(socket: Socket) {
        runCatching {
            socket.shutdownOutput()
            socket.soTimeout = LINGER_READ_TIMEOUT_MILLIS
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LINGER_TOTAL_MILLIS)
            val input = socket.getInputStream()
            val scratch = ByteArray(4096)
            var drained = 0
            while (drained < LINGER_MAX_BYTES && System.nanoTime() < until) {
                val n = input.read(scratch)
                if (n < 0) break
                drained += n
            }
        }
    }

    private fun close(socket: Socket) {
        connections -= socket
        runCatching { socket.close() }
    }

    /** Exactly one of the stream and the timeout path writes the response. */
    private class Responder(val out: OutputStream) {
        private val claimed = AtomicBoolean(false)
        fun claim(): Boolean = claimed.compareAndSet(false, true)
    }

    private class SocketConnection(private val socket: Socket) : Connection {
        override fun isOpen(): Boolean = !socket.isClosed
        override fun getRemoteAddress(): InetAddress = socket.inetAddress
        override fun getLocalAddress(): InetAddress = socket.localAddress
    }

    /** jUPnP side of one request, run on jUPnP's sync protocol executor. */
    private inner class SocketUpnpStream(
        protocolFactory: ProtocolFactory,
        private val request: StreamRequestMessage,
        socket: Socket,
        private val responder: Responder,
    ) : UpnpStream(protocolFactory) {
        val connection: Connection = SocketConnection(socket)
        private val done = CountDownLatch(1)

        fun await(seconds: Long): Boolean = done.await(seconds, TimeUnit.SECONDS)

        override fun run() {
            try {
                val response = process(request)
                if (!responder.claim()) {
                    responseException(IOException("Response deadline passed"))
                    return
                }
                try {
                    if (response != null) {
                        writeResponse(responder.out, response)
                    } else {
                        writeStatus(responder.out, 404, "Not Found")
                    }
                    responseSent(response)
                } catch (e: IOException) {
                    log.debug("Could not send UPnP stream response: {}", e.message)
                    responseException(e)
                }
            } catch (e: Exception) {
                log.info("Exception during UPnP stream processing", e)
                if (responder.claim()) runCatching { writeStatus(responder.out, 500, "Internal Server Error") }
                responseException(e)
            } finally {
                done.countDown()
            }
        }
    }

    internal companion object {
        private const val ACCEPT_BACKOFF_MILLIS = 100L
        private const val LINGER_READ_TIMEOUT_MILLIS = 200
        private const val LINGER_TOTAL_MILLIS = 1_000L
        private const val LINGER_MAX_BYTES = 256 * 1024
        private val CONTINUE = "HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val SKIPPED_RESPONSE_HEADERS = setOf("content-length", "transfer-encoding", "connection")

        /**
         * Origin-form path (query dropped, as the servlet's getRequestURI
         * does), or absolute-form's path. Characters a URI can't hold are
         * percent-encoded rather than refused: some Yamaha renderers append
         * `><http://...>` to the callback path, which jUPnP's ProtocolFactory
         * then trims back to `.../event/cb`.
         */
        fun requestUri(target: String): URI {
            val absolute = target.startsWith("http://", ignoreCase = true)
            if (!target.startsWith("/") && !absolute) throw HttpProtocolException(400, "Malformed request target")
            val parsed = runCatching { URI(target) }.getOrNull()
                ?: runCatching { URI(escapeIllegal(target)) }.getOrNull()
            val path = parsed?.rawPath ?: throw HttpProtocolException(400, "Malformed request target")
            return URI.create(path.ifEmpty { "/" })
        }

        private fun escapeIllegal(target: String): String {
            val sb = StringBuilder()
            for (b in target.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xff
                if (c <= 0x20 || c >= 0x7f || c.toChar() in "<>\"{}|\\^`") {
                    sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 0xf])
                } else {
                    sb.append(c.toChar())
                }
            }
            return sb.toString()
        }

        fun writeResponse(out: OutputStream, response: StreamResponseMessage) {
            val body = if (response.hasBody()) response.bodyBytes ?: ByteArray(0) else ByteArray(0)
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(response.operation.statusCode).append(' ')
                .append(clean(response.operation.statusMessage ?: reasonFor(response.operation.statusCode)))
                .append("\r\n")
            var hasDate = false
            for ((name, values) in response.headers) {
                if (name.lowercase() in SKIPPED_RESPONSE_HEADERS) continue
                if (name.equals("Date", ignoreCase = true)) hasDate = true
                for (value in values) sb.append(clean(name)).append(": ").append(clean(value)).append("\r\n")
            }
            // The Date header is recommended in UDA (jUPnP's servlet adds it too).
            if (!hasDate) sb.append("Date: ").append(httpDate()).append("\r\n")
            sb.append("Content-Length: ").append(body.size).append("\r\n")
            sb.append("Connection: close\r\n\r\n")
            val buffered = BufferedOutputStream(out, 8192)
            buffered.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            buffered.write(body)
            buffered.flush()
        }

        fun writeStatus(out: OutputStream, status: Int, reason: String) {
            val head = "HTTP/1.1 $status $reason\r\nDate: ${httpDate()}\r\n" +
                "Content-Length: 0\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }

        fun reasonFor(status: Int): String = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            408 -> "Request Timeout"
            412 -> "Precondition Failed"
            413 -> "Content Too Large"
            431 -> "Request Header Fields Too Large"
            500 -> "Internal Server Error"
            501 -> "Not Implemented"
            503 -> "Service Unavailable"
            505 -> "HTTP Version Not Supported"
            else -> "Status"
        }

        private fun clean(value: String): String = value.replace('\r', ' ').replace('\n', ' ')

        private val HTTP_DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)

        private fun httpDate(): String = HTTP_DATE.format(ZonedDateTime.now(ZoneOffset.UTC))

        private fun daemonThreads(prefix: String): ThreadFactory {
            val n = AtomicInteger()
            return ThreadFactory { r -> Thread(r, "$prefix-${n.incrementAndGet()}").apply { isDaemon = true } }
        }
    }
}
