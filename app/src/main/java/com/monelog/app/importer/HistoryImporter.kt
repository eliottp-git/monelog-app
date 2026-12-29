package com.monelog.app.importer

import android.content.Context
import androidx.room.withTransaction
import com.monelog.app.data.AppDatabase
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.OutboxEntry
import com.monelog.app.data.PlaceSource
import com.monelog.app.data.TransactionEntity
import com.monelog.app.location.Place
import com.monelog.app.location.PlaceKey
import com.monelog.app.sync.SyncManager
import com.monelog.app.ui.CategoryIcons
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

@Serializable
data class HistoryRow(
    @SerialName("row_id") val rowId: Int,
    val date: String,
    val name: String? = null,
    @SerialName("is_paid") val isPaid: Boolean,
    val amount: Double,
    val type: String,
    val currency: String,
    val account: String? = null,
    val category: String? = null,
    val subcategory: String? = null,
    val goal: String? = null,
    val description: String? = null,
    @SerialName("source_file") val sourceFile: String? = null,
    val city: String? = null,
    val region: String? = null,
    /** ISO 3166 code */
    val country: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val approximate: Boolean = false,
)

/**
 * Imports history rows, either from a file bundled at build time (see app/build.gradle.kts) or
 * from a CSV. A row is skipped when the app already has the record, wherever it was made: each saved
 * record accounts for one row with the same contents, so two equal purchases on one day stay two.
 *
 * Ids are derived from the row contents, so a row imported before is also known after the record was
 * edited or deleted, and a second phone gives the same ids. Rows go out insert-only so server edits win.
 * The id prefixes below are fixed strings: changing them would duplicate already-imported rows.
 */
class HistoryImporter(private val context: Context, private val db: AppDatabase) {

    /**
     * [transactions] were added and [skipped] rows were there already. [withoutPosition] rows name a
     * place but not where it is, so it could not be saved.
     */
    data class Result(val transactions: Int, val skipped: Int, val categories: Int, val locations: Int = 0, val withoutPosition: Int = 0)

