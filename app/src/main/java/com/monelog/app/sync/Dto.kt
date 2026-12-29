package com.monelog.app.sync

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.RecurrenceEntity
import com.monelog.app.data.TransactionEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

private val lenient = Json { ignoreUnknownKeys = true }

@Serializable
data class TransactionDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    val description: String? = null,
    val price: Double,
    val currency: String,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("account_id") val accountId: String? = null,
    @SerialName("wishes_id") val wishesId: String? = null,
    @SerialName("from_ts") val from: Long,
    @SerialName("to_ts") val to: Long = 0,
    val completed: Boolean,
    val removed: Boolean = false,
    val color: Int = 0,
    @SerialName("category_icon_color") val categoryIconColor: Int = 0,
    @SerialName("repeat_type") val repeatType: String = "NONE",
    @SerialName("repeat_ends_type") val repeatEndsType: String = "NEVER",
    @SerialName("repeat_every") val repeatEvery: Int = 0,
    @SerialName("repeat_occurrence") val repeatOccurrence: Int = 0,
    @SerialName("reminder_time") val reminderTime: Int = 0,
    @SerialName("remind_by") val remindBy: Int = 0,
    @SerialName("image_ids") val imageIds: JsonElement = JsonArray(emptyList()),
    @SerialName("currency_rate_when_paid") val currencyRateWhenPaid: Double = 0.0,
    @SerialName("imported_from") val importedFrom: String? = null,
    @SerialName("client_updated_at") val clientUpdatedAt: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("base_id") val baseId: String? = null,
    @SerialName("base_date") val baseDate: String? = null,
)

fun TransactionEntity.toDto(userId: String) = TransactionDto(
    id, userId, name, description, price, currency, categoryId, accountId, wishesId, from, to,
    completed, removed, color, categoryIconColor, repeatType, repeatEndsType, repeatEvery,
    repeatOccurrence, reminderTime, remindBy,
    runCatching { lenient.parseToJsonElement(imageIds) }.getOrDefault(JsonArray(emptyList())),
    currencyRateWhenPaid, importedFrom, updatedAt, deleted, null, baseId, baseDate,
)

fun TransactionDto.toEntity() = TransactionEntity(
    id = id, name = name, description = description, price = price, currency = currency,
    categoryId = categoryId, accountId = accountId, wishesId = wishesId, from = from, to = to,
    completed = completed, removed = removed, color = color, categoryIconColor = categoryIconColor,
    repeatType = repeatType, repeatEndsType = repeatEndsType, repeatEvery = repeatEvery,
    repeatOccurrence = repeatOccurrence, reminderTime = reminderTime, remindBy = remindBy,
    imageIds = imageIds.toString(), currencyRateWhenPaid = currencyRateWhenPaid,
    importedFrom = importedFrom, updatedAt = clientUpdatedAt, deleted = deleted,
    baseId = baseId, baseDate = baseDate,
)

@Serializable
data class CategoryDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("parent_category_id") val parentCategoryId: String? = null,
    val name: String,
    val icon: String,
    val color: Int,
    @SerialName("is_income") val isIncome: Boolean,
    val position: Int,
    @SerialName("creation_timestamp") val creationTimestamp: Long,
    @SerialName("client_updated_at") val clientUpdatedAt: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
)

fun CategoryEntity.toDto(userId: String) = CategoryDto(
    id, userId, parentCategoryId, name, icon, color, isIncome, position, creationTimestamp, updatedAt, deleted, null,
)

fun CategoryDto.toEntity() = CategoryEntity(
    id = id, parentCategoryId = parentCategoryId, name = name, icon = icon, color = color,
    isIncome = isIncome, position = position, creationTimestamp = creationTimestamp,
    updatedAt = clientUpdatedAt, deleted = deleted,
)

@Serializable
data class RecurrenceDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    val description: String? = null,
    val price: Double,
    val currency: String,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("start_ts") val start: Long,
    @SerialName("repeat_type") val repeatType: String,
    @SerialName("repeat_every") val repeatEvery: Int = 1,
    @SerialName("ends_type") val endsType: String = "NEVER",
    val occurrences: Int = 0,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("client_updated_at") val clientUpdatedAt: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
)

fun RecurrenceEntity.toDto(userId: String) = RecurrenceDto(
    id, userId, name, description, price, currency, categoryId, start, repeatType, repeatEvery,
    endsType, occurrences, endDate, updatedAt, deleted, null,
)

fun RecurrenceDto.toEntity() = RecurrenceEntity(
    id = id, name = name, description = description, price = price, currency = currency,
    categoryId = categoryId, start = start, repeatType = repeatType, repeatEvery = repeatEvery,
    endsType = endsType, occurrences = occurrences, endDate = endDate, updatedAt = clientUpdatedAt, deleted = deleted,
)

@Serializable
data class LocationDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val latitude: Double,
    val longitude: Double,
    @SerialName("accuracy_m") val accuracy: Double? = null,
    val approximate: Boolean = false,
    @SerialName("country_code") val countryCode: String? = null,
    val region: String? = null,
    val city: String? = null,
    @SerialName("place_source") val placeSource: String = "PENDING",
    @SerialName("client_updated_at") val clientUpdatedAt: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
)

fun LocationEntity.toDto(userId: String) = LocationDto(
    id, userId, latitude, longitude, accuracy, approximate, countryCode, region, city, placeSource, updatedAt, deleted, null,
)

fun LocationDto.toEntity() = LocationEntity(
    id = id, latitude = latitude, longitude = longitude, accuracy = accuracy, approximate = approximate,
    countryCode = countryCode, region = region, city = city, placeSource = placeSource,
    updatedAt = clientUpdatedAt, deleted = deleted,
)
