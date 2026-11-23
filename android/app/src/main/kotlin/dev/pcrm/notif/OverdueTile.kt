package dev.pcrm.notif

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.pcrm.MainActivity
import dev.pcrm.R
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Repo
import dev.pcrm.data.daysLate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A Quick Settings tile: how many people are overdue and who, and a tap opens Home. Names only. */
class OverdueTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val names = withContext(Dispatchers.IO) {
                runCatching {
                    val repo = Repo.get(this@OverdueTile)
                    val now = System.currentTimeMillis()
                    val tiers = repo.dao.tiersNow().associateBy { it.id }
                    repo.pendingNow(now)
                        .filter { it.kind == PendingKind.REACH_OUT && it.person.tierId != null }
                        .map { it.person to daysLate(it.person, tiers[it.person.tierId], now) }
                        .filter { it.second > 0 }
                        .sortedByDescending { it.second }
                        .map { it.first.name.substringBefore(' ') }
                }.getOrDefault(emptyList())
            }
            val tile = qsTile ?: return@launch
            tile.icon = Icon.createWithResource(this@OverdueTile, R.drawable.ic_w_bell)
            tile.label = if (names.isEmpty()) "No one overdue" else "${names.size} overdue"
            tile.subtitle = names.take(3).joinToString(", ").ifEmpty { "PCRM" }
            tile.state = if (names.isEmpty()) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val open = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
