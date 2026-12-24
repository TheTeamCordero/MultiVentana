package com.multiventana.data.adb

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.multiventana.domain.port.AccessState
import com.multiventana.domain.port.DevicePairing
import com.multiventana.domain.port.PrivilegedAccess
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Fallo de ADB con un mensaje que se puede enseñar al usuario. */
class AdbFailure(message: String, val fatal: Boolean = false) : Exception(message)

/**
 * Cliente ADB integrado: se vincula con la depuración inalámbrica de este mismo teléfono
 * y ejecuta comandos con permisos de shell. No necesita Shizuku ni root.
 */
class AdbBackend(private val ctx: Context) : ShellExecutor, PrivilegedAccess, DevicePairing {

    private val prefs = ctx.getSharedPreferences("adb", Context.MODE_PRIVATE)
    private val finder = AdbPortFinder(ctx)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val sessionLock = Any()
    private val connectLock = Any()
    private val execLock = Any()
    private val ioPool = Executors.newCachedThreadPool { r -> Thread(r, "adb-io").apply { isDaemon = true } }

    @Volatile
    private var session: Session? = null

    @Volatile
    private var lastErr: String? = null

    @Volatile
    private var lastFailAt = 0L

    private var paired: Boolean
        get() = prefs.getBoolean(KEY_PAIRED, false)
        set(v) = prefs.edit().putBoolean(KEY_PAIRED, v).apply()

    override fun state(): AccessState = when {
        session?.isConnected == true -> AccessState.READY
        paired -> AccessState.NOT_RUNNING
        else -> AccessState.NEEDS_PERMISSION
    }

    override fun lastError(): String? = lastErr

    override fun observe(onChange: () -> Unit): () -> Unit {
        listeners += onChange
        return { listeners -= onChange }
    }

    // ── Vinculación ──────────────────────────────────────────────────────

    /**
     * Vincula con el código. Si la vinculación funciona se considera éxito aunque la conexión
     * posterior falle (el teléfono ya queda vinculado): el motivo queda en [lastError].
     */
    override fun pair(code: String): Result<Unit> {
        val result = runCatching {
            val (digits, manualPort) = PairingCode.parse(code)
            val endpoint = manualPort?.let { AdbPortFinder.Endpoint(null, it, true) }
                ?: finder.find(AdbPortFinder.TYPE_PAIRING, PAIR_SCAN_MS)
                ?: throw AdbFailure("No encuentro el puerto de vinculación. Deja abierta la pantalla «Vincular con código» y reinténtalo.")
            pairOn(endpoint, digits)
            paired = true
        }
        lastErr = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        notifyChange()
        if (result.isSuccess) {
            runCatching { Thread.sleep(POST_PAIR_MS) }
            connect()
        }
        return result
    }

    private fun pairOn(ep: AdbPortFinder.Endpoint, code: String) {
        var last: Throwable? = null
        for (host in hostsFor(ep)) {
            try {
                session().pair(host, ep.port, code)
                return
            } catch (e: Throwable) {
                last = e
                resetSession()
            }
        }
        throw AdbFailure("Vinculación rechazada (${describe(last)}). Revisa el código y que la pantalla del código siga abierta.")
    }

    // ── Conexión ─────────────────────────────────────────────────────────

    override fun connect(): Result<Unit> = connectWith(null, true)

    override fun connectToPort(port: Int): Result<Unit> = connectWith(port, false)

    private fun connectWith(manualPort: Int?, fullScan: Boolean): Result<Unit> = synchronized(connectLock) {
        val result = runCatching {
            if (session?.isConnected != true) connectNow(manualPort, fullScan)
        }
        lastErr = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        lastFailAt = if (result.isFailure) SystemClock.elapsedRealtime() else 0L
        notifyChange()
        result
    }

