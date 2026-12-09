package com.monelog.app.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.Recurrence
import com.monelog.app.data.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The period the screen covers. */
sealed interface Period {
    data class Month(val month: YearMonth) : Period
    data class LastMonths(val n: Int) : Period
    data class Year(val year: Int) : Period
    data object All : Period
    data class Custom(val from: LocalDate, val to: LocalDate) : Period
}

data class Filters(
    val period: Period = Period.Month(YearMonth.now()),
    /** Empty = every category. */
    val categories: Set<String> = emptySet(),
    /** Empty = records in any currency. */
    val paidIn: Set<String> = emptySet(),
    /** Currency the figures are shown in; null = the main currency. */
    val showIn: String? = null,
    val includePlanned: Boolean = false,
)

/** One record, with its amount in every shown currency at its own day's rate (today's for future days). */
data class Item(
    val tx: TransactionEntity,
    val category: CategoryEntity?,
    val isIncome: Boolean,
    val date: LocalDate,
    val planned: Boolean,
    val amounts: Map<String, Double>,
)

/** [color] is the chart colour by rank (distinct from its neighbours); [iconColor] is the category's own. */
data class Slice(val key: String, val name: String, val color: Int, val iconColor: Int, val icon: String?, val amount: Double, val count: Int)

/** Distinct chart colours, biggest category first; the rest share the last one. */
val SeriesColors = listOf(
    0xFF4494F1, 0xFFF76B15, 0xFF12A594, 0xFFD6409F, 0xFFFFB224, 0xFF8E4EC6, 0xFF46A758, 0xFFE5484D,
    0xFF0090FF, 0xFFAD7F58,
).map { it.toInt() }
val RestColor = 0xFF8B8D98.toInt()
data class Bucket(val label: String, val start: LocalDate, val total: Double, val byCategory: Map<String, Double>)

data class Side(
    val total: Map<String, Double>,
    val count: Int,
    val byCategory: List<Slice>,
    val buckets: List<Bucket>,
    val largest: Item?,
)

