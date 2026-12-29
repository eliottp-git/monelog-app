package com.monelog.app

import android.app.Application
import com.monelog.app.assistant.Assistant
import com.monelog.app.assistant.AssistantSettings
import com.monelog.app.assistant.ChatApi
import com.monelog.app.assistant.KeyVault
import com.monelog.app.assistant.KeystoreVault
import com.monelog.app.assistant.PhoneRecords
import com.monelog.app.assistant.ToolDefinitions
import com.monelog.app.data.AppDatabase
import com.monelog.app.data.Prefs
import com.monelog.app.data.Repository
import com.monelog.app.fx.FxRepository
import com.monelog.app.importer.HistoryImporter
import com.monelog.app.location.AndroidPlaceLookup
import com.monelog.app.location.LocationCapture
import com.monelog.app.location.PhonePosition
import com.monelog.app.location.PlaceLookup
import com.monelog.app.location.PositionSource
import com.monelog.app.search.SearchService
import com.monelog.app.sync.SupabaseApi
import com.monelog.app.sync.SyncManager
import com.monelog.app.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

open class MonelogApp : Application() {
    lateinit var services: Services
    override fun onCreate() {
        super.onCreate()
        services = Services(this)
        services.startup()
    }
}

class Services(
    app: Application,
    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
    vault: KeyVault = KeystoreVault(),
    val placeLookup: PlaceLookup = AndroidPlaceLookup(app),
    val position: PositionSource = PhonePosition(app),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val prefs = Prefs(app)
    val db = AppDatabase.build(app)
    val fx = FxRepository(db.fx(), http, scope)
    val scheduler = SyncScheduler(app)
    val repo = Repository(db, scheduler, fx, prefs, placeLookup)
    val capture = LocationCapture(scope, position)
    val search = SearchService(repo, fx, prefs)
    val api = SupabaseApi(http, prefs)
    val sync = SyncManager(db, api, prefs, beforeFirstPush = repo::settleDefaultCategories, afterPull = { cats ->
        if (cats == 0) repo.ensureDefaultCategories()
        repo.materializeDue()
        repo.nameLocations()
    })
    val importer = HistoryImporter(app, db)
    val chatApi = ChatApi(http)
    val assistantSettings = AssistantSettings(prefs, vault)
    val assistant = Assistant(assistantSettings, chatApi, PhoneRecords(search, repo, fx, prefs), scope) {
        ToolDefinitions.parse(app.assets.open(ToolDefinitions.FILE).bufferedReader().use { it.readText() })
    }

    /** Shown on the calendar while the first launch loads the bundled history. */
    val importStatus = MutableStateFlow<String?>(null)

    fun startup() {
        scope.launch {
            fx.loadCache()
            if (!prefs.seedImported) {
                if (db.transactions().count() == 0) {
                    importStatus.value = "Importing your history…"
                    importer.bundledRows()?.let { importer.importRows(it, "history") }
                }
                prefs.seedImported = true
                importStatus.value = null
            }
            // No history and not signed in: start with the built-in categories.
            if (!api.isSignedIn) repo.ensureDefaultCategories()
            prefetchAllRates()
            repo.materializeDue()
            scheduler.requestSync(0)
            scheduler.schedulePeriodic()
        }
    }

    /** Fetch the rate table for every day that has a transaction (cached forever once fetched). */
    suspend fun prefetchAllRates() {
        val zone = ZoneId.systemDefault()
        val dates = db.transactions().allDatesAndCurrencies()
            .map { Instant.ofEpochMilli(it.from_ts).atZone(zone).toLocalDate() }
            .toSet()
        fx.prefetch(dates + java.time.LocalDate.now())
    }
}
