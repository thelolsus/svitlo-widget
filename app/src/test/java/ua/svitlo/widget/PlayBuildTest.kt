// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowAlertDialog

/**
 * Чим версія з Google Play відрізняється від версії з GitHub. Той самий тест проходить обидві збірки —
 * testDebugUnitTest (GitHub) і testPlayUnitTest (Play), — тому скрізь порівнюємо з BuildConfig.PLAY.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayBuildTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val play = BuildConfig.PLAY

    /** Поради, яких у версії з Google Play бути не може. */
    private val apkWords = listOf("APK", "Play Захист", "Обмежене налаштування", "обмежені налаштування", "Сканувати застосунки")

    @Before
    fun work() {
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
    }

    private fun settings() = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()

    /** Увесь видимий текст. */
    private fun texts(v: View): String = when {
        v.visibility != View.VISIBLE -> ""
        v is ViewGroup -> (0 until v.childCount).joinToString("\n") { texts(v.getChildAt(it)) }
        v is TextView -> v.text.toString()
        else -> ""
    }

    @Test
    fun manifestSuitsTheStore() {
        // одне ім'я для GitHub і Play; старе (у Play воно зайняте чужим застосунком) — лише в перехідної збірки
        assertEquals(if (BuildConfig.BRIDGE) "ua.svitlo.widget" else "com.srx8.svitlo", ctx.packageName)
        assertEquals("Google Play приймає нові застосунки лише під Android 16", 36, ctx.applicationInfo.targetSdkVersion)
        val perms = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertEquals(!play, "android.permission.REQUEST_INSTALL_PACKAGES" in perms)
        assertEquals(!play, "android.permission.REQUEST_DELETE_PACKAGES" in perms)
        assertEquals(!play, "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in perms)
        assertTrue(perms.none { it.endsWith(".AD_ID") })
    }

    /** Перемикач «Дозволити використання у фоновому режимі» ввімкнено, а батарея все одно «Оптимізовано». */
    @Test
    fun batteryButtonLeadsToTheRightPlace() {
        val a = settings()
        val screen = texts(a.findViewById(android.R.id.content))
        assertTrue(screen, screen.contains("Робота у фоні без обмежень") && screen.contains("Потрібно «Не обмежено»"))
        while (shadowOf(a).nextStartedActivity != null) Unit
        Perms.list(a, Settings(a)).first { it.title.startsWith("Робота у фоні") }.fix(a)
        if (play) {
            assertNull(shadowOf(a).nextStartedActivity)
            val dlg = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(shadowOf(dlg).message.contains("Натисни на сам напис"))
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        val i = shadowOf(a).nextStartedActivity
        assertEquals(if (play) "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL" else "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", i.action)
        assertEquals("package:" + a.packageName, i.dataString)
    }

    @Test
    fun settingsOpenThePolicy() {
        val a = settings()
        a.findViewById<View>(R.id.privacy).performClick()
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals("https://github.com/thelolsus/svitlo-widget/blob/main/PRIVACY.md", i.dataString)
    }

    @Test
    fun settingsAndHelpSayNothingAboutApkInPlay() {
        val a = settings()
        val screen = texts(a.findViewById(android.R.id.content))
        assertTrue(screen.contains("Політика конфіденційності"))
        assertEquals(!play && !BuildConfig.BRIDGE && Updater.base() != null, a.findViewById<View>(R.id.check_update).visibility == View.VISIBLE)

        a.findViewById<View>(R.id.faq).performClick()
        val dlg = ShadowAlertDialog.getLatestAlertDialog()
        val help = shadowOf(dlg).message.toString()
        assertTrue(help.contains("іде лише в Yasno"))
        // «Сторінка» веде на GitHub, де лежить APK
        assertEquals(Updater.base() != null, dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility == View.VISIBLE)
        for (w in apkWords) if (play) assertFalse(w, (screen + help).contains(w))
        if (!play) assertTrue(screen.contains("Обмежене налаштування") && help.contains("Play Захист"))
    }

    @Test
    fun shareGivesStoreLinkInPlay() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.findViewById<View>(R.id.share).performClick()
        val menu = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(!play && !BuildConfig.BRIDGE, menu.items.any { it.contains("APK") })
        if (!play) return
        while (shadowOf(a).nextStartedActivity != null) Unit
        menu.clickOnItem(1)
        val sent = shadowOf(a).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertTrue(sent.getStringExtra(Intent.EXTRA_TEXT)!!.contains("https://play.google.com/store/apps/details?id=" + ctx.packageName))
    }

    /** Версію з GitHub замінили версією з Play, а в пам'яті лишилось «є оновлення». */
    @Test
    fun updateSavedByGithubVersionIsIgnoredInPlay() {
        ctx.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putInt("code", BuildConfig.VERSION_CODE + 1).putString("name", "99").putString("notes", "").commit()
        if (play || BuildConfig.BRIDGE) assertNull(Updater.available(ctx)) else assertNotNull(Updater.available(ctx))
    }
}
