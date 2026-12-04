package org.sleepycoffee.deskclock.kiosk

import android.Manifest
import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings
import android.util.Log

class AdminReceiver : DeviceAdminReceiver()

/**
 * Режим настольных часов. Полный — только если приложение владелец устройства
 * (`dpm set-device-owner`, нужен телефон без аккаунтов): закреплённый экран, без шторки,
 * без экрана блокировки, сам себе выдаёт микрофон. Без этого часы — обычное приложение
 * или домашний экран по выбору ([HomeMode]).
 */
object Kiosk {
    private const val TAG = "DeskClock"
    private const val STAY_ON_ALL_CHARGERS =
        BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or BatteryManager.BATTERY_PLUGGED_WIRELESS

    /** Выход по долгому нажатию на время — до следующего запуска приложения. */
    @Volatile var paused = false
        private set

    private fun policy(context: Context) = context.getSystemService(DevicePolicyManager::class.java)
    private fun admin(context: Context) = ComponentName(context, AdminReceiver::class.java)

    fun isOwner(context: Context): Boolean = policy(context).isDeviceOwnerApp(context.packageName)

    fun configure(activity: Activity) {
        if (!isOwner(activity)) return
        val dpm = policy(activity)
        val admin = admin(activity)
        runCatching {
            dpm.setLockTaskPackages(admin, arrayOf(activity.packageName))
            dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
            val home = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            HomeMode.setEnabled(activity, true)
            dpm.addPersistentPreferredActivity(admin, home, HomeMode.alias(activity))
            dpm.setKeyguardDisabled(admin, true)
            dpm.setStatusBarDisabled(admin, true)
            dpm.setPermissionGrantState(
                admin, activity.packageName, Manifest.permission.RECORD_AUDIO,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
            dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, STAY_ON_ALL_CHARGERS.toString())
        }.onFailure { Log.w(TAG, "режим часов настроился не полностью", it) }
    }

    fun enter(activity: Activity) {
        if (!isOwner(activity) || paused) return
        runCatching { activity.startLockTask() }
    }

    fun pause(activity: Activity) {
        paused = true
        runCatching { activity.stopLockTask() }
        if (isOwner(activity)) runCatching { policy(activity).setStatusBarDisabled(admin(activity), false) }
    }

    /** Совсем вернуть обычный телефон: `am start … --ez kiosk_off true`. */
    fun release(activity: Activity) {
        pause(activity)
        if (!isOwner(activity)) return
        val dpm = policy(activity)
        runCatching {
            dpm.clearPackagePersistentPreferredActivities(admin(activity), activity.packageName)
            dpm.setKeyguardDisabled(admin(activity), false)
            dpm.clearDeviceOwnerApp(activity.packageName)
        }.onFailure { Log.w(TAG, "не получилось снять владельца устройства", it) }
    }
}
