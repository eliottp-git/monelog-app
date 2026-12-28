package com.monelog.app.ui.calendar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.Money
import com.monelog.app.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val chipFmt = DateTimeFormatter.ofPattern("MMM ''yy", Locale.US)
private val fullDateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val dayFmt = DateTimeFormatter.ofPattern("MMM d", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    services: Services,
    vm: CalendarViewModel,
    onOpenSettings: () -> Unit,
    onOpenAnalytics: (YearMonth) -> Unit,
    /** A tap on a record's category icon. */
    onOpenCategory: (Row) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAssistant: () -> Unit,
    onAdd: (isIncome: Boolean, categoryId: String?) -> Unit,
    onOpen: (id: String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val months by vm.months.collectAsStateWithLifecycle()
    val selected by vm.month.collectAsStateWithLifecycle()
    val pending by services.repo.pendingCount.collectAsStateWithLifecycle(0)
    val importing by services.importStatus.collectAsStateWithLifecycle()
    var dialOpen by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf<List<CategoryEntity>>(emptyList()) }
    val listState = rememberLazyListState()
    // Kept here, not in the header: the header leaves composition when it scrolls off screen,
    // and a fresh chip row would start at the first month and visibly slide back on return.
    val chipState = rememberLazyListState()
    // The month the chip row was last placed for: only a change of month slides the row.
    val chipsPlacedFor = remember { mutableStateOf<YearMonth?>(null) }
    // Last measured height of the header, so a scroll to the top knows how far it has to go.
    // Starts from a typical height, as the feed can open scrolled past the header.
    val typicalHeader = with(androidx.compose.ui.platform.LocalDensity.current) { 300.dp.roundToPx() }
    var headerHeight by remember { mutableStateOf(typicalHeader) }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // null = everything, true = income only, false = expenses only. Tap the same card again to clear.
    var filter by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val days = remember(state, filter) {
        val f = filter ?: return@remember state.days
        state.days.mapNotNull { d ->
            val rows = d.rows.filter { it.isIncome == f }
            if (rows.isEmpty()) null else DayGroup(
                d.date, rows, rows.sumOf { it.mainAmount ?: 0.0 },
                d.conversions.map { c -> Conversion(c.currency, rows.sumOf { it.amountIn(c.currency) }) },
            )
        }
    }
    val signedIn = services.api.isSignedIn

    // Jump to today when showing the current month, else to the top.
    LaunchedEffect(state.month, state.loaded, state.days.size) {
        if (!state.loaded) return@LaunchedEffect
        val today = LocalDate.now()
        if (state.month == YearMonth.now()) {
            // Header of the first day from today on, else of the last day so far.
            var idx = 1
            var lastHeader = 0
            for (g in days) {
                if (!g.date.isBefore(today)) { lastHeader = idx; break }
                lastHeader = idx
                idx += 1 + g.rows.size
            }
            listState.scrollToItem(lastHeader)
        } else listState.scrollToItem(0)
    }

    Surface(color = Bg, contentColor = Color(0xFFF2F2F7)) { Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(320.dp).background(
                Brush.verticalGradient(listOf(Color(0xFF3B2A6B), Color(0xFF242046), Bg))
            )
        )
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    runCatching { services.sync.syncOnce() }
                    services.prefetchAllRates()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 120.dp),
        ) {
            item(key = "header") {
                Box(Modifier.onSizeChanged { headerHeight = it.height }) { Header(
                    state = state, months = months, selected = selected,
                    chipState = chipState, chipsPlacedFor = chipsPlacedFor,
                    onSelect = { vm.month.value = it }, onOpenSettings = onOpenSettings, onOpenAnalytics = { onOpenAnalytics(selected) }, onOpenSearch = onOpenSearch, onOpenAssistant = onOpenAssistant,
                    filter = filter, onFilter = { f -> filter = if (filter == f) null else f },
                ) }
            }
            if (importing != null) {
                item { Text(importing!!, Modifier.padding(16.dp), color = Muted) }
            }
            if (state.loaded && days.isEmpty()) {
                item {
                    Text(
                        "Nothing recorded for ${selected.month.getDisplayName(TextStyle.FULL, Locale.US)} yet.\nTap + to add an expense or income.",
                        Modifier.fillMaxWidth().padding(32.dp), color = Muted,
                    )
                }
            }
            days.forEach { day ->
                item(key = "d" + day.date) { DayHeader(day, state.mainCurrency) }
                items(day.rows, key = { it.tx.id }) { row ->
                    TransactionRow(row, onCategory = { onOpenCategory(row) }, onClick = { onOpen(row.tx.id) })
                }
            }
        }
        }

        // Back to the first day of the month
        val showUp by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
        AnimatedVisibility(
            showUp && !dialOpen, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
        ) {
            // The header, with its own search button, is off screen here.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallFloatingActionButton(onClick = onOpenSearch, containerColor = Surface2, contentColor = Color.White, shape = CircleShape) {
                    Icon(Icons.Filled.Search, "Search")
                }
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.smoothScrollToTop(headerHeight) } },
                    containerColor = Surface2, contentColor = Color.White, shape = CircleShape,
                ) { Icon(Icons.Filled.KeyboardArrowUp, "Back to the 1st of the month") }
            }
        }

        // Speed dial scrim
        AnimatedVisibility(dialOpen, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Color(0xCC0E0E14))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { dialOpen = false }
            )
        }
        Column(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(dialOpen, enter = fadeIn(), exit = fadeOut()) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Most used first; about six fit, scroll for the rest.
                    Column(
                        Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        quick.forEach { c ->
                            DialPill(c.name, CategoryIcons.get(c.icon), Color(c.color), small = true) {
                                dialOpen = false; onAdd(false, c.id)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    DialPill("Expense", Icons.AutoMirrored.Filled.TrendingDown, ExpenseRed) { dialOpen = false; onAdd(false, null) }
                    DialPill("Income", Icons.AutoMirrored.Filled.TrendingUp, IncomeGreen) { dialOpen = false; onAdd(true, null) }
                }
            }
            FloatingActionButton(
                onClick = {
                    if (!dialOpen) vm.quickCategories { quick = it }
                    dialOpen = !dialOpen
                },
                containerColor = Accent, contentColor = Color.White, shape = RoundedCornerShape(20.dp),
                modifier = Modifier.size(62.dp),
            ) { Icon(if (dialOpen) Icons.Filled.Close else Icons.Filled.Add, "Add", Modifier.size(30.dp)) }
        }
    } }
}

