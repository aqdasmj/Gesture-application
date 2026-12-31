package com.example

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServiceRuntimeState(
    val isRunning: Boolean = false,
    val isTorchOn: Boolean = false,
    val isPocketed: Boolean = false,
    val usingLinearAcceleration: Boolean = true,
    val lastGesture: DetectedGesture = DetectedGesture.NONE,
    val lastGestureTimestampMs: Long = 0L,
)

class GestureService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var sensorManager: SensorManager
    private lateinit var cameraManager: CameraManager
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var powerManager: PowerManager
    private lateinit var notificationManager: NotificationManager

    private val gestureDetector = GestureDetector()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var proximitySensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var isLinearAccelSensor: Boolean = false
    private var gyroSensor: Sensor? = null

    private var proximityRegistered = false
    private var accelRegistered = false
    private var gyroRegistered = false

    private var backCameraId: String? = null
    @Volatile
    private var isTorchOn: Boolean = false

    private var wakeLock: PowerManager.WakeLock? = null
    private var settingsJob: Job? = null
    private var latestSettings: GestureSettings = GestureSettings()

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == backCameraId || backCameraId == null) {
                if (backCameraId == null) {
                    backCameraId = cameraId
                }
                isTorchOn = enabled
                _runtimeState.update { it.copy(isTorchOn = enabled) }
                updateNotification()
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == backCameraId) {
                isTorchOn = false
                _runtimeState.update { it.copy(isTorchOn = false) }
                updateNotification()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = PreferencesRepository.getInstance(applicationContext)
        sensorManager = getSystemService(SensorManager::class.java)
        cameraManager = getSystemService(CameraManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        notificationManager = getSystemService(NotificationManager::class.java)

        resolveSensors()
        backCameraId = findBackFlashCameraId()
        registerTorchCallbackSafely()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            handleStopRequested()
            return START_NOT_STICKY
        }

        startForegroundCompat(buildNotification(latestSettings))
        _runtimeState.update {
            it.copy(
                isRunning = true,
                usingLinearAcceleration = isLinearAccelSensor,
                isTorchOn = isTorchOn,
            )
        }

        observeSettings()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        settingsJob?.cancel()
        unregisterAllSensors()
        releaseWakeLock()
        unregisterTorchCallbackSafely()
        gestureDetector.reset()
        _runtimeState.update {
            it.copy(
                isRunning = false,
                isPocketed = false,
            )
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val timestampMs = if (event.timestamp > 0L) {
            event.timestamp / 1_000_000L
        } else {
            SystemClock.elapsedRealtime()
        }

        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = event.sensor.maximumRange
                val pocketed = gestureDetector.onProximityChanged(
                    distance = event.values[0],
                    maxRange = maxRange,
                )
                if (_runtimeState.value.isPocketed != pocketed) {
                    _runtimeState.update { it.copy(isPocketed = pocketed) }
                }
            }

            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val result = gestureDetector.onLinearAcceleration(
                    x = event.values[0],
                    y = event.values[1],
                    z = event.values[2],
                    timestampMs = timestampMs,
                )
                if (result == DetectedGesture.DOUBLE_CHOP) {
                    onDoubleChopDetected()
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val result = gestureDetector.onRawAccelerometer(
                    x = event.values[0],
                    y = event.values[1],
                    z = event.values[2],
                    timestampMs = timestampMs,
                )
                if (result == DetectedGesture.DOUBLE_CHOP) {
                    onDoubleChopDetected()
                }
            }

            Sensor.TYPE_GYROSCOPE -> {
                val result = gestureDetector.onGyroscope(
                    x = event.values[0],
                    y = event.values[1],
                    z = event.values[2],
                    timestampMs = timestampMs,
                )
                if (result == DetectedGesture.DOUBLE_TWIST) {
                    onDoubleTwistDetected()
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun observeSettings() {
        if (settingsJob?.isActive == true) return
        settingsJob = serviceScope.launch {
            preferencesRepository.settingsFlow.collect { settings ->
                latestSettings = settings
                gestureDetector.updateConfig(settings.toGestureConfig())
                reconcileSensors(settings)
                reconcileWakeLock(settings.wakeLockEnabled)
                updateNotification()
            }
        }
    }

    private fun resolveSensors() {
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        val linearAccel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        if (linearAccel != null) {
            accelSensor = linearAccel
            isLinearAccelSensor = true
        } else {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            isLinearAccelSensor = false
        }
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    }

    private fun reconcileSensors(settings: GestureSettings) {
        // Proximity sensor (needed only when pocket detection is active and at least one gesture is on)
        val needProximity = settings.pocketDetectionEnabled && (settings.chopEnabled || settings.twistEnabled)
        val proximity = proximitySensor
        if (needProximity && proximity != null && !proximityRegistered) {
            proximityRegistered = sensorManager.registerListener(
                this,
                proximity,
                SensorManager.SENSOR_DELAY_NORMAL,
            )
        } else if ((!needProximity || proximity == null) && proximityRegistered) {
            proximity?.let { sensorManager.unregisterListener(this, it) }
            proximityRegistered = false
            gestureDetector.onProximityChanged(distance = 1f, maxRange = 1f)
            _runtimeState.update { it.copy(isPocketed = false) }
        }

        // Chop sensor (linear acceleration or raw accelerometer fallback)
        val accel = accelSensor
        if (settings.chopEnabled && accel != null && !accelRegistered) {
            accelRegistered = sensorManager.registerListener(
                this,
                accel,
                SensorManager.SENSOR_DELAY_GAME,
            )
        } else if ((!settings.chopEnabled || accel == null) && accelRegistered) {
            accel?.let { sensorManager.unregisterListener(this, it) }
            accelRegistered = false
        }

        // Twist sensor (gyroscope)
        val gyro = gyroSensor
        if (settings.twistEnabled && gyro != null && !gyroRegistered) {
            gyroRegistered = sensorManager.registerListener(
                this,
                gyro,
                SensorManager.SENSOR_DELAY_GAME,
            )
        } else if ((!settings.twistEnabled || gyro == null) && gyroRegistered) {
            gyro?.let { sensorManager.unregisterListener(this, it) }
            gyroRegistered = false
        }
    }

    private fun unregisterAllSensors() {
        sensorManager.unregisterListener(this)
        proximityRegistered = false
        accelRegistered = false
        gyroRegistered = false
    }

    private fun reconcileWakeLock(enabled: Boolean) {
        if (enabled) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }
    }

    private fun acquireWakeLock() {
        val currentLock = wakeLock
        if (currentLock != null && currentLock.isHeld) return
        try {
            val newLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                WAKELOCK_TAG,
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
            wakeLock = newLock
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to acquire partial wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Error releasing wake lock", e)
        } finally {
            wakeLock = null
        }
    }

    private fun onDoubleChopDetected() {
        val toggled = toggleFlashlight()
        if (toggled) {
            vibrateFlashlight()
            _runtimeState.update {
                it.copy(
                    lastGesture = DetectedGesture.DOUBLE_CHOP,
                    lastGestureTimestampMs = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun onDoubleTwistDetected() {
        val launched = launchCamera()
        if (launched) {
            vibrateCamera()
            _runtimeState.update {
                it.copy(
                    lastGesture = DetectedGesture.DOUBLE_TWIST,
                    lastGestureTimestampMs = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun toggleFlashlight(): Boolean {
        val cameraId = backCameraId ?: findBackFlashCameraId().also { backCameraId = it }
        if (cameraId == null) {
            Log.w(TAG, "No camera with flash unit found on this device")
            return false
        }
        val targetState = !isTorchOn
        return try {
            cameraManager.setTorchMode(cameraId, targetState)
            isTorchOn = targetState
            _runtimeState.update { it.copy(isTorchOn = targetState) }
            updateNotification()
            true
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Failed to toggle flashlight (camera busy or unavailable)", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Security error toggling flashlight", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid camera id for torch toggle", e)
            false
        }
    }

    private fun launchCamera(): Boolean {
        val action = if (keyguardManager.isKeyguardLocked) {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }

        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        return try {
            startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            if (action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE) {
                try {
                    val fallback = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(fallback)
                    true
                } catch (fallbackEx: Exception) {
                    Log.w(TAG, "Unable to launch camera activity", fallbackEx)
                    false
                }
            } else {
                Log.w(TAG, "No camera app available to handle still image camera intent", e)
                false
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Security exception launching camera", e)
            false
        }
    }

    private fun vibrateFlashlight() {
        val effect = VibrationEffect.createOneShot(50L, VibrationEffect.DEFAULT_AMPLITUDE)
        triggerVibration(effect)
    }

    private fun vibrateCamera() {
        val timings = longArrayOf(0L, 45L, 65L, 45L)
        val amplitudes = intArrayOf(
            0,
            VibrationEffect.DEFAULT_AMPLITUDE,
            0,
            VibrationEffect.DEFAULT_AMPLITUDE,
        )
        val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
        triggerVibration(effect)
    }

    private fun triggerVibration(effect: VibrationEffect) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(effect)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration failed", e)
        }
    }

    private fun findBackFlashCameraId(): String? {
        return try {
            var fallbackFlashId: String? = null
            for (id in cameraManager.cameraIdList) {
                val characteristics = cameraManager.getCameraCharacteristics(id)
                val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return id
                }
                if (fallbackFlashId == null) {
                    fallbackFlashId = id
                }
            }
            fallbackFlashId
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Unable to query camera characteristics", e)
            null
        }
    }

    private fun registerTorchCallbackSafely() {
        try {
            cameraManager.registerTorchCallback(torchCallback, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register TorchCallback", e)
        }
    }

    private fun unregisterTorchCallbackSafely() {
        try {
            cameraManager.unregisterTorchCallback(torchCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister TorchCallback", e)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(settings: GestureSettings): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, GestureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = when {
            isTorchOn -> getString(R.string.notification_content_torch_on)
            settings.chopEnabled && settings.twistEnabled ->
                getString(R.string.notification_content_listening_both)
            settings.chopEnabled ->
                getString(R.string.notification_content_listening_chop)
            settings.twistEnabled ->
                getString(R.string.notification_content_listening_twist)
            else ->
                getString(R.string.notification_content_idle)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_flick)
            .setContentTitle(getString(R.string.notification_title_active))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppPendingIntent)
            .addAction(
                0,
                getString(R.string.notification_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    private fun updateNotification() {
        if (!_runtimeState.value.isRunning) return
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(latestSettings))
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to update notification (permission missing)", e)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            serviceType,
        )
    }

    private fun handleStopRequested() {
        serviceScope.launch {
            preferencesRepository.setServiceEnabled(false)
            ServiceCompat.stopForeground(this@GestureService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    companion object {
        private const val TAG = "GestureService"
        private const val CHANNEL_ID = "flick_gesture_service_channel"
        private const val NOTIFICATION_ID = 1042
        private const val REQUEST_CODE_OPEN_APP = 100
        private const val REQUEST_CODE_STOP = 101
        private const val WAKELOCK_TAG = "Flick:GestureSensorWakeLock"

        const val ACTION_START = "com.example.action.START_GESTURE_SERVICE"
        const val ACTION_STOP = "com.example.action.STOP_GESTURE_SERVICE"

        private val _runtimeState = MutableStateFlow(ServiceRuntimeState())
        val runtimeState: StateFlow<ServiceRuntimeState> = _runtimeState.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, GestureService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, GestureService::class.java)
            context.applicationContext.stopService(intent)
        }
    }
}
