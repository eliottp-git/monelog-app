package com.monelog.app.ui.analytics

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.TransactionEntity
import com.monelog.app.location.PlaceKey
import com.monelog.app.location.PlaceNode
import com.monelog.app.location.placeTree
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Stands for records without a category (or whose category no longer exists). */
const val NO_CATEGORY = "none"

/** The period the screen covers. */
sealed interface Period {
    data class Month(val month: YearMonth) : Period
    data class LastMonths(val n: Int) : Period
    data class Year(val year: Int) : Period
    data object All : Period
    data class Custom(val from: LocalDate, val to: LocalDate) : Period
}

/**
 * Which categories count. Either only those in [keys] ([only] = true) or every one except them, so
 * the default, "all but nothing", also covers categories that are added later.
 */
data class CategoryFilter(val keys: Set<String> = emptySet(), val only: Boolean = false) {
    fun shows(key: String) = (key in keys) == only

    /** Shows or hides [changed], leaving the others as they are. */
    fun with(changed: Collection<String>, shown: Boolean) = copy(keys = if (shown == only) keys + changed else keys - changed.toSet())
    fun without(key: String) = with(listOf(key), false)
    fun toggle(key: String) = with(listOf(key), !shows(key))

    companion object {
        val All = CategoryFilter()
        val None = CategoryFilter(only = true)
        fun only(key: String) = CategoryFilter(setOf(key), only = true)
    }
}

data class Filters(
    val period: Period = Period.Month(YearMonth.now()),
    val categories: CategoryFilter = CategoryFilter.All,
    /** Empty = records in any currency. */
    val paidIn: Set<String> = emptySet(),
    /** Places records were made in, as [PlaceKey]s; empty = anywhere. */
    val places: Set<String> = emptySet(),
    /** Currency the figures are shown in; null = the main currency. */
    val showIn: String? = null,
    /** Count records dated after today. A period that is entirely in the future always does. */
    val includeUpcoming: Boolean = false,
    /** The month last looked at, so switching between Month and Year stays around it. */
    val anchor: YearMonth = (period as? Period.Month)?.month ?: YearMonth.now(),
) {
    fun withPeriod(p: Period) = copy(period = p, anchor = when (p) {
        is Period.Month -> p.month
        is Period.Year -> anchor.withYear(p.year)
        else -> anchor
    })
}

/** One record, with its amount in every shown currency at its own day's rate (today's for future days). */
data class Item(
    val tx: TransactionEntity,
    val category: CategoryEntity?,
    val date: LocalDate,
    val amounts: Map<String, Double>,
    val location: LocationEntity? = null,
) {
    val isIncome get() = category?.isIncome ?: false
    val key get() = category?.id ?: NO_CATEGORY
}

/** [color] is the chart colour (distinct from its neighbours); [iconColor] is the category's own. */
data class Slice(val key: String, val name: String, val color: Int, val iconColor: Int, val icon: String?, val amount: Double, val count: Int)

/**
 * Distinct chart colours, biggest category first. The first nine are the most different from each
 * other; the later ones stay as far as possible from all before them.
 */
val SeriesColors = listOf(
    0xFF4494F1, 0xFFF76B15, 0xFF12A594, 0xFFD6409F, 0xFFFFB224, 0xFF8E4EC6, 0xFF46A758, 0xFFE5484D,
    0xFFAD7F58, 0xFFEFB4FD, 0xFF1FF9CE, 0xFF1FCEF9, 0xFFBF83FC, 0xFFC0E236, 0xFFFC83A7, 0xFF87C599,
    0xFF4B7B9B, 0xFFFDCAB4, 0xFFA9A9D6, 0xFFB4D9FD, 0xFFB2A534, 0xFF66CB4D, 0xFFB46484, 0xFFD79C75,
).map { it.toInt() }
val NoCategoryColor = 0xFF8B8D98.toInt()

enum class Grain(val label: String) { Day("Day"), Week("Week"), Month("Month") }

data class Bucket(val label: String, val start: LocalDate, val end: LocalDate, val total: Double, val byCategory: Map<String, Double>)

data class Side(
    val total: Map<String, Double>,
    val count: Int,
    val byCategory: List<Slice>,
    /** The whole period, by day or by month. */
    val buckets: List<Bucket>,
    /** The period up to the last day that counts, at every step size. */
    val series: Map<Grain, List<Bucket>>,
    val largest: Item?,
    /** Newest first. */
    val records: List<Item>,
)

/** Records dated after today that match the filters, whether they are counted or not. */
data class Upcoming(val count: Int, val expenses: Double, val income: Double)

data class Report(
    val from: LocalDate,
    val to: LocalDate,
    val display: String,
    val currencies: List<String>,
    val expenses: Side,
    val income: Side,
    /** Which sides the category filter leaves anything of. */
    val showsExpenses: Boolean,
    val showsIncome: Boolean,
    /** Buckets are days when the period fits in about a month, else months. */
    val daily: Boolean,
    /** Days of the period up to today (all of it when upcoming records are counted). */
    val elapsedDays: Long,
    /** Buckets up to today, for averages. */
    val elapsedBuckets: Int,
    val upcoming: Upcoming,
    /** The whole period is after today. */
    val allUpcoming: Boolean,
    val availableCurrencies: List<String>,
    /** Where the records of the period were made, whatever the place filter says. */
    val places: List<PlaceNode>,
    /** Records without a category exist in this period. */
    val hasUncategorized: Boolean,
    val missingRates: Boolean,
) {
    /** The step that shows this period best over time: about 30 points or fewer. */
    val defaultGrain get() = when { daily -> Grain.Day; ChronoUnit.DAYS.between(from, to) <= 100 -> Grain.Week; else -> Grain.Month }
    val savings get() = currencies.associateWith { (income.total[it] ?: 0.0) - (expenses.total[it] ?: 0.0) }
    val ratio: Double? get() = (income.total[display] ?: 0.0).takeIf { it > 0 }?.let { (expenses.total[display] ?: 0.0) / it }
}

