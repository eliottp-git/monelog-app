package com.monelog.app.ui.analytics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.data.CategoryEntity
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.DateRangeDialog
import com.monelog.app.ui.Money
import com.monelog.app.location.PlaceNode
import com.monelog.app.location.placesLabel
import com.monelog.app.ui.location.PlaceFilterSheet
import com.monelog.app.ui.theme.*
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
private val chipFmt = DateTimeFormatter.ofPattern("MMM ''yy", Locale.US)
private val OnCard = Color(0xFFF2F2F7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(vm: AnalyticsViewModel, startIncome: Boolean = false, onBack: () -> Unit, onOpen: (id: String) -> Unit) {
    val report by vm.report.collectAsStateWithLifecycle()
    val f by vm.filters.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val hidden by vm.hidden.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<String?>(null) }
    var side by rememberSaveable { mutableStateOf(startIncome) } // false = expenses, true = income
    val filtered = f.categories != CategoryFilter.All || f.places.isNotEmpty()
    var mapOpen by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = Color(0xFFF2F2F7),
        modifier = Modifier.background(Bg).background(Brush.verticalGradient(listOf(Color(0xFF2E2450), Bg), endY = 900f)),
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Analytics", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                // Outside the list, so the way back to everything is in reach from any chart.
                AnimatedVisibility(filtered, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    FilterBanner(describe(f, cats, report?.places.orEmpty()), filtered, onEdit = { sheet = if (f.categories != CategoryFilter.All) "cat" else "place" }, onClear = vm::clearFilters)
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "filters") {
                Column {
                    PeriodBar(f) { p -> vm.update { it.withPeriod(p) } }
                    FilterRow(f, cats, report, onCategories = { sheet = "cat" }, onPlaces = { sheet = "place" }, onCurrency = { sheet = "cur" })
                }
            }
            val r = report
            if (r == null) {
                item { Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                return@LazyColumn
            }
            if (r.missingRates) item(key = "rates") {
                Text("Some days' rates are still loading; totals update when they arrive.", Modifier.padding(horizontal = 20.dp).animateItem(), color = Muted, fontSize = 12.sp)
            }
            if (r.upcoming.count > 0) item(key = "upcoming") {
                UpcomingCard(r, f.includeUpcoming, Modifier.animateItem()) { on -> vm.update { it.copy(includeUpcoming = on) } }
            }
            item(key = "summary") { Summary(r, Modifier.animateItem()) }
            // With only expense or only income categories chosen there is no other side to switch to.
            val bothSides = r.showsExpenses == r.showsIncome
            if (bothSides) item(key = "side") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).animateItem()) {
                    listOf(false to "Expenses", true to "Income").forEachIndexed { i, (k, label) ->
                        SegmentedButton(selected = side == k, onClick = { side = k }, shape = SegmentedButtonDefaults.itemShape(i, 2),
                            colors = SegmentedButtonDefaults.colors(activeContainerColor = (if (k) IncomeGreen else ExpenseRed).copy(alpha = 0.25f))) {
                            Text(label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item(key = "charts") {
                AnimatedContent(if (bothSides) side else r.showsIncome, Modifier.animateItem(), transitionSpec = {
                    val dir = if (targetState) 1 else -1
                    (slideInHorizontally { it / 4 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 * dir } + fadeOut())
                }, label = "side") { income ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val sd = if (income) r.income else r.expenses
                        val word = if (income) "Income" else "Expenses"
                        val color = if (income) IncomeGreen else ExpenseRed
                        Insights(r, sd, income)
                        ByTime(r, sd, word, color)
                        if (filtered) RecordsCard(r, sd, onOpen)
                        MapCard(sd, word) { mapOpen = true }
                        ByCategory(r, sd, word, f.categories != CategoryFilter.All, onOnly = { vm.setCategories(CategoryFilter.only(it)) },
                            onExclude = { vm.setCategories(f.categories.without(it)) }, onClear = { vm.setCategories(CategoryFilter.All) })
                        ByTimeAndCategory(r, sd, word, hidden, vm::setHidden)
                        TimeSeries(r, sd, word, hidden, vm::setHidden)
                    }
                }
            }
        }
    }

    val shown = report
    if (mapOpen && shown != null) {
        val income = if (shown.showsExpenses == shown.showsIncome) side else shown.showsIncome
        FullMap(shown, if (income) shown.income else shown.expenses, if (income) "Income" else "Expenses", filters = {
            PeriodBar(f) { p -> vm.update { it.withPeriod(p) } }
            FilterRow(f, cats, report, onCategories = { sheet = "cat" }, onPlaces = { sheet = "place" }, onCurrency = { sheet = "cur" })
        }, onClose = { mapOpen = false }, onOpen = onOpen)
    }

    when (sheet) {
        "place" -> PlaceFilterSheet(report?.places.orEmpty(), f.places, onDismiss = { sheet = null }, onApply = vm::setPlaces)
        "cat" -> CategoryFilterSheet(cats, f.categories, report?.hasUncategorized == true, onDismiss = { sheet = null }, onApply = vm::setCategories)
        "cur" -> CurrencySheet(report, f, onDismiss = { sheet = null }) { nf -> vm.update { nf } }
    }
}

