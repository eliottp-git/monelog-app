package com.monelog.app.assistant

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.Prefs
import com.monelog.app.data.Repository
import com.monelog.app.fx.FxRepository
import com.monelog.app.location.Place
import com.monelog.app.location.PlaceKey
import com.monelog.app.location.PlaceNode
import com.monelog.app.search.InvalidQueryException
import com.monelog.app.search.LocalDateSerializer
import com.monelog.app.search.MatchRules
import com.monelog.app.search.RecordType
import com.monelog.app.search.SearchRecord
import com.monelog.app.search.SearchResult
import com.monelog.app.search.SearchService
import com.monelog.app.search.SortOrder
import com.monelog.app.search.TextField
import com.monelog.app.search.TextFold
import com.monelog.app.search.TextOp
import com.monelog.app.search.TextRule
import com.monelog.app.search.TransactionQuery
import com.monelog.app.search.TransactionSearch
import com.monelog.app.ui.analytics.Grain
import com.monelog.app.ui.analytics.analyticsFilters
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs

/** Something shown under an answer. It keeps the question and not the figures, so it follows later changes to the records. */
sealed interface AnswerCard {
    data class Records(val title: String, val query: TransactionQuery) : AnswerCard
    data class Chart(val title: String, val query: TransactionQuery, val grain: Grain, val byCategory: Boolean) : AnswerCard
    /** A button that opens Analytics with the same filters. */
    data class Analytics(val query: TransactionQuery) : AnswerCard
}

/** What the tools read. Nothing here can change a record. */
interface RecordSource {
    suspend fun search(query: TransactionQuery): SearchResult
    suspend fun categories(): List<CategoryEntity>
    /** The countries, regions and cities that records were made in. */
    suspend fun places(): List<PlaceNode>
    val mainCurrency: String
    val converter: TransactionSearch.Converter
    fun today(): LocalDate = LocalDate.now()
}

/** The records saved on this phone. */
class PhoneRecords(
    private val search: SearchService, private val repo: Repository, private val fx: FxRepository, private val prefs: Prefs,
) : RecordSource {
    override suspend fun search(query: TransactionQuery) = search.search(query)
    override suspend fun categories() = repo.categories.first()
    override suspend fun places() = search.places.first()
    override val mainCurrency get() = prefs.mainCurrency.value
    override val converter = TransactionSearch.Converter(fx::convert)
}

/** A problem with the inputs, in words the model can act on. */
private class ToolInputException(message: String) : Exception(message)

/** Runs the tools of assistant-tools.json over the records. Every sum is worked out here, never by the model. */
class RecordTools(val definitions: List<ToolDefinition>, private val source: RecordSource) {
    private val byName = definitions.associateBy { it.name }

    /** What a tool sends back to the model, and what it puts on the screen for the user. */
    class Outcome(val result: JsonObject, val card: AnswerCard? = null)

    /** Runs [name] with [arguments], a JSON object as text. A mistake comes back as {"error": …} for the model to correct. */
    suspend fun run(name: String, arguments: String): Outcome = try {
        val definition = byName[name] ?: throw ToolInputException("There is no tool named $name. Tools: ${byName.keys.joinToString()}")
        val a = parse(definition, arguments)
        when (name) {
            "list_categories" -> Outcome(listCategories(a))
            "list_places" -> Outcome(listPlaces())
            "search_records" -> Outcome(searchRecords(a))
            "get_totals" -> Outcome(totals(a))
            "get_breakdown" -> Outcome(breakdown(a))
            "compare_periods" -> Outcome(compare(a))
            "get_top_records" -> Outcome(top(a))
            "show_records" -> showRecords(a)
            "show_chart" -> showChart(a)
            "show_analytics_button" -> showAnalyticsButton(a)
            else -> throw ToolInputException("$name is not available")
        }
    } catch (e: ToolInputException) {
        error(e.message)
    } catch (e: InvalidQueryException) {
        error(e.message)
    }

