// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.time.ZonedDateTime
import android.provider.Settings as SysSettings

/** Головний екран. HomeActivity — та сама логіка в режимі «Мій будинок» (адреса, група, канал), відкривається з ⚙. */
open class MainActivity : Activity() {

    /** true — екран «Мій будинок» замість головного. */
    protected open val setupMode = false
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            showNow(cfg)
            ticker.postDelayed(this, 30_000)
        }
    }

    companion object {
        const val EXTRA_PROFILE = "profile"
        const val EXTRA_PROBLEMS = "problems"
    }

    private lateinit var s: Settings
    /** Адреса, яку зараз редагуємо (беремо щоразу свіжою). */
    private val cfg: Prefs get() = Prefs(this, s.current)
    /** Статистика: 7 — тиждень, 30 — місяць. */
    private var statsDays = 7
    private var shownChannelPid = -1
    private var winter: Winter? = null
    private var winterAsk: android.app.Dialog? = null
    /** Цього разу відкривали «Що не так» — про зиму спитаємо іншим разом. */
    private var problemsSeen = false
    /** «Увімкнути зиму?» — трохи згодом, щоб спершу було видно сам екран (див. onWindowFocusChanged). */
    private val askWinter = Runnable {
        if (!isFinishing && !problemsSeen && Winter.shouldAsk(this, cfg)) winterAsk = Winter.ask(this)
    }

    private lateinit var attention: View
    private lateinit var address: TextView
    private lateinit var groupInfo: TextView
    private lateinit var channel: EditText
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        winter = Winter.dress(this)
        if (winter == null) Glow.dress(this)
        s = Settings(this)
        // екран може перестворитися (поворот, зимовий вигляд), а те, з чим його відкрили, виконуємо лише раз
        val first = savedInstanceState == null
        if (first) intent?.takeIf { it.hasExtra(EXTRA_PROFILE) }?.let { s.current = it.getIntExtra(EXTRA_PROFILE, 0) }
        attention = findViewById(R.id.attention)
        address = findViewById(R.id.address)
        groupInfo = findViewById(R.id.group_info)
        channel = findViewById(R.id.channel)
        info = findViewById(R.id.info)

        findViewById<View>(R.id.profile_btn).setOnClickListener { profileMenu() }
        findViewById<View>(R.id.welcome_pick).setOnClickListener { pickRegion() }
        findViewById<View>(R.id.welcome_group).setOnClickListener { manualGroup() }
        findViewById<View>(R.id.welcome_channel).setOnClickListener { startActivity(Intent(this, HomeActivity::class.java)) }
        findViewById<View>(R.id.now_sources).setOnClickListener {
            val sc = findViewById<android.widget.ScrollView>(R.id.scroll)
            val card = findViewById<View>(R.id.sources_card)
            sc.smoothScrollTo(0, findViewById<View>(R.id.main_block).top + card.top)
        }
        findViewById<View>(R.id.stats_w).setOnClickListener { statsDays = 7; showStats(cfg) }
        findViewById<View>(R.id.stats_m).setOnClickListener { statsDays = 30; showStats(cfg) }

        findViewById<Button>(R.id.pick_address).setOnClickListener { pickRegion() }
        findViewById<Button>(R.id.manual_group).setOnClickListener { manualGroup() }
        findViewById<Button>(R.id.save_channel).setOnClickListener {
            val c = cfg
            val name = Parser.channelFrom(channel.text.toString())
            if (name == null) {
                toast("Це не канал. Встав посилання t.me/svitlobot_…")
                return@setOnClickListener
            }
            if (name == c.channel) {
                // той самий канал — стан не скидаємо, але перевіряємо знову (чи існує, група з постів)
                channel.setText(name)
                val before = Triple(c.address, c.group, c.regionDef)
                refresh()
                if (name.isNotBlank()) autoFromChannel(c, before)
                return@setOnClickListener
            }
            c.channel = name
            channel.setText(c.channel)
            c.snapshot = c.snapshot?.copy(powerOn = null, since = null, tgNext = null, notice = null, volt = null, voltDay = null)
            c.setMark("power", null) // новий канал — без сповіщення про його останню подію
            val before = Triple(c.address, c.group, c.regionDef) // refresh() може сам підставити групу й область з постів — порівнюємо з тим, що було
            refresh()
            if (c.channel.isNotBlank()) autoFromChannel(c, before)
        }
        findViewById<Button>(R.id.find_channel).setOnClickListener { open("https://svitlobot.in.ua/map") }
        val openSettings = View.OnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        if (setupMode) {
            keepFieldAboveKeyboard()
            Ui.icon(findViewById(R.id.title), R.drawable.ic_home, "Мій будинок", Ui.GOLD, 26)
            findViewById<TextView>(R.id.subtitle).text = "Адреса, група і канал СвітлоБота"
            findViewById<TextView>(R.id.settings_btn).apply { Ui.icon(this, R.drawable.ic_back, ""); contentDescription = "Назад"; setOnClickListener { finish() } }
        } else {
            Ui.icon(findViewById(R.id.settings_btn), R.drawable.ic_gear, "", size = 20)
            findViewById<View>(R.id.settings_btn).setOnClickListener(openSettings)
        }
        findViewById<View>(R.id.perm_fix).setOnClickListener(openSettings)

        findViewById<Button>(R.id.update_btn).setOnClickListener { doUpdate(it as Button) }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Notifier.ensureChannels(this)
        checkUpdate(manual = false)
        Ui.icon(findViewById(R.id.pin), R.drawable.ic_add, "Віджет", Ui.GOLD)
        Ui.icon(findViewById(R.id.share), R.drawable.ic_share, "Поділитися", Ui.GOLD)
        Ui.icon(findViewById(R.id.sources_check), R.drawable.ic_refresh, "Перевірити", Ui.GOLD)
        Ui.icon(findViewById(R.id.sources_copy), R.drawable.ic_copy, "Скопіювати", Ui.GOLD)
        findViewById<Button>(R.id.pin).setOnClickListener { pinWidget() }
        findViewById<Button>(R.id.sources_check).setOnClickListener { toast("Перевіряю…"); refresh() }
        findViewById<Button>(R.id.sources_copy).setOnClickListener { copyDiagnostics() }
        findViewById<Button>(R.id.share).setOnClickListener { share() }
        updateUi()
        if (first && intent?.getBooleanExtra(EXTRA_PROBLEMS, false) == true) showProblems() else if (cfg.configured) refresh()
    }

    /**
     * Android 15+ не стискає вікно під клавіатуру, а лише додає екрану відступ знизу, і ScrollView його не враховує:
     * поле каналу лишалося під клавіатурою. Тож коли відступ виріс, самі докручуємо до поля разом із кнопками під ним.
     */
    private fun keepFieldAboveKeyboard() {
        val sv = findViewById<android.widget.ScrollView>(R.id.scroll)
        var pad = 0
        sv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val grew = sv.paddingBottom > pad
            pad = sv.paddingBottom
            if (grew && channel.hasFocus()) sv.post {
                val r = android.graphics.Rect(0, 0, channel.width, channel.height)
                sv.offsetDescendantRectToMyCoords(channel, r)
                val below = r.bottom + (72 * resources.displayMetrics.density).toInt() - (sv.scrollY + sv.height - sv.paddingBottom)
                if (below > 0) sv.smoothScrollBy(0, below)
            }
        }
    }

    /** «Що не так» — з тапу по «!» на віджеті. */
    private fun showProblems() {
        problemsSeen = true
        val text = Texts.problemsText(cfg.snapshot, ZonedDateTime.now(KYIV))
        if (text == null) {
            toast("Помилок немає — усе оновлюється")
            if (cfg.configured) refresh()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Що не так")
            .setMessage(text)
            .setPositiveButton("Повторити") { _, _ -> toast("Перевіряю…"); refresh() }
            .setNeutralButton("✈ Написати автору") { _, _ -> Contact.write(this, text) }
            .setNegativeButton("Закрити", null)
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_PROFILE)) {
            s.current = intent.getIntExtra(EXTRA_PROFILE, 0)
            updateUi()
        }
        if (intent.getBooleanExtra(EXTRA_PROBLEMS, false)) showProblems()
    }

    override fun onResume() {
        super.onResume()
        if (Winter.on(this) != (winter != null)) return recreate() // перемкнули в ⚙
        showUpdate()
        showMove()
        if (!setupMode) Move.sync(this) { // забрали налаштування або адреси зі старої версії
            s.current = Settings(this).current
            shownChannelPid = -1
            Notifier.ensureChannels(this)
            if (Winter.on(this) != (winter != null)) recreate() else { updateUi(); showMove(); showPermWarning(); refresh() }
        }
        showPermWarning()
        updateUi() // адресу могли змінити в «Мій будинок»
        ticker.removeCallbacks(tick)
        ticker.postDelayed(tick, 30_000)
    }

    /** Фокус у самого екрана — отже, поверх нього немає ні вибору адреси, ні запиту дозволу, ні іншого вікна. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        ticker.removeCallbacks(askWinter)
        if (hasFocus && !setupMode) ticker.postDelayed(askWinter, 700)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
        ticker.removeCallbacks(askWinter)
    }

    override fun onStop() {
        super.onStop()
        problemsSeen = false
    }

    override fun onDestroy() {
        winterAsk?.dismiss() // поворот екрана: без відповіді спитаємо ще раз
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        showPermWarning()
    }

    /** Як у «Пари»: на головному лише коротке попередження, все інше — в ⚙. */
    private fun showPermWarning() {
        val miss = Perms.missing(this, s)
        findViewById<View>(R.id.perm_card).visibility = if (setupMode || miss.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.perm_text).text = "Не дозволено: " + miss.joinToString(", ") { it.title.lowercase() } +
            ". Натисни «Налаштувати» — це займе хвилину."
    }

    // ---------- адреси (профілі) ----------

    private fun profileMenu() {
        val profiles = Prefs.all(this)
        val cur = cfg
        val items = profiles.map { (if (it.pid == cur.pid) "✓ " else "    ") + it.name } +
            listOf("＋ Додати адресу", "✏ Перейменувати «${cur.name}»") +
            (if (cur.pid != 0) listOf("🗑 Видалити «${cur.name}»") else emptyList())
        choose("Адреси", items) { i ->
            when {
                i < profiles.size -> { s.current = profiles[i].pid; updateUi(); if (cfg.configured) refresh() }
                i == profiles.size -> addProfile()
                i == profiles.size + 1 -> input("Назва адреси", "напр. Дім, Батьки, Робота", cur.name, "Зберегти") {
                    cur.name = Texts.cleanName(it, cur.name)
                    updateUi()
                    Widgets.renderAll(this)
                }
                else -> AlertDialog.Builder(this)
                    .setMessage("Видалити «${cur.name}»? Віджети з цією адресою покажуть «${Prefs(this, 0).name}».")
                    .setPositiveButton("Видалити") { _, _ ->
                        s.deleteProfile(this, cur.pid)
                        updateUi()
                        Widgets.renderAll(this)
                    }
                    .setNegativeButton("Скасувати", null)
                    .show()
            }
        }
    }

    private fun addProfile() {
        input("Нова адреса", "напр. Батьки, Робота", "", "Далі") { name ->
            val id = s.newProfile()
            Prefs(this, id).name = Texts.cleanName(name, "Адреса $id")
            s.current = id
            channel.setText("")
            updateUi()
            pickRegion()
        }
    }

    // ---------- стан ----------

    private fun sources(c: Prefs): String {
        val r = c.regionDef
        return listOfNotNull(
            "Yasno".takeIf { r?.yasnoRegion != null },
            r?.dtekLabel?.takeIf { r.dtek != null },
            "ЛОЕ".takeIf { r?.loe == true },
            "СвітлоБот".takeIf { c.channel.isNotBlank() },
        ).joinToString(" + ")
    }

    private fun updateUi() {
        val c = cfg
        val r = c.regionDef
        Ui.icon(findViewById(R.id.profile_btn), R.drawable.ic_place, c.name, Ui.GOLD, 16, after = R.drawable.ic_more)
        if (!setupMode) findViewById<TextView>(R.id.subtitle).text = listOfNotNull(
            c.group.takeIf { it.isNotBlank() }?.let { "Група $it" },
            r?.title,
        ).joinToString(" · ").ifEmpty { "Відключення у твоєму будинку" }
        findViewById<TextView>(R.id.address_label).text = c.name.uppercase()
        // поле каналу оновлюємо лише при зміні адреси — інакше фонове оновлення стирало б недописане посилання
        if (shownChannelPid != c.pid) {
            channel.setText(c.channel)
            shownChannelPid = c.pid
        }
        address.text = when {
            c.address.isNotBlank() -> c.address
            r != null -> r.title
            c.group.isNotBlank() -> "Область не вибрано"
            else -> "Ще не налаштовано"
        }
        groupInfo.text = when {
            c.group.isNotBlank() -> listOfNotNull(
                "Група ${c.group}",
                r?.title?.takeIf { c.address.isNotBlank() },
                sources(c).ifEmpty { null },
            ).joinToString(" · ")
            r == RegionDef.OTHER -> "Встав канал СвітлоБота нижче — група визначиться сама"
            else -> "Натисни «Вибрати область і адресу»"
        }
        showAttention(c)
        attention.setOnClickListener { toast("Перевіряю…"); refresh() }
        if (setupMode) attention.visibility = View.GONE
        findViewById<View>(R.id.setup_block).visibility = if (setupMode) View.VISIBLE else View.GONE
        val home = !setupMode && c.configured
        findViewById<View>(R.id.now_card).visibility = if (home) View.VISIBLE else View.GONE
        findViewById<View>(R.id.main_block).visibility = if (home) View.VISIBLE else View.GONE
        findViewById<View>(R.id.welcome_card).visibility = if (!setupMode && !c.configured) View.VISIBLE else View.GONE
        showNow(c)
        showStats(c)
        showInfo(c.snapshot)
    }

    /** Екстрені: перший рядок — заголовок, останній — коли й де перевірено, між ними — подробиці. Жовта лише коли екстрені є. */
    private fun showAttention(c: Prefs) {
        val lines = Texts.emergencyCheck(c.snapshot, ZonedDateTime.now(KYIV), c.regionDef?.lookupName)?.lines()
        attention.visibility = if (lines == null) View.GONE else View.VISIBLE
        if (lines == null) return
        attention.setBackgroundResource(if (Texts.isEmergency(c.snapshot)) R.drawable.notice else R.drawable.card)
        findViewById<TextView>(R.id.attention_title).text = Ui.marks(lines.first())
        findViewById<TextView>(R.id.attention_text).apply {
            text = lines.drop(1).dropLast(1).joinToString("\n").replace(Regex("\n{2,}"), "\n").trim()
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.attention_meta).text = lines.last().replaceFirstChar { it.uppercase() }
            .replace("натисни, щоб перевірити зараз", "перевірити ще раз\u00A0›")
    }

    /** «03:00–06:30, 12:00–18:30»: минуле бліде, поточне відключення — червоним. */
    private fun hoursText(day: DaySchedule?, nowMin: Int?): CharSequence {
        val sb = android.text.SpannableStringBuilder(Texts.offHours(day))
        fun paint(color: Int, from: Int, to: Int) =
            sb.setSpan(android.text.style.ForegroundColorSpan(color), from, to, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (day == null || day.ranges.isEmpty()) {
            paint(col(R.color.muted), 0, sb.length)
            return sb
        }
        if (nowMin == null) return sb
        var at = 0
        for ((r, part) in day.ranges.zip(sb.toString().split(", "))) {
            if (nowMin >= r.end) paint(col(R.color.hint), at, at + part.length)
            else if (nowMin >= r.start) paint(Ui.RED, at, at + part.length)
            at += part.length + 2
        }
        return sb
    }

    /** Картка «Зараз»: те саме, що на віджеті, але просторіше. */
    private fun showNow(c: Prefs) {
        winter?.light(c)
        if (setupMode || !c.configured) return
        val snap = c.snapshot
        val now = ZonedDateTime.now(KYIV)
        val ui = Texts.state(snap, now, c.channel.isNotBlank())
        findViewById<View>(R.id.now_card).setBackgroundResource(
            when {
                ui.emergency -> R.drawable.now_warn
                ui.kind == Kind.ON -> R.drawable.now_on
                ui.kind == Kind.OFF -> R.drawable.now_off
                else -> R.drawable.now_unknown
            },
        )
        val acc = when {
            ui.offSchedule || ui.emergency -> 0xFFFBBF24.toInt()
            ui.kind == Kind.ON -> 0xFF4ADE80.toInt()
            ui.kind == Kind.OFF -> 0xFFF87171.toInt()
            else -> col(R.color.muted)
        }
        findViewById<View>(R.id.now_orb).background = Orb(ui.kind)
        findViewById<TextView>(R.id.now_title).text = ui.title
        findViewById<TextView>(R.id.now_sub).apply {
            text = listOfNotNull(ui.sub.ifEmpty { null }, Texts.voltLabel(snap, short = true)).joinToString(" · ")
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.now_next).apply { text = ui.next; setTextColor(acc) }
        val cd = Texts.countdown(snap, now, ui.kind)
        findViewById<View>(R.id.now_timer_row).visibility = if (cd == null) View.GONE else View.VISIBLE
        if (cd != null) {
            findViewById<TextView>(R.id.now_timer).apply { text = Widgets.timerText(cd.first); setTextColor(acc) }
            findViewById<TextView>(R.id.now_timer_label).text = cd.second
        }
        findViewById<TextView>(R.id.now_chip).apply {
            text = ui.scheduleChip
            visibility = if (ui.scheduleChip.isEmpty()) View.GONE else View.VISIBLE
            setBackgroundResource(if (ui.emergency) R.drawable.chip_red else R.drawable.chip_neutral)
        }
        findViewById<ImageView>(R.id.now_days).setImageBitmap(Widgets.days(snap, now, Theme.DARK))
        findViewById<TextView>(R.id.now_sources).text = Ui.marks(Texts.sourcesLine(snap, now))
    }

    private fun showStats(c: Prefs) {
        val now = ZonedDateTime.now(KYIV)
        val live = c.channel.isNotBlank()
        for ((id, n) in listOf(R.id.stats_w to 7, R.id.stats_m to 30)) {
            findViewById<TextView>(id).apply {
                setTextColor(col(if (n == statsDays) R.color.text else R.color.muted))
                if (n == statsDays) setBackgroundResource(R.drawable.seg_on) else background = null
            }
        }
        val stats = Stats.days(c.events, c.schedHistory, now, statsDays, live)
        findViewById<TextView>(R.id.stats_title).text = Texts.weekTitle(stats)
        findViewById<ImageView>(R.id.stats_img).setImageBitmap(Widgets.week(stats, now, Theme.DARK))
        findViewById<TextView>(R.id.stats_text).text = Texts.statsLines(stats, c.events, now, live).joinToString("\n")
    }

    private fun refresh() {
        Widgets.renderAll(this, refreshing = true)
        val pid = s.current
        val groupBefore = cfg.group
        Thread {
            runCatching { Repo.refresh(applicationContext, pid) }
            Widgets.renderAll(applicationContext)
            Sched.scheduleNext(applicationContext)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (s.current == pid && groupBefore.isBlank() && cfg.group.isNotBlank()) toast("З каналу визначено групу ${cfg.group}")
                updateUi()
            }
        }.start()
        Sched.ensurePeriodic(this)
    }

    /** Усе про стан адреси — у буфер, щоб надіслати автору. */
    private fun copyDiagnostics() {
        val snap = cfg.snapshot
        val now = ZonedDateTime.now(KYIV)
        val text = listOfNotNull(
            "Світло ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}",
            Texts.sourcesText(snap, now),
            diagText(snap).ifBlank { null },
            snap?.errors?.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "Технічно:\n"),
        ).joinToString("\n\n")
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("Світло", text))
        toast("Скопійовано — можна вставити в повідомлення")
    }

    private fun showInfo(snap: Snapshot?) {
        val src = Texts.sourcesText(snap, ZonedDateTime.now(KYIV))
        findViewById<View>(R.id.sources_card).visibility = if (src == null) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.sources_text).text = Ui.marks(src ?: "")
        findViewById<View>(R.id.hours_card).visibility = if (setupMode || snap == null || !cfg.configured) View.GONE else View.VISIBLE
        if (snap == null) return
        val now = ZonedDateTime.now(KYIV)
        val date = now.toLocalDate()
        findViewById<TextView>(R.id.hours_today).text = hoursText(snap.today?.takeIf { it.date == date }, now.hour * 60 + now.minute)
        findViewById<TextView>(R.id.hours_tomorrow).text = hoursText(snap.tomorrow?.takeIf { it.date == date.plusDays(1) }, null)
        info.text = extraText(snap, now)
        info.visibility = if (info.text.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Для «Скопіювати»: графік із джерелами (yasno / dtek / tg) і решта подробиць. */
    private fun diagText(snap: Snapshot?): String {
        if (snap == null) return ""
        val sb = StringBuilder()
        fun day(name: String, d: DaySchedule?) {
            sb.append(name).append(": ")
            if (d == null) {
                sb.append("—\n")
                return
            }
            if (d.ranges.isEmpty()) sb.append(Texts.statusLabel(d.status) ?: "без відключень")
            else sb.append(d.ranges.joinToString(", ") { "${Texts.hhmm(it.start)}–${Texts.hhmm(it.end)}" })
            sb.append("  [${d.source}").append(Texts.statusLabel(d.status)?.let { ", $it" } ?: "").append("]\n")
        }
        day("Сьогодні", snap.today)
        day("Завтра", snap.tomorrow)
        return (sb.toString() + extraText(snap, ZonedDateTime.now(KYIV))).trim()
    }

    /** Напруга, наступне з каналу, оголошення, пауза каналу — рядками, порожньо, якщо сказати нічого. */
    private fun extraText(snap: Snapshot, now: ZonedDateTime): String {
        val sb = StringBuilder()
        snap.tgNext?.let { sb.append("СвітлоБот: ").append(it).append('\n') }
        snap.volt?.let { v ->
            val st = when (v.state) { "low" -> "низька"; "high" -> "висока"; else -> "у нормі" }
            sb.append("Напруга: %.1f V (%s%s) · з %s\n".format(java.util.Locale.US, v.v, st,
                if (v.unconfirmed) ", не підтверджено" else "", Texts.time(v.at, now)))
        }
        snap.voltDay?.let { sb.append("Напруга за добу: ").append(it).append('\n') }
        snap.notice?.let { sb.append("TG: ").append(it).append('\n') }
        if (cfg.channel.isNotBlank()) {
            if (snap.pausedAt != null) {
                sb.append("⏸ Канал на технічній перерві з ").append(Texts.time(snap.pausedAt, now)).append(". Показую за графіком.\n")
            } else if (snap.powerOn == true && snap.since != null && java.time.Duration.between(snap.since, now).toHours() >= 48) {
                sb.append("Канал: після ").append(Texts.time(snap.since, now)).append(" про відключення не писав, тож світло є.\n")
            }
        }
        return sb.toString().trim()
    }

    // ---------- автооновлення ----------

    private fun showUpdate() {
        val info = Updater.available(this)
        val card = findViewById<View>(R.id.update_card)
        card.visibility = if (info == null || setupMode) View.GONE else View.VISIBLE
        if (info != null) {
            findViewById<TextView>(R.id.update_title).text = "⬆ Нова версія ${info.name}"
            findViewById<TextView>(R.id.update_notes).text = info.notes.ifBlank { "Виправлення та покращення" }
        }
    }

    /** Переїзд на нове ім'я пакета: що зробити далі. */
    private fun showMove() {
        val c = if (setupMode) null else Move.card(this)
        findViewById<View>(R.id.move_card).visibility = if (c == null) View.GONE else View.VISIBLE
        if (c == null) return
        findViewById<TextView>(R.id.move_title).text = c.title
        findViewById<TextView>(R.id.move_text).text = c.text
        for ((id, b) in listOf(R.id.move_main to c.main, R.id.move_extra to c.extra)) findViewById<Button>(id).apply {
            visibility = if (b == null) View.GONE else View.VISIBLE
            if (b == null || !isEnabled) return@apply // саме завантажується
            text = b.first
            setOnClickListener { move(this, b.second) }
        }
    }

    private fun move(btn: Button, act: Move.Act) {
        when (act) {
            Move.Act.INSTALL -> doUpdate(btn)
            Move.Act.OPEN_NEW -> Move.launch(this, Move.NEW)?.let { startExternal(it) }
            Move.Act.OPEN_OLD -> Move.launch(this, Move.OLD)?.let { startExternal(it) }
            Move.Act.ADD_WIDGET -> pinWidget()
            Move.Act.DELETE_OLD -> startExternal(Move.deleteOld())
        }
    }

    private fun checkUpdate(manual: Boolean) {
        showUpdate()
        if (BuildConfig.BRIDGE) return // далі — лише новий застосунок
        if (Updater.base() == null) {
            if (manual) toast("Автооновлення ще не налаштовані в цій збірці")
            return
        }
        Thread {
            val r = runCatching { Updater.check(applicationContext) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                showUpdate()
                Widgets.renderAll(this)
                if (manual) r.onSuccess { if (it == null) toast("У тебе остання версія ${BuildConfig.VERSION_NAME}") }
                    .onFailure { toast("Не вдалося перевірити: ${it.message}") }
            }
        }.start()
    }

    private fun doUpdate(btn: Button) {
        val label = btn.text
        btn.isEnabled = false
        btn.text = "Завантажую…"
        Thread {
            val r = runCatching {
                Updater.download(applicationContext) { p -> runOnUiThread { btn.text = "Завантажую… $p%" } }
            }
            runOnUiThread {
                btn.isEnabled = true
                btn.text = label
                r.onSuccess { f ->
                    if (!Updater.install(this, f)) toast("Дозволь «Встановлення невідомих застосунків» для Світло віджет і натисни «$label» ще раз")
                }.onFailure { toast("Помилка: ${it.message}") }
            }
        }.start()
    }

    private fun changed() {
        cfg.snapshot = null
        updateUi()
        refresh()
    }

    /**
     * Після збереження каналу: адреса й група з назви/опису каналу (Київ — точно через Yasno).
     * Порожній профіль заповнюємо одразу; якщо там вже щось інше — питаємо.
     */
    private fun autoFromChannel(c: Prefs, before: Triple<String, String, RegionDef?>) {
        val (addrBefore, groupBefore, regionBefore) = before
        val channel = c.channel
        Thread {
            var missing = false
            val found = runCatching {
                val html = Net.get("https://t.me/s/$channel")
                // немає такого каналу (або він закритий) — Telegram віддає сторінку «Contact @…» без стрічки
                missing = !Parser.isChannelPage(html)
                if (missing) null
                else ChannelAuto.detect(html, Parser.parseTelegram(html), regionBefore, ChannelAuto.KyivApi.live)
            }.getOrNull()
            runOnUiThread {
                if (isFinishing || c.channel != channel) return@runOnUiThread
                if (missing) toast("Канал @$channel не знайдено — перевір посилання")
                if (found == null) return@runOnUiThread
                val newAddr = found.address?.takeIf { it != addrBefore }
                val newGroup = found.group?.takeIf { it != groupBefore }
                if (newAddr == null && newGroup == null) return@runOnUiThread
                val what = listOfNotNull(
                    newAddr?.let { "адреса: $it" },
                    newGroup?.let { "група: $it" + if (found.fromYasno) " (Yasno)" else "" },
                ).joinToString("\n")
                val doApply = {
                    found.region?.let { if (it != c.regionDef || newAddr != null) c.setRegion(it) }
                    newAddr?.let { c.address = it }
                    newGroup?.let { c.group = it }
                    toast("З каналу — $what")
                    changed()
                    if (c.regionDef == null) askRegion(c)
                }
                val conflict = (newAddr != null && addrBefore.isNotBlank()) || (newGroup != null && groupBefore.isNotBlank())
                if (!conflict) doApply()
                else AlertDialog.Builder(this)
                    .setTitle("Знайшов у каналі")
                    .setMessage("$what\n\nЗараз у «${c.name}»: ${listOf(addrBefore, groupBefore.takeIf { it.isNotBlank() }?.let { "група $it" }).filter { !it.isNullOrBlank() }.joinToString(", ")}")
                    .setPositiveButton("Застосувати") { _, _ -> doApply() }
                    .setNegativeButton("Залишити як є") { _, _ ->
                        // refresh() міг сам підставити групу з постів — повертаємо, як було
                        if (c.group != groupBefore && groupBefore.isNotBlank()) { c.group = groupBefore; changed() }
                    }
                    .show()
            }
        }.start()
    }

    /** Канал не каже, чия це група, а «1.1» у кожній області своя — без області графіка не буде. */
    private fun askRegion(c: Prefs) {
        val defs = RegionDef.entries
        choose("Яка це область? У каналі не сказано", defs.map { it.title }) { i ->
            c.setRegion(defs[i])
            changed()
        }
    }

    // ---------- вибір регіону / адреси ----------

    private fun pickRegion() {
        val defs = RegionDef.entries
        choose("Де «${cfg.name}»?", defs.map { if (it.addressSearch) "${it.title} · пошук за адресою" else it.title }) { i ->
            val def = defs[i]
            when {
                def.addressSearch -> addressSearch(def)
                def.hasSchedule -> AlertDialog.Builder(this)
                    .setTitle(def.title)
                    .setMessage(
                        "Для цієї області пошуку за адресою немає. Дізнайся свою чергу на сайті «${def.lookupName}» " +
                            "(або встав канал СвітлоБота — група визначиться сама) і введи її.",
                    )
                    .setPositiveButton("Ввести групу") { _, _ ->
                        cfg.setRegion(def)
                        cfg.address = ""
                        manualGroup()
                    }
                    .setNeutralButton("Відкрити сайт") { _, _ ->
                        cfg.setRegion(def)
                        cfg.address = ""
                        changed()
                        def.lookupUrl?.let { open(it) }
                    }
                    .setNegativeButton("Скасувати", null)
                    .show()
                else -> AlertDialog.Builder(this)
                    .setTitle("Інша область")
                    .setMessage(
                        "Тут віджет бере все з каналу СвітлоБота: чи є світло, наступне відключення та графік. " +
                            "Знайди свій будинок на карті СвітлоБота, відкрий його Telegram-канал і встав посилання в поле «Живий статус».",
                    )
                    .setPositiveButton("Відкрити карту") { _, _ ->
                        cfg.setRegion(def)
                        cfg.address = ""
                        changed()
                        open("https://svitlobot.in.ua/map")
                    }
                    .setNegativeButton("Скасувати", null)
                    .show()
            }
        }
    }

    private fun addressSearch(def: RegionDef) {
        val yr = def.yasnoRegion ?: return
        bg({ runCatching { Yasno.regions() }.getOrDefault(emptyList()) }) { regions ->
            val r = regions.firstOrNull { it.id == yr } ?: Yasno.Region(
                yr, def.title, def == RegionDef.DNIPRO,
                listOf(Yasno.Item(if (def == RegionDef.DNIPRO) 301 else 902, def.lookupName ?: "")),
            )
            val next = { dso: Yasno.Item -> if (r.hasCities) askCity(def, r, dso) else askStreet(def, r, dso, null) }
            if (r.dsos.size <= 1) next(r.dsos.firstOrNull() ?: Yasno.Item(902, ""))
            else choose("Оператор мережі", r.dsos.map { it.name }) { j -> next(r.dsos[j]) }
        }
    }

    private fun askCity(def: RegionDef, r: Yasno.Region, dso: Yasno.Item) {
        liveSearch("Населений пункт", "Почни вводити, напр. Дніп", remote = { q ->
            StreetSearch.search(q) { c -> Yasno.cities(r.id, dso.id, c) }
        }) { city -> askStreet(def, r, dso, city) }
    }

    private fun askStreet(def: RegionDef, r: Yasno.Region, dso: Yasno.Item, city: Yasno.Item?) {
        liveSearch("Вулиця", "Почни вводити, напр. бул. Бик", remote = { q ->
            StreetSearch.search(q) { c -> Yasno.streets(r.id, dso.id, city?.id, c) }
        }) { street -> askHouse(def, r, dso, city, street) }
    }

    private fun askHouse(def: RegionDef, r: Yasno.Region, dso: Yasno.Item, city: Yasno.Item?, street: Yasno.Item) {
        val fetch = { q: String -> Yasno.houses(r.id, dso.id, city?.id, street.id, q) }
        var known: List<Yasno.Item> = emptyList() // повний список, збирається один раз при відкритті
        liveSearch(
            "Будинок · ${street.name}", "Номер будинку, напр. 21",
            remote = { q ->
                if (known.isEmpty()) known = HouseSearch.all(fetch)
                HouseSearch.search(q, known, fetch)
            },
            accept = { true },
            describe = { q, found ->
                when {
                    found.isEmpty() && q.isBlank() -> "Будинків не знайдено"
                    found.isEmpty() -> "Номера «$q» немає. Перевір номер або спробуй без літери/корпусу"
                    q.isBlank() -> "Будинків: ${found.size}. Введи номер — знайду швидше"
                    else -> ""
                }
            },
        ) { house ->
            bg({ Yasno.group(r.id, dso.id, city?.id, street.id, house.id) }) { g ->
                val c = cfg
                c.setRegion(def, dso.id)
                c.group = g
                c.address = listOfNotNull(city?.name, "${street.name}, ${house.name}").joinToString(", ")
                toast("Твоя група: $g")
                changed()
            }
        }
    }

    /**
     * Поле вводу з підказками, як у пошуку Google: список оновлюється під час набору.
     * remote — пошук (у фоні, з паузою 300 мс після останньої літери); accept — чи вже шукати для такого тексту;
     * describe — підпис над списком.
     */
    private fun liveSearch(
        title: String,
        hint: String,
        remote: (String) -> List<Yasno.Item>,
        accept: (String) -> Boolean = { StreetSearch.candidates(it).isNotEmpty() },
        describe: ((String, List<Yasno.Item>) -> String)? = null,
        onPick: (Yasno.Item) -> Unit,
    ) {
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val et = EditText(this).apply {
            this.hint = hint
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        val status = TextView(this).apply {
            setPadding(0, (8 * d).toInt(), 0, (4 * d).toInt())
            textSize = 13f
            setTextColor(col(R.color.muted))
        }
        var items: List<Yasno.Item> = emptyList()
        val adapter = android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, mutableListOf())
        val list = android.widget.ListView(this).apply {
            this.adapter = adapter
            layoutParams = android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, (320 * d).toInt())
        }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(et)
            addView(status)
            addView(list)
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(box).setNegativeButton("Скасувати", null).create()

        fun show(found: List<Yasno.Item>, msg: String) {
            items = found
            adapter.clear()
            adapter.addAll(found.map { it.name })
            status.text = msg
        }

        val handler = android.os.Handler(mainLooper)
        val cache = HashMap<String, List<Yasno.Item>>()
        var seq = 0
        var pending: Runnable? = null

        fun label(q: String, found: List<Yasno.Item>) = describe?.invoke(q, found)
            ?: if (found.isEmpty()) "Нічого не знайдено. Спробуй лише головне слово українською" else ""

        fun update(q: String) {
            pending?.let { handler.removeCallbacks(it) }
            if (!accept(q)) {
                seq++
                // куди йде адреса — чесно й до того, як людина почала її вводити
                show(emptyList(), if (q.isBlank()) "Пошук через Yasno: адреса йде лише туди" else "Ще кілька літер…")
                return
            }
            cache[q]?.let { show(it, label(q, it)); return }
            status.text = if (q.isBlank()) "Завантажую…" else "Шукаю…"
            val my = ++seq
            pending = Runnable {
                Thread {
                    val r = runCatching { remote(q) }
                    runOnUiThread {
                        if (my != seq || !dialog.isShowing) return@runOnUiThread
                        r.onSuccess {
                            cache[q] = it
                            show(it, label(q, it))
                        }.onFailure { status.text = "Немає зв'язку з Yasno: ${it.message}" }
                    }
                }.start()
            }.also { handler.postDelayed(it, if (q.isBlank()) 0L else 300L) }
        }

        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = update(s?.toString() ?: "")
        })
        et.setOnEditorActionListener { _, _, _ ->
            items.firstOrNull()?.let { dialog.dismiss(); onPick(it) }
            true
        }
        list.setOnItemClickListener { _, _, pos, _ ->
            items.getOrNull(pos)?.let { dialog.dismiss(); onPick(it) }
        }
        dialog.setOnDismissListener { pending?.let { handler.removeCallbacks(it) } }
        update("")
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        et.requestFocus()
    }

    private fun manualGroup() {
        if (cfg.regionDef == null) {
            val defs = RegionDef.entries
            choose("Спершу вибери область", defs.map { it.title }) { i ->
                cfg.setRegion(defs[i])
                manualGroup()
            }
            return
        }
        input("Група (черга)", "напр. 1.1", cfg.group, "Зберегти") { raw ->
            val g = Parser.validGroup(raw)
            if (g == null) {
                toast("Група — це число на кшталт 1.1 або 3.2")
                return@input
            }
            val c = cfg
            c.group = g
            c.address = ""
            changed()
        }
    }

    // ---------- інше ----------

    private fun open(url: String) = startExternal(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    /** Зовнішні екрани — в окремій задачі, щоб ⚙ на віджеті завжди відкривав саме налаштування. */
    private fun startExternal(i: Intent) {
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast("Не вдалося відкрити") }
    }

    private fun share() {
        val base = Updater.linksBase()
        val sched = "🗓  Мій графік на сьогодні й завтра — картинка"
        if (BuildConfig.BRIDGE) { // стару збірку далі не роздаємо, лише посилання на нову
            choose("Що надіслати?", listOf(sched, "🍏  Другу з iPhone — інструкція й код для Scriptable", "🔗  Посилання на сторінку")) { i ->
                when (i) {
                    0 -> shareSchedule()
                    1 -> shareText(ShareKit.iphone(base))
                    else -> shareText("⚡ Світло — віджет відключень світла для Android та iPhone: ${ShareKit.page(base)}")
                }
            }
            return
        }
        if (BuildConfig.PLAY) {
            // з Google Play APK не роздаємо — даємо посилання на Play і на iPhone-версію
            choose("Що надіслати?", listOf(sched, "🤖  Другу з Android — посилання на Google Play", "🍏  Другу з iPhone — інструкція й код для Scriptable")) { i ->
                when (i) {
                    0 -> shareSchedule()
                    1 -> shareText("⚡ Світло — віджет відключень світла: чи є світло, графік твоєї черги, екстрені, нагадування.\n${Updater.PLAY_URL}")
                    else -> shareText(ShareKit.iphone(base))
                }
            }
            return
        }
        val opts = listOfNotNull(
            sched,
            "🤖  Другу з Android — APK + інструкція",
            "🍏  Другу з iPhone — інструкція й код для Scriptable",
            "👥  Пост у групу — APK з короткою інструкцією",
            base?.let { "🔗  Лише посилання на сторінку" },
        )
        choose("Що надіслати?", opts) { i ->
            when (i) {
                0 -> shareSchedule()
                1 -> shareApk(ShareKit.android(base))
                2 -> shareText(ShareKit.iphone(base))
                3 -> shareApk(ShareKit.groupShort(base))
                else -> shareText("⚡ Світло — віджет відключень світла для Android та iPhone: ${ShareKit.page(base)}")
            }
        }
    }

    /** Картинка «Сьогодні/Завтра» (як на великому віджеті) + текст з годинами — родичам у чат. */
    private fun shareSchedule() {
        val c = cfg
        if (!c.configured) {
            toast("Спершу вибери адресу")
            return
        }
        val now = ZonedDateTime.now(KYIV)
        val text = Texts.shareSchedule(c.name, c.group, c.snapshot, now, c.channel.isNotBlank())
        try {
            val t = Theme.LIGHT
            val days = Widgets.days(c.snapshot, now, t)
            val pad = 36
            val head = 64
            val bmp = Bitmap.createBitmap(days.width + pad * 2, days.height + pad * 2 + head, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.drawColor(t.card)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = t.text
                textSize = 34f
                typeface = Typeface.DEFAULT_BOLD
            }
            val title = "⚡ ${c.name}" + (if (c.group.isNotBlank()) " · група ${c.group}" else "") +
                " · " + now.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM"))
            cv.drawText(title, pad.toFloat(), pad + 36f, p)
            cv.drawBitmap(days, pad.toFloat(), (pad + head).toFloat(), null)
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val out = File(dir, "grafik.png")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", out)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startExternal(Intent.createChooser(send, "Поділитися графіком"))
        } catch (e: Exception) {
            shareText(text) // картинка не вийшла — хоча б текстом
        }
    }

    private fun shareApk(caption: String) {
        try {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val out = File(dir, Updater.APK)
            File(applicationInfo.sourceDir).copyTo(out, overwrite = true)
            val uri = FileProvider.getUriForFile(this, "$packageName.files", out)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, caption)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startExternal(Intent.createChooser(send, "Надіслати APK"))
        } catch (e: Exception) {
            toast("Не вдалося: ${e.message}")
        }
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startExternal(Intent.createChooser(send, "Поділитися"))
    }

    private fun pinWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        if (Build.VERSION.SDK_INT < 26 || !mgr.isRequestPinAppWidgetSupported) {
            toast("Додай вручну: довге натискання на робочий стіл → Віджети → Світло")
            return
        }
        val sizes = listOf(
            "Крихітний (1×1) — лише коло з таймером" to SvitloWidgetTiny::class.java,
            "Малий (2×1) — статус і таймер" to SvitloWidgetSmall::class.java,
            "Середній (4×2) — коло й графік" to SvitloWidget::class.java,
            "Великий (4×4) — + графік і статистика" to SvitloWidgetLarge::class.java,
        )
        choose("Який віджет додати для «${cfg.name}»?", sizes.map { it.first }) { i ->
            val cb = PendingIntent.getBroadcast(
                this, 700 + s.current,
                Intent(this, SvitloWidget::class.java).setAction(BaseWidget.ACTION_PINNED).putExtra(BaseWidget.EXTRA_PID, s.current),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            mgr.requestPinAppWidget(ComponentName(this, sizes[i].second), null, cb)
        }
    }

    // ---------- хелпери ----------

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun <T> bg(work: () -> T, done: (T) -> Unit) {
        Toast.makeText(this, "Завантажую…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread // екран закрили або повернули, поки вантажилось
                r.onSuccess(done).onFailure { toast("Помилка мережі: ${it.message}") }
            }
        }.start()
    }

    private fun choose(title: String, items: List<String>, cb: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> cb(i) }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    private fun input(title: String, hint: String, value: String = "", ok: String = "Шукати", cb: (String) -> Unit) {
        val et = EditText(this).apply {
            this.hint = hint
            setSingleLine()
            setText(value)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(et)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(ok) { _, _ ->
                val q = et.text.toString().trim()
                if (q.isNotEmpty()) cb(q)
            }
            .setNegativeButton("Скасувати", null)
            .show()
        et.requestFocus()
    }
}
