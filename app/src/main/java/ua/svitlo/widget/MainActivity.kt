package ua.svitlo.widget

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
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

class MainActivity : Activity() {

    companion object {
        const val EXTRA_PROFILE = "profile"
    }

    private lateinit var s: Settings
    /** Адреса, яку зараз редагуємо (беремо щоразу свіжою). */
    private val cfg: Prefs get() = Prefs(this, s.current)
    private var previewSize = WSize.MEDIUM
    private var shownChannelPid = -1

    private lateinit var preview: FrameLayout
    private lateinit var attention: TextView
    private lateinit var address: TextView
    private lateinit var groupInfo: TextView
    private lateinit var channel: EditText
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        s = Settings(this)
        intent?.takeIf { it.hasExtra(EXTRA_PROFILE) }?.let { s.current = it.getIntExtra(EXTRA_PROFILE, 0) }
        preview = findViewById(R.id.preview)
        attention = findViewById(R.id.attention)
        address = findViewById(R.id.address)
        groupInfo = findViewById(R.id.group_info)
        channel = findViewById(R.id.channel)
        info = findViewById(R.id.info)

        findViewById<View>(R.id.profile_btn).setOnClickListener { profileMenu() }
        findViewById<View>(R.id.prev_s).setOnClickListener { previewSize = WSize.SMALL; showPreview() }
        findViewById<View>(R.id.prev_m).setOnClickListener { previewSize = WSize.MEDIUM; showPreview() }
        findViewById<View>(R.id.prev_l).setOnClickListener { previewSize = WSize.LARGE; showPreview() }

        findViewById<Button>(R.id.pick_address).setOnClickListener { pickRegion() }
        findViewById<Button>(R.id.manual_group).setOnClickListener { manualGroup() }
        findViewById<Button>(R.id.save_channel).setOnClickListener {
            val c = cfg
            c.channel = channel.text.toString()
            channel.setText(c.channel)
            c.snapshot = c.snapshot?.copy(powerOn = null, since = null, tgNext = null, notice = null, volt = null, voltDay = null)
            c.setMark("power", null) // новий канал — без сповіщення про його останню подію
            val before = c.address to c.group // refresh() може сам підставити групу з постів — порівнюємо з тим, що було
            refresh()
            if (c.channel.isNotBlank()) autoFromChannel(c, before.first, before.second)
        }
        findViewById<Button>(R.id.find_channel).setOnClickListener { open("https://svitlobot.in.ua/map") }
        findViewById<Button>(R.id.notif_access).setOnClickListener { openNotifAccess() }
        findViewById<Button>(R.id.interval).setOnClickListener {
            val opts = listOf(2, 3, 5, 10, 15)
            choose("Перевіряти кожні…", opts.map { "$it хв" + if (it == 2) " (більше трафіку і батареї)" else "" }) { i ->
                s.interval = opts[i]
                Sched.scheduleNext(this)
                updateLive()
            }
        }
        setupNotifications()
        setupLook()

        findViewById<Button>(R.id.update_btn).setOnClickListener { doUpdate() }
        findViewById<Button>(R.id.check_update).setOnClickListener { checkUpdate(manual = true) }
        findViewById<Button>(R.id.check_update).text = "⟳  Перевірити оновлення (зараз ${BuildConfig.VERSION_NAME})"
        if (Updater.base() == null) findViewById<View>(R.id.check_update).visibility = View.GONE
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Notifier.ensureChannels(this)
        checkUpdate(manual = false)
        findViewById<Button>(R.id.pin).setOnClickListener { pinWidget() }
        findViewById<Button>(R.id.share).setOnClickListener { share() }
        findViewById<Button>(R.id.faq).setOnClickListener { showFaq() }
        findViewById<Button>(R.id.battery).setOnClickListener {
            startExternal(Intent(SysSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        updateUi()
        if (cfg.configured) refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_PROFILE)) {
            s.current = intent.getIntExtra(EXTRA_PROFILE, 0)
            updateUi()
        }
    }

