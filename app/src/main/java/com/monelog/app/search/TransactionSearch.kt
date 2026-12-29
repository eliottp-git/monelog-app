package com.monelog.app.search

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.TransactionEntity
import com.monelog.app.location.PlaceKey
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** One record ready to be searched; its text is folded once, not on every search. */
class SearchRecord(val tx: TransactionEntity, val category: CategoryEntity?, parent: CategoryEntity?, val date: LocalDate, val location: LocationEntity? = null) {
    val isIncome = category?.isIncome ?: false
    internal val categoryIds = setOfNotNull(category?.id, parent?.id)
    internal val name = listOf(TextFold.fold(tx.name))
    internal val note = listOfNotNull(tx.description?.let(TextFold::fold)?.takeIf { it.isNotEmpty() })
    internal val categoryNames = listOfNotNull(category, parent).map { TextFold.fold(it.name) }
    internal val all = name + note + categoryNames
    /** The amount as entered, such as "1400.66" or ".50", with at least two decimals and no leading zero. */
    internal val amountText = BigDecimal.valueOf(tx.price).let { if (it.scale() < 2) it.setScale(2) else it }.toPlainString().trimStart('0')
}

/** Income and expenses, both positive. */
data class Totals(val income: Double, val expense: Double)

data class SearchResult(
    /** The requested page of matches, in order. */
    val records: List<SearchRecord>,
    /** Every match, not just this page. */
    val count: Int,
    /** Totals of every match by currency, each record converted at its own day's rate. */
    val totals: Map<String, Totals>,
    /** Matches after today that were left out because the query does not include upcoming records. */
    val hiddenUpcoming: Int,
    /** Some amount could not be converted, so totals, an amount filter or an amount sort may be incomplete. */
    val missingRates: Boolean,
)

/** The search itself: no database, network or Android, so any caller gets the same answer. */
object TransactionSearch {
    /** Converts an amount between currencies at a day's rate; null when the rate is not known. */
    fun interface Converter {
        fun convert(amount: Double, from: String, to: String, date: LocalDate): Double?
    }

    /** [currencies] are the ones to total in; the first is the main one, used to sort by amount. */
    fun run(
        query: TransactionQuery, records: List<SearchRecord>, currencies: List<String>, today: LocalDate, fx: Converter,
    ): SearchResult {
        var missing = false
        fun amountIn(r: SearchRecord, currency: String): Double? =
            fx.convert(r.tx.price, r.tx.currency, currency, r.date).also { if (it == null) missing = true }

        val words = words(query.keywords)
        val rules = query.textRules.filterNot { it.isBlank }.map { it to TextFold.fold(it.value) }
        val paidIn = query.currencies.mapTo(HashSet()) { it.uppercase() }

        fun matches(r: SearchRecord): Boolean {
            if (query.from != null && r.date < query.from) return false
            if (query.to != null && r.date > query.to) return false
            if (query.type != RecordType.ALL && r.isIncome != (query.type == RecordType.INCOME)) return false
            if (query.categoryIds.isNotEmpty() && r.categoryIds.none { it in query.categoryIds }) return false
            if (r.categoryIds.any { it in query.excludeCategoryIds }) return false
            if (paidIn.isNotEmpty() && r.tx.currency.uppercase() !in paidIn) return false
            if (!PlaceKey.matches(query.places, r.location?.place)) return false
            if (!words.all { it.matches(r) }) return false
            if (rules.isNotEmpty()) {
                val pass = { (rule, value): Pair<TextRule, String> -> passes(r, rule, value) }
                if (!(if (query.matchRules == MatchRules.ALL) rules.all(pass) else rules.any(pass))) return false
            }
            // Last, as it is the only check that may need a rate.
            if (query.minAmount != null || query.maxAmount != null) {
                val a = cents(if (query.amountCurrency == null) r.tx.price else amountIn(r, query.amountCurrency) ?: return false)
                if (query.minAmount != null && a < cents(query.minAmount)) return false
                if (query.maxAmount != null && a > cents(query.maxAmount)) return false
            }
            return true
        }

        val (upcoming, past) = records.filter(::matches).partition { it.date > today }
        val found = if (query.includeUpcoming) past + upcoming else past

        val byDate = compareBy<SearchRecord>({ it.tx.from }, { it.tx.name }, { it.tx.id })
        val sorted = when (query.sort) {
            SortOrder.NEWEST -> found.sortedWith(byDate.reversed())
            SortOrder.OLDEST -> found.sortedWith(byDate)
            SortOrder.HIGHEST_AMOUNT, SortOrder.LOWEST_AMOUNT -> {
                val high = query.sort == SortOrder.HIGHEST_AMOUNT
                val amount = found.associateWith { amountIn(it, currencies.first()) }
                // Records with no known rate go last either way.
                found.sortedWith(compareBy<SearchRecord> { amount[it] == null }
                    .thenBy { (amount[it] ?: 0.0) * (if (high) -1 else 1) }.then(byDate.reversed()))
            }
        }
        val totals = currencies.associateWith { c ->
            var income = 0.0
            var expense = 0.0
            found.forEach { r -> val a = amountIn(r, c) ?: 0.0; if (r.isIncome) income += a else expense += a }
            Totals(income, expense)
        }
        val page = sorted.drop(query.offset).let { if (query.limit != null) it.take(query.limit) else it }
        return SearchResult(page, found.size, totals, if (query.includeUpcoming) 0 else upcoming.size, missing)
    }

    private fun passes(r: SearchRecord, rule: TextRule, value: String): Boolean {
        val texts = when (rule.field) {
            TextField.ANY -> r.all
            TextField.NAME -> r.name
            TextField.NOTE -> r.note
            TextField.CATEGORY -> r.categoryNames
        }
        return when (rule.op) {
            TextOp.CONTAINS -> texts.any { value in it }
            TextOp.NOT_CONTAINS -> texts.none { value in it }
            TextOp.STARTS_WITH -> texts.any { it.startsWith(value) }
            TextOp.ENDS_WITH -> texts.any { it.endsWith(value) }
            TextOp.EQUALS -> texts.any { it == value }
            TextOp.NOT_EQUALS -> texts.none { it == value }
        }
    }

    private class Word(val text: String) {
        /**
         * A number also finds amounts as entered, never converted ones. The whole part must be the same and
         * decimals may be left off or unfinished: "1,400" and "1400.6" find 1,400.66, but not 14,000.
         */
        private val amount = text.takeIf { it.matches(number) }?.replace(",", "")?.trimStart('0')
            ?.let { if ('.' in it) it else "$it." }
        fun matches(r: SearchRecord) = r.all.any { text in it } || (amount != null && r.amountText.startsWith(amount))
    }

    private val number = Regex("\\d[\\d,]*(\\.\\d*)?")
    private val token = Regex("\"([^\"]*)\"|[^\\s\"]+")

    /** Splits on spaces, keeping "quoted words" together. An unclosed quote is ignored. */
    private fun words(keywords: String): List<Word> = token.findAll(TextFold.fold(keywords.replace('“', '"').replace('”', '"')))
        .map { if (it.value.startsWith('"')) it.groupValues[1].trim() else it.value }
        .filter { it.isNotEmpty() }.distinct().map(::Word).toList()

    /** Rounded as shown on screen, so a converted 9.999 counts as the 10.00 the user sees. */
    private fun cents(a: Double): BigDecimal = BigDecimal.valueOf(a).setScale(2, RoundingMode.HALF_UP)
}
