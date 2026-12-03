package nl.steefyo.mycards.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import kotlinx.coroutines.delay
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.steefyo.mycards.Cards
import nl.steefyo.mycards.Drafts
import nl.steefyo.mycards.Images
import nl.steefyo.mycards.core.CardDraft
import nl.steefyo.mycards.core.CodeFormat
import nl.steefyo.mycards.core.allFormats
import nl.steefyo.mycards.core.formatLabel
import nl.steefyo.mycards.core.guessFormat
import nl.steefyo.mycards.core.suggestStores
import nl.steefyo.mycards.core.textColorFor
import nl.steefyo.mycards.core.validateNumber
import nl.steefyo.mycards.wallet

private val PALETTE = listOf(
    0xFF00A0E2, 0xFF1E3A5F, 0xFFFFD500, 0xFFFF6D00, 0xFFE30613, 0xFFD81B60,
    0xFF8E24AA, 0xFF3949AB, 0xFF00897B, 0xFF2E7D32, 0xFF7CB342, 0xFF6D4C41,
    0xFF212121, 0xFF757575, 0xFFF5F5F5,
).map { it.toInt() }

private val NUMERIC = setOf(CodeFormat.EAN13, CodeFormat.EAN8, CodeFormat.UPC_A, CodeFormat.UPC_E, CodeFormat.ITF)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun EditScreen(
    id: Long,
    openCrop: Boolean,
    initialGroup: Long?,
    openColor: Boolean = false,
    onScan: () -> Unit,
    onSaved: (Long) -> Unit,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallet = remember { context.wallet() }
    val isNew = id < 0

    var loaded by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf(CodeFormat.EAN13) }
    var autoFormat by rememberSaveable { mutableStateOf(isNew) }
    var color by rememberSaveable { mutableIntStateOf(PALETTE[0]) }
    var image by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var cropZoom by rememberSaveable { mutableFloatStateOf(1f) }
    var cropX by rememberSaveable { mutableFloatStateOf(0.5f) }
    var cropY by rememberSaveable { mutableFloatStateOf(0.5f) }
    var showName by rememberSaveable { mutableStateOf(true) }
    var note by rememberSaveable { mutableStateOf("") }
    var favorite by rememberSaveable { mutableStateOf(false) }
    var groupId by rememberSaveable { mutableStateOf(initialGroup) }
    var groupMenu by remember { mutableStateOf(false) }
    var newGroupDialog by remember { mutableStateOf(false) }
    val groups by Cards.groups.collectAsState()
    var cameraPhoto by remember { mutableStateOf<ByteArray?>(null) }

    // A freshly picked image waiting in the cropper (not yet the card's image).
    var cropping by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var formatMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var customColor by remember { mutableStateOf(openColor) }
    var nameFocused by remember { mutableStateOf(false) }
    val colorSection = remember { BringIntoViewRequester() }

    LaunchedEffect(id) {
        if (loaded) return@LaunchedEffect
        if (!isNew) {
            withContext(Dispatchers.IO) { runCatching { wallet.getCard(id) }.getOrNull() }?.let { c ->
                name = c.name; number = c.number; format = c.format
                color = c.backgroundColor.toInt(); image = c.backgroundImage
                showName = c.showName; note = c.note; favorite = c.favorite
                groupId = c.groupId
            }
        }
        loaded = true
        // Screenshot workflow: open the cropper on a prepared sample image.
        if (openCrop) Drafts.pendingCropSource?.let { cropping = it; Drafts.pendingCropSource = null }
        if (openColor) { delay(600); colorSection.bringIntoView() }
    }

    // Coming back from the scanner.
    LaunchedEffect(Unit) {
        Drafts.pendingScan?.let {
            number = it.number
            format = it.format
            autoFormat = false
        }
        Drafts.pendingPhoto?.let { cameraPhoto = it }
        Drafts.pendingScan = null
        Drafts.pendingPhoto = null
    }

    fun startCrop(bytes: ByteArray) {
        scope.launch {
            busy = true
            runCatching { withContext(Dispatchers.Default) { wallet.saveSourceImage(bytes) } }
                .onSuccess { cropping = it }
                .onFailure { error = "Couldn't use that image: ${it.message}" }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { Images.readAsJpeg(context, uri) }.getOrNull() }
            if (bytes == null) error = "Couldn't open that image" else startCrop(bytes)
        }
    }

    val imagePath = remember(image) { image?.let { runCatching { wallet.backgroundPath(it) }.getOrNull() } }
    val textColor by produceState(textColorFor(color.toUInt()), image, color) {
        value = image?.let { img -> withContext(Dispatchers.IO) { runCatching { wallet.backgroundTextColor(img) }.getOrNull() } }
            ?: textColorFor(color.toUInt())
    }
    val numberError = remember(number, format) { if (number.isBlank()) null else validateNumber(number, format) }
    val suggestions = remember(name) { suggestStores(name) }
    val nameOptional = image != null
    val canSave = (name.isNotBlank() || nameOptional) && number.isNotBlank() && numberError == null && !busy

    fun save() {
        scope.launch {
            busy = true
            val draft = CardDraft(
                name = name, number = number, format = format, backgroundColor = color.toUInt(),
                backgroundImage = image,
                showName = showName, note = note, favorite = favorite,
                groupId = groupId,
            )
            runCatching {
                withContext(Dispatchers.IO) { if (isNew) wallet.addCard(draft) else wallet.updateCard(id, draft) }
            }.onSuccess { card ->
                // Only the cropped image is kept; the original was just for cropping.
                source?.let { src -> withContext(Dispatchers.IO) { runCatching { wallet.discardBackground(src) } } }
                Cards.changed(context)
                onSaved(card.id)
            }.onFailure { error = "Couldn't save: ${it.message}" }
            busy = false
        }
    }

    // The cropper is drawn on top of the form in this same window (see CropOverlay).
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New card" else "Edit card") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = ::save, enabled = canSave) { Icon(Icons.Filled.Check, "Save") } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CardFace(
                name = if (image == null) name.ifBlank { "Card name" } else name,
                backgroundColor = color.toUInt(),
                backgroundPath = imagePath,
                textColor = textColor,
                favorite = favorite,
                showName = showName,
                modifier = Modifier.fillMaxWidth(0.75f).align(Alignment.CenterHorizontally),
            )

            // ---- Name, with store suggestions
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; nameFocused = true },
                label = { Text(if (nameOptional) "Name (optional)" else "Name") },
                placeholder = { Text("e.g. your supermarket") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            if (nameFocused && suggestions.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(suggestions) { store ->
                        AssistChip(
                            onClick = {
                                name = store.name
                                if (image == null) color = store.color.toInt()
                                nameFocused = false
                            },
                            label = { Text(store.name) },
                            leadingIcon = {
                                Box(Modifier.size(14.dp).background(store.color.toColor(), CircleShape))
                            },
                        )
                    }
                }
            }

            // ---- Number + scan
            OutlinedTextField(
                value = number,
                onValueChange = {
                    number = it
                    if (autoFormat) format = guessFormat(it)
                },
                label = { Text("Card number") },
                singleLine = true,
                isError = numberError != null,
                supportingText = if (numberError != null) {
                    { Text(numberError) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (autoFormat || format in NUMERIC) KeyboardType.Number else KeyboardType.Ascii,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = onScan) { Text("Scan with camera") }
                Box {
                    TextButton(onClick = { formatMenu = true }) {
                        Text(formatLabel(format) + if (autoFormat) " (auto)" else "")
                    }
                    DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Automatic") },
                            onClick = { autoFormat = true; format = guessFormat(number); formatMenu = false },
                        )
                        allFormats().forEach { f ->
                            DropdownMenuItem(
                                text = { Text(formatLabel(f)) },
                                onClick = { format = f; autoFormat = false; formatMenu = false },
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                placeholder = { Text("PIN, member number, expiry date…") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Box {
                OutlinedButton(onClick = { groupMenu = true }) {
                    Text("Group: " + (groups.firstOrNull { it.id == groupId }?.name ?: "none"))
                }
                DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                    DropdownMenuItem(text = { Text("No group") }, onClick = { groupId = null; groupMenu = false })
                    groups.forEach { g ->
                        DropdownMenuItem(text = { Text(g.name) }, onClick = { groupId = g.id; groupMenu = false })
                    }
                    DropdownMenuItem(text = { Text("New group…") }, onClick = { groupMenu = false; newGroupDialog = true })
                }
            }

            HorizontalDivider()
            Text("Look", style = MaterialTheme.typography.titleMedium)

            cameraPhoto?.let { photo ->
                OutlinedButton(onClick = { cameraPhoto = null; startCrop(photo) }) {
                    Text("Use the photo you just took")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (image == null) "Choose image" else "Other image") }
                if (image != null && source != null) {
                    TextButton(onClick = { cropping = source }) { Text("Crop") }
                }
                if (image != null) {
                    TextButton(onClick = {
                        source?.let { src -> scope.launch(Dispatchers.IO) { runCatching { wallet.discardBackground(src) } } }
                        image = null; source = null
                    }) { Text("Remove") }
                }
            }
            if (image != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show name on card", modifier = Modifier.weight(1f))
                    Switch(checked = showName, onCheckedChange = { showName = it })
                }
            }

            // The whole colour block (preview, palette, sliders) scrolls into view
            // together, so you see the card change while you drag.
            Column(
                Modifier.bringIntoViewRequester(colorSection),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Live preview right next to the colours, so you see changes without scrolling up.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CardFace(
                        name = name.ifBlank { "Card name" },
                        backgroundColor = color.toUInt(),
                        backgroundPath = null,
                        textColor = textColorFor(color.toUInt()),
                        showName = true,
                        modifier = Modifier.width(150.dp),
                    )
                    Column {
                        Text("Colour", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "#%06X".format(color and 0xFFFFFF),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (image != null) {
                            Text("Shown while the image loads", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(PALETTE) { c ->
                        val selected = c == color
                        Box(
                            Modifier
                                .size(40.dp)
                                .background(Color(c), CircleShape)
                                .border(
                                    if (selected) 3.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    CircleShape,
                                )
                                .clickable { color = c },
                        )
                    }
                }
                TextButton(onClick = {
                    customColor = !customColor
                    if (customColor) scope.launch { delay(100); colorSection.bringIntoView() }
                }) {
                    Text(if (customColor) "Hide custom colour" else "Custom colour…")
                }
                if (customColor) ColorSliders(color) { color = it }
            }

            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Favourite", modifier = Modifier.weight(1f))
                Switch(checked = favorite, onCheckedChange = { favorite = it })
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(onClick = ::save, enabled = canSave, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Working…" else "Save card")
            }
            if (!isNew) {
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete card", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    cropping?.let { src ->
        val path = remember(src) { runCatching { wallet.backgroundPath(src) }.getOrNull() }
        if (path != null) {
            val reopening = src == source
            CropOverlay(
                sourcePath = path,
                initialZoom = if (reopening) cropZoom else 1f,
                initialX = if (reopening) cropX else 0.5f,
                initialY = if (reopening) cropY else 0.5f,
                onCancel = { cropping = null },
                onDone = { z, x, y ->
                    cropping = null
                    scope.launch {
                        busy = true
                        runCatching { withContext(Dispatchers.Default) { wallet.cropSource(src, z, x, y) } }
                            .onSuccess {
                                image = it; source = src
                                cropZoom = z; cropX = x; cropY = y
                            }
                            .onFailure { error = "Couldn't crop: ${it.message}" }
                        busy = false
                    }
                },
            )
        }
    }

    } // Box

    if (newGroupDialog) {
        GroupNameDialog(
            title = "New group",
            initial = "",
            confirmLabel = "Create",
            onDismiss = { newGroupDialog = false },
            onConfirm = { groupName ->
                newGroupDialog = false
                scope.launch {
                    val g = withContext(Dispatchers.IO) { runCatching { wallet.addGroup(groupName) }.getOrNull() }
                    Cards.refresh(context)
                    if (g != null) groupId = g.id
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${displayName(name)}?") },
            text = { Text("This removes the card from the app and its widgets.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { wallet.deleteCard(id) } }
                        Cards.changed(context)
                        onDeleted()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** A slider whose track shows the colours it moves through. */
@Composable
private fun GradientSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: List<Color>,
    onChange: (Float) -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Brush.horizontalGradient(colors)),
            )
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = range,
                colors = SliderDefaults.colors(
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
            )
        }
    }
}

private fun hsv(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))

/**
 * Hue / saturation / brightness. Keeps its own HSV values so the hue doesn't
 * jump when saturation or brightness hit zero; picks up outside changes
 * (a palette tap) when the colour differs from what it last sent.
 */
@Composable
private fun ColorSliders(color: Int, onChange: (Int) -> Unit) {
    var hue by remember { mutableFloatStateOf(0f) }
    var sat by remember { mutableFloatStateOf(0f) }
    var bright by remember { mutableFloatStateOf(0f) }
    var lastSent by remember { mutableStateOf<Int?>(null) }
    if (color != lastSent) {
        val arr = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
        if (arr[1] > 0f && arr[2] > 0f) hue = arr[0]
        sat = arr[1]; bright = arr[2]
        lastSent = color
    }
    fun emit() {
        val c = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bright))
        lastSent = c
        onChange(c)
    }
    GradientSlider("Hue", hue, 0f..359f, (0..6).map { hsv(it * 60f % 360f, 1f, 1f) }) { hue = it; emit() }
    GradientSlider("Saturation", sat, 0f..1f, listOf(hsv(hue, 0f, bright), hsv(hue, 1f, bright))) { sat = it; emit() }
    GradientSlider("Brightness", bright, 0f..1f, listOf(Color.Black, hsv(hue, sat, 1f))) { bright = it; emit() }
}
