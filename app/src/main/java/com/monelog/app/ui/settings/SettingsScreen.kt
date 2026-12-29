package com.monelog.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.importer.Csv
import com.monelog.app.sync.SupabaseException
import com.monelog.app.ui.Money
import com.monelog.app.ui.edit.CurrencyPicker
import com.monelog.app.ui.location.LocationAnswer
import com.monelog.app.ui.location.LocationExplanation
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(services: Services, onBack: () -> Unit, onCategories: () -> Unit, onAssistant: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val main by services.prefs.mainCurrency.collectAsStateWithLifecycle()
    val shown by services.prefs.shownCurrencies.collectAsStateWithLifecycle()
    val used by services.repo.usedCurrencies.collectAsStateWithLifecycle(emptyList())
    val status by services.prefs.syncStatus.collectAsStateWithLifecycle()
    val pending by services.repo.pendingCount.collectAsStateWithLifecycle(0)
    val rateDays by services.db.fx().observeDates().collectAsStateWithLifecycle(emptyList())
    var signedIn by remember { mutableStateOf(services.api.isSignedIn) }
    var message by remember { mutableStateOf<String?>(null) }

    val pickCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = try {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
                val rows = Csv.parse(text)
                if (rows.isEmpty()) "No transactions found in that file." else {
                    val r = services.importer.importRows(rows, "csv")
                    services.scheduler.requestSync(0); services.prefetchAllRates()
                    services.scope.launch { services.repo.nameLocations() }
                    "Added ${r.transactions} records, ${r.categories} categories and ${r.locations} locations. ${r.skipped} rows were already in the app." +
                        if (r.withoutPosition > 0) " ${r.withoutPosition} rows name a place without a latitude and longitude, so they have no location yet." else ""
                }
            } catch (e: Exception) { "Import failed: ${e.message}" }
        }
    }

    // The last saved file, offered with an Open button.
    var savedFile by remember { mutableStateOf<android.net.Uri?>(null) }
    var savedNote by remember { mutableStateOf<String?>(null) }
    fun writeTo(uri: android.net.Uri?, text: () -> String, done: String) {
        if (uri == null) return
        scope.launch {
            savedFile = null
            message = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(text()) }
                }
                savedFile = uri
                savedNote = done
                done
            } catch (e: Exception) { "Couldn't save the file: ${e.message}" }
        }
    }
    fun openSaved(uri: android.net.Uri) {
        // Spreadsheet apps take text/csv; fall back to any text viewer when none is installed.
        fun viewAs(type: String) = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val view = listOf("text/csv", "text/comma-separated-values", "text/plain").map { viewAs(it) }
            .firstOrNull { context.packageManager.queryIntentActivities(it, 0).isNotEmpty() }
        if (view == null) {
            message = "No app on this phone opens CSV files. Install a spreadsheet app, such as Google Sheets, or open the file from your Files app."
            return
        }
        try {
            context.startActivity(android.content.Intent.createChooser(view, "Open with"))
        } catch (e: Exception) { message = "Couldn't open the file: ${e.message}" }
    }
    val saveTemplate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        writeTo(uri, { Csv.template() }, "Template saved. Fill it in, then use Import CSV.")
    }
    var exportText by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var pickingExport by remember { mutableStateOf(false) }
    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val e = exportText
        if (e != null) writeTo(uri, { e.first }, "Exported ${e.second} records.")
        exportText = null
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text("Profile & settings", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("General") {
                ListItem(
                    headlineContent = { Text("Categories") },
                    leadingContent = { Icon(Icons.Filled.Category, null) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    modifier = Modifier.clickable(onClick = onCategories), colors = ListItemDefaults.colors(containerColor = Surface1),
                    tonalElevation = 0.dp, shadowElevation = 0.dp,
                )
                val assistantReady by services.assistantSettings.ready.collectAsStateWithLifecycle()
                ListItem(
                    headlineContent = { Text("AI assistant") },
                    supportingContent = { Text(if (assistantReady) services.assistantSettings.model else "Not set up", color = Muted) },
                    leadingContent = { Icon(Icons.Filled.AutoAwesome, null) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    modifier = Modifier.clickable(onClick = onAssistant), colors = ListItemDefaults.colors(containerColor = Surface1),
                    tonalElevation = 0.dp, shadowElevation = 0.dp,
                )
            }

            Section("Currency") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Main currency")
                        Text("Totals and balances use it", color = Muted, fontSize = 12.sp)
                    }
                    CurrencyPicker(main, services) { services.prefs.setMainCurrency(it) }
                }
                Text("Show under each record", modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Every currency, the ones records were entered in first.
                    val (mine, rest) = (Money.common + used + shown).distinct().partition { it in used }
                    (mine + rest).forEach { c ->
                        val on = c in shown
                        FilterChip(selected = on, onClick = {
                            services.prefs.setShownCurrencies(if (on) shown - c else shown + c)
                        }, label = { Text(c) })
                    }
                }
                Text(
                    "Each record is converted at its own day's rate (free daily rates from the fawazahmed0 currency API). ${rateDays.size} days cached.",
                    color = Muted, fontSize = 12.sp,
                )
                TextButton(onClick = { scope.launch { services.prefetchAllRates(); message = "Fetching any missing days in the background." } }) {
                    Text("Fetch missing rates")
                }
            }

            LocationSection(services) { message = it }

            Section("Cloud sync (Supabase)") {
                // Sync status, moved here from the main screen.
                val (icon, tint, label) = when {
                    !signedIn -> Triple(Icons.Filled.CloudOff, Muted, "Not syncing")
                    pending > 0 -> Triple(Icons.Filled.CloudUpload, Color(0xFFFFB224), "$pending ${if (pending == 1) "change" else "changes"} waiting to upload")
                    else -> Triple(Icons.Filled.CloudDone, IncomeGreen, "Everything is backed up")
                }
                Surface(shape = RoundedCornerShape(14.dp), color = tint.copy(alpha = 0.12f)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = tint)
                        Spacer(Modifier.width(10.dp))
                        Text(label, color = tint, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (signedIn) {
                    Text("Signed in as ${services.prefs.userEmail ?: "your account"}")
                    Text(status, color = Muted, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { services.scheduler.requestSync(0); message = "Sync started." }) { Text("Sync now") }
                        OutlinedButton(onClick = { services.api.signOut(); signedIn = false }) { Text("Sign out") }
                    }
                } else {
                    SignInForm(services) { signedIn = true; services.scheduler.requestSync(0) }
                }
            }

            Section("Data") {
                Text("Import records from a CSV file. Records you already have are skipped. Start from the template to see the columns.", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickCsv.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values", "application/octet-stream")) }) {
                        Text("Import CSV")
                    }
                    TextButton(onClick = { saveTemplate.launch("monelog-template.csv") }) { Text("Get template") }
                }
                Spacer(Modifier.height(4.dp))
                Text("Export all your records, or the ones between two dates, to a CSV file you can open in a spreadsheet or import again. Saved locations are included, with their exact position.", color = Muted, fontSize = 13.sp)
                OutlinedButton(onClick = { pickingExport = true }) { Text("Export CSV") }
            }
            message?.let { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m, color = Accent, modifier = Modifier.weight(1f))
                    savedFile?.takeIf { m == savedNote }?.let { u -> Button(onClick = { openSaved(u) }) { Text("Open") } }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
    if (pickingExport) {
        ExportDialog(onDismiss = { pickingExport = false }) { from, to ->
            pickingExport = false
            scope.launch {
                exportText = services.repo.exportCsv(from, to)
                val suffix = if (from == null) "all" else "$from-to-$to"
                saveExport.launch("monelog-export-$suffix.csv")
            }
        }
    }
}

