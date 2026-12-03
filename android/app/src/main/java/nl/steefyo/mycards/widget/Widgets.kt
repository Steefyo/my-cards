package nl.steefyo.mycards.widget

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
import androidx.glance.LocalSize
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
import nl.steefyo.mycards.MainActivity
import nl.steefyo.mycards.ui.CARD_ASPECT
import nl.steefyo.mycards.wallet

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
                        .setData(Uri.parse("mycards://widget/$appWidgetId"))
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
                val groupSetting = currentState(GROUP_KEY)?.takeIf { it >= 0 }
                val columnsSetting = currentState(COLUMNS_KEY) ?: 0
                val showHeader = currentState(HEADER_KEY) ?: true

                val (title, cards) = remember(revision, groupSetting) {
                    val wallet = context.wallet()
                    val group = groupSetting?.let { g -> runCatching { wallet.listGroups() }.getOrNull()?.firstOrNull { it.id == g } }
                    val list = runCatching { wallet.listCardsInGroup(group?.id) }.getOrDefault(emptyList())
                        // RGB_565 keeps all the thumbnails within the widget memory budget.
                        .map { WidgetCard.from(context, it, 280, Bitmap.Config.RGB_565) }
                    (group?.name ?: "My Cards") to list
                }

                val size = LocalSize.current
                val outer = if (showHeader) 8.dp else 4.dp
                val inner = size.width - outer * 2
                val columns = if (columnsSetting in 1..5) columnsSetting else (inner.value / 110f).toInt().coerceIn(1, 5)
                val tileWidth = inner / columns - 6.dp
                val tileHeight = (tileWidth.value / CARD_ASPECT).dp
                val openApp = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                Column(
                    GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(24.dp)
                        .background(GlanceTheme.colors.widgetBackground)
                        .padding(outer),
                ) {
                    if (showHeader) {
                        Text(
                            title,
                            maxLines = 1,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurface,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                            ),
                            modifier = GlanceModifier
                                .padding(start = 8.dp, top = 4.dp, bottom = 6.dp)
                                .clickable(actionStartActivity(openApp)),
                        )
                    }
                    if (cards.isEmpty()) {
                        Box(
                            GlanceModifier.fillMaxSize().clickable(actionStartActivity(openApp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("No cards yet", style = TextStyle(color = GlanceTheme.colors.onSurface))
                        }
                    } else {
                        LazyVerticalGrid(gridCells = GridCells.Fixed(columns), modifier = GlanceModifier.fillMaxSize()) {
                            items(cards, itemId = { it.id }) { card ->
                                Box(GlanceModifier.padding(3.dp)) {
                                    CardTile(
                                        card,
                                        GlanceModifier.fillMaxWidth().height(tileHeight),
                                        context,
                                        if (columns >= 4) 10 else 12,
                                    )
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
