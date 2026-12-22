package com.multiventana.data.android

import android.content.Context
import com.multiventana.domain.model.SystemFlag
import com.multiventana.domain.port.RollbackStore

/** Guarda los valores originales de los ajustes del sistema (null = no estaba definido). */
class PrefsRollbackStore(ctx: Context) : RollbackStore {
    private val prefs = ctx.getSharedPreferences("rollback", Context.MODE_PRIVATE)

    override fun hasSnapshot(): Boolean = prefs.getBoolean(KEY_HAS, false)

    override fun save(values: Map<SystemFlag, String?>) {
        val edit = prefs.edit()
        values.forEach { (flag, raw) -> edit.putString(flag.key, raw ?: UNSET) }
        edit.putBoolean(KEY_HAS, true).apply()
    }

    override fun load(): Map<SystemFlag, String?> =
        SystemFlag.values().associateWith { flag ->
            prefs.getString(flag.key, UNSET)?.takeIf { it != UNSET }
        }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_HAS = "has_snapshot"
        const val UNSET = "<sin definir>"
    }
}
