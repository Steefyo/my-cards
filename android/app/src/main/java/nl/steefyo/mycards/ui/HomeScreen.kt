package nl.steefyo.mycards.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.steefyo.mycards.Cards
import nl.steefyo.mycards.core.CardGroup
import nl.steefyo.mycards.wallet
import nl.steefyo.mycards.widget.pinCollectionWidget

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Long) -> Unit, onAdd: (groupId: Long?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cards by Cards.all.collectAsState()
    val groups by Cards.groups.collectAsState()
    var selectedGroup by rememberSaveable { mutableStateOf<Long?>(null) }
    var newGroupDialog by remember { mutableStateOf(false) }
    var optionsFor by remember { mutableStateOf<CardGroup?>(null) }
    var renaming by remember { mutableStateOf<CardGroup?>(null) }
    // A deleted group can't stay selected.
    LaunchedEffect(groups) { if (selectedGroup != null && groups.none { it.id == selectedGroup }) selectedGroup = null }
    var query by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        Cards.refresh(context)
        withContext(Dispatchers.IO) { runCatching { context.wallet().cleanupBackgrounds() } }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val msg = runCatching {
                withContext(Dispatchers.IO) {
                    val data = context.wallet().exportBackup()
                    context.contentResolver.openOutputStream(uri)!!.use { it.write(data) }
                }
                "Backup saved"
            }.getOrElse { "Export failed: ${it.message}" }
            snackbar.showSnackbar(msg)
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val msg = runCatching {
                val added = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    context.wallet().importBackup(bytes)
                }
                Cards.changed(context)
                "Imported $added card(s)"
            }.getOrElse { "Import failed: ${it.message}" }
            snackbar.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My Cards") },
                actions = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Menu") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Add card grid widget") },
                            onClick = {
                                menuOpen = false
                                if (!pinCollectionWidget(context, selectedGroup)) {
                                    scope.launch { snackbar.showSnackbar("Long-press your home screen → Widgets → My Cards") }
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Export backup") },
                            onClick = { menuOpen = false; exportLauncher.launch("my-cards-backup.json") },
                        )
                        DropdownMenuItem(
                            text = { Text("Import backup") },
                            onClick = { menuOpen = false; importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onAdd(selectedGroup) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Add card") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (cards.isNotEmpty()) {
                GroupChips(
                    groups = groups,
                    selected = selectedGroup,
                    onSelect = { selectedGroup = it },
                    onLongPress = { optionsFor = it },
                    onAdd = { newGroupDialog = true },
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (cards.size > 6) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (cards.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No cards yet.\nTap “Add card” to scan your first loyalty card.",
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                val inGroup = if (selectedGroup == null) cards else cards.filter { it.groupId == selectedGroup }
                val shown = if (query.isBlank()) inGroup else inGroup.filter { it.name.contains(query.trim(), ignoreCase = true) }
                if (shown.isEmpty() && selectedGroup != null) {
                    Text(
                        "No cards in this group yet. Add one, or edit a card and pick this group.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(24.dp),
                    )
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shown, key = { it.id }) { card ->
                        CardFace(card, onClick = { onOpen(card.id) })
                    }
                }
            }
        }
    }

    if (newGroupDialog) {
        GroupNameDialog(
            title = "New group",
            initial = "",
            confirmLabel = "Create",
            onDismiss = { newGroupDialog = false },
            onConfirm = { name ->
                newGroupDialog = false
                scope.launch {
                    val g = withContext(Dispatchers.IO) { runCatching { context.wallet().addGroup(name) }.getOrNull() }
                    Cards.changed(context)
                    if (g != null) selectedGroup = g.id
                }
            },
        )
    }
    optionsFor?.let { g ->
        GroupOptionsDialog(
            group = g,
            onDismiss = { optionsFor = null },
            onAddWidget = {
                optionsFor = null
                if (!pinCollectionWidget(context, g.id)) {
                    scope.launch { snackbar.showSnackbar("Long-press your home screen → Widgets → My Cards") }
                }
            },
            onRename = { optionsFor = null; renaming = g },
            onDelete = {
                optionsFor = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { context.wallet().deleteGroup(g.id) } }
                    Cards.changed(context)
                }
            },
        )
    }
    renaming?.let { g ->
        GroupNameDialog(
            title = "Rename group",
            initial = g.name,
            confirmLabel = "Rename",
            onDismiss = { renaming = null },
            onConfirm = { name ->
                renaming = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { context.wallet().renameGroup(g.id, name) } }
                    Cards.changed(context)
                }
            },
        )
    }
}
