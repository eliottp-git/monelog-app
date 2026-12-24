package com.monelog.app.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.monelog.app.Services
import com.monelog.app.search.MatchRules
import com.monelog.app.search.RecordType
import com.monelog.app.search.SearchResult
import com.monelog.app.search.SortOrder
import com.monelog.app.search.TransactionQuery
import com.monelog.app.ui.calendar.Row
import com.monelog.app.ui.calendar.buildRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** Rows of one day; [title] is null when the list is sorted by amount and has no days. */
data class ResultGroup(val title: LocalDate?, val rows: List<Row>)

data class SearchUi(val result: SearchResult, val groups: List<ResultGroup>, val currencies: List<String>)

class SearchViewModel(private val s: Services) : ViewModel() {
    /** Compose state, so what is typed is never a frame behind the text field. */
    var query by mutableStateOf(TransactionQuery())
        private set

    val categories = s.repo.categories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Currencies that records were entered in, for the filter. */
    val usedCurrencies = s.repo.usedCurrencies.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val ui: StateFlow<SearchUi?> = combine(
        s.search.observe(snapshotFlow { query }), snapshotFlow { query.sort }, s.prefs.mainCurrency, s.prefs.shownCurrencies,
    ) { result, sort, main, shown ->
        val rows = result.records.map { buildRow(it.tx, it.category, it.date, main, shown, s.fx) }
        val byDay = sort == SortOrder.NEWEST || sort == SortOrder.OLDEST
        val groups = if (byDay) rows.groupBy { it.date }.map { (d, r) -> ResultGroup(d, r) } else listOf(ResultGroup(null, rows))
        SearchUi(result, groups, (listOf(main) + shown).distinct())
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(block: (TransactionQuery) -> TransactionQuery) { query = block(query) }

    fun clearFilters() = update { TransactionQuery(keywords = it.keywords, sort = it.sort) }

    /** Rules left empty when the filter sheet closes are dropped. */
    fun dropBlankRules() = update { q ->
        val rules = q.textRules.filterNot { it.isBlank }
        q.copy(textRules = rules, matchRules = if (rules.size < 2) MatchRules.ALL else q.matchRules)
    }
}

/** How many filters are on, keywords and sorting aside. */
val TransactionQuery.filterCount: Int
    get() = textRules.count { !it.isBlank } + listOf(
        from != null || to != null, minAmount != null || maxAmount != null, type != RecordType.ALL,
        categoryIds.isNotEmpty(), currencies.isNotEmpty(), includeUpcoming,
    ).count { it }
