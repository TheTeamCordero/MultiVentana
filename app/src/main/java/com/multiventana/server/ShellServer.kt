package com.multiventana.server

import com.multiventana.domain.security.CommandPolicy
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Proceso que corre como usuario «shell» (lo arranca ADB una vez, igual que Shizuku) y queda vivo
 * aunque ADB se desconecte. Solo escucha en el propio teléfono, exige una clave secreta y aplica
 * la misma lista de comandos permitidos que la app.
 */
object ShellServer {
    @JvmStatic
    fun main(args: Array<String>) {
        val token = args[0].toByteArray()
        val server = try {
            ServerSocket(args[1].toInt(), 8, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            exitProcess(1) // ya hay uno en marcha
        }
        while (true) {
            val client = server.accept()
            thread { runCatching { serve(client, token) } }
        }
    }

    private fun serve(socket: Socket, token: ByteArray) = socket.use {
        it.soTimeout = 5_000
        val input = DataInputStream(it.getInputStream())
        if (!MessageDigest.isEqual(input.readUTF().toByteArray(), token)) return@use
        val command = input.readUTF()
        val (code, out) = run(command)
        DataOutputStream(it.getOutputStream()).apply {
            writeInt(code)
            writeInt(out.size)
            write(out)
            flush()
        }
    }

    private fun run(command: String): Pair<Int, ByteArray> {
        if (command.isEmpty()) return 0 to ByteArray(0) // «ping»
        if (!CommandPolicy.isAllowed(command)) return 126 to "comando no permitido".toByteArray()
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        // Si un comando se cuelga, se mata para no bloquear a los siguientes.
        val watchdog = thread(isDaemon = true) {
            runCatching { if (!process.waitFor(15, TimeUnit.SECONDS)) process.destroy() }
        }
        val out = process.inputStream.readBytes()
        val code = process.waitFor()
        watchdog.interrupt()
        return code to out
    }

    /** Devuelve null solo si no hay servidor (el comando NO se envió); así nunca se repite. */
    fun request(port: Int, token: String, command: String): Pair<Int, String>? {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress("127.0.0.1", port), 500)
        } catch (e: Exception) {
            socket.close()
            return null
        }
        return socket.use {
            it.soTimeout = 20_000
            runCatching {
                DataOutputStream(it.getOutputStream()).apply { writeUTF(token); writeUTF(command); flush() }
                val input = DataInputStream(it.getInputStream())
                val code = input.readInt()
                val bytes = ByteArray(input.readInt())
                input.readFully(bytes)
                code to String(bytes)
            }.getOrElse { e -> -1 to "el servidor no respondió: ${e.message}" }
        }
    }
}
