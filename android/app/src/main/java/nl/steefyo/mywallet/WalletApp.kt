package nl.steefyo.mywallet

import android.app.Application
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import nl.steefyo.mywallet.core.Card
import nl.steefyo.mywallet.core.ScanResult
import nl.steefyo.mywallet.core.Wallet
import nl.steefyo.mywallet.widget.WidgetSync
import java.io.File

class WalletApp : Application() {
    /** The Rust wallet. Lives in the app's private storage; nothing leaves the phone. */
    val wallet: Wallet by lazy { Wallet.open(File(filesDir, "wallet").absolutePath) }
}

fun Context.wallet(): Wallet = (applicationContext as WalletApp).wallet

/** In-memory list of cards the screens observe. */
object Cards {
    private val _all = MutableStateFlow<List<Card>>(emptyList())
    val all: StateFlow<List<Card>> = _all

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        _all.value = runCatching { context.wallet().listCards() }.getOrDefault(emptyList())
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
}
