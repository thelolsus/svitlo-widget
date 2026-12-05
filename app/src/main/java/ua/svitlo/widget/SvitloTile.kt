package ua.svitlo.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import java.time.ZonedDateTime

/**
 * Плитка в шторці (Android 7+): «Світло є · до відкл. 1:30». Тап — відкрити застосунок.
 * Стан береться з того ж знімка, що й віджет; після кожного оновлення віджетів плитка просить оновитися.
 */
@RequiresApi(Build.VERSION_CODES.N)
class SvitloTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val s = Settings(this)
        val cfg = Prefs(this, s.current)
        val snap = cfg.snapshot
        val now = ZonedDateTime.now(KYIV)
        val ui = Texts.state(snap, now, cfg.channel.isNotBlank())
        val cd = Texts.countdown(snap, now, ui.kind)
        val sub = cd?.let { "${Widgets.timerText(it.first)} ${it.second}" } ?: Texts.compact(ui.next)

        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat)
        tile.state = when (ui.kind) {
            Kind.ON -> Tile.STATE_ACTIVE
            Kind.OFF -> Tile.STATE_INACTIVE
            Kind.UNKNOWN -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= 29) {
            tile.label = ui.title
            tile.subtitle = sub.ifBlank { cfg.name }
        } else {
            // до Android 10 підзаголовка немає — все в одному рядку
            tile.label = if (sub.isBlank()) ui.title else "${ui.title} · $sub"
        }
        tile.contentDescription = listOf(ui.title, sub).filter { it.isNotBlank() }.joinToString(", ")
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 900, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
