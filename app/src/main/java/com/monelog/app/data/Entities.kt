package com.monelog.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A record. `price` is always positive; whether it is income or an expense comes from the
 * category's isIncome flag. `from` is the occurrence time in epoch millis. `deleted` is the sync
 * tombstone; `removed` marks one occurrence of a series as skipped.
 */
@Entity(
    tableName = "transactions",
    indices = [Index("from_ts"), Index("category_id"), Index("base_id")]
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String? = null,
    val price: Double,
    val currency: String,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    @ColumnInfo(name = "account_id") val accountId: String? = null,
    @ColumnInfo(name = "wishes_id") val wishesId: String? = null,
    @ColumnInfo(name = "from_ts") val from: Long,
    @ColumnInfo(name = "to_ts") val to: Long = 0,
    val completed: Boolean,
    val removed: Boolean = false,
    val color: Int = 0,
    @ColumnInfo(name = "category_icon_color") val categoryIconColor: Int = 0,
    @ColumnInfo(name = "repeat_type") val repeatType: String = "NONE",
    @ColumnInfo(name = "repeat_ends_type") val repeatEndsType: String = "NEVER",
    @ColumnInfo(name = "repeat_every") val repeatEvery: Int = 0,
    @ColumnInfo(name = "repeat_occurrence") val repeatOccurrence: Int = 0,
    @ColumnInfo(name = "reminder_time") val reminderTime: Int = 0,
    @ColumnInfo(name = "remind_by") val remindBy: Int = 0,
    @ColumnInfo(name = "image_ids") val imageIds: String = "[]",
    /** Units of the main currency per 1 unit of [currency] on the transaction date. */
    @ColumnInfo(name = "currency_rate_when_paid") val currencyRateWhenPaid: Double = 0.0,
    @ColumnInfo(name = "imported_from") val importedFrom: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
    /** The recurring rule this occurrence came from (baseId), and its slot date (yyyy-MM-dd). */
    @ColumnInfo(name = "base_id") val baseId: String? = null,
    @ColumnInfo(name = "base_date") val baseDate: String? = null,
)

/** A category: two levels via parentCategoryId, icon + colour, income or expense. */
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "parent_category_id") val parentCategoryId: String? = null,
    val name: String,
    val icon: String,
    val color: Int,
    @ColumnInfo(name = "is_income") val isIncome: Boolean,
    val position: Int,
    @ColumnInfo(name = "creation_timestamp") val creationTimestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

/** Offline queue: one row per local change waiting to be pushed to Supabase. */
@Entity(tableName = "outbox", indices = [Index(value = ["table_name", "row_id"], unique = true)])
data class OutboxEntry(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "table_name") val tableName: String,
    @ColumnInfo(name = "row_id") val rowId: String,
    /** Seed rows are pushed insert-only so they never overwrite edits already on the server. */
    @ColumnInfo(name = "insert_only") val insertOnly: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
)

/** Daily FX table from the currency API, USD based: rates[code] = units of code per 1 USD. */
@Entity(tableName = "fx_rates")
data class FxRateEntity(
    @PrimaryKey val date: String,
    @ColumnInfo(name = "rates_json") val ratesJson: String,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long = System.currentTimeMillis(),
)
