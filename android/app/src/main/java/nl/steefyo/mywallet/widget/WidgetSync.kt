package nl.steefyo.mywallet.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.steefyo.mywallet.Images
import nl.steefyo.mywallet.MainActivity
import nl.steefyo.mywallet.core.Card
import nl.steefyo.mywallet.wallet

/** Which card a single-card widget shows. */
val CARD_ID_KEY = longPreferencesKey("card_id")

/** Bumped whenever cards change so widgets reload their data. */
val REVISION_KEY = longPreferencesKey("revision")

/** What a widget needs to draw a card. */
class WidgetCard(
    val id: Long,
    val name: String,
    val showName: Boolean,
    val background: Int,
    val text: Int,
    val bitmap: Bitmap?,
) {
    companion object {
        fun from(context: Context, card: Card, width: Int, config: Bitmap.Config): WidgetCard {
            val bmp = card.backgroundImage?.let { name ->
                runCatching { context.wallet().backgroundPath(name) }.getOrNull()?.let { Images.loadFile(it, width, config) }
            }
            return WidgetCard(card.id, card.name, card.showName, card.backgroundColor.toInt(), card.textColor.toInt(), bmp)
        }
    }
}

fun openCardIntent(context: Context, cardId: Long): Intent = MainActivity.cardIntent(context, cardId)

object WidgetSync {
    /** Redraw every widget (after adding, editing or deleting cards). */
    suspend fun refreshAll(context: Context) {
        val manager = GlanceAppWidgetManager(context)
        val revision = System.currentTimeMillis()
        runCatching {
            for (id in manager.getGlanceIds(CardWidget::class.java)) {
                updateAppWidgetState(context, id) { it[REVISION_KEY] = revision }
                CardWidget().update(context, id)
            }
            for (id in manager.getGlanceIds(CollectionWidget::class.java)) {
                updateAppWidgetState(context, id) { it[REVISION_KEY] = revision }
                CollectionWidget().update(context, id)
            }
        }
    }

    /** Point a single-card widget at a card. */
    suspend fun assignCard(context: Context, appWidgetId: Int, cardId: Long) {
        val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        updateAppWidgetState(context, glanceId) {
            it[CARD_ID_KEY] = cardId
            it[REVISION_KEY] = System.currentTimeMillis()
        }
        CardWidget().update(context, glanceId)
    }
}

/**
 * Ask the launcher to place a single-card widget already set to [cardId].
 * Returns false if the launcher doesn't support it.
 */
fun pinCardWidget(context: Context, cardId: Long): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    if (!manager.isRequestPinAppWidgetSupported) return false
    val callback = PendingIntent.getBroadcast(
        context,
        cardId.toInt(),
        Intent(context, PinWidgetReceiver::class.java).putExtra(PinWidgetReceiver.EXTRA_CARD_ID, cardId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )
    return manager.requestPinAppWidget(ComponentName(context, CardWidgetReceiver::class.java), null, callback)
}

fun pinCollectionWidget(context: Context): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    if (!manager.isRequestPinAppWidgetSupported) return false
    return manager.requestPinAppWidget(ComponentName(context, CollectionWidgetReceiver::class.java), null, null)
}

/** Called by the launcher once a widget pinned from the app is placed. */
class PinWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val cardId = intent.getLongExtra(EXTRA_CARD_ID, -1L)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || cardId < 0) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                WidgetSync.assignCard(context.applicationContext, appWidgetId, cardId)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_CARD_ID = "card_id"
    }
}
