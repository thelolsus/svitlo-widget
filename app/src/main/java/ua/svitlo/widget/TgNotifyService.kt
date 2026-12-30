// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.Instant

/**
 * Живе, поки користувач дав «Доступ до сповіщень».
 * 1) Ловить сповіщення Telegram з каналу СвітлоБота → миттєво перемальовує віджет і підтягує свіже.
 * 2) Екран увімкнули → оновлення, якщо дані старші за 2 хв.
 * 3) Поки екран увімкнено — щохвилини перемальовує віджет без мережі (точні «ще N хв» і точка на колі).
 */
class TgNotifyService : NotificationListenerService() {

    private var registered = false

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_TIME_TICK -> Widgets.renderAll(c)
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    Widgets.renderAll(c)
                    Live.refreshAsync(c, minGapMs = 2 * 60_000)
                }
            }
        }
    }

    override fun onListenerConnected() {
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, rx, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        Live.refreshAsync(this, minGapMs = 2 * 60_000)
    }

    override fun onListenerDisconnected() {
        if (registered) runCatching { unregisterReceiver(rx) }
        registered = false
        // Деякі прошивки (vivo) відключають сервіс — просимо систему підключити знову
        if (android.os.Build.VERSION.SDK_INT >= 24) runCatching { requestRebind(ComponentName(this, TgNotifyService::class.java)) }
    }

    override fun onDestroy() {
        if (registered) runCatching { unregisterReceiver(rx) }
        registered = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in TELEGRAM) return
        val n = extract(sbn.notification)
        val time = Instant.ofEpochMilli(sbn.postTime).atZone(KYIV)
        for (cfg in Prefs.all(this)) {
            if (cfg.channel.isBlank()) continue
            val texts = Parser.matchNotification(n, cfg.channelTitle.ifBlank { null }) ?: continue
            val ev = Parser.notifEvent(n, texts, time)
            if (ev != null) {
                val prev = cfg.snapshot ?: Snapshot.EMPTY
                if (prev.since == null || !prev.since.isAfter(ev.at)) {
                    val snap = prev.copy(powerOn = ev.on, since = ev.at, tgNext = ev.next ?: prev.tgNext, pausedAt = null)
                    cfg.snapshot = snap
                    cfg.addEvents(listOf(Repo.evtNow(ev.on, ev.at)))
                    runCatching { Notifier.onUpdate(this, cfg, snap, java.time.ZonedDateTime.now(KYIV)) }
                    Widgets.renderAll(this)
                }
            }
            // Будь-який пост каналу (світло, графік, екстрені) — одразу тягнемо свіже
            Live.refreshAsync(this, minGapMs = 10_000, pid = cfg.pid)
        }
    }

    companion object {
        internal fun extract(n: Notification): Parser.TgNotif {
            val e = n.extras
            val title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                ?: e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val texts = mutableListOf<String>()
            val times = HashMap<String, Long>()
            @Suppress("DEPRECATION")
            e.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { b ->
                val m = b as? Bundle ?: return@forEach
                val t = m.getCharSequence("text")?.toString() ?: return@forEach
                texts += t
                m.getLong("time").takeIf { it > 0 }?.let { times[t] = it }
            }
            e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { texts += it.toString() }
            e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { texts += it.toString() }
            e.getCharSequence(Notification.EXTRA_TEXT)?.let { texts += it.toString() }
            return Parser.TgNotif(title, texts.distinct(), times)
        }

        val TELEGRAM = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.messenger.beta",
            "org.thunderdog.challegram",
            "org.telegram.plus",
            "tw.nekomimi.nekogram",
            "xyz.nextalone.nagram",
            "com.exteragram.messenger",
            "uz.unnarsx.cherrygram",
        )

        fun isEnabled(ctx: Context) =
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    }
}
