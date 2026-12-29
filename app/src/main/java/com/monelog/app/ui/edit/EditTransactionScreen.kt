package com.monelog.app.ui.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.Recurrence
import com.monelog.app.data.RepeatSettings
import com.monelog.app.data.TransactionEntity
import com.monelog.app.ui.Calc
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.Money
import com.monelog.app.ui.SearchField
import com.monelog.app.ui.location.LocationField
import com.monelog.app.ui.location.LocationFormState
import com.monelog.app.ui.location.LocationPicker
import com.monelog.app.ui.location.rememberLocationPermission
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val dateFmt = DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale.US)
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionScreen(
    services: Services,
    id: String?,
    startIncome: Boolean,
    presetCategoryId: String?,
    onDone: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val scope = rememberCoroutineScope()
    val categories by services.repo.categories.collectAsStateWithLifecycle(emptyList())
    val main by services.prefs.mainCurrency.collectAsStateWithLifecycle()

    var existing by remember { mutableStateOf<TransactionEntity?>(null) }
    var loaded by remember { mutableStateOf(id == null) }
    var isIncome by remember { mutableStateOf(startIncome) }
    var categoryId by remember { mutableStateOf(presetCategoryId) }
    var amount by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(services.prefs.lastUsedCurrency ?: main) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var time by remember { mutableStateOf(LocalTime.now().withSecond(0).withNano(0)) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showCatSheet by remember { mutableStateOf(id == null && presetCategoryId == null) }
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    // Repeat: null = does not repeat.
    var repeatType by remember { mutableStateOf<String?>(null) }
    var repeatEvery by remember { mutableStateOf("1") }
    var endsType by remember { mutableStateOf("NEVER") }
    var endsCount by remember { mutableStateOf("12") }
    var endsDate by remember { mutableStateOf<LocalDate?>(null) }
    var ruleSettings by remember { mutableStateOf<RepeatSettings?>(null) }
    var showEndDate by remember { mutableStateOf(false) }
    var askScope by remember { mutableStateOf<TransactionEntity?>(null) }

    val place = remember { LocationFormState(services) }
    var pickingPlace by remember { mutableStateOf(false) }
    place.hereAndNow = id == null && repeatType == null && date == LocalDate.now()
    // An occurrence that has no row of its own, or a new series, has nothing to keep a location with.
    val canHavePlace = if (id == null) repeatType == null else !id.startsWith("v:")
    val findPlace = { scope.launch { place.find() } }
    val askPermission = rememberLocationPermission { granted -> if (granted) findPlace() else services.prefs.setLocationsOn(false) }
    LaunchedEffect(Unit) {
        // "Only this time" ends with the app, so a new record may have to ask again.
        if (id == null && services.prefs.locationsOn.value == true) { if (services.position.allowed) findPlace() else askPermission() }
    }
    DisposableEffect(Unit) { onDispose { place.close() } }

    LaunchedEffect(id) {
        if (id != null) {
            place.load(id)
            services.repo.loadTransaction(id)?.let { t ->
                t.baseId?.let { services.repo.getRule(it) }?.takeIf { !it.deleted }?.let { r ->
                    repeatType = r.repeatType; repeatEvery = r.repeatEvery.toString(); endsType = r.endsType
                    if (r.endsType == "COUNT") endsCount = r.occurrences.toString()
                    endsDate = r.endDate?.let(LocalDate::parse)
                    ruleSettings = RepeatSettings(r.repeatType, r.repeatEvery, r.endsType, r.occurrences, endsDate)
                }
                existing = t
                categoryId = t.categoryId
                isIncome = t.categoryId?.let { services.db.categories().get(it)?.isIncome } ?: false
                amount = if (t.price % 1.0 == 0.0) t.price.toLong().toString() else t.price.toString()
                currency = t.currency
                val dt = Instant.ofEpochMilli(t.from).atZone(zone)
                date = dt.toLocalDate(); time = dt.toLocalTime().withSecond(0).withNano(0)
                name = t.name
                description = t.description.orEmpty()
            }
            loaded = true
        }
    }

    val amountFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // Once a category is picked on a new record, go straight to the amount.
    LaunchedEffect(categoryId, showCatSheet, loaded) {
        if (id == null && loaded && categoryId != null && !showCatSheet) runCatching { amountFocus.requestFocus() }
    }
    val category = categories.firstOrNull { it.id == categoryId }
    val choices = categories.filter { it.isIncome == isIncome }

    val submit: () -> Unit = {
        val price = Calc.eval(amount)
        when {
            saving -> Unit // already on its way: a second tap must not add a second record
            category == null -> error = "Choose a category"
            price == null || price < 0 -> error = "Enter an amount"
            repeatType != null && (repeatEvery.toIntOrNull() ?: 0) < 1 -> error = "Repeat every must be at least 1"
            repeatType != null && endsType == "COUNT" && (endsCount.toIntOrNull() ?: 0) < 1 -> error = "Enter how many times"
            repeatType != null && endsType == "DATE" && (endsDate == null || endsDate!!.isBefore(date)) -> error = "Pick an end date after the start"
            else -> scope.launch {
                saving = true
                services.fx.ensure(listOf(date))
                val from = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                val prev = existing
                // Rate on the record's day (today's for future days), kept with the record.
                val rate = services.fx.rate(currency, main, date) ?: 0.0
                val base = prev ?: TransactionEntity(id = UUID.randomUUID().toString(), name = "", price = 0.0, currency = currency, categoryId = null, from = from, completed = true)
                val edited = base.copy(
                    name = name.trim().ifEmpty { category.name },
                    description = description.trim().ifEmpty { null },
                    price = price, currency = currency, categoryId = category.id, from = from,
                    completed = true, color = category.color, categoryIconColor = category.color,
                    currencyRateWhenPaid = rate,
                )
                val settings = currentSettings(repeatType, repeatEvery, endsType, endsCount, endsDate)
                services.prefs.lastUsedCurrency = currency
                when {
                    prev?.baseId != null -> { askScope = edited; saving = false; return@launch }
                    settings != null -> services.repo.saveWithRepeat(edited, settings, existing = prev != null)
                    else -> services.repo.saveTransaction(edited)
                }
                if (canHavePlace) place.save(edited.id)
                onDone()
            }
        }
    }

    // The top create button stands in for the bottom one while that is scrolled out of view.
    val scroll = rememberScrollState()
    var submitMiddle by remember { mutableStateOf<Float?>(null) }
    val submitVisible by remember { derivedStateOf { submitMiddle?.let { it <= scroll.value + scroll.viewportSize } ?: true } }

    Scaffold(
        containerColor = Bg,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(if (id != null) "Edit" else if (isIncome) "New income" else "New expense", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        AnimatedVisibility(
                            visible = id == null && !submitVisible,
                            enter = fadeIn() + scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow), initialScale = 0.6f),
                            exit = fadeOut() + scaleOut(targetScale = 0.6f),
                        ) {
                            Button(
                                onClick = submit, modifier = Modifier.padding(end = 10.dp).height(40.dp),
                                contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                            ) {
                                Icon(Icons.Filled.Add, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Create", fontWeight = FontWeight.Bold)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
                )
                // The message under the form is out of view along with the bottom button.
                AnimatedVisibility(visible = error != null && !submitVisible) {
                    Text(error.orEmpty(), Modifier.padding(horizontal = 18.dp, vertical = 6.dp), color = ExpenseRed)
                }
            }
        },
    ) { pad ->
        if (!loaded) return@Scaffold
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(scroll).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Category
            OutlinedCard(
                onClick = { showCatSheet = true }, shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.outlinedCardColors(containerColor = Bg), modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (category != null) {
                        Icon(CategoryIcons.get(category.icon), null, tint = Color(category.color))
                        Spacer(Modifier.width(12.dp))
                        Text(category.name, fontSize = 17.sp)
                    } else Text("Choose a category", color = Muted, fontSize = 17.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Filled.ArrowDropDown, null)
                }
            }

            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Name") },
                placeholder = { Text(category?.name ?: "") }, singleLine = true,
                shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
            )
            // Amount, then the currency: main + shown currencies one tap away, the rest under "Other".
            OutlinedTextField(
                value = amount, onValueChange = { amount = it; error = null }, label = { Text("Amount") },
                singleLine = true, shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                suffix = { Text(currency, color = Muted) },
            )
            CurrencyChips(currency, services) { currency = it }

            // Date
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedCard(onClick = { showDate = true }, shape = RoundedCornerShape(20.dp), colors = CardDefaults.outlinedCardColors(containerColor = Bg), modifier = Modifier.weight(1f)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Date", color = Muted, fontSize = 12.sp)
                            Text(date.format(dateFmt))
                        }
                        Icon(Icons.Filled.CalendarMonth, null, tint = Muted)
                    }
                }
            }
            val today = LocalDate.now()
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Yesterday" to today.minusDays(1), "Today" to today, "Tomorrow" to today.plusDays(1)).forEachIndexed { i, (label, d) ->
                    SegmentedButton(
                        selected = date == d, onClick = { date = d },
                        shape = SegmentedButtonDefaults.itemShape(i, 3),
                    ) { Text(label) }
                }
            }
            OutlinedCard(onClick = { showTime = true }, shape = RoundedCornerShape(20.dp), colors = CardDefaults.outlinedCardColors(containerColor = Bg), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Time", color = Muted, fontSize = 12.sp)
                        Text(time.format(timeFmt))
                    }
                    Icon(Icons.Filled.Schedule, null, tint = Muted)
                }
            }
            if (canHavePlace) LocationField(place) { pickingPlace = true }
            RepeatSection(
                repeatType, { repeatType = it }, repeatEvery, { repeatEvery = it.filter(Char::isDigit).take(3) },
                endsType, { endsType = it }, endsCount, { endsCount = it.filter(Char::isDigit).take(4) },
                endsDate, { showEndDate = true },
            )
            OutlinedTextField(
                value = description, onValueChange = { description = it }, label = { Text("Note") },
                shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(), minLines = 2,
            )

            // Rate preview
            val preview = Calc.eval(amount)?.let { v ->
                (listOf(main) + services.prefs.shownCurrencies.value).distinct().filter { it != currency }
                    .mapNotNull { c -> services.fx.convert(v, currency, c, date)?.let { Money.format(it, c) } }
            }.orEmpty()
            if (preview.isNotEmpty()) Text(preview.joinToString("  ·  "), color = Muted, fontSize = 13.sp)

            error?.let { Text(it, color = ExpenseRed) }

            Button(
                onClick = submit,
                modifier = Modifier.fillMaxWidth().height(56.dp)
                    .onGloballyPositioned { submitMiddle = it.positionInParent().y + it.size.height / 2f },
                shape = RoundedCornerShape(20.dp),
            ) { Text(if (id == null) "Create" else "Save", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Cancel", fontSize = 17.sp, color = Color.White) }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (pickingPlace) LocationPicker(services, place.value, "Use This Location", onPick = { place.set(it); pickingPlace = false }, onClose = { pickingPlace = false })

    if (showCatSheet) {
        CategoryPickerSheet(
            title = if (isIncome) "Income category" else "Expense category",
            choices = choices, selectedId = categoryId, onDismiss = { showCatSheet = false },
        ) { categoryId = it.id; showCatSheet = false }
    }
    if (showDate) {
        val st = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(st) }
    }
    askScope?.let { edited ->
        val settings = currentSettings(repeatType, repeatEvery, endsType, endsCount, endsDate)
        // Changing how it repeats only makes sense for the rest of the series.
        val onlyAllowed = settings == ruleSettings
        AlertDialog(
            onDismissRequest = { askScope = null },
            title = { Text("Save recurring record") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (onlyAllowed) "Apply the change to this occurrence only, or to this one and the ones after it?"
                        else "The repeat settings changed, so this applies to this occurrence and the ones after it.")
                    Text("Past records are never changed, except the one you edited.", color = Muted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (onlyAllowed) TextButton(onClick = {
                        askScope = null
                        scope.launch { services.repo.saveOccurrence(edited); if (canHavePlace) place.save(edited.id); onDone() }
                    }) { Text("Only this one") }
                    TextButton(onClick = {
                        askScope = null
                        scope.launch { services.repo.saveFollowing(existing!!, edited, settings); if (canHavePlace) place.save(edited.id); onDone() }
                    }) { Text("This and following") }
                    TextButton(onClick = { askScope = null }) { Text("Cancel") }
                }
            },
        )
    }
    if (showEndDate) {
        val st = rememberDatePickerState(initialSelectedDateMillis = (endsDate ?: date.plusYears(1)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { showEndDate = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { endsDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    showEndDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showEndDate = false }) { Text("Cancel") } },
        ) { DatePicker(st) }
    }
    if (showTime) {
        val st = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            confirmButton = { TextButton(onClick = { time = LocalTime.of(st.hour, st.minute); showTime = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
            text = { TimePicker(st) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryPickerSheet(
    title: String, choices: List<CategoryEntity>, selectedId: String?,
    onDismiss: () -> Unit, onPick: (CategoryEntity) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(choices, query) { choices.filter { CategorySearch.matches(it.name, query) } }
    val grid = rememberLazyGridState()
    LaunchedEffect(query) { grid.scrollToItem(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Surface1) {
        Text(title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMedium)
        SearchField(query, { query = it }, "Search categories", Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 8.dp))
        // The full grid keeps its place while filtering, so the sheet does not jump at each letter.
        Box(Modifier.heightIn(max = 520.dp)) {
            LazyVerticalGrid(GridCells.Fixed(4), state = grid, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp), modifier = if (query.isBlank()) Modifier else Modifier.fillMaxHeight()) {
                items(matches, key = { it.id }) { c -> CategoryCell(c, selected = c.id == selectedId) { onPick(c) } }
            }
            if (matches.isEmpty() && query.isNotBlank()) {
                Text("No category matches \u201c${query.trim()}\u201d", Modifier.fillMaxWidth().padding(28.dp), color = Muted, textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun CategoryCell(c: CategoryEntity, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.padding(6.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) Surface2 else Color.Transparent)
            .then(Modifier.padding(vertical = 8.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = Color(c.color).copy(alpha = 0.16f), modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(CategoryIcons.get(c.icon), c.name, tint = Color(c.color), modifier = Modifier.size(28.dp)) }
        }
        Spacer(Modifier.height(4.dp))
        Text(c.name, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
fun CurrencyPicker(current: String, services: Services, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { open = true }, shape = RoundedCornerShape(18.dp), modifier = Modifier.height(56.dp)) {
            Text(current); Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            val main = services.prefs.mainCurrency.value
            (listOf(main) + services.prefs.shownCurrencies.value + Money.common).distinct().forEach { c ->
                DropdownMenuItem(text = { Text(c) }, onClick = { onPick(c); open = false })
            }
        }
    }
}

private fun currentSettings(type: String?, every: String, endsType: String, count: String, endDate: LocalDate?): RepeatSettings? =
    type?.let {
        RepeatSettings(
            it, every.toIntOrNull()?.coerceAtLeast(1) ?: 1, endsType,
            if (endsType == "COUNT") count.toIntOrNull() ?: 0 else 0,
            if (endsType == "DATE") endDate else null,
        )
    }

private val repeatChoices = listOf(
    null to "Does not repeat", "DAY" to "Every day", "WEEK" to "Every week",
    "MONTH" to "Every month", "LAST_DAY_OF_MONTH" to "Last day of the month",
)

@Composable
private fun RepeatSection(
    type: String?, onType: (String?) -> Unit,
    every: String, onEvery: (String) -> Unit,
    endsType: String, onEndsType: (String) -> Unit,
    count: String, onCount: (String) -> Unit,
    endDate: LocalDate?, onPickEndDate: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    OutlinedCard(shape = RoundedCornerShape(20.dp), colors = CardDefaults.outlinedCardColors(containerColor = Bg), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Repeat", color = Muted, fontSize = 12.sp)
                        Text(repeatChoices.first { it.first == type }.second)
                    }
                    Icon(Icons.Filled.Repeat, null, tint = Muted)
                }
                DropdownMenu(open, onDismissRequest = { open = false }) {
                    repeatChoices.forEach { (k, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onType(k); open = false }) }
                }
            }
            if (type != null) {
                val plural = every != "1"
                val unit = when (type) { "DAY" -> "day"; "WEEK" -> "week"; else -> "month" } + if (plural) "s" else ""
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Every", modifier = Modifier.width(56.dp))
                    OutlinedTextField(every, onEvery, singleLine = true, modifier = Modifier.width(80.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                    Text(unit)
                }
                Text("Ends", color = Muted, fontSize = 12.sp)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("NEVER" to "Never", "COUNT" to "After", "DATE" to "On date").forEachIndexed { i, (k, label) ->
                        SegmentedButton(selected = endsType == k, onClick = { onEndsType(k) }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
                    }
                }
                when (endsType) {
                    "COUNT" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(count, onCount, singleLine = true, modifier = Modifier.width(96.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Text("times in total")
                    }
                    "DATE" -> TextButton(onClick = onPickEndDate) { Text(endDate?.format(dateFmt) ?: "Pick the last date") }
                }
            }
        }
    }
}

@Composable
fun CurrencyChips(current: String, services: Services, onPick: (String) -> Unit) {
    val main by services.prefs.mainCurrency.collectAsStateWithLifecycle()
    val shown by services.prefs.shownCurrencies.collectAsStateWithLifecycle()
    val quick = (listOf(main) + shown).distinct().take(4)
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        quick.forEach { c ->
            FilterChip(
                selected = c == current, onClick = { onPick(c) },
                label = { Text(c, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontWeight = if (c == current) FontWeight.Bold else null) },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).height(44.dp),
            )
        }
        val other = current !in quick
        Box(Modifier.weight(1.25f)) {
            FilterChip(
                selected = other, onClick = { open = true },
                label = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (other) current else "More", maxLines = 1, softWrap = false, fontWeight = if (other) FontWeight.Bold else null)
                        Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp))
                    }
                },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(44.dp),
            )
            DropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                Money.common.filter { it !in quick }.forEach { c ->
                    DropdownMenuItem(text = { Text(c) }, onClick = { onPick(c); open = false })
                }
            }
        }
    }
}
