package de.dartcam.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface

data class FoundHost(val name: String, val address: String, val port: Int)

/** Macht das Haupthandy im WLAN auffindbar bzw. sucht danach. */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val exec = context.mainExecutor
    private var reg: NsdManager.RegistrationListener? = null
    private var disc: NsdManager.DiscoveryListener? = null

    fun announce(port: Int) {
        val info = NsdServiceInfo().apply { serviceName = "DartCam ${Build.MODEL}"; serviceType = TYPE; setPort(port) }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); reg = l }
    }

    fun search(onFound: (FoundHost) -> Unit) {
        stopSearch()
        val pending = ArrayDeque<NsdServiceInfo>(); var busy = false
        // Android löst immer nur einen Dienst gleichzeitig auf
        fun next() {
            if (busy) return
            val s = pending.removeFirstOrNull() ?: return
            busy = true
            @Suppress("DEPRECATION")
            runCatching {
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) = exec.execute { busy = false; next() }
                    override fun onServiceResolved(i: NsdServiceInfo) = exec.execute {
                        busy = false; i.host?.hostAddress?.let { onFound(FoundHost(i.serviceName, it, i.port)) }; next()
                    }
                })
            }.onFailure { busy = false }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = exec.execute { pending += s; next() }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        runCatching { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l); disc = l }
    }

    fun stopSearch() { disc?.let { runCatching { nsd.stopServiceDiscovery(it) } }; disc = null }
    fun stop() { stopSearch(); reg?.let { runCatching { nsd.unregisterService(it) } }; reg = null }

    companion object {
        private const val TYPE = "_dartcam._tcp"
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
    }
}
