package com.monelog.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.Place
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import com.monelog.app.search.SearchRecord
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.data.CategoryEntity
import com.monelog.app.search.RecordType
import com.monelog.app.search.SortOrder
import com.monelog.app.search.TransactionQuery
import com.monelog.app.ui.Money
import com.monelog.app.ui.SearchField
import com.monelog.app.Services
import com.monelog.app.data.LocationEntity
import com.monelog.app.location.placesLabel
import com.monelog.app.ui.calendar.TransactionRow
import com.monelog.app.ui.location.LocationPicker
import com.monelog.app.ui.location.placeText
import kotlinx.coroutines.launch
import com.monelog.app.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val dayFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

internal val SortOrder.label
    get() = when (this) {
        SortOrder.NEWEST -> "Newest"
        SortOrder.OLDEST -> "Oldest"
        SortOrder.HIGHEST_AMOUNT -> "Highest Amount"
        SortOrder.LOWEST_AMOUNT -> "Lowest Amount"
    }

@Composable
fun SearchScreen(services: Services, vm: SearchViewModel, onBack: () -> Unit, onOpen: (id: String) -> Unit) {
    val q = vm.query
    val ui by vm.ui.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val started = q.keywords.isNotBlank() || q.filterCount > 0
    val list = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val selected = vm.selected
    var pickingPlace by remember { mutableStateOf(false) }
    /** Waiting for a yes; the location is null to remove the ones there are. */
    var confirming by remember { mutableStateOf<BatchChange?>(null) }
    BackHandler(selected != null && !pickingPlace) { vm.select(null) }
    // Records picked and since left out by another search are not changed unseen.
    LaunchedEffect(q) { if (vm.selected != null) vm.select(emptySet()) }

    // The keyboard opens with the screen, but not again when coming back from a record.
    val focus = remember { FocusRequester() }
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!focused) { focused = true; focus.requestFocus() } }

    // A changed search starts again at the top; coming back from a record keeps the place.
    var shownFor by remember { mutableStateOf(q) }
    LaunchedEffect(q) { if (q != shownFor) { shownFor = q; list.scrollToItem(0) } }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) focusManager.clearFocus() }

    Surface(color = Bg, contentColor = Color(0xFFF2F2F7)) {
        Box {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2E2450), Bg), endY = 700f)).statusBarsPadding(),
        ) {
            if (selected != null) SelectionBar(selected.size, vm.selectable(), onSelect = vm::select, onSet = { pickingPlace = true },
                onRemove = { confirming = BatchChange(vm.picked(), null) }, onClose = { vm.select(null) })
            else Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                SearchField(q.keywords, { t -> vm.update { it.copy(keywords = t) } }, "Search records",
                    Modifier.weight(1f).focusRequester(focus), hint = "Name, note, category or amount")
            }
            FilterBar(q, cats, vm, onFilters = { focusManager.clearFocus(); filtersOpen = true })
            val u = ui
            when {
                !started -> Hint("Type to search all your records, or tap Filters to narrow them by date, amount, category and more.")
                u == null -> Unit
                else -> LazyColumn(
                    state = list, modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = WindowInsets.navigationBars.add(WindowInsets(bottom = 88.dp)).asPaddingValues(),
                ) {
                    item(key = "summary") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Summary(u) }
                            if (selected == null && u.result.count > 0) TextButton(onClick = { focusManager.clearFocus(); vm.select(emptySet()) }) { Text("Select") }
                        }
                    }
                    if (u.result.hiddenUpcoming > 0) item(key = "upcoming") {
                        TextButton(onClick = { vm.update { it.copy(includeUpcoming = true) } }, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text("Show ${u.result.hiddenUpcoming} upcoming")
                        }
                    }
                    if (u.result.count == 0) item(key = "none") { Hint("No records match. Try fewer words or filters.") }
                    u.groups.forEach { g ->
                        if (g.title != null) item(key = "d${g.title}") { DayTitle(g.title) }
                        items(g.rows, key = { it.tx.id }) { row ->
                            val id = row.tx.id
                            when {
                                selected == null -> TransactionRow(row, showDate = g.title == null) { onOpen(id) }
                                id.startsWith("v:") -> Box(Modifier.alpha(0.4f)) { TransactionRow(row, showDate = g.title == null) { } }
                                else -> Row(Modifier.toggleable(id in selected, role = Role.Checkbox) { vm.toggle(id) }, verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(id in selected, onCheckedChange = null, modifier = Modifier.padding(start = 18.dp, end = 2.dp))
                                    TransactionRow(row, showDate = g.title == null) { vm.toggle(id) }
                                }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
        }
    }
    if (pickingPlace) LocationPicker(services, null, "Use for ${countLabel(vm.picked().size)}", onClose = { pickingPlace = false },
        onPick = { l -> pickingPlace = false; confirming = BatchChange(vm.picked(), l) })
    confirming?.let { c ->
        val had = c.records.count { it.location != null }
        val n = countLabel(if (c.location == null) had else c.records.size).lowercase()
        AlertDialog(
            onDismissRequest = { confirming = null }, containerColor = Surface1,
            title = { Text(if (c.location == null) "Remove the location of $n?" else "Set the location of $n?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.location != null) Text(placeText(c.location), fontWeight = FontWeight.SemiBold)
                    if (c.location != null && had > 0) Text(if (had == 1) "1 of them already has a location, which is replaced." else "$had of them already have a location, which is replaced.")
                    Text("Nothing else about the records changes.", color = Muted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = c.location != null || had > 0, onClick = {
                    confirming = null
                    scope.launch {
                        val undo = vm.setLocation(c.records.filter { c.location != null || it.location != null }.map { it.tx.id }, c.location)
                        vm.select(null)
                        val done = if (c.location == null) "Location removed from $n" else "Location set for $n"
                        if (snackbar.showSnackbar(done, "Undo", withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) undo()
                    }
                }) { Text(if (c.location == null) "Remove" else "Set") }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } },
        )
    }
    if (filtersOpen) FilterSheet(vm, cats, ui, onDismiss = { filtersOpen = false; vm.dropBlankRules() })
}

/** A location (null = none) to give to [records]. */
private class BatchChange(val records: List<SearchRecord>, val location: LocationEntity?)

/** Takes the place of the search field while records are being picked. */
@Composable
private fun SelectionBar(count: Int, all: Set<String>, onSelect: (Set<String>) -> Unit, onSet: () -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Stop selecting") }
            Text(if (count == 0) "Select Records" else "%,d Selected".format(Locale.US, count), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            val everything = count > 0 && count == all.size
            TextButton(onClick = { onSelect(if (everything) emptySet() else all) }, enabled = all.isNotEmpty()) { Text(if (everything) "Unselect All" else "Select All") }
        }
        Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSet, enabled = count > 0) { Icon(Icons.Filled.Place, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Set Location") }
            OutlinedButton(onClick = onRemove, enabled = count > 0) { Text("Remove Location") }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), color = Muted, textAlign = TextAlign.Center)

@Composable
private fun DayTitle(date: LocalDate) {
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
        Text(date.format(dayFmt), fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(6.dp))
        Text(
            when (date) {
                LocalDate.now() -> "Today"
                LocalDate.now().minusDays(1) -> "Yesterday"
                else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
            },
            color = Muted,
        )
    }
}

