package org.sleepycoffee.deskclock.link

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Доступ к локальной сети. С Android 17 это отдельное разрешение: без него Bonjour показывает
 * системный выбор устройства, а соединения с компьютером по Wi-Fi молча режутся по таймауту.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val FIRST_SDK = 37

    val isRequired: Boolean get() = Build.VERSION.SDK_INT >= FIRST_SDK

    fun isGranted(context: Context): Boolean =
        !isRequired || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}
