package com.findmydevice.security.util

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Full-screen hardware-blocking Lost Mode Overlay using TYPE_APPLICATION_OVERLAY.
 * - Pops up instantaneously from background Service on Android 10-16.
 * - Sits above Home, Recents, Launcher, and all apps so no button can bypass it.
 * - Displays the owner emergency number (default 9014811203) with 1-tap dialer.
 * - Includes inline Owner Unlock PIN / Password verification.
 * - Completely silent (never emits audio).
 */
object LostModeOverlayManager {

    private const val TAG = "LostModeOverlayMgr"
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var overlayView: View? = null
    @Volatile
    private var isShowingOverlay = false
    private var reExpandRunnable: Runnable? = null

    fun isShowing(): Boolean = isShowingOverlay && overlayView != null

    fun show(
        context: Context,
        ownerPhone: String,
        lostMessage: String,
        unlockKey: String
    ): Boolean {
        val appCtx = context.applicationContext
        if (!Settings.canDrawOverlays(appCtx)) {
            Log.w(TAG, "Cannot draw overlays (SYSTEM_ALERT_WINDOW not granted)")
            return false
        }

        val cleanPhone = ownerPhone.trim().ifBlank { "9014811203" }
        val cleanMsg = lostMessage.trim().ifBlank {
            "This device is reported LOST or STOLEN. All controls are locked."
        }
        val cleanKey = unlockKey.trim().ifBlank { "944095" }

        mainHandler.post {
            try {
                removeCurrentView(appCtx)
                val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

                val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }

                @Suppress("DEPRECATION")
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    layoutType,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.OPAQUE
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }

                val root = buildOverlayView(appCtx, cleanPhone, cleanMsg, cleanKey)
                wm.addView(root, params)
                overlayView = root
                isShowingOverlay = true
                Log.i(TAG, "Lost Mode TYPE_APPLICATION_OVERLAY displayed ($cleanPhone)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to display Lost Mode overlay: ${e.message}", e)
            }
        }
        return true
    }

    fun dismiss(context: Context) {
        val appCtx = context.applicationContext
        mainHandler.post {
            reExpandRunnable?.let { mainHandler.removeCallbacks(it) }
            reExpandRunnable = null
            removeCurrentView(appCtx)
            Log.i(TAG, "Lost Mode overlay dismissed")
        }
    }

    private fun removeCurrentView(context: Context) {
        val existing = overlayView ?: return
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeViewImmediate(existing)
        } catch (_: Exception) {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeView(existing)
            } catch (_: Exception) {}
        }
        overlayView = null
        isShowingOverlay = false
    }

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    private fun buildOverlayView(
        context: Context,
        ownerPhone: String,
        lostMessage: String,
        unlockKey: String
    ): View {
        val root = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
                val keyCode = event?.keyCode ?: return super.dispatchKeyEvent(event)
                // Consume Back, Home, Recents, Volume, Camera, Assist keys completely
                return when (keyCode) {
                    KeyEvent.KEYCODE_BACK,
                    KeyEvent.KEYCODE_HOME,
                    KeyEvent.KEYCODE_APP_SWITCH,
                    KeyEvent.KEYCODE_MENU,
                    KeyEvent.KEYCODE_VOLUME_UP,
                    KeyEvent.KEYCODE_VOLUME_DOWN,
                    KeyEvent.KEYCODE_VOLUME_MUTE,
                    KeyEvent.KEYCODE_CAMERA,
                    KeyEvent.KEYCODE_SEARCH,
                    KeyEvent.KEYCODE_ASSIST,
                    KeyEvent.KEYCODE_VOICE_ASSIST -> true
                    else -> super.dispatchKeyEvent(event)
                }
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#050814"),
                    Color.parseColor("#0F172A"),
                    Color.parseColor("#2B0A16"),
                    Color.parseColor("#050814")
                )
            )
            @Suppress("DEPRECATION")
            systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 24), dp(context, 48), dp(context, 24), dp(context, 36))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Alert badge
        val badge = TextView(context).apply {
            text = "AURAFIND SECURITY LOCK"
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(context, 14), dp(context, 6), dp(context, 14), dp(context, 6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#450A0A"))
                setStroke(dp(context, 1), Color.parseColor("#EF4444"))
                cornerRadius = dp(context, 20).toFloat()
            }
        }
        container.addView(badge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 16) })

        // Heading
        val title = TextView(context).apply {
            text = "MOBILE IS LOST"
            setTextColor(Color.parseColor("#EF4444"))
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        container.addView(title, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 10) })

        // Message
        val subtitle = TextView(context).apply {
            text = lostMessage
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 14f
            gravity = Gravity.CENTER
        }
        container.addView(subtitle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 24) })

        // Contact card
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 20), dp(context, 22), dp(context, 20), dp(context, 22))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(context, 2), Color.parseColor("#38BDF8"))
                cornerRadius = dp(context, 20).toFloat()
            }
        }

        val contactLabel = TextView(context).apply {
            text = "PLEASE CALL THE OWNER"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(contactLabel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) })

        val phoneView = TextView(context).apply {
            text = ownerPhone
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 32f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(phoneView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 16) })

        val callBtn = Button(context).apply {
            text = "CALL OWNER NOW"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = dp(context, 14).toFloat()
            }
            setOnClickListener {
                val prefs = context.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                prefs.edit().putLong("lost_mode_call_clicked_at", System.currentTimeMillis()).apply()

                val hasCallPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.CALL_PHONE
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED

                // Hide full overlay ONLY while direct call is starting; AccessibilityService snaps lock back immediately if leaving call
                dismiss(context)
                try {
                    val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
                    val callIntent = Intent(action, Uri.parse("tel:$ownerPhone")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(callIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Direct call launch failed: ${e.message}")
                }
                val runnable = Runnable {
                    if (prefs.getBoolean("is_lost_mode", false)) {
                        show(context, ownerPhone, lostMessage, unlockKey)
                    }
                }
                reExpandRunnable = runnable
                mainHandler.postDelayed(runnable, 5_000L)
            }
        }
        card.addView(callBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 54)
        ))

        container.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 24) })

        // Owner Unlock Panel (collapsed by default, toggled inline)
        val unlockPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                setStroke(dp(context, 1), Color.parseColor("#334155"))
                cornerRadius = dp(context, 16).toFloat()
            }
        }

        val pinEdit = EditText(context).apply {
            hint = "Enter Owner PIN or Uninstall Password"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(context, 1), Color.parseColor("#475569"))
                cornerRadius = dp(context, 10).toFloat()
            }
        }
        unlockPanel.addView(pinEdit, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 10) })

        val errorText = TextView(context).apply {
            setTextColor(Color.parseColor("#FB7185"))
            textSize = 12f
            visibility = View.GONE
        }
        unlockPanel.addView(errorText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) })

        val verifyBtn = Button(context).apply {
            text = "Unlock & Disable Lost Mode"
            setTextColor(Color.WHITE)
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4F46E5"))
                cornerRadius = dp(context, 12).toFloat()
            }
            setOnClickListener {
                val entered = pinEdit.text?.toString()?.trim() ?: ""
                val prefs = context.getSharedPreferences("aurafind_prefs", Context.MODE_PRIVATE)
                val savedKey = prefs.getString("lost_mode_key", unlockKey) ?: unlockKey
                val validPw = AppLockManager.hasPassword(context) && AppLockManager.verifyPassword(context, entered)
                if (entered == savedKey || validPw) {
                    prefs.edit()
                        .putBoolean("is_lost_mode", false)
                        .remove("lost_mode_phone")
                        .remove("lost_mode_key")
                        .remove("lost_mode_msg")
                        .remove("lost_mode_call_clicked_at")
                        .apply()
                    dismiss(context)
                    context.sendBroadcast(
                        Intent(com.findmydevice.security.ui.LostModeOverlayActivity.ACTION_DISMISS_LOST_MODE)
                            .setPackage(context.packageName)
                    )
                } else {
                    errorText.text = "Incorrect PIN or password"
                    errorText.visibility = View.VISIBLE
                }
            }
        }
        unlockPanel.addView(verifyBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 46)
        ))

        val toggleUnlockBtn = Button(context).apply {
            text = "Owner Unlock (Enter PIN / Password)"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(context, 1), Color.parseColor("#475569"))
                cornerRadius = dp(context, 24).toFloat()
            }
            setOnClickListener {
                if (unlockPanel.visibility == View.VISIBLE) {
                    unlockPanel.visibility = View.GONE
                } else {
                    unlockPanel.visibility = View.VISIBLE
                    pinEdit.requestFocus()
                }
            }
        }

        container.addView(toggleUnlockBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(context, 42)
        ).apply { bottomMargin = dp(context, 12) })

        container.addView(unlockPanel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val footer = TextView(context).apply {
            text = "All buttons locked • Unlock via Owner PIN or AuraFind Web Console"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 11f
            gravity = Gravity.CENTER
        }
        container.addView(footer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 12) })

        root.addView(container)
        return root
    }
}
