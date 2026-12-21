package com.multiventana.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.multiventana.R
import com.multiventana.di.App
import com.multiventana.di.AppContainer
import com.multiventana.ui.kit.OpenDialogs
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.icon
import com.multiventana.ui.kit.label

/** Única Activity: tres pantallas intercambiables y una barra inferior propia (sin Fragments ni AndroidX). */
class MainActivity : Activity() {
    private lateinit var container: AppContainer
    private lateinit var screens: List<Screen>
    private lateinit var content: FrameLayout
    private val tabs = ArrayList<Tab>()
    private var current = -1
    private var unobserve: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = (application as App).container
        screens = listOf(HomeScreen(this, container), SpacesScreen(this, container), SettingsScreen(this, container))
        setContentView(build())
        select(0)
        askPermissions()
    }

    override fun onStart() {
        super.onStart()
        unobserve = container.access.observe { runOnUiThread { refreshCurrent() } }
    }

    override fun onDestroy() {
        OpenDialogs.dismissAll()
        super.onDestroy()
    }

    override fun onStop() {
        unobserve?.invoke()
        unobserve = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshCurrent()
    }

    private fun refreshCurrent() {
        if (current >= 0) screens[current].onShow()
        SetupDialog.current?.refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshCurrent()
    }

    private fun build(): View {
        val root = column().apply { setBackgroundColor(Palette.BG) }
        content = FrameLayout(this)
        root.add(content, height = 0, weight = 1f)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val items = listOf(
            R.drawable.ic_home to R.string.nav_home,
            R.drawable.ic_apps to R.string.nav_spaces,
            R.drawable.ic_tune to R.string.nav_settings,
        )
        items.forEachIndexed { i, (iconRes, title) ->
            val tab = Tab(iconRes, title) { select(i) }
            tabs += tab
            bar.add(tab.view, 0, WRAP_CONTENT, 1f)
        }
        root.add(bar)
        return root
    }

    private fun select(index: Int) {
        if (index == current) return
        current = index
        content.removeAllViews()
        content.addView(screens[index].root)
        tabs.forEachIndexed { i, t -> t.setActive(i == index) }
        screens[index].onShow()
    }

    /** Pide de una vez los permisos de ejecución que la app necesita (cada uno solo si hace falta). */
    private fun askPermissions() {
        val missing = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        // Solo existe en Xiaomi/HyperOS/MIUI; en otros teléfonos se ignora.
        val knownHere = runCatching { packageManager.getPermissionInfo(GET_INSTALLED_APPS, 0) }.isSuccess
        if (knownHere && checkSelfPermission(GET_INSTALLED_APPS) != PackageManager.PERMISSION_GRANTED) {
            missing += GET_INSTALLED_APPS
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private inner class Tab(iconRes: Int, titleRes: Int, onClick: () -> Unit) {
        private val img: ImageView = icon(iconRes, Palette.DIM)
        private val text: TextView = label(getString(titleRes), 11f, Palette.DIM, true).apply { gravity = Gravity.CENTER }
        val view = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            add(img, dp(24), dp(24))
            add(text, t = 2)
            setOnClickListener { onClick() }
            setBackgroundColor(Color.TRANSPARENT)
        }

        fun setActive(on: Boolean) {
            val color = if (on) Palette.ACCENT else Palette.DIM
            img.imageTintList = android.content.res.ColorStateList.valueOf(color)
            text.setTextColor(color)
        }
    }

    private companion object {
        const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"
        const val REQUEST_PERMISSIONS = 1
    }
}
