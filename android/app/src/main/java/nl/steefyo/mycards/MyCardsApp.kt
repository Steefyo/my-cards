package nl.steefyo.mycards

import android.app.Application
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import nl.steefyo.mycards.core.Card
import nl.steefyo.mycards.core.CardGroup
import nl.steefyo.mycards.core.ScanResult
import nl.steefyo.mycards.core.Wallet
import nl.steefyo.mycards.widget.WidgetSync
import java.io.File

class MyCardsApp : Application() {
    /** The Rust wallet. Lives in the app's private storage; nothing leaves the phone. */
    val wallet: Wallet by lazy { Wallet.open(File(filesDir, "wallet").absolutePath) }
}

fun Context.wallet(): Wallet = (applicationContext as MyCardsApp).wallet

/** In-memory list of cards the screens observe. */
object Cards {
    private val _all = MutableStateFlow<List<Card>>(emptyList())
    val all: StateFlow<List<Card>> = _all
    private val _groups = MutableStateFlow<List<CardGroup>>(emptyList())
    val groups: StateFlow<List<CardGroup>> = _groups

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        _all.value = runCatching { context.wallet().listCards() }.getOrDefault(emptyList())
        _groups.value = runCatching { context.wallet().listGroups() }.getOrDefault(emptyList())
    }

    /** Call after any change: refreshes the list, widgets and launcher shortcuts. */
    suspend fun changed(context: Context) {
        refresh(context)
        WidgetSync.refreshAll(context)
        Shortcuts.update(context)
    }
}

/** Hand-off from the scan screen back to the edit screen. */
object Drafts {
    var pendingScan: ScanResult? = null

    /** The photo taken with the shutter button, offered as card image. */
    var pendingPhoto: ByteArray? = null

    /** Screenshot workflow only: an image to open the cropper with. */
    var pendingCropSource: String? = null
}
