// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime

/** Малює віджет у PNG (build/preview), щоб подивитись дизайн без телефона. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xxhdpi")
class RenderPreviewTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun snap(powerOn: Boolean?, emergency: Boolean): Snapshot {
        val now = ZonedDateTime.now(KYIV)
        val d = now.toLocalDate()
        val today = if (emergency) DaySchedule(d, listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), "EmergencyShutdowns", "tg")
        else DaySchedule(d, listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), "ScheduleApplies", "yasno")
        return Snapshot(
            powerOn = powerOn, since = now.minusMinutes(134), tgNext = null,
            today = today,
            tomorrow = DaySchedule(d.plusDays(1), listOf(Range(240, 480), Range(780, 1020)), "ScheduleApplies", "yasno"),
            notice = null, fetchedAt = now.minusMinutes(3), errors = emptyList(),
        )
    }

    /** Тиждень подій «є/немає світла» за схемою черги 1.1 з невеликими зсувами. */
    private fun fakeEvents(days: Int = 7): List<PowerEvt> {
        val now = ZonedDateTime.now(KYIV)
        val out = mutableListOf<PowerEvt>()
        for (back in days downTo 0) {
            val day = now.toLocalDate().minusDays(back.toLong()).atStartOfDay(KYIV)
            if (back % 6 == 4) { // кілька днів без відключень — для статистики за місяць
                out += PowerEvt(day.toInstant().toEpochMilli(), true)
                continue
            }
            val shift = (back * 7) % 25
            for ((offMin, onMin) in listOf(0 to 300 + shift, 450 + shift to 930, 1080 - shift to 1440)) {
                val off = day.plusMinutes(offMin.toLong())
                val on = day.plusMinutes(onMin.toLong())
                if (off.isBefore(now)) out += PowerEvt(off.toInstant().toEpochMilli(), false)
                if (on.isBefore(now) && onMin < 1440) out += PowerEvt(on.toInstant().toEpochMilli(), true)
            }
        }
        return out
    }

    private fun shot(name: String, channel: String, s: Snapshot?, group: String = "1.1", size: WSize = WSize.MEDIUM, dp: Pair<Int, Int>? = null, wid: Int = 0) {
        val p = Prefs(ctx)
        p.channel = channel
        p.group = group
        p.snapshot = s
        p.regionKey = "kyiv"
        val d = ctx.resources.displayMetrics.density
        val wDp = dp?.first ?: when (size) { WSize.TINY -> 64; WSize.SMALL -> 180; else -> 320 }
        val hDp = dp?.second ?: when (size) { WSize.TINY -> 64; WSize.SMALL -> 70; WSize.MEDIUM -> 150; WSize.LARGE -> 340 }
        val w = (wDp * d).toInt()
        val h = (hDp * d).toInt()
        val frame = FrameLayout(ctx)
        frame.setBackgroundColor(Color.rgb(40, 60, 90))
        val v: View = Widgets.build(ctx, p.pid, size, weekH = Widgets.weekHeight(wDp, hDp), ringDp = Widgets.ringDp(wDp, hDp), widgetId = wid).apply(ctx, frame)
        frame.addView(v, FrameLayout.LayoutParams(w, h).apply { setMargins(40, 40, 40, 40) })
        frame.measure(View.MeasureSpec.makeMeasureSpec(w + 80, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h + 80, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, w + 80, h + 80)
        val bmp = Bitmap.createBitmap(w + 80, h + 80, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bmp))
        val out = File("build/preview").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun render() {
        shot("1_live_on", "svitlobot_x", snap(true, false))
        shot("2_live_off_emergency", "svitlobot_x", snap(false, true))
        shot("3_schedule_only", "", snap(null, false))
        shot("4_emergency_no_schedule", "", snap(null, true).copy(today = DaySchedule(LocalDate.now(KYIV), emptyList(), "EmergencyShutdowns", "yasno"), tomorrow = null))
        shot("5_not_configured", "", null, group = "")
        val now = ZonedDateTime.now(KYIV)
        shot("6_voltage_ok", "svitlobot_x", snap(true, false).copy(volt = Parser.Volt(226.0, now.minusHours(2))))
        shot("6_voltage_low", "svitlobot_x", snap(true, false).copy(volt = Parser.Volt(205.3, now.minusMinutes(5))))
        // світло є, хоча за графіком немає; світло зникло позапланово
        val nm = now.hour * 60 + now.minute
        val around = DaySchedule(now.toLocalDate(), listOf(Range(maxOf(0, nm - 60), minOf(1440, nm + 90))), "ScheduleApplies", "yasno")
        val later = DaySchedule(now.toLocalDate(), listOf(Range(minOf(1380, nm + 120), 1440)), "ScheduleApplies", "yasno")
        shot("7_on_despite_schedule", "svitlobot_x", snap(true, false).copy(today = around, volt = Parser.Volt(213.0, now)))
        shot("7_off_unplanned", "svitlobot_x", snap(false, false).copy(today = later))
        shot("6_voltage_small", "svitlobot_x", snap(true, false).copy(volt = Parser.Volt(205.3, now.minusHours(2))), size = WSize.SMALL)
    }

    @Test
    fun renderSizesAndThemes() {
        val p = Prefs(ctx)
        p.channel = "svitlobot_x"
        p.addEvents(fakeEvents())
        val s = Settings(ctx)
        shot("8_small_on", "svitlobot_x", snap(true, false), size = WSize.SMALL)
        shot("9_small_off", "svitlobot_x", snap(false, true), size = WSize.SMALL)
        shot("10_large_live", "svitlobot_x", snap(true, false), size = WSize.LARGE)
        shot("17_tiny_on", "svitlobot_x", snap(true, false), size = WSize.TINY)
        shot("17_tiny_off", "svitlobot_x", snap(false, true), size = WSize.TINY)
        shot("17_tiny_none", "", null, group = "", size = WSize.TINY)
        s.centerTimer = true
        shot("11_medium_timer", "svitlobot_x", snap(true, false))
        // як на телефоні користувача: розходиться з графіком, завтра ще немає, дві адреси дають довгий заголовок
        val now = ZonedDateTime.now(KYIV)
        val nm = now.hour * 60 + now.minute
        val around = DaySchedule(now.toLocalDate(), listOf(Range(maxOf(0, nm - 60), minOf(1440, nm + 90))), "ScheduleApplies", "yasno")
        val real = snap(true, false).copy(
            today = around, tomorrow = DaySchedule(now.toLocalDate().plusDays(1), emptyList(), "WaitingForSchedule", "yasno"),
            since = now.minusMinutes(490), errors = listOf("ДТЕК: timeout"),
        )
        shot("18_phone_medium", "svitlobot_x", real, dp = 401 to 212)
        shot("18_phone_medium_bars", "svitlobot_x", snap(false, true), dp = 401 to 212)
        shot("18_tall_narrow", "svitlobot_x", real, dp = 330 to 212)
        shot("18_phone_large", "svitlobot_x", real, size = WSize.LARGE, dp = 348 to 390)
        shot("18_phone_small", "svitlobot_x", real, size = WSize.SMALL, dp = 156 to 77)
        // світла немає поза графіком: у колі — скільки вже без світла
        val later = DaySchedule(now.toLocalDate(), listOf(Range(minOf(1380, nm + 60), 1440)), "ScheduleApplies", "yasno")
        val out = snap(false, false).copy(today = later, since = now.minusMinutes(136))
        for ((n, z, d) in listOf(Triple("medium", WSize.MEDIUM, 401 to 212), Triple("small", WSize.SMALL, 156 to 77), Triple("tiny", WSize.TINY, 77 to 77))) {
            shot("19_unplanned_$n", "svitlobot_x", out, size = z, dp = d)
        }
        shot("19_days_medium", "svitlobot_x", out.copy(since = now.minusDays(3)), dp = 401 to 212)
        s.lightTheme = true
        s.opacity = 90
        shot("12_medium_light_timer", "svitlobot_x", snap(false, false))
        shot("13_large_light", "svitlobot_x", snap(true, true), size = WSize.LARGE)
        shot("14_small_light", "svitlobot_x", snap(true, false), size = WSize.SMALL)
        shot("17_tiny_light", "svitlobot_x", snap(true, false), size = WSize.TINY)
        s.lightTheme = false
        s.centerTimer = false
        s.colorBg = false
        shot("15_medium_neutral_bg", "svitlobot_x", snap(false, false))
        s.colorBg = true
        // друга адреса: заголовок показує назву
        val id = s.newProfile()
        Prefs(ctx, id).name = "Батьки"
        shot("16_medium_two_addresses", "svitlobot_x", snap(true, false))
        val em = snap(true, true).copy(tomorrow = DaySchedule(now.toLocalDate().plusDays(1), emptyList(), "EmergencyShutdowns", "yasno"))
        val off = snap(false, true)
        shot("20_swap_medium", "svitlobot_x", em, wid = 5)
        shot("20_swap_medium_off", "svitlobot_x", off, wid = 5)
        shot("20_swap_medium_phone", "svitlobot_x", em, dp = 401 to 212, wid = 5)
        shot("20_swap_large", "svitlobot_x", em, size = WSize.LARGE, dp = 348 to 390, wid = 5)
        shot("20_swap_small", "svitlobot_x", em, size = WSize.SMALL, wid = 5)
        shot("20_swap_small_phone", "svitlobot_x", off, size = WSize.SMALL, dp = 156 to 77, wid = 5)
    }

    /** Дуги кільця суцільні за будь-якого графіка. У 10.4 відрізок 06:30–15:30 малювався порожніми контурами. */
    @Test
    fun ringArcsAreSolid() {
        val date = LocalDate.of(2026, 12, 30)
        val bad = sortedSetOf<String>()
        fun check(ranges: List<Range>, nowMin: Int) {
            val now = date.atStartOfDay(KYIV).plusMinutes(nowMin.toLong())
            val day = DaySchedule(date, ranges, "ScheduleApplies", "yasno")
            val s = Snapshot(true, null, null, day, null, null, now, emptyList())
            val bmp = Widgets.ring(s, null, now, Theme.DARK, "", false)
            for (run in Widgets.runs(day, nowMin)) {
                if (run.to - run.from < 20) continue
                var m = run.from + 8
                while (m <= run.to - 8) {
                    // поруч із рискою «зараз» не міряємо
                    if (Math.abs(m - nowMin) > 20) for (r in listOf(148.0, 153.0, 159.0, 165.0, 170.0)) {
                        val a = Math.toRadians(-90 + m / 4.0)
                        val px = bmp.getPixel((180 + r * Math.cos(a)).toInt(), (180 + r * Math.sin(a)).toInt())
                        if (Color.alpha(px) < 0x50) bad += "${Texts.hhmm(run.from)}–${Texts.hhmm(run.to)}"
                    }
                    m += 6
                }
            }
            bmp.recycle()
        }
        val real = listOf(Range(0, 120), Range(390, 930), Range(1050, 1440)) // графік зі скриншота
        val at = date.atStartOfDay(KYIV).plusMinutes(1351)
        shot("21_ring_solid", "svitlobot_x", snap(false, true).copy(today = DaySchedule(LocalDate.now(KYIV), real, "ScheduleApplies", "yasno")), dp = 401 to 212)
        val pic = Widgets.ring(Snapshot(true, null, null, DaySchedule(date, real, "ScheduleApplies", "yasno"), null, null, at, emptyList()), null, at, Theme.DARK, "", false)
        File("build/preview/21_ring.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(real, 1351)
        for (n in 0 until 1440 step 9) check(real, n)
        for (from in 0 until 1440 step 30) for (to in from + 30..1440 step 30) check(listOf(Range(from, to)), 1351)
        assertTrue("порожні дуги (${bad.size}): ${bad.take(40)}", bad.isEmpty())
    }

    /** Тап по назві адреси перемикає лише свій віджет, по колу й лише між налаштованими адресами. */
    @Test
    fun tapOnNameShowsNextAddress() {
        val s = Settings(ctx)
        val sh = org.robolectric.Shadows.shadowOf(android.appwidget.AppWidgetManager.getInstance(ctx))
        for ((cls, layout, tap) in listOf(
            Triple(SvitloWidget::class.java, R.layout.widget, R.id.status),
            Triple(SvitloWidgetLarge::class.java, R.layout.widget_large, R.id.swap),
            Triple(SvitloWidgetSmall::class.java, R.layout.widget_small, R.id.place),
        )) {
            s.profiles = listOf(0, 1, 2, 3)
            for (i in 0..3) Prefs(ctx, i).apply {
                name = "Адреса $i"; group = if (i == 2) "" else "1.1"; channel = ""; snapshot = snap(true, false)
                lastAttempt = System.currentTimeMillis()
            }
            s.profiles = listOf(0)
            val a = sh.createWidget(cls, layout)
            val b = sh.createWidget(cls, layout)
            Widgets.renderAll(ctx)
            assertEquals(View.GONE, sh.getViewFor(a).findViewById<View>(R.id.swap).visibility) // адреса одна — кнопки немає
            s.profiles = listOf(0, 1, 2, 3)
            Widgets.renderAll(ctx)
            assertEquals(View.VISIBLE, sh.getViewFor(a).findViewById<View>(R.id.swap).visibility)
            val seen = (1..3).map {
                sh.getViewFor(a).findViewById<View>(tap).performClick()
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                s.widgetProfile(a)
            }
            assertEquals(listOf(1, 3, 0), seen) // друга не налаштована — пропускаємо
            assertEquals(0, s.widgetProfile(b))
            sh.getViewFor(b).findViewById<View>(tap).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(listOf(0, 1), listOf(s.widgetProfile(a), s.widgetProfile(b)))
            val shown = sh.getViewFor(b).findViewById<android.widget.TextView>(if (tap == R.id.place) R.id.since else R.id.status).text.toString()
            assertTrue(shown, shown.contains("Адреса 1"))
        }
    }

    @Test
    fun telegramNotificationFlipsWidget() {
        val p = Prefs(ctx)
        p.channel = "svitlobot_bukova4"
        p.channelTitle = "СвітлоБот ⚡ Бикова 4"
        p.group = "1.1"
        p.snapshot = snap(true, false)
        p.lastAttempt = System.currentTimeMillis() // щоб тест не ходив у мережу
        val svc = org.robolectric.Robolectric.buildService(TgNotifyService::class.java).get()
        val now = System.currentTimeMillis()
        val hm = java.time.Instant.ofEpochMilli(now).atZone(KYIV).toLocalTime().withSecond(0).withNano(0)
        fun post(pkg: String, title: String, text: String) {
            val n = android.app.Notification.Builder(ctx, "c").setContentTitle(title).setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info).build()
            @Suppress("DEPRECATION")
            val sbn = android.service.notification.StatusBarNotification(
                pkg, pkg, 1, null, 0, 0, 0, n, android.os.Process.myUserHandle(), now,
            )
            svc.onNotificationPosted(sbn)
        }
        // чужий чат і чужий застосунок — нічого не змінюється
        post("org.telegram.messenger", "Мама", "🔴 $hm Світло зникло")
        post("com.whatsapp", "СвітлоБот ⚡ Бикова 4", "🔴 $hm Світло зникло")
        org.junit.Assert.assertEquals(true, Prefs(ctx).snapshot!!.powerOn)
        // наш канал — миттєво «Світла немає»
        post("org.telegram.messenger", "СвітлоБот ⚡ Бикова 4", "🔴 $hm Світло зникло\n🕓 Воно було 2год 14хв")
        val s = Prefs(ctx).snapshot!!
        org.junit.Assert.assertEquals(false, s.powerOn)
        org.junit.Assert.assertEquals(hm, s.since!!.toLocalTime())
        shot("7_after_tg_notification", "svitlobot_bukova4", s)
    }

    @Test
    fun liveSearchSuggestsWhileTyping() {
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        val act = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val streets = listOf("бул. Бикова Леоніда", "вул. Бикова", "вул. Хрещатик", "бул. Шевченка Тараса").mapIndexed { i, n -> Yasno.Item(i, n) }
        var picked: Yasno.Item? = null
        val remote: (String) -> List<Yasno.Item> = { q -> StreetSearch.search(q) { c -> streets.filter { it.name.lowercase().contains(c.lowercase()) } } }
        val m = MainActivity::class.java.declaredMethods.first { it.name == "liveSearch" && it.parameterCount == 6 }
        m.isAccessible = true
        val accept: (String) -> Boolean = { q -> StreetSearch.candidates(q).isNotEmpty() }
        m.invoke(act, "Вулиця", "Почни вводити, напр. бул. Бик", remote, accept, null, { it: Yasno.Item -> picked = it })
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog
        val et = findView<android.widget.EditText>(dialog.window!!.decorView)!!
        val list = findView<android.widget.ListView>(dialog.window!!.decorView)!!
        // ще до першої літери видно, куди піде адреса
        dialogShot(dialog, "17_live_search_start")
        val seen = arrayListOf<View>()
        dialog.window!!.decorView.findViewsWithText(seen, "Пошук через Yasno: адреса йде лише туди", View.FIND_VIEWS_WITH_TEXT)
        org.junit.Assert.assertEquals(1, seen.size)
        et.setText("бул. Бик")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        // пошук іде у фоновому потоці — чекаємо, поки підказки з'являться
        repeat(50) { if (list.adapter.count == 0) { Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        org.junit.Assert.assertEquals("бул. Бикова Леоніда", list.adapter.getItem(0))
        dialogShot(dialog, "17_live_search")
        // тап по підказці
        list.performItemClick(list, 0, 0)
        org.junit.Assert.assertEquals("бул. Бикова Леоніда", picked?.name)
    }

    private fun dialogShot(dialog: android.app.Dialog, name: String) {
        val v = dialog.window!!.decorView
        val d = ctx.resources.displayMetrics.density
        v.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((560 * d).toInt(), View.MeasureSpec.AT_MOST))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val bmp = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        Canvas(bmp).also { it.drawColor(Color.rgb(11, 16, 22)); v.draw(it) }
        File("build/preview").mkdirs()
        File("build/preview/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private inline fun <reified T : View> findView(v: View): T? = findViewOf(v, T::class.java)

    private fun <T : View> findViewOf(v: View, cls: Class<T>): T? {
        if (cls.isInstance(v)) return cls.cast(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findViewOf(v.getChildAt(i), cls)?.let { return it }
        return null
    }

    @Test
    fun scheduleChangeNotifiesOnlyForSameSource() {
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val p = Prefs(ctx)
        p.group = "1.1"
        val now = ZonedDateTime.now(KYIV)
        val d = now.toLocalDate()
        fun snapWith(source: String, ranges: List<Range>) = Snapshot.EMPTY.copy(today = DaySchedule(d, ranges, "ScheduleApplies", source))
        Notifier.onUpdate(ctx, p, snapWith("yasno", listOf(Range(0, 300))), now) // перший раз — тихо
        Notifier.onUpdate(ctx, p, snapWith("dtek", listOf(Range(0, 330))), now) // інше джерело — тихо
        org.junit.Assert.assertEquals(0, org.robolectric.Shadows.shadowOf(nm).allNotifications.size)
        Notifier.onUpdate(ctx, p, snapWith("dtek", listOf(Range(0, 330), Range(600, 720))), now) // справжня зміна
        val all = org.robolectric.Shadows.shadowOf(nm).allNotifications
        org.junit.Assert.assertEquals(1, all.size)
        org.junit.Assert.assertEquals("🗓 Графік на сьогодні змінено", all[0].extras.getString(android.app.Notification.EXTRA_TITLE))
    }

    @Test
    fun renderApp() {
        val p = Prefs(ctx)
        p.channel = ""
        p.group = "1.1"
        p.address = "бул. Бикова Леоніда, 4"
        p.setRegion(RegionDef.KYIV)
        p.snapshot = snap(null, false).copy(checked = listOf("канал", "Yasno"), errors = listOf("ДТЕК: timeout"))
        p.channel = "svitlobot_x"
        p.addEvents(fakeEvents(30))
        p.lastAttempt = System.currentTimeMillis()
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        val main = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        renderActivity(main, "6_app")
        main.findViewById<View>(R.id.stats_m).performClick()
        renderActivity(main, "6_app_month")
        p.snapshot = snap(false, true).copy(checked = listOf("канал", "Yasno", "ДТЕК"), why = listOf("ДТЕК: статус графіка — екстрені відключення"))
        renderActivity(org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get(), "6_app_emergency")
        renderActivity(org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "6_settings")
        // усе дозволено — картка дозволів згортається в один рядок
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(ctx.packageName, true)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        android.provider.Settings.Secure.putString(ctx.contentResolver, "enabled_notification_listeners", android.content.ComponentName(ctx, TgNotifyService::class.java).flattenToString())
        renderActivity(org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "6_settings_ok")
        renderActivity(org.robolectric.Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "6_home")
    }

    private fun renderActivity(act: android.app.Activity, name: String) {
        val root = act.findViewById<View>(android.R.id.content)
        val d = ctx.resources.displayMetrics.density
        val w = (400 * d).toInt()
        val h = (2600 * d).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val sv = (root as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
        val content = sv.getChildAt(0)
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        content.layout(0, 0, w, content.measuredHeight)
        val bmp = Bitmap.createBitmap(w, content.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(11, 16, 22))
        content.draw(c)
        File("build/preview").mkdirs()
        File("build/preview/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
