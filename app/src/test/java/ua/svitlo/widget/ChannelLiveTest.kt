// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/**
 * Повне оновлення адреси на справжніх каналах. Лише з LIVE=1.
 * LIVE_CASES: «канал|група|регіон|зіпсувати», через «;» — «зіпсувати» = 1 додає в історію чуже «зникло» сьогодні о 00:00.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelLiveTest {
    @Test
    fun liveRefresh() {
        assumeTrue(System.getenv("LIVE") == "1")
        val ctx: Context = ApplicationProvider.getApplicationContext()
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        val sb = StringBuilder()
        for (case in (System.getenv("LIVE_CASES") ?: "svitlobot_bukova4|1.1|kyiv|0").split(';')) {
            val (ch, gr, reg, spoil) = case.split('|')
            val p = Prefs(ctx, Settings(ctx).newProfile())
            p.channel = ch; p.group = gr; p.regionKey = reg
            p.backfilled = true
            if (spoil == "1") p.addEvents(listOf(Repo.evtNow(false, ZonedDateTime.now(KYIV).toLocalDate().atStartOfDay(KYIV))))
            val t = System.currentTimeMillis()
            val s = Repo.refresh(ctx, p.pid)
            val ui = Texts.state(s, ZonedDateTime.now(KYIV), true)
            sb.append("$case → ${ui.title} | ${ui.sub} | ${ui.next}\n  сьогодні: ${Texts.offHours(s.today)}; завтра: ${Texts.offHours(s.tomorrow)}\n")
            sb.append("  область: ${p.regionDef?.title}; джерела: ${s.checked}; помилки: ${s.errors}; ${System.currentTimeMillis() - t} мс\n")
        }
        java.io.File("build/refresh-live.txt").writeText(sb.toString())
    }
}
