package com.zip2github.app.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.zip2github.app.MainActivity
import com.zip2github.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** Hält den Prozess während eines Uploads am Leben und zeigt den Fortschritt als Benachrichtigung. */
class UploadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        // Immer zuerst startForeground: Android verlangt es, selbst wenn der Upload schon fertig ist.
        try {
            ServiceCompat.startForeground(
                this,
                PROGRESS_NOTIFICATION_ID,
                progressNotification(UploadManager.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: IllegalStateException) {
            // Tageskontingent für dataSync aufgebraucht: Der Upload läuft ohne diesen Schutz weiter.
            Log.w("UploadService", "Vordergrund-Modus verweigert", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (observer == null) {
            acquireWakeLock()
            observer = scope.launch {
                // Höchstens eine Aktualisierung pro Sekunde, sonst verwirft Android sie.
                val updates = launch {
                    UploadManager.state.takeWhile { it.isUploading }
                        .conflate()
                        .onEach { notify(PROGRESS_NOTIFICATION_ID, progressNotification(it)) }
                        .collect { delay(1000L) }
                }
                val final = UploadManager.state.first { !it.isUploading }
                updates.cancel()
                ServiceCompat.stopForeground(this@UploadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                notify(RESULT_NOTIFICATION_ID, resultNotification(final))
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 begrenzt dataSync-Dienste auf sechs Stunden und verlangt dann ein sofortiges Ende. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        UploadManager.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Zip2GitHub:upload")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Uploads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notify(id: Int, notification: Notification) {
        // Ohne Benachrichtigungs-Berechtigung verwirft Android den Aufruf still; der Upload läuft weiter.
        getSystemService(NotificationManager::class.java).notify(id, notification)
    }

    private fun progressNotification(state: UploadRunState): Notification {
        val percent = ((state.progress?.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
        return baseNotification()
            .setContentTitle(if (state.isCancelling) "Upload wird abgebrochen..." else "Upload zu GitHub")
            .setContentText(state.progress?.stage ?: "Wird vorbereitet...")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun resultNotification(state: UploadRunState): Notification {
        val text = state.result?.let { "${it.repoFullName} (${it.branch})" } ?: state.error.orEmpty()
        return baseNotification()
            .setContentTitle(if (state.result != null) "Upload abgeschlossen" else "Upload nicht abgeschlossen")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
    }

    private fun baseNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )

    companion object {
        private const val CHANNEL_ID = "uploads"
        private const val PROGRESS_NOTIFICATION_ID = 1
        private const val RESULT_NOTIFICATION_ID = 2
        private const val WAKE_LOCK_TIMEOUT_MS = 60L * 60L * 1000L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, UploadService::class.java))
            } catch (e: IllegalStateException) {
                // Start aus dem Hintergrund verweigert: Der Upload läuft ohne diesen Schutz trotzdem.
                Log.w("UploadService", "Foreground-Service nicht gestartet", e)
            }
        }
    }
}