private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.US)
private val monthName = DateTimeFormatter.ofPattern("MMM", Locale.US)

/** Splits [from]..[to] into steps of [grain] (weeks start on Monday), with no gaps for empty ones. */
fun buckets(items: List<Item>, from: LocalDate, to: LocalDate, grain: Grain, display: String): List<Bucket> {
    if (to < from) return emptyList()
    fun startOf(d: LocalDate) = when (grain) {
        Grain.Day -> d
        Grain.Week -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Grain.Month -> d.withDayOfMonth(1)
    }
    fun next(d: LocalDate) = when (grain) { Grain.Day -> d.plusDays(1); Grain.Week -> d.plusWeeks(1); Grain.Month -> d.plusMonths(1) }
    val byStart = items.groupBy { startOf(it.date) }
    val oneMonth = YearMonth.from(from) == YearMonth.from(to)
    return generateSequence(startOf(from), ::next).takeWhile { it <= to }.map { s ->
        val xs = byStart[s].orEmpty()
        val start = maxOf(s, from)
        val year = if (s.dayOfYear == 1 || start == from) " '" + (s.year % 100).toString().padStart(2, '0') else ""
        val label = when {
            grain == Grain.Month -> s.format(monthName) + year
            grain == Grain.Day && oneMonth -> s.dayOfMonth.toString()
            else -> start.format(dayMonth)
        }
        Bucket(label, start, minOf(next(s).minusDays(1), to), xs.sumOf { it.amounts[display] ?: 0.0 },
            xs.groupBy { it.key }.mapValues { (_, v) -> v.sumOf { it.amounts[display] ?: 0.0 } })
    }.toList()
}

/** Works out every figure on the screen. [items] is every record of the period; [currencies] starts with the one shown. */
fun buildReport(
    items: List<Item>, categories: List<CategoryEntity>, f: Filters, from: LocalDate, to: LocalDate, today: LocalDate,
    currencies: List<String>, missingRates: Boolean = false,
): Report {
    val display = currencies.first()
    val allUpcoming = from > today
    val counted = f.includeUpcoming || allUpcoming
    val lastDay = if (counted) to else minOf(to, today)
    val here = items.filter { PlaceKey.matches(f.places, it.location?.place) }
    val inCurrency = here.filter { f.paidIn.isEmpty() || it.tx.currency.uppercase() in f.paidIn }
    val matching = inCurrency.filter { f.categories.shows(it.key) }
    val later = matching.filter { it.date > today }
    val picked = matching.filter { it.date <= lastDay }
    val daily = ChronoUnit.DAYS.between(from, to) < 31

    fun side(income: Boolean): Side {
        // Colours go by size before the category filter, so filtering never repaints a category.
        val colors = inCurrency.filter { it.isIncome == income }.groupBy { it.key }
            .mapValues { (_, xs) -> xs.sumOf { it.amounts[display] ?: 0.0 } }.entries.filter { it.key != NO_CATEGORY }
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .mapIndexed { i, e -> e.key to SeriesColors[i % SeriesColors.size] }.toMap()
        val list = picked.filter { it.isIncome == income }
        val slices = list.groupBy { it.key }.map { (k, xs) ->
            val c = xs.first().category
            Slice(k, c?.name ?: "No Category", colors[k] ?: NoCategoryColor, c?.color ?: NoCategoryColor, c?.icon, xs.sumOf { it.amounts[display] ?: 0.0 }, xs.size)
        }.sortedByDescending { it.amount }
        return Side(
            currencies.associateWith { c -> list.sumOf { it.amounts[c] ?: 0.0 } }, list.size, slices,
            buckets(list, from, to, if (daily) Grain.Day else Grain.Month, display),
            Grain.entries.associateWith { buckets(list, from, lastDay, it, display) },
            list.maxByOrNull { it.amounts[display] ?: 0.0 },
            list.sortedByDescending { it.tx.from },
        )
    }

    val hasUncategorized = inCurrency.any { it.key == NO_CATEGORY }
    val exp = side(false)
    return Report(
        from, to, display, currencies, exp, side(true),
        showsExpenses = f.categories == CategoryFilter.All || categories.any { !it.isIncome && f.categories.shows(it.id) } ||
            (hasUncategorized && f.categories.shows(NO_CATEGORY)),
        showsIncome = f.categories == CategoryFilter.All || categories.any { it.isIncome && f.categories.shows(it.id) },
        daily = daily,
        elapsedDays = (ChronoUnit.DAYS.between(from, lastDay) + 1).coerceAtLeast(1),
        elapsedBuckets = exp.buckets.count { it.start <= lastDay }.coerceAtLeast(1),
        upcoming = Upcoming(later.size, later.filter { !it.isIncome }.sumOf { it.amounts[display] ?: 0.0 }, later.filter { it.isIncome }.sumOf { it.amounts[display] ?: 0.0 }),
        allUpcoming = allUpcoming,
        availableCurrencies = items.map { it.tx.currency.uppercase() }.distinct().sorted(),
        places = placeTree(items.filter { it.date <= lastDay }.map { it.location?.place }),
        hasUncategorized = hasUncategorized,
        missingRates = missingRates,
    )
}
