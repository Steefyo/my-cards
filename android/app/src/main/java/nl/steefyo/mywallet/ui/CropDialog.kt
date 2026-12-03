package nl.steefyo.mywallet.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen cropper: drag and pinch the image behind a card-shaped frame.
 * Reports the crop the way the Rust core expects it: zoom (1 = largest crop
 * that fits) and the position of the crop within the image (0..1 each way).
 */
@Composable
fun CropDialog(
    sourcePath: String,
    initialZoom: Float,
    initialX: Float,
    initialY: Float,
    onDone: (zoom: Float, centerX: Float, centerY: Float) -> Unit,
    onCancel: () -> Unit,
) {
    // null = still loading; failure = the file is missing or unreadable.
    val bitmap by produceState<Result<ImageBitmap>?>(null, sourcePath) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(sourcePath)?.asImageBitmap()?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("unreadable"))
        }
    }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Text(
                    "Drag and pinch to fit the card",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
                val result = bitmap
                val img = result?.getOrNull()
                when {
                    result == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    img == null -> Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "The original image is no longer available. Choose the image again to crop it.",
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onCancel) { Text("Close") }
                    }
                    else -> Cropper(img, initialZoom, initialX, initialY, onDone, onCancel)
                }
            }
        }
    }
}

@Composable
private fun Cropper(
    img: ImageBitmap,
    initialZoom: Float,
    initialX: Float,
    initialY: Float,
    onDone: (Float, Float, Float) -> Unit,
    onCancel: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val areaW = constraints.maxWidth.toFloat()
        val areaH = constraints.maxHeight.toFloat() * 0.8f
        val frameW = min(areaW * 0.9f, areaH * 0.9f * CARD_ASPECT)
        val frameH = frameW / CARD_ASPECT
        val w = img.width.toFloat()
        val h = img.height.toFloat()
        val baseScale = max(frameW / w, frameH / h)

        fun clamp(o: Offset, zoom: Float): Offset {
            val s = baseScale * zoom
            val mx = (w * s - frameW) / 2
            val my = (h * s - frameH) / 2
            return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        }

        var zoom by remember(img) { mutableFloatStateOf(initialZoom.coerceIn(1f, 5f)) }
        var offset by remember(img) {
            val s = baseScale * zoom
            val cw = frameW / s
            val ch = frameH / s
            val x0 = initialX.coerceIn(0f, 1f) * (w - cw)
            val y0 = initialY.coerceIn(0f, 1f) * (h - ch)
            mutableStateOf(clamp(Offset(((w - cw) / 2 - x0) * s, ((h - ch) / 2 - y0) * s), zoom))
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(img) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        zoom = (zoom * zoomChange).coerceIn(1f, 5f)
                        offset = clamp(offset + pan, zoom)
                    }
                },
        ) {
            val centerY = size.height * 0.45f
            val s = baseScale * zoom
            val dw = w * s
            val dh = h * s
            val cx = size.width / 2 + offset.x
            val cy = centerY + offset.y
            drawImage(
                img,
                dstOffset = IntOffset((cx - dw / 2).roundToInt(), (cy - dh / 2).roundToInt()),
                dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                filterQuality = FilterQuality.Low,
            )
            val left = (size.width - frameW) / 2
            val top = centerY - frameH / 2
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

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel", color = Color.White) }
            Button(
                onClick = {
                    val s = baseScale * zoom
                    val cw = frameW / s
                    val ch = frameH / s
                    val x0 = (w - cw) / 2 - offset.x / s
                    val y0 = (h - ch) / 2 - offset.y / s
                    val px = if (w - cw > 1f) (x0 / (w - cw)).coerceIn(0f, 1f) else 0.5f
                    val py = if (h - ch > 1f) (y0 / (h - ch)).coerceIn(0f, 1f) else 0.5f
                    onDone(zoom, px, py)
                },
                modifier = Modifier.weight(1f),
            ) { Text("Use") }
        }
    }
}