data class Report(
    val from: LocalDate,
    val to: LocalDate,
    val display: String,
    val currencies: List<String>,
    val expenses: Side,
    val income: Side,
    /** Buckets are days when the period fits in about a month, else months. */
    val daily: Boolean,
    val days: Long,
    /** Days of the period up to today (all of it when planned records are included). */
    val elapsedDays: Long,
    /** Buckets up to today, for averages. */
    val elapsedBuckets: Int,
    val availableCurrencies: List<String>,
    val missingRates: Boolean,
    val loaded: Boolean = true,
) {
    val savings get() = currencies.associateWith { (income.total[it] ?: 0.0) - (expenses.total[it] ?: 0.0) }
    val ratio: Double? get() = (income.total[display] ?: 0.0).takeIf { it > 0 }?.let { (expenses.total[display] ?: 0.0) / it }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(private val s: Services) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    val filters = MutableStateFlow(Filters())
    val categories = s.repo.categories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private fun range(p: Period, earliest: LocalDate): Pair<LocalDate, LocalDate> {
        val today = LocalDate.now()
        return when (p) {
            is Period.Month -> p.month.atDay(1) to p.month.atEndOfMonth()
            is Period.LastMonths -> YearMonth.now().minusMonths(p.n - 1L).atDay(1) to YearMonth.now().atEndOfMonth()
            is Period.Year -> LocalDate.of(p.year, 1, 1) to LocalDate.of(p.year, 12, 31)
            Period.All -> earliest to today
            is Period.Custom -> p.from to p.to
        }
    }

    private val earliest = s.repo.earliest().map { it?.let { ms -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() } ?: LocalDate.now() }

    private val items = combine(filters, earliest) { f, e -> range(f.period, e) to f.includePlanned }
        .flatMapLatest { (r, planned) ->
            val start = r.first.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = r.second.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            combine(s.repo.transactionsBetween(start, end), s.repo.rules, s.repo.baseKeys) { saved, rules, keys ->
                val today = LocalDate.now()
                // Planned = recurring occurrences after today that are not saved records yet.
                val generated = if (!planned || r.second <= today) emptyList() else {
                    val taken = keys.mapTo(HashSet()) { it.base_id + "|" + it.base_date }
                    rules.flatMap { rule ->
                        Recurrence.dates(rule, maxOf(r.first, today.plusDays(1)), r.second)
                            .filter { "${rule.id}|$it" !in taken }
                            .map { Recurrence.occurrence(rule, it, Recurrence.virtualId(rule.id, it)) }
                    }
                }
                Triple(r, saved.filter { planned || !Instant.ofEpochMilli(it.from).atZone(zone).toLocalDate().isAfter(today) }, generated)
            }
        }

    val report: StateFlow<Report?> = combine(
        items, s.repo.categories, filters, s.fx.version, combine(s.prefs.mainCurrency, s.prefs.shownCurrencies) { m, sh -> m to sh },
    ) { (r, saved, generated), cats, f, _, (main, shown) ->
        val (from, to) = r
        val byId = cats.associateBy { it.id }
        val currencies = (listOf(main) + shown).distinct()
        val display = f.showIn?.takeIf { it in currencies } ?: main
        val ordered = listOf(display) + currencies.filter { it != display }
        val today = LocalDate.now()
        var missing = false
        val all = (saved.map { it to false } + generated.map { it to true }).map { (t, planned) ->
            val cat = t.categoryId?.let { byId[it] }
            val date = Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate()
            Item(t, cat, cat?.isIncome ?: false, date, planned || date.isAfter(today), ordered.associateWith { c ->
                s.fx.convert(t.price, t.currency, c, date) ?: run { missing = true; 0.0 }
            })
        }
        val availableCurrencies = all.map { it.tx.currency.uppercase() }.distinct().sorted()
        val picked = all.filter { (f.categories.isEmpty() || it.tx.categoryId in f.categories) && (f.paidIn.isEmpty() || it.tx.currency.uppercase() in f.paidIn) }
        val days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1
        val daily = days <= 31
        fun side(income: Boolean): Side {
            val list = picked.filter { it.isIncome == income }
            val total = ordered.associateWith { c -> list.sumOf { it.amounts[c] ?: 0.0 } }
            val slices = list.groupBy { it.tx.categoryId ?: "none" }.map { (k, xs) ->
                val c = byId[k]
                Slice(k, c?.name ?: "No Category", 0, c?.color ?: 0xFF8B8D98.toInt(), c?.icon, xs.sumOf { it.amounts[display] ?: 0.0 }, xs.size)
            }.sortedByDescending { it.amount }.mapIndexed { i, sl -> sl.copy(color = SeriesColors.getOrElse(i) { RestColor }) }
            val buckets = if (daily) {
                generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { d ->
                    val xs = list.filter { it.date == d }
                    Bucket(d.dayOfMonth.toString(), d, xs.sumOf { it.amounts[display] ?: 0.0 },
                        xs.groupBy { it.tx.categoryId ?: "none" }.mapValues { (_, v) -> v.sumOf { it.amounts[display] ?: 0.0 } })
                }.toList()
            } else {
                generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { !it.isAfter(YearMonth.from(to)) }.map { m ->
                    val xs = list.filter { YearMonth.from(it.date) == m }
                    Bucket(m.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US) +
                        (if (m.monthValue == 1 || m == YearMonth.from(from)) " '" + (m.year % 100).toString().padStart(2, '0') else ""),
                        m.atDay(1), xs.sumOf { it.amounts[display] ?: 0.0 },
                        xs.groupBy { it.tx.categoryId ?: "none" }.mapValues { (_, v) -> v.sumOf { it.amounts[display] ?: 0.0 } })
                }.toList()
            }
            return Side(total, list.size, slices, buckets, list.maxByOrNull { it.amounts[display] ?: 0.0 })
        }
        val lastDay = if (f.includePlanned) to else minOf(to, today)
        val elapsed = (java.time.temporal.ChronoUnit.DAYS.between(from, lastDay) + 1).coerceAtLeast(1)
        val exp = side(false)
        val elapsedBuckets = exp.buckets.count { !it.start.isAfter(lastDay) }.coerceAtLeast(1)
        Report(from, to, display, ordered, exp, side(true), daily, days, elapsed, elapsedBuckets, availableCurrencies, missing)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(block: (Filters) -> Filters) { filters.value = block(filters.value) }
}
