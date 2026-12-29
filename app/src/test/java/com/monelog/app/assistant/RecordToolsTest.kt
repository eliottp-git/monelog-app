package com.monelog.app.assistant

import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.PlaceSource
import com.monelog.app.data.TransactionEntity
import com.monelog.app.location.Place
import com.monelog.app.location.placeTree
import com.monelog.app.search.SearchRecord
import com.monelog.app.search.TransactionQuery
import com.monelog.app.search.TransactionSearch
import com.monelog.app.ui.analytics.CategoryFilter
import com.monelog.app.ui.analytics.Period
import com.monelog.app.ui.analytics.analyticsFilters
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class RecordToolsTest {
    private fun cat(id: String, name: String, income: Boolean = false, parent: String? = null) =
        CategoryEntity(id = id, name = name, icon = "x", color = 0, isIncome = income, position = 0, parentCategoryId = parent)

    private val food = cat("food", "Food")
    private val coffee = cat("coffee", "Café", parent = "food")
    private val rent = cat("rent", "Rent")
    private val salary = cat("salary", "Salary", income = true)

    private fun rec(id: String, name: String, date: String, price: Double, c: CategoryEntity?, cur: String = "THB", note: String? = null, place: Place? = null): SearchRecord {
        val d = LocalDate.parse(date)
        val tx = TransactionEntity(id = id, name = name, description = note, price = price, currency = cur, categoryId = c?.id,
            from = d.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), completed = true)
        return SearchRecord(tx, c, if (c?.parentCategoryId != null) food else null, d,
            place?.let { LocationEntity(id, 0.0, 0.0).named(it, PlaceSource.LOOKUP) })
    }

    private val all = listOf(
        rec("1", "Latte", "2026-05-02", 100.0, coffee),
        rec("2", "Rent", "2026-05-01", 9000.0, rent),
        rec("3", "Dinner", "2026-05-20", 500.0, food),
        rec("4", "Pay", "2026-05-25", 50000.0, salary),
        rec("5", "latte", "2026-06-03", 120.0, coffee, note = "with Sam"),
        rec("6", "Hotel meal", "2026-06-10", 20.0, food, cur = "USD"),
        rec("7", "Mystery", "2026-06-12", 30.0, null),
        rec("8", "Rent", "2026-07-01", 9000.0, rent),
        rec("9", "Token", "2026-06-04", 5.0, food, cur = "XXX"),
    )

    private val placed = listOf(
        rec("a", "Espresso", "2026-06-15", 100.0, coffee, place = Place("IT", "Veneto", "Venice")),
        rec("b", "Latte", "2026-06-14", 50.0, coffee, place = Place("IT", "Veneto", "Venice")),
        rec("c", "Pasta", "2026-06-15", 400.0, food, place = Place("IT", "Lazio", "Rome")),
        rec("d", "Tapas", "2026-06-15", 300.0, food, place = Place("ES", "Andalusia", "Granada")),
        rec("e", "Lunch", "2026-06-15", 70.0, food, place = Place("NI", "Granada", "Granada")),
        rec("f", "Bagel", "2026-06-13", 90.0, food, place = Place("US", "New York", "New York")),
        rec("g", "Museum", "2026-06-13", 60.0, null, place = Place("US", "New York", "Buffalo")),
        rec("h", "Peach", "2026-06-13", 10.0, food, place = Place("US", "Georgia", "Atlanta")),
        rec("i", "Khinkali", "2026-06-13", 20.0, food, place = Place("GE", "Tbilisi", "Tbilisi")),
    )
    private var records = all

    /** 1 USD = 32 THB; nothing is known about XXX. */
    private val source = object : RecordSource {
        override suspend fun search(query: TransactionQuery) = TransactionSearch.run(query, records, listOf("THB"), today(), converter)
        override suspend fun categories() = listOf(food, coffee, rent, salary)
        override suspend fun places() = placeTree(records.map { it.location?.place })
        override val mainCurrency = "THB"
        override val converter = TransactionSearch.Converter { a, from, to, _ ->
            when { from == to -> a; from == "USD" && to == "THB" -> a * 32; from == "THB" && to == "USD" -> a / 32; else -> null }
        }
        override fun today() = LocalDate.of(2026, 6, 15)
    }

    // Unit tests run in the app module's folder.
    private val definitions = ToolDefinitions.parse(File("src/main/assets/${ToolDefinitions.FILE}").readText())
    private val tools = RecordTools(definitions, source)

    private fun run(tool: String, inputs: String = "{}") = runBlocking { tools.run(tool, inputs).result }
    private fun card(tool: String, inputs: String) = runBlocking { tools.run(tool, inputs).card }
    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content
    private fun JsonObject.list(key: String) = getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.notes() = (get("notes") as? JsonArray).orEmpty().joinToString { it.jsonPrimitive.content }

    @Test fun everyToolIsDescribedAndRuns() {
        assertEquals(listOf("list_categories", "list_places", "search_records", "get_totals", "get_breakdown", "compare_periods", "get_top_records",
            "show_records", "show_chart", "show_analytics_button"), definitions.map { it.name })
        val required = mapOf("get_breakdown" to """{"group_by":"month"}""",
            "compare_periods" to """{"from":"2026-06-01","to":"2026-06-15","compare_from":"2026-05-01","compare_to":"2026-05-15"}""",
            "show_records" to """{"title":"T"}""", "show_chart" to """{"title":"T","from":"2026-04-01","group_by":"month"}""")
        definitions.forEach { d ->
            assertNull(d.name, run(d.name, required[d.name] ?: "{}")["error"])
            // Every input the model is told about has to be understood.
            d.inputs.forEach { i ->
                val schema = d.inputSchema.getValue("properties").jsonObject.getValue(i).jsonObject
                val value = schema["enum"]?.jsonArray?.first()?.toString() ?: when (schema.text("type")) {
                    "integer", "number" -> "1"
                    "boolean" -> "true"
                    "array" -> when (i) { "categories" -> """["Food"]"""; "exclude_categories" -> """["Rent"]"""; "text" -> """["latte"]"""; "places" -> """["No Location"]"""; else -> """["THB"]""" }
                    else -> when (i) { "keywords" -> "\"latte\""; "title" -> "\"T\""; else -> "\"2026-06-01\"" }
                }
                val base = required[d.name]?.let { kotlinx.serialization.json.Json.parseToJsonElement(it).jsonObject }.orEmpty()
                val inputs = JsonObject(base + (i to kotlinx.serialization.json.Json.parseToJsonElement(value)))
                val error = run(d.name, inputs.toString()).text("error")
                assertTrue("${d.name} $inputs: $error", error == null || listOf("is after to", "single point", "Give both", "must be day").any { it in error })
            }
        }
    }

    @Test fun totalsConvertAndLeaveOutWhatIsStillToCome() {
        val r = run("get_totals", """{"from":"2026-06-01","to":"2026-07-31"}""")
        assertEquals("790.00", r.text("expenses")) // 120 + 20 × 32 + 30
        assertEquals("0.00", r.text("income"))
        assertEquals("-790.00", r.text("net"))
        assertEquals("15", r.text("days"))
        assertEquals("52.67", r.text("average_expenses_per_day"))
        assertTrue(r.notes(), "not over yet" in r.notes() && "1 matching records dated after today" in r.notes() && "1 records have no known exchange rate" in r.notes())
        assertEquals("9790.00", run("get_totals", """{"from":"2026-06-01","to":"2026-07-31","include_upcoming":true}""").text("expenses"))
    }

    @Test fun categoriesGoByNameWithTheirSubcategories() {
        assertEquals("3", run("search_records", """{"categories":["food"],"from":"2026-06-01"}""").text("count"))
        assertEquals("2", run("search_records", """{"categories":["Cafe"]}""").text("count"))
        val e = run("get_totals", """{"categories":["Groceries"]}""").text("error")!!
        assertTrue(e, "no category named \"Groceries\"" in e && "Food" in e)
        val list = run("list_categories")
        assertEquals("Food", list.list("categories").single { it.text("name") == "Café" }.text("parent"))
        assertEquals("1", list.text("records_without_category"))
        assertEquals(listOf("Salary"), run("list_categories", """{"type":"income"}""").list("categories").map { it.text("name") })
    }

    @Test fun placesGoByNameAndSayWhatMayBeMissing() {
        records = all + placed
        // "How much did I spend in Italy today?"
        val today = run("get_totals", """{"places":["italy"],"from":"2026-06-15","to":"2026-06-15","type":"expense"}""")
        assertEquals("500.00", today.text("expenses"))
        assertEquals(listOf("Italy"), today.getValue("places").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(today.notes(), "no location" in today.notes())
        // "How much was my average coffee spend in Venice?"
        val coffee = run("get_totals", """{"places":["Venice"],"categories":["Café"],"type":"expense"}""")
        assertEquals("75.00", coffee.text("average_per_expense_record"))
        assertTrue(coffee.notes(), "2 more records match everything but have no location" in coffee.notes())
        assertEquals("2", run("get_totals", """{"places":["Rome","ES"],"type":"expense"}""").text("expense_records"))

        // One name, several places.
        fun names(p: String) = run("search_records", """{"places":["$p"]}""").let { it.text("error") ?: it.list("records").joinToString { r -> r.text("name")!! } }
        assertTrue(names("Granada"), names("Granada").let { "more than one" in it && "Granada, Andalusia, Spain" in it && "Granada, Nicaragua" in it })
        assertEquals("Tapas", names("Granada, Spain"))
        assertEquals("Bagel", names("New York"))
        assertEquals(setOf("Bagel", "Museum"), names("New York, United States").split(", ").toSet())
        assertTrue(names("Georgia"), "GE (the country)" in names("Georgia"))
        assertEquals("Khinkali", names("GE"))
        assertEquals("Peach", names("Georgia, United States"))
        assertTrue(names("Paris"), "list_places" in names("Paris"))

        val list = run("list_places")
        assertEquals("9", list.text("records_without_location"))
        assertEquals("country 3", list.list("places").single { it.text("name") == "Italy" }.let { it.text("level") + " " + it.text("records") })
        val cities = run("get_breakdown", """{"group_by":"city","categories":["Café"]}""").list("groups")
        assertEquals(listOf("No Location null 220.00", "Venice Veneto, Italy 150.00"), cities.map { "${it.text("city")} ${it.text("parent")} ${it.text("total")}" })
        assertEquals("Italy", run("get_breakdown", """{"group_by":"country","from":"2026-06-14"}""").list("groups").first().text("country"))
        // A card and Analytics carry the same filter.
        val card = card("show_analytics_button", """{"places":["Venice"]}""") as AnswerCard.Analytics
        assertEquals(setOf("IT/veneto/venice"), analyticsFilters(card.query, source.today())!!.places)
    }

    @Test fun placesAreOnlySentWhenAskedFor() {
        records = placed
        val sent = listOf("search_records", "get_totals", "get_top_records").joinToString { run(it).toString() } + run("show_records", """{"title":"T"}""")
        assertFalse(sent, listOf("Venice", "Italy", "latitude").any { it in sent })
    }

    @Test fun searchPagesAndShowsAmountsAsEntered() {
        val r = run("search_records", """{"limit":2,"offset":1}""")
        assertEquals(listOf("Hotel meal", "Token"), r.list("records").map { it.text("name") })
        assertEquals("640.00", r.list("records")[0].text("amount"))
        assertEquals("20.00 USD", r.list("records")[0].text("entered_as"))
        assertEquals("null", r.list("records")[1].text("amount"))
        assertEquals("5", r.text("more_records"))
        assertEquals("Rent", run("search_records", """{"sort":"oldest","limit":1}""").list("records").single().text("name"))
    }

    @Test fun breakdownByCategoryNameAndMonth() {
        val byCategory = run("get_breakdown", """{"group_by":"category","from":"2026-06-01"}""")
        assertEquals(listOf("Food 640.00", "Café 120.00", "No Category 30.00"), byCategory.list("groups").map { it.text("category") + " " + it.text("total") })
        assertEquals("81.0", byCategory.list("groups")[0].text("percent"))
        val byName = run("get_breakdown", """{"group_by":"name","categories":["Café"]}""").list("groups").single()
        assertEquals("latte 220.00 2", "${byName.text("name")} ${byName.text("total")} ${byName.text("count")}")
        val byMonth = run("get_breakdown", """{"group_by":"month","from":"2026-04-01"}""")
        assertEquals(listOf("2026-04 0.00", "2026-05 9600.00", "2026-06 790.00"), byMonth.list("groups").map { it.text("month") + " " + it.text("total") })
        assertEquals("3463.33", byMonth.text("average_per_month"))
        assertEquals(listOf("2026-06"), byMonth.getValue("incomplete_groups").jsonArray.map { it.jsonPrimitive.content })
        assertTrue("most is 100" in run("get_breakdown", """{"group_by":"day","from":"2025-01-01"}""").text("error")!!)
    }

    @Test fun comparisonGivesTheChangeAndWarnsAboutUnequalPeriods() {
        val r = run("compare_periods", """{"from":"2026-06-01","to":"2026-06-15","compare_from":"2026-05-01","compare_to":"2026-05-15"}""")
        assertEquals("790.00", r.getValue("period").jsonObject.text("total"))
        assertEquals("9100.00", r.getValue("compared_with").jsonObject.text("total"))
        assertEquals("-8310.00 -91.3", r.text("change") + " " + r.text("change_percent"))
        assertEquals("Rent", r.list("categories")[0].text("category"))
        assertNull(r["notes"])
        assertTrue("15 and 31 days" in run("compare_periods", """{"from":"2026-06-01","to":"2026-06-30","compare_from":"2026-05-01","compare_to":"2026-05-31"}""").notes())
        assertTrue("required" in run("compare_periods", """{"from":"2026-06-01"}""").text("error")!!)
    }

    @Test fun biggestRecordsCompareInOneCurrency() =
        assertEquals(listOf("Hotel meal", "latte"), run("get_top_records", """{"from":"2026-06-01","limit":2}""").list("records").map { it.text("name") })

    @Test fun textLooksOnlyInNamesAndNotes() {
        // Keywords also find the category and the amount; text does not.
        assertEquals("1", run("search_records", """{"keywords":"9000","to":"2026-05-31"}""").text("count"))
        assertEquals("0", run("search_records", """{"text":["9000"]}""").text("count"))
        assertEquals("0", run("search_records", """{"text":["cafe"]}""").text("count"))
        assertEquals("1", run("search_records", """{"text":["sam"]}""").text("count"))
        assertEquals("3", run("search_records", """{"text":["LATTE","meal"]}""").text("count"))
        assertEquals("2", run("search_records", """{"text":"latte"}""").text("count"))
    }

    @Test fun exclusionsAndTopGroups() {
        val r = run("get_breakdown", """{"group_by":"category","from":"2026-05-01","to":"2026-05-31","limit":2}""")
        assertEquals(listOf("Rent 9000.00", "Food 500.00"), r.list("groups").map { it.text("category") + " " + it.text("total") })
        assertEquals("100.00", r.getValue("other_groups").jsonObject.text("total"))
        // A category takes its subcategories along.
        assertEquals(listOf("Rent"), run("get_breakdown", """{"group_by":"category","to":"2026-05-31","exclude_categories":["Food"]}""").list("groups").map { it.text("category") })
    }

    @Test fun listsAndChartsAreShownOnlyWhenThereIsSomethingToShow() {
        val list = card("show_records", """{"title":"Coffee","categories":["Café"],"sort":"highest_amount"}""") as AnswerCard.Records
        assertEquals("Coffee", list.title)
        assertEquals(listOf("5", "1"), runBlocking { source.search(list.query) }.records.map { it.tx.id })
        assertNull(card("show_records", """{"title":"None","text":["zzz"]}"""))
        assertEquals("false", run("show_records", """{"title":"None","text":["zzz"]}""").text("shown"))
        val chart = card("show_chart", """{"title":"Food","from":"2026-05-01","group_by":"month","categories":["Food"]}""") as AnswerCard.Chart
        assertEquals(setOf("food", "coffee"), chart.query.categoryIds)
        assertTrue("single point" in run("show_chart", """{"title":"x","from":"2026-06-01","group_by":"month"}""").text("error")!!)
        assertNull(card("show_chart", """{"title":"x","from":"2026-05-01","group_by":"month","text":["zzz"]}"""))
    }

    @Test fun analyticsOpensOnTheSamePeriodAndCategories() {
        fun filters(inputs: String) = analyticsFilters((card("show_analytics_button", inputs) as AnswerCard.Analytics).query, source.today())!!
        assertEquals(Period.Month(YearMonth.of(2026, 5)), filters("""{"from":"2026-05-01","to":"2026-05-31"}""").period)
        assertEquals(Period.Month(YearMonth.of(2026, 6)), filters("""{"from":"2026-06-01","to":"2026-06-15"}""").period)
        assertEquals(Period.Year(2026), filters("""{"from":"2026-01-01","to":"2026-06-15"}""").period)
        assertEquals(Period.LastMonths(12), filters("""{"from":"2025-07-01","to":"2026-06-15"}""").period)
        assertEquals(Period.Custom(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 20)), filters("""{"from":"2026-05-01","to":"2026-05-20"}""").period)
        assertEquals(Period.All, filters("{}").period)
        assertEquals(CategoryFilter(setOf("food", "coffee"), only = true), filters("""{"categories":["Food"]}""").categories)
        assertEquals(CategoryFilter(setOf("rent")), filters("""{"exclude_categories":["Rent"]}""").categories)
        assertNull(analyticsFilters(TransactionQuery(keywords = "x"), source.today()))
    }

    @Test fun mistakesComeBackAsErrorsAndBlanksAreIgnored() {
        assertTrue("no input colour" in run("get_totals", """{"colour":"red"}""").text("error")!!)
        assertTrue("yyyy-MM-dd" in run("get_totals", """{"from":"June"}""").text("error")!!)
        assertTrue("is after to" in run("get_totals", """{"from":"2026-06-02","to":"2026-06-01"}""").text("error")!!)
        assertTrue("one JSON object" in run("get_totals", "[1").text("error")!!)
        assertTrue("limit must be" in run("get_top_records", """{"limit":500}""").text("error")!!)
        assertTrue("no tool named drop" in run("drop").text("error")!!)
        assertEquals(run("get_totals"), run("get_totals", """{"from":null,"keywords":"","categories":[]}"""))
        assertEquals(run("get_totals"), run("get_totals", ""))
    }
}
