package com.monelog.app.data

import androidx.room.withTransaction
import com.monelog.app.fx.FxRepository
import com.monelog.app.location.PlaceLookup
import com.monelog.app.sync.SyncManager
import com.monelog.app.sync.SyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Repeat settings chosen in the form; null means "does not repeat". */
data class RepeatSettings(
    val type: String,
    val every: Int = 1,
    val endsType: String = "NEVER",
    val occurrences: Int = 0,
    val endDate: LocalDate? = null,
)

/** All local writes go through here so every change lands in the offline queue. */
class Repository(
    private val db: AppDatabase,
    private val scheduler: SyncScheduler,
    private val fx: FxRepository,
    private val prefs: Prefs,
    private val lookup: PlaceLookup? = null,
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val materializeLock = Mutex()
    val rules: Flow<List<RecurrenceEntity>> = db.recurrences().observeActive()
    val baseKeys: Flow<List<BaseKey>> = db.transactions().observeBaseKeys()
    fun rule(id: String) = db.recurrences().observe(id)
    suspend fun getRule(id: String) = db.recurrences().get(id)

    val categories: Flow<List<CategoryEntity>> = db.categories().observeAll()

    fun transactionsBetween(start: Long, end: Long) = db.transactions().observeRange(start, end)
    /** A saved record, or a generated occurrence ("v:rule:date") until it gets a row of its own. */
    fun transaction(id: String): Flow<TransactionEntity?> {
        val (rid, d) = Recurrence.parseVirtual(id) ?: return db.transactions().observe(id)
        return combine(db.recurrences().observe(rid), db.transactions().observe(Recurrence.occurrenceId(rid, d))) { r, row ->
            row ?: r?.takeIf { Recurrence.dates(it, d, d).isNotEmpty() }?.let { Recurrence.occurrence(it, d, id) }
        }
    }

    suspend fun loadTransaction(id: String): TransactionEntity? {
        val (rid, d) = Recurrence.parseVirtual(id) ?: return db.transactions().get(id)
        return db.transactions().get(Recurrence.occurrenceId(rid, d))
            ?: db.recurrences().get(rid)?.takeIf { Recurrence.dates(it, d, d).isNotEmpty() }?.let { Recurrence.occurrence(it, d, id) }
    }
    fun earliest() = db.transactions().observeEarliest()
    fun latest() = db.transactions().observeLatest()
    val usedCurrencies: Flow<List<String>> = db.transactions().observeCurrencies()
    /** Changes waiting to upload, leaving out locations while the cloud has no table for them. */
    val pendingCount: Flow<Int> = combine(db.outbox().observeCount(), db.outbox().observeCountOf(SyncManager.LOCATIONS), prefs.locationTableMissing) { all, places, missing ->
        if (missing) all - places else all
    }

    /** Saved records as CSV (all, or between two dates inclusive), with their locations, in the format the importer reads. */
    suspend fun exportCsv(from: java.time.LocalDate? = null, to: java.time.LocalDate? = null): Pair<String, Int> {
        val zone = java.time.ZoneId.systemDefault()
        val cats = db.categories().all().associateBy { it.id }
        val places = db.locations().all().associateBy { it.id }
        val start = from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
        val end = to?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE
        val rows = db.transactions().allForExport().filter { it.from in start until end }.map { t ->
            val c = t.categoryId?.let { cats[it] }
            val income = c?.isIncome ?: false
            listOf(
                java.time.Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate().toString(),
                t.name,
                (if (income || t.price == 0.0) "" else "-") + java.math.BigDecimal.valueOf(t.price).stripTrailingZeros().toPlainString(),
                t.currency,
                c?.name.orEmpty(),
                if (income) "income" else "expense",
                t.description.orEmpty(),
            ) + com.monelog.app.importer.Csv.locationCells(places[t.id])
        }
        return com.monelog.app.importer.Csv.write(rows) to rows.size
    }

    /** Creates the starter categories when there are none at all. */
    suspend fun ensureDefaultCategories() {
        if (db.categories().count() > 0) return
        val list = DefaultCategories.build()
        db.categories().insertIgnore(list)
        prefs.pendingDefaultCategories = list.map { it.id }.toSet()
    }

    /**
     * Runs before this phone's first push. [cloudIds] are the categories the account already has: with
     * none it is a new account, so every starter category is kept and uploaded; otherwise the starter
     * ones that were never used and are not in the account are dropped.
     */
    suspend fun settleDefaultCategories(cloudIds: Set<String>) {
        val pending = prefs.pendingDefaultCategories
        if (pending.isEmpty()) return
        val drop = if (cloudIds.isEmpty()) emptySet()
        else pending.filter { it !in cloudIds && db.transactions().countForCategory(it) == 0 }.toSet()
        if (drop.isNotEmpty()) db.categories().deleteHard(drop.toList())
        // Insert-only, so a copy the account already has (and maybe edited) wins.
        db.outbox().enqueueIfAbsent((pending - drop).map { OutboxEntry(tableName = "categories", rowId = it, insertOnly = true) })
        prefs.pendingDefaultCategories = emptySet()
    }

    /** A starter category goes to the cloud the first time it is used. */
    private suspend fun claimDefault(categoryId: String?) {
        val pending = prefs.pendingDefaultCategories
        if (categoryId == null || categoryId !in pending) return
        db.outbox().enqueue(listOf(OutboxEntry(tableName = "categories", rowId = categoryId)))
        prefs.pendingDefaultCategories = pending - categoryId
    }

    suspend fun saveTransaction(t: TransactionEntity) {
        claimDefault(t.categoryId)
        db.withTransaction {
            db.transactions().upsert(listOf(t.copy(updatedAt = System.currentTimeMillis())))
            db.outbox().enqueue(listOf(OutboxEntry(tableName = "transactions", rowId = t.id)))
            if (t.deleted) eraseLocations(listOf(t.id))
        }
        scheduler.requestSync()
    }

    private fun dateOf(t: TransactionEntity): LocalDate = Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate()

    /** Units of the main currency per unit of [currency] on [date] (today's rate for future days). */
    private fun rateFor(currency: String, date: LocalDate) = fx.rate(currency, prefs.mainCurrency.value, date) ?: 0.0

    private suspend fun writeRules(rules: List<RecurrenceEntity>, rows: List<TransactionEntity>) {
        (rules.map { it.categoryId } + rows.map { it.categoryId }).distinct().forEach { claimDefault(it) }
        val now = System.currentTimeMillis()
        db.withTransaction {
            if (rules.isNotEmpty()) {
                db.recurrences().upsert(rules.map { it.copy(updatedAt = now) })
                db.outbox().enqueue(rules.map { OutboxEntry(tableName = "recurrences", rowId = it.id) })
            }
            if (rows.isNotEmpty()) {
                db.transactions().upsert(rows.map { it.copy(updatedAt = now) })
                db.outbox().enqueue(rows.map { OutboxEntry(tableName = "transactions", rowId = it.id) })
                eraseLocations(rows.filter { it.deleted }.map { it.id })
            }
        }
    }

    /** Turns every occurrence up to today into a normal saved record. Safe to run on any phone, any time. */
    suspend fun materializeDue() = materializeLock.withLock {
        db.recurrences().active().forEach { materialize(it) }
    }

    private suspend fun materialize(r: RecurrenceEntity) {
        val today = LocalDate.now()
        val due = Recurrence.dates(r, Recurrence.startDate(r), today)
        if (due.isEmpty()) return
        val have = db.transactions().baseDates(r.id).toSet()
        val missing = due.filter { it.toString() !in have }
        if (missing.isEmpty()) return
        runCatching { fx.ensure(missing) }
        val color = r.categoryId?.let { db.categories().get(it)?.color } ?: 0
        val rows = missing.map { d ->
            Recurrence.occurrence(r, d, Recurrence.occurrenceId(r.id, d), color).copy(currencyRateWhenPaid = rateFor(r.currency, d))
        }
        db.withTransaction {
            db.transactions().insertIgnore(rows)
            // Insert-only, so a copy another phone already saved (and maybe edited) wins.
            db.outbox().enqueueIfAbsent(rows.map { OutboxEntry(tableName = "transactions", rowId = it.id, insertOnly = true) })
        }
        scheduler.requestSync()
    }

    private fun ruleFrom(t: TransactionEntity, s: RepeatSettings, id: String = UUID.randomUUID().toString()) = RecurrenceEntity(
        id = id, name = t.name, description = t.description, price = t.price, currency = t.currency,
        categoryId = t.categoryId, start = t.from, repeatType = s.type, repeatEvery = s.every.coerceAtLeast(1),
        endsType = s.endsType, occurrences = s.occurrences, endDate = s.endDate?.toString(),
    )

    /** Ends a rule just before [d]; a rule that would have no occurrences left is deleted. */
    private fun endBefore(r: RecurrenceEntity, d: LocalDate): RecurrenceEntity =
        if (!d.isAfter(Recurrence.startDate(r))) r.copy(deleted = true)
        else r.copy(endsType = "DATE", endDate = d.minusDays(1).toString(), occurrences = 0)

    /** Saved rows of [ruleId] whose slot is on or after [d], marked deleted. */
    private suspend fun dropFrom(ruleId: String, d: LocalDate, except: String? = null) =
        db.transactions().forRule(ruleId).filter { it.id != except && (it.baseDate ?: "") >= d.toString() }.map { it.copy(deleted = true) }

    /** A new record, or an existing one-off, that should now repeat. */
    suspend fun saveWithRepeat(t: TransactionEntity, s: RepeatSettings, existing: Boolean) {
        val rule = ruleFrom(t, s)
        val rows = if (existing) listOf(t.copy(baseId = rule.id, baseDate = dateOf(t).toString())) else emptyList()
        writeRules(listOf(rule), rows)
        materializeLock.withLock { materialize(rule) }
        scheduler.requestSync()
    }

    /** Saves one occurrence only; a generated one gets its own row. */
    suspend fun saveOccurrence(t: TransactionEntity) {
        val row = if (t.id.startsWith("v:")) t.copy(id = Recurrence.occurrenceId(t.baseId!!, LocalDate.parse(t.baseDate))) else t
        saveTransaction(row)
    }

    /**
     * "This and following". Past saved occurrences keep their values. The edited occurrence takes the
     * new values; from the next date on, a new rule with the new values and settings takes over.
     */
    suspend fun saveFollowing(original: TransactionEntity, edited: TransactionEntity, s: RepeatSettings?) {
        val old = original.baseId?.let { db.recurrences().get(it) } ?: return saveOccurrence(edited)
        val slot = LocalDate.parse(original.baseDate)
        val today = LocalDate.now()
        val rules = mutableListOf<RecurrenceEntity>()
        val rows = mutableListOf<TransactionEntity>()
        if (slot.isAfter(today)) {
            rules += endBefore(old, slot)
            rows += dropFrom(old.id, slot)
            if (s != null) {
                // "N times in total" counts the whole series, so the new rule gets what is left.
                val left = if (s.endsType == "COUNT") s.occurrences - Recurrence.countBefore(old, slot) else s.occurrences
                if (s.endsType != "COUNT" || left > 0) rules += ruleFrom(edited, s).copy(occurrences = left)
            } else rows += edited.copy(id = Recurrence.occurrenceId(old.id, slot), baseId = old.id, baseDate = slot.toString())
        } else {
            // This occurrence already happened: update it, stop the old rule today, start the new one tomorrow on.
            val row = if (edited.id.startsWith("v:")) edited.copy(id = Recurrence.occurrenceId(old.id, slot)) else edited
            rows += row
            rules += endBefore(old, today.plusDays(1))
            rows += dropFrom(old.id, today.plusDays(1), except = row.id)
            if (s != null) {
                val draft = ruleFrom(edited, s)
                val next = Recurrence.firstAfter(draft, today)
                if (next != null) {
                    // "N times in total" counts the whole series, the part before the split included.
                    val left = if (s.endsType == "COUNT") s.occurrences - Recurrence.countBefore(old, next) else 0
                    if (s.endsType != "COUNT" || left > 0) {
                        val time = Recurrence.time(draft)
                        rules += draft.copy(start = next.atTime(time).atZone(zone).toInstant().toEpochMilli(), occurrences = left)
                    }
                }
            }
        }
        writeRules(rules, rows)
        materializeLock.withLock { rules.filter { !it.deleted }.forEach { materialize(it) } }
        scheduler.requestSync()
    }

    /** Deletes one occurrence, or it and every later one ("This and following"). */
    suspend fun deleteOccurrence(t: TransactionEntity, following: Boolean) {
        val ruleId = t.baseId
        if (ruleId == null || t.baseDate == null) return deleteTransaction(t.id)
        val slot = LocalDate.parse(t.baseDate)
        if (!following) {
            // A generated occurrence gets a deleted row, so it is never generated or saved again.
            return saveTransaction(t.copy(id = Recurrence.occurrenceId(ruleId, slot).takeIf { t.id.startsWith("v:") } ?: t.id, deleted = true))
        }
        val r = db.recurrences().get(ruleId)
        writeRules(listOfNotNull(r?.let { endBefore(it, slot) }), dropFrom(ruleId, slot) +
            (if (t.id.startsWith("v:")) emptyList() else listOf(t.copy(deleted = true))))
        scheduler.requestSync()
    }

    suspend fun deleteTransaction(id: String) {
        val t = loadTransaction(id) ?: return
        if (t.id.startsWith("v:")) return deleteOccurrence(t, following = false)
        saveTransaction(t.copy(deleted = true))
    }

    // ---------- Locations ----------

    /** Every saved location, by record id. */
    val locations: Flow<Map<String, LocationEntity>> = db.locations().observeAll().map { l -> l.associateBy { it.id } }
    fun location(id: String) = db.locations().observe(id)
    suspend fun getLocation(id: String) = db.locations().get(id)
    /** The one saved last, as the likely area for the next. */
    suspend fun lastLocation(): LocationEntity? = db.locations().all().maxByOrNull { it.updatedAt }

    private suspend fun writeLocations(rows: List<LocationEntity>) {
        if (rows.isEmpty()) return
        val now = System.currentTimeMillis()
        // In steps, as SQLite takes only so many values at once.
        rows.chunked(500).forEach { part ->
            db.locations().upsert(part.map { it.copy(updatedAt = now) })
            db.outbox().enqueue(part.map { OutboxEntry(tableName = SyncManager.LOCATIONS, rowId = it.id) })
        }
    }

    private suspend fun eraseLocations(ids: List<String>) =
        ids.chunked(500).forEach { part -> writeLocations(db.locations().getAll(part).filter { !it.deleted }.map { it.erased() }) }

    /**
     * Gives each record of [ids] the position and place of [location], or none when it is null.
     * Returns what they had before, for [restoreLocations].
     */
    suspend fun setLocations(ids: Collection<String>, location: LocationEntity?): Map<String, LocationEntity?> {
        val before = db.withTransaction {
            val had = ids.chunked(500).flatMap { db.locations().getAll(it) }.filter { !it.deleted }.associateBy { it.id }
            if (location == null) eraseLocations(had.keys.toList()) else writeLocations(ids.map { location.copy(id = it, deleted = false) })
            ids.associateWith { had[it] }
        }
        scheduler.requestSync()
        return before
    }

    /** Undoes [setLocations]. */
    suspend fun restoreLocations(before: Map<String, LocationEntity?>) {
        db.withTransaction {
            writeLocations(before.values.filterNotNull())
            eraseLocations(before.filterValues { it == null }.keys.toList())
        }
        scheduler.requestSync()
    }

    /** Removes every location, here and (at the next sync) in the cloud. Returns how many there were. */
    suspend fun deleteAllLocations(): Int {
        val n = db.withTransaction { db.locations().all().also { l -> writeLocations(l.map { it.erased() }) }.size }
        scheduler.requestSync(0)
        return n
    }

    private val namingLock = Mutex()

    /** Looks up the place of every location that has no name yet. What fails now is tried again next time. */
    suspend fun nameLocations() {
        val lookup = lookup ?: return
        namingLock.withLock {
            var changed = false
            try {
                // Records assigned together share a position, which is looked up once.
                for ((at, same) in db.locations().unnamed().groupBy { it.latitude to it.longitude }) {
                    val place = lookup.nameOf(at.first, at.second)
                    db.withTransaction {
                        // Unless it was moved, named or removed in the meantime.
                        val rows = same.map { it.id }.chunked(500).flatMap { db.locations().getAll(it) }
                            .filter { !it.deleted && it.placeSource == PlaceSource.PENDING && it.latitude == at.first && it.longitude == at.second }
                        writeLocations(rows.map { it.named(place, PlaceSource.LOOKUP) })
                    }
                    changed = true
                }
            } catch (e: IOException) {
                // Offline, or the lookup is busy.
            }
            if (changed) scheduler.requestSync()
        }
    }

    suspend fun setPaid(id: String, paid: Boolean) {
        val t = db.transactions().get(id) ?: return
        saveTransaction(t.copy(completed = paid))
    }

    suspend fun saveCategory(c: CategoryEntity) {
        prefs.pendingDefaultCategories = prefs.pendingDefaultCategories - c.id
        db.withTransaction {
            db.categories().upsert(listOf(c.copy(updatedAt = System.currentTimeMillis())))
            db.outbox().enqueue(listOf(OutboxEntry(tableName = "categories", rowId = c.id)))
        }
        scheduler.requestSync()
    }

    suspend fun saveCategories(list: List<CategoryEntity>) {
        prefs.pendingDefaultCategories = prefs.pendingDefaultCategories - list.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        db.withTransaction {
            db.categories().upsert(list.map { it.copy(updatedAt = now) })
            db.outbox().enqueue(list.map { OutboxEntry(tableName = "categories", rowId = it.id) })
        }
        scheduler.requestSync()
    }

    suspend fun nextCategoryPosition(isIncome: Boolean) = db.categories().maxPosition(isIncome) + 1
    suspend fun countForCategory(id: String) = db.transactions().countForCategory(id)
    suspend fun categoryUsage(since: Long) = db.transactions().categoryUsage(since)
}
