package com.monelog.app.search

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class TransactionSearchTest {
    private val today = LocalDate.of(2026, 6, 15)
    private fun cat(id: String, name: String, income: Boolean = false, parent: String? = null) =
        CategoryEntity(id = id, name = name, icon = "x", color = 0, isIncome = income, position = 0, parentCategoryId = parent)

    private val food = cat("food", "Food")
    private val coffee = cat("coffee", "Café", parent = "food")
    private val salary = cat("salary", "Salary", income = true)

    private fun rec(id: String, name: String, date: String, price: Double, c: CategoryEntity? = food, cur: String = "USD", note: String? = null): SearchRecord {
        val d = LocalDate.parse(date)
        val tx = TransactionEntity(id = id, name = name, description = note, price = price, currency = cur, categoryId = c?.id,
            from = d.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), completed = true)
        return SearchRecord(tx, c, if (c?.parentCategoryId != null) food else null, d)
    }

    private val all = listOf(
        rec("1", "Green tea", "2026-06-01", 4.5, coffee, note = "with Sam"),
        rec("2", "Tea and green cake", "2026-06-10", 12.0, coffee),
        rec("3", "Crème brûlée", "2026-05-20", 9.0),
        rec("4", "June pay", "2026-06-15", 1250.5, salary),
        rec("5", "Market", "2026-06-02", 10.0, cur = "EUR"),
        rec("6", "Green tea", "2026-07-01", 4.5, coffee),
        rec("7", "Odd one", "2026-01-01", 3.0, null, cur = "XXX"),
    )

    /** 1 EUR = 2 USD; nothing is known about XXX. */
    private val fx = TransactionSearch.Converter { a, from, to, _ ->
        when { from == to -> a; from == "EUR" && to == "USD" -> a * 2; from == "USD" && to == "EUR" -> a / 2; else -> null }
    }

    private fun run(q: TransactionQuery) = TransactionSearch.run(q, all, listOf("USD", "EUR"), today, fx)
    private fun ids(q: TransactionQuery) = run(q).records.map { it.tx.id }.sorted().joinToString("")
    private fun rule(op: TextOp, value: String, field: TextField = TextField.ANY) = ids(TransactionQuery(textRules = listOf(TextRule(field, op, value))))

    @Test fun placesKeepRecordsMadeInAnyOfThem() {
        val spots = mapOf("1" to com.monelog.app.location.Place("ES", "Andalusia", "Granada"), "2" to com.monelog.app.location.Place("ES", "Madrid", "Madrid"), "3" to com.monelog.app.location.Place("JP", "Kyoto", "Kyoto"))
        val placed = all.map { r -> SearchRecord(r.tx, r.category, null, r.date, spots[r.tx.id]?.let { com.monelog.app.data.LocationEntity(r.tx.id, 1.0, 1.0, countryCode = it.countryCode, region = it.region, city = it.city) }) }
        fun at(vararg p: String) = TransactionSearch.run(TransactionQuery(places = p.toSet()), placed, listOf("USD"), today, fx).records.map { it.tx.id }.sorted().joinToString("")
        assertEquals("12", at("ES"))
        assertEquals("13", at("ES/andalusia/granada", "JP"))
        assertEquals("457", at("none"))
    }

    @Test fun emptyQueryIsEverythingUpToToday() = assertEquals("123457", ids(TransactionQuery()))

    @Test fun everyKeywordMustMatchInAnyOrderOrField() {
        assertEquals("12", ids(TransactionQuery("tea GREEN")))
        assertEquals("1", ids(TransactionQuery("sam cafe")))
        assertEquals("", ids(TransactionQuery("tea salary")))
    }

    @Test fun quotesKeepWordsTogether() {
        assertEquals("1", ids(TransactionQuery("\"green tea\"")))
        assertEquals("1", ids(TransactionQuery("“green tea”")))
        assertEquals("12", ids(TransactionQuery("\"green tea"))) // still typing: the quote is not closed yet
    }

    @Test fun accentsDoNotMatterButVowelMarksDo() {
        assertEquals("3", ids(TransactionQuery("creme brulee")))
        assertFalse(TextFold.fold("कुल") == TextFold.fold("कल"))
    }

    @Test fun aNumberFindsTheAmount() {
        assertEquals("4", ids(TransactionQuery("1,250.50")))
        assertEquals("2", ids(TransactionQuery("tea 12")))
    }

    @Test fun decimalsOfAnAmountAreOptional() {
        val some = listOf(rec("a", "A", "2026-06-01", 1400.66), rec("b", "B", "2026-06-01", 14000.0), rec("c", "C", "2026-06-01", 0.5),
            rec("d", "D", "2026-06-01", 700.0, cur = "EUR"), rec("e", "E", "2026-06-01", 1400.0))
        fun find(s: String) = TransactionSearch.run(TransactionQuery(s), some, listOf("USD"), today, fx).records.map { it.tx.id }.sorted().joinToString("")
        listOf("1,400", "1400", "1400.").forEach { assertEquals(it, "ae", find(it)) } // 700 EUR is 1,400 USD, but was not entered so
        assertEquals("a", find("1,400.6"))
        assertEquals("a", find("1400.66"))
        assertEquals("e", find("1,400.00"))
        assertEquals("b", find("14,000"))
        assertEquals("", find("140"))
        assertEquals("c", find("0.5"))
        assertEquals("c", find("0"))
    }

    @Test fun textOperators() {
        assertEquals("12", rule(TextOp.CONTAINS, "tea"))
        assertEquals("1", rule(TextOp.STARTS_WITH, "green"))
        assertEquals("2", rule(TextOp.ENDS_WITH, "cake"))
        assertEquals("1", rule(TextOp.EQUALS, " green  TEA "))
        assertEquals("3457", rule(TextOp.NOT_CONTAINS, "tea"))
        assertEquals("23457", rule(TextOp.NOT_EQUALS, "green tea", TextField.NAME))
        assertEquals("", rule(TextOp.CONTAINS, "sam", TextField.NAME))
        assertEquals("1235", rule(TextOp.EQUALS, "food", TextField.CATEGORY)) // subcategories count
    }

    @Test fun rulesCombineAsAllOrAny() {
        val rules = listOf(TextRule(TextField.NAME, TextOp.STARTS_WITH, "green"), TextRule(TextField.NAME, TextOp.EQUALS, "market"))
        assertEquals("", ids(TransactionQuery(textRules = rules)))
        assertEquals("15", ids(TransactionQuery(textRules = rules, matchRules = MatchRules.ANY)))
    }

    @Test fun datesIncludeBothEnds() =
        assertEquals("125", ids(TransactionQuery(from = LocalDate.of(2026, 6, 1), to = LocalDate.of(2026, 6, 10))))

    @Test fun amountAsEnteredOrConverted() {
        assertEquals("25", ids(TransactionQuery(minAmount = 10.0, maxAmount = 12.0)))
        val converted = run(TransactionQuery(minAmount = 20.0, maxAmount = 20.0, amountCurrency = "USD"))
        assertEquals(listOf("5"), converted.records.map { it.tx.id })
        assertTrue(converted.missingRates) // the XXX record could not be compared
    }

    @Test fun typeCategoryAndCurrency() {
        assertEquals("4", ids(TransactionQuery(type = RecordType.INCOME)))
        assertEquals("12", ids(TransactionQuery(categoryIds = setOf("coffee"))))
        assertEquals("1235", ids(TransactionQuery(categoryIds = setOf("food"))))
        assertEquals("5", ids(TransactionQuery(currencies = setOf("eur"))))
    }

    @Test fun upcomingIsCountedAndOnlyShownWhenAsked() {
        val q = TransactionQuery("green")
        assertEquals(1, run(q).hiddenUpcoming)
        assertEquals("126", ids(q.copy(includeUpcoming = true)))
        assertEquals(0, run(q.copy(includeUpcoming = true)).hiddenUpcoming)
    }

    @Test fun sortsAndPagesButCountsAndTotalsEverything() {
        fun order(s: SortOrder) = run(TransactionQuery(sort = s)).records.joinToString("") { it.tx.id }
        assertEquals("425137", order(SortOrder.NEWEST))
        assertEquals("731524", order(SortOrder.OLDEST))
        assertEquals("452317", order(SortOrder.HIGHEST_AMOUNT)) // 10 EUR counts as 20 USD; no rate goes last
        assertEquals("132547", order(SortOrder.LOWEST_AMOUNT))
        val page = run(TransactionQuery("tea", limit = 1, offset = 1))
        assertEquals(listOf("1"), page.records.map { it.tx.id })
        assertEquals(2, page.count)
        assertEquals(16.5, page.totals.getValue("USD").expense, 1e-9)
        assertEquals(8.25, page.totals.getValue("EUR").expense, 1e-9)
    }
}
