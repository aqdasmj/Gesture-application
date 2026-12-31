package com.example

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class HardwareCapabilities(
    val hasAccelerometer: Boolean = true,
    val hasGyroscope: Boolean = true,
    val hasProximity: Boolean = true,
    val hasFlash: Boolean = true,
)

data class SetupChecklistState(
    val notificationsGranted: Boolean = true,
    val notificationsPermissionRequired: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
) {
    val allComplete: Boolean
        get() = notificationsGranted && ignoringBatteryOptimizations
}

data class MainUiState(
    val settings: GestureSettings = GestureSettings(),
    val runtime: ServiceRuntimeState = ServiceRuntimeState(),
    val checklist: SetupChecklistState = SetupChecklistState(),
    val hardware: HardwareCapabilities = HardwareCapabilities(),
) {
    val isServiceActive: Boolean
        get() = runtime.isRunning

    val hasNonDefaultThresholds: Boolean
        get() = kotlin.math.abs(settings.chopThreshold - GestureConfig.DEFAULT_CHOP_THRESHOLD) > 0.05f ||
            kotlin.math.abs(settings.twistThreshold - GestureConfig.DEFAULT_TWIST_THRESHOLD) > 0.05f
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val preferencesRepository = PreferencesRepository.getInstance(appContext)

    private val hardwareCapabilities = detectHardwareCapabilities()
    private val checklistState = MutableStateFlow(readSetupChecklistState())

    val uiState: StateFlow<MainUiState> = combine(
        preferencesRepository.settingsFlow,
        GestureService.runtimeState,
        checklistState,
    ) { settings, runtime, checklist ->
        MainUiState(
            settings = settings,
            runtime = runtime,
            checklist = checklist,
            hardware = hardwareCapabilities,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(
            checklist = checklistState.value,
            hardware = hardwareCapabilities,
        ),
    )

    init {
        // If user previously enabled the master service and it was stopped by the system,
        // bring it back cleanly when the user opens the app.
        viewModelScope.launch {
            val saved = preferencesRepository.settingsFlow.first()
            if (saved.serviceEnabled && !GestureService.runtimeState.value.isRunning) {
                GestureService.start(appContext)
            }
        }
    }

    fun refreshChecklist() {
        checklistState.value = readSetupChecklistState()
    }

    fun setMasterServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setServiceEnabled(enabled)
            if (enabled) {
                GestureService.start(appContext)
            } else {
                GestureService.stop(appContext)
            }
        }
    }

    fun setChopEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setChopEnabled(enabled)
        }
    }

    fun setTwistEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setTwistEnabled(enabled)
        }
    }

    fun setPocketDetectionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPocketDetectionEnabled(enabled)
        }
    }

    fun setStartOnBoot(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setStartOnBoot(enabled)
        }
    }

    fun setWakeLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setWakeLockEnabled(enabled)
        }
    }

    fun setChopThreshold(value: Float) {
        val snapped = (value * 2f).roundToInt() / 2f
        viewModelScope.launch {
            preferencesRepository.setChopThreshold(snapped)
        }
    }

    fun setTwistThreshold(value: Float) {
        val snapped = (value * 2f).roundToInt() / 2f
        viewModelScope.launch {
            preferencesRepository.setTwistThreshold(snapped)
        }
    }

    fun resetThresholdsToDefault() {
        viewModelScope.launch {
            preferencesRepository.resetThresholdsToDefault()
        }
    }

    private fun readSetupChecklistState(): SetupChecklistState {
        val notifRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val notifGranted = if (notifRequired) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val powerManager = appContext.getSystemService(PowerManager::class.java)
        val ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(appContext.packageName) == true

        return SetupChecklistState(
            notificationsGranted = notifGranted,
            notificationsPermissionRequired = notifRequired,
            ignoringBatteryOptimizations = ignoringBattery,
        )
    }

    private fun detectHardwareCapabilities(): HardwareCapabilities {
        val sensorManager = appContext.getSystemService(SensorManager::class.java)
        val hasAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null ||
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        val hasGyro = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
        val hasProximity = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null

        val hasFlash = try {
            val cameraManager = appContext.getSystemService(CameraManager::class.java)
            cameraManager?.cameraIdList?.any { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } == true
        } catch (_: Exception) {
            false
        }

        return HardwareCapabilities(
            hasAccelerometer = hasAccel,
            hasGyroscope = hasGyro,
            hasProximity = hasProximity,
            hasFlash = hasFlash,
        )
    }
}
