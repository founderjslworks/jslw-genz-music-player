/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.jslw.genz.R
import com.jslw.genz.data.Library
import com.jslw.genz.ui.JslwProtect
import com.jslw.media.format.android.JslwAndroid

/**
 * Protects many songs as .jslw in the background, one after another, with a progress notification – the phone keeps
 * working while you use it or lock the screen. Originals are never removed here; songs already protected are skipped.
 */
class ProtectService : Service() {
    companion object {
        private const val CHANNEL = "jslw_protect"
        private const val ID = 7303
        private const val STOP = "com.jslw.genz.PROTECT_STOP"
        @Volatile var running = false; private set
        @Volatile private var cancel = false

        fun start(ctx: Context, ids: LongArray) {
            val i = Intent(ctx, ProtectService::class.java).putExtra("ids", ids)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }

    private lateinit var nm: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Protecting songs", NotificationManager.IMPORTANCE_LOW))
        if (intent?.action == STOP) { cancel = true; return START_NOT_STICKY }
        val first = note("Getting ready…", 0, 0, true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, first)
        if (running) return START_NOT_STICKY
        val ids = intent?.getLongArrayExtra("ids") ?: run { stopSelf(); return START_NOT_STICKY }
        running = true; cancel = false
        Thread { work(ids) }.start()
        return START_NOT_STICKY
    }

    private fun work(ids: LongArray) {
        val wl = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "genz:protect")
        wl.acquire(6 * 60 * 60 * 1000L)
        var done = 0; var failed = 0; var skipped = 0
        try {
            val key = JslwAndroid.writerHandle(this)
            for ((i, id) in ids.withIndex()) {
                if (cancel) break
                val s = Library.song(id)
                if (s == null || s.isJslw || JslwProtect.isProtected(s)) { skipped++; continue }
                nm.notify(ID, note("${i + 1} of ${ids.size} · ${s.title}", i, ids.size, false))
                try { JslwProtect.protectOne(this, s, key); done++ } catch (_: Exception) { failed++ }
            }
        } catch (_: Exception) { failed = ids.size - done - skipped }
        finally {
            running = false
            try { wl.release() } catch (_: Exception) {}
            Library.load(this)
            stopForeground(true)
            nm.notify(ID + 1, NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_lock)
                .setContentTitle(if (cancel) "Protecting stopped" else "Songs protected as .jslw")
                .setContentText("$done protected" + (if (failed > 0) " · $failed couldn't be" else "") + " · originals kept")
                .setAutoCancel(true).build())
            stopSelf()
        }
    }

    private fun note(text: String, at: Int, of: Int, indeterminate: Boolean): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, ProtectService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_lock)
            .setContentTitle("Protecting songs as .jslw").setContentText(text).setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(of, at, indeterminate).addAction(0, "Stop", stop).build()
    }
}
