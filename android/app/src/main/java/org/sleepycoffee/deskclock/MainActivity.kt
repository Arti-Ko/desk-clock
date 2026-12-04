package org.sleepycoffee.deskclock

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.sleepycoffee.deskclock.alarm.AlarmRepo
import org.sleepycoffee.deskclock.kiosk.HomeMode
import org.sleepycoffee.deskclock.link.LocalNetwork
import org.sleepycoffee.deskclock.kiosk.Kiosk
import org.sleepycoffee.deskclock.ui.ClockScreen

/**
 * Часы. Обычное приложение или, по выбору, домашний экран ([HomeMode]); полный киоск —
 * только у владельца устройства ([Kiosk]). Пара с компьютером — на экране «Подключить компьютер»,
 * а со scripts/phone-setup.sh настройка приходит через adb:
 * `am start -n org.sleepycoffee.deskclock/.MainActivity --es pair_token … --es mac_host 192.168.1.5`
 * (ещё `--es lat`, `--es lon` для погоды и `--ez kiosk_off true`, чтобы вернуть обычный телефон).
 */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as DeskClockApp).graph
    private val viewModel: ClockViewModel by viewModels()
    private var wifiLock: WifiManager.WifiLock? = null
    /** Домашнему экрану «назад» вести некуда; обычное приложение «Назад» закрывает. */
    private val swallowBack by lazy { onBackPressedDispatcher.addCallback(this) {} }

    /** Android 17+: без доступа к локальной сети компьютер не найти и не подключить. */
    private val localNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        graph.link.reconfigure()
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.toggleRecording()
    }

    /** На зарядке экран не гаснет; без зарядки — как обычно, чтобы не посадить батарею. */
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (plugged) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySetup(intent)
        Kiosk.configure(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        swallowBack.isEnabled = actsAsHome()
        ContextCompat.registerReceiver(this, battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.sunrise.collect(::applyBrightness)
            }
        }
        // Спрашиваем, когда доступ нужен: на экране пары или если компьютер уже связан —
        // не поверх обучения при первом запуске.
        lifecycleScope.launch {
            viewModel.pairOpen.collect { open -> if (open || graph.prefs.token != null) askLocalNetwork() }
        }
        setContent { ClockScreen(viewModel, onMic = ::onMic, onSecret = ::showMenu) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applySetup(intent)
    }

    override fun onResume() {
        super.onResume()
        Kiosk.enter(this)
        swallowBack.isEnabled = actsAsHome()
        hideSystemBars()
        if (wifiLock == null) {
            wifiLock = getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "deskclock")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
    }

    override fun onPause() {
        wifiLock?.release()
        wifiLock = null
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(battery)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun applySetup(intent: Intent) {
        if (intent.action == AlarmRepo.ACTION_RING) graph.alarms.tick()
        var relink = false
        intent.getStringExtra(EXTRA_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            graph.prefs.token = it
            relink = true
        }
        intent.getStringExtra(EXTRA_HOST)?.let {
            graph.prefs.manualHost = it.trim().ifEmpty { null }
            relink = true
        }
        intent.getStringExtra(EXTRA_LAT)?.toDoubleOrNull()?.let { graph.prefs.latitude = it }
        intent.getStringExtra(EXTRA_LON)?.toDoubleOrNull()?.let { graph.prefs.longitude = it }
        if (intent.getBooleanExtra(EXTRA_KIOSK_OFF, false)) Kiosk.release(this)
        if (relink) graph.link.reconfigure()
    }

    private fun askLocalNetwork() {
        if (!LocalNetwork.isGranted(this)) localNetwork.launch(LocalNetwork.PERMISSION)
    }

    private fun onMic() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.toggleRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun actsAsHome(): Boolean = Kiosk.isOwner(this) || HomeMode.isDefault(this)

    /** Долгое нажатие на время: пара, домашний экран, настройки телефона, выход. */
    private fun showMenu() {
        val home = HomeMode.isEnabled(this) || Kiosk.isOwner(this)
        val paired = graph.prefs.hostName
        val items = buildList {
            add((if (paired == null) "Подключить компьютер" else "Компьютер: $paired — сменить") to { viewModel.openPairing() })
            add((if (home) "Не делать часы домашним экраном" else "Сделать часы домашним экраном") to { toggleHome(!home) })
            add("Как пользоваться" to { viewModel.startTour() })
            add("Настройки телефона" to ::openPhoneSettings)
            if (!actsAsHome()) add("Закрыть часы" to ::finish)
        }
        AlertDialog.Builder(this)
            .setTitle("Часы")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun toggleHome(enable: Boolean) {
        if (!enable && Kiosk.isOwner(this)) {
            AlertDialog.Builder(this)
                .setMessage("Часы — владелец устройства. Вернуть обычный телефон: scripts/phone-setup.sh --release на компьютере.")
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        HomeMode.setEnabled(this, enable)
        swallowBack.isEnabled = actsAsHome()
        // Выбор лаунчера — системный: Android не даёт приложению назначить себя самому.
        runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }

    /** Выйти в настройки телефона. Домашний экран вернётся по кнопке «Домой». */
    private fun openPhoneSettings() {
        Kiosk.pause(this)
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun applyBrightness(level: Float) {
        val attributes = window.attributes
        attributes.screenBrightness = if (level > 0f) MIN_DAWN + (1f - MIN_DAWN) * level
        else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = attributes
    }

    private companion object {
        const val EXTRA_TOKEN = "pair_token"
        const val EXTRA_HOST = "mac_host"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_KIOSK_OFF = "kiosk_off"
        const val MIN_DAWN = 0.08f
    }
}
