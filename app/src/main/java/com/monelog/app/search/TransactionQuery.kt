package com.monelog.app.search

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * A search over the records, as plain data. The search screen fills one in, and any other caller can
 * send the same thing as JSON (see docs/search.md). Every part that is set must match; an empty query
 * matches every record up to today.
 */
@Serializable
data class TransactionQuery(
    /** Words that must all appear in the name, note or category, or be the amount as entered (decimals optional). "Quotes" keep words together. */
    val keywords: String = "",
    @SerialName("text_rules") val textRules: List<TextRule> = emptyList(),
    /** Whether a record must pass all of [textRules] or any one of them. */
    @SerialName("match_rules") val matchRules: MatchRules = MatchRules.ALL,
    /** First and last day, both included. */
    @Serializable(LocalDateSerializer::class) val from: LocalDate? = null,
    @Serializable(LocalDateSerializer::class) val to: LocalDate? = null,
    /** Amounts are positive for income and expenses alike; both ends are included. */
    @SerialName("min_amount") val minAmount: Double? = null,
    @SerialName("max_amount") val maxAmount: Double? = null,
    /** Compare amounts converted to this currency at each record's own day's rate; null = the amount as entered. */
    @SerialName("amount_currency") val amountCurrency: String? = null,
    val type: RecordType = RecordType.ALL,
    /** Category ids; empty = every category. A category includes its subcategories. */
    @SerialName("category_ids") val categoryIds: Set<String> = emptySet(),
    /** Currencies the record was entered in; empty = any. */
    val currencies: Set<String> = emptySet(),
    /** Places the record was made in, as [com.monelog.app.location.PlaceKey]s: "ES", "ES/andalusia", "none" for no location. Any of them; empty = anywhere. */
    val places: Set<String> = emptySet(),
    /** Also return records after today, including repeats that have not happened yet. */
    @SerialName("include_upcoming") val includeUpcoming: Boolean = false,
    val sort: SortOrder = SortOrder.NEWEST,
    /** Page of matches to return; totals always cover every match. Null = all of them. */
    val limit: Int? = null,
    val offset: Int = 0,
    /** Category ids to leave out, subcategories included; wins over [categoryIds]. */
    @SerialName("exclude_category_ids") val excludeCategoryIds: Set<String> = emptySet(),
) {
    /** What is wrong with this query, in words a caller can act on; empty when it can run. */
    fun problems(): List<String> = buildList {
        textRules.forEachIndexed { i, r -> if (r.isBlank) add("text_rules[$i] has an empty value") }
        if (from != null && to != null && from > to) add("from ($from) is after to ($to)")
        if (minAmount != null && !(minAmount >= 0 && minAmount.isFinite())) add("min_amount must be zero or more")
        if (maxAmount != null && !(maxAmount >= 0 && maxAmount.isFinite())) add("max_amount must be zero or more")
        if (minAmount != null && maxAmount != null && minAmount > maxAmount) add("min_amount is above max_amount")
        (currencies + listOfNotNull(amountCurrency)).filterNot { it.matches(currencyCode) }
            .forEach { add("\"$it\" is not a three-letter currency code") }
        if (limit != null && limit < 1) add("limit must be 1 or more")
        if (offset < 0) add("offset must be zero or more")
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val currencyCode = Regex("[A-Za-z]{3}")
        // Unknown keys and values are refused, so a misspelled filter is reported and not silently skipped.
        private val json = Json

        /** Reads a query from JSON. Throws [InvalidQueryException] saying what to fix. */
        fun fromJson(text: String): TransactionQuery {
            val q = try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                throw InvalidQueryException(listOf(e.message ?: "not a valid query"))
            }
            return q.also { it.requireValid() }
        }
    }

    fun requireValid() = problems().let { if (it.isNotEmpty()) throw InvalidQueryException(it) }
}

class InvalidQueryException(val problems: List<String>) : IllegalArgumentException(problems.joinToString("; "))

@Serializable
data class TextRule(
    val field: TextField = TextField.ANY,
    val op: TextOp = TextOp.CONTAINS,
    val value: String,
) {
    val isBlank get() = TextFold.fold(value).isEmpty()
}

@Serializable
enum class TextField {
    @SerialName("any") ANY,
    @SerialName("name") NAME,
    @SerialName("note") NOTE,
    @SerialName("category") CATEGORY,
}

/** The "not" operators hold when no searched field matches the positive one. */
@Serializable
enum class TextOp {
    @SerialName("contains") CONTAINS,
    @SerialName("not_contains") NOT_CONTAINS,
    @SerialName("starts_with") STARTS_WITH,
    @SerialName("ends_with") ENDS_WITH,
    @SerialName("equals") EQUALS,
    @SerialName("not_equals") NOT_EQUALS,
}

@Serializable
enum class MatchRules {
    @SerialName("all") ALL,
    @SerialName("any") ANY,
}

@Serializable
enum class RecordType {
    @SerialName("all") ALL,
    @SerialName("expense") EXPENSE,
    @SerialName("income") INCOME,
}

@Serializable
enum class SortOrder {
    @SerialName("newest") NEWEST,
    @SerialName("oldest") OLDEST,
    /** By amount in the main currency, whatever currency each record is in. */
    @SerialName("highest_amount") HIGHEST_AMOUNT,
    @SerialName("lowest_amount") LOWEST_AMOUNT,
}

/** Dates as yyyy-MM-dd. */
object LocalDateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate {
        val s = decoder.decodeString()
        return try {
            LocalDate.parse(s)
        } catch (e: DateTimeParseException) {
            throw SerializationException("\"$s\" is not a date in the form yyyy-MM-dd")
        }
    }
}