    private fun error(message: String?) = Outcome(buildJsonObject { put("error", message ?: "That did not work") })

    @Serializable
    private data class Inputs(
        @Serializable(LocalDateSerializer::class) val from: LocalDate? = null,
        @Serializable(LocalDateSerializer::class) val to: LocalDate? = null,
        @SerialName("compare_from") @Serializable(LocalDateSerializer::class) val compareFrom: LocalDate? = null,
        @SerialName("compare_to") @Serializable(LocalDateSerializer::class) val compareTo: LocalDate? = null,
        val type: RecordType? = null,
        val categories: List<String> = emptyList(),
        @SerialName("exclude_categories") val excludeCategories: List<String> = emptyList(),
        val keywords: String = "",
        val text: List<String> = emptyList(),
        val currencies: List<String> = emptyList(),
        val places: List<String> = emptyList(),
        @SerialName("min_amount") val minAmount: Double? = null,
        @SerialName("max_amount") val maxAmount: Double? = null,
        @SerialName("include_upcoming") val includeUpcoming: Boolean = false,
        val sort: SortOrder = SortOrder.NEWEST,
        val limit: Int? = null,
        val offset: Int = 0,
        @SerialName("group_by") val groupBy: GroupBy? = null,
        @SerialName("split_by_category") val splitByCategory: Boolean = false,
        val title: String = "",
    )

    @Serializable
    private enum class GroupBy {
        @SerialName("category") CATEGORY, @SerialName("name") NAME,
        @SerialName("day") DAY, @SerialName("week") WEEK, @SerialName("month") MONTH,
        @SerialName("country") COUNTRY, @SerialName("region") REGION, @SerialName("city") CITY;

        val isTime get() = this == DAY || this == WEEK || this == MONTH
    }

    private fun parse(definition: ToolDefinition, arguments: String): Inputs {
        val given = try {
            Json.parseToJsonElement(arguments.ifBlank { "{}" }) as? JsonObject
        } catch (e: IllegalArgumentException) { null } ?: throw ToolInputException("The inputs must be one JSON object")
        // Models often send null or "" for an input they mean to leave out, and one text where a list belongs.
        val set = given.filterValues { it !is JsonNull && (it as? JsonPrimitive)?.contentOrNull != "" }
        val unknown = set.keys - definition.inputs
        if (unknown.isNotEmpty()) throw ToolInputException("${definition.name} has no input ${unknown.joinToString()}. Inputs: ${definition.inputs.joinToString()}")
        val lists = definition.inputSchema.getValue("properties").jsonObject.filterValues { it.jsonObject["type"] == JsonPrimitive("array") }.keys
        val a = try {
            Json.decodeFromJsonElement(Inputs.serializer(), JsonObject(set.mapValues { (k, v) -> if (k in lists && v is JsonPrimitive) JsonArray(listOf(v)) else v }))
        } catch (e: IllegalArgumentException) { throw ToolInputException(e.message ?: "The inputs could not be read") }
        if (a.limit != null && a.limit !in 1..MAX_RECORDS) throw ToolInputException("limit must be from 1 to $MAX_RECORDS")
        return a
    }

