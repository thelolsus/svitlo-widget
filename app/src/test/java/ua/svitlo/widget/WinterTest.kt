// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

/** Зимовий вигляд: картинки екранів (build/preview/w_*.png) і перевірка, що прикраси нічому не заважають. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-450dpi")
class WinterTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val k = ctx.resources.displayMetrics.density
    private val w = (384 * k).toInt()
    private val h = (832 * k).toInt()

    @Before
    fun setUp() {
        Winter.today = { LocalDate.of(2026, 12, 28) }
        Settings(ctx).winterLook = true
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(ctx.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(ctx.packageName, true)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        android.provider.Settings.Secure.putString(
            ctx.contentResolver, "enabled_notification_listeners",
            android.content.ComponentName(ctx, TgNotifyService::class.java).flattenToString(),
        )
    }

    @After
    fun tearDown() {
        Winter.today = { LocalDate.now(KYIV) }
    }

    private fun home(power: Boolean?) {
        val now = ZonedDateTime.now(KYIV)
        val d = now.toLocalDate()
        val nm = now.hour * 60 + now.minute
        val p = Prefs(ctx)
        p.group = "1.1"
        p.address = "бул. Бикова Леоніда, 4"
        p.setRegion(RegionDef.KYIV)
        p.channel = "svitlobot_x"
        val off = Range((nm - 80).coerceAtLeast(0), (nm + 130).coerceAtMost(1440))
        val today = if (power == false) listOf(Range(0, 210), off).filter { it.start < it.end } else listOf(Range(210, 390), Range((nm + 185).coerceAtMost(1430), 1440))
        p.snapshot = Snapshot(
            powerOn = power, since = now.minusMinutes(if (power == false) 80 else 314), tgNext = null,
            today = DaySchedule(d, today, "ScheduleApplies", "yasno"),
            tomorrow = DaySchedule(d.plusDays(1), listOf(Range(240, 480), Range(780, 1020)), "ScheduleApplies", "yasno"),
            notice = null, fetchedAt = now.minusMinutes(1), errors = emptyList(), checked = listOf("канал", "Yasno", "ДТЕК"),
        )
        val ev = mutableListOf<PowerEvt>()
        for (back in 7 downTo 0) {
            val day = d.minusDays(back.toLong()).atStartOfDay(KYIV)
            for ((a, b) in listOf(0 to 180 + back * 17, 690 to 900 + back * 11)) {
                if (day.plusMinutes(a.toLong()).isBefore(now)) ev += PowerEvt(day.plusMinutes(a.toLong()).toInstant().toEpochMilli(), false)
                if (day.plusMinutes(b.toLong()).isBefore(now)) ev += PowerEvt(day.plusMinutes(b.toLong()).toInstant().toEpochMilli(), true)
            }
        }
        p.addEvents(ev)
        p.lastAttempt = System.currentTimeMillis()
    }

    private fun lay(act: Activity, w: Int = this.w, h: Int = this.h): ViewGroup {
        val root = act.findViewById<ViewGroup>(android.R.id.content)
        root.dispatchApplyWindowInsets(
            android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, (37 * k).toInt(), 0, (15 * k).toInt()))
                .build(),
        )
        // двічі: шапки снігу ставлять свої межі вже під час розкладки
        repeat(2) {
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, h)
        }
        return root
    }

    private fun shot(act: Activity, name: String, bottom: Boolean = false, scroll: Int = 0) {
        val root = lay(act)
        val sv = root.getChildAt(0) as ScrollView
        sv.scrollTo(0, if (bottom) sv.getChildAt(0).height else (scroll * k).toInt())
        save(root, name)
    }

    private fun save(root: View, name: String) {
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/preview").mkdirs()
        File("build/preview/w_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Екран зі станом power. Відкриваємо ще без адреси — тоді він нічого не завантажує, — а дані даємо потім. */
    private inline fun <reified T : Activity> open(power: Boolean?, configured: Boolean = true): T {
        Prefs(ctx).group = ""
        Prefs(ctx).channel = ""
        val c = Robolectric.buildActivity(T::class.java).setup()
        if (configured) {
            home(power)
            c.pause().resume()
        }
        return c.get()
    }

    @Test
    fun pictures() {
        val on = open<MainActivity>(true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(9))
        shot(on, "on")
        shot(on, "on_mid", scroll = 420)
        shot(on, "on_bottom", bottom = true)
        val off = open<MainActivity>(false)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        shot(off, "off")
        shot(off, "off_bottom", bottom = true)
        val set = open<SettingsActivity>(true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        shot(set, "settings")
        shot(set, "settings_bottom", bottom = true)
        shot(open<HomeActivity>(true), "home")
    }

    /** Звичайний вигляд (без зими): ті самі екрани в стилі іконки. */
    @Test
    fun plainPictures() {
        Settings(ctx).winterLook = false
        val on = open<MainActivity>(true)
        shot(on, "plain_on")
        shot(on, "plain_on_scrolled", scroll = 60)
        shot(on, "plain_on_bottom", bottom = true)
        MainActivity::class.java.getDeclaredMethod("profileMenu").apply { isAccessible = true }.invoke(on)
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        save(d.window!!.decorView.apply {
            measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
            layout(0, 0, measuredWidth, measuredHeight)
        }, "plain_menu")
        d.dismiss()
        shot(open<MainActivity>(false), "plain_off")
        val set = open<SettingsActivity>(true)
        shot(set, "plain_settings")
        shot(set, "plain_settings_mid", scroll = 620)
        shot(set, "plain_settings_bottom", bottom = true)
        shot(open<HomeActivity>(true), "plain_home")
        shot(open<MainActivity>(null), "plain_unknown")
        shot(open<MainActivity>(null, configured = false), "plain_welcome")
    }

    @Test
    fun welcomePicture() {
        shot(open<MainActivity>(null, configured = false).also { ShadowSystemClock.advanceBy(Duration.ofSeconds(3)) }, "welcome")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w832dp-h384dp-land-450dpi")
    fun landscapePicture() = wide("land", 832, 384)

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1280dp-xhdpi")
    fun tabletPicture() = wide("tablet", 800, 1280)

    private fun wide(name: String, ww: Int, hh: Int) {
        val act = open<MainActivity>(true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
        for ((part, bottom) in listOf("" to false, "_bottom" to true)) {
            val root = lay(act, (ww * k).toInt(), (hh * k).toInt())
            val sv = root.getChildAt(0) as ScrollView
            sv.scrollTo(0, if (bottom) sv.getChildAt(0).height else 0)
            save(root, name + part)
        }
    }

    /** Кадри для ролика: світло є → зникло → з'явилося. Лише коли задано WINTER_FRAMES=1. */
    @Test
    fun frames() {
        org.junit.Assume.assumeTrue(System.getenv("WINTER_FRAMES") == "1")
        val act = open<MainActivity>(true)
        val root = lay(act)
        val sv = root.getChildAt(0) as ScrollView
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        val step = 66L
        val out = File("build/preview/frames").apply { deleteRecursively(); mkdirs() }
        val sw = 405
        val sh = sw * h / w
        val name = MainActivity::class.java.getDeclaredMethod("updateUi").apply { isAccessible = true }
        for (i in 0 until 150) {
            if (i == 45) { home(false); name.invoke(act); lay(act) }
            if (i == 90) { home(true); name.invoke(act); lay(act) }
            sv.scrollTo(0, 0)
            val top = Bitmap.createBitmap(sw * 2 + 12, sh, Bitmap.Config.ARGB_8888)
            val c = Canvas(top)
            c.drawColor(0xFF05080F.toInt())
            for (side in 0..1) {
                sv.scrollTo(0, if (side == 0) 0 else sv.getChildAt(0).height)
                c.save()
                c.translate(side * (sw + 12f), 0f)
                c.clipRect(0, 0, sw, sh)
                c.scale(sw / w.toFloat(), sw / w.toFloat())
                root.draw(c)
                c.restore()
            }
            File(out, "%03d.png".format(i)).outputStream().use { top.compress(Bitmap.CompressFormat.PNG, 100, it) }
            ShadowSystemClock.advanceBy(Duration.ofMillis(step))
        }
    }

    // ---------- «Увімкнути зиму?» ----------

    private fun idle(ms: Long) = org.robolectric.shadows.ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)

    /** Головний екран із вибраною адресою, коли про зиму ще не питали. */
    private fun fresh(intent: android.content.Intent? = null): org.robolectric.android.controller.ActivityController<MainActivity> {
        Settings(ctx).winterLook = null
        org.robolectric.shadows.ShadowDialog.reset()
        Prefs(ctx).group = ""
        val c = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        home(true)
        c.pause().resume()
        refocus(c)
        return c
    }

    /** Поверх екрана було інше вікно, тепер немає (так само — коли застосунок щойно відкрили). */
    private fun refocus(c: org.robolectric.android.controller.ActivityController<MainActivity>) {
        c.windowFocusChanged(false).windowFocusChanged(true)
    }

    private fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing && it.findViewById<View>(R.id.winter_yes) != null }
    private fun layers(a: Activity) = a.findViewById<ViewGroup>(android.R.id.content).childCount

    @Test
    fun askYesTurnsWinterOn() {
        val c = fresh()
        assertNull("одразу не вискакує", dialog())
        idle(900)
        val d = dialog()
        assertNotNull(d)
        assertEquals(1, layers(c.get())) // поки не погодились — звичайний вигляд
        d!!.findViewById<View>(R.id.winter_yes).performClick()
        idle(50)
        assertEquals(true, Settings(ctx).winterLook)
        assertEquals(2, layers(c.get())) // екран перебудувався, сніг є
        refocus(c)
        idle(1500)
        assertNull("удруге не питаємо", dialog())
    }

    @Test
    fun askNoKeepsUsualLook() {
        for (back in listOf(false, true)) {
            val c = fresh()
            idle(900)
            if (back) dialog()!!.cancel() else dialog()!!.findViewById<View>(R.id.winter_no).performClick()
            idle(50)
            assertEquals(false, Settings(ctx).winterLook)
            assertEquals(1, layers(c.get()))
            c.pause().resume()
            refocus(c)
            idle(1500)
            assertNull("удруге не питаємо (back=$back)", dialog())
        }
    }

    /** Поворот екрана без відповіді — питання з'являється знову, а не губиться. */
    @Test
    fun askSurvivesRotation() {
        val c = fresh()
        idle(900)
        assertNotNull(dialog())
        c.recreate()
        refocus(c)
        idle(900)
        assertNull(Settings(ctx).winterLook)
        assertNotNull(dialog())
    }

    @Test
    fun askOnlyWhenItMakesSense() {
        // адреси ще немає
        Settings(ctx).winterLook = null
        Prefs(ctx).group = ""
        Prefs(ctx).channel = ""
        refocus(Robolectric.buildActivity(MainActivity::class.java).setup())
        idle(1500)
        assertNull(dialog())
        // відкрили з «!» — людині не до зими, спитаємо наступного разу
        val c = fresh(android.content.Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_PROBLEMS, true))
        idle(1500)
        assertNull(dialog())
        c.pause().stop().start().resume()
        refocus(c)
        idle(900)
        assertNotNull(dialog())
        // не сезон
        for (d in listOf(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 7, 15), LocalDate.of(2027, 11, 30))) {
            Winter.today = { d }
            fresh()
            idle(1500)
            assertNull("$d", dialog())
        }
    }

    /** Поверх екрана вже є інше вікно (вибір адреси, запит дозволу) — чекаємо, поки його закриють. */
    @Test
    fun askWaitsForOtherWindows() {
        val c = fresh()
        idle(300)
        c.windowFocusChanged(false)
        idle(1500)
        assertNull(dialog())
        c.windowFocusChanged(true)
        idle(900)
        assertNotNull(dialog())
    }

    /** Екран перестворився: адреса не стрибає назад на ту, з чийого віджета відкрили, і «Що не так» не вискакує вдруге. */
    @Test
    fun recreateDoesNotRepeatIntent() {
        val s = Settings(ctx)
        val second = s.newProfile()
        val toasts = { org.robolectric.shadows.ShadowToast.shownToastCount() }
        for (rotate in listOf(false, true)) {
            s.winterLook = true
            val c = Robolectric.buildActivity(
                MainActivity::class.java,
                android.content.Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_PROFILE, second).putExtra(MainActivity.EXTRA_PROBLEMS, true),
            ).setup()
            assertEquals(second, s.current)
            assertTrue(toasts() > 0) // «Помилок немає»
            val old = c.get()
            s.current = 0 // вибрали іншу адресу
            org.robolectric.shadows.ShadowToast.reset()
            if (rotate) c.recreate() else {
                s.winterLook = false // перемкнули в ⚙
                c.pause().resume()
            }
            idle(50)
            assertTrue("екран справді новий", old !== c.get())
            assertEquals("rotate=$rotate", 0, s.current)
            assertEquals("rotate=$rotate", 0, toasts())
        }
    }

    /** Екран повернули, поки шукалась адреса: відповідь прийшла вже закритому екрану, і вікно з нею показувати ніде. */
    @Test
    fun lateSearchResultIsIgnored() {
        for (rotate in listOf(false, true)) {
            val c = Robolectric.buildActivity(MainActivity::class.java).setup()
            val gate = java.util.concurrent.CountDownLatch(1)
            val worker = java.util.concurrent.atomic.AtomicReference<Thread>()
            var shown = false
            val work = { worker.set(Thread.currentThread()); gate.await() }
            val done = { _: Any? -> shown = true }
            MainActivity::class.java.declaredMethods.single { it.name == "bg" }.apply { isAccessible = true }.invoke(c.get(), work, done)
            if (rotate) c.recreate()
            while (worker.get() == null) Thread.sleep(5)
            gate.countDown()
            worker.get().join(5000)
            idle(50)
            assertEquals("rotate=$rotate", !rotate, shown)
        }
    }

    /** Навесні вигляд сам стає звичайним і вимикач ховається, а в грудні все повертається без запитань. */
    @Test
    fun springTurnsWinterOff() {
        fun check(date: LocalDate, on: Boolean) {
            Winter.today = { date }
            assertEquals("$date", on, Winter.on(ctx))
            assertEquals("$date", if (on) 2 else 1, layers(open<MainActivity>(true)))
            assertEquals("$date", if (on) View.VISIBLE else View.GONE, open<SettingsActivity>(true).findViewById<View>(R.id.sw_winter).visibility)
        }
        check(LocalDate.of(2027, 2, 28), true)
        check(LocalDate.of(2027, 3, 1), false)
        check(LocalDate.of(2027, 12, 1), true)
        assertEquals(true, Settings(ctx).winterLook)
    }

    @Test
    fun askPicture() = askShot("ask", w, h)

    @Test
    @Config(sdk = [34], qualifiers = "w832dp-h384dp-land-450dpi")
    fun askLandscapePicture() = askShot("ask_land", (832 * k).toInt(), (384 * k).toInt())

    /** Малий екран і великий шрифт: вікно ціле, до кнопок принаймні можна докрутити. */
    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h533dp-320dpi")
    fun askSmallPictures() {
        for (f in listOf(1f, 1.3f, 2f)) {
            org.robolectric.RuntimeEnvironment.setFontScale(f)
            askShot("ask_small_$f", (320 * k).toInt(), (533 * k).toInt(), fits = f < 2f)
        }
    }

    private fun askShot(name: String, ww: Int, hh: Int, fits: Boolean = true) {
        val c = fresh()
        idle(900)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        val v = dialog()!!.findViewById<View>(R.id.winter_ask)
        val dw = minOf((ww * 0.92f).toInt(), (380 * k).toInt())
        v.measure(View.MeasureSpec.makeMeasureSpec(dw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((hh * 0.9f).toInt(), View.MeasureSpec.AT_MOST))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val root = lay(c.get(), ww, hh)
        val bmp = Bitmap.createBitmap(ww, hh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        root.draw(cv)
        cv.drawColor(0x99000000.toInt())
        cv.translate((ww - v.width) / 2f, (hh - v.height) / 2f)
        // clipToOutline діє лише на апаратному полотні — тут обрізаємо кути самі
        cv.clipPath(android.graphics.Path().apply { addRoundRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), 28 * k, 28 * k, android.graphics.Path.Direction.CW) })
        v.draw(cv)
        File("build/preview").mkdirs()
        File("build/preview/w_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val yes = v.findViewById<View>(R.id.winter_yes)
        val r = android.graphics.Rect(0, 0, yes.width, yes.height)
        (v as ViewGroup).offsetDescendantRectToMyCoords(yes, r)
        val sv = v.getChildAt(0) as android.widget.ScrollView
        val seen = yes.height > 0 && r.bottom <= v.height
        println("$name: до низу кнопки ${(r.bottom / k).toInt()} dp, прокрутка ${sv.canScrollVertically(1)}")
        assertTrue("$name: кнопку видно (${r.bottom} з ${v.height})", seen || !fits && sv.canScrollVertically(1))
        assertTrue("$name: сніг не розтягнув вікно", v.height <= sv.getChildAt(0).height)
        println("$name: вікно ${(v.width / k).toInt()}×${(v.height / k).toInt()} dp")
    }

    // ---------- решта ----------

    /** Клавіатура (відступ знизу, як на Android 15+) не має ховати поле каналу й кнопку «Зберегти». */
    @Test
    fun keyboardDoesNotHideChannelField() {
        for (winter in listOf(true, false)) {
            Settings(ctx).winterLook = winter
            val act = open<HomeActivity>(true)
            val root = lay(act)
            val sv = root.getChildAt(0) as ScrollView
            val field = act.findViewById<View>(R.id.channel)
            field.requestFocus()
            val keyboard = (300 * k).toInt()
            root.dispatchApplyWindowInsets(
                android.view.WindowInsets.Builder()
                    .setInsets(android.view.WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, (37 * k).toInt(), 0, keyboard))
                    .build(),
            )
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, h)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(600, java.util.concurrent.TimeUnit.MILLISECONDS)
            sv.computeScroll()
            val save = act.findViewById<View>(R.id.save_channel)
            val r = android.graphics.Rect(0, 0, save.width, save.height)
            sv.offsetDescendantRectToMyCoords(save, r)
            assertTrue("winter=$winter: низ кнопки ${r.bottom - sv.scrollY}, клавіатура з ${h - keyboard}", r.bottom - sv.scrollY <= h - keyboard)
        }
    }

    /** Енергозбереження (часто саме тоді, коли світла немає): сніг завмирає й не витрачає кадрів. */
    @Test
    fun powerSaveStopsSnow() {
        for (save in listOf(false, true)) {
            shadowOf(ctx.getSystemService(android.os.PowerManager::class.java)).setIsPowerSaveMode(save)
            val snow = open<MainActivity>(true).findViewById<ViewGroup>(android.R.id.content).getChildAt(1)
            assertEquals(!save, snow.javaClass.getDeclaredField("moving").apply { isAccessible = true }.getBoolean(snow))
        }
    }

    /** Сніг лежить поверх екрана — кнопки під ним мають натискатися. */
    @Test
    fun snowDoesNotBlockTouches() {
        val act = open<MainActivity>(true)
        val root = lay(act)
        val btn = act.findViewById<View>(R.id.stats_m)
        val sv = root.getChildAt(0) as ScrollView
        // у перехідній збірці вгорі ще картка «Світло переїжджає», тож місце кнопки рахуємо, а не вгадуємо
        val r = android.graphics.Rect(0, 0, btn.width, btn.height)
        sv.offsetDescendantRectToMyCoords(btn, r)
        sv.scrollTo(0, r.top - h / 2)
        val at = IntArray(2)
        val base = IntArray(2)
        btn.getLocationInWindow(at)
        root.getLocationInWindow(base)
        var taps = 0
        btn.setOnClickListener { taps++ }
        val x = at[0] - base[0] + btn.width / 2f
        val y = at[1] - base[1] + btn.height / 2f
        val t = SystemClock.uptimeMillis()
        assertTrue("кнопка в межах екрана: $y", y > 0 && y < h)
        root.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(1, taps)
    }

    /** Вимикач стоїть унизу ⚙ — після нього екран має лишитися на тому ж місці, а не стрибнути вгору. */
    @Test
    fun switchKeepsScrollPosition() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val sv = lay(c.get()).getChildAt(0) as ScrollView
        sv.scrollTo(0, 900)
        assertEquals(900, sv.scrollY)
        c.get().findViewById<View>(R.id.sw_winter).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val after = lay(c.get()).getChildAt(0) as ScrollView
        assertEquals(false, Settings(ctx).winterLook)
        assertEquals(1, (after.parent as ViewGroup).childCount) // снігу вже немає
        assertEquals(900, after.scrollY)
    }

    /** Головний екран, що чекав під ⚙, після вимикача перебудовується сам. */
    @Test
    fun mainPicksUpSwitch() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        fun layers() = c.get().findViewById<ViewGroup>(android.R.id.content).childCount
        val before = c.get()
        assertEquals(2, layers()) // екран + сніг
        c.pause()
        Settings(ctx).winterLook = false
        c.resume()
        org.robolectric.shadows.ShadowLooper.idleMainLooper() // recreate() виконується наступним повідомленням
        assertTrue("екран має перебудуватися", c.get() !== before)
        assertEquals(1, layers())
    }

    /** Стан гірлянди: світло є — горить, немає — темна, немає даних — ледь жевріє. */
    @Test
    fun garlandFollowsPower() {
        fun kind(a: Activity): Kind {
            val w = MainActivity::class.java.getDeclaredField("winter").apply { isAccessible = true }.get(a)
            val g = Winter::class.java.getDeclaredField("garland").apply { isAccessible = true }.get(w)
            return g.javaClass.getDeclaredMethod("getKind").invoke(g) as Kind
        }
        assertEquals(Kind.ON, kind(open<MainActivity>(true)))
        assertEquals(Kind.OFF, kind(open<MainActivity>(false)))
        val act = open<MainActivity>(null, configured = false)
        assertEquals(Kind.ON, kind(act)) // адреси ще немає — просто святково
        Prefs(ctx).group = "1.1"
        Prefs(ctx).snapshot = Snapshot.EMPTY
        MainActivity::class.java.getDeclaredMethod("updateUi").apply { isAccessible = true }.invoke(act)
        assertEquals(Kind.UNKNOWN, kind(act))
    }

    /** Вимикач у ⚙ повертає звичайний вигляд, і головний екран підхоплює це сам. */
    @Test
    fun switchOffReturnsUsualLook() {
        val content = { a: Activity -> a.findViewById<ViewGroup>(android.R.id.content) }
        assertEquals(2, content(open<MainActivity>(true)).childCount) // екран + сніг
        val set = open<SettingsActivity>(true)
        val page = { a: Activity -> (content(a).getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup }
        val withWinter = page(set).childCount
        set.findViewById<View>(R.id.sw_winter).performClick()
        assertEquals(false, Settings(ctx).winterLook)
        val plain = open<SettingsActivity>(true)
        assertEquals(1, content(plain).childCount)
        assertEquals(withWinter - 2, page(plain).childCount) // без гірлянди й кварталу
        val plainMain = open<MainActivity>(true)
        assertEquals(1, content(plainMain).childCount)
        shot(plainMain, "switched_off")
        assertNotNull(plainMain.findViewById<View>(R.id.now_card))
        assertNull(plainMain.findViewById<View>(R.id.sw_winter))
    }
}
