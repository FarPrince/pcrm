package dev.pcrm.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import dev.pcrm.SwipeAction
import dev.pcrm.SwipeDistance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's settings, kept in the "pcrm" preferences. Each one is Compose state (read [Pref.value] and the screen
 * follows it) and a [Pref.flow] for code outside the screens. Both follow every write to the preferences, whether
 * from Settings, a sync or a restore, so nothing reloads them by hand.
 */
class Settings private constructor(ctx: Context) {
    val prefs: SharedPreferences = ctx.getSharedPreferences("pcrm", Context.MODE_PRIVATE)
    private val all = ArrayList<Pref<*>>()

    inner class Pref<T>(
        val key: String,
        /** Kept in backups and sync; [synced] settings with a null default are removed when unset elsewhere. */
        val synced: Boolean,
        val default: T,
        private val read: SharedPreferences.() -> T,
        private val write: SharedPreferences.Editor.(T) -> Unit,
    ) {
        private val state = mutableStateOf(prefs.read())
        private val _flow = MutableStateFlow(state.value)
        val flow: StateFlow<T> = _flow.asStateFlow()

        var value: T
            get() = state.value
            set(v) {
                show(v)
                prefs.edit().apply { write(v) }.apply()
            }

        private fun show(v: T) {
            state.value = v
            _flow.value = v
        }

        internal fun reload() = show(prefs.read())

        init {
            all += this
        }
    }

    private fun bool(key: String, default: Boolean, synced: Boolean = true) =
        Pref(key, synced, default, { getBoolean(key, default) }, { putBoolean(key, it) })

    private fun text(key: String, default: String = "") =
        Pref(key, true, default, { getString(key, default) ?: default }, { putString(key, it) })

    private inline fun <reified E : Enum<E>> choice(key: String, default: E) =
        Pref(key, true, default, { enumValues<E>().firstOrNull { it.name == getString(key, null) } ?: default }, { putString(key, it.name) })

    /** Ask for the screen lock on opening the app. */
    val lock = bool("lock", true)
    /** What swiping each kind of row right and left does, and how far you swipe. */
    val swipes: Map<dev.pcrm.SwipeSpot, Pair<Pref<SwipeAction>, Pref<SwipeAction>>> =
        dev.pcrm.SwipeSpot.entries.associateWith { s -> choice(s.keys.first, s.right) to choice(s.keys.second, s.left) }
    /** The tier a "Put them in a tier" swipe on Sort into tiers uses, each way, by its uid (row ids differ between
     *  devices, and this setting syncs); empty until one is picked. */
    val sortTier: Pair<Pref<String>, Pref<String>> = text("swipeSortTierUidR") to text("swipeSortTierUidL")
    val swipeDistance = choice("swipeDistance", SwipeDistance.MEDIUM)
    /** Leave people without a tier out of Pending, except an "I need to reply" or a plan you added. */
    val tieredOnly = bool(TIERED_ONLY, false)
    /** Log SMS, WhatsApp and Instagram messages by themselves. Off, only calls are (the phone's, WhatsApp's and Instagram's). */
    val detectMessages = bool("detectMessages", true)
    /** Whether events you add in the calendar yourself are picked up as plans. */
    val calendarPickUp = bool("cal_pick_up", true)
    /** Black backgrounds in dark mode, for OLED screens and black themes; per device, so not synced. */
    val pureBlack = bool("pureBlack", false, synced = false)

    // How often each person was picked in a contact picker, so the people you pick most come first. Per device.
    private val pickPrefs = ctx.getSharedPreferences("pcrm_picks", Context.MODE_PRIVATE)
    private val picks = mutableStateMapOf<Long, Int>().apply {
        pickPrefs.all.forEach { (k, v) -> val id = k.toLongOrNull(); if (id != null && v is Int) put(id, v) }
    }

    fun picked(id: Long) {
        val n = (picks[id] ?: 0) + 1
        picks[id] = n
        pickPrefs.edit().putInt(id.toString(), n).apply()
    }

    /** [people] with the ones picked most first; the rest keep their order. */
    fun byPicks(people: List<Person>): List<Person> = people.sortedByDescending { picks[it.id] ?: 0 }

    /** The settings that travel with backups and sync. */
    val synced: List<Pref<*>> get() = all.filter { it.synced }

    // Held here: the preferences keep only a weak reference to their listeners.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null) all.forEach { it.reload() } else all.firstOrNull { it.key == key }?.reload()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        @Volatile
        private var instance: Settings? = null

        fun get(ctx: Context): Settings =
            instance ?: synchronized(this) { instance ?: Settings(ctx.applicationContext).also { instance = it } }
    }
}
