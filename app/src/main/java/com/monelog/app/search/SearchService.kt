package com.monelog.app.search

import com.monelog.app.data.Prefs
import com.monelog.app.data.Recurrence
import com.monelog.app.data.Repository
import com.monelog.app.fx.FxRepository
import com.monelog.app.location.PlaceNode
import com.monelog.app.location.placeTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Runs a [TransactionQuery] over this phone's records. The one entry point for every kind of caller. */
class SearchService(private val repo: Repository, private val fx: FxRepository, private val prefs: Prefs) {
    /** Every saved record, plus repeats that have no saved row yet, as far ahead as the calendar goes. */
    private val records: Flow<List<SearchRecord>> = combine(
        repo.transactionsBetween(Long.MIN_VALUE, Long.MAX_VALUE), repo.rules, repo.baseKeys, repo.categories, repo.locations,
    ) { saved, rules, keys, cats, places ->
        val zone = ZoneId.systemDefault()
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val lastMonth = maxOf(YearMonth.now().plusMonths(12), saved.lastOrNull()?.let { YearMonth.from(day(it.from)) } ?: YearMonth.now())
        val taken = keys.mapTo(HashSet()) { it.base_id + "|" + it.base_date }
        val generated = rules.flatMap { r ->
            Recurrence.dates(r, Recurrence.startDate(r), lastMonth.atEndOfMonth())
                .filter { "${r.id}|$it" !in taken }
                .map { Recurrence.occurrence(r, it, Recurrence.virtualId(r.id, it)) }
        }
        val byId = cats.associateBy { it.id }
        (saved + generated).map { t ->
            val cat = t.categoryId?.let { byId[it] }
            SearchRecord(t, cat, cat?.parentCategoryId?.let { byId[it] }, day(t.from), places[t.id])
        }
    }

    /** The places of every record up to today, for filters. */
    val places: Flow<List<PlaceNode>> = records.map { all -> LocalDate.now().let { today -> placeTree(all.filter { it.date <= today }.map { it.location?.place }) } }
        .distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Results that stay up to date as the query, the records or the exchange rates change. */
    fun observe(queries: Flow<TransactionQuery>): Flow<SearchResult> =
        combine(queries, records, fx.version, prefs.mainCurrency, prefs.shownCurrencies) { q, all, _, main, shown ->
            TransactionSearch.run(q, all, (listOf(main) + shown).distinct(), LocalDate.now(), fx::convert)
        }.conflate().flowOn(Dispatchers.Default)

    /** One answer, for callers that ask once. Throws [InvalidQueryException] when the query makes no sense. */
    suspend fun search(query: TransactionQuery): SearchResult {
        query.requireValid()
        fx.loadCache()
        return observe(flowOf(query)).first()
    }
}
