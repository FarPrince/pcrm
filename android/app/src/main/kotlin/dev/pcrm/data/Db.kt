package dev.pcrm.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/** Calls the phone logged as incoming were answered; "I need to reply" entries are typed in, so they never count. */
/** A call you answered: from the phone's call log, or a WhatsApp or Instagram call seen through its notification. */
const val ANSWERED = "(direction = 'IN' AND channel = 'CALL' AND source IN ('CALL_LOG', 'NOTIFICATION'))"

/** What counts as being in touch: anything outgoing, or a call you answered. It moves the person to the end of the queue. */
const val CONTACT = "(direction = 'OUT' OR $ANSWERED)"

/** Sets each person's last-contact fields from their newest contact; add a WHERE to limit it. */
const val RECOMPUTE_LAST = """UPDATE Person SET
       lastContactAt = (SELECT MAX(at) FROM Interaction WHERE personId = Person.id AND $CONTACT),
       queueStamp = COALESCE((SELECT MAX(at) FROM Interaction WHERE personId = Person.id AND $CONTACT), 0),
       lastChannel = (SELECT channel FROM Interaction WHERE personId = Person.id AND $CONTACT ORDER BY at DESC LIMIT 1)"""

/** An interaction joined with the name to show for it. */
data class InteractionRow(
    val id: Long,
    val personId: Long?,
    val accountId: Long?,
    val channel: Channel,
    val direction: Direction,
    val at: Long,
    val source: Source,
    val personName: String?,
    val accountName: String?,
    val durationSec: Long? = null,
)

data class LatestRow(
    val personId: Long,
    @ColumnInfo(name = "lastOut") val lastOut: Long?,
    @ColumnInfo(name = "lastAnsweredCall") val lastAnsweredCall: Long?,
    @ColumnInfo(name = "lastMissed") val lastMissed: Long?,
    @ColumnInfo(name = "lastTextIn") val lastTextIn: Long?,
    @ColumnInfo(name = "lastManualIn") val lastManualIn: Long? = null,
)

data class TextInRow(val personId: Long, val channel: Channel, val at: Long)

/** Each person's newest times, from [AppDao.latest] and the channel of their newest text from [AppDao.lastTextChannels]. */
fun latestByPerson(rows: List<LatestRow>, channels: List<TextInRow>): Map<Long, Latest> {
    val ch = channels.associate { it.personId to it.channel }
    return rows.associate { it.personId to Latest(it.personId, it.lastOut, it.lastAnsweredCall, it.lastMissed, it.lastTextIn, ch[it.personId], it.lastManualIn) }
}

data class TalkRow(val personId: Long, val at: Long)

@Dao
interface PcrmDao {
    // People
    @Query("SELECT * FROM Person ORDER BY name COLLATE NOCASE")
    fun people(): Flow<List<Person>>

    @Query("SELECT * FROM Person")
    suspend fun peopleNow(): List<Person>

    @Query("SELECT * FROM Person WHERE id = :id")
    fun person(id: Long): Flow<Person?>

    @Query("SELECT * FROM Person WHERE id = :id")
    suspend fun personNow(id: Long): Person?

    @Query("SELECT * FROM Person WHERE lookupKey = :key")
    suspend fun personByLookup(key: String): Person?

    @Query("SELECT * FROM Person WHERE name = :name COLLATE NOCASE")
    suspend fun peopleNamed(name: String): List<Person>

    @Insert
    suspend fun insert(p: Person): Long

    @Update
    suspend fun update(p: Person)

    @Query("UPDATE Person SET tierId = NULL WHERE tierId = :tierId")
    suspend fun clearTier(tierId: Long)

    @Query("SELECT * FROM Person WHERE uid = :uid")
    suspend fun personByUid(uid: String): Person?

    @Query("UPDATE Person SET uid = :uid WHERE id = :id")
    suspend fun setPersonUid(id: Long, uid: String)

    @Query("UPDATE Person SET lookupKey = :key WHERE id = :id")
    suspend fun setLookup(id: Long, key: String?)