    /** The records an input asks for, each with its amount in one currency. */
    private inner class Found(val a: Inputs, val from: LocalDate?, val to: LocalDate?, val currency: String, val query: TransactionQuery, val result: SearchResult,
        val places: List<String>, val withoutLocation: Int) {
        val today = source.today()
        private val amounts = result.records.associateWith { r ->
            source.converter.convert(r.tx.price, r.tx.currency, currency, r.date)
        }
        fun amount(r: SearchRecord): Double? = amounts[r]
        fun total(records: Collection<SearchRecord> = result.records) = records.sumOf { amount(it) ?: 0.0 }
        /** Per record, not per day; null when there is nothing to average. */
        fun average(records: Collection<SearchRecord>) = records.mapNotNull { amount(it) }.takeIf { it.isNotEmpty() }?.average()
        val records get() = result.records

        /** First and last day the figures cover: what was asked, else from the first record to today. */
        val firstDay = from ?: records.minOfOrNull { it.date }
        val lastDay = when {
            a.includeUpcoming -> to ?: records.maxOfOrNull { it.date }
            to != null && to <= today -> to
            else -> today
        }
        val days = if (firstDay == null || lastDay == null || firstDay > lastDay) 0 else ChronoUnit.DAYS.between(firstDay, lastDay) + 1

        fun JsonObjectBuilder.scope() {
            put("currency", currency)
            put("from", firstDay?.toString())
            put("to", lastDay?.toString())
            put("days", days)
            if (places.isNotEmpty()) put("places", JsonArray(places.map(::JsonPrimitive)))
            notes()
        }

        fun JsonObjectBuilder.notes() {
            val notes = buildList {
                if (to != null && to > today && !a.includeUpcoming) add("The period runs past today ($today), so it is not over yet")
                if (result.hiddenUpcoming > 0) add("${result.hiddenUpcoming} matching records dated after today are left out")
                if (withoutLocation > 0) add("$withoutLocation more records match everything but have no location saved, so they may be from there too and are not counted")
                val unknown = amounts.values.count { it == null }
                // An amount limit leaves out records that cannot be compared, so they are not counted here.
                if (unknown > 0) add("$unknown records have no known exchange rate and are missing from the amounts")
                else if (result.missingRates && (a.minAmount != null || a.maxAmount != null)) add("Some records may be missing because their exchange rate is not known")
            }
            if (notes.isNotEmpty()) put("notes", JsonArray(notes.map(::JsonPrimitive)))
        }
    }

    private suspend fun find(a: Inputs, defaultType: RecordType, from: LocalDate? = a.from, to: LocalDate? = a.to): Found {
        val query = query(a, defaultType, from, to)
        val places = findPlaces(a.places)
        val withoutLocation = if (places.isEmpty() || PlaceKey.NO_LOCATION in query.places) 0
        else source.search(query.copy(places = setOf(PlaceKey.NO_LOCATION))).records.size
        return Found(a, from, to, source.mainCurrency, query, source.search(query), places.map { it.label }, withoutLocation)
    }

    private suspend fun query(a: Inputs, defaultType: RecordType, from: LocalDate? = a.from, to: LocalDate? = a.to): TransactionQuery {
        // Each text may be in the name or in the note.
        val texts = a.text.filter { TextFold.fold(it).isNotEmpty() }
        return TransactionQuery(
            textRules = texts.flatMap { t -> listOf(TextField.NAME, TextField.NOTE).map { TextRule(it, TextOp.CONTAINS, t) } },
            matchRules = if (texts.isEmpty()) MatchRules.ALL else MatchRules.ANY,
            keywords = a.keywords, from = from, to = to, type = a.type ?: defaultType,
            minAmount = a.minAmount, maxAmount = a.maxAmount,
            amountCurrency = source.mainCurrency, categoryIds = categoryIds(a.categories), excludeCategoryIds = categoryIds(a.excludeCategories), currencies = a.currencies.toSet(),
            places = findPlaces(a.places).mapTo(LinkedHashSet()) { it.node.key },
            includeUpcoming = a.includeUpcoming, sort = a.sort,
        ).also { it.requireValid() }
    }

    private suspend fun categoryIds(names: List<String>): Set<String> {
        if (names.isEmpty()) return emptySet()
        val categories = source.categories()
        val all = categories.groupBy { TextFold.fold(it.name) }
        return names.flatMap { n ->
            all[TextFold.fold(n)] ?: throw ToolInputException(
                "There is no category named \"$n\". Categories: ${all.values.flatten().map { it.name }.distinct().joinToString()}. " +
                    "To look for a word in names and notes, use keywords."
            )
        }.flatMapTo(HashSet()) { c -> categories.filter { it.parentCategoryId == c.id }.map { it.id } + c.id }
    }

