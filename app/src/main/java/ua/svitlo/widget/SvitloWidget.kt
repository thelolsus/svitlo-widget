// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.AlarmManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class WSize { TINY, SMALL, MEDIUM, LARGE }

/** Спільна логіка для трьох розмірів віджета. */
abstract class BaseWidget(private val size: WSize) : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Widgets.render(ctx, mgr, ids, size)
        Sched.ensurePeriodic(ctx)
        // Захист від циклу WorkManager ↔ APPWIDGET_UPDATE: не частіше разу на хвилину
        if (System.currentTimeMillis() - Prefs(ctx, 0).lastAttempt > 60_000) Sched.refreshNow(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) {
        Widgets.render(ctx, mgr, intArrayOf(id), size)
    }

    override fun onEnabled(ctx: Context) = Sched.ensurePeriodic(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                Widgets.renderAll(ctx, refreshing = true)
                Sched.refreshNow(ctx)
            }
            ACTION_BOUNDARY -> {
                // Час зміни за графіком: одразу перемальовуємо (без мережі), потім підтягуємо свіже
                Widgets.renderAll(ctx)
                Sched.refreshNow(ctx)
            }
            ACTION_TICK -> {
                // якщо WorkManager уже щойно оновив — нічого не робимо
                if (System.currentTimeMillis() - (Prefs.all(ctx).maxOfOrNull { it.lastAttempt } ?: 0L) > 60_000) Sched.refreshNow(ctx)
            }
            ACTION_REMIND -> {
                Notifier.remind(ctx, intent.getIntExtra(EXTRA_PID, 0))
                Sched.scheduleNext(ctx)
            }
            ACTION_NEXT -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                if (id != 0) {
                    // показуємо збережене одразу; у мережу — лише якщо воно встигло застаріти
                    Settings(ctx).setWidgetProfile(id, Widgets.nextProfile(ctx, id))
                    Widgets.render(ctx, AppWidgetManager.getInstance(ctx), intArrayOf(id), size)
                    if (System.currentTimeMillis() - Prefs(ctx, Settings(ctx).widgetProfile(id)).lastAttempt > 5 * 60_000) Sched.refreshNow(ctx)
                }
            }
            ACTION_PINNED -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                if (id != -1) {
                    Settings(ctx).setWidgetProfile(id, intent.getIntExtra(EXTRA_PID, 0))
                    Widgets.renderAll(ctx)
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "ua.svitlo.widget.REFRESH"
        const val ACTION_BOUNDARY = "ua.svitlo.widget.BOUNDARY"
        const val ACTION_REMIND = "ua.svitlo.widget.REMIND"
        const val ACTION_TICK = "ua.svitlo.widget.TICK"
        const val ACTION_NEXT = "ua.svitlo.widget.NEXT"
        const val ACTION_PINNED = "ua.svitlo.widget.PINNED"
        const val EXTRA_PID = "pid"
    }
}

/** Середній 4×2 (стара назва класу — щоб уже додані віджети не зникли). */
class SvitloWidget : BaseWidget(WSize.MEDIUM) {
    companion object {
        const val ACTION_REFRESH = BaseWidget.ACTION_REFRESH
    }
}

/** Крихітний 1×1: лише коло з таймером у центрі. */
class SvitloWidgetTiny : BaseWidget(WSize.TINY)

/** Маленький 2×1: статус і таймер. */
class SvitloWidgetSmall : BaseWidget(WSize.SMALL)

/** Великий 4×4: + графік сьогодні/завтра і статистика за тиждень. */
class SvitloWidgetLarge : BaseWidget(WSize.LARGE)

class UpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try {
            Repo.refreshAll(applicationContext)
            runCatching { Updater.maybeCheck(applicationContext) }
        } finally {
            Widgets.renderAll(applicationContext)
            Sched.scheduleNext(applicationContext)
        }
        return Result.success()
    }
}

/** Оновлення напряму з потоку (для сервісу сповіщень), без черги WorkManager. */
object Live {
    private val running = AtomicBoolean(false)

    /** pid == null — усі адреси. */
    fun refreshAsync(ctx: Context, minGapMs: Long = 15_000, pid: Int? = null) {
        val app = ctx.applicationContext
        val last = if (pid != null) Prefs(app, pid).lastAttempt else Prefs.all(app).maxOfOrNull { it.lastAttempt } ?: 0
        if (System.currentTimeMillis() - last < minGapMs) return
        if (!running.compareAndSet(false, true)) return
        Thread {
            try {
                if (pid != null) Repo.refresh(app, pid) else Repo.refreshAll(app)
            } catch (_: Exception) {
            } finally {
                Widgets.renderAll(app)
                Sched.scheduleNext(app)
                running.set(false)
            }
        }.start()
    }
}

