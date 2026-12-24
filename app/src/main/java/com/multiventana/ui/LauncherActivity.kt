package com.multiventana.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.TextView
import com.multiventana.di.App
import com.multiventana.domain.model.AppInfo
import com.multiventana.service.FloatingToolbarService
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp

private fun Context.setLauncher(on: Boolean) = packageManager.setComponentEnabledSetting(
    ComponentName(this, LauncherActivity::class.java),
    if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
    PackageManager.DONT_KILL_APP,
)

/** Activa el modo y abre los ajustes para que el usuario elija MultiVentana como inicio. */
fun enableLauncher(a: Activity) {
    a.setLauncher(true)
    a.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
}

/** Pantalla de inicio sencilla: todas las apps y la barra flotante encima. */
class LauncherActivity : Activity() {
    private var apps: List<AppInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = (application as App).container
        val grid = GridView(this).apply { numColumns = 4; verticalSpacing = dp(16) }
        val adapter = object : BaseAdapter() {
            override fun getCount() = apps.size
            override fun getItem(i: Int) = apps[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val cell = old as? Cell ?: Cell(this@LauncherActivity)
                cell.name.text = apps[i].label
                c.iconLoader.load(apps[i], cell.icon)
                return cell
            }
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, i, _ ->
            packageManager.getLaunchIntentForPackage(apps[i].packageName)?.let { startActivity(it) }
        }
        val col = column().apply { setPadding(dp(8), dp(40), dp(8), dp(12)) }
        col.add(grid, -1, 0, 1f)
        col.add(button("Salir del modo launcher", false) {
            setLauncher(false)
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            finish()
        })
        setContentView(col)
        c.runner.run({ c.apps.launchableApps() }) { r ->
            apps = r.getOrDefault(emptyList())
            adapter.notifyDataSetChanged()
        }
    }

    override fun onResume() {
        super.onResume()
        if (Settings.canDrawOverlays(this)) FloatingToolbarService.start(this)
    }

    @Deprecated("La pantalla de inicio no se cierra con Atrás")
    override fun onBackPressed() = Unit

    private class Cell(ctx: Context) : android.widget.LinearLayout(ctx) {
        val icon = android.widget.ImageView(ctx)
        val name = TextView(ctx)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            addView(icon, LayoutParams(dp(52), dp(52)))
            name.setTextColor(Palette.TEXT)
            name.textSize = 12f
            name.maxLines = 1
            name.gravity = Gravity.CENTER
            addView(name)
        }
    }
}