    /** A place with the ones around it, the closest first. */
    private class FoundPlace(val node: PlaceNode, val around: List<PlaceNode>) {
        val label get() = (listOf(node) + around).joinToString(", ") { it.name }
        val level get() = when (node.key.count { it == '/' }) { 2 -> "city"; 1 -> "region"; else -> "country" }
        fun isCalled(name: String) = PlaceKey.fold(node.name) == name || (around.isEmpty() && node.key.lowercase() == name)
    }

    private suspend fun allPlaces(): List<FoundPlace> {
        fun List<PlaceNode>.all(around: List<PlaceNode>): List<FoundPlace> =
            flatMap { n -> listOf(FoundPlace(n, around)) + n.children.all(listOf(n) + around) }
        return source.places().all(emptyList())
    }

    /** Places by name: "Spain", "Granada", or "Granada, Spain" to tell two apart. */
    private suspend fun findPlaces(names: List<String>): List<FoundPlace> {
        if (names.isEmpty()) return emptyList()
        val all = allPlaces()
        return names.map { name ->
            val parts = name.split(',').map { PlaceKey.fold(it) }.filter { it.isNotEmpty() }
            val hits = all.filter { p ->
                var around = p.around.map { PlaceKey.fold(it.name) }
                parts.isNotEmpty() && p.isCalled(parts[0]) && parts.drop(1).all { part ->
                    val i = around.indexOf(part)
                    (i >= 0).also { if (it) around = around.drop(i + 1) }
                }
            }
            // New York is a city inside a region of the same name: the full name tells which, else the city is meant.
            val exact = hits.filter { it.around.size == parts.size - 1 }
            val inner = hits.filter { h -> hits.none { h.node in it.around } }
            when {
                hits.isEmpty() -> throw ToolInputException(
                    "No record has a location in \"$name\". Call list_places for the places there are, as names can be spelled differently.")
                inner.size == 1 -> exact.singleOrNull() ?: inner.single()
                parts.size > 1 && exact.size == 1 -> exact.single()
                else -> throw ToolInputException("There is more than one \"$name\": " + inner.joinToString("; ") { if (it.around.isEmpty()) "${it.node.key} (the country)" else it.label } + ". Give one of these, or ask the user which one.")
            }
        }.distinctBy { it.node.key }
    }

    private suspend fun listPlaces(): JsonObject {
        val all = allPlaces()
        val (places, rest) = all.partition { it.node.key != PlaceKey.NO_LOCATION && it.node.key != PlaceKey.UNNAMED }
        val shown = places.sortedByDescending { it.node.count }.take(MAX_PLACES)
        return buildJsonObject {
            put("places", JsonArray(shown.map { p -> buildJsonObject { put("name", p.label); put("level", p.level); put("records", p.node.count) } }))
            if (places.size > shown.size) put("more_places", places.size - shown.size)
            put("records_without_location", rest.firstOrNull { it.node.key == PlaceKey.NO_LOCATION }?.node?.count ?: 0)
        }
    }

    private suspend fun listCategories(a: Inputs): JsonObject {
        val all = source.categories()
        val byId = all.associateBy { it.id }
        val counts = source.search(TransactionQuery()).records.groupingBy { it.category?.id }.eachCount()
        val type = a.type ?: RecordType.ALL
        return buildJsonObject {
            put("categories", JsonArray(all.filter { type == RecordType.ALL || it.isIncome == (type == RecordType.INCOME) }.map { c ->
                buildJsonObject {
                    put("name", c.name)
                    put("type", if (c.isIncome) "income" else "expense")
                    c.parentCategoryId?.let { byId[it] }?.let { put("parent", it.name) }
                    put("records", counts[c.id] ?: 0)
                }
            }))
            counts[null]?.let { put("records_without_category", it) }
        }
    }

