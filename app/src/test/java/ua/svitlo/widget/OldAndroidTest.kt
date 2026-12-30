// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** Застосунок має відкриватися й малювати віджет на Android 5.0 / 6.0 / 7.0 (minSdk 21). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21, 23, 24])
class OldAndroidTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun setup() {
        val now = ZonedDateTime.now(KYIV)
        val p = Prefs(ctx)
        p.group = "1.1"
        p.setRegion(RegionDef.KYIV)
        p.channel = "svitlobot_x"
        p.snapshot = Snapshot(
            powerOn = true, since = now.minusMinutes(90), tgNext = null,
            today = DaySchedule(now.toLocalDate(), listOf(Range(0, 240), Range(900, 1140)), "ScheduleApplies", "yasno"),
            tomorrow = null, notice = null, fetchedAt = now, errors = emptyList(),
        )
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
    }

    @Test
    fun appOpensAndWidgetRenders() {
        setup()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.findViewById<android.view.View>(R.id.stats_m).performClick()
        val set = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        // тихі години: увімкнути → вікно вибору → «Зберегти»
        set.findViewById<android.view.View>(R.id.sw_quiet).performClick()
        assertTrue(Settings(ctx).quiet)
        set.findViewById<android.view.View>(R.id.quiet_time).performClick()
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        assertEquals(23 * 60, Settings(ctx).quietFrom)
        assertEquals(7 * 60, Settings(ctx).quietTo)
        for (size in WSize.values()) {
            val v = Widgets.build(ctx, 0, size).apply(ctx, FrameLayout(ctx))
            assertTrue(v.width >= 0)
        }
        Widgets.build(ctx, 0, WSize.MEDIUM, ringDp = 140).apply(ctx, FrameLayout(ctx)) // просторий середній
        Widgets.renderAll(ctx)
        Sched.scheduleNext(ctx)
    }

    /** Зимовий вигляд і вікно «Увімкнути зиму?» теж мають працювати на старих Android. */
    @Test
    fun winterLookOpens() {
        setup()
        Winter.today = { java.time.LocalDate.of(2026, 12, 28) }
        try {
            Settings(ctx).winterLook = null
            val c = Robolectric.buildActivity(MainActivity::class.java).setup()
            c.windowFocusChanged(false).windowFocusChanged(true)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(900, java.util.concurrent.TimeUnit.MILLISECONDS)
            org.robolectric.shadows.ShadowDialog.getLatestDialog().findViewById<android.view.View>(R.id.winter_yes).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(2, c.get().findViewById<android.view.ViewGroup>(android.R.id.content).childCount)
            Robolectric.buildActivity(SettingsActivity::class.java).setup()
            Robolectric.buildActivity(HomeActivity::class.java).setup()
        } finally {
            Winter.today = { java.time.LocalDate.now(KYIV) }
        }
    }

    @Test
    fun statusNotificationOnlyWhenEnabled() {
        setup()
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val sh = org.robolectric.Shadows.shadowOf(nm)
        Notifier.status(ctx)
        assertEquals(0, sh.allNotifications.size) // за замовчуванням вимкнене
        Settings(ctx).statusNotif = true
        Notifier.status(ctx)
        val n = sh.allNotifications.single()
        assertTrue((n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0)
        assertEquals("Світло є", n.extras.getString(android.app.Notification.EXTRA_TITLE))
        Settings(ctx).statusNotif = false
        Notifier.status(ctx)
        assertEquals(0, sh.allNotifications.size)
    }

    @Test
    fun notificationsWithoutChannels() {
        setup()
        Settings(ctx).notifyRemind = true
        val now = ZonedDateTime.now(KYIV)
        val start = now.hour * 60 + now.minute + 20
        if (start >= 1440) return // біля півночі тест не має сенсу
        Prefs(ctx).snapshot = Prefs(ctx).snapshot!!.copy(
            today = DaySchedule(now.toLocalDate(), listOf(Range(start, minOf(start + 120, 1440))), "ScheduleApplies", "yasno"),
        )
        Notifier.remind(ctx, 0)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val all = org.robolectric.Shadows.shadowOf(nm).allNotifications
        assertEquals(1, all.size)
        assertTrue(all[0].extras.getString(android.app.Notification.EXTRA_TEXT)!!.contains("павербанк"))
    }

    @Suppress("DEPRECATION")
    @Test
    @Config(sdk = [24, 34])
    fun quietHoursMakeNotificationsSilent() {
        setup()
        val s = Settings(ctx)
        s.notifyRemind = true
        val now = ZonedDateTime.now(KYIV)
        val nowMin = now.hour * 60 + now.minute
        val start = nowMin + 20
        if (start >= 1440 || nowMin < 2) return
        Prefs(ctx).snapshot = Prefs(ctx).snapshot!!.copy(
            today = DaySchedule(now.toLocalDate(), listOf(Range(start, minOf(start + 120, 1440))), "ScheduleApplies", "yasno"),
        )
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        s.quiet = true
        s.quietFrom = nowMin - 1
        s.quietTo = nowMin + 10
        Notifier.remind(ctx, 0)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val n = org.robolectric.Shadows.shadowOf(nm).allNotifications.single()
        assertEquals(android.app.Notification.PRIORITY_LOW, n.priority)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            // так NotificationCompat.setSilent глушить звук навіть на каналі з високою важливістю
            assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior)
        } else {
            assertEquals(null, n.sound)
            assertEquals(0, n.defaults)
        }
    }
}
