package com.monelog.app.fx

import android.util.Log
import com.monelog.app.data.FxDao
import com.monelog.app.data.FxRateEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Daily exchange rates from a free API (fawazahmed0 currency-api on jsDelivr),
 * which also serves historical days: .../currency-api@YYYY-MM-DD/v1/currencies/usd.min.json.
 * Rates are cached in Room forever (a past day's rate never changes) and in memory.
 */
class FxRepository(
    private val dao: FxDao,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mem = TreeMap<String, Map<String, Double>>()
    private val memLock = Any()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val loadMutex = Mutex()
    private var loaded = false
    private val gate = Semaphore(6)

    /** Bumped whenever new rates arrive, so the UI can recompute conversions. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    suspend fun loadCache() = loadMutex.withLock {
        if (loaded) return@withLock
        withContext(Dispatchers.IO) {
            val dates = dao.dates()
            for (d in dates) {
                val row = dao.get(d) ?: continue
                parse(row.ratesJson)?.let { synchronized(memLock) { mem[d] = it } }
            }
        }
        loaded = true
        _version.value++
    }

    /** Rates table for a day (USD based). Future days use the latest known day. */
    fun table(date: LocalDate): Map<String, Double>? {
        val today = LocalDate.now()
        val key = (if (date.isAfter(today)) today else date).toString()
        synchronized(memLock) {
            mem[key]?.let { return it }
            // Nearest earlier day we have, else the earliest one.
            return mem.floorEntry(key)?.value ?: mem.ceilingEntry(key)?.value
        }
    }

    fun hasExact(date: LocalDate): Boolean {
        val today = LocalDate.now()
        val key = (if (date.isAfter(today)) today else date).toString()
        return synchronized(memLock) { mem.containsKey(key) }
    }

    /** Converts [amount] from one currency to another at [date]'s rate; null when no rate is known. */
    fun convert(amount: Double, from: String, to: String, date: LocalDate): Double? {
        if (from.equals(to, ignoreCase = true)) return amount
        val t = table(date) ?: return null
        val rf = t[from.lowercase()] ?: return null
        val rt = t[to.lowercase()] ?: return null
        if (rf == 0.0) return null
        return amount / rf * rt
    }

    /** Units of [to] per 1 unit of [from] on [date]. */
    fun rate(from: String, to: String, date: LocalDate): Double? = convert(1.0, from, to, date)

    /** Fetches any missing days in the background (at most 6 requests at a time). */
    fun prefetch(dates: Collection<LocalDate>) {
        val today = LocalDate.now()
        val wanted = dates.map { if (it.isAfter(today)) today else it }.toSet()
            .filter { !hasExact(it) && it.toString() !in failed }
        if (wanted.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            loadCache()
            wanted.map { d -> async { gate.withPermit { fetch(d) } } }.awaitAll()
        }
    }

    suspend fun ensure(dates: Collection<LocalDate>) {
        loadCache()
        val today = LocalDate.now()
        val wanted = dates.map { if (it.isAfter(today)) today else it }.toSet().filter { !hasExact(it) }
        withContext(Dispatchers.IO) {
            wanted.map { d -> async { gate.withPermit { fetch(d) } } }.awaitAll()
        }
    }

    private suspend fun fetch(date: LocalDate) {
        val key = date.toString()
        if (!inFlight.add(key)) return
        try {
            val today = LocalDate.now()
            val tags = if (date == today) listOf(key, "latest") else listOf(key)
            for (tag in tags) {
                val body = get("https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@$tag/v1/currencies/usd.min.json")
                    ?: get("https://$tag.currency-api.pages.dev/v1/currencies/usd.min.json")
                    ?: continue
                val rates = parse(body) ?: continue
                // Store under the requested day so lookups hit; "latest" may be a day behind.
                dao.upsert(FxRateEntity(key, json.encodeToString(JsonObject.serializer(), toJson(rates))))
                synchronized(memLock) { mem[key] = rates }
                _version.value++
                return
            }
            failed.add(key)
        } finally {
            inFlight.remove(key)
        }
    }

    private fun get(url: String): String? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }
    } catch (e: Exception) {
        Log.w("Fx", "fetch failed $url: ${e.message}"); null
    }

    private fun parse(body: String): Map<String, Double>? = try {
        val root = json.parseToJsonElement(body).jsonObject
        val obj = (root["usd"] as? JsonObject) ?: root
        obj.mapNotNull { (k, v) -> runCatching { v.jsonPrimitive.doubleOrNull }.getOrNull()?.let { k to it } }.toMap()
            .takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun toJson(m: Map<String, Double>) = JsonObject(m.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) })
}
