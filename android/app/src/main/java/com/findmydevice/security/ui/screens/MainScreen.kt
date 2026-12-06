package com.findmydevice.security.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.findmydevice.security.data.network.ApiService
import com.findmydevice.security.data.network.AutoPairRequest
import com.findmydevice.security.data.network.StatusUpdateRequest
import com.findmydevice.security.service.LocationService
import com.findmydevice.security.util.AudioAlarmManager
import com.findmydevice.security.util.NetworkUtils
import com.findmydevice.security.util.PrivacyManager
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

private val BgCanvas = Color(0xFF0B1120)
private val SurfaceCard = Color(0xFF111827)
private val SurfaceSubtle = Color(0xFF1E293B)
private val BorderSubtle = Color(0xFF1F2937)
private val AccentBlue = Color(0xFF0EA5E9)
private val AccentGreen = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentRed = Color(0xFFEF4444)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextSecondary = Color(0xFF94A3B8)
private val TextMuted = Color(0xFF64748B)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE) }

    var selectedTab by remember { mutableStateOf(0) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var showPairSuccessDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var isPairingLoading by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var savedDeviceId by remember { mutableStateOf(NetworkUtils.getHardwareDeviceId(context)) }
    var savedDeviceToken by remember { mutableStateOf(NetworkUtils.getHardwareDeviceToken(context)) }
    var savedServerUrl by remember {
        val rawUrl = prefs.getString("server_url", "https://aurafind-security.onrender.com")
            ?: "https://aurafind-security.onrender.com"
        val clean = if (rawUrl.contains("192.168.31.94") || rawUrl.isBlank()) {
            "https://aurafind-security.onrender.com"
        } else {
            rawUrl
        }
        mutableStateOf(clean)
    }

    val isPaired = savedDeviceId.isNotBlank() && savedDeviceToken.isNotBlank()
    val deviceModelName = NetworkUtils.getHardwareDeviceName()
    val networkType = NetworkUtils.getNetworkType(context)
    val isGpsEnabled = NetworkUtils.isGpsEnabled(context)
    val isSimPresent = NetworkUtils.isSimPresent(context)
    var isLocationPaused by remember { mutableStateOf(PrivacyManager.isLocationPaused(context)) }
    var simDetails by remember { mutableStateOf(NetworkUtils.getSimDetails(context)) }

    fun triggerQuickStatusSync() {
        isSyncing = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val okHttp = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val retrofit = Retrofit.Builder()
                    .baseUrl(NetworkUtils.BASE_URL)
                    .client(okHttp)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                val api = retrofit.create(ApiService::class.java)
                val devId = NetworkUtils.getHardwareDeviceId(context)
                val devTok = NetworkUtils.getHardwareDeviceToken(context)
                val currentSim = NetworkUtils.getSimDetails(context)
                api.updateDeviceStatus(
                    deviceId = devId,
                    deviceToken = devTok,
                    request = StatusUpdateRequest(
                        device_name = NetworkUtils.getHardwareDeviceName(),
                        device_model = Build.MODEL ?: "Android Handset",
                        android_version = Build.VERSION.RELEASE ?: "14",
                        sim_status = currentSim.isSimPresent,
                        sim_number = currentSim.summary,
                        location_privacy_state = PrivacyManager.getLocationState(context)
                    )
                )
                withContext(Dispatchers.Main) {
                    statusMessage = "Telemetry synced with cloud"
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    statusMessage = "Sync queued for next connection"
                }
            } finally {
                withContext(Dispatchers.Main) {
                    isSyncing = false
                }
            }
        }
    }

    fun restartService() {
        try {
            val intent = Intent(context, LocationService::class.java)
            context.stopService(intent)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {}
    }

    fun autoPairToServer(
        targetUrl: String,
        username: String = prefs.getString("username", "admin") ?: "admin",
        password: String = prefs.getString("password", "admin") ?: "admin"
    ) {
        var cleanUrl = targetUrl.trim()
        if (cleanUrl.endsWith("/download")) cleanUrl = cleanUrl.substringBeforeLast("/download")
        if (cleanUrl.endsWith("/download/app.apk")) cleanUrl = cleanUrl.substringBeforeLast("/download/app.apk")
        if (!cleanUrl.endsWith("/")) cleanUrl += "/"

        isPairingLoading = true
        statusMessage = "Connecting to $cleanUrl"

        coroutineScope.launch(Dispatchers.IO) {
            try {
                val okHttp = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                val retrofit = Retrofit.Builder()
                    .baseUrl(cleanUrl)
                    .client(okHttp)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()

                val api = retrofit.create(ApiService::class.java)
                val res = api.autoPair(
                    AutoPairRequest(
                        username = username,
                        password = password,
                        device_name = NetworkUtils.getHardwareDeviceName(),
                        device_model = Build.MODEL ?: "Android Handset",
                        android_version = Build.VERSION.RELEASE ?: "14.0",
                        app_version = "2.0.0"
                    )
                )

                withContext(Dispatchers.Main) {
                    isPairingLoading = false
                    if (res.isSuccessful && res.body() != null) {
                        val body = res.body()!!
                        prefs.edit()
                            .putString("server_url", cleanUrl)
                            .putString("device_id", body.device_id)
                            .putString("device_token", body.device_token)
                            .apply()

                        savedServerUrl = cleanUrl
                        savedDeviceId = body.device_id
                        savedDeviceToken = body.device_token

                        NetworkUtils.setServerUrl(cleanUrl)
                        restartService()
                        showPairSuccessDialog = true
                        statusMessage = "Connected to $cleanUrl"
                    } else {
                        val errorText = res.errorBody()?.string() ?: "HTTP ${res.code()}"
                        statusMessage = "Connection failed: $errorText"
                        Toast.makeText(context, "Pairing failed: $errorText", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isPairingLoading = false
                    statusMessage = "Connection error: ${e.message}"
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun launchGoogleQrScanner() {
        try {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build()

            val scanner = GmsBarcodeScanning.getClient(context, options)
            scanner.startScan()
                .addOnSuccessListener { barcode ->
                    val raw = barcode.rawValue ?: return@addOnSuccessListener
                    if (raw.startsWith("{") && raw.contains("server_url")) {
                        try {
                            val json = JSONObject(raw)
                            val sUrl = json.optString("server_url", "https://aurafind-security.onrender.com")
                            val devId = json.optString("device_id")
                            val devToken = json.optString("device_token")

                            if (devId.isNotBlank() && devToken.isNotBlank()) {
                                prefs.edit()
                                    .putString("server_url", sUrl)
                                    .putString("device_id", devId)
                                    .putString("device_token", devToken)
                                    .apply()

                                savedServerUrl = sUrl
                                savedDeviceId = devId
                                savedDeviceToken = devToken

                                NetworkUtils.setServerUrl(sUrl)
                                restartService()
                                showPairSuccessDialog = true
                                return@addOnSuccessListener
                            } else {
                                autoPairToServer(sUrl)
                                return@addOnSuccessListener
                            }
                        } catch (_: Exception) {}
                    }

                    if (raw.startsWith("http://") || raw.startsWith("https://")) {
                        autoPairToServer(raw)
                    } else {
                        Toast.makeText(context, "Scanned: $raw", Toast.LENGTH_SHORT).show()
                    }
                }
                .addOnFailureListener { e ->
                    Toast.makeText(context, "Scanner cancelled: ${e.message}", Toast.LENGTH_SHORT).show()
                }
        } catch (e: Exception) {
            Toast.makeText(context, "Scanner error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(BgCanvas)) {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AccentBlue.copy(alpha = 0.15f))
                                    .border(1.dp, AccentBlue.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    "AuraFind",
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimary,
                                    fontSize = 17.sp
                                )
                                Text(
                                    "Device Security Console",
                                    fontSize = 11.sp,
                                    color = TextSecondary
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { triggerQuickStatusSync() }, enabled = !isSyncing) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Sync Now",
                                tint = TextSecondary
                            )
                        }
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Options",
                                    tint = TextSecondary
                                )
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false },
                                modifier = Modifier.background(SurfaceCard)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Scan Pairing QR", color = TextPrimary, fontSize = 14.sp) },
                                    onClick = {
                                        showMenu = false
                                        launchGoogleQrScanner()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Server & Account", color = TextPrimary, fontSize = 14.sp) },
                                    onClick = {
                                        showMenu = false
                                        showConfigDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Test Alarm (5s)", color = TextPrimary, fontSize = 14.sp) },
                                    onClick = {
                                        showMenu = false
                                        AudioAlarmManager.playAlarm(context, 5)
                                    }
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = BgCanvas)
                )

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = BgCanvas,
                    contentColor = AccentBlue,
                    divider = { HorizontalDivider(color = BorderSubtle) }
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = {
                            Text(
                                "Overview",
                                fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selectedTab == 0) TextPrimary else TextMuted,
                                fontSize = 13.sp
                            )
                        }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = {
                            Text(
                                "Privacy Controls",
                                fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selectedTab == 1) TextPrimary else TextMuted,
                                fontSize = 13.sp
                            )
                        }
                    )
                }
            }
        },
        containerColor = BgCanvas
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Device Connection Summary Card
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    (if (isPaired) AccentGreen else AccentAmber).copy(alpha = 0.14f)
                                                )
                                        ) {
                                            Icon(
                                                imageVector = if (isPaired) Icons.Default.CheckCircle else Icons.Default.Warning,
                                                contentDescription = null,
                                                tint = if (isPaired) AccentGreen else AccentAmber,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Column {
                                            Text(
                                                if (isPaired) "Protected & Connected" else "Setup Required",
                                                color = TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.sp
                                            )
                                            Text(
                                                deviceModelName,
                                                color = TextSecondary,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Surface(
                                        color = (if (isPaired) AccentGreen else AccentAmber).copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            if (isPaired) "ONLINE" else "UNPAIRED",
                                            color = if (isPaired) AccentGreen else AccentAmber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                if (isPaired) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(SurfaceSubtle.copy(alpha = 0.65f))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "ID: ${savedDeviceId.take(16)}...",
                                            color = TextSecondary,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        )
                                        Text(
                                            savedServerUrl.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                                            color = AccentBlue,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (statusMessage != null) {
                                    Text(
                                        statusMessage!!,
                                        color = AccentBlue,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }

                    // 2. Quick Pairing & Cloud Connect Actions
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { launchGoogleQrScanner() },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Text(
                                    "Scan QR Code",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                            }

                            OutlinedButton(
                                onClick = { autoPairToServer("https://aurafind-security.onrender.com") },
                                enabled = !isPairingLoading,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                if (isPairingLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = AccentBlue,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text(
                                        "Auto-Connect",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }

                    // 3. Location Tracking & System GPS Control
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.LocationOn,
                                            contentDescription = null,
                                            tint = if (!isLocationPaused) AccentGreen else AccentRed,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Column {
                                            Text(
                                                "Location Sharing",
                                                color = TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp
                                            )
                                            Text(
                                                if (!isLocationPaused) "Active on dashboard" else "Paused by device user",
                                                color = TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    Switch(
                                        checked = !isLocationPaused,
                                        onCheckedChange = { isChecked ->
                                            val willPause = !isChecked
                                            isLocationPaused = willPause
                                            PrivacyManager.setLocationPaused(context, willPause, null, savedDeviceId, savedDeviceToken)
                                            statusMessage = if (willPause) "Location sharing paused" else "Location sharing enabled"
                                            triggerQuickStatusSync()
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = AccentGreen,
                                            uncheckedThumbColor = Color.White,
                                            uncheckedTrackColor = AccentRed
                                        )
                                    )
                                }

                                if (!isGpsEnabled) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(AccentAmber.copy(alpha = 0.12f))
                                            .clickable {
                                                try {
                                                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                                } catch (_: Exception) {}
                                            }
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "System GPS is currently off. Tap to enable.",
                                            color = AccentAmber,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            "Enable",
                                            color = AccentAmber,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Device Health & Telemetry
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    "DEVICE TELEMETRY",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    TelemetryTile(
                                        label = "GPS",
                                        value = if (isGpsEnabled) "Ready" else "Off",
                                        valueColor = if (isGpsEnabled) AccentGreen else AccentAmber,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TelemetryTile(
                                        label = "Network",
                                        value = networkType,
                                        valueColor = TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TelemetryTile(
                                        label = "SIM",
                                        value = if (isSimPresent) "Active" else "None",
                                        valueColor = if (isSimPresent) AccentBlue else AccentRed,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                if (simDetails.cards.isNotEmpty()) {
                                    simDetails.cards.forEach { card ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(SurfaceSubtle.copy(alpha = 0.6f))
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    "SIM ${card.slotIndex + 1} · ${card.displayName}",
                                                    color = TextPrimary,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                if (!card.phoneNumber.isNullOrBlank()) {
                                                    Text(
                                                        card.phoneNumber,
                                                        color = TextSecondary,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            if (!card.countryIso.isNullOrBlank()) {
                                                Text(
                                                    card.countryIso,
                                                    color = TextMuted,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }

                                if (simDetails.isSimSwapped) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(AccentAmber.copy(alpha = 0.12f))
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            "New SIM card detected and reported.",
                                            color = AccentAmber,
                                            fontSize = 12.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = {
                                            NetworkUtils.resetSimSwappedState(context)
                                            simDetails = NetworkUtils.getSimDetails(context)
                                        }) {
                                            Text("Dismiss", color = AccentAmber, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. Background Keep-Alive & Diagnostics
                    item {
                        val pm = remember { context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager }
                        val isBatteryIgnored = remember {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                            } else true
                        }

                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isBatteryIgnored && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            try {
                                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                                    data = Uri.parse("package:${context.packageName}")
                                                }
                                                context.startActivity(intent)
                                            } catch (_: Exception) {}
                                        },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Background Reliability",
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            if (isBatteryIgnored) "Unrestricted battery mode enabled"
                                            else "Tap to exempt from Doze battery optimization",
                                            color = if (isBatteryIgnored) AccentGreen else AccentAmber,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isBatteryIgnored) Icons.Default.CheckCircle else Icons.Default.Settings,
                                        contentDescription = null,
                                        tint = if (isBatteryIgnored) AccentGreen else AccentAmber,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                HorizontalDivider(color = BorderSubtle)

                                OutlinedButton(
                                    onClick = { AudioAlarmManager.playAlarm(context, 5) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Notifications,
                                        contentDescription = null,
                                        tint = AccentAmber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Run 5s Alarm Test", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            } else {
                SecurityPrivacyScreen()
            }
        }
    }

    if (showPairSuccessDialog) {
        AlertDialog(
            onDismissRequest = { showPairSuccessDialog = false },
            containerColor = SurfaceCard,
            icon = {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = AccentGreen,
                    modifier = Modifier.size(40.dp)
                )
            },
            title = {
                Text("Device Linked", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This handset is now paired with your AuraFind dashboard.",
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                    Surface(
                        color = SurfaceSubtle,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Server: $savedServerUrl\nID: $savedDeviceId",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = AccentBlue,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showPairSuccessDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Done", fontWeight = FontWeight.SemiBold, color = Color.Black)
                }
            }
        )
    }

    if (showConfigDialog) {
        var inputUrl by remember { mutableStateOf(savedServerUrl) }
        var inputUser by remember { mutableStateOf(prefs.getString("username", "admin") ?: "admin") }
        var inputPass by remember { mutableStateOf(prefs.getString("password", "admin") ?: "admin") }

        AlertDialog(
            onDismissRequest = { showConfigDialog = false },
            containerColor = SurfaceCard,
            title = {
                Text("Server & Account", color = TextPrimary, fontWeight = FontWeight.SemiBold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = inputUrl,
                        onValueChange = { inputUrl = it },
                        label = { Text("Server URL", fontSize = 12.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = inputUser,
                        onValueChange = { inputUser = it },
                        label = { Text("Username", fontSize = 12.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = inputPass,
                        onValueChange = { inputPass = it },
                        label = { Text("Password", fontSize = 12.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        prefs.edit()
                            .putString("server_url", inputUrl.trim())
                            .putString("username", inputUser.trim())
                            .putString("password", inputPass.trim())
                            .apply()
                        savedServerUrl = inputUrl.trim()
                        NetworkUtils.setServerUrl(inputUrl.trim())
                        showConfigDialog = false
                        autoPairToServer(inputUrl.trim(), inputUser.trim(), inputPass.trim())
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Save & Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfigDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceSubtle.copy(alpha = 0.65f))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
