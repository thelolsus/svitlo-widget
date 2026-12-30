// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle

/** Відкривається, коли додають віджет: яку адресу показувати. Якщо адреса одна — одразу готово. */
class WidgetConfigActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()

        val s = Settings(this)
        val profiles = Prefs.all(this)
        if (profiles.size <= 1) return done(id, profiles.firstOrNull()?.pid ?: 0)
        AlertDialog.Builder(this)
            .setTitle("Яку адресу показувати?")
            .setItems(profiles.map { p -> listOf(p.name, p.address.ifBlank { p.regionDef?.title ?: "" }).filter { it.isNotBlank() }.joinToString(" · ") }.toTypedArray()) { _, i ->
                done(id, profiles[i].pid)
            }
            .setOnCancelListener { done(id, s.current) }
            .show()
    }

    private fun done(id: Int, pid: Int) {
        Settings(this).setWidgetProfile(id, pid)
        Widgets.renderAll(this)
        Sched.refreshNow(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        finish()
    }
}
