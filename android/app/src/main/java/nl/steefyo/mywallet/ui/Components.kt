package nl.steefyo.mywallet.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.steefyo.mywallet.Images
import nl.steefyo.mywallet.core.BarcodeMatrix
import nl.steefyo.mywallet.core.Card
import nl.steefyo.mywallet.core.CodeFormat
import nl.steefyo.mywallet.core.formatIs2d
import nl.steefyo.mywallet.core.renderBarcode
import nl.steefyo.mywallet.wallet

/** What to call a card in lists and titles when it has no name. */
fun displayName(name: String): String = name.ifBlank { "Card" }

/** Bank-card proportions (85.6 × 54 mm). */
const val CARD_ASPECT = 85.6f / 53.98f

@Composable
fun WalletTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = scheme, content = content)
}

fun UInt.toColor(): Color = Color(this.toInt())

/** The front of a card: your colour or image with the name on it. */
@Composable
fun CardFace(
    name: String,
    backgroundColor: UInt,
    backgroundPath: String?,
    textColor: UInt,
    modifier: Modifier = Modifier,
    favorite: Boolean = false,
    showName: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val image by produceState<ImageBitmap?>(null, backgroundPath) {
        value = backgroundPath?.let { path ->
            withContext(Dispatchers.IO) { Images.loadFile(path, 1012)?.asImageBitmap() }
        }
    }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .aspectRatio(CARD_ASPECT)
            .shadow(4.dp, shape)
            .clip(shape)
            .background(backgroundColor.toColor())
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        image?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (showName && name.isNotBlank()) Text(
            name,
            color = textColor.toColor(),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                shadow = if (image != null) Shadow(Color(0x55000000), blurRadius = 6f) else null,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
        )
        if (favorite) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = "Favourite",
                tint = textColor.toColor(),
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(18.dp),
            )
        }
    }
}

@Composable
fun CardFace(card: Card, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val path = remember(card.backgroundImage) {
        card.backgroundImage?.let { runCatching { context.wallet().backgroundPath(it) }.getOrNull() }
    }
    CardFace(card.name, card.backgroundColor, path, card.textColor, modifier, card.favorite, card.showName, onClick)
}

fun BarcodeMatrix.toBitmap(): Bitmap {
    val w = width.toInt()
    val h = height.toInt()
    val pixels = IntArray(w * h) { if (modules[it].toInt() == 1) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

/** Pixel-sharp barcode. Draw it on white. */
@Composable
fun BarcodeView(number: String, format: CodeFormat, modifier: Modifier = Modifier) {
    val result = remember(number, format) {
        runCatching { renderBarcode(number, format).let { it to it.toBitmap().asImageBitmap() } }
    }
    val (matrix, bitmap) = result.getOrElse {
        Text("Can't draw this barcode: ${it.message}", color = Color.Black, modifier = modifier)
        return
    }
    val oneD = !formatIs2d(format) && format != CodeFormat.PDF417
    val sized = when {
        oneD -> modifier.fillMaxWidth().height(150.dp)
        format == CodeFormat.PDF417 -> modifier.fillMaxWidth().aspectRatio(matrix.width.toFloat() / matrix.height.toFloat())
        else -> modifier.fillMaxWidth(0.75f).aspectRatio(1f)
    }
    Image(
        bitmap,
        contentDescription = "Barcode $number",
        modifier = sized,
        contentScale = ContentScale.FillBounds,
        filterQuality = FilterQuality.None,
    )
}

fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Full screen brightness while visible, so till scanners read the code first time. */
@Composable
fun MaxBrightness() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        if (window == null) {
            onDispose { }
        } else {
            val previous = window.attributes.screenBrightness
            window.attributes = window.attributes.apply { screenBrightness = 1f }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                window.attributes = window.attributes.apply { screenBrightness = previous }
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}
