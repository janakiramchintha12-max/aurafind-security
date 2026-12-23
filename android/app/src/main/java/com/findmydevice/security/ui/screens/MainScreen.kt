package com.findmydevice.security.ui.screens

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.findmydevice.security.data.network.ApiService
import com.findmydevice.security.data.network.AutoPairRequest
import com.findmydevice.security.data.network.StatusUpdateRequest
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import com.findmydevice.security.service.AuraFindDeviceAdminReceiver
import com.findmydevice.security.service.LocationService
import com.findmydevice.security.util.AppLockManager
import com.findmydevice.security.util.AudioAlarmManager
import com.findmydevice.security.util.NetworkUtils
import com.findmydevice.security.util.PrivacyManager
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch

private object DaylightPalette {
    val Canvas = Color(0xFFF4F6FB)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFF8FAFC)
    val Border = Color(0xFFE2E8F0)
    val TextPrimary = Color(0xFF0F172A)
    val TextSecondary = Color(0xFF475569)
    val TextMuted = Color(0xFF64748B)
    val Indigo = Color(0xFF4F46E5)
    val IndigoSoft = Color(0xFFEEF2FF)
    val Emerald = Color(0xFF059669)
    val EmeraldSoft = Color(0xFFECFDF5)
    val Rose = Color(0xFFE11D48)
    val RoseSoft = Color(0xFFFFF1F2)
    val Amber = Color(0xFFD97706)
    val AmberSoft = Color(0xFFFFFBEB)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var hasUninstallPassword by remember { mutableStateOf(AppLockManager.hasPassword(context)) }

    val prefs = remember { context.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE) }
    var savedDeviceId by remember { mutableStateOf(prefs.getString("device_id", null)) }
    var savedDeviceToken by remember { mutableStateOf(prefs.getString("device_token", null)) }
    var savedServerUrl by remember {
        mutableStateOf(prefs.getString("server_url", NetworkUtils.BASE_URL) ?: NetworkUtils.BASE_URL)
    }

    var isLocationPaused by remember { mutableStateOf(PrivacyManager.isLocationPaused(context)) }
    var locationStateLabel by remember { mutableStateOf(PrivacyManager.getLocationState(context)) }
    var chargerGuardEnabled by remember { mutableStateOf(prefs.getBoolean("charger_guard_enabled", false)) }
    var isSyncing by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(if (savedDeviceId != null) "Connected" else "Standby") }

    var showServerDialog by remember { mutableStateOf(false) }
    var serverUrlInput by remember { mutableStateOf(savedServerUrl) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showDisableUninstallDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }

    var isAdminActive by remember { mutableStateOf(AppLockManager.isDeviceAdminActive(context)) }

    // Refresh Device Admin status on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAdminActive = AppLockManager.isDeviceAdminActive(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun createApiService(url: String): ApiService {
        val baseUrl = if (url.endsWith("/")) url else "$url/"
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }

    fun startForegroundTracking() {
        val intent = Intent(context, LocationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun performPairing(targetServerUrl: String) {
        coroutineScope.launch {
            isSyncing = true
            statusText = "Connecting..."
            try {
                NetworkUtils.setServerUrl(targetServerUrl)
                val user = prefs.getString("username", "admin") ?: "admin"
                val pass = prefs.getString("password", "janaki@12") ?: "janaki@12"
                val req = AutoPairRequest(
                    username = user,
                    password = pass,
                    device_name = NetworkUtils.getHardwareDeviceName(),
                    device_model = Build.MODEL ?: "Android Handset",
                    android_version = Build.VERSION.RELEASE ?: "14.0",
                    app_version = "1.0.0"
                )
                val response = createApiService(targetServerUrl).autoPair(req)
                val body = response.body()
                if (response.isSuccessful && body != null) {
                    prefs.edit()
                        .putString("device_id", body.device_id)
                        .putString("device_token", body.device_token)
                        .putString("server_url", targetServerUrl)
                        .apply()
                    savedDeviceId = body.device_id
                    savedDeviceToken = body.device_token
                    savedServerUrl = targetServerUrl
                    statusText = "Connected"
                    startForegroundTracking()
                    Toast.makeText(context, "Device linked securely", Toast.LENGTH_SHORT).show()
                } else {
                    statusText = "Link failed (${response.code()})"
                    Toast.makeText(context, "Link failed: ${response.code()}", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                statusText = "Network error"
                Toast.makeText(context, "Connection error: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                isSyncing = false
            }
        }
    }

    fun startQrScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(context, options)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue?.trim() ?: return@addOnSuccessListener
                try {
                    if (rawValue.startsWith("{")) {
                        val json = JSONObject(rawValue)
                        val devId = json.optString("device_id", "")
                        val devTok = json.optString("device_token", "")
                        val srv = json.optString("server_url", savedServerUrl).ifBlank { savedServerUrl }
                        if (devId.isNotEmpty() && devTok.isNotEmpty()) {
                            NetworkUtils.setServerUrl(srv)
                            prefs.edit()
                                .putString("device_id", devId)
                                .putString("device_token", devTok)
                                .putString("server_url", srv)
                                .apply()
                            savedDeviceId = devId
                            savedDeviceToken = devTok
                            savedServerUrl = srv
                            statusText = "Connected"
                            startForegroundTracking()
                            Toast.makeText(context, "Paired via QR code", Toast.LENGTH_SHORT).show()
                            return@addOnSuccessListener
                        }
                    } else if (rawValue.startsWith("aurafind://pair")) {
                        val uri = Uri.parse(rawValue)
                        val server = uri.getQueryParameter("server") ?: savedServerUrl
                        val devId = uri.getQueryParameter("device_id") ?: ""
                        val devTok = uri.getQueryParameter("token") ?: ""
                        if (devId.isNotEmpty() && devTok.isNotEmpty()) {
                            NetworkUtils.setServerUrl(server)
                            prefs.edit()
                                .putString("device_id", devId)
                                .putString("device_token", devTok)
                                .putString("server_url", server)
                                .apply()
                            savedDeviceId = devId
                            savedDeviceToken = devTok
                            savedServerUrl = server
                            statusText = "Connected"
                            startForegroundTracking()
                            Toast.makeText(context, "Paired via QR code", Toast.LENGTH_SHORT).show()
                            return@addOnSuccessListener
                        }
                        performPairing(server)
                        return@addOnSuccessListener
                    }
                    performPairing(savedServerUrl)
                } catch (e: Exception) {
                    Toast.makeText(context, "Invalid QR payload: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, "Scanner error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    fun syncNow() {
        val devId = savedDeviceId
        val devTok = savedDeviceToken
        if (devId == null || devTok == null) {
            Toast.makeText(context, "Link device first", Toast.LENGTH_SHORT).show()
            return
        }
        coroutineScope.launch {
            isSyncing = true
            try {
                NetworkUtils.setServerUrl(savedServerUrl)
                val statusReq = StatusUpdateRequest(
                    device_name = NetworkUtils.getHardwareDeviceName(),
                    device_model = Build.MODEL ?: "Android Handset",
                    android_version = Build.VERSION.RELEASE ?: "14.0",
                    network_type = NetworkUtils.getNetworkType(context),
                    wifi_status = NetworkUtils.isWifiConnected(context),
                    sim_status = NetworkUtils.isSimPresent(context),
                    sim_number = NetworkUtils.getSimPhoneNumber(context),
                    gps_status = NetworkUtils.isGpsEnabled(context)
                )
                val resp = createApiService(savedServerUrl).updateDeviceStatus(devId, devTok, statusReq)
                statusText = if (resp.isSuccessful) "Synced" else "Sync failed (${resp.code()})"
                Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                statusText = "Sync error"
                Toast.makeText(context, "Sync error: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                isSyncing = false
            }
        }
    }

    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val isIgnoringBatteryOpt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        powerManager.isIgnoringBatteryOptimizations(context.packageName)
    } else true
    val isSimPresent = NetworkUtils.isSimPresent(context)
    val isGpsEnabled = NetworkUtils.isGpsEnabled(context)

    Scaffold(
        containerColor = DaylightPalette.Canvas,
        topBar = {
            Surface(
                color = DaylightPalette.Surface,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, DaylightPalette.Border)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(DaylightPalette.Indigo),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "AuraFind",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "AuraFind",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DaylightPalette.TextPrimary
                                )
                                Text(
                                    text = "Device Security Console",
                                    fontSize = 12.sp,
                                    color = DaylightPalette.TextMuted
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "Menu",
                                        tint = DaylightPalette.TextSecondary
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (hasUninstallPassword) "Change Uninstall Password" else "Set Uninstall Password") },
                                        onClick = {
                                            showOverflowMenu = false
                                            showChangePasswordDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Server Endpoint") },
                                        onClick = {
                                            showOverflowMenu = false
                                            serverUrlInput = savedServerUrl
                                            showServerDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Reset SIM Alert") },
                                        onClick = {
                                            showOverflowMenu = false
                                            NetworkUtils.resetSimSwappedState(context)
                                            Toast.makeText(context, "SIM alert state reset", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Segmented Tab Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(DaylightPalette.Canvas)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val tabs = listOf("Overview", "Privacy Controls")
                        tabs.forEachIndexed { idx, title ->
                            val selected = selectedTab == idx
                            Surface(
                                onClick = { selectedTab = idx },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(9.dp),
                                color = if (selected) DaylightPalette.Surface else Color.Transparent,
                                shadowElevation = if (selected) 1.dp else 0.dp
                            ) {
                                Text(
                                    text = title,
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    textAlign = TextAlign.Center,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) DaylightPalette.Indigo else DaylightPalette.TextMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        if (selectedTab == 1) {
            Box(modifier = Modifier.padding(padding)) {
                SecurityPrivacyScreen()
            }
        } else {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Hero Status Card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = DaylightPalette.Surface,
                    border = BorderStroke(1.dp, DaylightPalette.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val connected = savedDeviceId != null
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(if (connected) DaylightPalette.Emerald else DaylightPalette.Amber)
                                )
                                Text(
                                    text = if (connected) "Protection Active" else "Not Linked",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DaylightPalette.TextPrimary
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (savedDeviceId != null) DaylightPalette.EmeraldSoft else DaylightPalette.AmberSoft
                            ) {
                                Text(
                                    text = statusText,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (savedDeviceId != null) DaylightPalette.Emerald else DaylightPalette.Amber
                                )
                            }
                        }

                        Text(
                            text = if (savedDeviceId != null) {
                                "Device: ${NetworkUtils.getHardwareDeviceName()}  •  ID ${savedDeviceId?.take(8)}"
                            } else {
                                "Scan the pairing QR from your web console or auto-connect to start telemetry."
                            },
                            fontSize = 13.sp,
                            color = DaylightPalette.TextSecondary,
                            lineHeight = 18.sp
                        )

                        // Charger-Unplug Theft Guard Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = DaylightPalette.SurfaceMuted,
                            border = BorderStroke(1.dp, DaylightPalette.Border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Charger-Unplug Theft Guard",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DaylightPalette.TextPrimary
                                    )
                                    Text(
                                        text = "Sounds alarm & captures evidence if unplugged while locked",
                                        fontSize = 12.sp,
                                        color = DaylightPalette.TextMuted
                                    )
                                }
                                Switch(
                                    checked = chargerGuardEnabled,
                                    onCheckedChange = { enabled ->
                                        chargerGuardEnabled = enabled
                                        prefs.edit().putBoolean("charger_guard_enabled", enabled).apply()
                                        Toast.makeText(
                                            context,
                                            if (enabled) "Charger-Unplug Guard armed" else "Charger-Unplug Guard disarmed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { startQrScan() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Indigo)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Scan QR", fontWeight = FontWeight.SemiBold)
                            }

                            OutlinedButton(
                                onClick = {
                                    if (savedDeviceId != null) syncNow() else performPairing(savedServerUrl)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DaylightPalette.Border),
                                enabled = !isSyncing
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = DaylightPalette.TextPrimary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (savedDeviceId != null) "Sync Now" else "Auto Link",
                                    color = DaylightPalette.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                // Uninstall Lock & App Lock Card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = DaylightPalette.Surface,
                    border = BorderStroke(1.dp, DaylightPalette.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isAdminActive) DaylightPalette.EmeraldSoft else DaylightPalette.RoseSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = if (isAdminActive) DaylightPalette.Emerald else DaylightPalette.Rose,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Uninstall Lock Protection",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DaylightPalette.TextPrimary
                                    )
                                    Text(
                                        text = if (isAdminActive) {
                                            "Active — Password required before uninstall"
                                        } else {
                                            "Inactive — Enable to block unauthorized deletion"
                                        },
                                        fontSize = 12.sp,
                                        color = DaylightPalette.TextMuted
                                    )
                                }
                            }
                        }

                        if (!isAdminActive) {
                            Button(
                                onClick = {
                                    if (!AppLockManager.hasPassword(context)) {
                                        showChangePasswordDialog = true
                                        Toast.makeText(context, "Set an Uninstall Lock password first", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val component = ComponentName(context, AuraFindDeviceAdminReceiver::class.java)
                                        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                                            putExtra(
                                                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                                "Prevents unauthorized removal of AuraFind without your Uninstall Lock password."
                                            )
                                        }
                                        context.startActivity(intent)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Emerald)
                            ) {
                                Text("Enable Uninstall Lock", fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (!AppLockManager.hasPassword(context)) {
                                            showChangePasswordDialog = true
                                            Toast.makeText(context, "Set an Uninstall Lock password first", Toast.LENGTH_SHORT).show()
                                        } else {
                                            showDisableUninstallDialog = true
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, DaylightPalette.Rose.copy(alpha = 0.4f))
                                ) {
                                    Text(
                                        text = "Disable Uninstall Lock",
                                        color = DaylightPalette.Rose,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { showChangePasswordDialog = true },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, DaylightPalette.Border)
                                ) {
                                    Text(
                                        text = "Change Lock",
                                        color = DaylightPalette.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                // Bento 2-Column Telemetry Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TelemetryTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.LocationOn,
                        title = "GPS Tracking",
                        value = if (isLocationPaused) "Paused" else if (isGpsEnabled) "Active" else "GPS Off",
                        accentColor = if (isLocationPaused) DaylightPalette.Amber else if (isGpsEnabled) DaylightPalette.Emerald else DaylightPalette.Rose,
                        accentBg = if (isLocationPaused) DaylightPalette.AmberSoft else if (isGpsEnabled) DaylightPalette.EmeraldSoft else DaylightPalette.RoseSoft
                    )
                    TelemetryTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Phone,
                        title = "SIM & Network",
                        value = if (isSimPresent) NetworkUtils.getNetworkType(context) else "No SIM",
                        accentColor = if (isSimPresent) DaylightPalette.Indigo else DaylightPalette.Rose,
                        accentBg = if (isSimPresent) DaylightPalette.IndigoSoft else DaylightPalette.RoseSoft
                    )
                }

                // Quick Actions Card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = DaylightPalette.Surface,
                    border = BorderStroke(1.dp, DaylightPalette.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Quick Security Controls",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = DaylightPalette.TextPrimary
                        )

                        // Location Pause Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = DaylightPalette.SurfaceMuted,
                            border = BorderStroke(1.dp, DaylightPalette.Border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Pause Location Sharing",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DaylightPalette.TextPrimary
                                    )
                                    Text(
                                        text = "State: $locationStateLabel",
                                        fontSize = 12.sp,
                                        color = DaylightPalette.TextMuted
                                    )
                                }
                                Switch(
                                    checked = isLocationPaused,
                                    onCheckedChange = { willPause ->
                                        isLocationPaused = willPause
                                        coroutineScope.launch {
                                            PrivacyManager.setLocationPaused(
                                                context,
                                                willPause,
                                                null,
                                                savedDeviceId,
                                                savedDeviceToken
                                            )
                                            locationStateLabel = PrivacyManager.getLocationState(context)
                                        }
                                    }
                                )
                            }
                        }

                        // Charger-Unplug Theft Guard Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = DaylightPalette.SurfaceMuted,
                            border = BorderStroke(1.dp, DaylightPalette.Border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Charger-Unplug Theft Guard",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DaylightPalette.TextPrimary
                                    )
                                    Text(
                                        text = "Sounds alarm & captures evidence if unplugged while locked",
                                        fontSize = 12.sp,
                                        color = DaylightPalette.TextMuted
                                    )
                                }
                                Switch(
                                    checked = chargerGuardEnabled,
                                    onCheckedChange = { enabled ->
                                        chargerGuardEnabled = enabled
                                        prefs.edit().putBoolean("charger_guard_enabled", enabled).apply()
                                        Toast.makeText(
                                            context,
                                            if (enabled) "Charger-Unplug Guard armed" else "Charger-Unplug Guard disarmed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    AudioAlarmManager.playAlarm(context, 5)
                                    Toast.makeText(context, "Playing 5s alarm test", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DaylightPalette.Border)
                            ) {
                                Icon(
                                    Icons.Default.Notifications,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = DaylightPalette.Indigo
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Test Alarm", color = DaylightPalette.TextPrimary, fontSize = 13.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isIgnoringBatteryOpt) {
                                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        context.startActivity(intent)
                                    } else {
                                        Toast.makeText(context, "Background mode already unrestricted", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DaylightPalette.Border)
                            ) {
                                Icon(
                                    if (isIgnoringBatteryOpt) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isIgnoringBatteryOpt) DaylightPalette.Emerald else DaylightPalette.Amber
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isIgnoringBatteryOpt) "Battery OK" else "Fix Battery",
                                    color = DaylightPalette.TextPrimary,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        if (!Settings.canDrawOverlays(context)) {
                            OutlinedButton(
                                onClick = {
                                    val overlayIntent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(overlayIntent)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DaylightPalette.Amber.copy(alpha = 0.5f))
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = DaylightPalette.Amber
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Enable Display Over Apps (Required for Lost Mode)",
                                    color = DaylightPalette.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (savedDeviceId == null) {
                                    Toast.makeText(context, "Link device first to send demo evidence", Toast.LENGTH_SHORT).show()
                                } else {
                                    startForegroundTracking()
                                    val demoIntent = Intent("com.findmydevice.security.ACTION_STAGE_DEMO").apply {
                                        setPackage(context.packageName)
                                    }
                                    context.sendBroadcast(demoIntent)
                                    Toast.makeText(
                                        context,
                                        "Stage Demo triggered: capturing photo + 8s video to Evidence Vault",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Indigo)
                        ) {
                            Text("Run TechFest Stage Demo (Photo + Video)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }

                // Silent Notification Notice
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = DaylightPalette.IndigoSoft,
                    border = BorderStroke(1.dp, DaylightPalette.Indigo.copy(alpha = 0.2f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = DaylightPalette.Indigo,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Notifications are silenced. AuraFind runs quietly in the background.",
                            fontSize = 12.sp,
                            color = DaylightPalette.TextPrimary
                        )
                    }
                }
            }
        }
    }

    // Server URL Dialog
    if (showServerDialog) {
        AlertDialog(
            onDismissRequest = { showServerDialog = false },
            containerColor = DaylightPalette.Surface,
            title = { Text("Server Endpoint", color = DaylightPalette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = serverUrlInput,
                    onValueChange = { serverUrlInput = it },
                    label = { Text("Backend URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = serverUrlInput.trim().trimEnd('/')
                        if (cleaned.isNotEmpty()) {
                            prefs.edit().putString("server_url", cleaned).apply()
                            savedServerUrl = cleaned
                            NetworkUtils.setServerUrl(cleaned)
                        }
                        showServerDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Indigo)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showServerDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Set / Change Uninstall Password Dialog
    if (showChangePasswordDialog) {
        ChangePasswordDialog(
            onDismiss = { showChangePasswordDialog = false },
            onPasswordChanged = {
                hasUninstallPassword = AppLockManager.hasPassword(context)
                showChangePasswordDialog = false
                Toast.makeText(context, "Uninstall Lock password saved", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // Disable Uninstall Lock Dialog (requires App Lock password)
    if (showDisableUninstallDialog) {
        DisableUninstallLockDialog(
            onDismiss = { showDisableUninstallDialog = false },
            onDisabled = {
                isAdminActive = AppLockManager.isDeviceAdminActive(context)
                showDisableUninstallDialog = false
                Toast.makeText(context, "Uninstall lock disabled. You can now uninstall the app.", Toast.LENGTH_LONG).show()
            }
        )
    }
}

@Composable
private fun TelemetryTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    accentColor: Color,
    accentBg: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = DaylightPalette.Surface,
        border = BorderStroke(1.dp, DaylightPalette.Border)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
            }
            Column {
                Text(text = title, fontSize = 12.sp, color = DaylightPalette.TextMuted)
                Text(
                    text = value,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = DaylightPalette.TextPrimary
                )
            }
        }
    }
}

@Composable
private fun AppLockGateScreen(
    isSetupMode: Boolean,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = DaylightPalette.Canvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = DaylightPalette.Surface,
                border = BorderStroke(1.dp, DaylightPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(DaylightPalette.IndigoSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "App Lock",
                            tint = DaylightPalette.Indigo,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (isSetupMode) "Create App Lock Password" else "Unlock AuraFind",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = DaylightPalette.TextPrimary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (isSetupMode) {
                                "This password protects access to AuraFind and is required before uninstalling."
                            } else {
                                "Enter your App Lock password to access device security controls."
                            },
                            fontSize = 13.sp,
                            color = DaylightPalette.TextMuted,
                            textAlign = TextAlign.Center
                        )
                    }

                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorMessage = null
                        },
                        label = { Text(if (isSetupMode) "New Password (min 4 chars)" else "Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    if (isSetupMode) {
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                errorMessage = null
                            },
                            label = { Text("Confirm Password") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "Hide password" else "Show password", fontSize = 12.sp)
                        }
                    }

                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            color = DaylightPalette.Rose,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Button(
                        onClick = {
                            if (isSetupMode) {
                                when {
                                    password.length < 4 -> errorMessage = "Password must be at least 4 characters"
                                    password != confirmPassword -> errorMessage = "Passwords do not match"
                                    else -> {
                                        AppLockManager.setPassword(context, password)
                                        onUnlocked()
                                    }
                                }
                            } else {
                                if (AppLockManager.verifyPassword(context, password)) {
                                    onUnlocked()
                                } else {
                                    errorMessage = "Incorrect password"
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Indigo)
                    ) {
                        Text(
                            text = if (isSetupMode) "Save & Unlock" else "Unlock",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangePasswordDialog(
    onDismiss: () -> Unit,
    onPasswordChanged: () -> Unit
) {
    val context = LocalContext.current
    val hasExisting = remember { AppLockManager.hasPassword(context) }
    var currentPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var confirmPw by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DaylightPalette.Surface,
        title = {
            Text(
                if (hasExisting) "Change Uninstall Password" else "Set Uninstall Password",
                color = DaylightPalette.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasExisting) {
                    OutlinedTextField(
                        value = currentPw,
                        onValueChange = { currentPw = it; errorMsg = null },
                        label = { Text("Current Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = newPw,
                    onValueChange = { newPw = it; errorMsg = null },
                    label = { Text("New Password (min 4 chars)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPw,
                    onValueChange = { confirmPw = it; errorMsg = null },
                    label = { Text("Confirm New Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg != null) {
                    Text(errorMsg!!, color = DaylightPalette.Rose, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        hasExisting && !AppLockManager.verifyPassword(context, currentPw) -> errorMsg = "Current password is incorrect"
                        newPw.length < 4 -> errorMsg = "New password must be at least 4 characters"
                        newPw != confirmPw -> errorMsg = "New passwords do not match"
                        else -> {
                            AppLockManager.setPassword(context, newPw)
                            onPasswordChanged()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Indigo)
            ) {
                Text(if (hasExisting) "Update" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun DisableUninstallLockDialog(
    onDismiss: () -> Unit,
    onDisabled: () -> Unit
) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DaylightPalette.Surface,
        title = { Text("Disable Uninstall Lock", color = DaylightPalette.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter your Uninstall Lock password to remove Device Admin protection and allow uninstalling AuraFind.",
                    fontSize = 13.sp,
                    color = DaylightPalette.TextSecondary
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; errorMsg = null },
                    label = { Text("Uninstall Lock Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg != null) {
                    Text(errorMsg!!, color = DaylightPalette.Rose, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (AppLockManager.verifyPassword(context, password)) {
                        val removed = AppLockManager.removeDeviceAdmin(context)
                        if (removed) {
                            onDisabled()
                        } else {
                            errorMsg = "Could not remove Device Admin"
                        }
                    } else {
                        errorMsg = "Incorrect password"
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = DaylightPalette.Rose)
            ) {
                Text("Unlock & Disable")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
