package com.multiventana.data.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Localiza el puerto (cambiante) que el sistema abre para la depuración inalámbrica de ESTE teléfono.
 * Hay varias vías porque algunos fabricantes no anuncian el servicio de conexión por mDNS:
 * mDNS, propiedad del sistema, puertos en escucha y, como último recurso, un escaneo local.
 *
 * Importante: ninguna tarea de fondo puede lanzar excepciones sin capturar (tumbaría la app).
 */
class AdbPortFinder(private val ctx: Context) {

    /** [host] solo es fiable (y solo se usa) si [local] es true: el servicio es de ESTE teléfono. */
    data class Endpoint(val host: String?, val port: Int, val local: Boolean)

    fun find(serviceType: String, timeoutMs: Long): Endpoint? {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return null
        // Algunos sistemas solo entregan mDNS a quien mantiene este "candado".
        val lock = runCatching {
            ctx.applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("multiventana-mdns")
                ?.also {
                    it.setReferenceCounted(false)
                    it.acquire()
                }
        }.getOrNull()
        try {
            return discover(nsd, serviceType, timeoutMs)
        } finally {
            runCatching { lock?.release() }
        }
    }

    private fun discover(nsd: NsdManager, serviceType: String, timeoutMs: Long): Endpoint? {
        val local = AtomicReference<Endpoint?>(null)
        val any = AtomicReference<Endpoint?>(null)
        val done = CountDownLatch(1)
        val resolver = Executors.newSingleThreadExecutor()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                runCatching {
                    resolver.execute {
                        try {
                            val resolved = resolve(nsd, info) ?: return@execute
                            val host = resolved.host
                            val text = host?.hostAddress?.substringBefore('%')
                            if (isLocal(host)) {
                                any.compareAndSet(null, Endpoint(text, resolved.port, true))
                                if (local.compareAndSet(null, Endpoint(text, resolved.port, true))) done.countDown()
                            } else {
                                any.compareAndSet(null, Endpoint(null, resolved.port, false))
                            }
                        } catch (e: Throwable) {
                            // Una resolución fallida no debe tumbar la app.
                        }
                    }
                }
            }

            override fun onStartDiscoveryFailed(type: String?, code: Int) {
                done.countDown()
            }

            override fun onStopDiscoveryFailed(type: String?, code: Int) = Unit
            override fun onDiscoveryStarted(type: String?) = Unit
            override fun onDiscoveryStopped(type: String?) = Unit
            override fun onServiceLost(info: NsdServiceInfo?) = Unit
        }

        try {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Throwable) {
            resolver.shutdownNow()
            return null
        }
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            resolver.shutdownNow()
        }
        return local.get() ?: any.get()
    }

    /** Respaldo sin mDNS: el sistema publica el puerto TLS de la depuración inalámbrica en una propiedad. */
    fun tlsPortFromProperty(): Int? = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", "service.adb.tls.port"))
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        runCatching { p.destroy() }
        out.toIntOrNull()?.takeIf { it in 1..65535 }
    }.getOrNull()

    /** Puertos en escucha según /proc (en muchos teléfonos el sistema lo bloquea: entonces no hay nada). */
    fun listeningPorts(): List<Int> {
        val ports = ArrayList<Int>()
        for (path in listOf("/proc/net/tcp6", "/proc/net/tcp")) {
            val lines = runCatching { File(path).readLines() }.getOrDefault(emptyList())
            for (line in lines.drop(1)) {
                val cols = line.trim().split(Regex("\\s+"))
                if (cols.size > 3 && cols[3] == "0A") {
                    cols[1].substringAfter(':').toIntOrNull(16)?.let { ports.add(it) }
                }
            }
        }
        return ports.filter { it in MIN_PORT..MAX_PORT }.distinct()
    }

    /** Direcciones IPv4 de este teléfono en la red Wi-Fi. */
    fun localIPv4(): List<String> = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList<String>()
        Collections.list(interfaces)
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())

    /**
     * Último recurso: prueba qué puertos aceptan conexión en [host] (solo direcciones de este teléfono).
     * Un puerto cerrado responde al instante, así que el recorrido completo tarda poco.
     */
    fun scanOpenPorts(host: String, budgetMs: Long): List<Int> {
        val open = CopyOnWriteArrayList<Int>()
        val next = AtomicInteger(MIN_PORT)
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        val pool = Executors.newFixedThreadPool(SCAN_THREADS)
        repeat(SCAN_THREADS) {
            pool.execute {
                try {
                    while (SystemClock.elapsedRealtime() < deadline) {
                        val port = next.getAndIncrement()
                        if (port > MAX_PORT) break
                        try {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(host, port), SCAN_CONNECT_MS)
                                open.add(port)
                            }
                        } catch (e: Throwable) {
                            // puerto cerrado: lo normal
                        }
                    }
                } catch (e: Throwable) {
                    // nada
                }
            }
        }
        pool.shutdown()
        runCatching { pool.awaitTermination(budgetMs + 1_000, TimeUnit.MILLISECONDS) }
        return open.sorted()
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<NsdServiceInfo?>(null)
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo?, code: Int) {
                    latch.countDown()
                }

                override fun onServiceResolved(i: NsdServiceInfo) {
                    result.set(i)
                    latch.countDown()
                }
            })
            latch.await(RESOLVE_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Throwable) {
            // sin resultado
        }
        return result.get()
    }

    private fun isLocal(host: InetAddress?): Boolean {
        if (host == null) return false
        if (host.isLoopbackAddress) return true
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching false
            Collections.list(interfaces).any { nif -> Collections.list(nif.inetAddresses).any { it == host } }
        }.getOrDefault(false)
    }

    companion object {
        const val TYPE_PAIRING = "_adb-tls-pairing._tcp"
        const val TYPE_CONNECT = "_adb-tls-connect._tcp"
        const val MIN_PORT = 30_000
        const val MAX_PORT = 65_535
        private const val RESOLVE_TIMEOUT_S = 2L
        private const val SCAN_THREADS = 48
        private const val SCAN_CONNECT_MS = 120
    }
}
