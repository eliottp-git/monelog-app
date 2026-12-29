package com.monelog.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/**
 * A repeating expense or income. The rule itself is never shown as a record: occurrences on or
 * before today are saved as normal transactions (base_id = rule id, base_date = the slot date),
 * and later ones are generated from the rule when the feed is drawn.
 */
@Entity(tableName = "recurrences")
data class RecurrenceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String? = null,
    val price: Double,
    val currency: String,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    /** First occurrence, epoch millis; its time of day is used for every occurrence. */
    @ColumnInfo(name = "start_ts") val start: Long,
    /** DAY, WEEK, MONTH or LAST_DAY_OF_MONTH. */
    @ColumnInfo(name = "repeat_type") val repeatType: String,
    @ColumnInfo(name = "repeat_every") val repeatEvery: Int = 1,
    /** NEVER, COUNT (after [occurrences]) or DATE (until [endDate], inclusive). */
    @ColumnInfo(name = "ends_type") val endsType: String = "NEVER",
    val occurrences: Int = 0,
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

data class BaseKey(val base_id: String, val base_date: String)

@Dao
interface RecurrenceDao {
    @Query("SELECT * FROM recurrences WHERE deleted = 0")
    fun observeActive(): Flow<List<RecurrenceEntity>>

    @Query("SELECT * FROM recurrences WHERE deleted = 0")
    suspend fun active(): List<RecurrenceEntity>

    @Query("SELECT * FROM recurrences WHERE id = :id")
    suspend fun get(id: String): RecurrenceEntity?

    @Query("SELECT * FROM recurrences WHERE id = :id")
    fun observe(id: String): Flow<RecurrenceEntity?>

    @Query("SELECT * FROM recurrences WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<RecurrenceEntity>

    @Upsert
    suspend fun upsert(items: List<RecurrenceEntity>)
}

object Recurrence {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Same id on every phone, so two devices saving the same occurrence never duplicate it. */
    fun occurrenceId(ruleId: String, date: LocalDate): String =
        UUID.nameUUIDFromBytes("monelog-rec:$ruleId:$date".toByteArray()).toString()

    /** Feed/navigation id for an occurrence that has no saved row yet. */
    fun virtualId(ruleId: String, date: LocalDate) = "v:$ruleId:$date"
    fun parseVirtual(id: String): Pair<String, LocalDate>? =
        if (id.startsWith("v:")) id.removePrefix("v:").split(":").takeIf { it.size == 2 }?.let { it[0] to LocalDate.parse(it[1]) } else null

    /** The id [id] is saved under, once it is. */
    fun savedId(id: String): String = parseVirtual(id)?.let { (rule, date) -> occurrenceId(rule, date) } ?: id

    fun startDate(r: RecurrenceEntity): LocalDate = Instant.ofEpochMilli(r.start).atZone(zone).toLocalDate()
    fun time(r: RecurrenceEntity): LocalTime = Instant.ofEpochMilli(r.start).atZone(zone).toLocalTime()

    private fun nth(r: RecurrenceEntity, start: LocalDate, i: Long): LocalDate {
        val k = i * r.repeatEvery.coerceAtLeast(1)
        return when (r.repeatType) {
            "DAY" -> start.plusDays(k)
            "WEEK" -> start.plusWeeks(k)
            "LAST_DAY_OF_MONTH" -> YearMonth.from(start).plusMonths(k).atEndOfMonth()
            else -> start.plusMonths(k) // MONTH; the 31st falls back to the month's last day
        }
    }

    /** Occurrence dates between [from] and [to], inclusive, in order. */
    fun dates(r: RecurrenceEntity, from: LocalDate, to: LocalDate): List<LocalDate> {
        if (r.deleted) return emptyList()
        val start = startDate(r)
        val end = r.endDate?.takeIf { r.endsType == "DATE" }?.let(LocalDate::parse)
        val out = ArrayList<LocalDate>()
        var i = 0L
        while (true) {
            if (r.endsType == "COUNT" && i >= r.occurrences) break
            val d = nth(r, start, i)
            if (d.isAfter(to) || (end != null && d.isAfter(end))) break
            if (!d.isBefore(from)) out += d
            i++
            if (i > 100_000) break
        }
        return out
    }

    /** How many occurrences fall before [date]. */
    fun countBefore(r: RecurrenceEntity, date: LocalDate): Int = dates(r, startDate(r), date.minusDays(1)).size

    /** The first occurrence after [date], if any. */
    fun firstAfter(r: RecurrenceEntity, date: LocalDate): LocalDate? =
        dates(r, date.plusDays(1), date.plusYears(30)).firstOrNull()

    fun occurrence(r: RecurrenceEntity, date: LocalDate, id: String, categoryColor: Int = 0) = TransactionEntity(
        id = id, name = r.name, description = r.description, price = r.price, currency = r.currency,
        categoryId = r.categoryId, from = date.atTime(time(r)).atZone(zone).toInstant().toEpochMilli(),
        completed = true, color = categoryColor, categoryIconColor = categoryColor,
        baseId = r.id, baseDate = date.toString(),
    )

    fun describe(r: RecurrenceEntity): String {
        val n = r.repeatEvery.coerceAtLeast(1)
        val unit = when (r.repeatType) {
            "DAY" -> if (n == 1) "Every day" else "Every $n days"
            "WEEK" -> if (n == 1) "Every week" else "Every $n weeks"
            "LAST_DAY_OF_MONTH" -> if (n == 1) "Last day of every month" else "Last day of every $n months"
            else -> if (n == 1) "Every month" else "Every $n months"
        }
        val end = when (r.endsType) {
            "COUNT" -> ", ${r.occurrences} times"
            "DATE" -> r.endDate?.let { ", until " + LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.US)) } ?: ""
            else -> ""
        }
        return unit + end
    }
}
