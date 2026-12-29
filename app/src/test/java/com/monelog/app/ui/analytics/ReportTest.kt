package com.monelog.app.ui.analytics

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ReportTest {
    private fun cat(id: String, income: Boolean = false) = CategoryEntity(id = id, name = id, icon = "other", color = 0, isIncome = income, position = 0)
    private val food = cat("food"); private val rent = cat("rent"); private val fun_ = cat("fun"); private val pay = cat("pay", income = true)
    private val cats = listOf(food, rent, fun_, pay)
    private val today = LocalDate.of(2026, 3, 18)

    private fun item(c: CategoryEntity?, amount: Double, day: LocalDate, currency: String = "USD") = Item(
        TransactionEntity(id = "$c$amount$day", name = "x", price = amount, currency = currency, categoryId = c?.id, from = 0, completed = true),
        c, day, mapOf("USD" to amount))

    private fun march(day: Int) = LocalDate.of(2026, 3, day)
    private val items = listOf(
        item(rent, 500.0, march(1)), item(food, 20.0, march(2)), item(food, 30.0, march(18)), item(fun_, 10.0, march(5)),
        item(null, 5.0, march(6)), item(pay, 1000.0, march(1)), item(rent, 70.0, march(30)),
    )

    private fun report(categories: CategoryFilter = CategoryFilter.All, upcoming: Boolean = false, from: LocalDate = march(1), to: LocalDate = march(31), list: List<Item> = items) =
        buildReport(list, cats, Filters(categories = categories, includeUpcoming = upcoming), from, to, today, listOf("USD"))

    @Test fun everyCategoryIsSelectedByDefaultEvenOnesAddedLater() {
        assertTrue(CategoryFilter.All.shows("anything"))
        assertEquals(565.0, report().expenses.total["USD"]!!, 0.0)
        assertEquals(1000.0, report().income.total["USD"]!!, 0.0)
    }

    @Test fun aPlaceKeepsOnlyRecordsMadeThereAndStillListsTheOthers() {
        val here = com.monelog.app.data.LocationEntity("x", 1.0, 1.0, countryCode = "ES", region = "Andalusia", city = "Granada")
        val list = items.mapIndexed { i, it -> if (i == 1) it.copy(location = here) else it }
        val r = buildReport(list, cats, Filters(places = setOf("ES/andalusia")), march(1), march(31), today, listOf("USD"))
        assertEquals(20.0, r.expenses.total["USD"]!!, 0.0)
        assertEquals(0, r.income.count)
        assertEquals(listOf("Spain", "No Location"), r.places.map { it.name })
    }

    @Test fun excludingOneKeepsTheRest() {
        val r = report(CategoryFilter.All.without("rent"))
        assertEquals(listOf("food", "fun", NO_CATEGORY), r.expenses.byCategory.map { it.key })
        assertTrue(r.showsIncome)
    }

    @Test fun unselectAllThenPickingOneShowsJustThatOne() {
        assertEquals(CategoryFilter.only("food"), CategoryFilter.None.toggle("food"))
        val r = report(CategoryFilter.only("food"))
        assertEquals(50.0, r.expenses.total["USD"]!!, 0.0)
        assertTrue(r.showsExpenses)
        assertFalse(r.showsIncome)
    }

    @Test fun togglingTwiceChangesNothing() {
        for (f in listOf(CategoryFilter.All, CategoryFilter.None, CategoryFilter.only("food"))) assertEquals(f, f.toggle("rent").toggle("rent"))
    }

    @Test fun coloursStayWithTheirCategoryWhenFiltering() {
        val before = report().expenses.byCategory.associate { it.key to it.color }
        val after = report(CategoryFilter.All.without("rent")).expenses.byCategory.associate { it.key to it.color }
        assertEquals(before - "rent", after)
        assertEquals(before.size, before.values.toSet().size)
    }

    @Test fun everyCategoryIsOnTheChart() {
        val many = (1..15).map { cat("c$it") }
        val r = report(list = many.mapIndexed { i, c -> item(c, i + 1.0, march(1)) })
        assertEquals(15, r.expenses.byCategory.size)
        assertEquals(15, r.expenses.byCategory.map { it.color }.toSet().size)
    }

    @Test fun upcomingRecordsAreToldApartUntilCounted() {
        val r = report()
        assertEquals(Upcoming(1, 70.0, 0.0), r.upcoming)
        assertEquals(18, r.expenses.series[Grain.Day]!!.size)
        val counted = report(upcoming = true)
        assertEquals(635.0, counted.expenses.total["USD"]!!, 0.0)
        assertEquals(r.upcoming, counted.upcoming)
        assertEquals(31, counted.expenses.series[Grain.Day]!!.size)
    }

    @Test fun aFutureMonthShowsItsUpcomingRecords() {
        val april = LocalDate.of(2026, 4, 1)
        val r = report(from = april, to = april.plusDays(29), list = listOf(item(rent, 500.0, april)))
        assertTrue(r.allUpcoming)
        assertEquals(500.0, r.expenses.total["USD"]!!, 0.0)
    }

    @Test fun weeksStartOnMondayAndStayInsideThePeriod() {
        val weeks = report(upcoming = true).expenses.series[Grain.Week]!!
        // March 2026 starts on a Sunday and ends on a Tuesday.
        assertEquals(listOf(march(1), march(2), march(9), march(16), march(23), march(30)), weeks.map { it.start })
        assertEquals(march(31), weeks.last().end)
        assertEquals(35.0, weeks[1].total, 0.0)
    }

    @Test fun everyStepSizeAddsUpToTheSameTotal() {
        val list = items + item(food, 40.0, LocalDate.of(2025, 11, 3)) + item(rent, 60.0, LocalDate.of(2025, 12, 31))
        val r = report(from = LocalDate.of(2025, 11, 1), list = list)
        for (g in Grain.entries) assertEquals(r.expenses.total["USD"]!!, r.expenses.series[g]!!.sumOf { it.total }, 1e-9)
        assertEquals(listOf("Nov '25", "Dec", "Jan '26", "Feb", "Mar"), r.expenses.series[Grain.Month]!!.map { it.label })
    }

    @Test fun theStepSuitsTheLengthOfThePeriod() {
        assertEquals(Grain.Day, report().defaultGrain)
        assertEquals(Grain.Week, report(from = LocalDate.of(2026, 1, 1)).defaultGrain)
        assertEquals(Grain.Month, report(from = LocalDate.of(2025, 4, 1)).defaultGrain)
    }

    @Test fun aTouchFindsALonePaymentNearby() {
        val s = listOf(Series(androidx.compose.ui.graphics.Color.Red, List(365) { if (it == 100) 5.0 else 0.0 }))
        assertEquals(100, nearestWithData(s, 93, 10))
        assertEquals(100, nearestWithData(s, 105, 10))
        assertEquals(50, nearestWithData(s, 50, 10))
    }

    @Test fun switchingBetweenMonthAndYearStaysAroundTheMonthLookedAt() {
        val f = Filters(period = Period.Month(YearMonth.of(2025, 10))).withPeriod(Period.LastMonths(3))
        assertEquals(YearMonth.of(2025, 10), f.anchor)
        assertEquals(YearMonth.of(2024, 10), f.withPeriod(Period.Year(2024)).anchor)
    }
}
