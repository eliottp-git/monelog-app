package com.monelog.app.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.data.CategoryEntity
import com.monelog.app.search.*
import com.monelog.app.ui.DateRangeDialog
import com.monelog.app.ui.analytics.CategoryCheckRow
import com.monelog.app.location.placesLabel
import com.monelog.app.ui.location.PlaceFilterSheet
import com.monelog.app.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth

internal val RecordType.label
    get() = when (this) { RecordType.ALL -> "All"; RecordType.EXPENSE -> "Expenses"; RecordType.INCOME -> "Income" }

internal val TextField.label
    get() = when (this) { TextField.ANY -> "Any Text"; TextField.NAME -> "Name"; TextField.NOTE -> "Note"; TextField.CATEGORY -> "Category" }

internal val TextOp.label
    get() = when (this) {
        TextOp.CONTAINS -> "Contains"
        TextOp.NOT_CONTAINS -> "Doesn't Contain"
        TextOp.STARTS_WITH -> "Starts With"
        TextOp.ENDS_WITH -> "Ends With"
        TextOp.EQUALS -> "Is Exactly"
        TextOp.NOT_EQUALS -> "Is Not"
    }

private val chip = RoundedCornerShape(14.dp)

/** Every filter in one place. Changes apply at once; the button shows how many records are left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(vm: SearchViewModel, cats: List<CategoryEntity>, ui: SearchUi?, onDismiss: () -> Unit) {
    val q = vm.query
    var pickingCategories by remember { mutableStateOf(false) }
    var pickingPlaces by remember { mutableStateOf(false) }
    // Bumped by Reset, so the amount boxes start over with it.
    var resets by remember { mutableIntStateOf(0) }
    ModalBottomSheet(
        onDismissRequest = onDismiss, containerColor = Surface1, contentColor = Color(0xFFF2F2F7),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Filters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.clearFilters(); resets++ }, enabled = q.filterCount > 0) { Text("Reset") }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Section("Type") {
                Chips(RecordType.entries, { it.label }, { q.type == it }) { t -> vm.update { it.copy(type = t) } }
            }
            Section("Dates") { Dates(q, vm) }
            Section("Text Rules") { Rules(q, vm) }
            Section("Amount") { key(resets) { Amounts(q, vm, ui?.currencies.orEmpty()) } }
            Section("Category") {
                val on = q.categoryIds.isNotEmpty()
                FilterChip(selected = on, onClick = { pickingCategories = true }, shape = chip,
                    label = { Text(if (on) categoryLabel(q.categoryIds, cats) else "Any Category") },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) })
            }
            Section("Place") {
                val on = q.places.isNotEmpty()
                val places by vm.places.collectAsState()
                FilterChip(selected = on, onClick = { pickingPlaces = true }, shape = chip,
                    label = { Text(if (on) placesLabel(q.places, places) else "Anywhere") },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) })
                if (pickingPlaces) PlaceFilterSheet(places, q.places, onDismiss = { pickingPlaces = false }) { set -> vm.update { it.copy(places = set) } }
            }
            Section("Paid In") {
                val used by vm.usedCurrencies.collectAsState()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = q.currencies.isEmpty(), onClick = { vm.update { it.copy(currencies = emptySet()) } }, label = { Text("Any Currency") }, shape = chip)
                    (used + q.currencies).distinct().forEach { c ->
                        FilterChip(selected = c in q.currencies, shape = chip, label = { Text(c) },
                            onClick = { vm.update { it.copy(currencies = if (c in it.currencies) it.currencies - c else it.currencies + c) } })
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(q.includeUpcoming, role = Role.Switch) { on -> vm.update { it.copy(includeUpcoming = on) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Include Upcoming", fontWeight = FontWeight.SemiBold)
                    Text("Records after today, and repeats to come", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = q.includeUpcoming, onCheckedChange = null)
            }
        }
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(if (ui == null) "Show Records" else "Show ${countLabel(ui.result.count)}")
        }
    }
    if (pickingCategories) CategorySheet(cats, q.categoryIds, onDismiss = { pickingCategories = false }) { set -> vm.update { it.copy(categoryIds = set) } }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, color = Muted, fontSize = 13.sp)
    content()
}

@Composable
private fun <T> Chips(options: List<T>, label: (T) -> String, selected: (T) -> Boolean, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = selected(o), onClick = { onPick(o) }, label = { Text(label(o)) }, shape = chip) }
    }
}

@Composable
private fun Dates(q: TransactionQuery, vm: SearchViewModel) {
    var picking by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val month = YearMonth.now()
    fun set(from: LocalDate?, to: LocalDate?) = vm.update {
        // A range that reaches past today is a request to see what is coming.
        it.copy(from = from, to = to, includeUpcoming = it.includeUpcoming || (to != null && to > today && picking))
    }
    val presets = listOf(
        "Any Time" to (null to null),
        "This Month" to (month.atDay(1) to month.atEndOfMonth()),
        "Last Month" to (month.minusMonths(1).atDay(1) to month.minusMonths(1).atEndOfMonth()),
        "Last 30 Days" to (today.minusDays(29) to today),
        "This Year" to (today.withDayOfYear(1) to LocalDate.of(today.year, 12, 31)),
        "Last Year" to (LocalDate.of(today.year - 1, 1, 1) to LocalDate.of(today.year - 1, 12, 31)),
    )
    val preset = presets.firstOrNull { it.second == (q.from to q.to) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { p -> FilterChip(selected = p == preset, onClick = { set(p.second.first, p.second.second) }, label = { Text(p.first) }, shape = chip) }
        FilterChip(selected = preset == null, onClick = { picking = true }, shape = chip,
            label = { Text(if (preset == null) dateLabel(q.from, q.to) else "Custom") })
    }
    if (picking) DateRangeDialog(q.from, q.to, onDismiss = { picking = false }) { a, b -> set(a, b); picking = false }
}

@Composable
private fun Rules(q: TransactionQuery, vm: SearchViewModel) {
    fun change(i: Int, r: TextRule) = vm.update { it.copy(textRules = it.textRules.toMutableList().also { l -> l[i] = r }) }
    // A rule just added is ready to type in.
    var added by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(q.textRules.size) { if (added) { added = false; focus.requestFocus() } }
    q.textRules.forEachIndexed { i, r ->
        Surface(shape = RoundedCornerShape(16.dp), color = Surface2, contentColor = Color(0xFFF2F2F7)) {
            Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Choice(TextField.entries, r.field, { it.label }) { change(i, r.copy(field = it)) }
                        Choice(TextOp.entries, r.op, { it.label }) { change(i, r.copy(op = it)) }
                    }
                    IconButton(onClick = { vm.update { it.copy(textRules = it.textRules.filterIndexed { n, _ -> n != i }) } }) {
                        Icon(Icons.Filled.Close, "Remove rule", tint = Muted)
                    }
                }
                OutlinedTextField(r.value, { change(i, r.copy(value = it)) }, placeholder = { Text("Text to match") }, singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().then(if (i == q.textRules.lastIndex) Modifier.focusRequester(focus) else Modifier))
            }
        }
    }
    if (q.textRules.size > 1) Chips(MatchRules.entries, { if (it == MatchRules.ALL) "Match All Rules" else "Match Any Rule" }, { q.matchRules == it }) { m ->
        vm.update { it.copy(matchRules = m) }
    }
    AssistChip(onClick = { added = true; vm.update { it.copy(textRules = it.textRules + TextRule(TextField.NAME, TextOp.CONTAINS, "")) } }, shape = chip,
        label = { Text(if (q.textRules.isEmpty()) "Contains, Starts With, Is Exactly…" else "Add Another Rule") },
        leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) })
}

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(start = 6.dp)) {
            Text(label(selected), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { onPick(o); open = false }) }
        }
    }
}

@Composable
private fun Amounts(q: TransactionQuery, vm: SearchViewModel, currencies: List<String>) {
    fun text(a: Double?) = a?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty()
    var min by remember { mutableStateOf(text(q.minAmount)) }
    var max by remember { mutableStateOf(text(q.maxAmount)) }
    // Digits and one point; a comma is read as a point, as some keyboards only offer that.
    fun clean(s: String) = s.replace(',', '.').filter { it.isDigit() || it == '.' }.let { t ->
        val dot = t.indexOf('.'); if (dot < 0) t else t.take(dot + 1) + t.drop(dot + 1).replace(".", "")
    }
    val wrong = q.minAmount != null && q.maxAmount != null && q.minAmount > q.maxAmount
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val keys = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        OutlinedTextField(min, { s -> min = clean(s); vm.update { it.copy(minAmount = min.toDoubleOrNull()) } }, label = { Text("At Least") },
            singleLine = true, isError = wrong, keyboardOptions = keys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
        OutlinedTextField(max, { s -> max = clean(s); vm.update { it.copy(maxAmount = max.toDoubleOrNull()) } }, label = { Text("At Most") },
            singleLine = true, isError = wrong, keyboardOptions = keys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
    }
    if (wrong) Text("The first amount is above the second.", color = ExpenseRed, fontSize = 12.sp)
    Chips(listOf<String?>(null) + currencies, { it?.let { c -> "In $c" } ?: "As Entered" }, { q.amountCurrency == it }) { c ->
        vm.update { it.copy(amountCurrency = c) }
    }
    if (q.amountCurrency != null) Text("Other currencies are converted at each record's own day's rate.", color = Muted, fontSize = 12.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategorySheet(cats: List<CategoryEntity>, chosen: Set<String>, onDismiss: () -> Unit, onApply: (Set<String>) -> Unit) {
    var sel by remember { mutableStateOf(chosen) }
    ModalBottomSheet(onDismissRequest = { onApply(sel); onDismiss() }, containerColor = Surface1, contentColor = Color(0xFFF2F2F7)) {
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
                    CategoryCheckRow(c.name, c.icon, c.color, c.id in sel) { sel = if (c.id in sel) sel - c.id else sel + c.id }
                }
            }
        }
    }
}
