package com.monelog.app.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.data.Recurrence
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.Money
import com.monelog.app.ui.location.placeText
import com.monelog.app.ui.location.precisionText
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(services: Services, id: String, onBack: () -> Unit, onEdit: () -> Unit) {
    val tx by services.repo.transaction(id).collectAsStateWithLifecycle(null)
    val place by remember(id) { services.repo.location(com.monelog.app.data.Recurrence.savedId(id)) }.collectAsStateWithLifecycle(null)
    val cats by services.repo.categories.collectAsStateWithLifecycle(emptyList())
    val main by services.prefs.mainCurrency.collectAsStateWithLifecycle()
    val shown by services.prefs.shownCurrencies.collectAsStateWithLifecycle()
    val fxv by services.fx.version.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    // Deleting can both remove the row and end the series: leave the screen only once.
    var left by remember { mutableStateOf(false) }
    val leave = { if (!left) { left = true; onBack() } }
    val rule by remember(tx?.baseId) { tx?.baseId?.let { services.repo.rule(it) } ?: kotlinx.coroutines.flow.flowOf(null) }.collectAsStateWithLifecycle(null)
    val t = tx
    var seen by remember { mutableStateOf(false) }
    if (t != null && !t.deleted) seen = true
    if (t == null || t.deleted) {
        // Gone (deleted here, or its series was ended or changed): go back to the feed.
        LaunchedEffect(t?.deleted, seen) { if (t?.deleted == true || seen) leave() }
        Box(Modifier.fillMaxSize().background(Bg))
        return
    }
    val cat = cats.firstOrNull { it.id == t.categoryId }
    val isIncome = cat?.isIncome ?: false
    val dt = Instant.ofEpochMilli(t.from).atZone(ZoneId.systemDefault())
    val date = dt.toLocalDate()
    LaunchedEffect(date) { services.fx.prefetch(listOf(date)) }
    val sign = if (isIncome) 1.0 else -1.0
    @Suppress("UNUSED_EXPRESSION") fxv

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = Color(0xFFF2F2F7),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(dt.format(DateTimeFormatter.ofPattern("d MMM", Locale.US)), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text(dt.format(DateTimeFormatter.ofPattern("EEEE", Locale.US)), color = Muted, fontSize = 15.sp)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        modifier = Modifier.background(Bg).background(Brush.verticalGradient(listOf(Color(0xFF2E2450), Bg), endY = 900f)),
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (cat != null) {
                Surface(shape = RoundedCornerShape(50), color = Surface1) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(CategoryIcons.get(cat.icon), null, tint = Color(cat.color))
                        Spacer(Modifier.width(8.dp)); Text(cat.name)
                    }
                }
            }
            Text(t.name, style = MaterialTheme.typography.headlineMedium)
            Surface(shape = RoundedCornerShape(22.dp), color = Surface1) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Total", color = Muted)
                        Text(Money.format(t.price, t.currency, signed = true, negative = !isIncome), fontSize = 26.sp, fontWeight = FontWeight.Bold,
                            color = if (isIncome) IncomeGreen else Color.White)
                    }
                }
            }
            // Conversions: at the record's day rate (today's for future days), and at today's rate.
            val today = LocalDate.now()
            val future = date.isAfter(today)
            val targets = (listOf(main) + shown).distinct().filter { it != t.currency }
            RateCard(
                if (future) "Future date, so today's rate is used" else "At the ${date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US))} rate",
                t.price, sign, t.currency, targets, date, services,
                note = if (!future && !services.fx.hasExact(date)) "Using the nearest day's rate until this day loads." else null,
            )
            if (!future && date != today) {
                RateCard("At today's rate", t.price, sign, t.currency, targets, today, services, note = null)
            }
            Row {
                Text("Date", color = Muted); Spacer(Modifier.weight(1f))
                Text(dt.format(DateTimeFormatter.ofPattern("dd MMMM yyyy HH:mm", Locale.US)))
            }
            place?.let { l ->
                Row {
                    Text("Location", color = Muted); Spacer(Modifier.width(24.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(placeText(l), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        Text(precisionText(l), color = Muted, fontSize = 12.sp)
                    }
                }
            }
            rule?.takeIf { !it.deleted }?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Repeat, null, tint = Muted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(Recurrence.describe(r), color = Muted)
                }
            }
            t.description?.let { Text(it, color = Color(0xFFDADAE6)) }
            if (t.importedFrom != null) Text("Imported", color = Muted, fontSize = 12.sp)
            IconButton(onClick = { confirmDelete = true }, modifier = Modifier.clip(RoundedCornerShape(12.dp))) {
                Icon(Icons.Filled.Delete, "Delete", tint = ExpenseRed, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth().navigationBarsPadding()) { Text("Close", fontSize = 17.sp) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this record?") },
            text = { Text("\"${t.name}\" will be removed from this phone and from the cloud copy.") },
            confirmButton = {
                if (t.baseId != null) Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { confirmDelete = false; scope.launch { services.repo.deleteOccurrence(t, following = false); leave() } }) { Text("Only this one", color = ExpenseRed) }
                    TextButton(onClick = { confirmDelete = false; scope.launch { services.repo.deleteOccurrence(t, following = true); leave() } }) { Text("This and following", color = ExpenseRed) }
                    TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                } else TextButton(onClick = { confirmDelete = false; scope.launch { services.repo.deleteTransaction(t.id) } }) { Text("Delete", color = ExpenseRed) }
            },
            dismissButton = { if (t.baseId == null) TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RateCard(
    title: String, price: Double, sign: Double, from: String, targets: List<String>,
    date: LocalDate, services: Services, note: String?,
) {
    Surface(shape = RoundedCornerShape(22.dp), color = Surface1, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Muted, fontSize = 13.sp)
            targets.forEach { c ->
                val v = services.fx.convert(price, from, c, date)
                val r = services.fx.rate(from, c, date)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v?.let { Money.format(it * sign, c, signed = true) } ?: "…", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    // Show the rate the readable way round: 1 USD = 150 JPY rather than 1 JPY = 0.0067 USD.
                    Text(r?.let { if (it >= 1) "1 $from = ${"%.4f".format(Locale.US, it)} $c" else "1 $c = ${"%.4f".format(Locale.US, 1 / it)} $from" } ?: "",
                        color = Muted, fontSize = 12.sp)
                }
            }
            note?.let { Text(it, color = Muted, fontSize = 11.sp) }
        }
    }
}
