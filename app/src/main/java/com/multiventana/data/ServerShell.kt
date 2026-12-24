package com.multiventana.data

import android.content.Context
import com.multiventana.data.adb.AdbBackend
import com.multiventana.domain.port.AccessState
import com.multiventana.domain.port.PrivilegedAccess
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import com.multiventana.server.ShellServer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Usa el servidor propio si está vivo; ADB solo sirve para arrancarlo. */
class ServerShell(private val ctx: Context, private val adb: AdbBackend) : ShellExecutor, PrivilegedAccess {
    private val prefs = ctx.getSharedPreferences("server", Context.MODE_PRIVATE)
    private val token: String
    private val port: Int

    init {
        val apk = ctx.applicationInfo.sourceDir // cambia en cada instalación
        if (prefs.getString("apk", null) != apk) {
            prefs.edit()
                .putString("apk", apk)
                .putString("token", UUID.randomUUID().toString())
                .putInt("port", (20_000..60_000).random())
                .apply()
        }
        token = prefs.getString("token", "").orEmpty()
        port = prefs.getInt("port", 45_321)
    }

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var alive = false

    init {
        thread { ping() }
    }

    private fun setAlive(value: Boolean) {
        if (alive == value) return
        alive = value
        listeners.forEach { it() }
    }

    private fun ping(): Boolean {
        val ok = ShellServer.request(port, token, "")?.first == 0
        setAlive(ok)
        return ok
    }

    @Synchronized
    private fun startServer(): Boolean {
        if (ping()) return true
        val apk = ctx.applicationInfo.sourceDir
        val started = adb.exec(
            "CLASSPATH='$apk' setsid nohup app_process /system/bin " +
                "${ShellServer::class.java.name} $token $port >/dev/null 2>&1 &",
        )
        if (!started.ok) return false // sin ADB no tiene sentido esperar
        repeat(20) {
            if (ping()) return true
            Thread.sleep(150)
        }
        return false
    }

    override fun exec(command: String): ShellResult {
        var reply = ShellServer.request(port, token, command)
        if (reply == null) {
            setAlive(false)
            // Sin servidor: se intenta arrancar; si no se puede, el comando va por ADB como antes.
            if (!startServer()) return adb.exec(command)
            reply = ShellServer.request(port, token, command) ?: return adb.exec(command)
        }
        setAlive(true)
        val (code, out) = reply
        return ShellResult(code, if (code == 0) out else "", if (code == 0) "" else out)
    }

    override fun state(): AccessState = if (alive) AccessState.READY else adb.state()

    override fun connect(): Result<Unit> {
        if (ping()) return Result.success(Unit)
        return adb.connect().onSuccess { startServer() }
    }

    override fun lastError(): String? = if (alive) null else adb.lastError()

    override fun observe(onChange: () -> Unit): () -> Unit {
        listeners += onChange
        val stop = adb.observe(onChange)
        return { listeners -= onChange; stop() }
    }
}
