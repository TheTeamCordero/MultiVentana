package com.multiventana.data.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Localiza por mDNS el puerto (cambiante) que el sistema abre para la depuración inalámbrica
 * de ESTE teléfono, tanto para vincular como para conectar.
 *
 * Importante: ninguna tarea de fondo puede lanzar excepciones sin capturar (tumbaría la app).
 */
class AdbPortFinder(private val ctx: Context) {

    /** [host] solo es fiable (y solo se usa) si [local] es true: el servicio es de ESTE teléfono. */
    data class Endpoint(val host: String?, val port: Int, val local: Boolean)

    fun find(serviceType: String, timeoutMs: Long): Endpoint? {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return null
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
                        } catch (_: Throwable) {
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
        // Preferimos el servicio de este equipo; si no se pudo comprobar, el primero que respondió.
        return local.get() ?: any.get()
    }

    /** Respaldo sin mDNS: el sistema publica el puerto TLS de la depuración inalámbrica en una propiedad. */
    fun tlsPortFromProperty(): Int? = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", "service.adb.tls.port"))
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        runCatching { p.destroy() }
        out.toIntOrNull()?.takeIf { it in 1..65535 }
    }.getOrNull()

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
        private const val RESOLVE_TIMEOUT_S = 2L
    }
}
