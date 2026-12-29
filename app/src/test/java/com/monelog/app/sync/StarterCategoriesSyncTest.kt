package com.monelog.app.sync

import android.app.Application
import androidx.room.Room
import androidx.work.testing.WorkManagerTestInitHelper
import com.monelog.app.data.AppDatabase
import com.monelog.app.data.DefaultCategories
import com.monelog.app.data.Prefs
import com.monelog.app.data.Repository
import com.monelog.app.data.TransactionEntity
import com.monelog.app.fx.FxRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/** What the first sync does with the starter categories, against an in-memory stand-in for Supabase. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StarterCategoriesSyncTest {
    private val cloud = FakeSupabase()
    private lateinit var db: AppDatabase
    private lateinit var prefs: Prefs
    private lateinit var repo: Repository
    private lateinit var sync: SyncManager
    private val starters = DefaultCategories.build()
    private val food = starters.first { it.name == "Food" && !it.isIncome }
    private val travel = starters.first { it.name == "Travel" }

    @Before
    fun setUp() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        prefs = Prefs(app)
        val http = OkHttpClient.Builder().addInterceptor(cloud).build()
        repo = Repository(db, SyncScheduler(app), FxRepository(db.fx(), http, CoroutineScope(Dispatchers.IO)), prefs)
        // Wired as in Services.
        sync = SyncManager(db, SupabaseApi(http, prefs), prefs, beforeFirstPush = repo::settleDefaultCategories, afterPull = { cats ->
            if (cats == 0) repo.ensureDefaultCategories()
        })
        repo.ensureDefaultCategories()
    }

    @After
    fun tearDown() = db.close()

    private fun signIn() {
        prefs.supabaseUrl = "https://example.test"
        prefs.supabaseKey = "key"
        prefs.accessToken = "access"
        prefs.refreshToken = "refresh"
        prefs.tokenExpiresAt = Long.MAX_VALUE
        prefs.userId = "00000000-0000-0000-0000-000000000001"
    }

    private suspend fun record(categoryId: String) = repo.saveTransaction(
        TransactionEntity(
            id = UUID.randomUUID().toString(), name = "Lunch", price = 10.0, currency = "USD",
            categoryId = categoryId, from = 1_700_000_000_000, completed = true,
        )
    )

    private suspend fun localIds() = db.categories().all().map { it.id }.toSet()
    private val starterIds = starters.map { it.id }.toSet()

    @Test
    fun `new account keeps and uploads every starter, used or not`() = runBlocking {
        record(food.id)
        signIn()
        repeat(3) { sync.syncOnce() }
        assertEquals(starterIds, localIds())
        assertEquals(starterIds, cloud.ids("categories"))
    }

    @Test
    fun `starters survive a first sync that fails before the tables exist`() = runBlocking {
        record(food.id)
        signIn()
        cloud.failing = setOf("categories", "transactions", "recurrences")
        assertTrue(runCatching { sync.syncOnce() }.isFailure)
        cloud.failing = emptySet()
        repeat(2) { sync.syncOnce() }
        assertEquals(starterIds, localIds())
        assertEquals(starterIds, cloud.ids("categories"))
    }

    @Test
    fun `starters survive a first sync that fails after categories were sent`() = runBlocking {
        record(food.id)
        signIn()
        cloud.failing = setOf("transactions")
        assertTrue(runCatching { sync.syncOnce() }.isFailure)
        assertEquals(starterIds, cloud.ids("categories"))
        cloud.failing = emptySet()
        repeat(2) { sync.syncOnce() }
        assertEquals(starterIds, localIds())
    }

    @Test
    fun `existing account drops unused starters and keeps used ones`() = runBlocking {
        val own = food.copy(id = UUID.randomUUID().toString(), name = "Groceries")
        cloud.put("categories", own.toDto("u"))
        record(food.id)
        signIn()
        repeat(2) { sync.syncOnce() }
        assertEquals(setOf(own.id, food.id), localIds())
        assertEquals(setOf(own.id, food.id), cloud.ids("categories"))
    }

    @Test
    fun `second phone keeps starters the account already has, with the account's edits`() = runBlocking {
        cloud.put("categories", food.toDto("u"))
        cloud.put("categories", travel.copy(name = "Trips").toDto("u"))
        signIn()
        repeat(2) { sync.syncOnce() }
        assertEquals(setOf(food.id, travel.id), localIds())
        assertEquals("Trips", db.categories().get(travel.id)!!.name)
        assertFalse(cloud.names("categories").contains("Travel"))
    }
}

/** Just enough of PostgREST: upsert by id, and rows changed since a timestamp. */
internal class FakeSupabase : Interceptor {
    private val tables = mutableMapOf<String, LinkedHashMap<String, JsonObject>>()
    private var clock = 0
    var failing = emptySet<String>()

    fun ids(table: String) = tables[table].orEmpty().keys.toSet()
    fun names(table: String) = tables[table].orEmpty().values.map { it["name"]!!.jsonPrimitive.content }
    fun row(table: String, id: String) = tables[table]?.get(id)
    fun put(table: String, c: CategoryDto) = store(table, Json.encodeToJsonElement(CategoryDto.serializer(), c), false)

    private fun store(table: String, row: JsonElement, insertOnly: Boolean) {
        val o = row.jsonObject
        val rows = tables.getOrPut(table) { linkedMapOf() }
        val id = o["id"]!!.jsonPrimitive.content
        if (insertOnly && id in rows) return
        rows[id] = JsonObject(o + ("updated_at" to JsonPrimitive("2026-01-01T00:00:00.%06dZ".format(++clock))))
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val table = req.url.pathSegments.last()
        val res = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("")
        val json = "application/json".toMediaType()
        if (table in failing) return res.code(404).body("""{"code":"PGRST205"}""".toResponseBody(json)).build()
        if (req.method == "POST") {
            val body = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
            val insertOnly = req.header("Prefer")!!.contains("ignore-duplicates")
            Json.parseToJsonElement(body).jsonArray.forEach { store(table, it, insertOnly) }
            return res.code(201).body("".toResponseBody(json)).build()
        }
        val since = req.url.queryParameter("updated_at")!!.removePrefix("gt.")
        val rows = tables[table].orEmpty().values
            .filter { it["updated_at"]!!.jsonPrimitive.content > since }
            .sortedBy { it["updated_at"]!!.jsonPrimitive.content }
            .drop(req.url.queryParameter("offset")!!.toInt()).take(req.url.queryParameter("limit")!!.toInt())
        return res.code(200).body(JsonArray(rows).toString().toResponseBody(json)).build()
    }
}