    private suspend fun searchRecords(a: Inputs): JsonObject {
        val f = find(a, RecordType.ALL)
        val page = f.records.drop(a.offset.coerceAtLeast(0)).take(a.limit ?: 20)
        val (income, expenses) = f.records.partition { it.isIncome }
        return buildJsonObject {
            with(f) { scope() }
            put("count", f.records.size)
            put("expenses", money(f.total(expenses)))
            put("income", money(f.total(income)))
            put("records", JsonArray(page.map { record(it, f) }))
            val left = f.records.size - a.offset.coerceAtLeast(0) - page.size
            if (left > 0) put("more_records", left)
        }
    }

    private suspend fun top(a: Inputs): JsonObject {
        val f = find(a, RecordType.EXPENSE)
        val known = f.records.filter { f.amount(it) != null }
            .sortedWith(compareByDescending<SearchRecord> { f.amount(it) }.thenByDescending { it.tx.from }.thenBy { it.tx.id })
        return buildJsonObject {
            with(f) { scope() }
            put("count", f.records.size)
            put("records", JsonArray(known.take(a.limit ?: 10).map { record(it, f) }))
        }
    }

    private fun record(r: SearchRecord, f: Found) = buildJsonObject {
        put("date", r.date.toString())
        put("name", r.tx.name)
        r.tx.description?.takeIf { it.isNotBlank() }?.let { put("note", it.take(200)) }
        put("category", r.category?.name ?: NO_CATEGORY)
        put("type", if (r.isIncome) "income" else "expense")
        put("amount", f.amount(r)?.let(::money) ?: JsonNull)
        if (!r.tx.currency.equals(f.currency, ignoreCase = true)) put("entered_as", "${money(r.tx.price)} ${r.tx.currency}")
    }

    private suspend fun totals(a: Inputs): JsonObject {
        val f = find(a, RecordType.ALL)
        val (income, expenses) = f.records.partition { it.isIncome }
        return buildJsonObject {
            with(f) { scope() }
            val type = a.type ?: RecordType.ALL
            if (type != RecordType.INCOME) {
                put("expenses", money(f.total(expenses)))
                put("expense_records", expenses.size)
                f.average(expenses)?.let { put("average_per_expense_record", money(it)) }
                if (f.days > 0) put("average_expenses_per_day", money(f.total(expenses) / f.days))
            }
            if (type != RecordType.EXPENSE) {
                put("income", money(f.total(income)))
                put("income_records", income.size)
            }
            if (type == RecordType.ALL) put("net", money(f.total(income) - f.total(expenses)))
        }
    }

