package com.nexus.nexa

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/**
 * Atalhos rápidos do Nexa: widget na tela inicial e tile nas
 * Configurações rápidas. Os dois só abrem a [MainActivity] com o extra
 * [MainActivity.EXTRA_LISTEN] = true, que faz o Nexa já começar ouvindo.
 *
 * O layout do widget (res/layout/widget_nexa.xml), o info
 * (res/xml/widget_nexa_info.xml) e o ícone (res/drawable/ic_nexa.xml)
 * são gerados pelo workflow de build — não há binários nem XML solto
 * no repositório.
 */

/** Intent que abre o Nexa já ouvindo (compartilhada por widget e tile). */
internal fun nexaListenIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).apply {
        putExtra(MainActivity.EXTRA_LISTEN, true)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
    }

class NexaWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_nexa)
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                nexaListenIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}

/**
 * Tile "Nexa" nas Configurações rápidas (API 24+): tocar abre o Nexa
 * já ouvindo, sem precisar caçar o app.
 */
class NexaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = "Nexa"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Toque e fale"
            }
            icon = Icon.createWithResource(this@NexaTileService, R.drawable.ic_nexa)
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // Com a tela bloqueada, pede o desbloqueio antes de abrir.
        if (isLocked) {
            unlockAndRun { openNexaListening() }
        } else {
            openNexaListening()
        }
    }

    private fun openNexaListening() {
        val intent = nexaListenIntent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+: startActivityAndCollapse(Intent) foi removido
            // do caminho suportado; o oficial é com PendingIntent.
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
