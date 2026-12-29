package com.monelog.app.location

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.monelog.app.MainActivity
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.PlaceSource
import com.monelog.app.data.TransactionEntity
import com.monelog.app.ui.analytics.TestApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Saying yes or no, recording a location, assigning and undoing it for several records, and filtering, in the real app. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w411dp-h1400dp-420dpi")
class LocationFlowTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var activity: ActivityScenario<MainActivity>
    private val app get() = RuntimeEnvironment.getApplication() as TestApp
    private val s get() = app.services
    private val granada = Place("ES", "Andalusia", "Granada")
    private val kyoto = Place("JP", "Kyoto", "Kyoto")

    private val position = object : PositionSource {
        override var allowed = false
        override val enabled = true
        var answer = CompletableDeferred<Fix?>()
        var asked = 0
        override suspend fun current(): Fix? { asked++; return answer.await() }
    }
    private val lookup = object : PlaceLookup {
        override suspend fun nameOf(latitude: Double, longitude: Double) = if (longitude > 100) kyoto else granada
        override suspend fun search(text: String) =
            if ("kyoto".startsWith(text.lowercase())) listOf(FoundPlace("Kyoto", kyoto.label, 35.01, 135.77, kyoto, true)) else emptyList()
    }

    @Before fun setUp() = runBlocking {
        app.start { Services(app, placeLookup = lookup, position = position) }
        s.prefs.setShownCurrencies(listOf("USD"))
        s.db.categories().upsert(listOf(CategoryEntity(id = "food", name = "Food", icon = "food", color = 0xFF4494F1.toInt(), isIncome = false, position = 0)))
        s.db.transactions().upsert((1..5).map { i ->
            TransactionEntity(id = "t$i", name = "Lunch $i", price = 10.0 * i, currency = "USD", categoryId = "food",
                from = LocalDate.now().minusDays(1).atTime(12, i).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true)
        })
        s.repo.setLocations(listOf("t1"), LocationEntity("", 37.17, -3.59, 12.0).named(granada, PlaceSource.LOOKUP))
        Unit
    }

    @After fun tearDown() = activity.close()

    private fun open() { activity = ActivityScenario.launch(MainActivity::class.java); if (s.prefs.locationsOn.value != null) waitFor("Balance") }
    private fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun gone(text: String) = ui.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun saved(id: String) = runBlocking { s.repo.getLocation(id) }
    private fun newest() = runBlocking { s.db.transactions().allForExport().firstOrNull { it.name == "Food" } }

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

    private fun notAskedYet() {
        app.getSharedPreferences("monelog", 0).edit().remove("locations_on").commit()
        app.services = Services(app, placeLookup = lookup, position = position)
    }

    private fun newExpense() {
        waitFor("Lunch 1")
        val captions = ui.onAllNodesWithText("Food").fetchSemanticsNodes().size
        ui.onNodeWithContentDescription("Add").performClick()
        // The category in the menu, after the captions of the records behind it.
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Food").fetchSemanticsNodes().size > captions }
        ui.onAllNodesWithText("Food").onLast().performClick()
        waitFor("New expense")
        ui.onNodeWithText("Amount").performTextInput("7")
    }

    private fun create() {
        ui.onAllNodesWithText("Create").onLast().performScrollTo().performClick()
        gone("New expense")
    }


    @Test fun sayingNoAsksAndroidNothingAndIsNotAskedAgain() {
        notAskedYet()
        open()
        waitFor("Add a Location to New Records?")
        shot("loc-question")
        ui.onNodeWithText("Not Now").performClick()
        gone("Add a Location to New Records?")
        assertEquals(false, s.prefs.locationsOn.value)
        activity.onActivity { assertNull("Android's own question must not follow a no", shadowOf(it).lastRequestedPermission) }
        newExpense()
        waitFor("Add a location")
        assertEquals(0, position.asked)
        create()
        ui.waitUntil(10_000) { newest() != null }
        assertNull(saved(newest()!!.id))
    }

    @Test fun notNowIsFollowedByOneReminder() {
        notAskedYet()
        open()
        waitFor("Add a Location to New Records?")
        ui.onAllNodesWithText("A reminder", substring = true).assertCountEquals(0)
        ui.onNodeWithText("Not Now").performClick()
        gone("Add a Location to New Records?")
        val left = s.prefs.askAboutLocationsAgainAt!! - System.currentTimeMillis()
        assertTrue("$left", left in 13 * 86_400_000L..14 * 86_400_000L)
        fun comeBack() { activity.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); activity.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); ui.waitForIdle() }
        comeBack()
        ui.onAllNodesWithText("Add a Location to New Records?").assertCountEquals(0)

        s.prefs.declineLocations(System.currentTimeMillis() - 1) // two weeks later
        comeBack()
        waitFor("A reminder: locations are still off")
        shot("loc-reminder")
        ui.onNodeWithText("Not Now").performClick()
        gone("A reminder")
        assertNull(s.prefs.askAboutLocationsAgainAt)
        comeBack()
        ui.onAllNodesWithText("Add a Location to New Records?").assertCountEquals(0)
    }

    @Test fun theReminderCanTurnItOnAndSettingsOffHasNone() {
        s.prefs.declineLocations(System.currentTimeMillis() - 1); position.allowed = true
        open()
        waitFor("A reminder: locations are still off")
        ui.onNodeWithText("Turn On").performClick()
        gone("A reminder")
        assertEquals(true, s.prefs.locationsOn.value)
        s.prefs.setLocationsOn(false)
        assertNull(s.prefs.askAboutLocationsAgainAt)
    }

    @Test fun sayingYesIsFollowedByAndroidsQuestion() {
        notAskedYet()
        open()
        waitFor("Turn On")
        ui.onNodeWithText("Turn On").performClick()
        ui.waitForIdle()
        activity.onActivity {
            assertArrayEquals(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), shadowOf(it).lastRequestedPermission.requestedPermissions)
        }
        assertNull("nothing is on before Android's answer", s.prefs.locationsOn.value)
    }

    @Test fun aRecordSavedBeforeThePositionArrivesStillGetsIt() {
        s.prefs.setLocationsOn(true); position.allowed = true
        open()
        newExpense()
        waitFor("Finding where you are")
        create()
        ui.waitUntil(10_000) { newest() != null }
        val id = newest()!!.id
        assertNull(saved(id))
        position.answer.complete(Fix(37.17, -3.59, 9.0, false))
        ui.waitUntil(10_000) { saved(id)?.city == "Granada" }
        assertEquals(9.0, saved(id)!!.accuracy!!, 0.0)
    }

    @Test fun thePositionIsShownAndCanBeLeftOutAndABackdatedRecordHasNone() {
        s.prefs.setLocationsOn(true); position.allowed = true
        position.answer.complete(Fix(37.17, -3.59, 9.0, false))
        open()
        newExpense()
        waitFor("Granada, Andalusia, Spain")
        shot("loc-form")
        ui.onNodeWithText("Yesterday").performScrollTo().performClick()
        gone("Granada, Andalusia, Spain")
        ui.onNodeWithText("Today").performClick()
        waitFor("Granada, Andalusia, Spain")
        ui.onNodeWithContentDescription("Remove location").performScrollTo().performClick()
        waitFor("Add a location")
        create()
        ui.waitUntil(10_000) { newest() != null }
        Thread.sleep(300)
        assertNull(saved(newest()!!.id))
    }

    @Test fun leavingTheAppStopsTheSearch() {
        s.prefs.setLocationsOn(true); position.allowed = true
        open()
        newExpense()
        waitFor("Finding where you are")
        activity.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        activity.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        gone("Finding where you are")
        assertEquals(1, position.asked)
    }

    @Test fun anOldRecordGetsAPlaceFoundByNameAndACorrectedOne() {
        open()
        waitFor("Lunch 2")
        ui.onNodeWithText("Lunch 2").performClick()
        ui.onNodeWithContentDescription("Edit").performClick()
        waitFor("Add a location")
        ui.onNodeWithText("Add a location").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasContentDescription("Search places"), 10_000)
        ui.onNodeWithContentDescription("Search places").performTextInput("kyo")
        waitFor("Kyoto, Japan")
        ui.onNodeWithText("Kyoto").performClick()
        waitFor("Approximate")
        shot("loc-picker")
        ui.onNodeWithContentDescription("Correct the place name").performClick()
        waitFor("Place Name")
        ui.onNode(hasSetTextAction() and hasText("City")).performTextReplacement("Uji")
        shot("loc-name")
        ui.onNodeWithText("Save Name").performClick()
        waitFor("Uji, Kyoto, Japan")
        ui.onNodeWithText("Use This Location").performClick()
        ui.onNodeWithText("Save").performScrollTo().performClick()
        ui.waitUntil(10_000) { saved("t2") != null }
        assertEquals("Uji MANUAL true", saved("t2")!!.let { "${it.city} ${it.placeSource} ${it.approximate}" })
        waitFor("Uji, Kyoto, Japan")
        shot("loc-details")
    }

    @Test fun severalRecordsAreAssignedTogetherAndUndone() {
        open()
        ui.onNodeWithContentDescription("Search").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("lunch")
        waitFor("Lunch 5")
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("Select All").performClick()
        waitFor("5 Selected")
        shot("loc-select")
        ui.onNodeWithText("Set Location").performClick()
        ui.waitUntilAtLeastOneExists(hasContentDescription("Search places"), 10_000)
        ui.onNodeWithContentDescription("Search places").performTextInput("kyo")
        waitFor("Kyoto, Japan")
        ui.onNodeWithText("Kyoto").performClick()
        ui.onNodeWithText("Use for 5 Records", ignoreCase = true).performClick()
        waitFor("1 of them already has a location")
        shot("loc-confirm")
        ui.onNodeWithText("Set").performClick()
        waitFor("Undo")
        assertEquals(List(5) { "Kyoto" }, (1..5).map { saved("t$it")?.city })
        shot("loc-undo")
        ui.onNodeWithText("Undo").performClick()
        ui.waitUntil(10_000) { saved("t2") == null }
        assertEquals("Granada", saved("t1")!!.city)
    }

    @Test fun analyticsFollowsThePlaceFilter() {
        runBlocking { s.repo.setLocations(listOf("t2"), LocationEntity("", 35.01, 135.77).named(kyoto, PlaceSource.LOOKUP)) }
        open()
        ui.onNodeWithContentDescription("Analytics").performClick()
        waitFor("Anywhere")
        waitFor("2 of 5 records have a location")
        shot("loc-analytics")
        ui.onNodeWithText("Anywhere").performClick()
        waitFor("Places")
        ui.onNodeWithContentDescription("Show places in Spain").performClick()
        shot("loc-places")
        ui.onNode(hasText("Spain") and isToggleable()).performClick()
        ui.onNodeWithText("Done").performClick()
        waitFor("Clear Filter")
        waitFor("1 record")
        waitFor("-$10.00")
        ui.onAllNodesWithContentDescription("Open the map").onFirst().performScrollTo()
        shot("loc-filtered")
        ui.onNode(hasClickAction() and hasContentDescription("Open the map").not() and SemanticsMatcher("opens the map") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open the map" }).performClick()
        ui.waitUntilAtLeastOneExists(hasContentDescription("Close the map"), 10_000)
        shot("loc-map")
        ui.onNodeWithContentDescription("Close the map").performClick()
        ui.onNodeWithText("Clear Filter").performClick()
        waitFor("2 of 5 records have a location")
    }

    @Test fun settingsTurnItOffAndDeleteEverything() {
        s.prefs.setLocationsOn(true)
        open()
        ui.onNodeWithContentDescription("Profile and settings").performClick()
        waitFor("Add a location to new records")
        ui.onNodeWithText("Add a location to new records").performScrollTo()
        shot("loc-settings")
        ui.onNode(hasText("Add a location to new records", substring = true) and isToggleable()).performClick()
        ui.waitUntil(10_000) { s.prefs.locationsOn.value == false }
        ui.onNodeWithText("Delete All Saved Locations (1)").performScrollTo().performClick()
        ui.onNodeWithText("Delete All").performClick()
        ui.waitUntil(10_000) { saved("t1") == null }
        gone("Delete All Saved Locations")
    }
}