    // Merging a second copy of someone into the first: everything that points at [from] moves to [into].
    @Query("UPDATE Phone SET personId = :into WHERE personId = :from AND suffix NOT IN (SELECT suffix FROM Phone WHERE personId = :into)")
    suspend fun movePhones(from: Long, into: Long)

    @Query("UPDATE Interaction SET personId = :into WHERE personId = :from")
    suspend fun moveInteractions(from: Long, into: Long)

    @Query("UPDATE Plan SET personId = :into WHERE personId = :from")
    suspend fun movePlans(from: Long, into: Long)

    @Query("UPDATE Nudge SET personId = :into WHERE personId = :from")
    suspend fun moveNudges(from: Long, into: Long)

    @Query("UPDATE Account SET personId = :into WHERE personId = :from")
    suspend fun moveAccounts(from: Long, into: Long)

    @Query("UPDATE OR IGNORE PendingMark SET personId = :into WHERE personId = :from")
    suspend fun moveMarks(from: Long, into: Long)

    @Query("DELETE FROM PendingMark WHERE personId = :personId")
    suspend fun deleteMarks(personId: Long)

    @Query("DELETE FROM Person WHERE id = :id")
    suspend fun deletePerson(id: Long)

    /**
     * Folds the rows of person [from] into [into] and removes [from]: every table in [PERSON_TABLES] is handled here,
     * and a test fails if a table with a personId column is added without being listed.
     */
    @Transaction
    suspend fun movePerson(from: Long, into: Long) {
        moveInteractions(from, into)
        movePlans(from, into)
        moveNudges(from, into)
        moveAccounts(from, into)
        moveMarks(from, into)
        deleteMarks(from) // the ones [into] already had its own of
        deletePhones(from) // numbers come from the phone's contact, which now belongs to [into]
        deletePerson(from)
    }

    /** Last-contact fields always follow the newest contact (outgoing, or an answered call), so they survive undo, delete and sync. */
    @Query(
        "$RECOMPUTE_LAST WHERE id = :personId"
    )
    suspend fun recomputeLast(personId: Long)

    @Query(
        RECOMPUTE_LAST
    )
    suspend fun recomputeAllLast()

    // Phones
    @Query("SELECT * FROM Phone")
    fun phones(): Flow<List<Phone>>

    @Query("SELECT * FROM Phone WHERE personId = :personId")
    fun phonesOf(personId: Long): Flow<List<Phone>>

    @Query("SELECT * FROM Phone")
    suspend fun phonesNow(): List<Phone>

    @Query("DELETE FROM Phone WHERE personId = :personId")
    suspend fun deletePhones(personId: Long)

    @Insert
    suspend fun insertPhones(p: List<Phone>)

    // Tiers
    @Query("SELECT * FROM Tier ORDER BY sort, id")
    fun tiers(): Flow<List<Tier>>

    @Query("SELECT COUNT(*) FROM Tier")
    suspend fun tierCount(): Int

    @Query("SELECT * FROM Tier ORDER BY sort, id")
    suspend fun tiersNow(): List<Tier>

    @Query("SELECT * FROM Tier WHERE uid = :uid")
    suspend fun tierByUid(uid: String): Tier?

    @Query("UPDATE Tier SET uid = :uid WHERE id = :id")
    suspend fun setTierUid(id: Long, uid: String)

    @Upsert
    suspend fun upsert(t: Tier): Long

    @Delete
    suspend fun delete(t: Tier)

    // Interactions
    @Query(
        """SELECT i.id, i.personId, i.accountId, i.channel, i.direction, i.at, i.source,
                  p.name AS personName, a.displayName AS accountName, i.durationSec
           FROM Interaction i
           LEFT JOIN Person p ON p.id = i.personId
           LEFT JOIN Account a ON a.id = i.accountId
           ORDER BY i.at DESC LIMIT :limit"""
    )
    fun recent(limit: Int): Flow<List<InteractionRow>>

