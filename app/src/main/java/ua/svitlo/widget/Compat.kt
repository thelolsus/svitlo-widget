// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import androidx.core.content.ContextCompat

/** Дрібниці для Android 5–7 (minSdk 21), щоб не тягнути перевірки версії по всьому коду. */

fun Context.col(id: Int): Int = ContextCompat.getColor(this, id)

inline fun <reified T : Any> Context.service(): T? = ContextCompat.getSystemService(this, T::class.java)