/** "12 Records", then income and expenses in the main currency with the others below. */
@Composable
private fun Summary(u: SearchUi) {
    val main = u.currencies.first()
    val t = u.result.totals.getValue(main)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(countLabel(u.result.count), fontWeight = FontWeight.Bold)
            if (t.expense > 0) Text(Money.format(-t.expense, main), color = ExpenseRed, fontWeight = FontWeight.SemiBold)
            if (t.income > 0) Text(Money.format(t.income, main, signed = true), color = IncomeGreen, fontWeight = FontWeight.SemiBold)
        }
        val others = u.currencies.drop(1)
        if (u.result.count > 0 && others.isNotEmpty()) Text(
            "Net " + others.joinToString("  ·  ") { c -> u.result.totals.getValue(c).let { Money.format(it.income - it.expense, c, signed = true) } },
            color = Muted, fontSize = 12.sp,
        )
        if (u.result.missingRates) Text("Some exchange rates are still loading; totals may be incomplete.", color = Muted, fontSize = 12.sp)
    }
}

internal fun countLabel(n: Int) = if (n == 1) "1 Record" else "%,d Records".format(Locale.US, n)

/** Filters and Sort, then one removable chip per filter that is on. */
@Composable
private fun FilterBar(q: TransactionQuery, cats: List<CategoryEntity>, vm: SearchViewModel, onFilters: () -> Unit) {
    var sorting by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(selected = q.filterCount > 0, onClick = onFilters, shape = shape,
            label = { Text(if (q.filterCount > 0) "Filters (${q.filterCount})" else "Filters") },
            leadingIcon = { Icon(Icons.Filled.Tune, null, Modifier.size(18.dp)) })
        Box {
            FilterChip(selected = false, onClick = { sorting = true }, shape = shape, label = { Text(q.sort.label) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, "Sort by", Modifier.size(18.dp)) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) })
            DropdownMenu(sorting, onDismissRequest = { sorting = false }) {
                SortOrder.entries.forEach { o ->
                    DropdownMenuItem(text = { Text(o.label) }, onClick = { vm.update { it.copy(sort = o) }; sorting = false },
                        trailingIcon = { if (o == q.sort) Icon(Icons.Filled.Check, "Selected", tint = Accent) })
                }
            }
        }
        @Composable
        fun active(text: String, remove: (TransactionQuery) -> TransactionQuery) = InputChip(
            selected = true, onClick = { vm.update(remove) }, shape = shape, label = { Text(text, maxLines = 1) },
            trailingIcon = { Icon(Icons.Filled.Close, "Remove filter", Modifier.size(16.dp)) },
        )
        if (q.type != RecordType.ALL) active(q.type.label) { it.copy(type = RecordType.ALL) }
        if (q.from != null || q.to != null) active(dateLabel(q.from, q.to)) { it.copy(from = null, to = null) }
        if (q.minAmount != null || q.maxAmount != null) active(amountLabel(q)) { it.copy(minAmount = null, maxAmount = null) }
        q.textRules.filterNot { it.isBlank }.forEach { r ->
            active("${r.field.label} ${r.op.label.lowercase()} “${r.value.trim()}”") { it.copy(textRules = it.textRules - r) }
        }
        if (q.categoryIds.isNotEmpty()) active(categoryLabel(q.categoryIds, cats)) { it.copy(categoryIds = emptySet()) }
        if (q.currencies.isNotEmpty()) active("Paid in ${q.currencies.sorted().joinToString(", ")}") { it.copy(currencies = emptySet()) }
        if (q.places.isNotEmpty()) active(placesLabel(q.places, vm.places.collectAsStateWithLifecycle().value)) { it.copy(places = emptySet()) }
        if (q.includeUpcoming) active("Upcoming included") { it.copy(includeUpcoming = false) }
    }
}

internal fun categoryLabel(ids: Set<String>, cats: List<CategoryEntity>) =
    if (ids.size == 1) cats.firstOrNull { it.id in ids }?.name ?: "1 Category" else "${ids.size} Categories"

internal fun dateLabel(from: LocalDate?, to: LocalDate?) = when {
    from != null && from == to -> from.format(dayFmt)
    from != null && to != null -> "${from.format(dayFmt)} – ${to.format(dayFmt)}"
    from != null -> "From ${from.format(dayFmt)}"
    else -> "Until ${to?.format(dayFmt)}"
}

private fun amountLabel(q: TransactionQuery): String {
    fun f(a: Double) = q.amountCurrency?.let { Money.format(a, it) } ?: "%,.2f".format(Locale.US, a).removeSuffix(".00")
    return when {
        q.minAmount != null && q.minAmount == q.maxAmount -> f(q.minAmount)
        q.minAmount != null && q.maxAmount != null -> "${f(q.minAmount)} – ${f(q.maxAmount)}"
        q.minAmount != null -> "At least ${f(q.minAmount)}"
        else -> "At most ${f(q.maxAmount!!)}"
    }
}
