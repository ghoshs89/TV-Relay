package dev.relay.tv.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.relay.tv.data.AppLog
import java.net.Inet4Address
import java.util.concurrent.Executors

/** A screen that is waiting to join sync, found on the home network. */
data class WaitingScreen(val name: String, val host: String, val port: Int)

/** A Relay screen found on the home network, with the short values it announced next to its name. */
data class FoundScreen(val name: String, val host: String, val port: Int, val attributes: Map<String, String>)

/**
 * Finding each other on the home network without typing an address, with Android's own network
 * service discovery (`_relay-pair._tcp`). It needs no permission beyond the internet access Relay has.
 * Some guest or mesh networks block it; the pairing link from a phone is the way round that.
 */
object PairDiscovery {
    private const val TYPE = "_relay-pair._tcp."
    private const val PREFIX = "Relay pairing "
    private val main = Handler(Looper.getMainLooper())

    /** Makes this screen findable while the join window is open. Returns the function that stops it. */
    fun advertise(ctx: Context, screenName: String, port: Int): () -> Unit =
        advertiseAs(ctx, TYPE, PREFIX + screenName, port, emptyMap(), "Pairing", "Waiting for another screen to find this one")

    /** Looks for screens waiting to join; see [discoverAs]. */
    fun discover(ctx: Context, onChange: (List<WaitingScreen>) -> Unit): () -> Unit =
        discoverAs(ctx, TYPE, PREFIX, "Pairing") { list -> onChange(list.map { WaitingScreen(it.name, it.host, it.port) }) }

    /**
     * Announces a service of [type] named [name] on [port], with short [attributes] next to it. Returns the
     * function that stops announcing it. [tag] and [announced] are for the log.
     */
    fun advertiseAs(
        ctx: Context, type: String, name: String, port: Int, attributes: Map<String, String>, tag: String, announced: String,
    ): () -> Unit {
        val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return {}
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = type
            this.port = port
            attributes.forEach { (k, v) -> setAttribute(k, v) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = AppLog.i(tag, announced)
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = AppLog.w(tag, "Could not announce this screen (error $errorCode)")
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            AppLog.w(tag, "Could not announce this screen", e)
            return {}
        }
        return {
            try {
                nsd.unregisterService(listener)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Looks for services of [type] whose names start with [prefix] and calls [onChange] (on the main thread)
     * with the current list each time it changes. Returns the function that stops looking.
     */
    @Suppress("DEPRECATION")
    fun discoverAs(ctx: Context, type: String, prefix: String, tag: String, onChange: (List<FoundScreen>) -> Unit): () -> Unit {
        val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return {}
        val lock = Any()
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val found = LinkedHashMap<String, FoundScreen>()
        val serviceKind = type.trimEnd('.').substringBefore('.')
        val queue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        val infoCallbacks = LinkedHashMap<String, NsdManager.ServiceInfoCallback>()
        val infoExecutor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Executors.newSingleThreadExecutor { r -> Thread(r, "relay-nsd-info").apply { isDaemon = true } }
        } else null
        val multicastLock = runCatching {
            (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.createMulticastLock("relay-$tag")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.getOrNull()

        fun publish() {
            if (stopped.get()) return
            val list = synchronized(lock) { found.values.toList() }
            main.post { if (!stopped.get()) onChange(list) }
        }

        fun recordResolved(serviceName: String, ip: String?, port: Int, rawAttrs: Map<String, ByteArray?>?) {
            val attrs = try {
                rawAttrs.orEmpty().mapValues { (_, v) -> v?.toString(Charsets.UTF_8).orEmpty() }
            } catch (_: Exception) {
                emptyMap()
            }
            var added = false
            synchronized(lock) {
                if (!stopped.get() && ip != null && port > 0 && serviceName.startsWith(prefix)) {
                    found[serviceName] = FoundScreen(serviceName.removePrefix(prefix), ip, port, attrs)
                    added = true
                }
            }
            if (added) {
                AppLog.i(tag, "Found ${serviceName.removePrefix(prefix)} at $ip:$port")
                publish()
            }
        }

        // Android < 34 resolves one service at a time.
        fun next(retrying: Boolean = false) {
            if (stopped.get()) return
            val s = synchronized(lock) {
                if (resolving || stopped.get()) return
                val n = queue.removeFirstOrNull() ?: return
                resolving = true
                n
            }
            try {
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        synchronized(lock) { resolving = false }
                        if (!stopped.get()) {
                            if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && !retrying) {
                                synchronized(lock) { queue.addFirst(info) }
                                main.postDelayed({ if (!stopped.get()) next(retrying = true) }, 250)
                            } else {
                                next()
                            }
                        }
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        synchronized(lock) { resolving = false }
                        if (stopped.get()) return
                        val ip = (info.host as? Inet4Address)?.hostAddress
                        recordResolved(info.serviceName, ip, info.port, info.attributes)
                        if (!stopped.get()) next()
                    }
                })
            } catch (e: Exception) {
                synchronized(lock) { resolving = false }
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = AppLog.w(tag, "Could not look for screens (error $errorCode)")
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (stopped.get() || !info.serviceType.contains(serviceKind)) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val exec = infoExecutor ?: return
                    val key = info.serviceName
                    val cb = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            AppLog.w(tag, "Could not watch $key (error $errorCode)")
                        }

                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                            if (stopped.get()) return
                            val ip = updated.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress
                            recordResolved(updated.serviceName, ip, updated.port, updated.attributes)
                        }

                        override fun onServiceLost() {
                            if (stopped.get()) return
                            synchronized(lock) { found.remove(key) }
                            publish()
                        }

                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                    val prev = synchronized(lock) {
                        if (stopped.get()) return
                        infoCallbacks.put(key, cb)
                    }
                    if (prev != null) runCatching { nsd.unregisterServiceInfoCallback(prev) }
                    runCatching { nsd.registerServiceInfoCallback(info, exec, cb) }
                        .onFailure { AppLog.w(tag, "Could not resolve $key", it) }
                } else {
                    synchronized(lock) { queue.addLast(info) }
                    next()
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                if (stopped.get()) return
                val cb = synchronized(lock) {
                    found.remove(info.serviceName)
                    infoCallbacks.remove(info.serviceName)
                }
                if (cb != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching { nsd.unregisterServiceInfoCallback(cb) }
                }
                publish()
            }
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            AppLog.w(tag, "Could not look for screens", e)
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
            infoExecutor?.shutdownNow()
            return {}
        }
        return {
            stopped.set(true)
            synchronized(lock) { queue.clear() }
            val cbs = synchronized(lock) {
                val copy = infoCallbacks.values.toList()
                infoCallbacks.clear()
                copy
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                cbs.forEach { cb -> runCatching { nsd.unregisterServiceInfoCallback(cb) } }
            }
            infoExecutor?.shutdownNow()
            try {
                nsd.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }
    }
}
