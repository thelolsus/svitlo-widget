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
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        for (size in WSize.values()) {
            val v = Widgets.build(ctx, 0, size).apply(ctx, FrameLayout(ctx))
            assertTrue(v.width >= 0)
        }
        Widgets.renderAll(ctx)
        Sched.scheduleNext(ctx)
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
}