    private suspend fun breakdown(a: Inputs): JsonObject {
        val by = a.groupBy ?: throw ToolInputException("group_by is required")
        val f = find(a, RecordType.EXPENSE)
        val total = f.total()
        class Group(val label: String, val records: List<SearchRecord>, val parent: String? = null) {
            val sum = f.total(records)
        }
        val overTime = by.isTime
        /** Records by place: the name most of them have, and what is around it. */
        fun byPlace(key: (Place) -> String, name: (Place) -> String?, around: (Place) -> List<String?>) = f.records.groupBy { r ->
            r.location?.place.let { if (it?.countryCode == null) PlaceKey.of(it).single() else key(it) }
        }.map { (_, xs) ->
            val places = xs.mapNotNull { r -> r.location?.place?.takeIf { it.countryCode != null } }
            val label = places.mapNotNull(name).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            Group(label ?: if (places.isNotEmpty()) "Not known" else if (xs.first().location == null) "No Location" else Place.UNNAMED,
                xs, places.firstOrNull()?.let(around)?.filterNotNull()?.joinToString(", ")?.ifEmpty { null })
        }.sortedByDescending { it.sum }
        val names = if (by == GroupBy.CATEGORY) source.categories().associate { it.id to it.name } else emptyMap()
        val groups = when {
            by == GroupBy.CATEGORY -> f.records.groupBy { it.category?.id }.map { (_, xs) ->
                val c = xs.first().category
                Group(c?.name ?: NO_CATEGORY, xs, c?.parentCategoryId?.let { names[it] })
            }.sortedByDescending { it.sum }
            by == GroupBy.NAME -> f.records.groupBy { TextFold.fold(it.tx.name) }.map { (_, xs) -> Group(xs.maxBy { it.tx.from }.tx.name, xs) }
                .sortedByDescending { it.sum }
            by == GroupBy.COUNTRY -> byPlace(PlaceKey::country, { it.country }) { emptyList() }
            by == GroupBy.REGION -> byPlace(PlaceKey::region, { it.region }) { listOf(it.country) }
            by == GroupBy.CITY -> byPlace(PlaceKey::city, { it.city }) { listOf(it.region, it.country) }
            else -> {
                fun start(d: LocalDate) = when (by) {
                    GroupBy.DAY -> d
                    GroupBy.WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    else -> d.withDayOfMonth(1)
                }
                fun next(d: LocalDate) = when (by) { GroupBy.DAY -> d.plusDays(1); GroupBy.WEEK -> d.plusWeeks(1); else -> d.plusMonths(1) }
                val byStart = f.records.groupBy { start(it.date) }
                // Steps without records are zeros, or averages and gaps would mislead.
                val steps = if (f.days == 0L) emptyList() else generateSequence(start(f.firstDay!!), ::next).takeWhile { it <= f.lastDay!! }.toList()
                if (steps.size > MAX_GROUPS) throw ToolInputException("That is ${steps.size} groups, and the most is $MAX_GROUPS. Use a shorter period or bigger steps.")
                steps.map { s -> Group(if (by == GroupBy.MONTH) s.toString().take(7) else s.toString(), byStart[s].orEmpty()) }
            }
        }
        val shown = if (overTime) groups else groups.take(a.limit ?: TOP_GROUPS)
        return buildJsonObject {
            with(f) { scope() }
            put("total", money(total))
            put("count", f.records.size)
            if (overTime && groups.isNotEmpty()) {
                put("average_per_${by.name.lowercase()}", money(total / groups.size))
                // Only whole weeks and months can be compared fairly.
                val cut = buildList {
                    if (isCut(f.firstDay!!, by, start = true)) add(shown.first().label)
                    if (isCut(f.lastDay!!, by, start = false)) add(shown.last().label)
                }.distinct()
                if (cut.isNotEmpty()) put("incomplete_groups", JsonArray(cut.map(::JsonPrimitive)))
            }
            put("groups", JsonArray(shown.map { g ->
                buildJsonObject {
                    put(by.name.lowercase(), g.label)
                    g.parent?.let { put("parent", it) }
                    put("total", money(g.sum))
                    put("count", g.records.size)
                    f.average(g.records)?.let { put("average_per_record", money(it)) }
                    if (total > 0) put("percent", percent(g.sum / total))
                }
            }))
            val rest = groups.drop(shown.size)
            if (rest.isNotEmpty()) put("other_groups", buildJsonObject {
                put("groups", rest.size); put("total", money(rest.sumOf { it.sum })); put("count", rest.sumOf { it.records.size })
            })
        }
    }

    /** Whether a period that starts or ends on [d] covers only part of that week or month. */
    private fun isCut(d: LocalDate, by: GroupBy, start: Boolean) = when (by) {
        GroupBy.MONTH -> if (start) d.dayOfMonth != 1 else d.dayOfMonth != d.lengthOfMonth()
        GroupBy.WEEK -> d.dayOfWeek != if (start) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
        else -> false
    }

