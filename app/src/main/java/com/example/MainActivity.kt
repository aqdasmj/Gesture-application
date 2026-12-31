package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.FeatureToggleRow
import com.example.ui.HardwareNoticeBanner
import com.example.ui.MasterEngineCard
import com.example.ui.SectionLabel
import com.example.ui.SensitivitySliderRow
import com.example.ui.SettingsGroupCard
import com.example.ui.SetupChecklistCard
import com.example.ui.theme.FlickTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FlickTheme {
                FlickHomeRoute()
            }
        }
    }
}

@Composable
private fun FlickHomeRoute(
    viewModel: MainViewModel = viewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshChecklist()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshChecklist()
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context as? ComponentActivity
            val shouldShowRationale = activity?.shouldShowRequestPermissionRationale(
                Manifest.permission.POST_NOTIFICATIONS,
            ) == true
            if (!shouldShowRationale) {
                openAppNotificationSettings(context)
            }
        }
    }

    FlickHomeScreen(
        uiState = uiState,
        onToggleMasterService = viewModel::setMasterServiceEnabled,
        onToggleChop = viewModel::setChopEnabled,
        onToggleTwist = viewModel::setTwistEnabled,
        onTogglePocket = viewModel::setPocketDetectionEnabled,
        onToggleBoot = viewModel::setStartOnBoot,
        onToggleWakeLock = viewModel::setWakeLockEnabled,
        onChopThresholdChange = viewModel::setChopThreshold,
        onTwistThresholdChange = viewModel::setTwistThreshold,
        onResetDefaults = viewModel::resetThresholdsToDefault,
        onRequestNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.refreshChecklist()
            }
        },
        onRequestIgnoreBattery = {
            openBatteryOptimizationDialog(context)
        },
    )
}

