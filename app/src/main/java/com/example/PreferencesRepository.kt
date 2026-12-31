package com.example

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.gesturePreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "flick_gesture_preferences",
)

data class GestureSettings(
    val serviceEnabled: Boolean = false,
    val chopEnabled: Boolean = true,
    val twistEnabled: Boolean = true,
    val pocketDetectionEnabled: Boolean = true,
    val startOnBoot: Boolean = true,
    val wakeLockEnabled: Boolean = false,
    val chopThreshold: Float = GestureConfig.DEFAULT_CHOP_THRESHOLD,
    val twistThreshold: Float = GestureConfig.DEFAULT_TWIST_THRESHOLD,
) {
    fun toGestureConfig(): GestureConfig = GestureConfig(
        chopEnabled = chopEnabled,
        twistEnabled = twistEnabled,
        pocketDetectionEnabled = pocketDetectionEnabled,
        chopThreshold = chopThreshold,
        twistThreshold = twistThreshold,
    )
}

class PreferencesRepository private constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val settingsFlow: Flow<GestureSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            GestureSettings(
                serviceEnabled = prefs[KEY_SERVICE_ENABLED] ?: false,
                chopEnabled = prefs[KEY_CHOP_ENABLED] ?: true,
                twistEnabled = prefs[KEY_TWIST_ENABLED] ?: true,
                pocketDetectionEnabled = prefs[KEY_POCKET_DETECTION_ENABLED] ?: true,
                startOnBoot = prefs[KEY_START_ON_BOOT] ?: true,
                wakeLockEnabled = prefs[KEY_WAKE_LOCK_ENABLED] ?: false,
                chopThreshold = (prefs[KEY_CHOP_THRESHOLD] ?: GestureConfig.DEFAULT_CHOP_THRESHOLD)
                    .coerceIn(GestureConfig.MIN_CHOP_THRESHOLD, GestureConfig.MAX_CHOP_THRESHOLD),
                twistThreshold = (prefs[KEY_TWIST_THRESHOLD] ?: GestureConfig.DEFAULT_TWIST_THRESHOLD)
                    .coerceIn(GestureConfig.MIN_TWIST_THRESHOLD, GestureConfig.MAX_TWIST_THRESHOLD),
            )
        }

    suspend fun getCurrentSettings(): GestureSettings = settingsFlow.first()

    suspend fun setServiceEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SERVICE_ENABLED] = enabled }
    }

    suspend fun setChopEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_CHOP_ENABLED] = enabled }
    }

    suspend fun setTwistEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_TWIST_ENABLED] = enabled }
    }

    suspend fun setPocketDetectionEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_POCKET_DETECTION_ENABLED] = enabled }
    }

    suspend fun setStartOnBoot(enabled: Boolean) {
        dataStore.edit { it[KEY_START_ON_BOOT] = enabled }
    }

    suspend fun setWakeLockEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WAKE_LOCK_ENABLED] = enabled }
    }

    suspend fun setChopThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(
            GestureConfig.MIN_CHOP_THRESHOLD,
            GestureConfig.MAX_CHOP_THRESHOLD,
        )
        dataStore.edit { it[KEY_CHOP_THRESHOLD] = clamped }
    }

    suspend fun setTwistThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(
            GestureConfig.MIN_TWIST_THRESHOLD,
            GestureConfig.MAX_TWIST_THRESHOLD,
        )
        dataStore.edit { it[KEY_TWIST_THRESHOLD] = clamped }
    }

    suspend fun resetThresholdsToDefault() {
        dataStore.edit { prefs ->
            prefs[KEY_CHOP_THRESHOLD] = GestureConfig.DEFAULT_CHOP_THRESHOLD
            prefs[KEY_TWIST_THRESHOLD] = GestureConfig.DEFAULT_TWIST_THRESHOLD
        }
    }

    companion object {
        private val KEY_SERVICE_ENABLED = booleanPreferencesKey("service_enabled")
        private val KEY_CHOP_ENABLED = booleanPreferencesKey("chop_enabled")
        private val KEY_TWIST_ENABLED = booleanPreferencesKey("twist_enabled")
        private val KEY_POCKET_DETECTION_ENABLED = booleanPreferencesKey("pocket_detection_enabled")
        private val KEY_START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        private val KEY_WAKE_LOCK_ENABLED = booleanPreferencesKey("wake_lock_enabled")
        private val KEY_CHOP_THRESHOLD = floatPreferencesKey("chop_threshold")
        private val KEY_TWIST_THRESHOLD = floatPreferencesKey("twist_threshold")

        @Volatile
        private var instance: PreferencesRepository? = null

        fun getInstance(context: Context): PreferencesRepository {
            return instance ?: synchronized(this) {
                instance ?: PreferencesRepository(
                    context.applicationContext.gesturePreferencesDataStore,
                ).also { instance = it }
            }
        }
    }
}