    @Query("SELECT * FROM Interaction WHERE personId = :personId ORDER BY at DESC LIMIT 100")
    fun history(personId: Long): Flow<List<Interaction>>

    @Query(
        """SELECT personId,
                  MAX(CASE WHEN $CONTACT THEN at END) AS lastOut,
                  MAX(CASE WHEN $ANSWERED THEN at END) AS lastAnsweredCall,
                  MAX(CASE WHEN direction = 'MISSED' THEN at END) AS lastMissed,
                  MAX(CASE WHEN direction = 'IN' AND NOT $ANSWERED THEN at END) AS lastTextIn,
                  MAX(CASE WHEN direction = 'IN' AND source = 'MANUAL' THEN at END) AS lastManualIn
           FROM Interaction WHERE personId IS NOT NULL GROUP BY personId"""
    )
    fun latest(): Flow<List<LatestRow>>

    /** Channel of each person's newest incoming message (SQLite takes the bare column from the MAX row). */
    @Query(
        """SELECT personId, channel, MAX(at) AS at FROM Interaction
           WHERE personId IS NOT NULL AND direction = 'IN' AND NOT $ANSWERED GROUP BY personId"""
    )
    fun lastTextChannels(): Flow<List<TextInRow>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(i: Interaction): Long

    @Query("DELETE FROM Interaction WHERE id = :id")
    suspend fun deleteInteraction(id: Long)

    @Query("SELECT * FROM Interaction WHERE id = :id")
    suspend fun interactionNow(id: Long): Interaction?

    /** What the app logged by itself (call log, SMS, WhatsApp and Instagram notifications) after [afterId], for "is this right?". */
    @Query("SELECT * FROM Interaction WHERE id > :afterId AND personId IS NOT NULL AND source IN ('CALL_LOG', 'SMS_LOG', 'NOTIFICATION') ORDER BY id")
    suspend fun autoSince(afterId: Long): List<Interaction>

    @Query("SELECT IFNULL(MAX(id), 0) FROM Interaction")
    suspend fun maxInteractionId(): Long

    @Query("SELECT * FROM Interaction")
    suspend fun interactionsNow(): List<Interaction>

    @Query("SELECT * FROM Interaction WHERE uid = :uid")
    suspend fun interactionByUid(uid: String): Interaction?

    @Query("SELECT * FROM Interaction WHERE extKey = :extKey")
    suspend fun interactionByExt(extKey: String): Interaction?

    @Query("UPDATE Interaction SET uid = :uid WHERE id = :id")
    suspend fun setInteractionUid(id: Long, uid: String)

    @Query("UPDATE Interaction SET personId = :personId WHERE id = :id")
    suspend fun setInteractionPerson(id: Long, personId: Long?)

    @Query("SELECT COUNT(*) FROM Interaction")
    suspend fun interactionCount(): Int

    @Query("UPDATE Interaction SET personId = :personId WHERE accountId = :accountId")
    suspend fun assignAccountInteractions(accountId: Long, personId: Long?)

    // Accounts
    @Query("SELECT * FROM Account ORDER BY lastAt DESC")
    fun accounts(): Flow<List<Account>>

    @Query("SELECT * FROM Account WHERE channel = :channel AND displayName = :name")
    suspend fun account(channel: Channel, name: String): Account?

    @Query("SELECT * FROM Account WHERE id = :id")
    suspend fun accountNow(id: Long): Account?

    @Query("SELECT * FROM Account")
    suspend fun accountsNow(): List<Account>

    @Query("SELECT * FROM Account WHERE uid = :uid")
    suspend fun accountByUid(uid: String): Account?

    @Query("UPDATE Account SET uid = :uid WHERE id = :id")
    suspend fun setAccountUid(id: Long, uid: String)

    @Insert
    suspend fun insert(a: Account): Long

    @Update
    suspend fun update(a: Account)

    // Pending marks
    @Query("SELECT * FROM PendingMark")
    fun marks(): Flow<List<PendingMark>>

