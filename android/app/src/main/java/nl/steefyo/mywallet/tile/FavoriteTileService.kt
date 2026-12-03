package nl.steefyo.mywallet.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import nl.steefyo.mywallet.MainActivity
import nl.steefyo.mywallet.core.Card
import nl.steefyo.mywallet.wallet

/** Quick Settings tile: opens your favourite (or most used) card. */
class FavoriteTileService : TileService() {

    private fun pick(): Card? = runCatching {
        val w = wallet()
        w.listCards().firstOrNull { it.favorite } ?: w.mostUsedCards(1u).firstOrNull()
    }.getOrNull()

    override fun onStartListening() {
        super.onStartListening()
        val card = pick()
        qsTile?.apply {
            label = card?.name?.ifBlank { "Card" } ?: "My Wallet"
            subtitle = if (card != null) "Show card" else "No cards yet"
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val card = pick()
        val intent = card?.let { MainActivity.cardIntent(this, it.id) }
            ?: Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
