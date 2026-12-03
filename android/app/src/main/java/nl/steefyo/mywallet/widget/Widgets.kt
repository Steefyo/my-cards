package nl.steefyo.mywallet.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.GridCells
import androidx.glance.appwidget.lazy.LazyVerticalGrid
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import nl.steefyo.mywallet.MainActivity
import nl.steefyo.mywallet.wallet

// ---- Shared ------------------------------------------------------------------

@Composable
private fun CardTile(card: WidgetCard, modifier: GlanceModifier, context: Context, nameSize: Int) {
    Box(
        modifier = modifier
            .cornerRadius(14.dp)
            .background(Color(card.background))
            .clickable(actionStartActivity(openCardIntent(context, card.id))),
        contentAlignment = Alignment.BottomStart,
    ) {
        card.bitmap?.let {
            Image(
                provider = ImageProvider(it),
                contentDescription = card.name.ifBlank { "Card" },
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier.fillMaxSize(),
            )
        }
        if (card.showName && card.name.isNotBlank()) Text(
            card.name,
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(Color(card.text)),
                fontWeight = FontWeight.Bold,
                fontSize = nameSize.sp,
            ),
            modifier = GlanceModifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

// ---- Single card -------------------------------------------------------------

class CardWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent {
            GlanceTheme {
                val cardId = currentState(CARD_ID_KEY)
                val revision = currentState(REVISION_KEY) ?: 0L
                val card = remember(cardId, revision) {
                    cardId?.let { cid ->
                        runCatching { context.wallet().getCard(cid) }.getOrNull()
                            ?.let { WidgetCard.from(context, it, 700, Bitmap.Config.ARGB_8888) }
                    }
                }
                if (card != null) {
                    CardTile(card, GlanceModifier.fillMaxSize(), context, 15)
                } else {
                    val configure = Intent(context, CardWidgetConfigActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        .setData(Uri.parse("mywallet://widget/$appWidgetId"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    Box(
                        GlanceModifier
                            .fillMaxSize()
                            .cornerRadius(14.dp)
                            .background(GlanceTheme.colors.secondaryContainer)
                            .clickable(actionStartActivity(configure)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Tap to choose a card",
                            style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer),
                        )
                    }
                }
            }
        }
    }
}

class CardWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CardWidget()
}

// ---- Collection --------------------------------------------------------------

class CollectionWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                val revision = currentState(REVISION_KEY) ?: 0L
                val cards = remember(revision) {
                    runCatching { context.wallet().listCards() }.getOrDefault(emptyList())
                        // RGB_565 keeps all the thumbnails within the widget memory budget.
                        .map { WidgetCard.from(context, it, 280, Bitmap.Config.RGB_565) }
                }
                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(24.dp)
                        .background(GlanceTheme.colors.widgetBackground)
                        .padding(8.dp),
                ) {
                    Text(
                        "My Wallet",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        ),
                        modifier = GlanceModifier
                            .padding(start = 8.dp, top = 4.dp, bottom = 6.dp)
                            .clickable(actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))),
                    )
                    if (cards.isEmpty()) {
                        Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No cards yet", style = TextStyle(color = GlanceTheme.colors.onSurface))
                        }
                    } else {
                        LazyVerticalGrid(gridCells = GridCells.Adaptive(110.dp), modifier = GlanceModifier.fillMaxSize()) {
                            items(cards, itemId = { it.id }) { card ->
                                Box(GlanceModifier.padding(4.dp)) {
                                    CardTile(card, GlanceModifier.fillMaxWidth().height(68.dp), context, 12)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

class CollectionWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CollectionWidget()
}
