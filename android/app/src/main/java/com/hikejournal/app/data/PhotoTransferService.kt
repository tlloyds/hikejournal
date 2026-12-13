package com.hikejournal.app.data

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hikejournal.app.MainActivity
import com.hikejournal.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns the immediate, user-initiated transfer. WorkManager remains the recovery path
 * for durable rows if the device is offline, Android stops this service, or a request fails.
 */
internal class PhotoTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var transfer: Job? = null
    private var currentStartId = 0
    private var transferWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        currentStartId = startId
        if (transfer?.isActive == true) return START_NOT_STICKY
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                },
            )
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Could not start foreground photo transfer; retaining durable sync", failure)
            SyncScheduler.schedule(applicationContext)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        transfer = scope.launch {
            try {
                val engine = FieldSyncEngine(applicationContext)
                val network = NetworkMonitor(applicationContext)
                while (true) {
                    // Snapshot before draining so staging a row during the final DB read
                    // can't leave that row waiting for a future app launch.
                    val before = requests.value
                    if (!network.connected.first()) break
                    // A foreground service alone does not keep the CPU awake once
                    // the screen locks. Bound this to one brief, user-started run.
                    if (transferWakeLock == null) {
                        transferWakeLock = getSystemService(PowerManager::class.java)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:PhotoTransfer")
                            .apply {
                                setReferenceCounted(false)
                                acquire(10 * 60_000L)
                            }
                    }
                    val retry = engine.drain { progress ->
                        if (progress.remainingPhotoCount > 0) {
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification(progress))
                        }
                    }
                    if (retry) break
                    when (requests.value.nextAfterDrain(before)) {
                        PhotoDrainNext.DRAIN -> continue
                        PhotoDrainNext.STOP -> break
                        PhotoDrainNext.WAIT_FOR_STAGING -> requests.first { it != before }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Photo transfer paused; retaining durable sync", failure)
            } finally {
                running = false
                releaseWakeLock()
                SyncScheduler.schedule(applicationContext)
                stopSelf(currentStartId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        transfer?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun releaseWakeLock() {
        transferWakeLock?.takeIf { it.isHeld }?.release()
        transferWakeLock = null
    }

    private fun notification(progress: FieldSyncProgress?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Photo uploads", NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val remaining = progress?.remainingPhotoCount
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tracking_notification)
            .setContentTitle("HikeJournal photo sync")
            .setContentText(if (remaining == null) "Preparing photos…" else "$remaining remaining")
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(0, 0, true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        private const val TAG = "HikeJournalPhotoTransfer"
        private const val CHANNEL_ID = "hikejournal-active-photo-transfer"
        private const val NOTIFICATION_ID = 4203
        private val requests = MutableStateFlow(PhotoImportRequests())

        @Volatile
        var running = false
            private set

        val activeImports: Int get() = requests.value.activeImports

        fun beginImport(context: Context): Boolean {
            val started = AccountSignOutTransition.beginPhotoImport {
                requests.update { it.begin() }
            }
            if (!started) return false
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, PhotoTransferService::class.java))
            }.onFailure { Log.w(TAG, "Android deferred the photo-transfer service", it) }
            return true
        }

        fun photoStaged() = requests.update { it.staged() }
        fun endImport() = requests.update { it.end() }
    }
}

internal data class PhotoImportRequests(val activeImports: Int = 0, val generation: Long = 0) {
    fun begin() = copy(activeImports = activeImports + 1, generation = generation + 1)
    fun staged() = copy(generation = generation + 1)
    fun end() = copy(activeImports = (activeImports - 1).coerceAtLeast(0), generation = generation + 1)
}

internal enum class PhotoDrainNext { DRAIN, WAIT_FOR_STAGING, STOP }

internal fun PhotoImportRequests.nextAfterDrain(previous: PhotoImportRequests): PhotoDrainNext = when {
    this != previous -> PhotoDrainNext.DRAIN
    activeImports > 0 -> PhotoDrainNext.WAIT_FOR_STAGING
    else -> PhotoDrainNext.STOP
}
