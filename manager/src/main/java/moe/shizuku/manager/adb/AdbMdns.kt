package moe.shizuku.manager.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

@RequiresApi(Build.VERSION_CODES.R)
class AdbMdns(
    context: Context, private val serviceType: String,
    private val observer: Observer<Pair<String, Int>>
) {

    @Volatile
    private var running = false

    @Volatile
    private var serviceName: String? = null

    // A fresh one for every search: NsdManager refuses a listener it has not finished with, and a
    // search that is stopped and started again straight away has not finished with the last one.
    @Volatile
    private var listener = DiscoveryListener(this)
    private val nsdManager: NsdManager = context.getSystemService(NsdManager::class.java)

    /**
     * The service being resolved, and the ones found while it was.
     *
     * NsdManager resolves one service at a time on Android 11 to 13: a second resolve asked
     * for while the first is out is refused, and the service is simply never looked at. A
     * device that advertises more than one adb port - the phone's own, a stale announcement, a
     * second adb instance - therefore lost every port after the first to a race that looked like
     * discovery finding nothing. Queued and resolved one after another instead.
     */
    @Volatile
    private var pendingResolve: NsdServiceInfo? = null
    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()

    /**
     * The API 34 service-info callback currently registered, if any, and how to
     * unregister it. Held as [Any] and a lambda rather than as the callback type:
     * that class does not exist before Android 14, and this class runs from Android 11.
     */
    @Volatile
    private var activeResolveCallback: Any? = null

    @Volatile
    private var unregisterResolve: (() -> Unit)? = null
    private val resolveLock = Any()

    fun start() {
        if (running) return
        running = true
        listener = DiscoveryListener(this)
        try {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            // Discovery that could not be started is not discovery that is running: leaving
            // this set made every later start() in this instance return as if the search were
            // under way, and the start that needed it waited out its whole timeout.
            Log.w(TAG, "onStartDiscoveryFailed: $serviceType", e)
            running = false
        }
    }

    fun stop() {
        if (!running) return
        running = false
        // Anything still queued belongs to a search that is over, and resolving it would hand
        // a closed flow a port it can no longer use.
        synchronized(resolveLock) {
            resolveQueue.clear()
            pendingResolve = null
        }
        // A registered callback would otherwise keep answering for a search that is
        // over, and could hand the next search a service from this one.
        val unregister = unregisterResolve
        unregisterResolve = null
        activeResolveCallback = null
        unregister?.invoke()
        // Asked for whether or not the started callback has arrived yet: discovery can be
        // starting when this is called, and the request to stop it is what ends it either way.
        // The old check only stopped a search this class had been told had started, so a stop
        // in the moment before that callback left it running for the rest of the process.
        try {
            nsdManager.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            Log.w(TAG, "onStopDiscoveryFailed: $serviceType", e)
        }
    }

    /**
     * Discovery refused to start. [running] has to say so, or every later [start] returns
     * as if a search were under way and a retry can never search again. A failure from a
     * listener a newer search has replaced says nothing about that search, so it is ignored.
     */
    private fun onDiscoveryStartFailed(failed: DiscoveryListener) {
        if (listener === failed) running = false
    }

    private fun onServiceFound(info: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (pendingResolve == null) {
                resolve(info)
            } else {
                resolveQueue.add(info)
            }
        }
    }

    /**
     * Resolves [info], and forgets it if the platform refuses so the queue is not stuck behind
     * a service that will never answer.
     */
    private fun resolve(info: NsdServiceInfo) {
        pendingResolve = info
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                resolveWithServiceInfoCallback(info)
            } else {
                // resolveService is deprecated from Android 14, where the callback
                // above replaces it; before that it is the only way to resolve.
                @Suppress("DEPRECATION")
                nsdManager.resolveService(info, ResolveListener(this))
            }
        } catch (e: Exception) {
            Log.w(TAG, "onResolveFailed: ${info.serviceName}", e)
            unregisterResolve = null
            activeResolveCallback = null
            drainResolveQueue()
        }
    }

    /**
     * Resolves [info] the Android 14 way, as a one-shot.
     *
     * A service-info callback is a subscription, not a resolve: it reports every
     * update until it is unregistered. The queue above is built on one answer per
     * service, so the first terminal callback - an update, a loss, a refused
     * registration - unregisters and answers, and anything after it is ignored.
     * The executor runs callbacks where they arrive, as the old resolve listener
     * was called, rather than moving the work to another thread.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveWithServiceInfoCallback(info: NsdServiceInfo) {
        val callback = object : NsdManager.ServiceInfoCallback {
            private val handled = AtomicBoolean(false)

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (!handled.compareAndSet(false, true)) return
                clearServiceInfoCallback(this)
                onServiceResolved(serviceInfo)
            }

            override fun onServiceLost() {
                if (!handled.compareAndSet(false, true)) return
                Log.w(TAG, "onServiceLost while resolving: ${info.serviceName}")
                clearServiceInfoCallback(this)
                onResolveFailed()
            }

            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (!handled.compareAndSet(false, true)) return
                Log.w(
                    TAG,
                    "onServiceInfoCallbackRegistrationFailed: ${info.serviceName}, code=$errorCode"
                )
                clearServiceInfoCallback(this)
                onResolveFailed()
            }

            override fun onServiceInfoCallbackUnregistered() {
                // The terminal callback above already answered; nothing follows this.
            }
        }
        activeResolveCallback = callback
        unregisterResolve = {
            runCatching { nsdManager.unregisterServiceInfoCallback(callback) }
        }
        nsdManager.registerServiceInfoCallback(info, Executor { it.run() }, callback)
    }

    /** Unregisters [callback], forgetting it only if it is still the active one. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun clearServiceInfoCallback(callback: NsdManager.ServiceInfoCallback) {
        if (activeResolveCallback === callback) {
            activeResolveCallback = null
            unregisterResolve = null
        }
        runCatching { nsdManager.unregisterServiceInfoCallback(callback) }
    }

    private fun onResolveFailed() {
        drainResolveQueue()
    }

    private fun drainResolveQueue() {
        synchronized(resolveLock) {
            pendingResolve = null
            if (!running) {
                resolveQueue.clear()
                return
            }
            val next = resolveQueue.poll() ?: return
            resolve(next)
        }
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        if (info.serviceName == serviceName) observer.onChanged("" to -1)
    }

    private fun onServiceResolved(resolvedService: NsdServiceInfo) {
        // A resolved service with no address is still a finished resolve: returning here
        // without draining left pendingResolve set for good, so every service found after
        // it queued behind one that had already answered and discovery looked like it had
        // found nothing at all.
        val host = hostAddressOf(resolvedService)
        if (host == null) {
            Log.w(TAG, "onServiceResolved without host: ${resolvedService.serviceName}")
            drainResolveQueue()
            return
        }
        if (running && NetworkInterface.getNetworkInterfaces()
                .asSequence()
                .any { networkInterface ->
                    networkInterface.inetAddresses
                        .asSequence()
                        .any { host == it.hostAddress }
                }
            && isPortAvailable(host, resolvedService.port)
        ) {
            serviceName = resolvedService.serviceName
            observer.onChanged(host to resolvedService.port)
        }
        drainResolveQueue()
    }

    /**
     * The service's first address. `host` is deprecated from Android 14 in favour of
     * `hostAddresses`, which can carry several; the first is the one the old field
     * reported, and the local-interface check below is what decides if it is ours.
     */
    private fun hostAddressOf(info: NsdServiceInfo): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull()?.hostAddress
        } else {
            @Suppress("DEPRECATION")
            info.host?.hostAddress
        }

    private fun isPortAvailable(host: String, port: Int) = try {
        ServerSocket().use {
            it.bind(InetSocketAddress(host, port), 1)
            false
        }
    } catch (e: IOException) {
        true
    }

    internal class DiscoveryListener(private val adbMdns: AdbMdns) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            Log.v(TAG, "onDiscoveryStarted: $serviceType")
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "onStartDiscoveryFailed: $serviceType, $errorCode")
            adbMdns.onDiscoveryStartFailed(this)
        }

        override fun onDiscoveryStopped(serviceType: String) {
            Log.v(TAG, "onDiscoveryStopped: $serviceType")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.v(TAG, "onStopDiscoveryFailed: $serviceType, $errorCode")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            Log.v(TAG, "onServiceFound: ${serviceInfo.serviceName}")

            adbMdns.onServiceFound(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            Log.v(TAG, "onServiceLost: ${serviceInfo.serviceName}")

            adbMdns.onServiceLost(serviceInfo)
        }
    }

    internal class ResolveListener(private val adbMdns: AdbMdns) : NsdManager.ResolveListener {
        override fun onResolveFailed(nsdServiceInfo: NsdServiceInfo, i: Int) {
            Log.w(TAG, "onResolveFailed: ${nsdServiceInfo.serviceName}, code=$i")
            adbMdns.onResolveFailed()
        }

        override fun onServiceResolved(nsdServiceInfo: NsdServiceInfo) {
            adbMdns.onServiceResolved(nsdServiceInfo)
        }

    }

    companion object {
        const val TLS_CONNECT = "_adb-tls-connect._tcp"
        const val TLS_PAIRING = "_adb-tls-pairing._tcp"
        const val TAG = "AdbMdns"
    }
}
