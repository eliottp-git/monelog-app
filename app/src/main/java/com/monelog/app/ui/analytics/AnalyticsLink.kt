package com.monelog.app.ui.analytics

import com.monelog.app.search.RecordType
import com.monelog.app.search.TransactionQuery
import java.time.LocalDate
import java.time.YearMonth

/**
 * The Analytics filters that count the same records as [q], or null when Analytics can't filter that
 * way (by words or amounts, or with an open start). Category ids must already include subcategories.
 */
fun analyticsFilters(q: TransactionQuery, today: LocalDate): Filters? {
    if (q.keywords.isNotBlank() || q.textRules.isNotEmpty() || q.minAmount != null || q.maxAmount != null) return null
    val period = when {
        q.from != null -> periodOf(q.from, q.to ?: today, today, q.includeUpcoming)
        q.to == null || q.to == today -> Period.All
        else -> return null
    }
    return Filters(
        period = period,
        categories = when {
            q.categoryIds.isNotEmpty() -> CategoryFilter(q.categoryIds - q.excludeCategoryIds, only = true)
            else -> CategoryFilter(q.excludeCategoryIds)
        },
        paidIn = q.currencies.mapTo(HashSet()) { it.uppercase() },
        places = q.places,
        includeUpcoming = q.includeUpcoming,
    )
}

/** The button of the period bar that covers these days, else a custom range. A period cut off at today is the whole one, as later days have nothing to count. */
private fun periodOf(from: LocalDate, to: LocalDate, today: LocalDate, upcoming: Boolean): Period {
    val month = YearMonth.from(from)
    val now = YearMonth.from(today)
    fun reaches(end: LocalDate) = to == end || (!upcoming && to >= today && to < end)
    return when {
        from.dayOfMonth != 1 -> Period.Custom(from, to)
        reaches(month.atEndOfMonth()) -> Period.Month(month)
        from.dayOfYear == 1 && reaches(LocalDate.of(from.year, 12, 31)) -> Period.Year(from.year)
        else -> listOf(3, 6, 12).firstOrNull { month == now.minusMonths(it - 1L) && reaches(now.atEndOfMonth()) }
            ?.let { Period.LastMonths(it) } ?: Period.Custom(from, to)
    }
}

/** Analytics opens on income when that is all the question was about. */
val TransactionQuery.opensOnIncome get() = type == RecordType.INCOME
