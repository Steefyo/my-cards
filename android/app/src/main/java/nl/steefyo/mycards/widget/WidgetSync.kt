package nl.steefyo.mycards.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.steefyo.mycards.Images
import nl.steefyo.mycards.MainActivity
import nl.steefyo.mycards.core.Card
import nl.steefyo.mycards.wallet

/** Which card a single-card widget shows. */
val CARD_ID_KEY = longPreferencesKey("card_id")

/** Card grid widget: which group (-1 = all cards). */
val GROUP_KEY = longPreferencesKey("group_id")

/** Card grid widget: cards per row (0 = automatic, from the widget's width). */
val COLUMNS_KEY = intPreferencesKey("columns")

/** Card grid widget: show the title bar. */
val HEADER_KEY = booleanPreferencesKey("header")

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

/** Set up a card grid widget. */
suspend fun configureCollection(context: Context, appWidgetId: Int, groupId: Long?, columns: Int, header: Boolean) {
    val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
    updateAppWidgetState(context, glanceId) {
        it[GROUP_KEY] = groupId ?: -1L
        it[COLUMNS_KEY] = columns
        it[HEADER_KEY] = header
        it[REVISION_KEY] = System.currentTimeMillis()
    }
    CollectionWidget().update(context, glanceId)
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

/** Ask the launcher to place a card grid widget showing [groupId] (null = all cards). */
fun pinCollectionWidget(context: Context, groupId: Long?): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    if (!manager.isRequestPinAppWidgetSupported) return false
    val callback = PendingIntent.getBroadcast(
        context,
        // Different request code per group so the extras aren't shared.
        1_000_000 + (groupId ?: 0L).toInt(),
        Intent(context, PinWidgetReceiver::class.java).putExtra(PinWidgetReceiver.EXTRA_GROUP_ID, groupId ?: -1L),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )
    return manager.requestPinAppWidget(ComponentName(context, CollectionWidgetReceiver::class.java), null, callback)
}

/** Called by the launcher once a widget pinned from the app is placed. */
class PinWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val cardId = intent.getLongExtra(EXTRA_CARD_ID, -1L)
        val isGrid = intent.hasExtra(EXTRA_GROUP_ID)
        if (cardId < 0 && !isGrid) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val ctx = context.applicationContext
                if (isGrid) {
                    val group = intent.getLongExtra(EXTRA_GROUP_ID, -1L).takeIf { it >= 0 }
                    runCatching { configureCollection(ctx, appWidgetId, group, columns = 0, header = true) }
                } else {
                    runCatching { WidgetSync.assignCard(ctx, appWidgetId, cardId) }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_CARD_ID = "card_id"
        const val EXTRA_GROUP_ID = "group_id"
    }
}
