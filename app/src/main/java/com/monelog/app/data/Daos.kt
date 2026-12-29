package com.monelog.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE deleted = 0 AND removed = 0 AND from_ts >= :start AND from_ts < :end ORDER BY from_ts ASC, name ASC")
    fun observeRange(start: Long, end: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    fun observe(id: String): Flow<TransactionEntity?>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun get(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<TransactionEntity>

    /** Every saved record, oldest first, for CSV export. */
    @Query("SELECT * FROM transactions WHERE deleted = 0 ORDER BY from_ts")
    suspend fun allForExport(): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions")
    suspend fun count(): Int

    @Query("SELECT MIN(from_ts) FROM transactions WHERE deleted = 0")
    fun observeEarliest(): Flow<Long?>

    @Query("SELECT MAX(from_ts) FROM transactions WHERE deleted = 0")
    fun observeLatest(): Flow<Long?>

    @Query("SELECT from_ts, currency FROM transactions WHERE deleted = 0")
    suspend fun allDatesAndCurrencies(): List<DateCurrency>

    @Query("SELECT DISTINCT currency FROM transactions WHERE deleted = 0 AND removed = 0 ORDER BY currency")
    fun observeCurrencies(): Flow<List<String>>

    @Query("SELECT category_id AS categoryId, COUNT(*) AS n FROM transactions WHERE deleted = 0 AND from_ts >= :since AND category_id IS NOT NULL GROUP BY category_id ORDER BY n DESC")
    suspend fun categoryUsage(since: Long): List<CategoryUsage>

    @Query("SELECT COUNT(*) FROM transactions WHERE deleted = 0 AND category_id = :categoryId")
    suspend fun countForCategory(categoryId: String): Int

    /** Every saved or deleted occurrence slot, so generated occurrences never duplicate a row. */
    @Query("SELECT base_id, base_date FROM transactions WHERE base_id IS NOT NULL AND base_date IS NOT NULL")
    fun observeBaseKeys(): Flow<List<BaseKey>>

    @Query("SELECT base_date FROM transactions WHERE base_id = :ruleId AND base_date IS NOT NULL")
    suspend fun baseDates(ruleId: String): List<String>

    @Query("SELECT * FROM transactions WHERE base_id = :ruleId AND deleted = 0")
    suspend fun forRule(ruleId: String): List<TransactionEntity>

    @Upsert
    suspend fun upsert(items: List<TransactionEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<TransactionEntity>)
}

data class DateCurrency(val from_ts: Long, val currency: String)
data class CategoryUsage(val categoryId: String, val n: Int)

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE deleted = 0 ORDER BY is_income ASC, position ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE deleted = 0")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun get(id: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Query("DELETE FROM categories WHERE id IN (:ids)")
    suspend fun deleteHard(ids: List<String>)

    @Query("SELECT COALESCE(MAX(position), -1) FROM categories WHERE is_income = :isIncome")
    suspend fun maxPosition(isIncome: Boolean): Int

    @Upsert
    suspend fun upsert(items: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<CategoryEntity>)
}

@Dao
interface OutboxDao {
    /** The oldest entries of every table but [except]. */
    @Query("SELECT * FROM outbox WHERE table_name <> :except ORDER BY seq ASC LIMIT :limit")
    suspend fun nextExcept(except: String, limit: Int): List<OutboxEntry>

    @Query("SELECT * FROM outbox WHERE table_name = :table ORDER BY seq ASC LIMIT :limit")
    suspend fun nextOf(table: String, limit: Int): List<OutboxEntry>

    @Query("SELECT COUNT(*) FROM outbox")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE table_name = :table")
    fun observeCountOf(table: String): Flow<Int>

    /** Local edits waiting to go up; insert-only rows are left out so the server copy wins. */
    @Query("SELECT row_id FROM outbox WHERE table_name = :table AND insert_only = 0")
    suspend fun pendingIds(table: String): List<String>

    /** A later edit replaces an earlier queued one and is never insert-only. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(entries: List<OutboxEntry>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueIfAbsent(entries: List<OutboxEntry>)

    @Query("DELETE FROM outbox WHERE seq IN (:seqs)")
    suspend fun remove(seqs: List<Long>)
}

@Dao
interface FxDao {
    @Query("SELECT * FROM fx_rates WHERE date = :date")
    suspend fun get(date: String): FxRateEntity?

    @Query("SELECT * FROM fx_rates WHERE date <= :date ORDER BY date DESC LIMIT 1")
    suspend fun latestOnOrBefore(date: String): FxRateEntity?

    @Query("SELECT * FROM fx_rates ORDER BY date ASC LIMIT 1")
    suspend fun earliest(): FxRateEntity?

    @Query("SELECT date FROM fx_rates")
    suspend fun dates(): List<String>

    @Query("SELECT date FROM fx_rates")
    fun observeDates(): Flow<List<String>>

    @Upsert
    suspend fun upsert(item: FxRateEntity)
}
