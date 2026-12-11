package com.jamarr.android.upnp.transport

import android.os.Build
import org.jupnp.android.AndroidUpnpServiceConfiguration
import org.jupnp.transport.spi.NetworkAddressFactory
import org.jupnp.transport.spi.StreamClient
import org.jupnp.transport.spi.StreamServer

/**
 * jUPnP's Android configuration with the HTTP transport swapped out:
 * [SocketStreamClient] for descriptions, SOAP and GENA subscriptions,
 * [SocketStreamServer] for GENA event callbacks. Everything
 * else (network address factory, descriptor binders, SOAP/GENA processors,
 * `/upnp` namespace, registry interval) stays jUPnP's, which is why this
 * subclasses rather than replaces it. jUPnP's own Android factories build its
 * Jetty 9 transport, so Jetty is not shipped and those paths must never run.
 */
open class JamarrUpnpServiceConfiguration(
    streamListenPort: Int = 0,
    multicastResponsePort: Int = 0,
) : AndroidUpnpServiceConfiguration(streamListenPort, multicastResponsePort) {

    /** OS tokens for the User-Agent; Android's, as jUPnP's own config sends. */
    protected open val userAgentOs: Pair<String?, String?>
        get() = "Android" to Build.VERSION.RELEASE

    override fun createStreamClient(): StreamClient<*> {
        val (osName, osVersion) = userAgentOs
        return SocketStreamClient(SocketStreamClientConfiguration(syncProtocolExecutorService, osName, osVersion))
    }

    override fun createStreamServer(networkAddressFactory: NetworkAddressFactory): StreamServer<*> =
        SocketStreamServer(SocketStreamServerConfiguration(port = networkAddressFactory.streamListenPort))
}