object Sched {
    private const val PERIODIC = "svitlo-periodic"
    private const val NOW = "svitlo-now"
    private const val CHAIN = "svitlo-chain"

    private fun net() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Запасне оновлення раз на 15 хв — мінімум, який дозволяє Android для періодичних задач. */
    fun ensurePeriodic(ctx: Context) {
        val req = PeriodicWorkRequest.Builder(UpdateWorker::class.java, 15, TimeUnit.MINUTES)
            .setConstraints(net())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun refreshNow(ctx: Context) {
        val req = OneTimeWorkRequest.Builder(UpdateWorker::class.java).setConstraints(net()).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    private fun widgetIntent(ctx: Context, action: String) =
        Intent(ctx, SvitloWidget::class.java).setAction(action)

    private fun alarm(ctx: Context, atMs: Long, pi: PendingIntent) {
        val am = ctx.service<AlarmManager>() ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(am, AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
        }
    }

    /**
     * Наступна перевірка через інтервал користувача (частіше — коли екстрені або скоро зміна за графіком),
     * будильник рівно на найближчу зміну за графіком і нагадування перед відключенням для кожної адреси.
     */
    fun scheduleNext(ctx: Context) {
        val s = Settings(ctx)
        val now = ZonedDateTime.now(KYIV)
        val nowMin = now.hour * 60 + now.minute
        val profiles = Prefs.all(ctx).filter { it.configured }
        val snaps = profiles.associateWith { it.snapshot }

        val toBoundary = snaps.values.mapNotNull { Texts.minutesToNextBoundary(it, now) }.minOrNull()
        var delay = s.interval.toLong()
        // Під час екстрених / без світла / перед зміною за графіком — щохвилини-дві
        val hot = snaps.values.any { Texts.isEmergency(it) } || (toBoundary != null && toBoundary <= 20)
        val offLive = profiles.any { it.channel.isNotBlank() && it.snapshot?.powerOn == false }
        if (hot) delay = minOf(delay, 2L)
        if (offLive) delay = minOf(delay, 3L)
        val req = OneTimeWorkRequest.Builder(UpdateWorker::class.java)
            .setInitialDelay(delay, TimeUnit.MINUTES)
            .setConstraints(net())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(CHAIN, ExistingWorkPolicy.REPLACE, req)

        val am = ctx.service<AlarmManager>() ?: return
        // Дубль тієї ж перевірки будильником: на vivo/Xiaomi WorkManager у фоні часто запізнюється на 10+ хв
        val tPi = PendingIntent.getBroadcast(
            ctx, 3, widgetIntent(ctx, BaseWidget.ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (profiles.isEmpty()) am.cancel(tPi)
        else alarm(ctx, System.currentTimeMillis() + delay * 60_000 + 15_000, tPi)
        val bPi = PendingIntent.getBroadcast(
            ctx, 2, widgetIntent(ctx, BaseWidget.ACTION_BOUNDARY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (toBoundary == null) am.cancel(bPi)
        else alarm(ctx, now.withSecond(0).withNano(0).plusMinutes(toBoundary.toLong()).plusSeconds(20).toInstant().toEpochMilli(), bPi)

        // Нагадування перед відключенням — окремий будильник на кожну адресу
        for ((p, snap) in snaps) {
            val pi = PendingIntent.getBroadcast(
                ctx, 1000 + p.pid,
                widgetIntent(ctx, BaseWidget.ACTION_REMIND).putExtra(BaseWidget.EXTRA_PID, p.pid),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val r = Notifier.nextOutage(snap, now)
            if (!s.notifyRemind || r == null) {
                am.cancel(pi)
                continue
            }
            val fireMin = r.start - s.remindMinutes
            if (fireMin <= nowMin) {
                Notifier.remind(ctx, p.pid) // вже у вікні нагадування
            } else {
                alarm(ctx, now.withSecond(0).withNano(0).plusMinutes((fireMin - nowMin).toLong()).toInstant().toEpochMilli(), pi)
            }
        }
    }

    fun cancel(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        wm.cancelUniqueWork(PERIODIC)
        wm.cancelUniqueWork(NOW)
        wm.cancelUniqueWork(CHAIN)
    }
}

/** Після перезавантаження телефона будильники зникають — ставимо знову. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Sched.ensurePeriodic(ctx)
        Sched.refreshNow(ctx)
    }
}
