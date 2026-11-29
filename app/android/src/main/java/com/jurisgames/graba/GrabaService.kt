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
 * Keeps Graba running while it records (a microphone service: the screen may be off) or writes down words (media
 * processing on Android 15+, data sync before). One notification says what is going on; it ends when nothing is.
 * The notification is private (APP-RULE 159): on a locked screen it says only "Graba is working".
 */
class GrabaService : Service() {
    companion object {
        private const val CHANNEL = "work"
        private const val ID = 1
        /** What runs now: "mic" and/or "text", with the words to show. */
        private val running = linkedMapOf<String, String>()

        fun update(ctx: Context, kind: String, what: String?) {
            synchronized(running) { if (what == null) running.remove(kind) else running[kind] = what }
            val i = Intent(ctx, GrabaService::class.java)
            if (synchronized(running) { running.isEmpty() }) ctx.stopService(i)
            else runCatching { ContextCompat.startForegroundService(ctx, i) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val (kinds, text) = synchronized(running) { running.keys.toSet() to running.values.joinToString(" · ") }
        if (kinds.isEmpty()) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Recording and getting words"), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val public = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(tr("Graba is working")).build()
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .build()
        var type = 0
        if ("mic" in kinds) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if ("text" in kinds) type = type or if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        runCatching { ServiceCompat.startForeground(this, ID, n, type) }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    /** Android ends media processing after 6 hours: the words so far are saved, the rest waits for the next tap. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        synchronized(running) { running.remove("text") }
        (application as GrabaApplication).jobs.queue.firstOrNull()?.let { (application as GrabaApplication).jobs.stopText(it) }
        stopSelf()
    }
}