// ---------- Period ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodBar(f: Filters, onChange: (Period) -> Unit) {
    val p = f.period
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val now = YearMonth.now()
            listOf(
                // Around the month last looked at; tapped again, back to the current one.
                "Month" to (p is Period.Month) to { onChange(Period.Month(if (p is Period.Month) now else f.anchor)) },
                "3 Months" to (p == Period.LastMonths(3)) to { onChange(Period.LastMonths(3)) },
                "6 Months" to (p == Period.LastMonths(6)) to { onChange(Period.LastMonths(6)) },
                "12 Months" to (p == Period.LastMonths(12)) to { onChange(Period.LastMonths(12)) },
                "Year" to (p is Period.Year) to { onChange(Period.Year(if (p is Period.Year) now.year else f.anchor.year)) },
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
            AnimatedContent(p, transitionSpec = {
                val a = initialState; val b = targetState
                val dir = when {
                    a is Period.Month && b is Period.Month -> b.month.compareTo(a.month)
                    a is Period.Year && b is Period.Year -> b.year.compareTo(a.year)
                    else -> 0
                }.coerceIn(-1, 1)
                (slideInHorizontally { it / 2 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 2 * dir } + fadeOut())
            }, label = "period") { shown ->
                Text(
                    when (shown) {
                        is Period.Month -> shown.month.format(chipFmt).uppercase()
                        is Period.Year -> shown.year.toString()
                        is Period.Custom -> "${shown.from.format(dFmt)} – ${shown.to.format(dFmt)}"
                        is Period.LastMonths -> "${YearMonth.now().minusMonths(shown.n - 1L).format(chipFmt).uppercase()} – ${YearMonth.now().format(chipFmt).uppercase()}"
                        Period.All -> "Everything So Far"
                    },
                    fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = shown is Period.Custom) { picking = true }.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (step != null) IconButton(onClick = { step(1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.ChevronRight, "Next") }
        }
    }
    if (picking) DateRangeDialog((p as? Period.Custom)?.from, (p as? Period.Custom)?.to, onDismiss = { picking = false }) { a, b ->
        onChange(Period.Custom(a, b)); picking = false
    }
}

// ---------- Filters ----------

/** The categories in [c], as short as possible: "Only Food", "Without Food", "3 Categories". */
private fun describe(c: CategoryFilter, cats: List<CategoryEntity>): String {
    fun name(k: String) = if (k == NO_CATEGORY) "No Category" else cats.firstOrNull { it.id == k }?.name ?: "1 Category"
    val one = c.keys.singleOrNull()
    return when {
        c == CategoryFilter.All -> "All Categories"
        c.only && one != null -> "Only ${name(one)}"
        c.only -> "${c.keys.size} Categories"
        one != null -> "Without ${name(one)}"
        else -> "Without ${c.keys.size} Categories"
    }
}

/** Everything the figures are filtered by. */
private fun describe(f: Filters, cats: List<CategoryEntity>, places: List<PlaceNode>) = listOfNotNull(
    describe(f.categories, cats).takeIf { f.categories != CategoryFilter.All }, placesLabel(f.places, places).takeIf { f.places.isNotEmpty() },
).joinToString(" · ")

/** Says that the figures are filtered, and undoes it. */
@Composable
private fun FilterBanner(text: String, on: Boolean, onEdit: () -> Unit, onClear: () -> Unit) {
    // Keeps its text while it folds away.
    var last by remember { mutableStateOf(text) }
    if (on) last = text
    Surface(onClick = onEdit, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp), shape = RoundedCornerShape(14.dp),
        color = Accent.copy(alpha = 0.25f), contentColor = OnCard) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FilterAlt, null, Modifier.size(18.dp), tint = Accent)
            Spacer(Modifier.width(8.dp))
            Text(last, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onClear) {
                Icon(Icons.Filled.Close, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Clear Filter")
            }
        }
    }
}

