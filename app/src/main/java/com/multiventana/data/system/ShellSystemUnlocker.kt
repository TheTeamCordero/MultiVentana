package com.multiventana.data.system

import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.SystemFlag
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import com.multiventana.domain.port.SystemUnlocker

/** Activa/desactiva las opciones ocultas del fabricante escribiendo en Settings.Global. */
class ShellSystemUnlocker(private val shell: ShellExecutor) : SystemUnlocker {

    override fun read(flag: SystemFlag): Boolean =
        shell.exec("settings get global ${flag.key}").takeIf { it.ok }?.out?.trim() == "1"

    override fun write(flag: SystemFlag, enabled: Boolean): Result<Unit> = runCatching {
        val value = if (enabled) 1 else 0
        val r = shell.exec("settings put global ${flag.key} $value")
        if (!r.ok) {
            throw if (r.exitCode == ShellResult.NO_ACCESS) AppError.NoAccess
            else AppError.Shell(r.err.ifBlank { r.out }.trim())
        }
    }

    override fun readRaw(flag: SystemFlag): Result<String?> = runCatching {
        val r = shell.exec("settings get global ${flag.key}")
        if (!r.ok) {
            throw if (r.exitCode == ShellResult.NO_ACCESS) AppError.NoAccess
            else AppError.Shell(r.err.ifBlank { r.out }.trim())
        }
        r.out.trim().takeIf { it.isNotEmpty() && it != "null" }
    }

    override fun restore(flag: SystemFlag, raw: String?): Result<Unit> = runCatching {
        val command = if (raw == null) {
            "settings delete global ${flag.key}"
        } else {
            "settings put global ${flag.key} ${if (raw == "1") 1 else 0}"
        }
        val r = shell.exec(command)
        if (!r.ok) {
            throw if (r.exitCode == ShellResult.NO_ACCESS) AppError.NoAccess
            else AppError.Shell(r.err.ifBlank { r.out }.trim())
        }
    }
}
