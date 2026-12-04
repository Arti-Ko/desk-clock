package org.sleepycoffee.deskclock.data

import android.content.Context
import androidx.core.content.edit

/**
 * Настройки телефона. Ключ пары приходит с экрана «Подключить компьютер» или из scripts/phone-setup.sh.
 * Ключ лежит в приватных настройках приложения: телефон — выделенные часы без чужих программ,
 * а ключ открывает только сервер на Маке в той же сети.
 */
class Prefs(context: Context) {
    private val store = context.getSharedPreferences("deskclock", Context.MODE_PRIVATE)

    var token: String?
        get() = store.getString(KEY_TOKEN, null)
        set(value) = store.edit { putString(KEY_TOKEN, value) }

    /** Адрес, указанный при настройке, — запасной путь, если Bonjour молчит. */
    var manualHost: String?
        get() = store.getString(KEY_MANUAL_HOST, null)
        set(value) = store.edit { putString(KEY_MANUAL_HOST, value) }

    /** Последний адрес, по которому Мак ответил. */
    var lastHost: String?
        get() = store.getString(KEY_LAST_HOST, null)
        set(value) = store.edit { putString(KEY_LAST_HOST, value) }

    /** Чей это ключ: `id` компьютера из Bonjour и его имя — для экрана пары и выбора среди нескольких. */
    var hostId: String?
        get() = store.getString(KEY_HOST_ID, null)
        set(value) = store.edit { putString(KEY_HOST_ID, value) }

    var hostName: String?
        get() = store.getString(KEY_HOST_NAME, null)
        set(value) = store.edit { putString(KEY_HOST_NAME, value) }

    /** Обучение пройдено или пропущено — при запуске больше не показываем. */
    var tourDone: Boolean
        get() = store.getBoolean(KEY_TOUR_DONE, false)
        set(value) = store.edit { putBoolean(KEY_TOUR_DONE, value) }

    var latitude: Double
        get() = store.getString(KEY_LAT, null)?.toDoubleOrNull() ?: KASPIYSK_LAT
        set(value) = store.edit { putString(KEY_LAT, value.toString()) }

    var longitude: Double
        get() = store.getString(KEY_LON, null)?.toDoubleOrNull() ?: KASPIYSK_LON
        set(value) = store.edit { putString(KEY_LON, value.toString()) }

    companion object {
        const val PORT = 47800
        private const val KASPIYSK_LAT = 42.8816
        private const val KASPIYSK_LON = 47.6389
        private const val KEY_TOKEN = "token"
        private const val KEY_MANUAL_HOST = "manual_host"
        private const val KEY_LAST_HOST = "last_host"
        private const val KEY_HOST_ID = "host_id"
        private const val KEY_HOST_NAME = "host_name"
        private const val KEY_TOUR_DONE = "tour_done"
        private const val KEY_LAT = "lat"
        private const val KEY_LON = "lon"
    }
}
