package com.findmydevice.security.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.findmydevice.security.service.AuraFindAccessibilityService
import com.findmydevice.security.util.PrivacyManager

@Composable
fun SecurityPrivacyScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE) }
    val deviceId = prefs.getString("device_id", null)
    val deviceToken = prefs.getString("device_token", null)

    var cameraPaused by remember { mutableStateOf(PrivacyManager.isCameraPaused(context)) }
    var micPaused by remember { mutableStateOf(PrivacyManager.isMicPaused(context)) }
    var locationPaused by remember { mutableStateOf(PrivacyManager.isLocationPaused(context)) }
    var speakerPaused by remember { mutableStateOf(PrivacyManager.isSpeakerPaused(context)) }
    var controlsRestricted by remember { mutableStateOf(PrivacyManager.isControlsRestricted(context)) }
    var fakeShutdownEnabled by remember { mutableStateOf(prefs.getBoolean("fake_shutdown_enabled", false)) }
    var isAccessibilityEnabled by remember { mutableStateOf(AuraFindAccessibilityService.isAccessibilityServiceEnabled(context)) }
    var activityLogs by remember { mutableStateOf(PrivacyManager.getActivityLogs(context)) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF4F6FB))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            // Header Card
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        "Security & Privacy Control Center",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "You control whether remote administrators can access sensitive sensors. Device privacy state is authoritative and cannot be overridden remotely.",
                        fontSize = 12.sp,
                        color = Color(0xFF475569)
                    )
                }
            }
        }

        item {
            Text(
                "ANTI-THEFT POWER PROTECTION",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4F46E5),
                letterSpacing = 1.sp
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fake Switch Off (Stealth Shutdown)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = if (fakeShutdownEnabled) "Armed on locked screen" else "Disabled",
                                fontSize = 12.sp,
                                color = if (fakeShutdownEnabled) Color(0xFF059669) else Color(0xFFE11D48)
                            )
                        }
                        Switch(
                            checked = fakeShutdownEnabled,
                            onCheckedChange = { enabled ->
                                fakeShutdownEnabled = enabled
                                prefs.edit().putBoolean("fake_shutdown_enabled", enabled).apply()
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = Color(0xFF4F46E5),
                                uncheckedThumbColor = Color(0xFF64748B),
                                uncheckedTrackColor = Color(0xFFE2E8F0)
                            )
                        )
                    }

                    Text(
                        text = "When your screen is locked, power button presses trigger a fake shutdown animation, silence sounds, take intruder selfies, and maintain live GPS tracking. When unlocked, normal power off works as usual.",
                        fontSize = 11.sp,
                        color = Color(0xFF475569),
                        lineHeight = 16.sp
                    )

                    if (!isAccessibilityEnabled) {
                        Surface(
                            color = Color(0xFFFFFBEB),
                            border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Accessibility Permission Required", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                                    Text("Required to detect power dialog on lock screen.", fontSize = 10.sp, color = Color(0xFF475569))
                                }
                                Button(
                                    onClick = {
                                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Enable", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                "SENSITIVE SENSOR PERMISSIONS",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4F46E5),
                letterSpacing = 1.sp
            )
        }

        item {
            PrivacyControlCard(
                title = "Remote Camera Access",
                description = "Live streaming and remote snapshots.",
                isPaused = cameraPaused,
                onToggle = { isPaused ->
                    cameraPaused = isPaused
                    PrivacyManager.setCameraPaused(context, isPaused, null, deviceId, deviceToken)
                    activityLogs = PrivacyManager.getActivityLogs(context)
                }
            )
        }

        item {
            PrivacyControlCard(
                title = "Remote Microphone & Intercom",
                description = "Two-way voice calls and remote listening.",
                isPaused = micPaused,
                onToggle = { isPaused ->
                    micPaused = isPaused
                    PrivacyManager.setMicPaused(context, isPaused, null, deviceId, deviceToken)
                    activityLogs = PrivacyManager.getActivityLogs(context)
                }
            )
        }

        item {
            PrivacyControlCard(
                title = "Satellite Location Sharing",
                description = "Real-time GPS coordinate telemetry transmission.",
                isPaused = locationPaused,
                onToggle = { isPaused ->
                    locationPaused = isPaused
                    PrivacyManager.setLocationPaused(context, isPaused, null, deviceId, deviceToken)
                    activityLogs = PrivacyManager.getActivityLogs(context)
                }
            )
        }

        item {
            PrivacyControlCard(
                title = "Loudspeaker & Siren Alarm",
                description = "Remote siren alarm and voice megaphone TTS.",
                isPaused = speakerPaused,
                onToggle = { isPaused ->
                    speakerPaused = isPaused
                    PrivacyManager.setSpeakerPaused(context, isPaused, null, deviceId, deviceToken)
                    activityLogs = PrivacyManager.getActivityLogs(context)
                }
            )
        }

        item {
            PrivacyControlCard(
                title = "Remote Device Controls",
                description = "Remote screen lockdown and lost mode overlay.",
                isPaused = controlsRestricted,
                onToggle = { isRestricted ->
                    controlsRestricted = isRestricted
                    PrivacyManager.setControlsRestricted(context, isRestricted, null, deviceId, deviceToken)
                    activityLogs = PrivacyManager.getActivityLogs(context)
                }
            )
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "RECENT PRIVACY ACTIVITY AUDIT",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4F46E5),
                letterSpacing = 1.sp
            )
        }

        if (activityLogs.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "No recent privacy modifications.",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B),
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(activityLogs) { (action, time) ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = action,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF0F172A),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = time,
                            fontSize = 11.sp,
                            color = Color(0xFF4F46E5),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PrivacyControlCard(
    title: String,
    description: String,
    isPaused: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = if (isPaused) Color(0xFFFFF1F2) else Color(0xFFECFDF5),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (isPaused) "PAUSED" else "ALLOWED",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            color = if (isPaused) Color(0xFFE11D48) else Color(0xFF059669),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = description,
                    fontSize = 11.sp,
                    color = Color(0xFF475569)
                )
            }

            Switch(
                checked = !isPaused,
                onCheckedChange = { isAllowed -> onToggle(!isAllowed) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFF059669),
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = Color(0xFFE11D48)
                )
            )
        }
    }
}
