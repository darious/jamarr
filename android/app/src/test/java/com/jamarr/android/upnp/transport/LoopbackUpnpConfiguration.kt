package com.jamarr.android.upnp.transport

import java.net.InetAddress
import java.net.NetworkInterface
import org.jupnp.transport.spi.DatagramIO
import org.jupnp.transport.spi.MulticastReceiver
import org.jupnp.transport.spi.NetworkAddressFactory

private const val SAX_DRIVER = "org.xml.sax.driver"

/**
 * The app's [JamarrUpnpServiceConfiguration] confined to 127.0.0.1 for JVM
 * tests: one stream server on loopback, no network interfaces, so no SSDP
 * datagram or multicast socket is ever opened. Devices are added by fetching
 * their description directly.
 */
class LoopbackUpnpConfiguration(
    // Default argument: read before the super constructor overwrites it.
    private val previousSaxDriver: String? = System.getProperty(SAX_DRIVER),
) : JamarrUpnpServiceConfiguration() {

    init {
        // jUPnP's Android config points SAX at Android's xmlpull driver, which
        // the JVM doesn't have; restore whatever was there.
        if (previousSaxDriver == null) System.clearProperty(SAX_DRIVER) else System.setProperty(SAX_DRIVER, previousSaxDriver)
    }

    override val userAgentOs: Pair<String?, String?> get() = "Android" to "16"

    override fun createNetworkAddressFactory(streamListenPort: Int, multicastResponsePort: Int): NetworkAddressFactory =
        LoopbackNetworkAddressFactory(streamListenPort)

    override fun createDatagramIO(networkAddressFactory: NetworkAddressFactory): DatagramIO<*>? = null

    override fun createMulticastReceiver(networkAddressFactory: NetworkAddressFactory): MulticastReceiver<*>? = null
}

class LoopbackNetworkAddressFactory(private val streamListenPort: Int) : NetworkAddressFactory {
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    override fun getMulticastGroup(): InetAddress = InetAddress.getByName("239.255.255.250")
    override fun getMulticastPort(): Int = 1900
    override fun getMulticastResponsePort(): Int = 0
    override fun getStreamListenPort(): Int = streamListenPort
    override fun getNetworkInterfaces(): MutableIterator<NetworkInterface> = mutableListOf<NetworkInterface>().iterator()
    override fun getBindAddresses(): MutableIterator<InetAddress> = mutableListOf(loopback).iterator()
    override fun hasUsableNetwork(): Boolean = true
    override fun getAddressNetworkPrefixLength(inetAddress: InetAddress?): Short = 8
    override fun getHardwareAddress(inetAddress: InetAddress?): ByteArray? = null
    override fun getBroadcastAddress(inetAddress: InetAddress?): InetAddress? = null
    override fun getLocalAddress(
        networkInterface: NetworkInterface?,
        isIPv6: Boolean,
        remoteAddress: InetAddress?,
    ): InetAddress = loopback
    override fun logInterfaceInformation() {}
}
