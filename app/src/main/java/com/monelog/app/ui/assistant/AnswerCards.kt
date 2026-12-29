package com.monelog.app.ui.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.assistant.AnswerCard
import com.monelog.app.search.RecordType
import com.monelog.app.search.TransactionQuery
import com.monelog.app.ui.Money
import com.monelog.app.ui.analytics.BarChart
import com.monelog.app.ui.analytics.Bucket
import com.monelog.app.ui.analytics.Grain
import com.monelog.app.ui.analytics.Item
import com.monelog.app.ui.analytics.LineChart
import com.monelog.app.ui.analytics.NoCategoryColor
import com.monelog.app.ui.analytics.RecordLine
import com.monelog.app.ui.analytics.Series
import com.monelog.app.ui.analytics.SeriesColors
import com.monelog.app.ui.analytics.analyticsFilters
import com.monelog.app.ui.analytics.buckets
import com.monelog.app.ui.analytics.title
import com.monelog.app.ui.search.countLabel
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

/** What the answer shows besides words. */
@Composable
fun AnswerCards(services: Services, cards: List<AnswerCard>, onOpen: (String) -> Unit, onAnalytics: (TransactionQuery) -> Unit) {
    // A chart that can be opened in Analytics has its own button.
    val linked = cards.any { it is AnswerCard.Chart && analyticsFilters(it.query, LocalDate.now()) != null }
    cards.forEach { c ->
        when (c) {
            is AnswerCard.Records -> RecordList(services, c, onOpen)
            is AnswerCard.Chart -> ChartCard(services, c, onAnalytics)
            is AnswerCard.Analytics -> if (!linked) FilledTonalButton(onClick = { onAnalytics(c.query) }) {
                Icon(Icons.Filled.Insights, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Open in Analytics")
            }
        }
    }
}

/** [others] are the secondary currencies chosen in Settings. */
private class Found(val currency: String, val others: List<String>, val items: List<Item>) {
    fun total(income: Boolean, c: String = currency) = items.filter { it.isIncome == income }.sumOf { it.amounts[c] ?: 0.0 }
}

/** The records behind a card as they are now, with their amounts in the chosen currencies. */
@Composable
private fun found(services: Services, query: TransactionQuery): Found? {
    val flow = remember(query) {
        combine(services.search.observe(flowOf(query)), services.prefs.mainCurrency, services.prefs.shownCurrencies) { r, main, shown ->
            val others = shown - main
            Found(main, others, r.records.map { x ->
                Item(x.tx, x.category, x.date, (listOf(main) + others).mapNotNull { c ->
                    services.fx.convert(x.tx.price, x.tx.currency, c, x.date)?.let { c to it }
                }.toMap())
            })
        }.flowOn(Dispatchers.Default)
    }
    return flow.collectAsStateWithLifecycle(null).value
}

@Composable
private fun CardFrame(content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Surface1, contentColor = Color(0xFFF2F2F7)) {
        Column(Modifier.padding(top = 14.dp, start = 14.dp, end = 14.dp, bottom = 10.dp), content = content)
    }

/** Every matching record, in a box of its own that scrolls. */
@Composable
private fun RecordList(services: Services, card: AnswerCard.Records, onOpen: (String) -> Unit) {
    val f = found(services, card.query)
    CardFrame {
        Text(card.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (f == null) { Spacer(Modifier.height(200.dp)); return@CardFrame }
        val expense = f.total(false)
        val income = f.total(true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 2.dp)) {
            Text(countLabel(f.items.size), color = Muted, fontSize = 13.sp)
            if (expense > 0) Text(Money.format(-expense, f.currency), color = ExpenseRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (income > 0) Text(Money.format(income, f.currency, signed = true), color = IncomeGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        // Income less expenses, as under the totals of the search screen.
        if (f.others.isNotEmpty()) Text(
            (if (expense > 0 && income > 0) "Net " else "") +
                f.others.joinToString("  ·  ") { c -> Money.format(f.total(true, c) - f.total(false, c), c, signed = true) },
            color = Muted, fontSize = 12.sp,
        )
        Spacer(Modifier.height(8.dp))
        // About five and a half rows, so a cut-off one shows that there is more.
        LazyColumn(Modifier.heightIn(max = 336.dp).semantics { contentDescription = card.title }) {
            items(f.items, key = { it.tx.id }) { item ->
                val note = item.tx.description?.takeIf { it.isNotBlank() }
                RecordLine(item, f.currency, listOfNotNull(item.date.format(dayFmt), item.category?.name).joinToString(" · "),
                    others = f.others, note = note, signed = true, onOpen = onOpen)
            }
        }
    }
}

/** One line of the chart, with its amount at every point. */
private class Line(val name: String, val color: Color, val amounts: List<Double>)

private const val MAX_LINES = 5
private const val MAX_BARS = 31

/** Totals as bars around their average, or as a line when there are many; categories as a line each. */
@Composable
private fun ChartCard(services: Services, card: AnswerCard.Chart, onAnalytics: (TransactionQuery) -> Unit) {
    val f = found(services, card.query)
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    CardFrame {
        Text(card.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (f == null) { Spacer(Modifier.height(240.dp)); return@CardFrame }
        val points = remember(f) { points(f, card) }
        val lines = remember(points) { if (card.byCategory) categoryLines(f, points) else emptyList() }
        val average = points.sumOf { it.total } / points.size.coerceAtLeast(1)
        val money = { a: Double -> Money.format(a, f.currency) }
        val step = card.grain.label.lowercase()
        Text("Total ${money(points.sumOf { it.total })}  ·  average ${money(average)} per $step", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        val labels = points.map { it.label }
        val sel = picked?.takeIf { it in points.indices }
        val axis = { a: Double -> Money.compact(a, f.currency) }
        val color = if (card.query.type == RecordType.INCOME) IncomeGreen else ExpenseRed
        when {
            lines.size > 1 -> LineChart(labels, remember(lines) { lines.map { Series(it.color, it.amounts) } }, card, sel, { picked = it }, axis)
            points.size > MAX_BARS -> LineChart(labels, remember(points) { listOf(Series(color, points.map { it.total })) }, card, sel, { picked = it }, axis)
            else -> BarChart(labels, remember(points) { listOf(Series(color, points.map { it.total })) }, sel, { picked = it }, axis, average = average)
        }
        if (sel != null) Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text(title(points[sel], card.grain), Modifier.weight(1f), color = Muted, fontSize = 13.sp)
            Text(money(points[sel].total), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        // Amounts of the picked point, or of the whole period.
        if (lines.size > 1) Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(l.color))
                    Spacer(Modifier.width(8.dp))
                    Text(l.name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(money(if (sel == null) l.amounts.sum() else l.amounts[sel]), fontSize = 13.sp)
                }
            }
        }
        if (remember(card) { analyticsFilters(card.query, LocalDate.now()) } != null)
            TextButton(onClick = { onAnalytics(card.query) }, modifier = Modifier.align(Alignment.End)) {
                Icon(Icons.Filled.Insights, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Analytics")
            }
        else Spacer(Modifier.height(6.dp))
    }
}

/** The whole period up to today, or up to its last day when upcoming records count. */
private fun points(f: Found, card: AnswerCard.Chart): List<Bucket> {
    val q = card.query
    val today = LocalDate.now()
    val end = when {
        q.includeUpcoming -> q.to ?: f.items.maxOfOrNull { it.date } ?: today
        else -> minOf(q.to ?: today, today)
    }
    return buckets(f.items, q.from!!, end, card.grain, f.currency)
}

/** The biggest categories, with the others added up in grey. */
private fun categoryLines(f: Found, points: List<Bucket>): List<Line> {
    val ranked = f.items.groupBy { it.key }.entries.sortedByDescending { (_, xs) -> xs.sumOf { it.amounts[f.currency] ?: 0.0 } }
    // One left over is shown by its own name.
    val top = if (ranked.size <= MAX_LINES + 1) ranked else ranked.take(MAX_LINES)
    val rest = ranked.drop(top.size).map { it.key }
    return top.mapIndexed { i, (k, xs) -> Line(xs.first().category?.name ?: "No Category", Color(SeriesColors[i]), points.map { it.byCategory[k] ?: 0.0 }) } +
        if (rest.isEmpty()) emptyList()
        else listOf(Line("${rest.size} others", Color(NoCategoryColor), points.map { b -> rest.sumOf { b.byCategory[it] ?: 0.0 } }))
}
