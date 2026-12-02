package com.hikejournal.app.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.hikejournal.app.MainActivity
import com.hikejournal.app.R
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

class HikeTrackingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository by lazy { TrackingRepository.get(applicationContext) }
    private val notificationManager by lazy {
        ContextCompat.getSystemService(this, NotificationManager::class.java)
            ?: error("NotificationManager is unavailable")
    }
    private val fusedLocationClient by lazy {
        LocationServices.getFusedLocationProviderClient(this)
    }
    private var requestingLocations = false
    private var stateCollection: Job? = null
    private var recoveryComplete = false
    private var startupRejected = false
    private lateinit var progressAnnouncer: TrackingProgressAnnouncer
    private val locationBatches = Channel<List<Location>>(Channel.UNLIMITED)

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (result.locations.isEmpty()) return
            locationBatches.trySend(
                result.locations.sortedWith(
                    compareBy<Location> { it.elapsedRealtimeNanos }.thenBy { it.time },
                ),
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        progressAnnouncer = TrackingProgressAnnouncer(applicationContext)
        createNotificationChannel()
        if (!TrackingPrerequisites.check(this).allSatisfied) {
            rejectStartup()
            return
        }
        try {
            startForegroundImmediately()
        } catch (_: RuntimeException) {
            // Android 14 rejects a location-typed foreground service if its while-in-use
            // permission was revoked. Pause durably instead of crashing in onCreate.
            rejectStartup()
            return
        }
        serviceScope.launch(Dispatchers.IO) {
            for (batch in locationBatches) {
                batch.forEach { repository.acceptLocation(it) }
            }
        }
        stateCollection = serviceScope.launch {
            repository.snapshots
                .distinctUntilChangedBy { snapshot ->
                    snapshot?.let { Triple(it.status, it.distanceMeters, it.pointCount) }
                }
                .collectLatest { snapshot ->
                    if (!recoveryComplete) return@collectLatest
                    if (snapshot == null) {
                        stopServiceNow()
                        return@collectLatest
                    }
                    applySnapshot(snapshot)
                }
        }
        serviceScope.launch {
            while (true) {
                delay(CHECKPOINT_INTERVAL_MS)
                repository.checkpoint()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (startupRejected) return START_NOT_STICKY
        if (intent?.action == ACTION_ANNOUNCE_ENDED) {
            val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
            if (sessionId.isBlank()) {
                stopServiceNow()
                return START_NOT_STICKY
            }
            progressAnnouncer.announceEnded(sessionId) {
                serviceScope.launch { stopServiceNow() }
            }
            return START_NOT_STICKY
        }
        serviceScope.launch {
            try {
                if (!recoveryComplete) {
                    val recovered = repository.recover()
                    recoveryComplete = true
                    when (recovered?.status) {
                        null -> {
                            stopServiceNow()
                            return@launch
                        }
                        TrackingStatus.STARTING -> {
                            val recording = repository.beginRecording()
                            progressAnnouncer.announceStarted(recording.sessionId)
                        }
                        else -> applySnapshot(recovered)
                    }
                }
                when (intent?.action) {
                    ACTION_PAUSE_CONFIRMED -> {
                        repository.pause()
                        progressAnnouncer.announcePaused()
                    }
                    ACTION_RESUME -> {
                        repository.resumeFromService()
                        progressAnnouncer.announceResumed()
                    }
                    else -> Unit
                }
            } catch (_: TrackingStateException) {
                // Notification actions can race a UI action; the durable state is authoritative.
            } catch (_: TrackingPrerequisiteException) {
                repository.recover()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopLocationUpdates()
        locationBatches.close()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stateCollection?.cancel()
        progressAnnouncer.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (requestingLocations) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            serviceScope.launch { repository.pause() }
            return
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LOCATION_INTERVAL_MS)
            .setMinUpdateIntervalMillis(MIN_LOCATION_INTERVAL_MS)
            .setMinUpdateDistanceMeters(MIN_LOCATION_DISTANCE_METERS)
            .setMaxUpdateAgeMillis(0L)
            .setWaitForAccurateLocation(true)
            .build()
        try {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            requestingLocations = true
        } catch (_: SecurityException) {
            serviceScope.launch { repository.pause() }
        }
    }

    private fun stopLocationUpdates() {
        if (!requestingLocations) return
        fusedLocationClient.removeLocationUpdates(locationCallback)
        requestingLocations = false
    }

    private fun applySnapshot(snapshot: TrackingSnapshot) {
        when (snapshot.status) {
            TrackingStatus.RECORDING -> startLocationUpdates()
            else -> stopLocationUpdates()
        }
        notificationManager.notify(NOTIFICATION_ID, notification(snapshot))
        if (snapshot.status == TrackingStatus.RECORDING) progressAnnouncer.announce(snapshot)
    }

    private fun rejectStartup() {
        startupRejected = true
        serviceScope.launch {
            runCatching {
                repository.pauseAfterServiceFailure(
                    "Hike tracking paused because Android could not restart location tracking.",
                )
            }
            stopServiceNow()
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.tracking_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.tracking_notification_channel_description)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun startForegroundImmediately() {
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            startingNotification(),
            foregroundType,
        )
    }

    private fun startingNotification(): Notification = notificationBuilder()
        .setContentTitle(getString(R.string.tracking_notification_starting))
        .setContentText(formatDistance(0.0))
        .setContentIntent(openTrackingIntent("active"))
        .build()

    private fun notification(snapshot: TrackingSnapshot): Notification {
        val builder = notificationBuilder()
            .setContentIntent(openTrackingIntent("active"))
        when (snapshot.status) {
            TrackingStatus.STARTING -> builder
                .setContentTitle(getString(R.string.tracking_notification_starting))
                .setContentText(formatDistance(snapshot.distanceMeters))
            TrackingStatus.RECORDING -> builder
                .setContentTitle(getString(R.string.tracking_notification_recording))
                .setContentText(formatDistance(snapshot.distanceMeters))
                .setWhen(System.currentTimeMillis() - snapshot.activeElapsedMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .addAction(
                    R.drawable.ic_tracking_pause,
                    getString(R.string.tracking_action_pause),
                    openTrackingIntent("pause"),
                )
            TrackingStatus.PAUSED -> builder
                .setContentTitle(getString(R.string.tracking_notification_paused))
                .setContentText(
                    "${formatDistance(snapshot.distanceMeters)} • ${formatElapsed(snapshot.activeElapsedMs)}",
                )
                .addAction(
                    R.drawable.ic_tracking_resume,
                    getString(R.string.tracking_action_resume),
                    serviceAction(ACTION_RESUME, REQUEST_RESUME),
                )
                .addAction(
                    R.drawable.ic_tracking_end,
                    getString(R.string.tracking_action_end),
                    openTrackingIntent("end"),
                )
            TrackingStatus.FINALIZING -> builder
                .setContentTitle(getString(R.string.tracking_notification_paused))
                .setContentText(formatDistance(snapshot.distanceMeters))
            TrackingStatus.FINISHED -> builder
                .setContentTitle(getString(R.string.app_name))
                .setContentText(formatDistance(snapshot.distanceMeters))
        }
        return builder.build()
    }

    private fun notificationBuilder(): NotificationCompat.Builder =
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tracking_notification)
            .setColor(ContextCompat.getColor(this, R.color.launcher_background))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)

    private fun serviceAction(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, HikeTrackingService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openTrackingIntent(path: String): PendingIntent = PendingIntent.getActivity(
        this,
        when (path) {
            "end" -> REQUEST_END
            "pause" -> REQUEST_PAUSE_OPEN
            else -> REQUEST_OPEN
        },
        Intent(Intent.ACTION_VIEW, Uri.parse("hikejournal://tracking/$path"), this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun stopServiceNow() {
        stopLocationUpdates()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "hike_tracking"
        private const val NOTIFICATION_ID = 7_041
        private const val ACTION_SYNC = "com.hikejournal.app.tracking.SYNC"
        private const val ACTION_PAUSE_CONFIRMED = "com.hikejournal.app.tracking.PAUSE_CONFIRMED"
        private const val ACTION_RESUME = "com.hikejournal.app.tracking.RESUME"
        private const val ACTION_ANNOUNCE_ENDED = "com.hikejournal.app.tracking.ANNOUNCE_ENDED"
        private const val EXTRA_SESSION_ID = "tracking_session_id"
        // Frequent only while a hike is actively recording. The filter rejects poor fixes, so
        // these extra checkpoints preserve turns without accepting GPS noise.
        private const val LOCATION_INTERVAL_MS = 2_000L
        private const val MIN_LOCATION_INTERVAL_MS = 1_000L
        private const val MIN_LOCATION_DISTANCE_METERS = 1.5f
        private const val CHECKPOINT_INTERVAL_MS = 15_000L
        private const val REQUEST_OPEN = 20
        private const val REQUEST_PAUSE = 21
        private const val REQUEST_RESUME = 22
        private const val REQUEST_END = 23
        private const val REQUEST_PAUSE_OPEN = 24

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, HikeTrackingService::class.java).setAction(ACTION_SYNC),
            )
        }

        fun pause(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, HikeTrackingService::class.java).setAction(ACTION_PAUSE_CONFIRMED),
            )
        }

        fun resume(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, HikeTrackingService::class.java).setAction(ACTION_RESUME),
            )
        }

        fun announceFinished(context: Context, sessionId: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, HikeTrackingService::class.java)
                    .setAction(ACTION_ANNOUNCE_ENDED)
                    .putExtra(EXTRA_SESSION_ID, sessionId),
            )
        }

        fun stopAfterDiscard(context: Context) {
            context.stopService(Intent(context, HikeTrackingService::class.java))
        }
    }
}

