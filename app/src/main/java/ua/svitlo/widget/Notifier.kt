// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/** Сповіщення: світло зникло/з'явилося, нагадування перед відключенням, графік, екстрені. */
object Notifier {
    private const val CH_POWER = "power"
    private const val CH_REMIND = "remind"
    private const val CH_SCHED = "schedule"
    private const val CH_EMERG = "emergency"
    private const val CH_STATUS = "status"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return // до Android 8 каналів немає
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_POWER, "Світло зникло / з'явилося", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CH_REMIND, "Нагадування перед відключенням", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CH_SCHED, "Новий графік", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_EMERG, "Екстрені відключення", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CH_STATUS, "Стан світла (постійне)", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            ),
        )
    }

    fun schedSig(ranges: List<Range>) = ranges.joinToString(",") { "${it.start}-${it.end}${if (it.possible) "?" else ""}" }

    private fun spans(ranges: List<Range>) =
        ranges.joinToString(", ") { "${Texts.hhmm(it.start)}–${Texts.hhmm(it.end)}" + if (it.possible) " (можливо)" else "" }

    /** Викликається після кожного оновлення адреси. Перший раз лише запам'ятовує стан, нічого не надсилає. */
    fun onUpdate(ctx: Context, cfg: Prefs, snap: Snapshot, now: ZonedDateTime) {
        val s = Settings(ctx)
        val first = cfg.mark("init") == null

        // Світло зникло / з'явилося (лише з каналом — там реальний стан)
        if (cfg.channel.isNotBlank() && snap.powerOn != null && snap.since != null) {
            val key = "${snap.powerOn}|${snap.since.toEpochSecond()}"
            val old = cfg.mark("power")
            if (old != key) {
                cfg.setMark("power", key)
                val oldAt = old?.substringAfter('|')?.toLongOrNull()?.let { Instant.ofEpochSecond(it).atZone(KYIV) }
                // повернулися до старішої події — це виправлення (пост видалили), а не новина
                val fixed = oldAt != null && oldAt.isAfter(snap.since)
                if (!first && old != null && !fixed && s.notifyPower && Duration.between(snap.since, now).toMinutes() < 180) {
                    val was = oldAt?.takeIf { it.isBefore(snap.since) }?.let { Texts.duration(Duration.between(it, snap.since)) }
                    val title = if (snap.powerOn) "🟢 Світло з'явилося о ${Texts.time(snap.since, now)}"
                    else "🔴 Світло зникло о ${Texts.time(snap.since, now)}"
                    val body = listOfNotNull(
                        cfg.name,
                        was?.let { if (snap.powerOn) "не було $it" else "було $it" },
                        Texts.state(snap, now, true).next.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    post(ctx, CH_POWER, 100 + cfg.pid, title, body, cfg.pid)
                }
            }
        }

        // Екстрені відключення
        // ключ «1|текст каналу»: новий пост (напр. «Аварійні ремонтні роботи») під час екстрених — теж сповіщення
        val em = Texts.isEmergency(snap)
        val emKey = if (em) "1|${snap.notice.orEmpty()}" else "0"
        val oldKey = cfg.mark("emerg")
        val oldEm = oldKey?.startsWith("1") == true
        if (emKey != oldKey) {
            cfg.setMark("emerg", emKey)
            val newPost = em && oldEm && !snap.notice.isNullOrBlank()
            if (em && (!oldEm || newPost) && !first && s.notifyEmergency) {
                val repair = snap.notice?.contains("ремонтні роботи", true) == true
                post(
                    ctx, CH_EMERG, 200 + cfg.pid, if (repair) "⚠ Аварійні ремонтні роботи" else "⚠ Екстрені відключення",
                    "${cfg.name} · " + (snap.notice ?: snap.attention ?: "графік зараз не діє"), cfg.pid,
                )
            }
        }

        // Графік на завтра опубліковано / графік змінено
        for ((day, label) in listOf(snap.today to "сьогодні", snap.tomorrow to "завтра")) {
            if (day == null || day.ranges.isEmpty()) continue
            // джерело в ключі: якщо Yasno тимчасово не відповів і графік узято з ДТЕК/каналу,
            // години можуть трохи відрізнятися — це не «зміна графіка», сповіщати не треба
            val sig = "${day.source}|${schedSig(day.ranges)}"
            val k = "sched_${day.date}"
            val old = cfg.mark(k)
            if (old == sig) continue
            cfg.setMark(k, sig)
            if (first || !s.notifySchedule) continue
            val sameSource = old != null && old.substringBefore('|') == day.source && old.contains('|')
            val title = when {
                old == null && label == "завтра" -> "🗓 Графік на завтра"
                sameSource -> "🗓 Графік на $label змінено"
                else -> continue
            }
            post(ctx, CH_SCHED, 300 + cfg.pid, title, "${cfg.name} · гр. ${cfg.group}: ${spans(day.ranges)}", cfg.pid)
        }

        if (first) cfg.setMark("init", "1")
    }

    /** Наступне чітке відключення за графіком (хвилини від півночі сьогодні, може бути > 1440). */
    fun nextOutage(snap: Snapshot?, now: ZonedDateTime): Range? {
        if (snap == null) return null
        val nowMin = now.hour * 60 + now.minute
        return Texts.absRanges(snap, now).firstOrNull { !it.possible && it.start > nowMin }
    }

    /** Нагадування «через N хв відключення». Викликається будильником. */
    fun remind(ctx: Context, pid: Int) {
        val s = Settings(ctx)
        if (!s.notifyRemind) return
        val cfg = Prefs(ctx, pid)
        val snap = cfg.snapshot ?: return
        val now = ZonedDateTime.now(KYIV)
        val nowMin = now.hour * 60 + now.minute
        val r = nextOutage(snap, now) ?: return
        val mins = r.start - nowMin
        if (mins > s.remindMinutes + 10) return
        if (cfg.channel.isNotBlank() && snap.powerOn == false) return // світла й так немає
        val key = "${now.toLocalDate()}|${r.start}"
        if (cfg.mark("remind") == key) return
        cfg.setMark("remind", key)
        val (pct, charging) = battery(ctx)
        val body = "${cfg.name} · ${Texts.hhmm(r.start)}–${Texts.hhmm(r.end)}\n" + Texts.chargeHint(pct, charging)
        if (Build.VERSION.SDK_INT >= 24) {
            // відлік «до відключення» тікає в сповіщенні сам; коли світло вимкнуть — сповіщення зникне
            val at = now.withSecond(0).withNano(0).plusMinutes(mins.toLong()).toInstant().toEpochMilli()
            post(ctx, CH_REMIND, 400 + pid, "⚡ Відключення о ${Texts.hhmm(r.start)}", body, pid, countdownTo = at)
        } else {
            post(ctx, CH_REMIND, 400 + pid, "⚡ Через ${Texts.duration(mins.toLong())} відключення", body, pid)
        }
    }

    private const val ID_STATUS = 50

    /**
     * Постійне сповіщення «Світло є · до відкл. 1:30» (якщо ввімкнене в ⚙). Викликається після кожного
     * перемальовування віджетів. Час до зміни тікає сам (хронометр), тож оновлювати щохвилини не треба.
     */
    fun status(ctx: Context) {
        val s = Settings(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        if (!s.statusNotif || Move.silent(ctx)) {
            runCatching { nm.cancel(ID_STATUS) }
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(ctx)
        val cfg = Prefs(ctx, s.current)
        val snap = cfg.snapshot
        val now = ZonedDateTime.now(KYIV)
        val ui = Texts.state(snap, now, cfg.channel.isNotBlank())
        val cd = Texts.countdown(snap, now, ui.kind)
        val title = if (s.profiles.size > 1) "${ui.title} · ${cfg.name}" else ui.title
        val text = ui.next.ifBlank { ui.sub }
        val pi = PendingIntent.getActivity(
            ctx, 510,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(ctx, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(
                when (ui.kind) {
                    Kind.ON -> 0xFF22C55E.toInt()
                    Kind.OFF -> 0xFFEF4444.toInt()
                    Kind.UNKNOWN -> 0xFF94A3B8.toInt()
                },
            )
        if (cd != null && Build.VERSION.SDK_INT >= 24) {
            // у заголовку: «до відкл. · 1:29:41» — відлік іде сам
            val at = now.withSecond(0).withNano(0).plusMinutes(cd.first.toLong()).toInstant().toEpochMilli()
            b.setSubText(cd.second).setWhen(at).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            b.setContentText(text)
        } else if (cd != null) {
            b.setShowWhen(false).setContentText("${Widgets.timerText(cd.first)} ${cd.second} · $text")
        } else {
            b.setShowWhen(false).setContentText(text)
        }
        runCatching { nm.notify(ID_STATUS, b.build()) }
    }

    /** Заряд телефона (%, null — невідомо) і чи він зараз на зарядці. Працює на всіх версіях Android. */
    private fun battery(ctx: Context): Pair<Int?, Boolean> = runCatching {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null to false
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }.getOrDefault(null to false)

    /** countdownTo — момент (мс), до якого в сповіщенні тікає зворотний відлік; після нього сповіщення прибирається. */
    private fun post(ctx: Context, ch: String, id: Int, title: String, body: String, pid: Int, countdownTo: Long? = null) {
        if (Move.silent(ctx)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 500 + pid,
            Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_PROFILE, pid)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val now = ZonedDateTime.now(KYIV)
        // тихі години: сповіщення лишається в шторці, але без звуку, вібрації й спливання
        val quiet = Settings(ctx).isQuiet(now.hour * 60 + now.minute)
        val nb = NotificationCompat.Builder(ctx, ch)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(if (quiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setSilent(quiet)
        if (countdownTo != null) {
            nb.setWhen(countdownTo).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                .setSubText("до відключення")
                .setTimeoutAfter((countdownTo - System.currentTimeMillis() + 60_000).coerceAtLeast(60_000))
        }
        runCatching { NotificationManagerCompat.from(ctx).notify(id, nb.build()) }
    }
}
