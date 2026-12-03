package nl.steefyo.mycards.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How far you can zoom in; matches the Rust core's limit. */
private const val MAX_ZOOM = 10f

/** The preview only needs screen resolution; the crop itself uses the full original. */
private const val PREVIEW_MAX_SIDE = 2048

/**
 * Full-screen cropper: drag and pinch the image behind a card-shaped frame.
 * Reports the crop the way the Rust core expects it: zoom (1 = largest crop
 * that fits) and the position of the crop within the image (0..1 each way).
 * Those are proportions, so the low-res preview gives the same crop as the original.
 *
 * Drawn as a layer in the activity's own window rather than a Dialog: on
 * Android 15+ (edge-to-edge) a dialog window doesn't get the system bar
 * insets, which pushed the buttons under the navigation bar.
 */
@Composable
fun CropOverlay(
    sourcePath: String,
    initialZoom: Float,
    initialX: Float,
    initialY: Float,
    onDone: (zoom: Float, centerX: Float, centerY: Float) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    // null = still loading; failure = the file is missing or unreadable.
    val bitmap by produceState<Result<ImageBitmap>?>(null, sourcePath) {
        value = withContext(Dispatchers.IO) {
            loadPreview(sourcePath)?.let { Result.success(it) } ?: Result.failure(IllegalStateException("unreadable"))
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Keep taps from reaching the form underneath.
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding(),
    ) {
        Text(
            "Drag and pinch to fit the card",
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        val result = bitmap
        val img = result?.getOrNull()
        when {
            result == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            img == null -> {
                Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "This image can't be opened any more. Choose it again to crop it.",
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Close", color = Color.White)
                }
            }
            else -> Cropper(img, initialZoom, initialX, initialY, onDone, onCancel)
        }
    }
}

private fun loadPreview(path: String): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > PREVIEW_MAX_SIDE) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** The image area (takes the remaining height) and the Cancel / Use buttons below it. */
@Composable
private fun ColumnScope.Cropper(
    img: ImageBitmap,
    initialZoom: Float,
    initialX: Float,
    initialY: Float,
    onDone: (Float, Float, Float) -> Unit,
    onCancel: () -> Unit,
) {
    val w = img.width.toFloat()
    val h = img.height.toFloat()
    var area by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(img) { mutableFloatStateOf(initialZoom.coerceIn(1f, MAX_ZOOM)) }
    var offset by remember(img) { mutableStateOf<Offset?>(null) }

    // Card-shaped frame, as large as fits with a margin, centred in the area.
    val frameW = min(area.width * 0.92f, area.height * 0.92f * CARD_ASPECT)
    val frameH = frameW / CARD_ASPECT
    val baseScale = if (frameW > 0f) max(frameW / w, frameH / h) else 1f

    fun clamp(o: Offset, z: Float): Offset {
        val s = baseScale * z
        val mx = ((w * s - frameW) / 2).coerceAtLeast(0f)
        val my = ((h * s - frameH) / 2).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    // Once the area is measured, start where the given crop was.
    if (offset == null && frameW > 0f) {
        val s = baseScale * zoom
        val cw = frameW / s
        val ch = frameH / s
        val x0 = initialX.coerceIn(0f, 1f) * (w - cw)
        val y0 = initialY.coerceIn(0f, 1f) * (h - ch)
        offset = clamp(Offset(((w - cw) / 2 - x0) * s, ((h - ch) / 2 - y0) * s), zoom)
    }

    Canvas(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .onSizeChanged { area = it }
            .pointerInput(img) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    zoom = (zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
                    offset = clamp((offset ?: Offset.Zero) + pan, zoom)
                }
            },
    ) {
        val o = offset ?: return@Canvas
        val s = baseScale * zoom
        val dw = w * s
        val dh = h * s
        val cx = size.width / 2 + o.x
        val cy = size.height / 2 + o.y
        clipRect {
            drawImage(
                img,
                dstOffset = IntOffset((cx - dw / 2).roundToInt(), (cy - dh / 2).roundToInt()),
                dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                filterQuality = FilterQuality.Low,
            )
            val left = (size.width - frameW) / 2
            val top = (size.height - frameH) / 2
            val dim = Color.Black.copy(alpha = 0.65f)
            drawRect(dim, Offset.Zero, Size(size.width, top))
            drawRect(dim, Offset(0f, top + frameH), Size(size.width, size.height - top - frameH))
            drawRect(dim, Offset(0f, top), Size(left, frameH))
            drawRect(dim, Offset(left + frameW, top), Size(size.width - left - frameW, frameH))
            drawRoundRect(
                Color.White,
                Offset(left, top),
                Size(frameW, frameH),
                CornerRadius(16.dp.toPx()),
                style = Stroke(2.dp.toPx()),
            )
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel", color = Color.White) }
        Button(
            onClick = {
                val o = offset ?: Offset.Zero
                val s = baseScale * zoom
                val cw = frameW / s
                val ch = frameH / s
                val x0 = (w - cw) / 2 - o.x / s
                val y0 = (h - ch) / 2 - o.y / s
                val px = if (w - cw > 1f) (x0 / (w - cw)).coerceIn(0f, 1f) else 0.5f
                val py = if (h - ch > 1f) (y0 / (h - ch)).coerceIn(0f, 1f) else 0.5f
                onDone(zoom, px, py)
            },
            enabled = frameW > 0f,
            modifier = Modifier.weight(1f),
        ) { Text("Use") }
    }
}
