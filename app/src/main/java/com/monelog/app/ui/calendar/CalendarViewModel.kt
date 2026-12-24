package com.monelog.app.ui.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.Recurrence
import com.monelog.app.data.TransactionEntity
import com.monelog.app.fx.FxRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class Conversion(val currency: String, val amount: Double?)

data class Row(
    val tx: TransactionEntity,
    val category: CategoryEntity?,
    val isIncome: Boolean,
    val date: LocalDate,
    /** Signed amount in the main currency at that day's rate. */
    val mainAmount: Double?,
    val conversions: List<Conversion>,
) {
    /** Signed amount in [currency] at this record's day rate; a record already in it counts as is. */
    fun amountIn(currency: String): Double =
        if (tx.currency.equals(currency, true)) tx.price * (if (isIncome) 1.0 else -1.0)
        else conversions.firstOrNull { it.currency == currency }?.amount ?: 0.0
}

/** A record as shown in a list: with its amount in the main and the other shown currencies. */
fun buildRow(t: TransactionEntity, cat: CategoryEntity?, date: LocalDate, main: String, shown: List<String>, fx: FxRepository): Row {
    val isIncome = cat?.isIncome ?: false
    val sign = if (isIncome) 1.0 else -1.0
    // With USD main and EUR/GBP secondary, a USD row shows EUR/GBP, a EUR row shows USD/GBP, and so on.
    val targets = (listOf(main) + shown).distinct().filter { !it.equals(t.currency, true) }
    return Row(t, cat, isIncome, date, fx.convert(t.price, t.currency, main, date)?.times(sign),
        targets.map { c -> Conversion(c, fx.convert(t.price, t.currency, c, date)?.times(sign)) })
}

data class DayGroup(val date: LocalDate, val rows: List<Row>, val total: Double, val conversions: List<Conversion>)

data class MonthState(
    val month: YearMonth,
    val days: List<DayGroup> = emptyList(),
    val income: Double = 0.0,
    val expense: Double = 0.0,
    val balanceConversions: List<Conversion> = emptyList(),
    /** Income and expenses in each shown currency, summing each record's own conversion. */
    val incomeConversions: List<Conversion> = emptyList(),
    val expenseConversions: List<Conversion> = emptyList(),
    val mainCurrency: String = "USD",
    val missingRates: Boolean = false,
    val loaded: Boolean = false,
) {
    val balance get() = income - expense
}

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val s: Services) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    val month = MutableStateFlow(YearMonth.now())

    val months: StateFlow<List<YearMonth>> = combine(s.repo.earliest(), s.repo.latest()) { a, b ->
        val now = YearMonth.now()
        val first = a?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) }?.coerceAtMost(now) ?: now.minusMonths(1)
        val last = maxOf(b?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) } ?: now, now.plusMonths(12))
        generateSequence(first) { it.plusMonths(1) }.takeWhile { !it.isAfter(last) }.toList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, listOf(YearMonth.now()))

    private val monthTx = month.flatMapLatest { m ->
        val start = m.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        combine(s.repo.transactionsBetween(start, end), s.repo.rules, s.repo.baseKeys) { saved, rules, keys ->
            // Occurrences that have no saved row yet (future ones) are generated from their rule.
            val taken = keys.mapTo(HashSet()) { it.base_id + "|" + it.base_date }
            val generated = rules.flatMap { r ->
                Recurrence.dates(r, m.atDay(1), m.atEndOfMonth())
                    .filter { "${r.id}|$it" !in taken }
                    .map { Recurrence.occurrence(r, it, Recurrence.virtualId(r.id, it)) }
            }
            m to (saved + generated).sortedWith(compareBy({ it.from }, { it.name }))
        }
    }.onEach { (_, list) ->
        s.fx.prefetch(list.map { Instant.ofEpochMilli(it.from).atZone(zone).toLocalDate() }.toSet() + LocalDate.now())
    }

    val state: StateFlow<MonthState> = combine(
        monthTx, s.repo.categories, s.fx.version, s.prefs.mainCurrency, s.prefs.shownCurrencies,
    ) { (m, list), cats, _, main, shown ->
        val byId = cats.associateBy { it.id }
        var missing = false
        val rows = list.map { t ->
            buildRow(t, t.categoryId?.let { byId[it] }, Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate(), main, shown, s.fx)
                .also { if (it.mainAmount == null) missing = true }
        }
        val others = shown.filter { !it.equals(main, true) }
        val days = rows.groupBy { it.date }.toSortedMap().map { (d, r) ->
            DayGroup(d, r, r.sumOf { it.mainAmount ?: 0.0 }, others.map { c ->
                Conversion(c, r.sumOf { x -> s.fx.convert(x.tx.price, x.tx.currency, c, x.date)?.times(if (x.isIncome) 1.0 else -1.0) ?: 0.0 })
            })
        }
        // Same per-record figures as shown under each row, so the cards always add up.
        fun total(c: String, income: Boolean) = Conversion(c, rows.filter { it.isIncome == income }.sumOf { it.amountIn(c) })
        val incConv = others.map { total(it, true) }
        val expConv = others.map { total(it, false) }
        val income = rows.filter { it.isIncome }.sumOf { it.mainAmount ?: 0.0 }
        val expense = -rows.filter { !it.isIncome }.sumOf { it.mainAmount ?: 0.0 }
        // Month balance in the other currencies, each row at its own day's rate.
        val balConv = shown.filter { !it.equals(main, true) }.map { c ->
            Conversion(c, rows.sumOf { r -> s.fx.convert(r.tx.price, r.tx.currency, c, r.date)?.times(if (r.isIncome) 1.0 else -1.0) ?: 0.0 })
        }
        MonthState(m, days, income, expense, balConv, incConv, expConv, main, missing, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MonthState(YearMonth.now()))

    fun quickCategories(onResult: (List<CategoryEntity>) -> Unit) {
        viewModelScope.launch {
            val usage = s.repo.categoryUsage(0).associate { it.categoryId to it.n }
            val cats = s.db.categories().all().filter { !it.isIncome }
            onResult(cats.sortedWith(compareByDescending<CategoryEntity> { usage[it.id] ?: 0 }.thenBy { it.position }))
        }
    }
}
