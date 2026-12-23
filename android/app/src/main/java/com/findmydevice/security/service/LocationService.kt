package com.findmydevice.security.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.findmydevice.security.data.network.ApiService
import com.findmydevice.security.data.network.AutoPairRequest
import com.findmydevice.security.data.network.CommandResultRequest
import com.findmydevice.security.data.network.SnapshotCreateRequest
import com.findmydevice.security.data.network.StatusUpdateRequest
import com.findmydevice.security.data.repository.LocationRepository
import com.findmydevice.security.offline.OfflineSafetyCoordinator
import com.findmydevice.security.ui.LostModeOverlayActivity
import com.findmydevice.security.util.AudioAlarmManager
import com.findmydevice.security.util.NetworkUtils
import com.findmydevice.security.util.PrivacyManager
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import android.content.SharedPreferences
import android.util.Log
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import okhttp3.*
import java.util.concurrent.TimeUnit

class LocationService : Service() {

    companion object {
        private const val TAG = "LocationService"
        const val PERMANENT_DEVICE_ID = "67bfe7a4-2b79-4bde-958a-2dd15529ee30"
        const val PERMANENT_DEVICE_TOKEN = "d08a8f7f-ec74-4055-90d0-8a4d302e066f"
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var repository: LocationRepository
    private lateinit var offlineCoordinator: OfflineSafetyCoordinator
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var lostModeWakeLock: android.os.PowerManager.WakeLock? = null

    // Permanent 24/7 Global Cloud Host
    private val CLOUD_BASE_URL = "https://aurafind-security-fzux.onrender.com/"
    private var apiService: ApiService? = null

    private var trackingMode = "NORMAL"
    private var isServiceRunning = false
    private var lastSimState = true
    private var lastLat = 13.94978
    private var lastLng = 79.34332

    // Re-surface BOTH Lock-Screen Activity and Overlay when screen wakes/locks while lost mode is active
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val prefs = applicationContext.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("is_lost_mode", false)) {
                acquireLostModeWakeLock()
                val lostPhone = prefs.getString("lost_mode_phone", "9014811203")?.ifBlank { "9014811203" } ?: "9014811203"
                val lostMsg   = prefs.getString("lost_mode_msg", "This device is reported LOST or STOLEN. Please contact the owner.") ?: ""
                val lostKey   = prefs.getString("lost_mode_key", "944095")?.ifBlank { "944095" } ?: "944095"
                val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                val isKeyguardLocked = km?.isKeyguardLocked == true
                if (!isKeyguardLocked) {
                    com.findmydevice.security.util.LostModeOverlayManager.show(applicationContext, lostPhone, lostMsg, lostKey)
                }
                val relaunch = Intent(applicationContext, LostModeOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("EMERGENCY_NUMBER", lostPhone)
                    putExtra("LOST_MSG", lostMsg)
                }
                try { applicationContext.startActivity(relaunch) } catch (_: Exception) {}
            }
        }
    }

    // Instant SIM swap & SIM state change listener
    private val simStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.i(TAG, "SIM card state event: ${intent?.action}")
            val simDetails = NetworkUtils.getSimDetails(applicationContext)
            serviceScope.launch {
                try {
                    val devId = NetworkUtils.getHardwareDeviceId(applicationContext)
                    val devTok = NetworkUtils.getHardwareDeviceToken(applicationContext)
                    val currentService = apiService ?: setupActiveApiService()
                    currentService.updateDeviceStatus(
                        deviceId = devId,
                        deviceToken = devTok,
                        request = StatusUpdateRequest(
                            device_name = NetworkUtils.getHardwareDeviceName(),
                            device_model = Build.MODEL ?: "Android Handset",
                            android_version = Build.VERSION.RELEASE ?: "14",
                            battery_pct = getBatteryPercentage(),
                            is_charging = isDeviceCharging(),
                            network_type = NetworkUtils.getNetworkType(applicationContext),
                            wifi_status = NetworkUtils.isWifiConnected(applicationContext),
                            sim_status = simDetails.isSimPresent,
                            sim_number = simDetails.summary,
                            gps_status = NetworkUtils.isGpsEnabled(applicationContext),
                            tracking_mode = trackingMode,
                            camera_privacy_state = PrivacyManager.getCameraState(applicationContext),
                            microphone_privacy_state = PrivacyManager.getMicState(applicationContext),
                            location_privacy_state = PrivacyManager.getLocationState(applicationContext),
                            speaker_privacy_state = PrivacyManager.getSpeakerState(applicationContext),
                            remote_controls_state = PrivacyManager.getControlsState(applicationContext)
                        )
                    )
                    Log.i(TAG, "SIM status synced to cloud: ${simDetails.summary}")
                } catch (e: Exception) {
                    Log.w(TAG, "SIM sync ping error: ${e.message}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        NetworkUtils.init(applicationContext)
        setupActiveApiService()
        acquireWakeLock()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        offlineCoordinator = OfflineSafetyCoordinator(applicationContext)
        offlineCoordinator.start()

        setupLocationCallback()

        // Register SCREEN_ON / SCREEN_OFF receiver so lost mode overlay re-surfaces immediately
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenStateReceiver, filter)

        val simFilter = IntentFilter().apply {
            addAction("android.intent.action.SIM_STATE_CHANGED")
            addAction("android.telephony.action.SIM_CARD_STATE_CHANGED")
            addAction("android.telephony.action.SIM_APPLICATION_STATE_CHANGED")
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }
        try {
            registerReceiver(simStateReceiver, simFilter)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register simStateReceiver: ${e.message}")
        }

        val preOfflineFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SHUTDOWN)
            addAction("android.intent.action.QUICKBOOT_POWEROFF")
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction("com.findmydevice.security.ACTION_STAGE_DEMO")
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(preOfflineReceiver, preOfflineFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(preOfflineReceiver, preOfflineFilter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register preOfflineReceiver: ${e.message}")
        }
    }

    @Volatile
    private var lastPreOfflineCaptureMs: Long = 0L

    private val preOfflineReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_SHUTDOWN, "android.intent.action.QUICKBOOT_POWEROFF" -> {
                    triggerPreOfflineCapture("DEVICE_SHUTDOWN")
                }
                Intent.ACTION_BATTERY_LOW -> {
                    triggerPreOfflineCapture("BATTERY_LOW")
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
                    val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                    val isCharging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == android.os.BatteryManager.BATTERY_STATUS_FULL
                    val pct = if (scale > 0) (level * 100f / scale) else 100f
                    if (!isCharging && level >= 0 && pct <= 12f) {
                        triggerPreOfflineCapture("CRITICAL_BATTERY_${pct.toInt()}%")
                    }
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val turningOn = intent.getBooleanExtra("state", false)
                    if (turningOn) {
                        triggerPreOfflineCapture("AIRPLANE_MODE_ON")
                    }
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    val prefs = getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                    val guardOn = prefs.getBoolean("charger_guard_enabled", false)
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                    if (guardOn && (km?.isKeyguardLocked == true)) {
                        if (!PrivacyManager.isSpeakerPaused(applicationContext)) {
                            AudioAlarmManager.playAlarm(applicationContext, 6)
                        }
                        triggerPreOfflineCapture("CHARGER_UNPLUGGED_LOCKED")
                    }
                }
                "com.findmydevice.security.ACTION_STAGE_DEMO" -> {
                    lastPreOfflineCaptureMs = 0L
                    triggerPreOfflineCapture("STAGE_DEMO")
                }
            }
        }
    }

    private fun triggerPreOfflineCapture(reason: String) {
        val now = System.currentTimeMillis()
        val cooldownMs = if (reason == "DEVICE_SHUTDOWN") 10_000L else 600_000L
        if (now - lastPreOfflineCaptureMs < cooldownMs) return
        lastPreOfflineCaptureMs = now

        val prefs = getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
        val devId = prefs.getString("device_id", null) ?: return
        val devTok = prefs.getString("device_token", null) ?: return
        val svc = apiService ?: setupActiveApiService()

        Log.w(TAG, "[PreOffline] Triggering emergency evidence capture ($reason)")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForegroundServiceNotification(
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        }
        serviceScope.launch(Dispatchers.IO) {
            try {
                if (!PrivacyManager.isCameraPaused(applicationContext)) {
                    com.findmydevice.security.util.CameraStreamManager.captureSnapshot(
                        applicationContext, svc, devId, devTok, "FRONT"
                    )
                    delay(1800L)
                    if (!PrivacyManager.isMicPaused(applicationContext)) {
                        com.findmydevice.security.util.HdVideoRecorder.startRecording(
                            applicationContext, svc, devId, devTok, "FRONT", 8
                        )
                    }
                } else if (!PrivacyManager.isMicPaused(applicationContext)) {
                    com.findmydevice.security.util.HdAudioRecorder.startRecording(
                        applicationContext, svc, devId, devTok, 8
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "[PreOffline] Capture error: ${e.message}")
            }
        }
    }

    private fun acquireWakeLock() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wakeLock = powerManager.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AuraFind::PermanentSyncLock").apply {
                acquire(24 * 60 * 60 * 1000L) // 24 hours lock
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun acquireLostModeWakeLock() {
        try {
            if (lostModeWakeLock == null || !lostModeWakeLock!!.isHeld) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                @Suppress("DEPRECATION")
                lostModeWakeLock = powerManager.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    android.os.PowerManager.ON_AFTER_RELEASE,
                    "AuraFind::LostModePermanentScreenLock"
                ).apply {
                    acquire(24 * 60 * 60 * 1000L)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun releaseLostModeWakeLock() {
        try {
            if (lostModeWakeLock?.isHeld == true) {
                lostModeWakeLock?.release()
            }
            lostModeWakeLock = null
        } catch (e: Exception) {}
    }

    private fun setupActiveApiService(): ApiService {
        val okHttpClient = okhttp3.OkHttpClient.Builder()
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        val baseUrl = NetworkUtils.BASE_URL
        val retrofit = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
        val service = retrofit.create(ApiService::class.java)
        apiService = service
        repository = LocationRepository(applicationContext, service)
        return service
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isServiceRunning) {
            isServiceRunning = true
            startForegroundServiceNotification()
            requestLocationUpdates()
            startHeartbeatAndCommandPollLoop()
        }

        intent?.getStringExtra("MODE")?.let { newMode ->
            if (newMode != trackingMode) {
                trackingMode = newMode
                requestLocationUpdates()
            }
        }

        intent?.getStringExtra("COMMAND_TYPE")?.let { cmdType ->
            serviceScope.launch {
                val currentService = apiService ?: setupActiveApiService()
                val prefs = applicationContext.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                val devId = prefs.getString("device_id", null)
                val devTok = prefs.getString("device_token", null)
                if (!devId.isNullOrBlank() && !devTok.isNullOrBlank()) {
                    executeRemoteCommand(currentService, devId, devTok, "local_${System.currentTimeMillis()}", cmdType, intent.getStringExtra("PAYLOAD"))
                }
            }
        }

        return START_STICKY
    }

    private fun startForegroundServiceNotification(additionalFgsTypes: Int = 0) {
        val channelId = "aurafind_silent_bg"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "AuraFind Background",
                NotificationManager.IMPORTANCE_NONE
            ).apply {
                description = "Silent background service"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("")
            .setContentText("")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setSound(null)
            .setVibrate(null)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var activeTypes = additionalFgsTypes
            if (com.findmydevice.security.util.RealtimeMediaStreamer.isCameraStreamActive()) {
                activeTypes = activeTypes or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (com.findmydevice.security.util.RealtimeMediaStreamer.isAudioStreamActive()) {
                activeTypes = activeTypes or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (com.findmydevice.security.util.RealtimeMediaStreamer.isScreenMirrorActive()) {
                activeTypes = activeTypes or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            val combinedType = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or activeTypes
            try {
                startForeground(1001, notification, combinedType)
            } catch (e: Exception) {
                try {
                    startForeground(1001, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                } catch (e2: Exception) {
                    Log.w(TAG, "Foreground service elevation skipped: ${e2.message}")
                }
            }
        } else {
            startForeground(1001, notification)
        }
    }

    private fun setupLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (PrivacyManager.isLocationPaused(applicationContext)) {
                    // Location telemetry is paused by device user
                    return
                }
                val loc = result.lastLocation ?: return
                lastLat = loc.latitude
                lastLng = loc.longitude
                offlineCoordinator.updateCoordinates(loc.latitude, loc.longitude)
                val batteryPct = getBatteryPercentage()

                serviceScope.launch {
                    repository.recordLocation(
                        lat = loc.latitude,
                        lng = loc.longitude,
                        accuracy = loc.accuracy,
                        batteryPct = batteryPct,
                        provider = loc.provider ?: "gps_satellite"
                    )
                    repository.syncPendingLocations()
                }
            }
        }
    }

    private fun requestLocationUpdates() {
        try {
            fusedLocationClient.removeLocationUpdates(locationCallback)

            val interval = if (trackingMode == "HIGH_ACCURACY") 2_000L else 5_000L
            val fastestInterval = if (trackingMode == "HIGH_ACCURACY") 1_000L else 2_000L

            val locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                interval
            ).apply {
                setMinUpdateIntervalMillis(fastestInterval)
                setWaitForAccurateLocation(true)
                setGranularity(com.google.android.gms.location.Granularity.GRANULARITY_FINE)
            }.build()

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
        } catch (e: SecurityException) {
            e.printStackTrace()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private var controlWebSocket: WebSocket? = null
    private var controlHttpClient: OkHttpClient? = null
    @Volatile
    private var isControlWsConnected = false
    private var controlPingJob: Job? = null

    private fun ensureControlWebSocket(deviceId: String, deviceToken: String, service: ApiService) {
        if (isControlWsConnected && controlWebSocket != null) return
        try {
            val baseClean = NetworkUtils.BASE_URL.trimEnd('/')
            val wsBase = baseClean.replace("http://", "ws://").replace("https://", "wss://")
            val wsUrl = "$wsBase/api/v1/ws?device_id=$deviceId&device_token=$deviceToken"
            if (controlHttpClient == null) {
                controlHttpClient = OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS)
                    .writeTimeout(6, TimeUnit.SECONDS)
                    .pingInterval(15, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build()
            }
            val req = Request.Builder().url(wsUrl).build()
            controlWebSocket = controlHttpClient?.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    isControlWsConnected = true
                    Log.i(TAG, "[ControlWS] Real-time sub-50ms push channel connected.")
                    // Send application-level text "ping" every 10s to keep Render/Cloudflare WS alive
                    controlPingJob?.cancel()
                    controlPingJob = serviceScope.launch {
                        while (isActive && isControlWsConnected) {
                            delay(10_000L)
                            try {
                                webSocket.send("ping")
                            } catch (_: Exception) {
                                break
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text == "pong") return
                    try {
                        val json = org.json.JSONObject(text)
                        if (json.optString("event") == "REMOTE_COMMAND") {
                            val cmdId = json.getString("command_id")
                            val cmdType = json.getString("command_type")
                            val payload = if (json.has("payload") && !json.isNull("payload")) json.getString("payload") else null
                            Log.i(TAG, "[ControlWS] Instant push received: $cmdType")
                            serviceScope.launch {
                                executeRemoteCommand(service, deviceId, deviceToken, cmdId, cmdType, payload)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "[ControlWS] Push parse error: ${e.message}")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    isControlWsConnected = false
                    controlWebSocket = null
                    controlPingJob?.cancel()
                    Log.w(TAG, "[ControlWS] Closed ($code: $reason) — reconnecting in 2s")
                    serviceScope.launch {
                        delay(2_000L)
                        ensureControlWebSocket(deviceId, deviceToken, service)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    isControlWsConnected = false
                    controlWebSocket = null
                    controlPingJob?.cancel()
                    Log.w(TAG, "[ControlWS] Failure (${t.message}) — reconnecting in 2s")
                    serviceScope.launch {
                        delay(2_000L)
                        ensureControlWebSocket(deviceId, deviceToken, service)
                    }
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "[ControlWS] Connect error: ${e.message}")
        }
    }

    private fun startHeartbeatAndCommandPollLoop() {
        serviceScope.launch {
            var statusSyncCounter = 0

            while (isActive) {
                val currentService = apiService ?: setupActiveApiService()
                val prefs = applicationContext.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)

                // Fallback to hardware-unique permanent credentials if prefs are empty
                var devId = NetworkUtils.getHardwareDeviceId(applicationContext)
                var devTok = NetworkUtils.getHardwareDeviceToken(applicationContext)

                // Ensure credentials are always present in SharedPreferences for all other modules
                if (prefs.getString("device_id", null) != devId || prefs.getString("device_token", null) != devTok) {
                    prefs.edit()
                        .putString("device_id", devId)
                        .putString("device_token", devTok)
                        .apply()
                }

                // Maintain real-time WebSocket connection for instant sub-50ms command push
                ensureControlWebSocket(devId, devTok, currentService)

                // 1. Check Pending Commands every 1.5 seconds (resilient polling fallback)
                try {
                    val commandsRes = currentService.getPendingCommands(devId, devTok)
                    if (commandsRes.isSuccessful) {
                        commandsRes.body()?.forEach { cmd ->
                            executeRemoteCommand(currentService, devId, devTok, cmd.id, cmd.command_type, cmd.payload)
                        }
                    } else if (commandsRes.code() in listOf(401, 403, 404)) {
                        Log.w(TAG, "Server rejected command polling (${commandsRes.code()}). Handset is not enrolled or token invalid.")
                    }
                } catch (e: Exception) {
                    // Transient network retry
                }

                // 2. Periodic Telemetry Status & Heartbeat (every ~2.4 seconds)
                statusSyncCounter++
                if (statusSyncCounter >= 2) {
                    statusSyncCounter = 0
                    val batteryPct = getBatteryPercentage()
                    val simPresent = NetworkUtils.isSimPresent(applicationContext)
                    val simNum = NetworkUtils.getSimPhoneNumber(applicationContext)

                    try {
                        val statusRes = currentService.updateDeviceStatus(
                            deviceId = devId,
                            deviceToken = devTok,
                            request = StatusUpdateRequest(
                                device_name = NetworkUtils.getHardwareDeviceName(),
                                device_model = Build.MODEL ?: "Android Handset",
                                android_version = Build.VERSION.RELEASE ?: "14",
                                battery_pct = batteryPct,
                                is_charging = isDeviceCharging(),
                                network_type = NetworkUtils.getNetworkType(applicationContext),
                                wifi_status = NetworkUtils.isWifiConnected(applicationContext),
                                sim_status = simPresent,
                                sim_number = simNum,
                                gps_status = NetworkUtils.isGpsEnabled(applicationContext),
                                tracking_mode = trackingMode,
                                camera_privacy_state = PrivacyManager.getCameraState(applicationContext),
                                microphone_privacy_state = PrivacyManager.getMicState(applicationContext),
                                location_privacy_state = PrivacyManager.getLocationState(applicationContext),
                                speaker_privacy_state = PrivacyManager.getSpeakerState(applicationContext),
                                remote_controls_state = PrivacyManager.getControlsState(applicationContext)
                            )
                        )
                        if (!statusRes.isSuccessful && statusRes.code() in listOf(401, 403, 404)) {
                            Log.w(TAG, "Server rejected status update (${statusRes.code()}). Handset is not enrolled or token invalid.")
                        }
                    } catch (e: Exception) {
                        // Transient retry next tick
                    }

                    if (!PrivacyManager.isLocationPaused(applicationContext)) {
                        repository.syncPendingLocations()
                    }
                }

                delay(20_000L) // 20s battery-safe heartbeat (WebSocket delivers instant commands)
            }
        }
    }

    private suspend fun performAutoPair(service: ApiService, prefs: SharedPreferences): Boolean {
        return try {
            val user = prefs.getString("username", "admin") ?: "admin"
            val pass = prefs.getString("password", "janaki@12") ?: "janaki@12"
            val autoPairRes = service.autoPair(
                AutoPairRequest(
                    username = user,
                    password = pass,
                    device_name = NetworkUtils.getHardwareDeviceName(),
                    device_model = Build.MODEL ?: "Android Handset",
                    android_version = Build.VERSION.RELEASE ?: "14.0",
                    app_version = "1.0.0"
                )
            )
            if (autoPairRes.isSuccessful && autoPairRes.body() != null) {
                val body = autoPairRes.body()!!
                prefs.edit()
                    .putString("device_id", body.device_id)
                    .putString("device_token", body.device_token)
                    .apply()
                Log.i(TAG, "Permanent auto-pair refreshed successfully: ${body.device_id}")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Auto-pair error: ${e.message}")
            false
        }
    }

    private suspend fun executeRemoteCommand(
        activeService: ApiService,
        deviceId: String,
        deviceToken: String,
        commandId: String,
        commandType: String,
        payload: String?
    ) {
        var status = "EXECUTED"
        var resultText = "Command executed"

        try {
            when (commandType) {
                "LOCATE_NOW", "ENABLE_SYSTEM_LOCATION" -> {
                    if (PrivacyManager.isLocationPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Location telemetry is paused by device user"
                    } else {
                        val turnedOn = ensureSystemLocationEnabled()
                        requestLocationUpdates()
                        resultText = if (turnedOn) {
                            "System Location auto-enabled & fresh GPS fix requested"
                        } else {
                            "Fresh GPS fix requested"
                        }
                    }
                }
                "PLAY_ALARM" -> {
                    if (PrivacyManager.isSpeakerPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Loudspeaker and siren alarm is paused by device user"
                    } else {
                        AudioAlarmManager.playAlarm(applicationContext, 60)
                        resultText = "Alarm tone playing at max volume"
                    }
                }
                "STOP_ALARM" -> {
                    AudioAlarmManager.stopAlarm()
                    resultText = "Alarm tone silenced"
                }
                "SIMULATE_THEFT_DEMO" -> {
                    lastPreOfflineCaptureMs = 0L
                    triggerPreOfflineCapture("REMOTE_STAGE_DEMO")
                    resultText = "Stage demo capture triggered (front photo + video/audio)"
                }
                "SPEAK_TEXT" -> {
                    if (PrivacyManager.isSpeakerPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Loudspeaker voice output is paused by device user"
                    } else {
                        var message = "Attention. This device is reported lost or stolen. Return to owner."
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                message = json.optString("text", message)
                            }
                        } catch (e: Exception) {
                            if (!payload.isNullOrBlank()) message = payload
                        }
                        com.findmydevice.security.util.TtsManager.speak(applicationContext, message)
                        resultText = "Voice warning broadcasted: $message"
                    }
                }
                "START_CAMERA_STREAM", "START_LIVE_CAMERA" -> {
                    if (PrivacyManager.isCameraPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Camera streaming is paused by device user"
                    } else {
                        var facing = "FRONT"
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                facing = json.optString("facing", "FRONT")
                            }
                        } catch (e: Exception) {
                            if (!payload.isNullOrBlank()) facing = payload
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForegroundServiceNotification(
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                            )
                        }
                        // Stop legacy capture first to release hardware camera sensor
                        com.findmydevice.security.util.CameraStreamManager.stopStreaming()
                        // Start ultra-low-latency hardware H.264 video stream
                        com.findmydevice.security.util.RealtimeMediaStreamer.startCameraStream(
                            applicationContext, deviceId, deviceToken, facing
                        )
                        resultText = "Hardware H.264 camera streaming active on $facing camera"
                    }
                }
                "STOP_CAMERA_STREAM", "STOP_LIVE_CAMERA" -> {
                    com.findmydevice.security.util.RealtimeMediaStreamer.stopCameraStream()
                    com.findmydevice.security.util.CameraStreamManager.stopStreaming()
                    startForegroundServiceNotification()
                    resultText = "Live camera streaming stopped"
                }
                "START_AUDIO_STREAM", "START_LIVE_AUDIO" -> {
                    if (PrivacyManager.isMicPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Microphone is paused by device user"
                    } else {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForegroundServiceNotification(
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                            )
                        }
                        com.findmydevice.security.util.RealtimeMediaStreamer.startAudioStream(
                            applicationContext, deviceId, deviceToken
                        )
                        resultText = "Realtime 48kHz audio streaming online"
                    }
                }
                "STOP_AUDIO_STREAM", "STOP_LIVE_AUDIO" -> {
                    com.findmydevice.security.util.RealtimeMediaStreamer.stopAudioStream()
                    startForegroundServiceNotification()
                    resultText = "Realtime audio streaming stopped"
                }
                "RECORD_AUDIO_CLIP", "RECORD_AUDIO", "START_AUDIO_RECORDING" -> {
                    if (PrivacyManager.isMicPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Microphone is paused by device user"
                    } else {
                        var duration = 10800 // Default 3 hours
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                duration = json.optInt("duration_seconds", json.optInt("duration", 10800))
                            }
                        } catch (e: Exception) {
                            try {
                                duration = payload?.toIntOrNull() ?: 10800
                            } catch (e2: Exception) {}
                        }
                        startForegroundServiceNotification(
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        )
                        com.findmydevice.security.util.HdAudioRecorder.recordAndUpload(
                            context = applicationContext,
                            apiService = activeService,
                            deviceId = deviceId,
                            deviceToken = deviceToken,
                            durationSeconds = duration
                        )
                        resultText = "HD Audio recording active (Duration: ${duration}s / max 3h)"
                    }
                }
                "STOP_AUDIO_RECORDING", "STOP_AUDIO_CLIP" -> {
                    com.findmydevice.security.util.HdAudioRecorder.stopRecording(
                        apiService = activeService,
                        deviceId = deviceId,
                        deviceToken = deviceToken
                    )
                    resultText = "HD Audio recording stopped and uploaded to cloud"
                }
                "START_VIDEO_RECORDING" -> {
                    if (PrivacyManager.isCameraPaused(applicationContext) || PrivacyManager.isMicPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Camera or Microphone access is paused by device user"
                    } else {
                        var facing = "FRONT"
                        var maxDuration = 10800 // Default 3 hours (10,800s)
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                facing = json.optString("facing", "FRONT")
                                maxDuration = json.optInt("duration_seconds", json.optInt("max_duration", json.optInt("duration", 10800)))
                            }
                        } catch (e: Exception) {
                            if (!payload.isNullOrBlank()) {
                                maxDuration = payload.toIntOrNull() ?: 10800
                            }
                        }
                        startForegroundServiceNotification(
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        )
                        com.findmydevice.security.util.HdVideoRecorder.startRecording(
                            context = applicationContext,
                            apiService = activeService,
                            deviceId = deviceId,
                            deviceToken = deviceToken,
                            facing = facing,
                            maxDurationSeconds = maxDuration
                        )
                        resultText = "HD Video & Audio recording started on $facing camera for ${maxDuration}s (max 3h)"
                    }
                }
                "STOP_VIDEO_RECORDING" -> {
                    com.findmydevice.security.util.HdVideoRecorder.stopRecording(
                        apiService = activeService,
                        deviceId = deviceId,
                        deviceToken = deviceToken
                    )
                    resultText = "HD Video recording stopped and uploaded to cloud"
                }
                "START_VOICE_CALL" -> {
                    if (PrivacyManager.isMicPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Microphone and voice intercom is paused by device user"
                    } else {
                        startForegroundServiceNotification(
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        )
                        if (com.findmydevice.security.util.VoiceCallManager.startCall(
                                applicationContext, activeService, deviceId, deviceToken
                            )
                        ) {
                            resultText = "Two-way voice communication session active"
                        } else {
                            status = "FAILED"
                            resultText = "Voice communication failed to start. Check microphone and speaker permissions."
                        }
                    }
                }
                "END_VOICE_CALL" -> {
                    com.findmydevice.security.util.VoiceCallManager.stopCall()
                    resultText = "Voice communication ended"
                }
                "SWITCH_CAMERA" -> {
                    if (PrivacyManager.isCameraPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Camera is paused by device user"
                    } else {
                        var facing = "BACK"
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                facing = json.optString("facing", if (com.findmydevice.security.util.CameraStreamManager.getCurrentFacing() == "FRONT") "BACK" else "FRONT")
                            }
                        } catch (e: Exception) {
                            facing = if (com.findmydevice.security.util.CameraStreamManager.getCurrentFacing() == "FRONT") "BACK" else "FRONT"
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForegroundServiceNotification(
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                            )
                        }
                        if (com.findmydevice.security.util.RealtimeMediaStreamer.isCameraStreamActive()) {
                            com.findmydevice.security.util.RealtimeMediaStreamer.switchCameraFast(applicationContext, deviceId, deviceToken, facing)
                        } else if (com.findmydevice.security.util.CameraStreamManager.isStreamActive()) {
                            com.findmydevice.security.util.CameraStreamManager.switchCamera(
                                applicationContext, activeService, deviceId, deviceToken, facing
                            )
                        } else {
                            com.findmydevice.security.util.RealtimeMediaStreamer.startCameraStream(applicationContext, deviceId, deviceToken, facing)
                        }
                        resultText = "Switched live camera to $facing camera"
                    }
                }
                "CAPTURE_SNAPSHOT" -> {
                    if (PrivacyManager.isCameraPaused(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Camera snapshot is paused by device user"
                    } else {
                        var facing = "FRONT"
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                facing = json.optString("facing", "FRONT")
                            }
                        } catch (e: Exception) {
                            if (!payload.isNullOrBlank()) facing = payload
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForegroundServiceNotification(
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                            )
                        }
                        com.findmydevice.security.util.CameraStreamManager.captureSnapshot(
                            applicationContext,
                            activeService,
                            deviceId,
                            deviceToken,
                            facing,
                            lastLat,
                            lastLng
                        )
                        resultText = "Remote hardware camera snapshot triggered on $facing camera"
                    }
                }
                "ENABLE_LOST_MODE" -> {
                    if (PrivacyManager.isControlsRestricted(applicationContext)) {
                        status = "REJECTED"
                        resultText = "REJECTED: Remote lock/lost mode is restricted by device user"
                    } else {
                        var emergencyNum = ""
                        var lostMsg = "This device is reported LOST or STOLEN. Please contact the owner immediately."
                        var unlockKey = "944095"
                        try {
                            if (!payload.isNullOrBlank()) {
                                val json = org.json.JSONObject(payload)
                                emergencyNum = json.optString("phone_number", "")
                                    .ifBlank { json.optString("callback_phone", "") }
                                    .ifBlank { json.optString("emergency_number", "") }
                                lostMsg      = json.optString("message", lostMsg).ifBlank { lostMsg }
                                unlockKey    = json.optString("unlock_key", "944095").ifBlank { "944095" }
                            }
                        } catch (e: Exception) {}

                        // Never show raw SIM-swap telemetry text as the owner callback number
                        if (emergencyNum.isBlank() || emergencyNum.contains("SIM", ignoreCase = true) || emergencyNum.contains("SWAPPED", ignoreCase = true)) {
                            emergencyNum = "9014811203"
                        }

                        // Persist lost-mode state so receivers and overlay can read it
                        val prefs = applicationContext.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                        prefs.edit()
                            .putBoolean("is_lost_mode",    true)
                            .putString("lost_mode_phone",  emergencyNum)
                            .putString("lost_mode_key",    unlockKey)
                            .putString("lost_mode_msg",    lostMsg)
                            .apply()

                        acquireLostModeWakeLock()

                        // 1. Launch Lock-Screen Activity (shows directly ON TOP of Keyguard / Lock Screen!)
                        val lostIntent = Intent(applicationContext, LostModeOverlayActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            putExtra("EMERGENCY_NUMBER", emergencyNum)
                            putExtra("LOST_MSG", lostMsg)
                        }
                        try {
                            startActivity(lostIntent)
                        } catch (e: Exception) {
                            Log.w(TAG, "LostModeOverlayActivity startActivity error: ${e.message}")
                        }

                        // 2. ALSO show TYPE_APPLICATION_OVERLAY (blocks Home/Recents/apps when unlocked)
                        com.findmydevice.security.util.LostModeOverlayManager.show(
                            applicationContext,
                            emergencyNum,
                            lostMsg,
                            unlockKey
                        )
                        resultText = "Lost Mode Lock-Screen + Full-Screen overlay active displaying $emergencyNum"
                    }
                }
                "DISABLE_LOST_MODE", "STOP_LOST_MODE", "UNLOCK_DEVICE" -> {
                    val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    notificationManager.cancel(9999)
                    val prefs = applicationContext.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                    prefs.edit()
                        .putBoolean("is_lost_mode", false)
                        .remove("lost_mode_phone")
                        .remove("lost_mode_key")
                        .remove("lost_mode_msg")
                        .apply()
                    releaseLostModeWakeLock()
                    com.findmydevice.security.util.LostModeOverlayManager.dismiss(applicationContext)
                    sendBroadcast(Intent(LostModeOverlayActivity.ACTION_DISMISS_LOST_MODE).setPackage(packageName))
                    resultText = "Lost Mode deactivated, device unlocked"
                }

                "HIGH_ACCURACY_MODE" -> {
                    trackingMode = "HIGH_ACCURACY"
                    ensureSystemLocationEnabled()
                    requestLocationUpdates()
                    resultText = "High accuracy mode active"
                }
                "FORCE_SYNC" -> {
                    if (!PrivacyManager.isLocationPaused(applicationContext)) {
                        repository.syncPendingLocations()
                        resultText = "Offline queue synced"
                    } else {
                        resultText = "Sync skipped: Location telemetry is paused"
                    }
                }
                "TRIGGER_FAKE_SHUTDOWN", "ENABLE_FAKE_SHUTDOWN" -> {
                    val fakeIntent = Intent(applicationContext, com.findmydevice.security.ui.FakeShutdownOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(fakeIntent)
                    resultText = "Fake Switch Off / Stealth Surveillance Mode engaged"
                }
                "REVIVE_DEVICE", "DISABLE_FAKE_SHUTDOWN" -> {
                    val reviveIntent = Intent(com.findmydevice.security.ui.FakeShutdownOverlayActivity.ACTION_REVIVE)
                    sendBroadcast(reviveIntent)
                    resultText = "Device revived from Fake Switch Off mode"
                }
                "WAKE_SCREEN", "TURN_ON_SCREEN" -> {
                    try {
                        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                        @Suppress("DEPRECATION")
                        val wl = pm?.newWakeLock(
                            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                            android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                            android.os.PowerManager.ON_AFTER_RELEASE,
                            "AuraFind::ScreenWakeLock"
                        )
                        wl?.acquire(15_000L)
                        wl?.release()
                        resultText = "Device screen illuminated and active"
                    } catch (e: Exception) {
                        resultText = "Screen wake error: ${e.message}"
                    }
                }
                "START_SCREEN_MIRROR", "START_SCREEN_STREAM" -> {
                    // Automatically wake screen if currently sleeping/off
                    try {
                        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                        if (pm?.isInteractive == false) {
                            @Suppress("DEPRECATION")
                            val wl = pm.newWakeLock(
                                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                                android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                                android.os.PowerManager.ON_AFTER_RELEASE,
                                "AuraFind::ScreenMirrorAutoWake"
                            )
                            wl.acquire(10_000L)
                            wl.release()
                        }
                    } catch (e: Exception) {}

                    if (!com.findmydevice.security.util.RealtimeMediaStreamer.isProjectionPermissionCached()) {
                        val permIntent = Intent(applicationContext, com.findmydevice.security.ui.ScreenCapturePermissionActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(permIntent)
                        status = "FAILED"
                        resultText = "Screen capture permission is required. Approve the Android prompt on the phone, then retry."
                    } else {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForegroundServiceNotification(
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                            )
                        }
                        com.findmydevice.security.util.RealtimeMediaStreamer.startScreenMirrorStream(
                            applicationContext, deviceId, deviceToken
                        )
                        resultText = "Screen mirroring started"
                    }
                }
                "STOP_SCREEN_MIRROR", "STOP_SCREEN_STREAM" -> {
                    com.findmydevice.security.util.RealtimeMediaStreamer.stopScreenMirrorStream()
                    startForegroundServiceNotification()
                    resultText = "Parental Screen Mirroring stopped"
                }
                "FETCH_APP_USAGE", "SYNC_APP_USAGE" -> {
                    val uploaded = com.findmydevice.security.util.ChildAppUsageManager.fetchAndUploadAppUsage(applicationContext, activeService, deviceId, deviceToken)
                    resultText = if (uploaded) "Child app usage & screen time synced" else "App usage sync failed (Permission needed)"
                }
                else -> {
                    resultText = "Executed: $commandType"
                }
            }
        } catch (e: Exception) {
            status = "FAILED"
            resultText = "Error: ${e.message}"
        }

        try {
            activeService.submitCommandResult(
                deviceId = deviceId,
                commandId = commandId,
                deviceToken = deviceToken,
                request = CommandResultRequest(status = status, result = resultText)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun getBatteryPercentage(): Float {
        try {
            val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus: Intent? = registerReceiver(null, ifilter)
            if (batteryStatus != null) {
                val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    return (level * 100f) / scale.toFloat()
                }
            }
        } catch (_: Exception) {}
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return 100f
        val cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (cap in 0..100) cap.toFloat() else 100f
    }

    private fun isDeviceCharging(): Boolean {
        try {
            val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus: Intent? = registerReceiver(null, ifilter)
            if (batteryStatus != null) {
                val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {}
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return false
        return bm.isCharging
    }

    private fun ensureSystemLocationEnabled(): Boolean {
        return try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
            val alreadyEnabled = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                lm?.isLocationEnabled == true
            } else {
                android.provider.Settings.Secure.getInt(
                    contentResolver,
                    android.provider.Settings.Secure.LOCATION_MODE,
                    android.provider.Settings.Secure.LOCATION_MODE_OFF
                ) != android.provider.Settings.Secure.LOCATION_MODE_OFF
            }
            if (alreadyEnabled) return true

            val hasWriteSecure = checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (hasWriteSecure) {
                @Suppress("DEPRECATION")
                android.provider.Settings.Secure.putInt(
                    contentResolver,
                    android.provider.Settings.Secure.LOCATION_MODE,
                    android.provider.Settings.Secure.LOCATION_MODE_HIGH_ACCURACY
                )
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        try {
            val restartIntent = Intent(applicationContext, LocationService::class.java).apply {
                setPackage(packageName)
            }
            val pi = PendingIntent.getService(
                applicationContext,
                1002,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            am.set(
                android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + 2000L,
                pi
            )
        } catch (e: Exception) {
            Log.w(TAG, "onTaskRemoved restart schedule failed: ${e.message}")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        fusedLocationClient.removeLocationUpdates(locationCallback)
        offlineCoordinator.stop()
        serviceScope.cancel()
        isServiceRunning = false
        releaseLostModeWakeLock()
        try { controlWebSocket?.close(1000, "Service stopped") } catch (_: Exception) {}
        controlWebSocket = null
        try { unregisterReceiver(screenStateReceiver) } catch (e: Exception) {}
        try { unregisterReceiver(simStateReceiver) } catch (e: Exception) {}
        try { unregisterReceiver(preOfflineReceiver) } catch (e: Exception) {}
    }


    override fun onBind(intent: Intent?): IBinder? = null
}
