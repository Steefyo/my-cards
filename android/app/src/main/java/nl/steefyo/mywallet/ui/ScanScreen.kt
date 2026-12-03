package nl.steefyo.mywallet.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.util.Size
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.steefyo.mywallet.Drafts
import nl.steefyo.mywallet.Images
import nl.steefyo.mywallet.core.ScanResult
import nl.steefyo.mywallet.core.decodeImage
import nl.steefyo.mywallet.core.decodeLuma
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Finds the barcode in the live camera picture by itself. The shutter takes a
 * full photo: it's decoded more thoroughly and can also become the card image.
 * Results go back to the edit form through [Drafts].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) { if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA) }

    var message by remember { mutableStateOf<String?>(null) }
    var delivered by remember { mutableStateOf(false) }
    var photoWithoutCode by remember { mutableStateOf<ByteArray?>(null) }
    var capturing by remember { mutableStateOf(false) }
    val shutter = remember { ShutterHolder() }

    fun deliver(result: ScanResult?, photo: ByteArray?) {
        if (delivered) return
        delivered = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        Drafts.pendingScan = result
        Drafts.pendingPhoto = photo
        onBack()
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = "Looking for a barcode…"
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                runCatching { decodeImage(Images.readAsJpeg(context, uri, 2000)) }.getOrNull()
            }
            if (found != null) deliver(found, null) else message = "No barcode found in that picture. Try a sharper one, or type the number in."
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scan card") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
                if (hasPermission) {
                    CameraScanner(
                        shutter = shutter,
                        onFound = { deliver(it, null) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(0.82f)
                            .aspectRatio(1.6f)
                            .border(3.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(18.dp)),
                    )
                    Text(
                        "Hold the card about 20 cm away. It scans by itself — tap the screen to focus, or press the button to take a photo.",
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(16.dp)
                            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    )
                    FilledIconButton(
                        onClick = {
                            if (!capturing) {
                                capturing = true
                                message = "Taking photo…"
                                shutter.take(context) { photo, rotation ->
                                    scope.launch {
                                        if (photo == null) {
                                            message = "Couldn't take a photo"
                                        } else {
                                            val upright = withContext(Dispatchers.Default) { Images.uprightJpeg(photo, rotation) }
                                            val found = withContext(Dispatchers.Default) {
                                                runCatching { decodeImage(upright) }.getOrNull()
                                            }
                                            if (found != null) {
                                                deliver(found, upright)
                                            } else {
                                                message = null
                                                photoWithoutCode = upright
                                            }
                                        }
                                        capturing = false
                                    }
                                }
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp).size(72.dp),
                    ) {
                        Box(Modifier.size(56.dp).border(3.dp, Color.Black, CircleShape))
                    }
                } else {
                    Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Allow the camera to scan cards. You can also pick a photo, or go back and type the number.",
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        FilledTonalButton(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Allow camera")
                        }
                    }
                }
            }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.weight(1f),
                ) { Text("Pick from gallery") }
                OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("Type it in") }
            }
        }
    }

    photoWithoutCode?.let { photo ->
        AlertDialog(
            onDismissRequest = { photoWithoutCode = null },
            title = { Text("No barcode found") },
            text = { Text("The photo didn't show a readable barcode. You can use it as the card's image and type the number yourself.") },
            confirmButton = {
                TextButton(onClick = { photoWithoutCode = null; deliver(null, photo) }) { Text("Use as card image") }
            },
            dismissButton = { TextButton(onClick = { photoWithoutCode = null }) { Text("Try again") } },
        )
    }
}

/** Lets the shutter button reach the bound ImageCapture use case. */
private class ShutterHolder {
    var capture: ImageCapture? = null
    private val executor = Executors.newSingleThreadExecutor()

    fun take(context: android.content.Context, onResult: (ByteArray?, Int) -> Unit) {
        val c = capture ?: return onResult(null, 0)
        val main = ContextCompat.getMainExecutor(context)
        c.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rotation = image.imageInfo.rotationDegrees
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                image.close()
                main.execute { onResult(bytes, rotation) }
            }

            override fun onError(exception: ImageCaptureException) {
                main.execute { onResult(null, 0) }
            }
        })
    }
}

/** CameraX preview; frames go to the Rust decoder until a barcode is found. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CameraScanner(shutter: ShutterHolder, onFound: (ScanResult) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val found = remember { AtomicBoolean(false) }
    val frames = remember { AtomicInteger(0) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            found.set(true)
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            executor.shutdown()
        }
    }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = future.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                                )
                                .build(),
                        )
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { image ->
                        try {
                            if (!found.get()) {
                                val plane = image.planes[0]
                                val buffer = plane.buffer
                                val bytes = ByteArray(buffer.remaining())
                                buffer.get(bytes)
                                // Every 4th frame: slower, more thorough search.
                                val harder = frames.incrementAndGet() % 4 == 0
                                val result = decodeLuma(
                                    bytes, image.width.toUInt(), image.height.toUInt(), plane.rowStride.toUInt(), harder,
                                )
                                if (result != null && found.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(ctx).execute { onFound(result) }
                                }
                            }
                        } finally {
                            image.close()
                        }
                    }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    runCatching {
                        provider.unbindAll()
                        val cam = provider.bindToLifecycle(
                            lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis, capture,
                        )
                        camera = cam
                        shutter.capture = capture
                        // Phones like the Pixel 7 Pro can't focus closer than ~20 cm with the
                        // main lens. 2× zoom lets you hold the card further away and still fill the frame.
                        val maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
                        cam.cameraControl.setZoomRatio(minOf(2f, maxZoom))
                    }.onFailure {
                        // Some devices can't run preview + analysis + photo together; scan without the shutter.
                        runCatching {
                            provider.unbindAll()
                            camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                        }
                    }
                }, ContextCompat.getMainExecutor(ctx))

                view.setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_UP) {
                        val point = view.meteringPointFactory.createPoint(event.x, event.y)
                        camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                    }
                    true
                }
                view
            },
        )
        if (camera?.cameraInfo?.hasFlashUnit() == true) {
            FilledTonalButton(
                onClick = {
                    torchOn = !torchOn
                    camera?.cameraControl?.enableTorch(torchOn)
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) { Text(if (torchOn) "Light off" else "Light on") }
        }
    }
}
