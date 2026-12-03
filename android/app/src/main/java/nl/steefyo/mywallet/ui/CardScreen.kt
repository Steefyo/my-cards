package nl.steefyo.mywallet.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.steefyo.mywallet.Cards
import nl.steefyo.mywallet.Shortcuts
import nl.steefyo.mywallet.core.Card
import nl.steefyo.mywallet.core.CodeFormat
import nl.steefyo.mywallet.wallet
import nl.steefyo.mywallet.widget.pinCardWidget

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(id: Long, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by Cards.all.collectAsState()
    var card by remember { mutableStateOf<Card?>(null) }

    LaunchedEffect(id, all) {
        card = withContext(Dispatchers.IO) { runCatching { context.wallet().getCard(id) }.getOrNull() }
    }
    LaunchedEffect(id) {
        withContext(Dispatchers.IO) { runCatching { context.wallet().markUsed(id) } }
        Shortcuts.update(context)
    }
    MaxBrightness()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(card?.let { displayName(it.name) } ?: "") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    card?.let { c ->
                        IconButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { context.wallet().setFavorite(c.id, !c.favorite) }
                                Cards.changed(context)
                            }
                        }) {
                            Icon(
                                if (c.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                if (c.favorite) "Remove from favourites" else "Add to favourites",
                            )
                        }
                        IconButton(onClick = { onEdit(c.id) }) { Icon(Icons.Filled.Edit, "Edit") }
                    }
                },
            )
        },
    ) { padding ->
        val c = card ?: return@Scaffold
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            CardFace(c, Modifier.fillMaxWidth(0.7f))

            Surface(
                color = Color.White,
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (c.format != CodeFormat.NONE) BarcodeView(c.number, c.format)
                    Text(
                        c.number,
                        color = Color.Black,
                        fontFamily = FontFamily.Monospace,
                        fontSize = if (c.format == CodeFormat.NONE) 30.sp else 20.sp,
                        letterSpacing = 2.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (c.note.isNotBlank()) {
                Text(c.note, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
            }

            FilledTonalButton(onClick = {
                if (!pinCardWidget(context, c.id)) {
                    Toast.makeText(context, "Long-press your home screen → Widgets → My Wallet", Toast.LENGTH_LONG).show()
                }
            }) { Text("Put this card on home screen") }
        }
    }
}