@Composable
private fun FilterRow(f: Filters, cats: List<CategoryEntity>, r: Report?, onCategories: () -> Unit, onPlaces: () -> Unit, onCurrency: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = onCategories, label = { Text(describe(f.categories, cats), Modifier.animateContentSize()) },
            leadingIcon = { Icon(Icons.Filled.Category, null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) }, shape = RoundedCornerShape(14.dp),
            colors = if (f.categories != CategoryFilter.All) AssistChipDefaults.assistChipColors(containerColor = Accent.copy(alpha = 0.25f)) else AssistChipDefaults.assistChipColors())
        AssistChip(onClick = onPlaces, label = { Text(if (f.places.isEmpty()) "Anywhere" else placesLabel(f.places, r?.places.orEmpty()), Modifier.animateContentSize()) },
            leadingIcon = { Icon(Icons.Filled.Place, null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) }, shape = RoundedCornerShape(14.dp),
            colors = if (f.places.isNotEmpty()) AssistChipDefaults.assistChipColors(containerColor = Accent.copy(alpha = 0.25f)) else AssistChipDefaults.assistChipColors())
        val curLabel = (r?.display ?: f.showIn ?: "") + if (f.paidIn.isNotEmpty()) " · Paid In ${f.paidIn.joinToString(", ")}" else ""
        AssistChip(onClick = onCurrency, label = { Text(curLabel.ifBlank { "Currency" }) },
            leadingIcon = { Icon(Icons.Filled.CurrencyExchange, null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) }, shape = RoundedCornerShape(14.dp),
            colors = if (f.paidIn.isNotEmpty()) AssistChipDefaults.assistChipColors(containerColor = Accent.copy(alpha = 0.25f)) else AssistChipDefaults.assistChipColors())
    }
}

/** Records after today: what they come to, and whether the figures count them. */
@Composable
private fun UpcomingCard(r: Report, counted: Boolean, modifier: Modifier = Modifier, onCount: (Boolean) -> Unit) {
    val u = r.upcoming
    val sums = listOfNotNull(
        u.expenses.takeIf { it > 0 }?.let { "${Money.format(it, r.display)} expenses" },
        u.income.takeIf { it > 0 }?.let { "${Money.format(it, r.display)} income" },
    ).joinToString(" · ")
    Surface(modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(16.dp), color = Surface1, contentColor = OnCard) {
        Row(
            (if (r.allUpcoming) Modifier else Modifier.toggleable(counted, role = Role.Switch, onValueChange = onCount)).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Schedule, null, tint = Accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (r.allUpcoming) "All of this is still to come"
                    else "${u.count} upcoming until ${r.to.format(dFmt)}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(sums, color = Muted, fontSize = 12.sp)
                if (!r.allUpcoming) Text(if (counted) "Counted in the figures below" else "Not counted: figures stop at today", color = Muted, fontSize = 12.sp)
            }
            if (!r.allUpcoming) { Spacer(Modifier.width(8.dp)); Switch(checked = counted, onCheckedChange = null) }
        }
    }
}

