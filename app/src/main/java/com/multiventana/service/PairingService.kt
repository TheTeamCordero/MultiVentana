package com.multiventana.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import com.multiventana.R
import com.multiventana.di.App
import com.multiventana.domain.port.AccessState
import java.util.concurrent.Executors

/**
 * Mientras el usuario tiene abierta la pantalla "Vincular con código" de los ajustes del sistema,
 * esta notificación permite escribir el código sin salir de ella (si no, el diálogo se cierra).
 */
class PairingService : Service() {
    private lateinit var nm: NotificationManager
    private val worker = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.pair_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val n = waiting()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString()?.trim()
                if (code.isNullOrEmpty()) nm.notify(NOTIF_ID, waiting()) else pairNow(code)
            }
            ACTION_STOP -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun pairNow(code: String) {
        nm.notify(NOTIF_ID, plain(getString(R.string.pair_working)))
        worker.execute {
            try {
                val container = (application as App).container
                val result = container.pairing.pair(code)
                val detail = container.access.lastError() ?: result.exceptionOrNull()?.message ?: "?"
                val text = when {
                    result.isFailure -> getString(R.string.pair_fail_fmt, detail)
                    container.access.state() == AccessState.READY -> getString(R.string.pair_ok)
                    else -> getString(R.string.pair_ok_idle, detail)
                }
                nm.notify(NOTIF_ID, plain(text))
            } catch (t: Throwable) {
                nm.notify(NOTIF_ID, plain(getString(R.string.pair_fail_fmt, t.message ?: t.javaClass.simpleName)))
            } finally {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
    }

    private fun builder(): Notification.Builder =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_apps)
            .setContentTitle(getString(R.string.pair_title))

    private fun plain(text: String): Notification = builder().setContentText(text).setAutoCancel(true).build()

    private fun waiting(): Notification {
        val remote = RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.pair_hint)).build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getService(this, 1, Intent(this, PairingService::class.java).setAction(ACTION_CODE), flags)
        val action = Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_add), getString(R.string.pair_action), pi)
            .addRemoteInput(remote)
            .build()
        return builder().setContentText(getString(R.string.pair_text)).addAction(action).setOngoing(true).build()
    }

    companion object {
        private const val CHANNEL = "pairing"
        private const val NOTIF_ID = 43
        private const val KEY_CODE = "code"
        private const val ACTION_CODE = "com.multiventana.PAIR_CODE"
        private const val ACTION_STOP = "com.multiventana.PAIR_STOP"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, PairingService::class.java))
        }
    }
}
