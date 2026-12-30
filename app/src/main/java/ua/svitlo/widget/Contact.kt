// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast

/** «Написати автору»: Telegram автора, а текст помилки — у буфер, щоб лише вставити в чат. */
object Contact {
    const val TG = "rx8_n"

    fun write(a: Activity, problem: String? = null) {
        val text = buildString {
            append("Світло ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}")
            if (!problem.isNullOrBlank()) append("\n\n").append(problem)
        }
        runCatching {
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Світло", text))
        }
        val opened = runCatching {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/$TG")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        Toast.makeText(
            a,
            if (opened) "Відкриваю Telegram @$TG. Опис проблеми скопійовано — встав його в чат." else "Напиши в Telegram: @$TG",
            Toast.LENGTH_LONG,
        ).show()
    }
}