/** Every category starts selected. Unselecting excludes; "Only" keeps a single one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryFilterSheet(cats: List<CategoryEntity>, current: CategoryFilter, uncategorized: Boolean, onDismiss: () -> Unit, onApply: (CategoryFilter) -> Unit) {
    var sel by remember { mutableStateOf(current) }
    val known = cats.map { it.id } + NO_CATEGORY
    val rows = if (uncategorized) known else known - NO_CATEGORY
    val all = rows.all(sel::shows)
    val none = rows.none(sel::shows)
    // Swiped away with nothing selected, the filter stays as it was.
    val done = {
        if (!none) onApply(if (known.all(sel::shows)) CategoryFilter.All else sel)
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = done, containerColor = Surface1, contentColor = OnCard) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categories", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = done, enabled = !none) { Text("Done") }
        }
        Row(Modifier.padding(horizontal = 12.dp)) {
            TextButton(onClick = { sel = CategoryFilter.All }, enabled = !all) { Text("Select All") }
            TextButton(onClick = { sel = CategoryFilter.None }, enabled = !none) { Text("Unselect All") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            listOf(false to "Expenses", true to "Income").forEach { (inc, title) ->
                val group = cats.filter { it.isIncome == inc }.sortedBy { it.position }
                val keys = group.map { it.id } + if (!inc && uncategorized) listOf(NO_CATEGORY) else emptyList()
                if (keys.isEmpty()) return@forEach
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Muted, modifier = Modifier.weight(1f))
                    val on = keys.all(sel::shows)
                    TextButton(onClick = { sel = sel.with(keys, !on) }) { Text(if (on) "Unselect $title" else "Select $title") }
                }
                group.forEach { c -> CategoryCheckRow(c.name, c.icon, c.color, sel.shows(c.id), onOnly = { sel = CategoryFilter.only(c.id) }) { sel = sel.toggle(c.id) } }
                if (NO_CATEGORY in keys) CategoryCheckRow("No Category", null, NoCategoryColor, sel.shows(NO_CATEGORY),
                    onOnly = { sel = CategoryFilter.only(NO_CATEGORY) }) { sel = sel.toggle(NO_CATEGORY) }
            }
        }
    }
}

/** A category with a checkbox; [onOnly] adds a button that selects just this one. */
@Composable
fun CategoryCheckRow(name: String, icon: String?, color: Int, checked: Boolean, onOnly: (() -> Unit)? = null, onToggle: () -> Unit) {
    val alpha by animateFloatAsState(if (checked || onOnly == null) 1f else 0.5f, label = "checked")
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) { onToggle() }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).graphicsLayer { this.alpha = alpha }, verticalAlignment = Alignment.CenterVertically) {
            CatIcon(icon, color)
            Spacer(Modifier.width(12.dp))
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onOnly != null) TextButton(onClick = onOnly) { Text("Only") }
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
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
internal fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(22.dp), color = Surface1, contentColor = OnCard) {
        Column(Modifier.padding(16.dp).animateContentSize(), content = content)
    }
}

@Composable
internal fun CatIcon(icon: String?, color: Int, size: Int = 34) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color(color).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Icon(CategoryIcons.get(icon), null, tint = Color(color), modifier = Modifier.size((size * 0.6).dp))
    }
}

private fun others(r: Report, m: Map<String, Double>, signed: Boolean = false) =
    r.currencies.drop(1).joinToString("  ·  ") { c -> (if (signed && (m[c] ?: 0.0) > 0) "+" else "") + Money.compact(m[c] ?: 0.0, c) }

@Composable
private fun Summary(r: Report, modifier: Modifier = Modifier) {
    val d = r.display
    val exp = r.expenses.total[d] ?: 0.0
    val inc = r.income.total[d] ?: 0.0
    val sav = inc - exp
    // Savings and the ratio compare both sides, so they only make sense when both are on show.
    val both = r.showsExpenses == r.showsIncome
    Column(modifier.padding(horizontal = 12.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (both || r.showsExpenses) Kpi("Expenses", exp, { Money.format(-it, d, signed = true) }, others(r, r.expenses.total), ExpenseRed, Icons.AutoMirrored.Filled.TrendingDown, Modifier.weight(1f))
            if (both || r.showsIncome) Kpi("Income", inc, { Money.format(it, d, signed = true) }, others(r, r.income.total), IncomeGreen, Icons.AutoMirrored.Filled.TrendingUp, Modifier.weight(1f))
        }
        if (both) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi("Savings", sav, { Money.format(it, d, signed = true) }, others(r, r.savings, signed = true), if (sav >= 0) Accent else ExpenseRed, Icons.Filled.Savings, Modifier.weight(1f),
                note = if (inc > 0) "${"%.0f".format(sav / inc * 100)}%" else "")
            RatioCard(r.ratio, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Kpi(label: String, value: Double, format: (Double) -> String, sub: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, note: String = "") {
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
            AutoText(format(animatedAmount(value)), color, 20)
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
private fun Insights(r: Report, sd: Side, income: Boolean) {
    val d = r.display
    val total = sd.total[d] ?: 0.0
    val items = listOfNotNull(
        Triple(Icons.Filled.CalendarToday, "Per Day", Money.format(total / r.elapsedDays, d)),
        if (!r.daily) Triple(Icons.Filled.DateRange, "Per Month", Money.format(total / r.elapsedBuckets, d)) else null,
        sd.byCategory.firstOrNull()?.let { Triple(Icons.Filled.Star, "Top Category", it.name) },
        sd.largest?.let { Triple(Icons.Filled.ArrowUpward, if (income) "Largest Income" else "Largest Expense", Money.format(it.amounts[d] ?: 0.0, d)) },
        Triple(Icons.Filled.Receipt, "Records", sd.count.toString()),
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
internal fun SectionTitle(title: String, sub: String? = null) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    if (sub != null) Text(sub, color = Muted, fontSize = 12.sp)
    Spacer(Modifier.height(10.dp))
}

internal fun title(b: Bucket, grain: Grain): String = when (grain) {
    Grain.Day -> b.start.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.US))
    Grain.Week -> "${b.start.format(DateTimeFormatter.ofPattern("d MMM", Locale.US))} – ${b.end.format(dFmt)}"
    Grain.Month -> b.start.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))
}

/** The amounts behind the picked bar or point, biggest first. */
@Composable
private fun BucketDetail(b: Bucket, grain: Grain, sd: Side, hidden: Set<String>, d: String) {
    val rows = sd.byCategory.filter { it.key !in hidden && (b.byCategory[it.key] ?: 0.0) > 0 }.sortedByDescending { b.byCategory[it.key] }
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp), color = Surface2, contentColor = OnCard) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(title(b, grain), color = Muted, modifier = Modifier.weight(1f))
                Text(Money.format(rows.sumOf { b.byCategory[it.key] ?: 0.0 }, d), fontWeight = FontWeight.Bold)
            }
            rows.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(s.color)))
                    Spacer(Modifier.width(8.dp))
                    Text(s.name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.format(b.byCategory[s.key] ?: 0.0, d), fontSize = 13.sp)
                }
            }
        }
    }
}

