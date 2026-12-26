package com.monelog.app.ui.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.monelog.app.MainActivity
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.FxRateEntity
import com.monelog.app.data.TransactionEntity
import com.monelog.app.ui.Money
import com.monelog.app.ui.analytics.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.ZoneId

/** Choosing the currencies of the feed in settings, in the real app. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w411dp-h2400dp-420dpi")
class CurrencySettingsTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var activity: ActivityScenario<MainActivity>
    private val app get() = RuntimeEnvironment.getApplication() as TestApp

    @Before fun setUp() = runBlocking {
        app.start()
        val s = app.services
        val today = LocalDate.now()
        s.db.fx().upsert(FxRateEntity(today.toString(), """{"usd":1,"eur":0.8,"gbp":0.7,"thb":32}"""))
        s.fx.loadCache()
        s.db.categories().upsert(listOf(CategoryEntity(id = "food", name = "Food", icon = "food", color = 0xFF4494F1.toInt(), isIncome = false, position = 0)))
        s.db.transactions().upsert(listOf(
            TransactionEntity(id = "a", name = "Dinner", price = 320.0, currency = "THB", categoryId = "food",
                from = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true),
            TransactionEntity(id = "b", name = "Hotel", price = 12345.0, currency = "USD", categoryId = "food",
                from = today.atTime(13, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true),
        ))
        activity = ActivityScenario.launch(MainActivity::class.java)
        Unit
    }

    @After fun tearDown() = activity.close()

    private fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun chip(code: String) = ui.onNode(hasText(code) and isSelectable())

    /** Saves what is on screen when the `shots` property names a folder. */
    private fun shot(name: String) {
        val dir = System.getProperty("shots").orEmpty().ifEmpty { return }
        ui.waitForIdle()
        activity.onActivity {
            val v = WindowInspector.getGlobalWindowViews().last()
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun everyCurrencyCanBeShownAndBahtTotalsReachTheFeed() {
        waitFor("Dinner")
        // 320 baht and 12,345 dollars, in baht.
        val total = Money.format(395_360.0, "THB", signed = true, negative = true)
        ui.onAllNodesWithText(total, substring = true).assertCountEquals(0)
        ui.onNodeWithContentDescription("Profile and settings").performClick()
        waitFor("Show under each record")
        Money.common.forEach { chip(it).assertExists() }
        chip("THB").assertIsNotSelected().performClick()
        chip("THB").assertIsSelected()
        assertEquals(listOf("USD", "GBP", "EUR", "THB"), app.services.prefs.shownCurrencies.value)
        shot("settings-currencies")
        ui.onNodeWithContentDescription("Back").performClick()
        waitFor("Dinner")
        waitFor(total)
        shot("feed-thb")
    }
}
