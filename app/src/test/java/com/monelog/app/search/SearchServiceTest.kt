package com.monelog.app.search

import android.app.Application
import androidx.room.Room
import androidx.work.testing.WorkManagerTestInitHelper
import com.monelog.app.data.AppDatabase
import com.monelog.app.data.Prefs
import com.monelog.app.data.RepeatSettings
import com.monelog.app.data.Repository
import com.monelog.app.data.TransactionEntity
import com.monelog.app.fx.FxRepository
import com.monelog.app.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/** Search over a real database, with no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SearchServiceTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var search: SearchService

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val prefs = Prefs(app)
        val offline = OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build()
        val fx = FxRepository(db.fx(), offline, CoroutineScope(Dispatchers.IO))
        repo = Repository(db, SyncScheduler(app), fx, prefs)
        search = SearchService(repo, fx, prefs)
    }

    @After
    fun tearDown() = db.close()

    private fun tx(id: String, name: String, day: LocalDate) = TransactionEntity(id = id, name = name, price = 5.0, currency = "USD",
        categoryId = null, from = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true)

    @Test fun findsSavedRecordsButNotDeletedOnes() = runBlocking {
        repo.saveTransaction(tx("a", "Tea", LocalDate.now()))
        repo.saveTransaction(tx("b", "Tea", LocalDate.now()))
        repo.deleteTransaction("b")
        assertEquals(listOf("a"), search.search(TransactionQuery("tea")).records.map { it.tx.id })
    }

    @Test fun repeatsAreFoundOnceEachAndUpcomingOnesOnRequest() = runBlocking {
        val today = LocalDate.now()
        repo.saveWithRepeat(tx("r", "Gym", today.minusDays(2)), RepeatSettings("DAY", endsType = "COUNT", occurrences = 5), existing = false)
        val past = search.search(TransactionQuery("gym"))
        assertEquals(3, past.count)
        assertEquals(2, past.hiddenUpcoming)
        val all = search.search(TransactionQuery("gym", includeUpcoming = true, sort = SortOrder.OLDEST))
        assertEquals((-2L..2L).map { today.plusDays(it) }, all.records.map { it.date })
    }

    @Test fun refusesAQueryThatMakesNoSense() {
        assertThrows(InvalidQueryException::class.java) { runBlocking { search.search(TransactionQuery(limit = 0)) } }
    }
}