@Composable
private fun Header(
    state: MonthState, months: List<YearMonth>, selected: YearMonth, chipState: androidx.compose.foundation.lazy.LazyListState,
    chipsPlacedFor: androidx.compose.runtime.MutableState<YearMonth?>,
    onSelect: (YearMonth) -> Unit, onOpenSettings: () -> Unit, onOpenAnalytics: () -> Unit, onOpenSearch: () -> Unit, onOpenAssistant: () -> Unit,
    filter: Boolean?, onFilter: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onOpenSettings, modifier = Modifier.clip(CircleShape).background(Color(0x33FFFFFF))) {
                Icon(Icons.Filled.Person, "Profile and settings")
            }
            Surface(Modifier.weight(1f).padding(horizontal = 8.dp).wrapContentWidth(), shape = RoundedCornerShape(50), color = Color(0x33FFFFFF)) {
                BasicText(
                    "${selected.month.getDisplayName(TextStyle.FULL, Locale.US)} ${if (selected.year != YearMonth.now().year) selected.year.toString() + " " else ""}Balance",
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium.copy(color = LocalContentColor.current),
                    maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp),
                )
            }
            IconButton(onClick = onOpenAssistant, modifier = Modifier.clip(CircleShape).background(Color(0x33FFFFFF))) {
                Icon(Icons.Filled.AutoAwesome, "Ask AI")
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onOpenSearch, modifier = Modifier.clip(CircleShape).background(Color(0x33FFFFFF))) {
                Icon(Icons.Filled.Search, "Search")
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onOpenAnalytics, modifier = Modifier.clip(CircleShape).background(Color(0x33FFFFFF))) {
                Icon(Icons.Filled.Insights, "Analytics")
            }
        }
        Text(
            Money.format(state.balance, state.mainCurrency, signed = true),
            Modifier.fillMaxWidth().padding(top = 4.dp),
            style = MaterialTheme.typography.headlineLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 1,
        )
        if (state.balanceConversions.isNotEmpty()) {
            Text(
                state.balanceConversions.joinToString("  ·  ") { c -> c.amount?.let { Money.format(it, c.currency, signed = true) } ?: "…" },
                Modifier.fillMaxWidth(), color = Color(0xFFBDBDD0), fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        LaunchedEffect(selected, months.size) {
            val i = months.indexOf(selected)
            if (i < 0) return@LaunchedEffect
            val target = maxOf(0, i - 1)
            if (chipState.firstVisibleItemIndex == target && chipState.firstVisibleItemScrollOffset == 0) {
                chipsPlacedFor.value = selected
                return@LaunchedEffect
            }
            // Slide only when the user picked another month that is on screen. When the header
            // comes back into view, or the month list loads, place the row without animating.
            val picked = chipsPlacedFor.value != null && chipsPlacedFor.value != selected
            chipsPlacedFor.value = selected
            if (picked && chipState.layoutInfo.visibleItemsInfo.any { it.index == i }) chipState.animateScrollToItem(target)
            else chipState.scrollToItem(target)
        }
        LazyRow(
            state = chipState, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(months, key = { _, m -> m.toString() }) { _, m ->
                val sel = m == selected
                Surface(
                    onClick = { onSelect(m) }, shape = RoundedCornerShape(14.dp),
                    color = if (sel) Color(0x40FFFFFF) else Color.Transparent,
                ) {
                    Text(
                        m.format(chipFmt).uppercase(), Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) Color.White else Muted,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TotalCard("Income", state.income, state.mainCurrency, state.incomeConversions, IncomeGreen, false,
                selected = filter == true, dimmed = filter == false, onClick = { onFilter(true) }, modifier = Modifier.weight(1f))
            TotalCard("Expenses", -state.expense, state.mainCurrency, state.expenseConversions, ExpenseRed, true,
                selected = filter == false, dimmed = filter == true, onClick = { onFilter(false) }, modifier = Modifier.weight(1f))
        }
        if (state.missingRates) {
            Text("Fetching exchange rates…", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TotalCard(
    label: String, amount: Double, cur: String, conversions: List<Conversion>, color: Color, down: Boolean,
    selected: Boolean, dimmed: Boolean, onClick: () -> Unit, modifier: Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.graphicsLayer { alpha = if (dimmed) 0.45f else 1f },
        shape = RoundedCornerShape(18.dp),
        color = if (selected) color.copy(alpha = 0.22f) else Color(0x26FFFFFF),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, color) else null,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (down) Icons.AutoMirrored.Filled.TrendingDown else Icons.AutoMirrored.Filled.TrendingUp, null, tint = color, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(label, color = Color(0xFFDADAE6), fontSize = 12.sp, lineHeight = 14.sp)
            }
            BasicText(
                Money.format(amount, cur, signed = true, negative = down),
                style = androidx.compose.ui.text.TextStyle(color = color, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp),
            )
            // Secondary currencies on one compact line: $17.3k · £13.3k · €15.9k
            if (conversions.isNotEmpty()) BasicText(
                conversions.joinToString("  ·  ") { c -> c.amount?.let { Money.compact(it, c.currency) } ?: "…" },
                style = androidx.compose.ui.text.TextStyle(color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 10.sp),
            )
        }
    }
}

@Composable
private fun DayHeader(day: DayGroup, main: String) {
    val today = LocalDate.now()
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(day.date.format(dayFmt), fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(6.dp))
        Text(
            when (day.date) { today -> "Today"; today.minusDays(1) -> "Yesterday"; today.plusDays(1) -> "Tomorrow"
                else -> day.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US) },
            color = Muted,
        )
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.format(day.total, main, signed = true), color = Color(0xFFDADAE6), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (day.conversions.isNotEmpty()) Text(
                day.conversions.joinToString("  ") { c -> c.amount?.let { Money.format(it, c.currency, signed = true) } ?: "…" },
                color = Muted, fontSize = 11.sp, maxLines = 1, softWrap = false,
            )
        }
    }
}

