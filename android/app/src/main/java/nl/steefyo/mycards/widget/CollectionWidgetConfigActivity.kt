package nl.steefyo.mycards.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import nl.steefyo.mycards.Cards
import nl.steefyo.mycards.ui.CardFace
import nl.steefyo.mycards.ui.CardsTheme

/** Settings for a card grid widget: which group, cards per row, title bar. */
class CollectionWidgetConfigActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appWidgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        setResult(Activity.RESULT_CANCELED, result)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            CardsTheme {
                val cards by Cards.all.collectAsState()
                val groups by Cards.groups.collectAsState()
                var group by rememberSaveable { mutableStateOf<Long?>(null) }
                var columns by rememberSaveable { mutableIntStateOf(0) }
                var header by rememberSaveable { mutableStateOf(true) }
                var loaded by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    Cards.refresh(this@CollectionWidgetConfigActivity)
                    if (!loaded) {
                        // Reconfiguring: start from the widget's current settings.
                        runCatching {
                            val glanceId = GlanceAppWidgetManager(this@CollectionWidgetConfigActivity).getGlanceIdBy(appWidgetId)
                            val prefs: Preferences = getAppWidgetState(this@CollectionWidgetConfigActivity, PreferencesGlanceStateDefinition, glanceId)
                            group = prefs[GROUP_KEY]?.takeIf { it >= 0 }
                            columns = prefs[COLUMNS_KEY] ?: 0
                            header = prefs[HEADER_KEY] ?: true
                        }
                        loaded = true
                    }
                }

                Scaffold(topBar = { TopAppBar(title = { Text("Card grid widget") }) }) { padding ->
                    Column(
                        Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // ---- Preview
                        val shown = if (group == null) cards else cards.filter { it.groupId == group }
                        val previewColumns = if (columns == 0) 3 else columns
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(if (header) 10.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (header) {
                                    Text(
                                        groups.firstOrNull { it.id == group }?.name ?: "My Cards",
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                }
                                if (shown.isEmpty()) {
                                    Text("No cards in this group yet", modifier = Modifier.padding(12.dp))
                                }
                                shown.take(previewColumns * 2).chunked(previewColumns).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { CardFace(it, Modifier.weight(1f)) }
                                        repeat(previewColumns - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }

                        Text("Show", style = MaterialTheme.typography.titleMedium)
                        val options = listOf<Pair<Long?, String>>(null to "All cards") + groups.map { it.id to it.name }
                        options.forEach { (id, label) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = group == id, onClick = { group = id }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = group == id, onClick = { group = id })
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (groups.isEmpty()) {
                            Text(
                                "Tip: make groups in the app (the chips above your cards) to give each its own widget.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        Text("Cards per row", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "Auto", 2 to "2", 3 to "3", 4 to "4").forEach { (n, label) ->
                                FilterChip(selected = columns == n, onClick = { columns = n }, label = { Text(label) })
                            }
                        }
                        Text(
                            "Auto fits as many as the widget's width allows. Resize the widget on your home screen to change it.",
                            style = MaterialTheme.typography.bodySmall,
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Title bar", modifier = Modifier.weight(1f))
                            Switch(checked = header, onCheckedChange = { header = it })
                        }

                        Button(
                            onClick = {
                                lifecycleScope.launch {
                                    runCatching { configureCollection(applicationContext, appWidgetId, group, columns, header) }
                                    setResult(Activity.RESULT_OK, result)
                                    finish()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Done") }
                    }
                }
            }
        }
    }
}
