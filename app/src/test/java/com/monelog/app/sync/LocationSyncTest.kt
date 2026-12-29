package com.monelog.app.sync

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.work.testing.WorkManagerTestInitHelper
import com.monelog.app.data.*
import com.monelog.app.fx.FxRepository
import com.monelog.app.importer.Csv
import com.monelog.app.importer.HistoryImporter
import com.monelog.app.location.FoundPlace
import com.monelog.app.location.Place
import com.monelog.app.location.PlaceLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** Saving, naming, undoing and syncing locations, and updating a phone that has none. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocationSyncTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cloud = FakeSupabase()
    private val phones = mutableListOf<AppDatabase>()
    private val table = SyncManager.LOCATIONS
    private val granada = Place("ES", "Andalusia", "Granada")
    private val spot = LocationEntity("", 37.1761, -3.5881, 12.0)

    private val lookup = object : PlaceLookup {
        var offline = false
        var asked = 0
        override suspend fun nameOf(latitude: Double, longitude: Double): Place { asked++; if (offline) throw IOException(); return granada }
        override suspend fun search(text: String) = emptyList<FoundPlace>()
    }

    private inner class Phone(name: String) {
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build().also { phones += it }
        val prefs = Prefs(object : android.content.ContextWrapper(app) {
            override fun getSharedPreferences(n: String, mode: Int) = app.getSharedPreferences("$name-$n", mode)
            override fun getApplicationContext() = this
        }).apply {
            supabaseUrl = "https://example.test"; supabaseKey = "key"; accessToken = "a"; refreshToken = "r"; tokenExpiresAt = Long.MAX_VALUE
            userId = "00000000-0000-0000-0000-000000000001"
        }
        val http = OkHttpClient.Builder().addInterceptor(cloud).build()
        val repo = Repository(db, SyncScheduler(app), FxRepository(db.fx(), http, CoroutineScope(Dispatchers.IO)), prefs, lookup)
        val sync = SyncManager(db, SupabaseApi(http, prefs), prefs)
        suspend fun record(id: String) = repo.saveTransaction(TransactionEntity(id = id, name = "Lunch", price = 10.0, currency = "USD", categoryId = null, from = 1_700_000_000_000, completed = true))
        suspend fun places() = db.locations().all().associate { it.id to it.city }
    }

    private lateinit var a: Phone
    @Before fun setUp() { WorkManagerTestInitHelper.initializeTestWorkManager(app); a = Phone("a") }
    @After fun tearDown() = phones.forEach { it.close() }

    @Test fun `records keep syncing without the table, and locations follow once it is there`() = runBlocking {
        cloud.failing = setOf(table)
        a.record("1")
        a.repo.setLocations(listOf("1"), spot)
        a.sync.syncOnce()
        assertEquals(setOf("1"), cloud.ids("transactions"))
        assertTrue(a.prefs.locationTableMissing.value)
        assertEquals("waiting locations don't count as not backed up", 0, a.repo.pendingCount.first())
        a.record("2")
        a.sync.syncOnce()
        assertEquals(setOf("1", "2"), cloud.ids("transactions"))
        cloud.failing = emptySet()
        a.sync.syncOnce()
        assertFalse(a.prefs.locationTableMissing.value)
        assertEquals(setOf("1"), cloud.ids(table))
        val b = Phone("b")
        b.sync.syncOnce()
        assertEquals(37.1761, b.repo.getLocation("1")!!.latitude, 0.0)
        assertNull(b.repo.getLocation("2"))
    }

    @Test fun `a record's own upload says nothing about its location`() = runBlocking {
        a.record("1")
        a.sync.syncOnce()
        assertTrue(cloud.row("transactions", "1")!!.keys.none { it in setOf("latitude", "longitude", "city") })
    }

    @Test fun `removing one erases it in the cloud and on other phones`() = runBlocking {
        val b = Phone("b")
        a.record("1")
        a.repo.setLocations(listOf("1"), spot.named(granada, PlaceSource.LOOKUP))
        a.sync.syncOnce(); b.sync.syncOnce()
        assertEquals(mapOf("1" to "Granada"), b.places())
        a.repo.deleteTransaction("1")
        a.sync.syncOnce(); b.sync.syncOnce()
        assertEquals(emptyMap<String, String?>(), b.places())
        val row = cloud.row(table, "1")!!
        assertEquals("0.0 0.0 null null true", listOf("latitude", "longitude", "city", "country_code", "deleted").joinToString(" ") { row[it]!!.jsonPrimitive.content })
    }

    @Test fun `many records change together and undo puts each back`() = runBlocking {
        (1..1200).forEach { a.db.transactions().upsert(listOf(TransactionEntity(id = "$it", name = "x", price = 1.0, currency = "USD", categoryId = null, from = 0, completed = true))) }
        a.repo.setLocations(listOf("1"), spot.copy(latitude = 1.0).named(Place("JP", "Kyoto", "Kyoto"), PlaceSource.MANUAL))
        val before = a.repo.setLocations((1..1200).map { "$it" }, spot.named(granada, PlaceSource.LOOKUP))
        assertEquals(1200, a.places().values.count { it == "Granada" })
        a.repo.restoreLocations(before)
        assertEquals(mapOf("1" to "Kyoto"), a.places())
        assertEquals(PlaceSource.MANUAL, a.repo.getLocation("1")!!.placeSource)
        assertEquals(1, a.repo.deleteAllLocations())
        assertEquals(emptyMap<String, String?>(), a.places())
    }

    @Test fun `names are looked up later when offline, once per spot, and never over a typed one`() = runBlocking {
        lookup.offline = true
        a.repo.setLocations(listOf("1", "2", "3"), spot)
        a.repo.setLocations(listOf("3"), spot.named(Place("ES", null, "Home"), PlaceSource.MANUAL))
        a.repo.nameLocations()
        assertEquals(setOf(null, "Home"), a.places().values.toSet())
        lookup.offline = false; lookup.asked = 0
        a.repo.nameLocations()
        assertEquals(1, lookup.asked)
        assertEquals(mapOf("1" to "Granada", "2" to "Granada", "3" to "Home"), a.places())
        a.repo.nameLocations()
        assertEquals(1, lookup.asked)
    }

    @Test fun `a CSV carries locations to another phone`() = runBlocking {
        a.db.categories().upsert(listOf(CategoryEntity(id = "food", name = "Food", icon = "food", color = 0, isIncome = false, position = 0)))
        listOf("1", "2", "3").forEach { a.repo.saveTransaction(TransactionEntity(id = it, name = "Lunch $it", price = 10.0, currency = "USD", categoryId = "food", from = 1_700_000_000_000, completed = true)) }
        a.repo.setLocations(listOf("1"), spot.copy(approximate = true).named(granada, PlaceSource.LOOKUP))
        a.repo.setLocations(listOf("2"), spot.copy(latitude = -0.0000123))
        val csv = a.repo.exportCsv().first
        assertTrue(csv, "expense,,Granada,Andalusia,Spain,37.1761,-3.5881,yes" in csv)

        val b = Phone("b")
        val importer = HistoryImporter(app, b.db)
        val rows = Csv.parse(csv)
        assertEquals(2, importer.importRows(rows, "csv").locations)
        val byName = b.db.transactions().allForExport().associate { it.name to b.repo.getLocation(it.id) }
        assertEquals(listOf(granada, PlaceSource.MANUAL, true, 37.1761), byName["Lunch 1"]!!.let { listOf(it.place, it.placeSource, it.approximate, it.latitude) })
        assertEquals(PlaceSource.PENDING to -0.000012, byName["Lunch 2"]!!.let { it.placeSource to it.latitude })
        assertNull(byName["Lunch 3"])
        b.sync.syncOnce()
        assertEquals(2, cloud.ids(table).size)
        // Importing again brings back nothing that was removed since.
        b.repo.setLocations(b.places().keys, null)
        assertEquals(0, importer.importRows(rows, "csv").locations)
        assertEquals(0, b.places().size)

        assertEquals("Granada", Csv.parse(Csv.template()).single { it.city != null }.city)
        val hand = Csv.parse("Date,Amount,City,Country,Latitude,Longitude\n2026-01-05,-3,Venice,it,,\n2026-01-06,-3,Venice,Italy,95,12\n2026-01-07,-4,,,,")
        assertEquals(listOf("IT", "IT", null), hand.map { it.country })
        assertEquals(0 to 2, importer.importRows(hand, "csv").let { it.locations to it.withoutPosition })
        // Files from before locations still work.
        assertEquals(1, Csv.parse("Date,Name,Amount\n2026-01-05,Tea,-3").size)
    }

    @Test fun `importing an export back changes nothing, and new rows are still added`() = runBlocking {
        a.db.categories().upsert(listOf(
            CategoryEntity(id = "food", name = "Food", icon = "food", color = 0, isIncome = false, position = 0),
            CategoryEntity(id = "pay", name = "Salary", icon = "pay", color = 0, isIncome = true, position = 0)))
        val at = java.time.LocalDate.of(2026, 1, 5).atTime(23, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        suspend fun add(id: String, name: String, price: Double, category: String? = "food", note: String? = null) = a.repo.saveTransaction(
            TransactionEntity(id = id, name = name, description = note, price = price, currency = "USD", categoryId = category, from = at, completed = true))
        add("1", "Coffee", 3.5); add("2", "Coffee", 3.5); add("3", "Pay", 1000.0, "pay"); add("4", "Odd", 0.1 + 0.2, null)
        add("5", "Say \"hi\", twice", 8.0, note = "First line\n\nThird \"line\", with commas")
        a.repo.setLocations(listOf("5"), spot.named(granada, PlaceSource.LOOKUP))
        val importer = HistoryImporter(app, a.db)
        suspend fun records() = a.db.transactions().allForExport().size
        val csv = a.repo.exportCsv().first
        a.sync.syncOnce()

        assertEquals("First line\n\nThird \"line\", with commas" to "Granada", Csv.parse(csv).single { it.city != null }.let { it.description to it.city })
        assertEquals(HistoryImporter.Result(transactions = 0, skipped = 5, categories = 0), importer.importRows(Csv.parse(csv), "csv"))
        assertEquals(5 to 0, records() to a.repo.pendingCount.first())

        // A third coffee that day is a new one, once.
        val more = csv + "2026-01-05,Coffee,-3.50,usd,Food,expense,,,,,,,\n"
        assertEquals(1 to 5, importer.importRows(Csv.parse(more), "csv").let { it.transactions to it.skipped })
        assertEquals(0, importer.importRows(Csv.parse(more), "csv").transactions)
        assertEquals(6, records())

        // An imported record that was edited since is known by the old file and by a new export.
        val third = a.db.transactions().allForExport().single { it.importedFrom == "csv" }
        a.repo.saveTransaction(third.copy(name = "Tea"))
        assertEquals(0, importer.importRows(Csv.parse(more), "csv").transactions)
        assertEquals(0, importer.importRows(Csv.parse(a.repo.exportCsv().first), "csv").transactions)
        // One that was deleted stays deleted.
        a.repo.deleteTransaction(third.id)
        assertEquals(0, importer.importRows(Csv.parse(more), "csv").transactions)
        assertEquals(5, records())

        // A place filled in by hand reaches the record that is already there.
        val placed = csv.replace("Pay,1000,USD,Salary,income,,,,,,,", "Pay,1000,USD,Salary,income,,Granada,Andalusia,Spain,37.1761,-3.5881,")
        assertNotEquals(csv, placed)
        assertEquals(0 to 1, importer.importRows(Csv.parse(placed), "csv").let { it.transactions to it.locations })
        assertEquals("Granada", a.repo.getLocation("3")!!.city)
        // Rows with no name or category, and a stray quote.
        val bare = "Date,Name,Amount,Currency\n2026-02-01,,-4,USD\n2026-02-02,5\" pipe,-6,USD\n2026-02-03,Tape,-2,USD"
        assertEquals(3 to 0, importer.importRows(Csv.parse(bare), "csv").let { it.transactions to it.skipped })
        assertEquals(0 to 3, importer.importRows(Csv.parse(a.repo.exportCsv(java.time.LocalDate.of(2026, 2, 1)).first), "csv").let { it.transactions to it.skipped })
    }

    @Test fun `updating the app keeps every record and adds an empty table`() = runBlocking {
        val file = app.getDatabasePath("monelog.db").apply { parentFile!!.mkdirs() }
        val schema = Json.parseToJsonElement(File("schemas/com.monelog.app.data.AppDatabase/2.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            schema["entities"]!!.jsonArray.map { it.jsonObject }.forEach { e ->
                val name = e["tableName"]!!.jsonPrimitive.content
                old.execSQL(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                e["indices"]?.jsonArray?.forEach { i -> old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", name)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("INSERT INTO categories (id, name, icon, color, is_income, position, creation_timestamp, updated_at, deleted) VALUES ('c', 'Food', 'food', 1, 0, 0, 5, 5, 0)")
            old.version = 2
        }
        val db = AppDatabase.build(app).also { phones += it }
        assertEquals("Food", db.categories().get("c")!!.name)
        assertEquals(emptyList<LocationEntity>(), db.locations().all())
        db.locations().upsert(listOf(spot.copy(id = "x")))
        assertEquals("x", db.locations().all().single().id)
    }
}
