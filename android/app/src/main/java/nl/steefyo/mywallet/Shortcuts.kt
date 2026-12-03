package nl.steefyo.mywallet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.steefyo.mywallet.core.Card

/** Long-press the app icon → your most used cards. */
object Shortcuts {
    suspend fun update(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtMost(4)
            val cards = context.wallet().mostUsedCards(max.toUInt())
            val shortcuts = cards.map { card ->
                ShortcutInfoCompat.Builder(context, "card-${card.id}")
                    .setShortLabel(card.name.ifBlank { "Card" }.take(25))
                    .setIcon(IconCompat.createWithAdaptiveBitmap(icon(context, card)))
                    .setIntent(MainActivity.cardIntent(context, card.id))
                    .build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    /** 108dp adaptive icon: the card's background with its initial. */
    private fun icon(context: Context, card: Card): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(card.backgroundColor.toInt())
        card.backgroundImage?.let { name ->
            val path = runCatching { context.wallet().backgroundPath(name) }.getOrNull()
            val img = path?.let { Images.loadFile(it, 400) }
            if (img != null) {
                // Centre-crop to a square.
                val side = minOf(img.width, img.height)
                val src = Rect((img.width - side) / 2, (img.height - side) / 2, (img.width + side) / 2, (img.height + side) / 2)
                canvas.drawBitmap(img, src, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = card.textColor.toInt()
            textSize = 84f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(6f, 0f, 2f, 0x66000000)
        }
        val letter = card.name.trim().firstOrNull()?.uppercase() ?: "#"
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2
        canvas.drawText(letter, size / 2f, y, paint)
        return bmp
    }
}
