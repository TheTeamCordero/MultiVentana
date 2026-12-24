package com.multiventana.data.android

import android.content.Context
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.Workspace
import com.multiventana.domain.port.FavoritesRepository
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WorkspaceRepository
import org.json.JSONArray
import org.json.JSONObject

class SharedPrefsUserPrefs(ctx: Context) : UserPrefs {
    private val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    override var popupScale: Float
        get() = sp.getFloat("popup_scale", 0.62f)
        set(v) = sp.edit().putFloat("popup_scale", v).apply()

    override var gapDp: Int
        get() = sp.getInt("gap_dp", 6)
        set(v) = sp.edit().putInt("gap_dp", v).apply()

    override var showBubble: Boolean
        get() = sp.getBoolean("show_bubble", true)
        set(v) = sp.edit().putBoolean("show_bubble", v).apply()
}

/** Apps favoritas del panel flotante (se eligen una sola vez). */
class PrefsFavoritesRepository(ctx: Context) : FavoritesRepository {
    private val sp = ctx.getSharedPreferences("favorites", Context.MODE_PRIVATE)

    override fun all(): List<AppInfo> = runCatching {
        val arr = JSONArray(sp.getString("list", "[]"))
        List(arr.length()) {
            val o = arr.getJSONObject(it)
            AppInfo(o.getString("l"), o.getString("p"), o.getString("c"))
        }
    }.getOrDefault(emptyList())

    override fun save(apps: List<AppInfo>) {
        val arr = JSONArray()
        apps.forEach { arr.put(JSONObject().put("l", it.label).put("p", it.packageName).put("c", it.component)) }
        sp.edit().putString("list", arr.toString()).apply()
    }
}

/** Espacios de trabajo guardados como un único JSON en SharedPreferences (sin base de datos). */
class PrefsWorkspaceRepository(ctx: Context) : WorkspaceRepository {
    private val sp = ctx.getSharedPreferences("workspaces", Context.MODE_PRIVATE)

    override fun all(): List<Workspace> = runCatching {
        val arr = JSONArray(sp.getString(KEY, "[]"))
        List(arr.length()) { decode(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    override fun save(workspace: Workspace) = write(all().filter { it.id != workspace.id } + workspace)

    override fun delete(id: String) = write(all().filter { it.id != id })

    private fun write(list: List<Workspace>) {
        val arr = JSONArray()
        list.forEach { arr.put(encode(it)) }
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    private fun encode(w: Workspace) = JSONObject()
        .put("id", w.id)
        .put("name", w.name)
        .put("type", w.spec.type.name)
        .put("orientation", w.spec.orientation.name)
        .put("ratio", w.spec.ratio.toDouble())
        .put("scale", w.spec.popupScale.toDouble())
        .put("apps", JSONArray().also { arr ->
            w.apps.forEach { arr.put(JSONObject().put("l", it.label).put("p", it.packageName).put("c", it.component)) }
        })

    private fun decode(o: JSONObject): Workspace {
        val apps = o.getJSONArray("apps")
        return Workspace(
            id = o.getString("id"),
            name = o.getString("name"),
            spec = LayoutSpec(
                type = LayoutType.valueOf(o.getString("type")),
                orientation = SplitOrientation.valueOf(o.getString("orientation")),
                ratio = o.getDouble("ratio").toFloat(),
                popupScale = o.getDouble("scale").toFloat(),
            ),
            apps = List(apps.length()) {
                val a = apps.getJSONObject(it)
                AppInfo(a.getString("l"), a.getString("p"), a.getString("c"))
            },
        )
    }

    private companion object {
        const val KEY = "list"
    }
}
