package com.findmydevice.security.util

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.findmydevice.security.service.AuraFindDeviceAdminReceiver
import java.security.MessageDigest

object AppLockManager {
    private const val PREFS_NAME = "aurafind_prefs"
    private const val KEY_APP_LOCK_HASH = "app_lock_password_hash"
    private const val SALT = "aurafind_app_lock_v1_"

    private fun hashPassword(password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest((SALT + password).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hasPassword(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_APP_LOCK_HASH, null).isNullOrBlank()
    }

    fun setPassword(context: Context, password: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APP_LOCK_HASH, hashPassword(password)).apply()
    }

    fun verifyPassword(context: Context, password: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_APP_LOCK_HASH, null) ?: return false
        return saved == hashPassword(password)
    }

    fun isDeviceAdminActive(context: Context): Boolean {
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admin = ComponentName(context, AuraFindDeviceAdminReceiver::class.java)
            dpm?.isAdminActive(admin) == true
        } catch (_: Exception) {
            false
        }
    }

    fun removeDeviceAdmin(context: Context): Boolean {
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admin = ComponentName(context, AuraFindDeviceAdminReceiver::class.java)
            if (dpm?.isAdminActive(admin) == true) {
                dpm.removeActiveAdmin(admin)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
