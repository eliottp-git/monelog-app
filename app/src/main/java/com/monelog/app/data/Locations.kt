package com.monelog.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.monelog.app.location.Place
import kotlinx.coroutines.flow.Flow

/** Where the place name of a location came from. */
object PlaceSource {
    /** Not looked up yet, such as a location saved offline. */
    const val PENDING = "PENDING"
    const val LOOKUP = "LOOKUP"
    /** Typed by the user, so a lookup never replaces it. */
    const val MANUAL = "MANUAL"
}

/**
 * Where a record was made. It has a table of its own, keyed by the record's id, so a record without a
 * location has no row, and an app version that knows nothing about locations can't overwrite one.
 * A removed location keeps its row as a sync tombstone, with everything about the place erased.
 */
@Entity(tableName = "transaction_locations")
data class LocationEntity(
    /** The id of the record. */
    @PrimaryKey val id: String,
    val latitude: Double,
    val longitude: Double,
    /** Radius in metres reported by the phone; null when the place was picked by hand. */
    @ColumnInfo(name = "accuracy_m") val accuracy: Double? = null,
    /** Only roughly there: a whole town was picked, or the phone shared an approximate position. */
    val approximate: Boolean = false,
    /** ISO 3166 code, such as ES. */
    @ColumnInfo(name = "country_code") val countryCode: String? = null,
    val region: String? = null,
    val city: String? = null,
    @ColumnInfo(name = "place_source") val placeSource: String = PlaceSource.PENDING,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
) {
    val place get() = Place(countryCode, region, city)

    fun named(place: Place, source: String) =
        copy(countryCode = place.countryCode, region = place.region, city = place.city, placeSource = source)

    /** Marked as removed, with nothing left that says where it was. */
    fun erased() = LocationEntity(id, 0.0, 0.0, placeSource = PlaceSource.LOOKUP, deleted = true)
}

@Dao
interface LocationDao {
    @Query("SELECT * FROM transaction_locations WHERE deleted = 0")
    fun observeAll(): Flow<List<LocationEntity>>

    @Query("SELECT * FROM transaction_locations WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<LocationEntity?>

    @Query("SELECT * FROM transaction_locations WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): LocationEntity?

    @Query("SELECT * FROM transaction_locations WHERE deleted = 0")
    suspend fun all(): List<LocationEntity>

    /** Removed ones too, for sync. */
    @Query("SELECT * FROM transaction_locations WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<LocationEntity>

    @Query("SELECT * FROM transaction_locations WHERE deleted = 0 AND place_source = 'PENDING'")
    suspend fun unnamed(): List<LocationEntity>

    @Upsert
    suspend fun upsert(items: List<LocationEntity>)
}
