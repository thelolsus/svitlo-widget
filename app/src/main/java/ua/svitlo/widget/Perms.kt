// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SysSettings

/** Дозволи, від яких залежить робота віджета: що є, чого бракує і як дати. */
object Perms {
    data class Check(
        val title: String,
        val why: String,
        val ok: Boolean,
        /** Без нього віджет/сповіщення реально можуть не працювати (показуємо попередження на головному). */
        val important: Boolean,
        val fix: (Activity) -> Unit,
    )

    private fun external(a: Activity, i: Intent) {
        runCatching { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun notificationsOn(a: Activity): Boolean = NotificationManagerCompat.from(a).areNotificationsEnabled()

    fun list(a: Activity, s: Settings): List<Check> {
        val anyNotify = s.notifyPower || s.notifyRemind || s.notifySchedule || s.notifyEmergency || s.statusNotif
        // до Android 6 немає «оптимізації батареї» — нічого не заважає
        val battery = Build.VERSION.SDK_INT < 23 || a.service<PowerManager>()?.isIgnoringBatteryOptimizations(a.packageName) == true
        val am = a.service<AlarmManager>()
        val exact = Build.VERSION.SDK_INT < 31 || am?.canScheduleExactAlarms() != false
        return listOfNotNull(
            Check(
                "Сповіщення", "Світло зникло/з'явилося, нагадування, графік на завтра",
                notificationsOn(a), anyNotify,
            ) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    it.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    it.shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    it.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    external(it, Intent(SysSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SysSettings.EXTRA_APP_PACKAGE, it.packageName))
                } else {
                    external(it, Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${it.packageName}")))
                }
            },
            Check(
                "Робота у фоні", "Щоб система не зупиняла оновлення віджета (особливо vivo, Xiaomi, Samsung)",
                battery, true,
            ) { if (Build.VERSION.SDK_INT >= 23) external(it, Intent(SysSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
            Check(
                "Точний час нагадувань", "Нагадування приходить рівно за стільки хвилин, скільки вибрано",
                exact, s.notifyRemind,
            ) {
                if (Build.VERSION.SDK_INT >= 31) {
                    external(it, Intent(SysSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${it.packageName}")))
                }
            }.takeIf { Build.VERSION.SDK_INT >= 31 },
        )
    }

    /** Чого бракує з важливого — для попередження на головному екрані. */
    fun missing(a: Activity, s: Settings) = list(a, s).filter { it.important && !it.ok }
}
