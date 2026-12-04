package org.sleepycoffee.deskclock.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.sleepycoffee.deskclock.DeskClockApp

/** После перезагрузки, обновления и смены часового пояса AlarmManager забывает звонок — ставим снова. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as DeskClockApp).graph.alarms.schedule()
    }
}
