package dev.pcrm.notif

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import dev.pcrm.LogActivity
import dev.pcrm.MainActivity
import dev.pcrm.R
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Repo
import dev.pcrm.data.daysLate

/**
 * Long-press the app icon: Log contact, and the two people most overdue. Kept up to date as the data
 * changes, and only rewritten when who is in it changes.
 */
object Shortcuts {
    private var last: List<String>? = null

    suspend fun update(ctx: Context) {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        val repo = Repo.get(ctx)
        val now = System.currentTimeMillis()
        val tiers = repo.dao.tiersNow().associateBy { it.id }
        val people = repo.pendingNow(now)
            .filter { it.kind == PendingKind.REACH_OUT && it.person.tierId != null }
            .map { it.person to daysLate(it.person, tiers[it.person.tierId], now) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(2)
            .map { it.first }
        val key = people.map { "${it.id}:${it.name}" }
        if (key == last) return

        val log = ShortcutInfo.Builder(ctx, "log")
            .setShortLabel("Log contact")
            .setIcon(Icon.createWithResource(ctx, R.drawable.ic_s_edit))
            .setIntent(LogActivity.intent(ctx, null).setAction(Intent.ACTION_VIEW))
            .setRank(0)
            .build()
        val persons = people.mapIndexed { i, p ->
            ShortcutInfo.Builder(ctx, "p${p.id}")
                .setShortLabel(p.name.substringBefore(' '))
                .setLongLabel(p.name)
                .setIcon(Icon.createWithAdaptiveBitmap(initialsIcon(p.name)))
                .setIntent(
                    Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                        .setData(Uri.parse("pcrm://open/${p.id}/-1"))
                        .putExtra(MainActivity.EXTRA_PERSON, p.id)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                .setRank(i + 1)
                .build()
        }
        if (runCatching { sm.setDynamicShortcuts(listOf(log) + persons) }.getOrDefault(false)) last = key
    }

    /** The pages a home-screen shortcut can open (ShortcutPickerActivity). */
    enum class Page(val label: String, val glyph: Int, val tab: Int) {
        HOME("Home", R.drawable.ic_p_home, MainActivity.TAB_HOME),
        RECENT("Recent", R.drawable.ic_p_history, MainActivity.TAB_RECENT),
        TIERS("Tiers", R.drawable.ic_p_layers, MainActivity.TAB_TIERS),
        PEOPLE("People", R.drawable.ic_p_people, MainActivity.TAB_PEOPLE),
        LOG("Log contact", R.drawable.ic_s_edit, -1),
    }

    fun page(ctx: Context, page: Page): ShortcutInfo {
        val intent = if (page == Page.LOG) LogActivity.intent(ctx, null).setAction(Intent.ACTION_VIEW)
        else Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("pcrm://open/0/${page.tab}"))
            .putExtra(MainActivity.EXTRA_TAB, page.tab)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return ShortcutInfo.Builder(ctx, "page-${page.name.lowercase()}")
            .setShortLabel(page.label)
            .setIcon(Icon.createWithAdaptiveBitmap(pageBitmap(ctx, page)))
            .setIntent(intent)
            .build()
    }

    /** The page's icon on the same purple as the people's initials, sized for an adaptive icon. */
    fun pageBitmap(ctx: Context, page: Page): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFE8DEF8.toInt())
        val glyph = ctx.getDrawable(page.glyph)!!.mutate()
        glyph.setTint(0xFF4A4458.toInt())
        val g = 88
        glyph.setBounds((size - g) / 2, (size - g) / 2, (size + g) / 2, (size + g) / 2)
        glyph.draw(c)
        return bmp
    }

    /** Initials on the app's purple, sized for an adaptive icon (the middle two thirds show). */
    private fun initialsIcon(name: String): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFE8DEF8.toInt())
        val text = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF4A4458.toInt()
            textSize = 64f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        c.drawText(text, size / 2f, size / 2f - (paint.descent() + paint.ascent()) / 2, paint)
        return bmp
    }
}
