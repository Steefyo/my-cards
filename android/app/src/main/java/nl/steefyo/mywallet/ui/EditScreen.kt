package nl.steefyo.mywallet.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import nl.steefyo.mywallet.Cards
import nl.steefyo.mywallet.Drafts
import nl.steefyo.mywallet.Images
import nl.steefyo.mywallet.core.CardDraft
import nl.steefyo.mywallet.core.CodeFormat
import nl.steefyo.mywallet.core.allFormats
import nl.steefyo.mywallet.core.formatLabel
import nl.steefyo.mywallet.core.textColorFor
import nl.steefyo.mywallet.core.validateNumber
import nl.steefyo.mywallet.wallet

private val PALETTE = listOf(
    0xFF00A0E2, 0xFF1E3A5F, 0xFFFFD500, 0xFFFF6D00, 0xFFE30613, 0xFFD81B60,
    0xFF8E24AA, 0xFF3949AB, 0xFF00897B, 0xFF2E7D32, 0xFF7CB342, 0xFF6D4C41,
    0xFF212121, 0xFF757575, 0xFFF5F5F5,
).map { it.toInt() }

private val NUMERIC = setOf(CodeFormat.EAN13, CodeFormat.EAN8, CodeFormat.UPC_A, CodeFormat.UPC_E, CodeFormat.ITF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(id: Long, onSaved: (Long) -> Unit, onDeleted: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallet = remember { context.wallet() }
    val isNew = id < 0

    var loaded by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf(CodeFormat.EAN13) }
    var color by rememberSaveable { mutableIntStateOf(PALETTE[0]) }
    var image by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var favorite by rememberSaveable { mutableStateOf(false) }

    // The picked photo, kept so it can be re-cropped while editing.
    var source by remember { mutableStateOf<ByteArray?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var centerX by remember { mutableFloatStateOf(0.5f) }
    var centerY by remember { mutableFloatStateOf(0.5f) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var formatMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var customColor by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (loaded) return@LaunchedEffect
        if (!isNew) {
            withContext(Dispatchers.IO) { runCatching { wallet.getCard(id) }.getOrNull() }?.let { c ->
                name = c.name; number = c.number; format = c.format
                color = c.backgroundColor.toInt(); image = c.backgroundImage
                note = c.note; favorite = c.favorite
            }
        } else {
            Drafts.pendingScan?.let { number = it.number; format = it.format }
            Drafts.pendingScan = null
        }
        loaded = true
    }

    fun recrop() {
        val bytes = source ?: return
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.Default) { wallet.importBackground(bytes, zoom, centerX, centerY) }
            }.onSuccess { image = it }.onFailure { error = "Couldn't use that image: ${it.message}" }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val bytes = withContext(Dispatchers.IO) { runCatching { Images.readAsJpeg(context, uri) }.getOrNull() }
            busy = false
            if (bytes == null) {
                error = "Couldn't open that image"
            } else {
                source = bytes; zoom = 1f; centerX = 0.5f; centerY = 0.5f
                recrop()
            }
        }
    }

    val imagePath = remember(image) { image?.let { runCatching { wallet.backgroundPath(it) }.getOrNull() } }
    val textColor by produceState(textColorFor(color.toUInt()), image, color) {
        value = image?.let { img -> withContext(Dispatchers.IO) { runCatching { wallet.backgroundTextColor(img) }.getOrNull() } }
            ?: textColorFor(color.toUInt())
    }
    val numberError = remember(number, format) { if (number.isBlank()) null else validateNumber(number, format) }
    val canSave = name.isNotBlank() && number.isNotBlank() && numberError == null && !busy

    fun save() {
        scope.launch {
            busy = true
            val draft = CardDraft(name, number, format, color.toUInt(), image, note, favorite)
            runCatching {
                withContext(Dispatchers.IO) { if (isNew) wallet.addCard(draft) else wallet.updateCard(id, draft) }
            }.onSuccess { card ->
                Cards.changed(context)
                onSaved(card.id)
            }.onFailure { error = "Couldn't save: ${it.message}" }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New card" else "Edit card") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = ::save, enabled = canSave) { Icon(Icons.Filled.Check, "Save") }
                },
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
                name = name.ifBlank { "Card name" },
                backgroundColor = color.toUInt(),
                backgroundPath = imagePath,
                textColor = textColor,
                favorite = favorite,
                modifier = Modifier.fillMaxWidth(0.75f).align(Alignment.CenterHorizontally),
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name (e.g. Albert Heijn)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = number,
                onValueChange = { number = it },
                label = { Text("Card number") },
                singleLine = true,
                isError = numberError != null,
                supportingText = if (numberError != null) {
                    { Text(numberError) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (format in NUMERIC) KeyboardType.Number else KeyboardType.Ascii,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Box {
                OutlinedButton(onClick = { formatMenu = true }) { Text("Barcode type: ${formatLabel(format)}") }
                DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                    allFormats().forEach { f ->
                        DropdownMenuItem(text = { Text(formatLabel(f)) }, onClick = { format = f; formatMenu = false })
                    }
                }
            }

            HorizontalDivider()
            Text("Look", style = MaterialTheme.typography.titleMedium)

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(PALETTE) { c ->
                    val selected = image == null && c == color
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(Color(c), CircleShape)
                            .border(
                                if (selected) 3.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                CircleShape,
                            )
                            .clickable { color = c; image = null; source = null },
                    )
                }
            }
            TextButton(onClick = { customColor = !customColor }) {
                Text(if (customColor) "Hide custom colour" else "Custom colour…")
            }
            if (customColor) {
                ColorSliders(color) { color = it; image = null; source = null }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (image == null) "Use your own image" else "Change image") }
                if (image != null) {
                    TextButton(onClick = { image = null; source = null }) { Text("Remove image") }
                }
            }
            if (source != null) {
                Text("Position the image", style = MaterialTheme.typography.labelLarge)
                LabeledSlider("Zoom", zoom, 1f..3f, { zoom = it }, ::recrop)
                LabeledSlider("Left ↔ right", centerX, 0f..1f, { centerX = it }, ::recrop)
                LabeledSlider("Top ↕ bottom", centerY, 0f..1f, { centerY = it }, ::recrop)
            }

            HorizontalDivider()
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                modifier = Modifier.fillMaxWidth(),
            )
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

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${name.ifBlank { "this card" }}?") },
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

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(value = value, onValueChange = onChange, valueRange = range, onValueChangeFinished = onDone)
    }
}

@Composable
private fun ColorSliders(color: Int, onChange: (Int) -> Unit) {
    val hsv = remember(color) { FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) } }
    fun emit(h: Float = hsv[0], s: Float = hsv[1], v: Float = hsv[2]) =
        onChange(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    LabeledSlider("Hue", hsv[0], 0f..359f, { emit(h = it) }, {})
    LabeledSlider("Saturation", hsv[1], 0f..1f, { emit(s = it) }, {})
    LabeledSlider("Brightness", hsv[2], 0f..1f, { emit(v = it) }, {})
}
