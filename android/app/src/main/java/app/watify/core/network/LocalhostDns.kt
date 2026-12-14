package app.watify.core.network

import java.net.InetAddress
import okhttp3.Dns

/**
 * Debug builds only: `localhost` and `*.localhost` mean this device, where `adb reverse` forwards
 * to the computer (P5). Android does not resolve `storage.localhost` by itself, and the name must
 * stay in the URL because presigned links sign the host.
 */
object LocalhostDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        if (hostname == "localhost" || hostname.endsWith(".localhost")) {
            listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
        } else {
            Dns.SYSTEM.lookup(hostname)
        }
}