    @Query("SELECT * FROM PendingMark WHERE personId = :personId AND kind = :kind AND ref = :ref")
    suspend fun mark(personId: Long, kind: PendingKind, ref: String): PendingMark?

    @Query("SELECT * FROM PendingMark")
    suspend fun marksNow(): List<PendingMark>

    @Query("SELECT * FROM Interaction WHERE personId IS NOT NULL AND channel = 'CALL' AND direction != 'MISSED' AND at > :since ORDER BY at DESC")
    suspend fun callsSince(since: Long): List<Interaction>

    @Upsert
    suspend fun upsert(m: PendingMark)

    // Plans
    @Query("SELECT * FROM `Plan` ORDER BY at")
    fun plans(): Flow<List<Plan>>

    @Query("SELECT * FROM `Plan`")
    suspend fun plansNow(): List<Plan>

    @Query("SELECT * FROM `Plan` WHERE id = :id")
    suspend fun planNow(id: Long): Plan?

    @Query("SELECT * FROM `Plan` WHERE uid = :uid")
    suspend fun planByUid(uid: String): Plan?

    @Insert
    suspend fun insert(p: Plan): Long

    // Reminders you set yourself
    @Query("SELECT * FROM Nudge ORDER BY at")
    fun nudges(): Flow<List<Nudge>>

    @Query("SELECT * FROM Nudge")
    suspend fun nudgesNow(): List<Nudge>

    @Query("SELECT * FROM Nudge WHERE done = 0")
    suspend fun nudgesPendingNow(): List<Nudge>

    @Query("SELECT * FROM Nudge WHERE id = :id")
    suspend fun nudgeNow(id: Long): Nudge?

    @Query("SELECT * FROM Nudge WHERE uid = :uid")
    suspend fun nudgeByUid(uid: String): Nudge?

    @Upsert
    suspend fun upsert(n: Nudge): Long

    @Delete
    suspend fun delete(n: Nudge)

    @Update
    suspend fun update(p: Plan)

    /** Whether you rang them or took their call between these times. */
    @Query("SELECT COUNT(*) FROM Interaction WHERE personId = :personId AND channel = 'CALL' AND direction != 'MISSED' AND at BETWEEN :from AND :to")
    suspend fun callsBetween(personId: Long, from: Long, to: Long): Int

    /** Every time you contacted someone or took their call, for working out how often you talk. */
    @Query("SELECT personId, at FROM Interaction WHERE personId IS NOT NULL AND at > :since AND $CONTACT")
    suspend fun talkTimes(since: Long): List<TalkRow>

    /** Every call or message either way that was not missed, with people not in a tier, for suggesting one. */
    @Query(
        """SELECT i.personId, i.at FROM Interaction i JOIN Person p ON p.id = i.personId
           WHERE p.tierId IS NULL AND NOT p.skipped AND i.at > :since AND i.direction != 'MISSED'"""
    )
    suspend fun untieredTouchTimes(since: Long): List<TalkRow>

    @Query("UPDATE Person SET rhythmDays = :days WHERE id = :id")
    suspend fun setRhythm(id: Long, days: Int?)

    // Sync bookkeeping
    @Query("SELECT * FROM SyncRow")
    suspend fun syncRows(): List<SyncRow>

    @Upsert
    suspend fun upsertSync(rows: List<SyncRow>)

    @Insert
    suspend fun addOutbox(rows: List<Outbox>)

    @Query("SELECT * FROM Outbox ORDER BY id LIMIT :limit")
    suspend fun outbox(limit: Int): List<Outbox>

    @Query("DELETE FROM Outbox WHERE id <= :upTo")
    suspend fun clearOutbox(upTo: Long)

    @Query("DELETE FROM Outbox")
    suspend fun clearOutbox()

    @Query("SELECT COUNT(*) FROM Outbox")
    suspend fun outboxCount(): Int
}

/** The tables that point at a person, all handled by [PcrmDao.movePerson]. */
internal val PERSON_TABLES = setOf("Interaction", "Plan", "Nudge", "Account", "PendingMark", "Phone")