@Composable
fun FlickHomeScreen(
    uiState: MainUiState,
    onToggleMasterService: (Boolean) -> Unit,
    onToggleChop: (Boolean) -> Unit,
    onToggleTwist: (Boolean) -> Unit,
    onTogglePocket: (Boolean) -> Unit,
    onToggleBoot: (Boolean) -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onChopThresholdChange: (Float) -> Unit,
    onTwistThresholdChange: (Float) -> Unit,
    onResetDefaults: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestIgnoreBattery: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header
                item(key = "header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = stringResource(R.string.app_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 1. Master Service Switch
                item(key = "master_card") {
                    MasterEngineCard(
                        uiState = uiState,
                        onToggleService = onToggleMasterService,
                    )
                }

                // 2. Gesture Feature Toggles
                item(key = "gestures_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel(text = stringResource(R.string.section_gestures))

                        SettingsGroupCard {
                            FeatureToggleRow(
                                icon = Icons.Rounded.FlashlightOn,
                                iconContentDescription = stringResource(R.string.cd_flashlight_icon),
                                iconTint = MaterialTheme.colorScheme.primary,
                                iconBackground = MaterialTheme.colorScheme.primaryContainer,
                                title = stringResource(R.string.toggle_chop_title),
                                description = stringResource(R.string.toggle_chop_desc),
                                checked = uiState.settings.chopEnabled,
                                onCheckedChange = onToggleChop,
                                testTag = "chop_toggle",
                                enabled = uiState.hardware.hasAccelerometer,
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )

                            FeatureToggleRow(
                                icon = Icons.Rounded.PhotoCamera,
                                iconContentDescription = stringResource(R.string.cd_camera_icon),
                                iconTint = MaterialTheme.colorScheme.secondary,
                                iconBackground = MaterialTheme.colorScheme.secondaryContainer,
                                title = stringResource(R.string.toggle_twist_title),
                                description = stringResource(R.string.toggle_twist_desc),
                                checked = uiState.settings.twistEnabled && uiState.hardware.hasGyroscope,
                                onCheckedChange = onToggleTwist,
                                testTag = "twist_toggle",
                                enabled = uiState.hardware.hasGyroscope,
                            )
                        }

                        if (!uiState.hardware.hasGyroscope) {
                            HardwareNoticeBanner(
                                message = stringResource(R.string.sensor_warning_no_gyro),
                            )
                        }
                        if (!uiState.hardware.hasFlash) {
                            HardwareNoticeBanner(
                                message = stringResource(R.string.sensor_warning_no_flash),
                            )
                        }
                    }
                }

                // 3. Sensitivity Sliders
                item(key = "sensitivity_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel(
                            text = stringResource(R.string.section_sensitivity),
                            trailing = if (uiState.hasNonDefaultThresholds) {
                                {
                                    TextButton(
                                        onClick = onResetDefaults,
                                        modifier = Modifier.testTag("reset_sensitivity_button"),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_reset_defaults),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                        )

                        SettingsGroupCard {
                            SensitivitySliderRow(
                                label = stringResource(R.string.slider_chop_label),
                                hint = stringResource(R.string.slider_chop_hint),
                                value = uiState.settings.chopThreshold,
                                valueRange = GestureConfig.MIN_CHOP_THRESHOLD..GestureConfig.MAX_CHOP_THRESHOLD,
                                unit = stringResource(R.string.unit_meters_per_sec_sq),
                                accentColor = MaterialTheme.colorScheme.primary,
                                onValueChange = onChopThresholdChange,
                                testTag = "chop_threshold_slider",
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )

                            SensitivitySliderRow(
                                label = stringResource(R.string.slider_twist_label),
                                hint = stringResource(R.string.slider_twist_hint),
                                value = uiState.settings.twistThreshold,
                                valueRange = GestureConfig.MIN_TWIST_THRESHOLD..GestureConfig.MAX_TWIST_THRESHOLD,
                                unit = stringResource(R.string.unit_rad_per_sec),
                                accentColor = MaterialTheme.colorScheme.secondary,
                                onValueChange = onTwistThresholdChange,
                                testTag = "twist_threshold_slider",
                            )
                        }
                    }
                }

                // 4. Pocket Protection, Boot & WakeLock Toggles
                item(key = "protection_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel(text = stringResource(R.string.section_protection_boot))

                        SettingsGroupCard {
                            FeatureToggleRow(
                                icon = Icons.Rounded.PhonelinkLock,
                                iconContentDescription = stringResource(R.string.cd_pocket_icon),
                                iconTint = MaterialTheme.colorScheme.tertiary,
                                iconBackground = MaterialTheme.colorScheme.tertiaryContainer,
                                title = stringResource(R.string.toggle_pocket_title),
                                description = stringResource(R.string.toggle_pocket_desc),
                                checked = uiState.settings.pocketDetectionEnabled,
                                onCheckedChange = onTogglePocket,
                                testTag = "pocket_toggle",
                                enabled = uiState.hardware.hasProximity,
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )

                            FeatureToggleRow(
                                icon = Icons.Rounded.PowerSettingsNew,
                                iconContentDescription = stringResource(R.string.cd_boot_icon),
                                iconTint = MaterialTheme.colorScheme.primary,
                                iconBackground = MaterialTheme.colorScheme.primaryContainer,
                                title = stringResource(R.string.toggle_boot_title),
                                description = stringResource(R.string.toggle_boot_desc),
                                checked = uiState.settings.startOnBoot,
                                onCheckedChange = onToggleBoot,
                                testTag = "boot_toggle",
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )

                            FeatureToggleRow(
                                icon = Icons.Rounded.Memory,
                                iconContentDescription = stringResource(R.string.cd_wakelock_icon),
                                iconTint = MaterialTheme.colorScheme.secondary,
                                iconBackground = MaterialTheme.colorScheme.secondaryContainer,
                                title = stringResource(R.string.toggle_wakelock_title),
                                description = stringResource(R.string.toggle_wakelock_desc),
                                checked = uiState.settings.wakeLockEnabled,
                                onCheckedChange = onToggleWakeLock,
                                testTag = "wakelock_toggle",
                            )
                        }

                        if (!uiState.hardware.hasProximity) {
                            HardwareNoticeBanner(
                                message = stringResource(R.string.sensor_warning_no_proximity),
                            )
                        }
                    }
                }

                // 5. Setup Checklist Card
                item(key = "checklist_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel(text = stringResource(R.string.section_setup_checklist))
                        SetupChecklistCard(
                            checklist = uiState.checklist,
                            onRequestNotifications = onRequestNotifications,
                            onRequestIgnoreBattery = onRequestIgnoreBattery,
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@SuppressLint("BatteryLife")
private fun openBatteryOptimizationDialog(context: Context) {
    val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
    }
    try {
        context.startActivity(directIntent)
    } catch (_: ActivityNotFoundException) {
        val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        try {
            context.startActivity(fallbackIntent)
        } catch (_: Exception) {
            // No battery optimization settings screen available
        }
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        try {
            context.startActivity(fallback)
        } catch (_: Exception) {
            // No app settings activity available
        }
    }
}