/** [showDate] is for lists that are not grouped by day. [onCategory] makes the icon a button of its own. */
@Composable
fun TransactionRow(row: Row, showDate: Boolean = false, onCategory: (() -> Unit)? = null, onClick: () -> Unit) {
    val catColor = row.category?.let { Color(it.color) } ?: Muted
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp), color = Surface1,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(catColor.copy(alpha = 0.16f))
                .then(if (onCategory == null) Modifier else Modifier.clickable(onClickLabel = "Show ${row.category?.name ?: "No Category"} in analytics", onClick = onCategory)), contentAlignment = Alignment.Center) {
                Icon(CategoryIcons.get(row.category?.icon), null, tint = catColor, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.tx.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        Money.format(row.tx.price, row.tx.currency, signed = true, negative = !row.isIncome),
                        fontWeight = FontWeight.Bold, color = if (row.isIncome) IncomeGreen else Color.White, maxLines = 1,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (row.tx.baseId != null) {
                        Icon(Icons.Filled.Repeat, "Repeats", tint = Muted, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        listOfNotNull(row.date.format(fullDateFmt).takeIf { showDate }, row.category?.name?.takeIf { it != row.tx.name }).joinToString(" · "),
                        color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Text(
                        row.conversions.joinToString("  ") { c -> c.amount?.let { Money.format(it, c.currency) } ?: "…" },
                        color = Muted, fontSize = 11.sp, maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun DialPill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, small: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = if (small) Surface2 else Color(0xFF1E3A5F)) {
        Row(Modifier.padding(horizontal = if (small) 16.dp else 22.dp, vertical = if (small) 10.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(if (small) 20.dp else 24.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, fontSize = if (small) 15.sp else 18.sp)
        }
    }
}

/**
 * One continuous scroll to the top that slows down as it arrives.
 *
 * The distance to the top is re-measured every frame: rows that are off screen are estimated
 * from the visible ones, and the estimate becomes exact once the header is on screen. So the
 * scroll lands exactly on the top in one motion, with no second correcting jump at the end
 * (which is what animateScrollToItem, or a single tween over an estimated distance, does).
 */
private suspend fun androidx.compose.foundation.lazy.LazyListState.smoothScrollToTop(headerHeight: Int) {
    fun remaining(): Float {
        val info = layoutInfo.visibleItemsInfo
        if (info.isEmpty()) return 0f
        val first = info.first()
        if (first.index == 0) return -first.offset.toFloat()
        val rows = info.filter { it.index != 0 }
        val avg = rows.sumOf { it.size }.toFloat() / rows.size
        val header = if (headerHeight > 0) headerHeight.toFloat() else avg
        return header + (first.index - 1) * avg - first.offset
    }
    scroll {
        var lastNanos = 0L
        var elapsed = 0f
        while (true) {
            val left = remaining()
            if (left < 1f) break
            val now = withFrameNanos { it }
            val dt = if (lastNanos == 0L) 16.7f else ((now - lastNanos) / 1_000_000f).coerceIn(1f, 50f)
            lastNanos = now
            elapsed += dt
            // Cover about 20% of what is left per 60 Hz frame (ease-out), after a short ramp-up.
            val share = 1f - Math.pow(0.80, dt / 16.7).toFloat()
            val ramp = (elapsed / 120f).coerceAtMost(1f)
            val step = (left * share * ramp).coerceAtLeast(minOf(left, 8f))
            if (scrollBy(-step) == 0f) break
        }
    }
    if (firstVisibleItemIndex != 0 || firstVisibleItemScrollOffset != 0) scrollToItem(0)
}