@Database(
    entities = [Person::class, Phone::class, Tier::class, Interaction::class, Account::class, PendingMark::class, SyncRow::class, Outbox::class, Plan::class, Nudge::class],
    version = 10,
    exportSchema = false,
)
abstract class PcrmDb : RoomDatabase() {
    abstract fun dao(): PcrmDao

    companion object {
        @Volatile
        private var instance: PcrmDb? = null

        fun get(ctx: Context): PcrmDb = instance ?: synchronized(this) {
            instance ?: run {
                System.loadLibrary("sqlcipher")
                Room.databaseBuilder(ctx.applicationContext, PcrmDb::class.java, "pcrm-enc.db")
                    .openHelperFactory(SupportOpenHelperFactory(DbKey.get(ctx.applicationContext)))
                    .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE Person ADD COLUMN dates TEXT NOT NULL DEFAULT ''")
                        }
                    }, object : androidx.room.migration.Migration(2, 3) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE PendingMark_new (personId INTEGER NOT NULL, kind TEXT NOT NULL, dismissedAt INTEGER NOT NULL, snoozeUntil INTEGER NOT NULL, ref TEXT NOT NULL, PRIMARY KEY(personId, kind, ref))")
                            db.execSQL("INSERT INTO PendingMark_new SELECT personId, kind, dismissedAt, snoozeUntil, '' FROM PendingMark WHERE kind != 'DATE'")
                            db.execSQL("DROP TABLE PendingMark")
                            db.execSQL("ALTER TABLE PendingMark_new RENAME TO PendingMark")
                        }
                    }, object : androidx.room.migration.Migration(3, 4) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS Outbox (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, line TEXT NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(4, 5) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE Person ADD COLUMN cadenceDays INTEGER")
                            db.execSQL("ALTER TABLE Person ADD COLUMN pausedUntil INTEGER NOT NULL DEFAULT 0")
                            db.execSQL("ALTER TABLE Person ADD COLUMN skipped INTEGER NOT NULL DEFAULT 0")
                            db.execSQL("ALTER TABLE Person ADD COLUMN tieredAt INTEGER NOT NULL DEFAULT 0")
                            // People already in a tier but never contacted get one cadence from today before they count as late.
                            db.execSQL("UPDATE Person SET tieredAt = ${System.currentTimeMillis()} WHERE tierId IS NOT NULL AND lastContactAt IS NULL")
                        }
                    }, object : androidx.room.migration.Migration(5, 6) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE Person ADD COLUMN rhythmDays INTEGER")
                            db.execSQL("CREATE TABLE IF NOT EXISTS `Plan` (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, uid TEXT NOT NULL, personId INTEGER NOT NULL, kind TEXT NOT NULL, at INTEGER NOT NULL, endAt INTEGER NOT NULL, title TEXT NOT NULL, state TEXT NOT NULL, ours INTEGER NOT NULL, eventId INTEGER)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS index_Plan_personId ON `Plan` (personId)")
                            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_Plan_uid ON `Plan` (uid)")
                        }
                    }, object : androidx.room.migration.Migration(6, 7) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            // Answered calls now count as contact too; work last contact out again for everyone.
                            db.execSQL(RECOMPUTE_LAST)
                        }
                    }, object : androidx.room.migration.Migration(7, 8) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE Person ADD COLUMN nickname TEXT NOT NULL DEFAULT ''")
                        }
                    }, object : androidx.room.migration.Migration(9, 10) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE Interaction ADD COLUMN durationSec INTEGER")
                        }
                    }, object : androidx.room.migration.Migration(8, 9) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS Nudge (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, uid TEXT NOT NULL, personId INTEGER NOT NULL, kind TEXT NOT NULL, at INTEGER NOT NULL, note TEXT NOT NULL, done INTEGER NOT NULL)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS index_Nudge_personId ON Nudge (personId)")
                            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_Nudge_uid ON Nudge (uid)")
                        }
                    })
                    .build()
            }.also { instance = it }
        }
    }
}
