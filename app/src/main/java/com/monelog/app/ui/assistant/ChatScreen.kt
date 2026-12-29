package com.monelog.app.ui.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.assistant.Step
import com.monelog.app.assistant.Turn
import com.monelog.app.search.TransactionQuery
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.delay
import java.util.Locale

private val examples = listOf(
    "How much did I spend this month?",
    "Where did my money go last month?",
    "How did my spending change over the last 12 months?",
    "List my biggest expenses this year",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    services: Services, onBack: () -> Unit, onSetup: () -> Unit,
    onOpen: (id: String) -> Unit, onAnalytics: (TransactionQuery) -> Unit,
) {
    val assistant = services.assistant
    val turns by assistant.turns.collectAsStateWithLifecycle()
    val ready by services.assistantSettings.ready.collectAsStateWithLifecycle()
    val running = turns.lastOrNull()?.isRunning == true
    var text by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()

    // A new question or answer comes into view, but coming back from a record keeps the place.
    val now = "${turns.size} $running"
    var seen by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(now) {
        if (now == seen) return@LaunchedEffect
        seen = now
        if (turns.isEmpty()) return@LaunchedEffect
        list.animateScrollToItem(turns.lastIndex)
        // Lists and charts take a moment to get their full height.
        delay(300)
        if (!list.isScrollInProgress) list.animateScrollToItem(turns.lastIndex)
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text("Ask AI", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (turns.isNotEmpty()) IconButton(onClick = { assistant.clear() }) { Icon(Icons.Filled.DeleteSweep, "Clear chat") }
                    IconButton(onClick = onSetup) { Icon(Icons.Filled.Settings, "AI settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
        bottomBar = {
            if (ready) InputBar(text, { text = it }, running, onSend = { assistant.ask(text); text = "" }, onStop = { assistant.stop() })
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize(), state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (turns.isEmpty()) item {
                if (ready) Welcome(services.assistantSettings.model) { assistant.ask(it) } else NotSetUp(onSetup)
            }
            itemsIndexed(turns) { i, t ->
                TurnView(services, t, onOpen, onAnalytics, onRetry = if (i == turns.lastIndex && ready) ({ assistant.retry() }) else null)
            }
        }
    }
}

@Composable
private fun NotSetUp(onSetup: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(40.dp), tint = Purple)
        Text("Ask questions about your records", style = MaterialTheme.typography.titleLarge)
        Text(
            "Connect an AI provider with your own API key, then ask things like “How much did I spend on food last month?”",
            color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Button(onClick = onSetup) { Text("Set up") }
    }
}

@Composable
private fun Welcome(model: String, onAsk: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("What would you like to know?", style = MaterialTheme.typography.titleLarge)
        Text("Your question and the records needed to answer it are sent to $model. It can read records but not change them.", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        examples.forEach { q ->
            Surface(onClick = { onAsk(q) }, shape = RoundedCornerShape(16.dp), color = Surface1, contentColor = Color.White, modifier = Modifier.fillMaxWidth()) {
                Text(q, Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
            }
        }
    }
}

@Composable
private fun TurnView(services: Services, t: Turn, onOpen: (String) -> Unit, onAnalytics: (TransactionQuery) -> Unit, onRetry: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp), color = Color(0xFF1E3A5F),
            modifier = Modifier.align(Alignment.End).padding(start = 48.dp),
        ) { Text(t.question, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
        when {
            t.answer != null -> SelectionContainer { Text(remember(t.answer) { formatAnswer(t.answer) }, lineHeight = 23.sp) }
            t.error != null -> {
                Text(t.error, color = if (t.error == "Stopped") Muted else ExpenseRed)
                if (onRetry != null) OutlinedButton(onClick = onRetry) { Text("Try again", color = Color.White) }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), color = Purple, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(t.steps.lastOrNull()?.let { "Reading the result: ${it.title.lowercase()}" } ?: "Thinking", color = Muted)
            }
        }
        if (t.answer != null) AnswerCards(services, t.cards, onOpen, onAnalytics)
        if (t.steps.isNotEmpty() && !t.isRunning) Steps(t)
    }
}

/** Which tools were used, with what the model asked for and exactly what it was sent. */
@Composable
private fun Steps(t: Turn) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(14.dp), color = Surface1, contentColor = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Based on: " + t.steps.map { it.title.lowercase() }.distinct().joinToString(", "), Modifier.weight(1f), color = Muted, fontSize = 13.sp)
                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide details" else "Show details", tint = Muted)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    t.steps.forEachIndexed { i, s -> StepView(i + 1, s) }
                    val sent = "${t.requests} ${if (t.requests == 1) "request" else "requests"}"
                    Text(if (t.tokens > 0) "$sent, %,d tokens".format(Locale.US, t.tokens) else sent, color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun StepView(n: Int, s: Step) {
    var all by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$n. ${s.tool}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("Asked for", color = Muted, fontSize = 11.sp)
        Text(s.inputs, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
        Text("Sent back", color = Muted, fontSize = 11.sp)
        Text(if (all) s.result else s.result.take(300) + if (s.result.length > 300) "…" else "", fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
        if (s.result.length > 300) Text(
            if (all) "Show less" else "Show all", color = Accent, fontSize = 13.sp,
            modifier = Modifier.clickable { all = !all }.padding(vertical = 6.dp),
        )
    }
}

@Composable
private fun InputBar(text: String, onText: (String) -> Unit, running: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        TextField(
            text, onText, Modifier.weight(1f).semantics { contentDescription = "Your question" },
            placeholder = { Text("Ask about your records", color = Muted) }, maxLines = 5, shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Surface1, unfocusedContainerColor = Surface1,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        Spacer(Modifier.width(8.dp))
        if (running) FilledIconButton(onClick = onStop, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.Stop, "Stop") }
        else FilledIconButton(onClick = onSend, enabled = text.isNotBlank(), modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
    }
}