/** Turning locations on and off, and deleting them. */
@Composable
private fun LocationSection(services: Services, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val on by services.prefs.locationsOn.collectAsStateWithLifecycle()
    val saved by services.repo.locations.collectAsStateWithLifecycle(emptyMap())
    val missing by services.prefs.locationTableMissing.collectAsStateWithLifecycle()
    var explaining by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Section("Location") {
        Row(Modifier.toggleable(on == true, role = androidx.compose.ui.semantics.Role.Switch) { if (it) explaining = true else { services.capture.stop(); services.prefs.setLocationsOn(false) } },
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Add a location to new records")
                Text("Only while the app is open. Records dated another day are left out.", color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = on == true, onCheckedChange = null)
        }
        if (blocked && on != true) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Android didn't allow it. You can change that in the app's permissions.", Modifier.weight(1f), color = ExpenseRed, fontSize = 13.sp)
            TextButton(onClick = {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
            }) { Text("Open") }
        }
        Text("For past records, open Search, tap Select, pick the records and set where they were made.", color = Muted, fontSize = 13.sp)
        if (missing && saved.isNotEmpty() && services.api.isSignedIn) Text(
            "Locations are only on this phone: your Supabase project has no table for them yet. Run migrations/003_locations.sql in its SQL Editor, then sync. Everything else is backed up as usual.",
            color = Color(0xFFFFB224), fontSize = 13.sp,
        )
        if (saved.isNotEmpty()) TextButton(onClick = { deleting = true }) { Text("Delete All Saved Locations (${saved.size})", color = ExpenseRed) }
    }
    if (explaining) LocationExplanation(services) { answer -> explaining = false; blocked = answer == LocationAnswer.REFUSED_BY_ANDROID }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false }, title = { Text("Delete all saved locations?") },
        text = { Text("The records stay. Their locations are erased from this phone now, and from the cloud copy at the next sync. This can't be undone.") },
        confirmButton = {
            TextButton(onClick = { deleting = false; scope.launch { val n = services.repo.deleteAllLocations(); onMessage(if (n == 1) "Deleted 1 location." else "Deleted $n locations.") } }) { Text("Delete All", color = ExpenseRed) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}

/** Choose what to export: everything, or a date range. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportDialog(onDismiss: () -> Unit, onExport: (java.time.LocalDate?, java.time.LocalDate?) -> Unit) {
    val st = rememberDateRangePickerState()
    fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = st.selectedStartDateMillis != null, onClick = {
                val a = day(st.selectedStartDateMillis!!)
                val b = st.selectedEndDateMillis?.let { day(it) } ?: a
                onExport(a, b)
            }) { Text("Export range") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { onExport(null, null) }) { Text("Export all") }
            }
        },
    ) {
        DateRangePicker(st, Modifier.weight(1f), title = {
            Text("Pick the dates to export, or export everything", Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp))
        })
    }
}

@Composable
private fun SignInForm(services: Services, onSignedIn: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(services.prefs.supabaseUrl) }
    var key by remember { mutableStateOf(services.prefs.supabaseKey) }
    var email by remember { mutableStateOf(services.prefs.userEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    Text("Your records stay on this phone and work offline. Sign in to back them up and sync.", color = Muted, fontSize = 13.sp)
    OutlinedTextField(url, { url = it }, label = { Text("Project URL") }, placeholder = { Text("https://xxxx.supabase.co") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(key, { key = it }, label = { Text("Publishable (anon) key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    fun go(signUp: Boolean) {
        services.prefs.supabaseUrl = url; services.prefs.supabaseKey = key
        busy = true; info = null
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) {
                    if (signUp) services.api.signUp(email.trim(), password) else { services.api.signIn(email.trim(), password); true }
                }
                if (ok) onSignedIn() else info = "Check your inbox to confirm the account, then sign in."
            } catch (e: SupabaseException) {
                info = e.message
            } catch (e: Exception) {
                info = "Couldn't reach Supabase: ${e.message}"
            } finally { busy = false }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { go(false) }, enabled = !busy && url.isNotBlank() && key.isNotBlank() && email.isNotBlank() && password.length >= 6) { Text("Sign in") }
        OutlinedButton(onClick = { go(true) }, enabled = !busy && url.isNotBlank() && key.isNotBlank() && email.isNotBlank() && password.length >= 6) { Text("Create account") }
    }
    info?.let { Text(it, color = ExpenseRed, fontSize = 13.sp) }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = Surface1, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