private class TrackingProgressAnnouncer(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("tracking_progress", Context.MODE_PRIVATE)
    private var textToSpeech: TextToSpeech? = TextToSpeech(appContext, this)
    private val pendingUtterances = ArrayDeque<Pair<String, String>>()
    private val completionCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private var ready = false

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            textToSpeech?.language = Locale.US
            textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    utteranceId?.let(::completeUtterance)
                }

                override fun onError(utteranceId: String?) {
                    utteranceId?.let(::completeUtterance)
                }
            })
            pendingUtterances.forEach { (message, utteranceId) ->
                speakNow(message, utteranceId)
            }
            pendingUtterances.clear()
        } else {
            pendingUtterances.forEach { (_, utteranceId) -> completeUtterance(utteranceId) }
            pendingUtterances.clear()
        }
    }

    fun announceStarted(sessionId: String) {
        if (preferences.getString(KEY_LAST_STARTED_SESSION_ID, null) == sessionId) return
        preferences.edit().putString(KEY_LAST_STARTED_SESSION_ID, sessionId).apply()
        speak("Hike started", "hike-started-$sessionId")
    }

    fun announceEnded(sessionId: String, onDone: () -> Unit) {
        if (preferences.getString(KEY_LAST_ENDED_SESSION_ID, null) == sessionId) {
            onDone()
            return
        }
        preferences.edit().putString(KEY_LAST_ENDED_SESSION_ID, sessionId).apply()
        speak("Hike ended", "hike-ended-$sessionId", onDone)
    }

    fun announce(snapshot: TrackingSnapshot) {
        val scheduler = TrackingMileAnnouncementScheduler(
            sessionId = preferences.getString(KEY_SESSION_ID, null),
            lastAnnouncedMile = preferences.getInt(KEY_LAST_ANNOUNCED_MILE, 0),
            lastAnnouncedElapsedMs = preferences.getLong(KEY_LAST_ANNOUNCED_ELAPSED_MS, 0L),
        )
        val announcement = scheduler.update(snapshot)
        preferences.edit()
            .putString(KEY_SESSION_ID, scheduler.sessionId())
            .putInt(KEY_LAST_ANNOUNCED_MILE, scheduler.lastAnnouncedMile())
            .putLong(KEY_LAST_ANNOUNCED_ELAPSED_MS, scheduler.lastAnnouncedElapsedMs())
            .apply()
        announcement?.let {
            speak(it.message, "hike-mile-${it.completedMiles}")
        }
    }

    fun announcePaused() {
        speak("Hike paused", "hike-paused")
    }

    fun announceResumed() {
        speak("Hike resumed", "hike-resumed")
    }

    private fun speak(message: String, utteranceId: String, onDone: (() -> Unit)? = null) {
        if (onDone != null) completionCallbacks[utteranceId] = onDone
        if (ready) {
            speakNow(message, utteranceId)
        } else {
            pendingUtterances.addLast(message to utteranceId)
        }
    }

    private fun speakNow(message: String, utteranceId: String) {
        val status = textToSpeech?.speak(
            message,
            if (utteranceId.startsWith("hike-ended-")) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
            null,
            utteranceId,
        )
        if (status == TextToSpeech.ERROR || status == null) completeUtterance(utteranceId)
    }

    private fun completeUtterance(utteranceId: String) {
        completionCallbacks.remove(utteranceId)?.invoke()
    }

    fun close() {
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
    }

    private companion object {
        const val KEY_SESSION_ID = "session_id"
        const val KEY_LAST_ANNOUNCED_MILE = "last_announced_mile"
        const val KEY_LAST_ANNOUNCED_ELAPSED_MS = "last_announced_elapsed_ms"
        const val KEY_LAST_STARTED_SESSION_ID = "last_started_session_id"
        const val KEY_LAST_ENDED_SESSION_ID = "last_ended_session_id"
    }
}

private fun formatDistance(meters: Double): String =
    String.format(Locale.US, "%.2f mi", meters.coerceAtLeast(0.0) / 1_609.344)

private fun formatElapsed(elapsedMs: Long): String {
    val seconds = elapsedMs.coerceAtLeast(0L) / 1_000L
    val hours = seconds / 3_600L
    val minutes = (seconds % 3_600L) / 60L
    val remainingSeconds = seconds % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, remainingSeconds)
    }
}
