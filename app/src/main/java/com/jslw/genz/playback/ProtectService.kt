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
import com.jslw.genz.data.Prefs
import com.jslw.genz.model.Song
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

        /** Carries on with songs left from a run the phone stopped. Quietly does nothing if it can't start now. */
        fun resume(ctx: Context) {
            if (running) return
            val q = Prefs.protectQueue
            val ids = Library.songs.filter { it.path in q && !it.isProtectedJslw && !JslwProtect.isProtected(it) }.map { it.id }
            if (ids.isEmpty()) { Prefs.protectQueue = emptySet(); return }
            try { start(ctx, ids.toLongArray()) } catch (_: Exception) {}
        }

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
        if (running) return START_STICKY
        // restarted by the phone after it stopped the work: carry on with what's left
        val ids = intent?.getLongArrayExtra("ids") ?: Library.songs.filter { it.path in Prefs.protectQueue }.map { it.id }.toLongArray()
        if (ids.isEmpty()) { stopForeground(true); stopSelf(); return START_NOT_STICKY }
        running = true; cancel = false
        Thread { work(ids) }.start()
        return START_STICKY
    }

    private fun work(ids: LongArray) {
        val wl = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "genz:protect")
        wl.acquire(6 * 60 * 60 * 1000L)
        var done = 0; var failed = 0
        // the songs are picked once at the start, so a library refresh during the run can't drop any
        val songs = ids.toList().mapNotNull { Library.song(it) }.filter { !it.isProtectedJslw && !JslwProtect.isProtected(it) }
        Prefs.protectQueue = Prefs.protectQueue + songs.map { it.path }
        val errors = LinkedHashMap<String, String>()
        try {
            val key = JslwAndroid.writerHandle(this)
            val retry = ArrayList<Song>()
            fun one(s: Song, i: Int, last: Boolean) {
                nm.notify(ID, note("${i + 1} of ${songs.size} · ${s.title}", i, songs.size, false))
                try {
                    JslwProtect.protectOne(this, s, key); done++
                    errors.remove(s.path); Prefs.protectQueue = Prefs.protectQueue - s.path
                } catch (e: Throwable) {
                    errors[s.path] = s.title + "\u0001" + (e.message?.take(140) ?: e.javaClass.simpleName)
                    if (last) { failed++; Prefs.protectQueue = Prefs.protectQueue - s.path } else retry += s
                }
            }
            for ((i, s) in songs.withIndex()) { if (cancel) break; one(s, i, false) }
            // a second try for songs that failed (a busy storage or a file still being scanned)
            for ((i, s) in retry.withIndex()) { if (cancel) break; one(s, songs.size - retry.size + i, true) }
        } catch (e: Throwable) {
            failed = songs.size - done
            if ("" !in errors) errors[""] = "\u0001" + (e.message ?: e.javaClass.simpleName)
        }
        finally {
            Prefs.protectErrors = errors.values.toSet()
            if (cancel) Prefs.protectQueue = emptySet()
            running = false
            try { wl.release() } catch (_: Exception) {}
            Library.load(this)
            stopForeground(true)
            val summary = "$done protected" + (if (failed > 0) " · $failed couldn't be – Settings › JSLW secure songs shows why" else "") + " · originals kept"
            nm.notify(ID + 1, NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_lock)
                .setContentTitle(if (cancel) "Protecting stopped" else "Songs protected as .jslw")
                .setContentText(summary).setStyle(NotificationCompat.BigTextStyle().bigText(summary))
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
