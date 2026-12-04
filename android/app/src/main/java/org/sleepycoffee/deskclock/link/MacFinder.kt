package org.sleepycoffee.deskclock.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address

/**
 * Ищет компьютеры с DeskClock (Мак или Windows) по Bonjour (`_deskclock._tcp`).
 * В TXT-записи `id` — постоянный адрес компьютера, `os` — `mac` или `windows`. До Android 14 NsdManager разрешает адреса строго
 * по одному, поэтому найденные службы встают в очередь.
 */
class MacFinder(context: Context, private val onFound: () -> Unit) {
    data class Host(val name: String, val address: String, val port: Int, val id: String?, val os: String?)

    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val resolved = MutableStateFlow<Map<String, Host>>(emptyMap())
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discovering = false

    /** Найденные сейчас компьютеры — для экрана пары; обновляется на главном потоке. */
    val found: StateFlow<Map<String, Host>> = resolved.asStateFlow()
    val hosts: List<Host> get() = resolved.value.values.toList()

    fun start() {
        main.post { startDiscovery() }
    }

    private fun startDiscovery() {
        if (discovering) return
        discovering = true
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery) }
            .onFailure { retryLater() }
    }

    private fun retryLater() {
        discovering = false
        main.postDelayed({ startDiscovery() }, RETRY_MS)
    }

    private val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "Bonjour не запустился: $errorCode")
            main.post { retryLater() }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onServiceFound(info: NsdServiceInfo) {
            main.post {
                queue.addLast(info)
                resolveNext()
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            main.post { resolved.value = resolved.value - info.serviceName }
        }
    }

    private fun resolveNext() {
        if (resolving) return
        val next = queue.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                main.post {
                    resolving = false
                    resolveNext()
                }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val address = info.host as? Inet4Address
                main.post {
                    resolving = false
                    if (address != null) {
                        resolved.value = resolved.value + (info.serviceName to host(info, address))
                        onFound()
                    }
                    resolveNext()
                }
            }
        })
    }

    private fun host(info: NsdServiceInfo, address: Inet4Address): Host {
        val txt = info.attributes
        fun field(key: String) = txt[key]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
        return Host(info.serviceName, address.hostAddress.orEmpty(), info.port, field("id"), field("os"))
    }

    private companion object {
        const val TAG = "DeskClock"
        const val SERVICE_TYPE = "_deskclock._tcp"
        const val RETRY_MS = 10_000L
    }
}