    private suspend fun compare(a: Inputs): JsonObject {
        if (a.from == null || a.to == null || a.compareFrom == null || a.compareTo == null)
            throw ToolInputException("from, to, compare_from and compare_to are all required")
        val now = find(a, RecordType.EXPENSE)
        val before = find(a, RecordType.EXPENSE, a.compareFrom, a.compareTo)
        fun byCategory(f: Found) = f.records.groupBy { it.category?.id }
        val x = byCategory(now)
        val y = byCategory(before)
        class Change(val name: String, val now: Double, val before: Double)
        val changes = (x.keys + y.keys).map { k ->
            Change((x[k] ?: y.getValue(k)).first().category?.name ?: NO_CATEGORY, now.total(x[k].orEmpty()), before.total(y[k].orEmpty()))
        }.sortedByDescending { abs(it.now - it.before) }
        fun JsonObjectBuilder.change(n: Double, b: Double) {
            put("change", money(n - b))
            if (b > 0) put("change_percent", percent((n - b) / b))
        }
        fun period(f: Found) = buildJsonObject {
            with(f) { scope() }
            put("total", money(f.total()))
            put("count", f.records.size)
            if (f.days > 0) put("average_per_day", money(f.total() / f.days))
        }
        return buildJsonObject {
            put("period", period(now))
            put("compared_with", period(before))
            change(now.total(), before.total())
            if (now.days != before.days) put("notes", JsonArray(listOf(JsonPrimitive(
                "The periods cover ${now.days} and ${before.days} days, so compare the averages per day or choose periods of the same length"))))
            put("categories", JsonArray(changes.take(TOP_GROUPS).map { c ->
                buildJsonObject {
                    put("category", c.name); put("total", money(c.now)); put("compared_with", money(c.before)); change(c.now, c.before)
                }
            }))
        }
    }

    private suspend fun showRecords(a: Inputs): Outcome {
        val f = find(a, RecordType.ALL)
        if (f.records.isEmpty()) return Outcome(buildJsonObject { put("shown", false); put("count", 0); with(f) { notes() } })
        val (income, expenses) = f.records.partition { it.isIncome }
        return Outcome(buildJsonObject {
            put("shown", true)
            with(f) { scope() }
            put("count", f.records.size)
            put("expenses", money(f.total(expenses)))
            put("income", money(f.total(income)))
            put("first_records", JsonArray(f.records.take(5).map { record(it, f) }))
        }, AnswerCard.Records(a.title, f.query))
    }

    private suspend fun showChart(a: Inputs): Outcome {
        val grain = when (a.groupBy) {
            GroupBy.DAY -> Grain.Day; GroupBy.WEEK -> Grain.Week; GroupBy.MONTH -> Grain.Month
            else -> throw ToolInputException("group_by must be day, week or month")
        }
        if (a.from == null) throw ToolInputException("from is required")
        val figures = breakdown(a)
        val points = (figures["groups"] as JsonArray).size
        if (figures["count"] == JsonPrimitive(0)) return Outcome(JsonObject(mapOf("shown" to JsonPrimitive(false)) + figures))
        if (points < 2) throw ToolInputException("That is a single point. Use smaller steps or a longer period, or answer without a chart.")
        return Outcome(JsonObject(mapOf("shown" to JsonPrimitive(true)) + figures),
            AnswerCard.Chart(a.title, query(a, RecordType.EXPENSE), grain, a.splitByCategory))
    }

    private suspend fun showAnalyticsButton(a: Inputs): Outcome {
        val query = query(a, RecordType.EXPENSE)
        analyticsFilters(query, source.today()) ?: throw ToolInputException("Give both from and to, or neither for all time")
        return Outcome(buildJsonObject { put("shown", true) }, AnswerCard.Analytics(query))
    }

    private companion object {
        const val NO_CATEGORY = "No Category"
        const val MAX_RECORDS = 50
        const val MAX_GROUPS = 100
        const val TOP_GROUPS = 30
        const val MAX_PLACES = 150

        fun money(a: Double): JsonPrimitive = JsonPrimitive(BigDecimal.valueOf(a).setScale(2, RoundingMode.HALF_UP))
        fun percent(a: Double): JsonPrimitive = JsonPrimitive(BigDecimal.valueOf(a * 100).setScale(1, RoundingMode.HALF_UP))
    }
}
