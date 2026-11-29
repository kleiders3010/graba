package com.jurisgames.graba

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jurisgames.graba.ui.tr

/**
 * Keeps Graba running while it records (a microphone service: the screen may be off) or transcribes (media
 * processing on Android 15+, a declared special use on Android 14, no type before). One notification says what is
 * going on, with Pause / Go on and "Stop and keep" while recording and a running clock; it ends when nothing is.
 * The notification is private (APP-RULE 159): on a locked screen it says only "Graba is working".
 *
 * Started once, from a tap; after that a change of what it says only updates the notification, and a change of what
 * runs re-declares the types from inside the running service (U-G8: never a new start from the background, and a
 * failed re-declare never stops the service while the microphone records).
 */
class GrabaService : Service() {
    companion object {
        private const val CHANNEL = "work"
        private const val ID = 1
        /** What runs now: "mic" and/or "text", with the words to show. */
        private val running = linkedMapOf<String, String>()
        @Volatile private var instance: GrabaService? = null

        fun update(ctx: Context, kind: String, what: String?) {
            val (before, after) = synchronized(running) {
                val b = running.keys.toSet()
                if (what == null) running.remove(kind) else running[kind] = what
                b to running.keys.toSet()
            }
            val s = instance
            when {
                after.isEmpty() -> if (s != null) s.finish() else ctx.stopService(Intent(ctx, GrabaService::class.java))
                s == null -> runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, GrabaService::class.java)) }
                before != after -> s.refresh(declare = true)
                else -> s.refresh(declare = false)
            }
        }
    }

    private val app get() = application as GrabaApplication
    private val nm get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // the notification's buttons
        when (intent?.action) {
            "pause" -> app.jobs.pause()
            "resume" -> app.jobs.resume()
            "stop" -> app.jobs.stopAndKeep()
        }
        if (synchronized(running) { running.isEmpty() }) { finish(); return START_NOT_STICKY }
        refresh(declare = true)
        return START_NOT_STICKY
    }

    private fun action(name: String, label: String, code: Int) = NotificationCompat.Action(0, label,
        PendingIntent.getService(this, code, Intent(this, GrabaService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    private fun build(kinds: Set<String>, text: String): Notification {
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Recording and transcribing"), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val public = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(tr("Graba is working")).build()
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
        if ("mic" in kinds) {
            val jobs = app.jobs
            if (jobs.paused) b.addAction(action("resume", tr("Go on"), 2))
            else {
                b.addAction(action("pause", tr("Pause"), 1))
                // the clock runs in the notification itself while recording
                b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - jobs.recMs)
            }
            b.addAction(action("stop", tr("Stop and keep"), 3))
        }
        return b.build()
    }

    fun refresh(declare: Boolean) {
        val (kinds, text) = synchronized(running) { running.keys.toSet() to running.values.joinToString(" · ") }
        if (kinds.isEmpty()) return finish()
        val n = build(kinds, text)
        if (!declare) { runCatching { nm.notify(ID, n) }; return }
        var type = 0
        if ("mic" in kinds) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if ("text" in kinds) type = type or when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT == 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        // the platform call itself: androidx ServiceCompat dropped media processing (an Android 15 type), so Android 15+
        // refused the transcription service as "type none" (found on the emulator, 2026-11-29)
        runCatching { if (Build.VERSION.SDK_INT >= 29 && type != 0) startForeground(ID, n, type) else startForeground(ID, n) }.onFailure { e ->
            android.util.Log.w("GrabaService", "startForeground $type refused", e)
            // never take the microphone's service down for a change around it
            if ("mic" in kinds) runCatching { nm.notify(ID, n) } else finish()
        }
    }

    fun finish() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    /** Android 15 ends media processing after 6 hours: what was done is kept, and the person is told it paused. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val jobs = app.jobs
        jobs.queue.firstOrNull()?.let { id ->
            jobs.stopText(id)
            app.notifyDone(tr("Transcription paused: open Graba to go on."), id)
        }
        synchronized(running) { running.remove("text") }
        refresh(declare = true)
    }
}
