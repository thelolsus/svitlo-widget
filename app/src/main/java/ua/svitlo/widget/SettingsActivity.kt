// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.NumberPicker
import android.widget.Toast
import android.provider.Settings as SysSettings

/** Екран ⚙: дозволи, миттєві оновлення, сповіщення, вигляд віджета, оновлення застосунку. */
class SettingsActivity : Activity() {

    private lateinit var s: Settings
    private var winter: Winter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        winter = Winter.dress(this)
        if (winter == null) Glow.dress(this)
        s = Settings(this)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        Ui.icon(findViewById(R.id.back), R.drawable.ic_back, "", size = 20)
        Ui.icon(findViewById(R.id.home_edit), R.drawable.ic_edit, "Змінити адресу, групу чи канал", Ui.GOLD)
        Ui.icon(findViewById(R.id.faq), R.drawable.ic_help, if (BuildConfig.PLAY) "Нюанси й питання" else "Нюанси: Play Захист, дозволи, iPhone", Ui.GOLD)
        Ui.icon(findViewById(R.id.contact), R.drawable.ic_send, "Написати автору в Telegram · @${Contact.TG}")
        findViewById<View>(R.id.home_edit).setOnClickListener { startActivity(Intent(this, HomeActivity::class.java)) }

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

        findViewById<Button>(R.id.check_update).apply {
            Ui.icon(this, R.drawable.ic_refresh, "Перевірити оновлення (зараз ${BuildConfig.VERSION_NAME})", Ui.GOLD)
            visibility = if (Updater.base() == null || BuildConfig.BRIDGE) View.GONE else View.VISIBLE
            setOnClickListener { checkUpdate() }
        }
        findViewById<Switch>(R.id.sw_winter).apply {
            visibility = if (Winter.season()) View.VISIBLE else View.GONE
            isChecked = Winter.on(context)
            setOnCheckedChangeListener { _, v ->
                if (v == Winter.on(context)) return@setOnCheckedChangeListener // відновлення стану після recreate()
                s.winterLook = v
                recreate()
            }
        }
        findViewById<Button>(R.id.faq).setOnClickListener { showFaq() }
        findViewById<View>(R.id.privacy).setOnClickListener { startExternal(Intent(Intent.ACTION_VIEW, Uri.parse(ShareKit.PRIVACY))) }
        findViewById<Button>(R.id.contact).setOnClickListener {
            val c = Prefs(this, s.current)
            Contact.write(this, c.snapshot?.let { snap -> snap.errors.takeIf { it.isNotEmpty() }?.joinToString("\n") })
        }
    }

    override fun onResume() {
        super.onResume()
        winter?.light(Prefs(this, s.current))
        showHome()
        showPerms()
        updateLive()
        updateNotifUi()
    }

    // ---------- дозволи ----------

    private fun showPerms() {
        val box = findViewById<LinearLayout>(R.id.perm_list)
        box.removeAllViews()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val checks = Perms.list(this, s)
        if (checks.all { it.ok }) {
            // усе дозволено — вистачить одного рядка
            box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
                addView(TextView(this@SettingsActivity).apply {
                    gravity = Gravity.CENTER
                    setTextColor(col(R.color.on_accent))
                    Ui.icon(this, R.drawable.ic_check, "")
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col(R.color.ok)) }
                }, LinearLayout.LayoutParams(dp(26), dp(26)))
                addView(LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    addView(TextView(this@SettingsActivity).apply {
                        text = "Усе потрібне дозволено"
                        textSize = 15f
                        setTextColor(col(R.color.text))
                    })
                    addView(TextView(this@SettingsActivity).apply {
                        text = checks.joinToString(" · ") { it.title }
                        textSize = 12f
                        setTextColor(col(R.color.muted))
                    })
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            return
        }
        for (c in checks) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            val mark = TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(col(R.color.on_accent))
                if (c.ok) Ui.icon(this, R.drawable.ic_check, "") else text = "!"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (c.ok) col(R.color.ok) else if (c.important) 0xFFF87171.toInt() else 0xFFFBBF24.toInt())
                }
            }
            row.addView(mark, LinearLayout.LayoutParams(dp(26), dp(26)))
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(TextView(this@SettingsActivity).apply {
                    text = c.title
                    textSize = 15f
                    setTextColor(col(R.color.text))
                })
                addView(TextView(this@SettingsActivity).apply {
                    text = if (c.ok) "Дозволено" else c.why
                    textSize = 12f
                    setTextColor(col(R.color.muted))
                })
            }
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (!c.ok) {
                val btn = TextView(this).apply {
                    text = "Дозволити"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(col(R.color.on_accent))
                    setBackgroundResource(R.drawable.btn_primary)
                    setPadding(dp(14), 0, dp(14), 0)
                    setOnClickListener { c.fix(this@SettingsActivity) }
                }
                row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
                row.setOnClickListener { c.fix(this) }
            }
            box.addView(row)
        }
        box.addView(TextView(this).apply {
            text = "Після «Дозволити» повернись сюди — галочка оновиться."
            textSize = 12f
            setTextColor(col(R.color.muted))
            setPadding(0, dp(10), 0, 0)
        })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        showPerms()
    }

    // ---------- миттєві оновлення ----------

    private fun updateLive() {
        val on = TgNotifyService.isEnabled(this)
        val hasChannel = Prefs.all(this).any { it.channel.isNotBlank() }
        findViewById<TextView>(R.id.live_status).text = Ui.marks(when {
            on && hasChannel -> "✓ Увімкнено: світло оновлюється за секунди"
            on -> "✓ Увімкнено (додай канал СвітлоБота для миттєвого статусу)"
            else -> "Вимкнено — віджет перевіряє лише кожні ${s.interval} хв"
        })
        findViewById<TextView>(R.id.live_hint).text = if (on) {
            "Щойно СвітлоБот напише в канал, віджет оновиться одразу. Ще він оновлюється, коли вмикаєш екран, і щохвилини підправляє час. " +
                "Підпишись на канал у Telegram і не вимикай у ньому сповіщення."
        } else {
            "Застосунок читатиме лише сповіщення Telegram з твоїх каналів СвітлоБота — і одразу оновлюватиме віджет." +
                // «обмежені налаштування» бувають лише в застосунків, поставлених з файлу
                if (BuildConfig.PLAY) "" else " Якщо Android пише «Обмежене налаштування»: Налаштування → Застосунки → Світло віджет → ⋮ → «Дозволити обмежені налаштування», потім знову сюди."
        }
        findViewById<Button>(R.id.notif_access).apply {
            text = if (on) "Доступ до сповіщень: увімкнено" else "Увімкнути миттєві оновлення"
            // золота кнопка — лише поки є що вмикати
            setBackgroundResource(if (on) R.drawable.btn_secondary else R.drawable.btn_primary)
            setTextColor(if (on) col(R.color.text) else col(R.color.on_accent))
        }
        Ui.icon(findViewById(R.id.interval), R.drawable.ic_clock, "Перевіряти кожні: ${s.interval} хв", Ui.GOLD)
    }

    /**
     * Чесне попередження перед доступом до сповіщень (вимога Google Play — prominent disclosure):
     * що саме читаємо, навіщо і що нічого нікуди не відправляємо.
     */
    private fun openNotifAccess() {
        val channels = Prefs.all(this).map { it.channel }.filter { it.isNotBlank() }.distinct()
        AlertDialog.Builder(this)
            .setTitle("Доступ до сповіщень")
            .setMessage(
                "Щоб віджет оновлювався в ту ж секунду, коли СвітлоБот пише «Світло зникло / з'явилося», " +
                    "застосунку потрібен доступ до сповіщень.\n\n" +
                    "• Читаються лише сповіщення Telegram з каналу СвітлоБота, який ти вказав" +
                    (channels.takeIf { it.isNotEmpty() }?.let { l -> " (" + l.joinToString(", ") { "@$it" } + ")" } ?: "") + ".\n" +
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
        val ok = detail != null && runCatching { startActivity(detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) startExternal(Intent(SysSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    // ---------- сповіщення ----------

    private fun setupNotifications() {
        fun bind(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            findViewById<Switch>(id).apply {
                isChecked = get()
                setOnCheckedChangeListener { _, v ->
                    set(v)
                    Sched.scheduleNext(this@SettingsActivity)
                    updateNotifUi()
                    showPerms()
                }
            }
        }
        bind(R.id.sw_power, { s.notifyPower }, { s.notifyPower = it })
        bind(R.id.sw_remind, { s.notifyRemind }, { s.notifyRemind = it })
        bind(R.id.sw_sched, { s.notifySchedule }, { s.notifySchedule = it })
        bind(R.id.sw_emerg, { s.notifyEmergency }, { s.notifyEmergency = it })
        bind(R.id.sw_status, { s.statusNotif }, {
            s.statusNotif = it
            if (it && !Perms.notificationsOn(this)) toast("Спершу дозволь сповіщення — угорі, у «Дозволах»")
            Notifier.status(this)
        })
        bind(R.id.sw_quiet, { s.quiet }, { s.quiet = it })
        findViewById<Button>(R.id.quiet_time).setOnClickListener { pickQuiet() }
        findViewById<Button>(R.id.remind_time).setOnClickListener {
            val opts = listOf(10, 15, 30, 60)
            choose("Нагадати за…", opts.map { "$it хв до відключення" }) { i ->
                s.remindMinutes = opts[i]
                Sched.scheduleNext(this)
                updateNotifUi()
            }
        }
    }

    private fun updateNotifUi() {
        findViewById<Button>(R.id.remind_time).apply {
            Ui.icon(this, R.drawable.ic_clock, "Нагадувати за ${s.remindMinutes} хв", Ui.GOLD)
            visibility = if (s.notifyRemind) View.VISIBLE else View.GONE
        }
        findViewById<Button>(R.id.quiet_time).apply {
            Ui.icon(this, R.drawable.ic_moon, "Тихо з ${Texts.hhmm(s.quietFrom)} до ${Texts.hhmm(s.quietTo)}", Ui.GOLD)
            visibility = if (s.quiet) View.VISIBLE else View.GONE
        }
    }

    /**
     * Своє вікно «Тихі години»: обидва часи одразу («з» і «до»), прокрутка годин і хвилин (крок 5 хв)
     * і підсумок унизу. Системний годинник Samsung ховав заголовок — не було видно, «з» це чи «до».
     */
    private fun pickQuiet() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val mins = (0 until 60 step 5).toList()
        fun hourPicker(v: Int) = NumberPicker(this).apply {
            minValue = 0
            maxValue = 23
            displayedValues = Array(24) { "%02d".format(it) }
            value = v / 60
            wrapSelectorWheel = true
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS // без клавіатури
        }
        fun minPicker(v: Int) = NumberPicker(this).apply {
            minValue = 0
            maxValue = mins.size - 1
            displayedValues = mins.map { "%02d".format(it) }.toTypedArray()
            value = mins.indexOfFirst { it >= v % 60 }.takeIf { it >= 0 } ?: 0
            wrapSelectorWheel = true
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
        }
        val fh = hourPicker(s.quietFrom); val fm = minPicker(s.quietFrom)
        val th = hourPicker(s.quietTo); val tm = minPicker(s.quietTo)
        fun from() = fh.value * 60 + mins[fm.value]
        fun to() = th.value * 60 + mins[tm.value]
        val summary = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(col(R.color.muted))
            setPadding(0, dp(8), 0, 0)
        }
        fun upd() {
            val len = ((to() - from()) % 1440 + 1440) % 1440
            summary.text = if (len == 0) "Початок і кінець однакові — тиші не буде"
            else "Без звуку ${Texts.duration(len.toLong())}: ${Texts.hhmm(from())} → ${Texts.hhmm(to())}" +
                if (to() <= from()) " (наступного дня)" else ""
        }
        listOf(fh, fm, th, tm).forEach { it.setOnValueChangedListener { _, _, _ -> upd() } }
        fun row(label: String, h: NumberPicker, m: NumberPicker) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(TextView(this@SettingsActivity).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(col(R.color.text))
            })
            addView(LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(h, LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(TextView(this@SettingsActivity).apply {
                    text = ":"
                    textSize = 22f
                    setTextColor(col(R.color.text))
                    setPadding(dp(4), 0, dp(4), 0)
                })
                addView(m, LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT))
            })
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), 0)
            addView(LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(row("🌙 З", fh, fm), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(row("☀ До", th, tm), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(summary)
        }
        upd()
        AlertDialog.Builder(this)
            .setTitle("Тихі години")
            .setView(box)
            .setPositiveButton("Зберегти") { _, _ ->
                s.quietFrom = from()
                s.quietTo = to()
                updateNotifUi()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }

    // ---------- вигляд ----------

    private fun setupLook() {
        val theme = findViewById<Button>(R.id.theme_btn)
        val opacity = findViewById<Button>(R.id.opacity_btn)
        fun texts() {
            when (s.themeMode) {
                "light" -> Ui.icon(theme, R.drawable.ic_sun, "Світла тема", Ui.GOLD)
                "dark" -> Ui.icon(theme, R.drawable.ic_moon, "Темна тема", Ui.GOLD)
                else -> Ui.icon(theme, R.drawable.ic_auto, "Як у системі", Ui.GOLD)
            }
            Ui.icon(opacity, R.drawable.ic_opacity, "Фон: ${s.opacity}%", Ui.GOLD)
        }
        fun changed() {
            texts()
            Widgets.renderAll(this)
            showPreview()
        }
        // по колу: темна → світла → як у системі
        theme.setOnClickListener {
            s.themeMode = when (s.themeMode) { "dark" -> "light"; "light" -> "auto"; else -> "dark" }
            changed()
        }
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
        showPreview()
    }

    private fun showPreview() {
        val preview = findViewById<FrameLayout>(R.id.look_preview)
        runCatching {
            preview.removeAllViews()
            preview.addView(Widgets.build(this, s.current, WSize.MEDIUM).apply(this, preview))
        }
    }

    // ---------- застосунок ----------

    private fun checkUpdate() {
        toast("Перевіряю…")
        Thread {
            val r = runCatching { Updater.check(applicationContext) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                Widgets.renderAll(this)
                r.onSuccess {
                    if (it == null) toast("У тебе остання версія ${BuildConfig.VERSION_NAME}")
                    else { toast("Є нова версія ${it.name} — кнопка «Оновити» на головному екрані"); finish() }
                }.onFailure { toast("Не вдалося перевірити: ${it.message}") }
            }
        }.start()
    }

    private fun showFaq() {
        AlertDialog.Builder(this)
            .setTitle("Нюанси й питання")
            .setMessage(ShareKit.faq(BuildConfig.PLAY))
            .setPositiveButton("Зрозуміло", null)
            .apply {
                Updater.base()?.let { b -> // у версії з Google Play немає: на сторінці лежить APK
                    setNeutralButton("Сторінка") { _, _ -> ShareKit.page(b)?.let { startExternal(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }
                }
            }
            .show()
    }

    // ---------- хелпери ----------

    private fun startExternal(i: Intent) {
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast("Не вдалося відкрити") }
    }

    /** Картка «Мій будинок»: коротко, що вибрано. */
    private fun showHome() {
        val c = Prefs(this, s.current)
        val r = c.regionDef
        findViewById<TextView>(R.id.home_label).text = "МІЙ БУДИНОК · ${c.name.uppercase()}"
        findViewById<TextView>(R.id.home_address).text = when {
            c.address.isNotBlank() -> c.address
            r != null -> r.title
            else -> "Адресу ще не вибрано"
        }
        findViewById<TextView>(R.id.home_info).text = listOfNotNull(
            r?.title?.takeIf { c.address.isNotBlank() },
            c.group.takeIf { it.isNotBlank() }?.let { "група $it" },
            if (c.channel.isNotBlank()) "канал ${c.channelTitle.ifBlank { c.channel }}" else "без каналу СвітлоБота",
        ).joinToString(" · ")
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun choose(title: String, items: List<String>, cb: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> cb(i) }
            .setNegativeButton("Скасувати", null)
            .show()
    }
}
