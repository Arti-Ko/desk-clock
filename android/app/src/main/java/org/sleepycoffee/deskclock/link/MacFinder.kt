package org.sleepycoffee.deskclock.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap

/**
 * Ищет Мак по Bonjour (`_deskclock._tcp`). До Android 14 NsdManager разрешает адреса строго
 * по одному, поэтому найденные службы встают в очередь.
 */
class MacFinder(context: Context, private val onFound: () -> Unit) {
    data class Host(val address: String, val port: Int)

    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val resolved = ConcurrentHashMap<String, Host>()
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discovering = false

    val hosts: List<Host> get() = resolved.values.toList()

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
            resolved.remove(info.serviceName)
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
                        resolved[info.serviceName] = Host(address.hostAddress.orEmpty(), info.port)
                        onFound()
                    }
                    resolveNext()
                }
            }
        })
    }

    private companion object {
        const val TAG = "DeskClock"
        const val SERVICE_TYPE = "_deskclock._tcp"
        const val RETRY_MS = 10_000L
    }
}