    /**
     * Prueba, de la vía más rápida a la más lenta: puerto escrito a mano, último puerto que funcionó,
     * mDNS, propiedad del sistema, puertos en escucha y escaneo local.
     */
    private fun connectNow(manualPort: Int?, fullScan: Boolean) {
        val tried = HashSet<Int>()
        var last: Throwable? = null

        fun attempt(port: Int, hosts: List<String>, timeoutS: Long): Boolean {
            if (!tried.add(port)) return false
            for (host in hosts) {
                try {
                    val s = session()
                    connectWithTimeout(s, host, port, timeoutS)
                    if (s.isConnected) {
                        prefs.edit().putInt(KEY_LAST_PORT, port).apply()
                        return true
                    }
                    last = AdbFailure("sin respuesta de $host:$port")
                } catch (e: Throwable) {
                    last = e
                }
                resetSession()
            }
            return false
        }

        val wifiHosts = finder.localIPv4()
        val localHosts = listOf(LOOPBACK) + wifiHosts

        if (manualPort != null) {
            if (attempt(manualPort, localHosts, CONNECT_TIMEOUT_S)) return
            throw AdbFailure("El puerto $manualPort no respondió (${describe(last)}). Comprueba que sea el que aparece en «Dirección IP y puerto».")
        }

        val saved = prefs.getInt(KEY_LAST_PORT, 0)
        if (saved > 0 && attempt(saved, listOf(LOOPBACK), QUICK_TIMEOUT_S)) return

        val found = finder.find(AdbPortFinder.TYPE_CONNECT, MDNS_SCAN_MS)
        if (found != null && attempt(found.port, hostsFor(found), CONNECT_TIMEOUT_S)) return

        val hinted = listOfNotNull(finder.tlsPortFromProperty()) + finder.listeningPorts()
        for (port in hinted) if (attempt(port, localHosts, CONNECT_TIMEOUT_S)) return

        if (!fullScan) throw AdbFailure("Sin conexión. Toca «Conectar» (${describe(last)}).")

        val onLoopback = finder.scanOpenPorts(LOOPBACK, SCAN_BUDGET_MS).filter { it !in tried }
        for (port in onLoopback.take(MAX_SCAN_CANDIDATES)) if (attempt(port, listOf(LOOPBACK), SCAN_ATTEMPT_S)) return

        val wifi = wifiHosts.firstOrNull()
        if (wifi != null) {
            val onWifi = finder.scanOpenPorts(wifi, SCAN_BUDGET_MS).filter { it !in tried }
            for (port in onWifi.take(MAX_SCAN_CANDIDATES)) if (attempt(port, listOf(wifi), SCAN_ATTEMPT_S)) return
        }

        throw AdbFailure("No pude encontrar la depuración inalámbrica (${describe(last)}). Activa el Wi-Fi y «Depuración inalámbrica».")
    }

