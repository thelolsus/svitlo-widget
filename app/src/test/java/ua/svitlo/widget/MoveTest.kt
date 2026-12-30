// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowLooper

/** Переїзд на одне ім'я пакета. Нові збірки — testDebugUnitTest і testPlayUnitTest, стара — testBridgeUnitTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoveTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val pm get() = shadowOf(ctx.packageManager)
    private val bridge = BuildConfig.BRIDGE

    @Before
    fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        sign(ctx.packageName, "aa", 0)
    }

    @Suppress("DEPRECATION")
    private fun sign(pkg: String, key: String, code: Int) {
        val p = runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.getOrNull() ?: PackageInfo().apply { packageName = pkg }
        p.signatures = arrayOf(Signature(key))
        if (code > 0) p.versionCode = code
        if (p.applicationInfo == null) p.applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = pkg; uid = 12345 }
        pm.installPackage(p)
    }

    private fun fill() {
        val s = Settings(ctx)
        s.interval = 3; s.notifyRemind = false; s.themeMode = "light"
        s.setWidgetProfile(77, 1)
        Prefs(ctx, 0).apply { group = "5.1"; address = "вул. Тестова, 1"; channel = "svitlobot_test"; addEvents(listOf(PowerEvt(System.currentTimeMillis() - 5000, true))); lastAttempt = 1234567890123 }
        val id = s.newProfile()
        Prefs(ctx, id).apply { name = "Батьки «2»"; group = "2.2" }
        s.current = id
    }

    private fun wipe() = listOf("settings", "cfg", "cfg_1").forEach { ctx.getSharedPreferences(it, 0).edit().clear().commit() }

    @Test
    fun everythingSurvivesTheMove() {
        fill()
        val before = listOf("settings", "cfg", "cfg_1").map { ctx.getSharedPreferences(it, 0).all.toMap() }
        val json = Move.export(ctx)
        wipe()
        assertFalse(Prefs.all(ctx).any { it.configured })
        Move.import(ctx, json)
        assertEquals(before.mapIndexed { i, m -> if (i == 0) m.filterKeys { !it.startsWith("w_") } else m },
            listOf("settings", "cfg", "cfg_1").map { ctx.getSharedPreferences(it, 0).all.toMap() })
        assertEquals(listOf("5.1", "2.2"), Prefs.all(ctx).map { it.group })
        assertEquals("Батьки «2»", Prefs(ctx).name)
        assertEquals(1, Prefs(ctx, 0).events.size)
        // чужих файлів перенесення не чіпає
        Move.import(ctx, """{"update":{"code":["i",99]}}""")
        assertFalse(ctx.getSharedPreferences("update", 0).contains("code"))
    }

    /** Обидві версії налаштовано окремо: у старій три адреси, у новій одна з них. */
    @Test
    fun configuredNewAppGetsOnlyMissingAddresses() {
        fill()
        val s = Settings(ctx)
        Prefs(ctx, s.newProfile()).apply { name = "Дім"; channel = "svitlobot_other" }
        s.newProfile() // порожня — не потрібна
        val json = Move.export(ctx)
        wipe(); ctx.getSharedPreferences("cfg_2", 0).edit().clear().commit()
        s.interval = 15
        Prefs(ctx, 0).apply { channel = "SvitloBot_test"; group = "5.1" }
        assertEquals(2, Move.merge(ctx, json))
        val all = Prefs.all(ctx)
        assertEquals(listOf("Дім", "Батьки «2»", "Дім (2)"), all.map { it.name })
        assertEquals(listOf("SvitloBot_test", "", "svitlobot_other"), all.map { it.channel })
        assertEquals("2.2", all[1].group)
        assertEquals("свої налаштування лишилися", 15, s.interval)
        assertEquals(0, s.current)
        assertEquals("вдруге нічого не додає", 0, Move.merge(ctx, json))
    }

    @Test
    fun providerAnswersOnlyOurKey() {
        assumeTrue(bridge)
        fill()
        val p = Robolectric.buildContentProvider(MoveProvider::class.java).create(Move.OLD + ".move").get()
        fun refused() {
            assertThrows(SecurityException::class.java) { p.call("export", null, null) }
            assertThrows(SecurityException::class.java) { p.call("done", null, null) }
        }
        pm.setPackagesForUid(5001, "alien.app"); sign("alien.app", "bb", 1)
        ShadowBinder.setCallingUid(5001)
        refused() // чужий застосунок
        pm.setPackagesForUid(5002, Move.NEW); sign(Move.NEW, "bb", Move.BRIDGE_CODE)
        ShadowBinder.setCallingUid(5002)
        refused() // наше ім'я, але чужий ключ
        sign(Move.NEW, "aa", Move.BRIDGE_CODE)
        assertTrue(p.call("export", null, null)!!.getString("json")!!.contains("Батьки"))
        assertNull(p.call("щось", null, null))
        ShadowBinder.reset()
    }

    @Test
    fun oldVersionLeadsToTheNewOne() {
        assumeTrue(bridge)
        val card = { Move.card(ctx)!! }
        assertEquals(Move.Act.INSTALL, card().main.second)
        assertTrue(Move.pending(ctx))
        sign(Move.NEW, "aa", Move.BRIDGE_CODE - 1) // з Play, переносити ще не вміє
        assertEquals(Move.Act.INSTALL, card().main.second)
        sign(Move.NEW, "aa", Move.BRIDGE_CODE)
        assertEquals(Move.Act.OPEN_NEW, card().main.second)
        assertFalse(Move.silent(ctx))
        Move.markDone(ctx)
        assertTrue(Move.silent(ctx))
        assertEquals(Move.Act.DELETE_OLD, card().extra!!.second)
        pm.removePackage(Move.NEW) // нову видалили — стара знову працює
        assertFalse(Move.silent(ctx))
        assertEquals(Move.Act.INSTALL, card().main.second)
        sign(Move.NEW, "aa", Move.BRIDGE_CODE) // поставили ще раз: поки не налаштована, стара не мовчить
        assertFalse(Move.silent(ctx))
        assertEquals(Move.Act.OPEN_NEW, card().main.second)
    }

    @Test
    fun newVersionSaysWhatIsLeft() {
        assumeTrue(!bridge)
        assertNull(Move.card(ctx))
        sign(Move.OLD, "bb", 50) // чужий застосунок з тим самим ім'ям із Google Play
        assertNull(Move.card(ctx))
        sign(Move.OLD, "aa", 33)
        assertEquals(Move.Act.OPEN_OLD, Move.card(ctx)!!.main.second)
        sign(Move.OLD, "aa", Move.BRIDGE_CODE)
        assertNull("поки не перенесли — видаляти стару не пропонуємо", Move.card(ctx))
        Prefs(ctx, 0).group = "5.1"
        assertNull("адреси старої ще не забрали", Move.card(ctx))
        Move.merge(ctx, "{}")
        assertEquals(Move.Act.ADD_WIDGET to Move.Act.DELETE_OLD, Move.card(ctx)!!.let { it.main.second to it.extra!!.second })
        shadowOf(AppWidgetManager.getInstance(ctx)).createWidget(SvitloWidget::class.java, R.layout.widget)
        assertEquals(Move.Act.DELETE_OLD, Move.card(ctx)!!.main.second)
        assertEquals(if (BuildConfig.PLAY) "android.settings.APPLICATION_DETAILS_SETTINGS" else Intent.ACTION_DELETE, Move.deleteOld().action)
        assertEquals("package:ua.svitlo.widget", Move.deleteOld().dataString)
    }

    /** Весь шлях: порожній новий застосунок відкрили, стара версія віддала налаштування й замовкла. */
    @Test
    fun emptyNewAppTakesSettingsOnOpen() {
        assumeTrue(!bridge)
        fill()
        val json = Move.export(ctx)
        wipe()
        sign(Move.OLD, "aa", Move.BRIDGE_CODE)
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(Move.OLD + ".move", object : FakeProvider() {
            override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
                calls += method
                return Bundle().apply { if (method == "export") putString("json", json) }
            }
        })
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end && ("done" !in calls || a.findViewById<View>(R.id.move_card).visibility != View.VISIBLE)) {
            Thread.sleep(20)
            ShadowLooper.idleMainLooper()
        }
        assertEquals(listOf("export", "done"), calls.toList())
        assertEquals("Батьки «2»", Prefs(ctx).name)
        assertEquals("Налаштування перенесено", a.findViewById<TextView>(R.id.move_title).text.toString())
        assertTrue(a.findViewById<TextView>(R.id.subtitle).text.contains("2.2"))
    }

    @Test
    fun linksPointToTheNewFile() {
        val b = "https://github.com/x/y/releases/latest/download"
        assertTrue(ShareKit.group(b).contains("$b/Svitlo.apk"))
    }
}

open class FakeProvider : android.content.ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: android.net.Uri): String? = null
    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
    override fun delete(uri: android.net.Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: android.net.Uri, values: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
}