    fun bundledRows(): List<HistoryRow>? = runCatching {
        context.assets.open("seed/history.json").bufferedReader().use { it.readText() }
    }.getOrNull()?.let { Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(HistoryRow.serializer()), it) }

    suspend fun importRows(rows: List<HistoryRow>, source: String): Result {
        val zone = ZoneId.systemDefault()
        val ids = rowIds(rows)
        val matches = findSaved(rows, ids, zone)
        val known = ids.chunked(500).flatMap { db.transactions().getAll(it) }.mapTo(HashSet()) { it.id }
        val added = rows.indices.filter { matches[it] == null && ids[it] !in known }
        val existing = db.categories().all()
        val byKey = existing.associateBy { key(it.name, it.isIncome) }.toMutableMap()
        val newCats = mutableListOf<CategoryEntity>()

        // Category order: most used first.
        val usage = added.map(rows::get).groupingBy { key(it.category ?: "Other", it.type == "income") }.eachCount()
        val positions = mutableMapOf(false to (existing.filter { !it.isIncome }.maxOfOrNull { it.position } ?: -1),
            true to (existing.filter { it.isIncome }.maxOfOrNull { it.position } ?: -1))
        usage.entries.sortedByDescending { it.value }.forEach { (k, _) ->
            if (k in byKey) return@forEach
            val isIncome = k.startsWith("i:")
            val name = k.substringAfter(':')
            val (icon, color) = CategoryIcons.guess(name, isIncome)
            val pos = positions.getValue(isIncome) + 1
            positions[isIncome] = pos
            val cat = CategoryEntity(
                id = UUID.nameUUIDFromBytes("budge-category:$k".toByteArray()).toString(),
                name = name, icon = icon, color = color, isIncome = isIncome, position = pos,
            )
            byKey[k] = cat; newCats += cat
        }

        val txs = added.map { i ->
            val r = rows[i]
            val cat = byKey.getValue(key(r.category ?: "Other", r.type == "income"))
            val from = LocalDate.parse(r.date).atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
            TransactionEntity(
                id = ids[i],
                name = r.name?.takeIf { it.isNotBlank() } ?: cat.name,
                description = r.description,
                price = kotlin.math.abs(r.amount),
                currency = r.currency.uppercase(),
                categoryId = cat.id,
                from = from,
                completed = r.isPaid,
                color = cat.color,
                categoryIconColor = cat.color,
                importedFrom = source,
            )
        }

        // A row that is there already can still bring the location its record lacks.
        val new = added.toSet()
        val places = rows.mapIndexedNotNull { i, r ->
            val id = matches[i] ?: ids[i].takeIf { i in new }
            if (id == null || r.latitude == null || r.longitude == null) null
            else LocationEntity(id, r.latitude, r.longitude, approximate = r.approximate).let { l ->
                // Without a country the names can't be filtered by, so they are looked up.
                if (r.country == null) l else l.named(Place(r.country, r.region, r.city), PlaceSource.MANUAL)
            }
        }
        val newPlaces = db.withTransaction {
            db.categories().insertIgnore(newCats)
            db.transactions().insertIgnore(txs)
            db.outbox().enqueueIfAbsent(newCats.map { OutboxEntry(tableName = "categories", rowId = it.id, insertOnly = true) })
            db.outbox().enqueueIfAbsent(txs.map { OutboxEntry(tableName = "transactions", rowId = it.id, insertOnly = true) })
            // A location that was changed or removed since the last import stays that way.
            val placed = places.map { it.id }.chunked(500).flatMap { db.locations().getAll(it) }.mapTo(HashSet()) { it.id }
            places.filter { it.id !in placed }.also { fresh ->
                fresh.chunked(500).forEach { db.locations().upsert(it) }
                db.outbox().enqueueIfAbsent(fresh.map { OutboxEntry(tableName = SyncManager.LOCATIONS, rowId = it.id, insertOnly = true) })
            }
        }
        return Result(txs.size, rows.size - txs.size, newCats.size, newPlaces.size,
            rows.count { (it.city ?: it.region ?: it.country) != null && (it.latitude == null || it.longitude == null) })
    }

    private fun rowIds(rows: List<HistoryRow>): List<String> {
        val seen = mutableMapOf<String, Int>()
        return rows.map { r ->
            // Identical occurrences on one day (e.g. two "Food" USD 5) are told apart by their order,
            // so the bundled history and a later CSV of the same period give the same ids.
            val base = "${r.date}|${r.name.orEmpty().trim()}|${r.amount}|${r.currency.uppercase()}|${r.category.orEmpty()}|${r.subcategory.orEmpty()}"
            val n = seen.merge(base, 1, Int::plus)!! - 1
            UUID.nameUUIDFromBytes("budge-tx:$base|$n".toByteArray()).toString()
        }
    }

    /** For each row the id of the saved record it stands for, or null. No record stands for two rows. */
    private suspend fun findSaved(rows: List<HistoryRow>, ids: List<String>, zone: ZoneId): List<String?> {
        val categories = db.categories().all().associateBy { it.id }
        fun contents(date: String, name: String, price: Double, currency: String, category: String, isIncome: Boolean) =
            listOf(date, name.trim(), BigDecimal.valueOf(price).abs().stripTrailingZeros().toPlainString(), currency.uppercase(), category.trim(), isIncome)
        val saved = db.transactions().allForExport().groupByTo(HashMap()) { t ->
            val c = t.categoryId?.let { categories[it] }
            contents(Instant.ofEpochMilli(t.from).atZone(zone).toLocalDate().toString(), t.name, t.price, t.currency, c?.name.orEmpty(), c?.isIncome ?: false)
        }
        return rows.mapIndexed { i, r ->
            // A record without a name or category was given one when it was imported.
            val category = r.category.orEmpty()
            val name = r.name?.ifBlank { null }
            val same = sequenceOf(category, category.ifEmpty { "Other" }).distinct()
                .mapNotNull { c -> saved[contents(r.date, name ?: c, r.amount, r.currency, c, r.type == "income")]?.ifEmpty { null } }.firstOrNull()
            same?.let { l -> (l.firstOrNull { it.id == ids[i] } ?: l.first()).also { l.remove(it) }.id }
        }
    }

    private fun key(name: String, isIncome: Boolean) = (if (isIncome) "i:" else "e:") + name.trim()
}

/**
 * The CSV format for import and export. Columns, in any order (only Date and Amount are required):
 *
 *   Date        yyyy-MM-dd (dd-MM-yyyy is also read)
 *   Name        the record's name
 *   Amount      negative for an expense, positive for income
 *   Currency    ISO code, e.g. USD
 *   Category    created if it doesn't exist yet
 *   Type        "expense" or "income"; when present it decides the category type
 *   Description free text
 *   City, Region, Country   where the record was made; the country as its English name or two-letter code
 *   Latitude, Longitude     the position in degrees; a place is only imported when both are there
 *   Approximate location    "yes" when the position only stands for the town
 *
 * Files split into sections by "###" lines are read section by section, and only sections whose
 * header has Date and Amount columns are imported.
 */
object Csv {
    val header = listOf("Date", "Name", "Amount", "Currency", "Category", "Type", "Description",
        "City", "Region", "Country", "Latitude", "Longitude", "Approximate location")

    /** The location columns of one record. */
    fun locationCells(l: LocationEntity?): List<String> =
        if (l == null) List(6) { "" }
        else listOf(l.city.orEmpty(), l.region.orEmpty(), l.place.country.orEmpty(), degrees(l.latitude), degrees(l.longitude), if (l.approximate) "yes" else "")

