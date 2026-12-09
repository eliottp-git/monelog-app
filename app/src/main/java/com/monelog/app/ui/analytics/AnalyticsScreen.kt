package com.monelog.app.ui.analytics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.data.CategoryEntity
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.Money
import com.monelog.app.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val dFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
private val chipFmt = DateTimeFormatter.ofPattern("MMM ''yy", Locale.US)
private val OnCard = Color(0xFFF2F2F7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(vm: AnalyticsViewModel, onBack: () -> Unit) {
    val report by vm.report.collectAsStateWithLifecycle()
    val f by vm.filters.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<String?>(null) }
    var side by rememberSaveable { mutableStateOf(false) } // false = expenses, true = income

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = Color(0xFFF2F2F7),
        modifier = Modifier.background(Bg).background(Brush.verticalGradient(listOf(Color(0xFF2E2450), Bg), endY = 900f)),
        topBar = {
            TopAppBar(
                title = { Text("Analytics", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column {
                    PeriodBar(f.period) { p -> vm.update { it.copy(period = p) } }
                    FilterRow(f, cats, report, onCategories = { sheet = "cat" }, onCurrency = { sheet = "cur" },
                        onPlanned = { vm.update { it.copy(includePlanned = !it.includePlanned) } })
                }
            }
            val r = report
            if (r == null) {
                item { Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                return@LazyColumn
            }
            item { Summary(r) }
            item { Insights(r) }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    listOf(false to "Expenses", true to "Income").forEachIndexed { i, (k, label) ->
                        SegmentedButton(selected = side == k, onClick = { side = k }, shape = SegmentedButtonDefaults.itemShape(i, 2),
                            colors = SegmentedButtonDefaults.colors(activeContainerColor = (if (k) IncomeGreen else ExpenseRed).copy(alpha = 0.25f))) {
                            Text(label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item {
                AnimatedContent(side, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "side") { income ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val sd = if (income) r.income else r.expenses
                        val word = if (income) "Income" else "Expenses"
                        val color = if (income) IncomeGreen else ExpenseRed
                        ByTime(r, sd, word, color)
                        ByCategory(r, sd, word) { key -> vm.update { it.copy(categories = if (key == null) emptySet() else setOf(key)) } }
                        ByTimeAndCategory(r, sd, word)
                    }
                }
            }
            if (r.missingRates) item {
                Text("Some days' rates are still loading; totals update when they arrive.", Modifier.padding(horizontal = 20.dp), color = Muted, fontSize = 12.sp)
            }
        }
    }

    when (sheet) {
        "cat" -> CategorySheet(cats, f.categories, onDismiss = { sheet = null }) { set -> vm.update { it.copy(categories = set) } }
        "cur" -> CurrencySheet(report, f, onDismiss = { sheet = null }) { nf -> vm.update { nf } }
    }
}

// ---------- Period ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodBar(p: Period, onChange: (Period) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val now = YearMonth.now()
            listOf(
                "Month" to (p is Period.Month) to { onChange(Period.Month(now)) },
                "3 Months" to (p == Period.LastMonths(3)) to { onChange(Period.LastMonths(3)) },
                "6 Months" to (p == Period.LastMonths(6)) to { onChange(Period.LastMonths(6)) },
                "12 Months" to (p == Period.LastMonths(12)) to { onChange(Period.LastMonths(12)) },
                "Year" to (p is Period.Year) to { onChange(Period.Year(now.year)) },
                "All Time" to (p == Period.All) to { onChange(Period.All) },
                "Custom" to (p is Period.Custom) to { picking = true },
            ).forEach { (a, go) ->
                val (label, sel) = a
                FilterChip(selected = sel, onClick = go, label = { Text(label, fontWeight = if (sel) FontWeight.Bold else null) }, shape = RoundedCornerShape(14.dp))
            }
        }
        // Stepper for the chosen month or year, or the range for the others.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)) {
            val step: ((Int) -> Unit)? = when (p) {
                is Period.Month -> { d -> onChange(Period.Month(p.month.plusMonths(d.toLong()))) }
                is Period.Year -> { d -> onChange(Period.Year(p.year + d)) }
                else -> null
            }
            if (step != null) IconButton(onClick = { step(-1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.ChevronLeft, "Previous") }
            Text(
                when (p) {
                    is Period.Month -> p.month.format(chipFmt).uppercase()
                    is Period.Year -> p.year.toString()
                    is Period.Custom -> "${p.from.format(dFmt)} – ${p.to.format(dFmt)}"
                    is Period.LastMonths -> "${YearMonth.now().minusMonths(p.n - 1L).format(chipFmt).uppercase()} – ${YearMonth.now().format(chipFmt).uppercase()}"
                    Period.All -> "Everything So Far"
                },
                fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = p is Period.Custom) { picking = true }.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            if (step != null) IconButton(onClick = { step(1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.ChevronRight, "Next") }
        }
    }
    if (picking) {
        val st = rememberDateRangePickerState(
            initialSelectedStartDateMillis = (p as? Period.Custom)?.from?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
            initialSelectedEndDateMillis = (p as? Period.Custom)?.to?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(enabled = st.selectedStartDateMillis != null, onClick = {
                    val a = Instant.ofEpochMilli(st.selectedStartDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                    val b = st.selectedEndDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: a
                    onChange(Period.Custom(a, b)); picking = false
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) { DateRangePicker(st, Modifier.weight(1f), title = { Text("Choose Dates", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
    }
}

// ---------- Filters ----------

@Composable
private fun FilterRow(f: Filters, cats: List<CategoryEntity>, r: Report?, onCategories: () -> Unit, onCurrency: () -> Unit, onPlanned: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val catLabel = when (f.categories.size) {
            0 -> ""
            1 -> cats.firstOrNull { it.id in f.categories }?.name ?: "1 Category"
            else -> "${f.categories.size} Categories"
        }
        // No text until categories are picked, so all three filters fit on one line.
        val picked = f.categories.isNotEmpty()
        AssistChip(onClick = onCategories,
            label = {
                if (picked) Text(catLabel)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Category, "Categories", Modifier.size(18.dp), tint = Accent)
                    Icon(Icons.Filled.ArrowDropDown, null, tint = Accent)
                }
            },
            leadingIcon = if (picked) ({ Icon(Icons.Filled.Category, "Categories", Modifier.size(18.dp)) }) else null,
            trailingIcon = if (picked) ({ Icon(Icons.Filled.ArrowDropDown, null) }) else null, shape = RoundedCornerShape(14.dp),
            colors = if (f.categories.isNotEmpty()) AssistChipDefaults.assistChipColors(containerColor = Accent.copy(alpha = 0.25f)) else AssistChipDefaults.assistChipColors())
        val curLabel = (r?.display ?: f.showIn ?: "") + if (f.paidIn.isNotEmpty()) " · Paid In ${f.paidIn.joinToString(", ")}" else ""
        AssistChip(onClick = onCurrency, label = { Text(curLabel.ifBlank { "Currency" }) },
            leadingIcon = { Icon(Icons.Filled.CurrencyExchange, null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) }, shape = RoundedCornerShape(14.dp),
            colors = if (f.paidIn.isNotEmpty()) AssistChipDefaults.assistChipColors(containerColor = Accent.copy(alpha = 0.25f)) else AssistChipDefaults.assistChipColors())
        FilterChip(selected = f.includePlanned, onClick = onPlanned, label = { Text("Include Planned") },
            leadingIcon = { Icon(Icons.Filled.Repeat, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(14.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategorySheet(cats: List<CategoryEntity>, chosen: Set<String>, onDismiss: () -> Unit, onApply: (Set<String>) -> Unit) {
    var sel by remember { mutableStateOf(chosen) }
    ModalBottomSheet(onDismissRequest = { onApply(sel); onDismiss() }, containerColor = Surface1, contentColor = OnCard) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categories", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = { onApply(sel); onDismiss() }) { Text("Done") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            listOf(false to "Expenses", true to "Income").forEach { (inc, title) ->
                val group = cats.filter { it.isIncome == inc }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { sel = if (group.all { it.id in sel }) sel - group.map { it.id }.toSet() else sel + group.map { it.id } }) {
                        Text(if (group.isNotEmpty() && group.all { it.id in sel }) "Clear" else "Select All")
                    }
                }
                group.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { sel = if (c.id in sel) sel - c.id else sel + c.id }.padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        CatIcon(c.icon, c.color)
                        Spacer(Modifier.width(12.dp))
                        Text(c.name, Modifier.weight(1f))
                        Checkbox(checked = c.id in sel, onCheckedChange = { sel = if (it) sel + c.id else sel - c.id })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CurrencySheet(r: Report?, f: Filters, onDismiss: () -> Unit, onApply: (Filters) -> Unit) {
    var showIn by remember { mutableStateOf(r?.display ?: f.showIn) }
    var paidIn by remember { mutableStateOf(f.paidIn) }
    val done = { onApply(f.copy(showIn = showIn, paidIn = paidIn)); onDismiss() }
    ModalBottomSheet(onDismissRequest = done, containerColor = Surface1, contentColor = OnCard) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Currency", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Button(onClick = done) { Text("Done") }
            }
            Text("Show Totals In", color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (r?.currencies ?: emptyList()).forEach { c ->
                    FilterChip(selected = showIn == c, onClick = { showIn = c }, label = { Text(c) }, shape = RoundedCornerShape(14.dp))
                }
            }
            Text("Each record is converted at its own day's rate.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Text("Only Records Paid In", color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = paidIn.isEmpty(), onClick = { paidIn = emptySet() }, label = { Text("Any Currency") }, shape = RoundedCornerShape(14.dp))
                (r?.availableCurrencies ?: emptyList()).forEach { c ->
                    FilterChip(selected = c in paidIn, onClick = { paidIn = if (c in paidIn) paidIn - c else paidIn + c }, label = { Text(c) }, shape = RoundedCornerShape(14.dp))
                }
            }
        }
    }
}

// ---------- Cards ----------

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(22.dp), color = Surface1, contentColor = OnCard) {
        Column(Modifier.padding(16.dp).animateContentSize(), content = content)
    }
}

@Composable
private fun CatIcon(icon: String?, color: Int, size: Int = 34) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color(color).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Icon(CategoryIcons.get(icon), null, tint = Color(color), modifier = Modifier.size((size * 0.6).dp))
    }
}

private fun others(r: Report, m: Map<String, Double>, signed: Boolean = false) =
    r.currencies.drop(1).joinToString("  ·  ") { c -> (if (signed && (m[c] ?: 0.0) > 0) "+" else "") + Money.compact(m[c] ?: 0.0, c) }

@Composable
private fun Summary(r: Report) {
    val d = r.display
    val exp = r.expenses.total[d] ?: 0.0
    val inc = r.income.total[d] ?: 0.0
    val sav = inc - exp
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi("Expenses", Money.format(-exp, d, signed = true), others(r, r.expenses.total), ExpenseRed, Icons.AutoMirrored.Filled.TrendingDown, Modifier.weight(1f))
            Kpi("Income", Money.format(inc, d, signed = true), others(r, r.income.total), IncomeGreen, Icons.AutoMirrored.Filled.TrendingUp, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val rate = if (inc > 0) " · ${"%.0f".format(sav / inc * 100)}%" else ""
            Kpi("Savings", Money.format(sav, d, signed = true), others(r, r.savings, signed = true) , if (sav >= 0) Accent else ExpenseRed, Icons.Filled.Savings, Modifier.weight(1f), note = rate.removePrefix(" · "))
            RatioCard(r.ratio, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Kpi(label: String, value: String, sub: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, note: String = "") {
    Surface(modifier.height(124.dp), shape = RoundedCornerShape(20.dp), color = Surface1, contentColor = OnCard) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp)); Text(label, color = Color(0xFFDADAE6), fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (note.isNotBlank()) Text(note, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            AutoText(value, color, 20)
            if (sub.isNotBlank()) AutoText(sub, Muted, 11, bold = false)
        }
    }
}

@Composable
private fun AutoText(text: String, color: Color, max: Int, bold: Boolean = true) {
    androidx.compose.foundation.text.BasicText(
        text, style = androidx.compose.ui.text.TextStyle(color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
        maxLines = 1, softWrap = false,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = max.sp),
    )
}

@Composable
private fun RatioCard(ratio: Double?, modifier: Modifier) {
    val color = when { ratio == null -> Muted; ratio <= 0.7 -> IncomeGreen; ratio <= 1.0 -> Color(0xFFFFB224); else -> ExpenseRed }
    Surface(modifier.height(124.dp), shape = RoundedCornerShape(20.dp), color = Surface1, contentColor = OnCard) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Expense To Income", color = Color(0xFFDADAE6), fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), maxLines = 1)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                Gauge((ratio ?: 0.0).toFloat(), color, Modifier.fillMaxWidth().height(66.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ratio?.let { "%.0f%%".format(it * 100) } ?: "–", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = color)
                    Text(when { ratio == null -> "No Income"; ratio <= 1.0 -> "Of Income Spent"; else -> "More Than Earned" }, color = Muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun Insights(r: Report) {
    val d = r.display
    val exp = r.expenses.total[d] ?: 0.0
    val months = r.elapsedBuckets.toDouble()
    val top = r.expenses.byCategory.firstOrNull()
    val big = r.expenses.largest
    val items = listOfNotNull(
        Triple(Icons.Filled.CalendarToday, "Per Day", Money.format(exp / r.elapsedDays, d)),
        if (!r.daily) Triple(Icons.Filled.DateRange, "Per Month", Money.format(exp / months, d)) else null,
        top?.let { Triple(Icons.Filled.Star, "Top Category", it.name) },
        big?.let { Triple(Icons.Filled.ArrowUpward, "Largest Expense", Money.format(it.amounts[d] ?: 0.0, d)) },
        Triple(Icons.Filled.Receipt, "Records", "${r.expenses.count} Expenses · ${r.income.count} Income"),
    )
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.take(4).chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { (icon, label, value) ->
                    Surface(Modifier.weight(1f).height(72.dp), shape = RoundedCornerShape(16.dp), color = Surface1, contentColor = OnCard) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                                Icon(icon, null, tint = Accent, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(label, color = Muted, fontSize = 11.sp, maxLines = 1)
                                AutoText(value, OnCard, 14)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, sub: String? = null) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    if (sub != null) Text(sub, color = Muted, fontSize = 12.sp)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Detail(date: LocalDate, daily: Boolean, content: @Composable RowScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp), color = Surface2, contentColor = OnCard) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(date.format(DateTimeFormatter.ofPattern(if (daily) "EEE d MMM" else "MMMM yyyy", Locale.US)), color = Muted, fontSize = 13.sp)
            content()
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color)); Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, color = Color(0xFFDADAE6), maxLines = 1)
    }
}

@Composable
private fun ByTime(r: Report, sd: Side, word: String, color: Color) {
    var sel by remember(r.from, r.to, word) { mutableStateOf<Int?>(null) }
    val d = r.display
    val avg = sd.buckets.take(r.elapsedBuckets).sumOf { it.total } / r.elapsedBuckets
    Card {
        SectionTitle("$word By ${if (r.daily) "Day" else "Month"}", "Dashed line: average ${Money.format(avg, d)} per ${if (r.daily) "day" else "month"}")
        BarChart(sd.buckets.map { it.label }, sd.buckets.map { it.total }, color, sel, { sel = it }, { Money.compact(it, d) }, average = avg)
        sel?.let { i ->
            val b = sd.buckets[i]
            Detail(b.start, r.daily) {
                Text(Money.format(b.total, d), fontWeight = FontWeight.Bold)
                if (avg > 0) {
                    val diff = (b.total - avg) / avg * 100
                    Text("${if (diff >= 0) "+" else ""}${"%.0f".format(diff)}% vs average", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ByCategory(r: Report, sd: Side, word: String, onFilter: (String?) -> Unit) {
    var sel by remember(r.from, r.to, word) { mutableStateOf<String?>(null) }
    var showAll by remember(word) { mutableStateOf(false) }
    val d = r.display
    val total = sd.byCategory.sumOf { it.amount }
    Card {
        SectionTitle("$word By Category", "Tap a slice or a row to highlight it")
        if (sd.byCategory.isEmpty()) { Text("Nothing in this period.", color = Muted); return@Card }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Donut(sd.byCategory, sel, { sel = it }, center = {
                val s = sd.byCategory.firstOrNull { it.key == sel }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 120.dp)) {
                    Text(s?.name ?: "Total", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AutoText(Money.compact(s?.amount ?: total, d), Color.White, 22)
                    if (s != null && total > 0) Text("%.1f%%".format(s.amount / total * 100), color = Color(s.color), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            })
        }
        Spacer(Modifier.height(12.dp))
        val shown = if (showAll) sd.byCategory else sd.byCategory.take(6)
        shown.forEach { s ->
            val selected = s.key == sel
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Surface2 else Color.Transparent)
                    .clickable { sel = if (selected) null else s.key }.padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CatIcon(s.icon, s.iconColor, 32)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(s.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Money.format(s.amount, d), fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShareBar((s.amount / total.coerceAtLeast(1e-9)).toFloat(), Color(s.color), Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text("%.0f%% · %d".format(s.amount / total.coerceAtLeast(1e-9) * 100, s.count), color = Muted, fontSize = 11.sp)
                    }
                }
            }
            if (selected && s.key != "none") {
                TextButton(onClick = { onFilter(s.key) }, modifier = Modifier.padding(start = 42.dp)) { Text("Show Only ${s.name}") }
            }
        }
        if (sd.byCategory.size > 6) TextButton(onClick = { showAll = !showAll }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (showAll) "Show Less" else "Show All ${sd.byCategory.size}")
        }
    }
}

@Composable
private fun ByTimeAndCategory(r: Report, sd: Side, word: String) {
    var sel by remember(r.from, r.to, word) { mutableStateOf<Int?>(null) }
    val d = r.display
    // Five biggest categories keep their colour; the rest share one.
    val top = sd.byCategory.take(5)
    val topKeys = top.map { it.key }.toSet()
    val otherColor = Color(RestColor)
    val stacks = sd.buckets.map { b ->
        // "Other" sits at the bottom so it reads as an ordinary segment, not a cap.
        listOf(otherColor to b.byCategory.filterKeys { it !in topKeys }.values.sum()) +
            top.reversed().map { Color(it.color) to (b.byCategory[it.key] ?: 0.0) }
    }
    Card {
        SectionTitle("$word By ${if (r.daily) "Day" else "Month"} And Category")
        if (sd.byCategory.isEmpty()) { Text("Nothing in this period.", color = Muted); return@Card }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            top.forEach { Legend(Color(it.color), it.name) }
            if (sd.byCategory.size > 5) Legend(otherColor, "Other")
        }
        Spacer(Modifier.height(8.dp))
        BarChart(sd.buckets.map { it.label }, sd.buckets.map { it.total }, Accent, sel, { sel = it }, { Money.compact(it, d) }, stacks = stacks, height = 210.dp)
        sel?.let { i ->
            val b = sd.buckets[i]
            Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp), color = Surface2, contentColor = OnCard) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row {
                        Text(b.start.format(DateTimeFormatter.ofPattern(if (r.daily) "EEE d MMM" else "MMMM yyyy", Locale.US)), color = Muted, modifier = Modifier.weight(1f))
                        Text(Money.format(b.total, d), fontWeight = FontWeight.Bold)
                    }
                    b.byCategory.entries.sortedByDescending { it.value }.filter { it.value > 0 }.take(8).forEach { (k, v) ->
                        val s = sd.byCategory.firstOrNull { it.key == k }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(s?.color ?: 0xFF8B8D98.toInt())))
                            Spacer(Modifier.width(8.dp))
                            Text(s?.name ?: "No Category", Modifier.weight(1f), fontSize = 13.sp)
                            Text(Money.format(v, d), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
