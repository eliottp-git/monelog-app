package com.monelog.app.ui.analytics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.work.testing.WorkManagerTestInitHelper
import com.monelog.app.MainActivity
import com.monelog.app.MonelogApp
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.TransactionEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** From the feed into analytics and back out of a filter, in the real app. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w411dp-h2400dp-420dpi")
class AnalyticsFlowTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var activity: ActivityScenario<MainActivity>
    private val month = YearMonth.now().minusMonths(1)
    private val names = listOf("Rent", "Food", "Travel", "Coffee", "Sport", "Gifts", "Fuel", "Health", "Work", "Clothes")

    @Before fun setUp() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as TestApp
        app.start()
        val s = app.services
        s.prefs.setShownCurrencies(listOf("USD"))
        fun cat(n: String, i: Int, income: Boolean = false) = CategoryEntity(id = "id-$n", name = n, icon = "food", color = 0xFF4494F1.toInt(), isIncome = income, position = i)
        s.db.categories().upsert(names.mapIndexed { i, n -> cat(n, i) } + cat("Pay", 0, true))
        fun tx(n: String, m: YearMonth, day: Int, amount: Double) = TransactionEntity(id = "$n-$m-$day", name = "$n item", price = amount, currency = "USD", categoryId = "id-$n",
            from = m.atDay(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true)
        val rows = (0L..5L).flatMap { back ->
            val m = YearMonth.now().minusMonths(back)
            names.flatMapIndexed { i, n -> (1..(if (i == 0) 1 else 4)).map { k -> tx(n, m, (i * 5 + k * 7 + back.toInt()) % 28 + 1, if (i == 0) 600.0 else 20.0 + (i * 37 + k * 53 + back * 29) % 140) } } + tx("Pay", m, 1, 3000.0)
        } + tx("Food", YearMonth.now().plusMonths(1), 3, 77.0)
        s.db.transactions().upsert(rows)
        activity = ActivityScenario.launch(MainActivity::class.java)
        Unit
    }

    @After fun tearDown() = activity.close()

    private fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun chip(m: YearMonth) = m.format(java.time.format.DateTimeFormatter.ofPattern("MMM ''yy", java.util.Locale.US)).uppercase()

    /** Saves what is on screen when the `shots` property names a folder. */
    private fun shot(name: String) {
        val dir = System.getProperty("shots").orEmpty().ifEmpty { return }
        ui.waitForIdle()
        activity.onActivity {
            // The top window, which is the sheet when one is open.
            val v = WindowInspector.getGlobalWindowViews().last()
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** A row of the category sheet, not the caption of the same name behind it. */
    private fun sheetRow(name: String) = hasText(name) and isToggleable() and hasAnyDescendant(hasText("Only"))

    private fun openMonth() {
        waitFor(" item")
        // The feed opens on today, which can be past the month chips.
        val up = hasContentDescription("Back to the 1st of the month")
        if (ui.onAllNodes(up).fetchSemanticsNodes().isNotEmpty()) ui.onNode(up).performClick()
        waitFor(chip(month))
        ui.onNodeWithText(chip(month)).performClick()
        waitFor("Rent item")
    }

    @Test fun analyticsOpensOnTheMonthOfTheFeed() {
        openMonth()
        ui.onNodeWithContentDescription("Analytics").performClick()
        waitFor("All Categories")
        ui.onNodeWithText(chip(month)).assertExists()
        waitFor("Records")
        shot("month")
    }

    @Test fun aFutureMonthShowsWhatIsStillToCome() {
        openMonth()
        ui.onNodeWithText(chip(YearMonth.now().plusMonths(1))).performClick()
        waitFor("77.00")
        ui.onNodeWithContentDescription("Analytics").performClick()
        waitFor("All of this is still to come")
        waitFor("-$77.00")
        ui.onNodeWithContentDescription("Previous").performClick()
        ui.waitUntilDoesNotExist(hasText("All of this is still to come"), 10_000)
        shot("current")
    }

    @Test fun aCategoryIconOpensThatCategoryAndClearingGoesBackToAll() {
        openMonth()
        shot("feed")
        ui.onAllNodes(SemanticsMatcher("icon of Travel") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show Travel in analytics" })
            .onFirst().performClick()
        waitFor("Clear Filter")
        waitFor("Records")
        waitFor("Only Travel")
        ui.onNodeWithText(chip(month)).assertExists()
        ui.onNodeWithText("Income").assertDoesNotExist()
        shot("travel")
        // The four records behind it; opening one and coming back keeps the filter.
        waitFor("4 in this period")
        ui.onAllNodesWithText("Travel item").assertCountEquals(4).onFirst().performScrollTo().performClick()
        ui.waitUntilDoesNotExist(hasText("4 in this period", substring = true), 10_000)
        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("4 in this period")
        waitFor("Only Travel")
        ui.onNodeWithText("Clear Filter").performClick()
        waitFor("All Categories")
        ui.waitUntilDoesNotExist(hasText("Clear Filter"), 10_000)
        waitFor("Savings")
        ui.onNodeWithText("Travel item").assertDoesNotExist()
    }

    @Test fun aSliceCanBeExcludedAndTheSheetStartsWithEverythingSelected() {
        openMonth()
        ui.onNodeWithContentDescription("Analytics").performClick()
        waitFor("Expenses By Category")
        ui.onAllNodesWithText("Rent").filterToOne(hasClickAction() and hasText("%", substring = true)).performScrollTo().performClick()
        waitFor("Exclude")
        shot("picked")
        ui.onNodeWithText("Exclude").performClick()
        waitFor("Without Rent")
        ui.onAllNodesWithText("Without Rent").onFirst().performClick()
        waitFor("Unselect All")
        ui.onNode(sheetRow("Rent")).assertIsOff()
        ui.onNodeWithText("Select All").performClick()
        ui.onNode(sheetRow("Rent")).assertIsOn()
        shot("sheet")
        ui.onNodeWithText("Unselect All").performClick()
        ui.onNodeWithText("Done").assertIsNotEnabled()
        ui.onNode(sheetRow("Coffee")).performScrollTo().performClick()
        ui.onNodeWithText("Done").performClick()
        waitFor("Only Coffee")
    }

    @Test fun captionsHideTheirCategoryOnBothChartsAndTheSeriesChangesStep() {
        openMonth()
        ui.onNodeWithContentDescription("Analytics").performClick()
        waitFor("Expenses By Category")
        ui.onNodeWithText("6 Months").performClick()
        waitFor("Expenses By Month And Category")
        ui.onNodeWithText("Week").performScrollTo()
        ui.onAllNodesWithText("Hide All")[1].performScrollTo()
        shot("six")
        val captions = ui.onAllNodes(hasText("Rent") and isToggleable())
        captions.assertCountEquals(2)
        captions[0].performScrollTo().performClick()
        captions.assertAll(isOff())
        ui.onNodeWithText("Month").assertIsSelected()
        ui.onNodeWithText("Week").performScrollTo().performClick()
        ui.onNodeWithText("Week").assertIsSelected()
        captions[1].performScrollTo()
        shot("six-week")
        ui.onNode(hasText("Month") and hasAnySibling(hasText("Week"))).performClick()
        ui.onNodeWithText("Week").assertIsNotSelected()
        shot("six-month")
        // Income is a few payments far apart: the daily view has to show all of them.
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Income") and isSelectable())
        ui.onNode(hasText("Income") and isSelectable()).performClick()
        waitFor("Income Over Time By Category")
        ui.onNodeWithText("Day").performScrollTo().performClick()
        ui.onAllNodes(hasText("Pay") and isToggleable())[1].performScrollTo()
        shot("income-day")
    }
}

/** The app without its startup work, which needs a network. */
class TestApp : MonelogApp() {
    override fun onCreate() {}
    fun start(build: () -> com.monelog.app.Services = { com.monelog.app.Services(this) }) {
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
        services = build()
        // Answered before, so the question is not in the way.
        services.prefs.setLocationsOn(false)
    }
}