    private fun degrees(d: Double) = java.math.BigDecimal.valueOf(d).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private val countries by lazy { Locale.getISOCountries().associateBy { PlaceKey.fold(Place.countryName(it)) } }
    private fun countryCode(text: String): String? = countries[PlaceKey.fold(text)] ?: text.uppercase(Locale.ROOT).takeIf { it in countries.values }

    /** A small example file to fill in. */
    fun template(): String = buildString {
        appendLine(header.joinToString(","))
        appendLine("2026-01-05,Groceries,-42.50,USD,Supermarket,expense,Weekly shop,Granada,Andalusia,Spain,37.1773,-3.5986,")
        appendLine("2026-01-05,Coffee,-3.80,EUR,Coffee,expense,,,,,,,")
        appendLine("2026-01-31,Salary,2500,USD,Salary,income,January,,,,,,")
    }

    fun write(rows: List<List<String>>): String = buildString {
        appendLine(header.joinToString(","))
        rows.forEach { r -> appendLine(r.joinToString(",") { quote(it) }) }
    }

    private fun quote(v: String) =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    fun parse(text: String): List<HistoryRow> {
        val lines = joinQuoted(text.removePrefix("\uFEFF").replace("\r\n", "\n").split("\n"))
        val out = mutableListOf<HistoryRow>()
        var inTx = false
        var header: List<String> = emptyList()
        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.trim() == "###") { inTx = false; header = emptyList(); continue }
            if (line.isBlank()) continue
            val cells = splitCsv(line)
            if (header.isEmpty()) {
                header = cells.map { it.trim() }
                inTx = header.any { it.startsWith("Date", true) } && header.any { it.startsWith("Amount", true) }
                continue
            }
            if (!inTx) continue
            fun col(vararg prefixes: String) = prefixes.firstNotNullOfOrNull { p ->
                header.indexOfFirst { it.startsWith(p, ignoreCase = true) }.takeIf { it >= 0 }?.let { cells.getOrNull(it)?.trim() }
            }
            val iso = isoDate(col("Date") ?: continue) ?: continue
            val amount = col("Amount")?.replace(",", "")?.toDoubleOrNull() ?: continue
            val type = col("Type")?.lowercase()?.takeIf { it == "income" || it == "expense" }
                ?: if (amount > 0) "income" else "expense"
            out += HistoryRow(
                rowId = out.size + 1,
                date = iso,
                name = col("Name", "Payment")?.ifBlank { null },
                isPaid = col("Is paid")?.equals("false", ignoreCase = true) != true,
                amount = amount,
                type = type,
                currency = col("Currency")?.uppercase()?.ifBlank { null } ?: "USD",
                account = col("Account")?.ifBlank { null },
                category = col("Category")?.ifBlank { null },
                subcategory = col("Subcategory")?.ifBlank { null },
                goal = col("Goal")?.ifBlank { null },
                description = col("Description")?.ifBlank { null },
                city = col("City")?.ifBlank { null },
                region = col("Region")?.ifBlank { null },
                country = col("Country")?.ifBlank { null }?.let(::countryCode),
                latitude = col("Latitude")?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 },
                longitude = col("Longitude")?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 },
                approximate = col("Approximate location")?.lowercase() in setOf("yes", "true"),
            )
        }
        return out.sortedBy { it.date }
    }

    /** Puts a quoted text that runs over several lines, such as a long note, back into one. */
    private fun joinQuoted(lines: List<String>): List<String> {
        /** Whether [l] ends inside a quoted cell. Quotes only open one at its start, so 5" stays as it is. */
        fun open(l: String, inside: Boolean = false): Boolean {
            var quoted = inside
            var start = !inside
            for (c in l) {
                if (c == '"' && (quoted || start)) {
                    start = quoted // a second quote right after a closing one goes on with the text
                    quoted = !quoted
                } else start = c == ',' && !quoted
            }
            return quoted
        }
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            // A quote that is never closed is just a stray one.
            val end = if (open(lines[i])) (i + 1 until lines.size).firstOrNull { !open(lines[it], inside = true) } ?: i else i
            out += lines.subList(i, end + 1).joinToString("\n")
            i = end + 1
        }
        return out
    }

    private fun isoDate(s: String): String? {
        val d = s.trim().take(10).split('-')
        if (d.size != 3) return null
        return when {
            d[0].length == 4 -> "${d[0]}-${d[1].padStart(2, '0')}-${d[2].padStart(2, '0')}"
            d[2].length == 4 -> "${d[2]}-${d[1].padStart(2, '0')}-${d[0].padStart(2, '0')}"
            else -> null
        }
    }

    private fun splitCsv(line: String): List<String> {
        val res = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' && (quoted || sb.isBlank()) -> quoted = !quoted
                c == ',' && !quoted -> { res += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        res += sb.toString()
        return res
    }
}