    override fun onResume() {
        super.onResume()
        updateLive()
        showUpdate()
        updateNotifUi()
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
                    cur.name = it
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
            Prefs(this, id).name = name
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
            "ДТЕК".takeIf { r?.dtek != null },
            "ЛОЕ".takeIf { r?.loe == true },
            "СвітлоБот".takeIf { c.channel.isNotBlank() },
        ).joinToString(" + ")
    }

    private fun updateUi() {
        val c = cfg
        val r = c.regionDef
        findViewById<TextView>(R.id.profile_btn).text = "📍 ${c.name} ▾"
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
        val em = Texts.emergencyCheck(c.snapshot, ZonedDateTime.now(KYIV), r?.lookupName)
        attention.visibility = if (em == null) View.GONE else View.VISIBLE
        attention.text = em ?: ""
        attention.setOnClickListener { toast("Перевіряю…"); refresh() }
        showPreview()
        showStats(c)
        showInfo(c.snapshot)
    }

    private fun showPreview() {
        val d = resources.displayMetrics.density
        preview.layoutParams = preview.layoutParams.apply {
            height = ((when (previewSize) { WSize.SMALL -> 72; WSize.MEDIUM -> 170; WSize.LARGE -> 380 }) * d).toInt()
        }
        for ((id, sz) in listOf(R.id.prev_s to WSize.SMALL, R.id.prev_m to WSize.MEDIUM, R.id.prev_l to WSize.LARGE)) {
            findViewById<TextView>(id).apply {
                setTextColor(if (sz == previewSize) getColor(R.color.text) else getColor(R.color.muted))
                alpha = if (sz == previewSize) 1f else 0.7f
            }
        }
        runCatching {
            preview.removeAllViews()
            val v = Widgets.build(this, s.current, previewSize).apply(this, preview)
            if (previewSize == WSize.SMALL) {
                preview.addView(v, FrameLayout.LayoutParams((200 * d).toInt(), FrameLayout.LayoutParams.MATCH_PARENT, android.view.Gravity.CENTER_HORIZONTAL))
            } else {
                preview.addView(v)
            }
        }
    }

    private fun showStats(c: Prefs) {
        val now = ZonedDateTime.now(KYIV)
        val live = c.channel.isNotBlank()
        val stats = Stats.days(c.events, c.schedHistory, now, 7, live)
        findViewById<TextView>(R.id.stats_title).text = Texts.weekTitle(stats)
        findViewById<ImageView>(R.id.stats_img).setImageBitmap(Widgets.week(stats, now, Theme.DARK))
        val today = stats.last()
        val lines = mutableListOf<String>()
        if (live) {
            if (today.onMin + today.offMin > 0) {
                lines += "Сьогодні: світло ${Texts.duration(today.onMin.toLong())} · без світла ${Texts.duration(today.offMin.toLong())}"
            }
            val longest = Stats.longestOutage(c.events, now.minusDays(7), now)
            if (longest > 0) lines += "Найдовше відключення за тиждень: ${Texts.duration(longest.toLong())}"
            lines += "Дані з каналу СвітлоБота. Зелене — світло було, червоне — не було, сіре — невідомо."
        } else {
            today.plannedOffMin?.let { lines += "Сьогодні за графіком без світла: ${Texts.duration(it.toLong())}" }
            lines += "Без каналу СвітлоБота статистика рахується за графіком. Додай канал — буде реальна."
        }
        findViewById<TextView>(R.id.stats_text).text = lines.joinToString("\n")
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
                updateLive()
            }
        }.start()
        Sched.ensurePeriodic(this)
    }

    private fun showInfo(snap: Snapshot?) {
        if (snap == null) {
            info.text = ""
            return
        }
        val now = ZonedDateTime.now(KYIV)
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
        snap.tgNext?.let { sb.append("СвітлоБот: ").append(it).append('\n') }
        snap.volt?.let { v ->
            val st = when (v.state) { "low" -> "низька"; "high" -> "висока"; else -> "у нормі" }
            sb.append("Напруга: %.1f V (%s%s) · з %s\n".format(java.util.Locale.US, v.v, st,
                if (v.unconfirmed) ", не підтверджено" else "", Texts.time(v.at, now)))
        }
        snap.voltDay?.let { sb.append("Напруга за добу: ").append(it).append('\n') }
        snap.notice?.let { sb.append("TG: ").append(it).append('\n') }
        snap.fetchedAt?.let { sb.append("Оновлено: ").append(Texts.time(it, now)).append('\n') }
        if (snap.errors.isNotEmpty()) sb.append(snap.errors.joinToString("\n"))
        info.text = sb.toString().trim()
    }

    // ---------- сповіщення ----------

    private fun setupNotifications() {
        fun bind(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            findViewById<Switch>(id).apply {
                isChecked = get()
                setOnCheckedChangeListener { _, v ->
                    set(v)
                    Sched.scheduleNext(this@MainActivity)
                    updateNotifUi()
                }
            }
        }
        bind(R.id.sw_power, { s.notifyPower }, { s.notifyPower = it })
        bind(R.id.sw_remind, { s.notifyRemind }, { s.notifyRemind = it })
        bind(R.id.sw_sched, { s.notifySchedule }, { s.notifySchedule = it })
        bind(R.id.sw_emerg, { s.notifyEmergency }, { s.notifyEmergency = it })
        findViewById<Button>(R.id.remind_time).setOnClickListener {
            val opts = listOf(10, 15, 30, 60)
            choose("Нагадати за…", opts.map { "$it хв до відключення" }) { i ->
                s.remindMinutes = opts[i]
                Sched.scheduleNext(this)
                updateNotifUi()
            }
        }
        findViewById<Button>(R.id.exact_alarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                startExternal(Intent(SysSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        }
        updateNotifUi()
    }

    private fun updateNotifUi() {
        findViewById<Button>(R.id.remind_time).apply {
            text = "Нагадувати за ${s.remindMinutes} хв"
            visibility = if (s.notifyRemind) View.VISIBLE else View.GONE
        }
        val am = getSystemService(AlarmManager::class.java)
        val needExact = Build.VERSION.SDK_INT >= 31 && s.notifyRemind && am?.canScheduleExactAlarms() == false
        findViewById<View>(R.id.exact_alarm).visibility = if (needExact) View.VISIBLE else View.GONE
    }

    // ---------- вигляд ----------

    private fun setupLook() {
        val theme = findViewById<Button>(R.id.theme_btn)
        val opacity = findViewById<Button>(R.id.opacity_btn)
        fun texts() {
            theme.text = if (s.lightTheme) "☀ Світла тема" else "🌙 Темна тема"
            opacity.text = "Фон: ${s.opacity}%"
        }
        fun changed() {
            texts()
            Widgets.renderAll(this)
            showPreview()
        }
        theme.setOnClickListener { s.lightTheme = !s.lightTheme; changed() }
        opacity.setOnClickListener {
            val opts = listOf(100, 90, 75, 60, 40, 20)
            choose("Непрозорість фону", opts.map { "$it%" }) { i -> s.opacity = opts[i]; changed() }
        }
        findViewById<Switch>(R.id.sw_colorbg).apply {
            isChecked = s.colorBg
            setOnCheckedChangeListener { _, v -> s.colorBg = v; changed() }
        }
        findViewById<Switch>(R.id.sw_timer).apply {
            isChecked = s.centerTimer
            setOnCheckedChangeListener { _, v -> s.centerTimer = v; changed() }
        }
        texts()
    }

    // ---------- миттєві оновлення ----------

    private fun updateLive() {
        val on = TgNotifyService.isEnabled(this)
        val hasChannel = Prefs.all(this).any { it.channel.isNotBlank() }
        findViewById<TextView>(R.id.live_status).text = when {
            on && hasChannel -> "✓ Увімкнено: світло оновлюється за секунди"
            on -> "✓ Увімкнено (додай канал СвітлоБота для миттєвого статусу)"
            else -> "Вимкнено — віджет перевіряє лише кожні ${s.interval} хв"
        }
        findViewById<TextView>(R.id.live_hint).text = if (on) {
            "Щойно СвітлоБот напише в канал, віджет оновиться одразу. Ще він оновлюється, коли вмикаєш екран, і щохвилини підправляє час. " +
                "Підпишись на канал у Telegram і не вимикай у ньому сповіщення."
        } else {
            "Застосунок читатиме лише сповіщення Telegram з твоїх каналів СвітлоБота — і одразу оновлюватиме віджет. " +
                "Якщо Android пише «Обмежене налаштування»: Налаштування → Застосунки → Світло віджет → ⋮ → «Дозволити обмежені налаштування», потім знову сюди."
        }
        findViewById<Button>(R.id.notif_access).text = if (on) "Доступ до сповіщень: увімкнено" else "Увімкнути миттєві оновлення"
        findViewById<Button>(R.id.interval).text = "Перевіряти кожні: ${s.interval} хв"
    }

    /**
     * Чесне попередження перед доступом до сповіщень (вимога Google Play — prominent disclosure):
     * що саме читаємо, навіщо і що нічого нікуди не відправляємо.
     */
    private fun openNotifAccess() {
        AlertDialog.Builder(this)
            .setTitle("Доступ до сповіщень")
            .setMessage(
                "Щоб віджет оновлювався в ту ж секунду, коли СвітлоБот пише «Світло зникло / з'явилося», " +
                    "застосунку потрібен доступ до сповіщень.\n\n" +
                    "• Читаються лише сповіщення Telegram з каналу СвітлоБота, який ти вказав" +
                    (cfg.channel.takeIf { it.isNotBlank() }?.let { " (@$it)" } ?: "") + ".\n" +
                    "• Решта сповіщень (повідомлення, інші застосунки) ігнорується і ніде не зберігається.\n" +
                    "• Нічого не відправляється — ні нам, ні третім особам.\n\n" +
                    "Без доступу все працює, просто віджет перевіряє канал сам кожні кілька хвилин. " +
                    "Вимкнути можна будь-коли в налаштуваннях Android.",
            )
            .setPositiveButton("Зрозуміло, далі") { _, _ -> openNotifAccessSettings() }
            .setNegativeButton("Не зараз", null)
            .show()
    }

    private fun openNotifAccessSettings() {
        val detail = if (Build.VERSION.SDK_INT >= 30) {
            Intent(SysSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    SysSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, TgNotifyService::class.java).flattenToString(),
                )
        } else {
            null
        }
        val list = Intent(SysSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        val ok = detail != null && runCatching { startActivity(detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) startExternal(list)
    }

    // ---------- автооновлення ----------

    private fun showUpdate() {
        val info = Updater.available(this)
        val card = findViewById<View>(R.id.update_card)
        card.visibility = if (info == null) View.GONE else View.VISIBLE
        if (info != null) {
            findViewById<TextView>(R.id.update_title).text = "⬆ Нова версія ${info.name}"
            findViewById<TextView>(R.id.update_notes).text = info.notes.ifBlank { "Виправлення та покращення" }
        }
    }

    private fun checkUpdate(manual: Boolean) {
        showUpdate()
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

    private fun doUpdate() {
        val btn = findViewById<Button>(R.id.update_btn)
        btn.isEnabled = false
        btn.text = "Завантажую…"
        Thread {
            val r = runCatching {
                Updater.download(applicationContext) { p -> runOnUiThread { btn.text = "Завантажую… $p%" } }
            }
            runOnUiThread {
                btn.isEnabled = true
                btn.text = "Оновити"
                r.onSuccess { f ->
                    if (!Updater.install(this, f)) toast("Дозволь «Встановлення невідомих застосунків» для Світло віджет і натисни «Оновити» ще раз")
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
    private fun autoFromChannel(c: Prefs, addrBefore: String, groupBefore: String) {
        val channel = c.channel
        Thread {
            val found = runCatching {
                val html = Net.get("https://t.me/s/$channel")
                ChannelAuto.detect(html, Parser.parseTelegram(html), c.regionDef, ChannelAuto.KyivApi.live)
            }.getOrNull()
            runOnUiThread {
                if (isFinishing || found == null || c.channel != channel) return@runOnUiThread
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
            setTextColor(getColor(R.color.muted))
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
                show(emptyList(), if (q.isBlank()) "Почни вводити — підказки з'являться тут" else "Ще кілька літер…")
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
        input("Група (черга)", "напр. 1.1", cfg.group, "Зберегти") { g ->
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
        if (BuildConfig.PLAY) {
            // з Google Play APK не роздаємо — даємо посилання на Play і на iPhone-версію
            choose("Кому надіслати?", listOf("🤖  Другу з Android — посилання на Google Play", "🍏  Другу з iPhone — інструкція й код для Scriptable")) { i ->
                if (i == 0) shareText("⚡ Світло — віджет відключень світла: чи є світло, графік твоєї черги, екстрені, нагадування.\n${Updater.PLAY_URL}")
                else shareText(ShareKit.iphone(base))
            }
            return
        }
        val opts = listOfNotNull(
            "🤖  Другу з Android — APK + інструкція",
            "🍏  Другу з iPhone — інструкція й код для Scriptable",
            "👥  Пост у групу — APK з короткою інструкцією",
            base?.let { "🔗  Лише посилання на сторінку" },
        )
        choose("Кому надіслати?", opts) { i ->
            when (i) {
                0 -> shareApk(ShareKit.android(base))
                1 -> shareText(ShareKit.iphone(base))
                2 -> shareApk(ShareKit.groupShort(base))
                else -> shareText("⚡ Світло — віджет відключень світла для Android та iPhone: ${ShareKit.page(base)}")
            }
        }
    }

    private fun shareApk(caption: String) {
        try {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val out = File(dir, "SvitloWidget.apk")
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

    private fun showFaq() {
        AlertDialog.Builder(this)
            .setTitle("Нюанси й питання")
            .setMessage(ShareKit.faq())
            .setPositiveButton("Зрозуміло", null)
            .apply { Updater.linksBase()?.let { b -> setNeutralButton("Сторінка") { _, _ -> ShareKit.page(b)?.let { open(it) } } } }
            .show()
    }

    private fun pinWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        if (!mgr.isRequestPinAppWidgetSupported) {
            toast("Додай вручну: довге натискання на робочий стіл → Віджети → Світло")
            return
        }
        val sizes = listOf(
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
                if (isFinishing) return@runOnUiThread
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
