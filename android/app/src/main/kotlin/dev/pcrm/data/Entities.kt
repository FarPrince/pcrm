package dev.pcrm.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/** Id that stays the same on the phone and the computer; Room's numeric ids are local to one device. */
fun newUid(): String = UUID.randomUUID().toString().replace("-", "").take(20)

/** How a contact happened. Stored by name. */
enum class Channel(val label: String) {
    CALL("Call"), SMS("Messages"), WHATSAPP("WhatsApp"), INSTAGRAM("Instagram"),
    IN_PERSON("In person"), OTHER("Other")
}

/** OUT = you contacted them. IN = they contacted you. MISSED = a call you did not answer. */
enum class Direction { OUT, IN, MISSED }

/** Where the record came from. TAP = you opened the chat from this app. */
enum class Source { CALL_LOG, SMS_LOG, NOTIFICATION, TAP, MANUAL }

@Entity(indices = [Index("lookupKey", unique = true), Index("tierId"), Index("uid", unique = true)])
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    /** Android contacts lookup key; null for people created only in this app. */
    val lookupKey: String? = null,
    val name: String,
    /** Nickname from the phone contact; searched alongside the name. */
    val nickname: String = "",
    val photoUri: String? = null,
    val tierId: Long? = null,
    /** Queue order inside a tier: lowest first. Set to the contact time when you contact them. */
    val queueStamp: Long = 0,
    /** Last time you contacted them (outgoing only). */
    val lastContactAt: Long? = null,
    val lastChannel: Channel? = null,
    /** Their Instagram usernames as stored and synced, comma-separated; read and change it through [igUsernames]. */
    val igUsername: String? = null,
    val note: String = "",
    val nextTime: String = "",
    /** Birthday from the phone contact: "yyyy-MM-dd", or "MM-dd" when the contact has no year. */
    val birthday: String? = null,
    /** Other dates from the phone contact (anniversary and so on), one "date label" line each. See [personDates]. */
    val dates: String = "",
    /** Days between contacts for this person only: null follows the tier, 0 turns their reminders off. */
    val cadenceDays: Int? = null,
    /** No "reach out" reminder for them before this time. */
    val pausedUntil: Long = 0,
    /** Someone you chose not to sort into a tier: left out of "people without a tier" and of reminders. */
    val skipped: Boolean = false,
    /** When they were put in their tier. Someone never contacted becomes due one cadence after this. */
    val tieredAt: Long = 0,
    /** Days between contacts as it has actually been lately; null when there is too little history. See [rhythmDays]. Worked out on each device, not synced. */
    val rhythmDays: Int? = null,
)

/** [Person.cadenceDays] value for "remind me when it has been longer than usual for us". */
const val CADENCE_AUTO = -1

enum class PlanKind(val label: String) { CALL("Call"), HANGOUT("Hangout") }

/** OPEN = planned or waiting for "did it happen?". DONE = it happened. NO = cancelled, did not happen, or not about this person. */
enum class PlanState { OPEN, DONE, NO }

/** A call or hangout you planned with someone, kept in step with an event in the phone's calendar. */
@Entity(indices = [Index("personId"), Index("uid", unique = true)])
data class Plan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    val personId: Long,
    val kind: PlanKind,
    val at: Long,
    val endAt: Long,
    /** The calendar event's title, e.g. "Call Hana". */
    val title: String,
    val state: PlanState = PlanState.OPEN,
    /** True when this app (or the desktop) made the plan, so the calendar event is the app's to write and remove. */
    val ours: Boolean = true,
    /** The event in this phone's calendar; ids differ between devices, so it is not synced. */
    val eventId: Long? = null,
)

enum class NudgeKind(val label: String) { CALL("Call"), MESSAGE("Message") }

/**
 * "Remind me to call or message someone": a notification this phone sends at [at], with your own [note].
 * [done] once it has been sent, so it is not sent twice.
 */
@Entity(indices = [Index("personId"), Index("uid", unique = true)])
data class Nudge(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    val personId: Long,
    val kind: NudgeKind,
    val at: Long,
    val note: String = "",
    val done: Boolean = false,
)

@Entity(indices = [Index("personId"), Index("suffix")])
data class Phone(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val personId: Long,
    val number: String,
    /** Last digits of the number, used to match calls and messages. See [numberSuffix]. */
    val suffix: String,
    val label: String = "",
)

@Entity(indices = [Index("uid", unique = true)])
data class Tier(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    val name: String,
    /** Days between contacts; 0 means no cadence. */
    val cadenceDays: Int = 0,
    val color: Int = 0,
    val sort: Int = 0,
)

/** Metadata only: who, when, channel. Message text is never stored. */
@Entity(indices = [Index("personId"), Index("accountId"), Index("at"), Index("extKey", unique = true), Index("uid", unique = true)])
data class Interaction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    val personId: Long? = null,
    val accountId: Long? = null,
    val channel: Channel,
    val direction: Direction,
    val at: Long,
    val source: Source,
    /** Dedupe key for imported records, e.g. "call:123". Null for taps and manual logs. */
    val extKey: String? = null,
    /** How long a call lasted, in seconds: from the call log, or how long a WhatsApp or Instagram call's notification showed. */
    val durationSec: Long? = null,
)

/** A WhatsApp or Instagram sender as seen in notifications, optionally linked to a person. */
@Entity(indices = [Index(value = ["channel", "displayName"], unique = true), Index("personId"), Index("uid", unique = true)])
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    val channel: Channel,
    val displayName: String,
    val personId: Long? = null,
    val isGroup: Boolean = false,
    /** For groups: count activity anyway. For single chats: true means "never ask me to match this". */
    val ignored: Boolean = false,
    val lastAt: Long = 0,
    val count: Int = 0,
)

/** PLAN = a planned call or hangout whose time has passed: "did it happen?". */
enum class PendingKind { CALL_BACK, TEXT_BACK, REACH_OUT, BIRTHDAY, DATE, PLAN }

/** Dismiss and snooze marks for the derived Pending list. */
@Entity(primaryKeys = ["personId", "kind", "ref"])
data class PendingMark(
    val personId: Long,
    val kind: PendingKind,
    val dismissedAt: Long = 0,
    val snoozeUntil: Long = 0,
    /** For DATE: which date, as "MM-dd", so each date is cleared on its own. Empty for the other kinds. */
    val ref: String = "",
)

/** Sync bookkeeping: the last value, time and device seen for every field of every synced record. */
@Entity
data class SyncRow(
    @PrimaryKey val id: String,
    val json: String,
)

/** Changes waiting to be uploaded to GitHub, one change-file line each. */
@Entity
data class Outbox(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val line: String,
)