    /** La conexión TLS puede quedarse colgada para siempre: se limita el tiempo. */
    private fun connectWithTimeout(s: Session, host: String, port: Int, timeoutS: Long) {
        val future = ioPool.submit(Callable { s.connect(host, port); Unit })
        try {
            future.get(timeoutS, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            runCatching { s.disconnect() }
            throw AdbFailure("tiempo agotado en $host:$port")
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    // ── Shell ────────────────────────────────────────────────────────────

    override fun exec(command: String): ShellResult {
        if (state() == AccessState.NEEDS_PERMISSION) return ShellResult.noAccess()
        // Un solo comando a la vez: varios canales simultáneos sobre la misma conexión se pisan.
        synchronized(execLock) {
            var failure: Throwable? = null
            val readOnly = (command.startsWith("dumpsys ") && "WMShell" !in command) || command.startsWith("settings get ")
            repeat(if (readOnly) EXEC_ATTEMPTS else 1) {
                if (session?.isConnected != true) {
                    // Sin conexión no se insiste en cada comando: se espera un poco entre intentos.
                    val recentlyFailed = lastFailAt != 0L && SystemClock.elapsedRealtime() - lastFailAt < RETRY_BACKOFF_MS
                    if (recentlyFailed || connectWith(null, false).isFailure) return ShellResult.noAccess()
                }
                try {
                    val r = runShell(command)
                    if (r != null) return r
                    // El canal se cerró sin entregar nada: se reintenta por la MISMA conexión.
                    failure = AdbFailure("el canal se cerró sin respuesta")
                } catch (e: Throwable) {
                    failure = e
                    // Solo se descarta la conexión si de verdad está rota o colgada.
                    if ((e is AdbFailure && e.fatal) || session?.isConnected != true) resetSession()
                    notifyChange()
                }
            }
            val reason = "El comando falló: ${describe(failure)}"
            lastErr = reason
            return ShellResult(-1, "", reason)
        }
    }

    /** Devuelve null si el canal se cerró sin entregar ni la marca de fin (para poder reintentar). */
    private fun runShell(command: String): ShellResult? {
        val s = session()
        val future = ioPool.submit(
            Callable {
                // El protocolo "shell:" no devuelve código de salida: lo añadimos nosotros al final.
                val stream = s.openStream("shell:($command) 2>&1; echo $RC_MARK\$?")
                try {
                    readAll(stream.openInputStream())
                } finally {
                    runCatching { stream.close() }
                }
            },
        )
        val raw = try {
            future.get(EXEC_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw AdbFailure("tiempo agotado ejecutando el comando", fatal = true)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
        if (raw.isEmpty() || !raw.contains(RC_MARK)) return null
        return parse(raw)
    }

    /**
     * Lee el flujo hasta el final. libadb avisa del final con una IOException("Stream closed"):
     * es normal si ya llegaron datos, y no significa que la conexión se haya roto.
     */
    private fun readAll(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
        } catch (e: IOException) {
            if (out.size() == 0) throw e
        } finally {
            runCatching { input.close() }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun parse(raw: String): ShellResult {
        val idx = raw.lastIndexOf(RC_MARK)
        if (idx < 0) return ShellResult(-1, raw, raw)
        val code = raw.substring(idx + RC_MARK.length).trim().toIntOrNull() ?: -1
        val out = raw.substring(0, idx)
        return ShellResult(code, out, if (code == 0) "" else out)
    }

    // ── Utilidades ───────────────────────────────────────────────────────

    /** Solo se usan direcciones de ESTE teléfono: nunca la de otro equipo de la red. */
    private fun hostsFor(ep: AdbPortFinder.Endpoint): List<String> {
        val wifi = ep.host?.takeIf { ep.local && '.' in it && ':' !in it }
        return listOfNotNull(LOOPBACK, wifi).distinct()
    }

    private fun describe(e: Throwable?): String {
        val name = e?.javaClass?.simpleName ?: "error"
        val msg = e?.message?.takeIf { it.isNotBlank() }
        return (if (msg != null) "$name: $msg" else name).take(140)
    }

    private fun session(): Session = synchronized(sessionLock) {
        session ?: Session(AdbKeyStore(ctx).load()).also { session = it }
    }

    private fun resetSession() {
        synchronized(sessionLock) {
            runCatching { session?.disconnect() }
            session = null
        }
    }

    @Volatile
    private var notified: AccessState? = null

    /** Solo avisa si el estado cambió: avisar siempre creaba un bucle de refresco y comandos. */
    private fun notifyChange() {
        val now = state()
        if (now == notified) return
        notified = now
        listeners.forEach { it() }
    }

    /** Gestor de conexión de libadb con nuestras claves. */
    private class Session(keys: Pair<PrivateKey, Certificate>) : AbsAdbConnectionManager() {
        private val key = keys.first
        private val cert = keys.second

        init {
            setApi(Build.VERSION.SDK_INT)
        }

        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "MultiVentana"
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val KEY_PAIRED = "paired"
        const val KEY_LAST_PORT = "last_port"
        const val RC_MARK = "__MV_RC="
        const val PAIR_SCAN_MS = 8_000L
        const val MDNS_SCAN_MS = 8_000L
        const val CONNECT_TIMEOUT_S = 8L
        const val QUICK_TIMEOUT_S = 4L
        const val SCAN_ATTEMPT_S = 5L
        const val SCAN_BUDGET_MS = 5_000L
        const val MAX_SCAN_CANDIDATES = 5
        const val EXEC_TIMEOUT_S = 20L
        const val EXEC_ATTEMPTS = 3
        const val RETRY_BACKOFF_MS = 20_000L
        const val POST_PAIR_MS = 800L
    }
}
