package com.monelog.app.sync

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.monelog.app.MonelogApp
import com.monelog.app.data.AppDatabase
import com.monelog.app.data.Prefs
import kotlinx.serialization.builtins.ListSerializer
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

class SyncScheduler(private val context: Context) {
    /** Queues a sync that runs once the phone is online; repeated calls collapse into one run. */
    fun requestSync(delaySeconds: Long = 2) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /** Background pull every 15 minutes (Android's minimum), so edits made in Supabase show up on their own. */
    fun schedulePeriodic() {
        val req = androidx.work.PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).cancelUniqueWork("sync-periodic") // pre-rename worker
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync-periodic-v2", androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val sl = (applicationContext as MonelogApp).services
        return try {
            sl.sync.syncOnce()
            Result.success()
        } catch (e: SupabaseException) {
            sl.prefs.setSyncStatus("Sync failed: ${e.message}")
            if (e.code in 500..599 || e.code == 429) Result.retry() else Result.failure()
        } catch (e: Exception) {
            sl.prefs.setSyncStatus("Offline, will retry (${e.javaClass.simpleName})")
            Result.retry()
        }
    }
}

/** Push the offline queue, then pull everything the server changed since the last pull. */
class SyncManager(
    private val db: AppDatabase,
    private val api: SupabaseApi,
    private val prefs: Prefs,
    /** Runs while starter categories are still local-only, with the ids of the account's own categories. */
    private val beforeFirstPush: suspend (cloudCategoryIds: Set<String>) -> Unit = {},
    /** Runs after each pull, to save any recurring occurrence that has come due. */
    private val afterPull: suspend (pulledCategories: Int) -> Unit = {},
) {
    private val tables = listOf("categories", "recurrences", "transactions")

    suspend fun syncOnce() {
        if (!api.isSignedIn) return
        prefs.setSyncStatus("Syncing…")
        // Asked before anything is sent: afterwards, this phone's own upload would look like an existing account.
        if (prefs.pendingDefaultCategories.isNotEmpty()) beforeFirstPush(cloudCategoryIds())
        val pushed = push()
        val counts = tables.associateWith { pull(it) }
        val (sentPlaces, receivedPlaces) = syncLocations()
        val pulled = counts.values.sum() + receivedPlaces
        afterPull(counts["categories"] ?: 0)
        prefs.setSyncStatus(
            "Last synced ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())}" +
                " · sent ${pushed + sentPlaces}, received $pulled"
        )
    }

    private suspend fun cloudCategoryIds(): Set<String> {
        val text = api.changedSince("categories", "1970-01-01T00:00:00Z", 0, 1000)
        return api.json.decodeFromString(ListSerializer(CategoryDto.serializer()), text).map { it.id }.toSet()
    }

    /**
     * Locations go last and on their own: a Supabase project where migration 003 was not run has no
     * table for them. Everything else still syncs then, and the locations wait on the phone.
     */
    private suspend fun syncLocations(): Pair<Int, Int> = try {
        val sent = pushLocations()
        (sent to pull(LOCATIONS)).also { prefs.setLocationTableMissing(false) }
    } catch (e: SupabaseException) {
        if (e.code != 404) throw e
        prefs.setLocationTableMissing(true)
        0 to 0
    }

    private suspend fun pushLocations(): Int {
        val uid = prefs.userId ?: return 0
        var total = 0
        while (true) {
            val entries = db.outbox().nextOf(LOCATIONS, 500)
            if (entries.isEmpty()) return total
            entries.groupBy { it.insertOnly }.forEach { (insertOnly, some) ->
                val rows = db.locations().getAll(some.map { it.rowId }).map { it.toDto(uid) }
                api.upsert(LOCATIONS, api.json.encodeToString(ListSerializer(LocationDto.serializer()), rows), insertOnly)
            }
            db.outbox().remove(entries.map { it.seq })
            total += entries.size
        }
    }

    private suspend fun push(): Int {
        val uid = prefs.userId ?: return 0
        var total = 0
        while (true) {
            val batch = db.outbox().nextExcept(LOCATIONS, 500)
            if (batch.isEmpty()) break
            // Categories and rules first so transactions never point at something the server lacks.
            for (table in tables) {
                for (insertOnly in listOf(true, false)) {
                    val entries = batch.filter { it.tableName == table && it.insertOnly == insertOnly }
                    if (entries.isEmpty()) continue
                    val ids = entries.map { it.rowId }
                    val body = when (table) {
                        "categories" -> api.json.encodeToString(
                            ListSerializer(CategoryDto.serializer()),
                            db.categories().getAll(ids).map { it.toDto(uid) })
                        "recurrences" -> api.json.encodeToString(
                            ListSerializer(RecurrenceDto.serializer()),
                            db.recurrences().getAll(ids).map { it.toDto(uid) })
                        else -> api.json.encodeToString(
                            ListSerializer(TransactionDto.serializer()),
                            db.transactions().getAll(ids).map { it.toDto(uid) })
                    }
                    api.upsert(table, body, insertOnly)
                    db.outbox().remove(entries.map { it.seq })
                    total += entries.size
                }
            }
            // Drop entries for unknown tables so the loop always ends.
            val leftovers = batch.filter { it.tableName !in tables }
            if (leftovers.isNotEmpty()) db.outbox().remove(leftovers.map { it.seq })
        }
        return total
    }

    private suspend fun pull(table: String): Int {
        val since = prefs.lastPull(table)
        var offset = 0
        var maxSeen = since
        var count = 0
        while (true) {
            val text = api.changedSince(table, since, offset, 1000)
            val pending = db.outbox().pendingIds(table).toSet()
            val n: Int
            when (table) {
                "categories" -> {
                    val rows = api.json.decodeFromString(ListSerializer(CategoryDto.serializer()), text)
                    n = rows.size
                    rows.mapNotNull { it.updatedAt }.maxOrNull()?.let { if (it > maxSeen) maxSeen = it }
                    db.withTransaction { db.categories().upsert(rows.filter { it.id !in pending }.map { it.toEntity() }) }
                }
                "recurrences" -> {
                    val rows = api.json.decodeFromString(ListSerializer(RecurrenceDto.serializer()), text)
                    n = rows.size
                    rows.mapNotNull { it.updatedAt }.maxOrNull()?.let { if (it > maxSeen) maxSeen = it }
                    db.withTransaction { db.recurrences().upsert(rows.filter { it.id !in pending }.map { it.toEntity() }) }
                }
                LOCATIONS -> {
                    val rows = api.json.decodeFromString(ListSerializer(LocationDto.serializer()), text)
                    n = rows.size
                    rows.mapNotNull { it.updatedAt }.maxOrNull()?.let { if (it > maxSeen) maxSeen = it }
                    db.withTransaction { db.locations().upsert(rows.filter { it.id !in pending }.map { it.toEntity() }) }
                }
                else -> {
                    val rows = api.json.decodeFromString(ListSerializer(TransactionDto.serializer()), text)
                    n = rows.size
                    rows.mapNotNull { it.updatedAt }.maxOrNull()?.let { if (it > maxSeen) maxSeen = it }
                    db.withTransaction { db.transactions().upsert(rows.filter { it.id !in pending }.map { it.toEntity() }) }
                }
            }
            count += n
            if (n < 1000) break
            offset += n
        }
        prefs.setLastPull(table, maxSeen)
        return count
    }

    companion object {
        const val LOCATIONS = "transaction_locations"
    }
}
