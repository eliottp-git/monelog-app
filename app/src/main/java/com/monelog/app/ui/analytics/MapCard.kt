package com.monelog.app.ui.analytics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.Money
import com.monelog.app.ui.location.MapPoint
import com.monelog.app.ui.location.RecordMap
import com.monelog.app.ui.location.placeText
import com.monelog.app.ui.theme.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.US)

private fun Side.points() = records.mapNotNull { i -> i.location?.let { MapPoint(i.tx.id, it.latitude, it.longitude, it.approximate) } }

/** "12 of 40 records have a location" */
private fun located(points: Int, all: Int) = if (points == all) (if (all == 1) "1 record" else "$all records") else "$points of $all records have a location"

/** Where the records were made. It stands still in the page; tapping it opens the full map. */
@Composable
fun MapCard(sd: Side, word: String, onExpand: () -> Unit) {
    if (sd.records.isEmpty()) return
    val points = remember(sd.records) { sd.points() }
    Card {
        SectionTitle("$word Map", if (points.isEmpty()) null else located(points.size, sd.count))
        if (points.isEmpty()) {
            Text("None of these records has a location. To add some, open Search, tap Select and pick the records.", color = Muted, fontSize = 13.sp)
            return@Card
        }
        Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp))) {
            RecordMap(points, Modifier.matchParentSize(), interactive = false)
            // Takes the taps, and leaves swipes to the page.
            Box(Modifier.matchParentSize().clickable(onClickLabel = "Open the map", onClick = onExpand))
            Icon(Icons.Filled.OpenInFull, "Open the map", Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color(0xB3000000), RoundedCornerShape(10.dp)).padding(8.dp).size(16.dp))
        }
    }
}

/** The map on the whole screen, with the filters of the page above it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullMap(r: Report, sd: Side, word: String, filters: @Composable () -> Unit, onClose: () -> Unit, onOpen: (String) -> Unit) {
    BackHandler(onBack = onClose)
    val points = remember(sd.records) { sd.points() }
    var spot by remember { mutableStateOf<Set<String>>(emptySet()) }
    Surface(Modifier.fillMaxSize(), color = Bg, contentColor = Color(0xFFF2F2F7)) {
        Column(Modifier.statusBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close the map") }
                Column {
                    Text("$word Map", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(if (sd.records.isEmpty()) "No records" else located(points.size, sd.count) + " · " + Money.format(sd.total[r.display] ?: 0.0, r.display), color = Muted, fontSize = 12.sp)
                }
            }
            filters()
            Spacer(Modifier.height(8.dp))
            RecordMap(points, Modifier.weight(1f).fillMaxWidth()) { spot = it.toSet() }
            Spacer(Modifier.background(Bg).navigationBarsPadding())
        }
    }
    val here = sd.records.filter { it.tx.id in spot }
    if (here.isNotEmpty()) ModalBottomSheet(onDismissRequest = { spot = emptySet() }, containerColor = Surface1, contentColor = Color(0xFFF2F2F7)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(here.mapNotNull { it.location?.let(::placeText) }.distinct().singleOrNull() ?: "Here", style = MaterialTheme.typography.titleLarge)
            Text((if (here.size == 1) "1 record" else "${here.size} records") + " · " + Money.format(here.sumOf { it.amounts[r.display] ?: 0.0 }, r.display), color = Muted, fontSize = 13.sp)
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
            items(here, key = { it.tx.id }) { i -> RecordLine(i, r.display, i.date.format(dateFmt), onOpen = onOpen) }
        }
    }
}
