package com.monelog.app.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.monelog.app.data.Prefs
import com.monelog.app.data.Recurrence
import com.monelog.app.data.Repository
import com.monelog.app.data.TransactionEntity
import com.monelog.app.fx.FxRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** [initial] is what the screen opens on, such as the month the feed was showing. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(private val repo: Repository, private val fx: FxRepository, private val prefs: Prefs, initial: Filters = Filters()) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    val filters = MutableStateFlow(initial)
    val categories = repo.categories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Categories greyed out in the captions of the charts; the figures still count them. */
    val hidden = MutableStateFlow(emptySet<String>())

    private fun dayOf(t: TransactionEntity) = Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate()

    private fun range(p: Period, earliest: LocalDate): Pair<LocalDate, LocalDate> {
        val today = LocalDate.now()
        return when (p) {
            is Period.Month -> p.month.atDay(1) to p.month.atEndOfMonth()
            is Period.LastMonths -> YearMonth.now().minusMonths(p.n - 1L).atDay(1) to YearMonth.now().atEndOfMonth()
            is Period.Year -> LocalDate.of(p.year, 1, 1) to LocalDate.of(p.year, 12, 31)
            Period.All -> minOf(earliest, today) to today
            is Period.Custom -> p.from to p.to
        }
    }

    private val earliest = repo.earliest().map { it?.let { ms -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() } ?: LocalDate.now() }

    private val records = combine(filters, earliest) { f, e -> range(f.period, e) }.distinctUntilChanged()
        .flatMapLatest { r ->
            val start = r.first.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = r.second.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            combine(repo.transactionsBetween(start, end), repo.rules, repo.baseKeys, repo.locations) { saved, rules, keys, places ->
                val tomorrow = LocalDate.now().plusDays(1)
                // Repeats after today have no saved row yet, so they come from their rule.
                val generated = if (r.second < tomorrow) emptyList() else {
                    val taken = keys.mapTo(HashSet()) { it.base_id + "|" + it.base_date }
                    rules.flatMap { rule ->
                        Recurrence.dates(rule, maxOf(r.first, tomorrow), r.second)
                            .filter { "${rule.id}|$it" !in taken }
                            .map { Recurrence.occurrence(rule, it, Recurrence.virtualId(rule.id, it)) }
                    }
                }
                Triple(r, saved + generated, places)
            }
        }

    val report: StateFlow<Report?> = combine(
        records, repo.categories, filters, fx.version, combine(prefs.mainCurrency, prefs.shownCurrencies) { m, sh -> (listOf(m) + sh).distinct() },
    ) { (range, list, places), cats, f, _, shown ->
        val byId = cats.associateBy { it.id }
        val display = f.showIn?.takeIf { it in shown } ?: shown.first()
        val currencies = listOf(display) + shown.filter { it != display }
        var missing = false
        val items = list.map { t ->
            val date = dayOf(t)
            Item(t, t.categoryId?.let { byId[it] }, date, currencies.associateWith { c ->
                fx.convert(t.price, t.currency, c, date) ?: run { missing = true; 0.0 }
            }, places[t.id])
        }
        buildReport(items, cats, f, range.first, range.second, LocalDate.now(), currencies, missing)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(block: (Filters) -> Filters) { filters.value = block(filters.value) }

    fun setCategories(c: CategoryFilter) {
        // A greyed-out caption must not keep a category that was just asked for off the charts.
        hidden.value = emptySet()
        update { it.copy(categories = c) }
    }

    fun setPlaces(keys: Set<String>) { hidden.value = emptySet(); update { it.copy(places = keys) } }

    fun clearFilters() { hidden.value = emptySet(); update { it.copy(categories = CategoryFilter.All, places = emptySet()) } }

    fun setHidden(keys: Set<String>) { hidden.value = keys }
}