/** Names every category on the chart. Tapping one takes it off, greyed out, and tapping it again puts it back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Captions(sd: Side, hidden: Set<String>, onHidden: (Set<String>) -> Unit) {
    val keys = sd.byCategory.map { it.key }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tap a caption to hide or show it", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
        val anyHidden = keys.any { it in hidden }
        TextButton(onClick = { onHidden(if (anyHidden) hidden - keys.toSet() else hidden + keys) }) { Text(if (anyHidden) "Show All" else "Hide All") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        sd.byCategory.forEach { s ->
            val on = s.key !in hidden
            val dot by animateColorAsState(if (on) Color(s.color) else Color(0xFF55555F), label = "dot")
            val ink by animateColorAsState(if (on) Color(0xFFDADAE6) else Color(0xFF6E6E7C), label = "ink")
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).toggleable(on, role = Role.Checkbox) { onHidden(if (on) hidden + s.key else hidden - s.key) }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(6.dp))
                Text(s.name, fontSize = 12.sp, color = ink, maxLines = 1, textDecoration = if (on) null else TextDecoration.LineThrough)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

private fun series(sd: Side, buckets: List<Bucket>, hidden: Set<String>) = sd.byCategory.map { c ->
    Series(Color(c.color), buckets.map { if (c.key in hidden) 0.0 else it.byCategory[c.key] ?: 0.0 })
}

@Composable
private fun ByTime(r: Report, sd: Side, word: String, color: Color) {
    var sel by remember(r.from, r.to) { mutableStateOf<Int?>(null) }
    val d = r.display
    val grain = if (r.daily) Grain.Day else Grain.Month
    val avg = sd.buckets.take(r.elapsedBuckets).sumOf { it.total } / r.elapsedBuckets
    Card {
        SectionTitle("$word By ${grain.label}", "Dashed line: average ${Money.format(avg, d)} per ${grain.label.lowercase()}")
        BarChart(sd.buckets.map { it.label }, listOf(Series(color, sd.buckets.map { it.total })), sel, { sel = it }, { Money.compact(it, d) }, average = avg)
        sel?.let { sd.buckets.getOrNull(it) }?.let { b ->
            Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp), color = Surface2, contentColor = OnCard) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title(b, grain), color = Muted, fontSize = 13.sp)
                    Text(Money.format(b.total, d), fontWeight = FontWeight.Bold)
                    if (avg > 0) {
                        val diff = (b.total - avg) / avg * 100
                        Text("${if (diff >= 0) "+" else ""}${"%.0f".format(diff)}% vs average", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ByCategory(r: Report, sd: Side, word: String, filtered: Boolean, onOnly: (String) -> Unit, onExclude: (String) -> Unit, onClear: () -> Unit) {
    var picked by remember(r.from, r.to) { mutableStateOf<String?>(null) }
    // A category that a filter has taken off the chart is no longer picked, or everything would stay dimmed.
    val sel = picked?.takeIf { k -> sd.byCategory.any { it.key == k } }
    var showAll by remember(word) { mutableStateOf(false) }
    val d = r.display
    val total = sd.byCategory.sumOf { it.amount }
    Card {
        SectionTitle("$word By Category", if (sd.byCategory.size > 1) "Tap a slice or a row to filter by it or exclude it" else null)
        if (sd.byCategory.isEmpty()) { Text("Nothing in this period.", color = Muted); return@Card }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Donut(sd.byCategory, sel, { picked = it }, center = {
                val s = sd.byCategory.firstOrNull { it.key == sel }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 120.dp)) {
                    Text(s?.name ?: "Total", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AutoText(Money.compact(animatedAmount(s?.amount ?: total), d), Color.White, 22)
                    if (s != null && total > 0) Text("%.1f%%".format(s.amount / total * 100), color = Color(s.color), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            })
        }
        Spacer(Modifier.height(12.dp))
        // The picked one is always listed, as its buttons are there.
        val shown = if (showAll) sd.byCategory else sd.byCategory.filterIndexed { i, s -> i < 6 || s.key == sel }
        shown.forEach { s ->
            val selected = s.key == sel
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Surface2 else Color.Transparent)
                    .clickable { picked = if (selected) null else s.key }.padding(horizontal = 6.dp, vertical = 8.dp),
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
            AnimatedVisibility(selected && sd.byCategory.size > 1) {
                Row(Modifier.padding(start = 36.dp)) {
                    TextButton(onClick = { onOnly(s.key) }) { Text("Show Only This") }
                    TextButton(onClick = { onExclude(s.key) }) { Text("Exclude") }
                }
            }
        }
        if (sd.byCategory.size > 6) TextButton(onClick = { showAll = !showAll }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (showAll) "Show Less" else "Show All ${sd.byCategory.size}")
        }
        if (filtered) OutlinedButton(onClick = onClear, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Back To All Categories") }
    }
}

@Composable
private fun ByTimeAndCategory(r: Report, sd: Side, word: String, hidden: Set<String>, onHidden: (Set<String>) -> Unit) {
    var sel by remember(r.from, r.to) { mutableStateOf<Int?>(null) }
    val d = r.display
    val grain = if (r.daily) Grain.Day else Grain.Month
    Card {
        SectionTitle("$word By ${grain.label} And Category")
        if (sd.byCategory.isEmpty()) { Text("Nothing in this period.", color = Muted); return@Card }
        // Biggest category at the bottom, where bars are easiest to compare.
        val lines = remember(sd, hidden) { series(sd, sd.buckets, hidden) }
        BarChart(sd.buckets.map { it.label }, lines, sel, { sel = it }, { Money.compact(it, d) }, height = 210.dp)
        sel?.let { sd.buckets.getOrNull(it) }?.let { BucketDetail(it, grain, sd, hidden, d) }
        Captions(sd, hidden, onHidden)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeSeries(r: Report, sd: Side, word: String, hidden: Set<String>, onHidden: (Set<String>) -> Unit) {
    // Until a step is chosen, one that suits the length of the period.
    var chosen by rememberSaveable { mutableStateOf<Grain?>(null) }
    // One point is not a series: a single month has no "by month".
    fun usable(g: Grain) = g == Grain.Day || (sd.series[g]?.size ?: 0) > 1
    val grain = (chosen ?: r.defaultGrain).takeIf(::usable) ?: Grain.Day
    var sel by remember(r.from, r.to, grain) { mutableStateOf<Int?>(null) }
    val d = r.display
    val points = sd.series[grain].orEmpty()
    Card {
        SectionTitle("$word Over Time By Category", if (sd.byCategory.isEmpty()) null else "Tap or drag along the chart for the amounts")
        if (sd.byCategory.isEmpty()) { Text("Nothing in this period.", color = Muted); return@Card }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Grain.entries.forEachIndexed { i, g ->
                SegmentedButton(selected = grain == g, enabled = usable(g), onClick = { chosen = g }, shape = SegmentedButtonDefaults.itemShape(i, Grain.entries.size),
                    colors = SegmentedButtonDefaults.colors(activeContainerColor = Accent.copy(alpha = 0.25f))) { Text(g.label) }
            }
        }
        val lines = remember(sd, grain, hidden) { series(sd, points, hidden) }
        LineChart(points.map { it.label }, lines, Triple(r.from, r.to, grain), sel, { sel = it }, { Money.compact(it, d) })
        sel?.let { points.getOrNull(it) }?.let { BucketDetail(it, grain, sd, hidden, d) }
        Captions(sd, hidden, onHidden)
    }
}
