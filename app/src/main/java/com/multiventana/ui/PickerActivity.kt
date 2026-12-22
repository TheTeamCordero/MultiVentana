package com.multiventana.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.multiventana.di.App
import com.multiventana.ui.kit.OpenDialogs

/** Actividad transparente que enseña el selector de apps encima de cualquier app (la abre el círculo flotante). */
class PickerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = if (intent.getStringExtra(EXTRA_MODE) == MODE_FAVORITES) {
            AppPickerSheet.Mode.FAVORITES
        } else {
            AppPickerSheet.Mode.LAUNCH
        }
        AppPickerSheet(this, (application as App).container, mode) { finish() }.show()
    }

    override fun onDestroy() {
        OpenDialogs.dismissAll()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val MODE_FAVORITES = "favorites"

        fun open(ctx: Context, favorites: Boolean) {
            ctx.startActivity(
                Intent(ctx, PickerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_MODE, if (favorites) MODE_FAVORITES else "launch"),
            )
        }
    }
}
