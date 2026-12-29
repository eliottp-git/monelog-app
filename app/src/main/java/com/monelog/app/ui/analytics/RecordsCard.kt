package com.monelog.app.ui.analytics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.Money
import com.monelog.app.ui.theme.IncomeGreen
import com.monelog.app.ui.theme.Muted
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.US)
private const val FIRST = 5
private const val MORE = 20

/** The records behind the figures, newest first, a few at a time. Tapping one opens it. */
@Composable
fun RecordsCard(r: Report, sd: Side, onOpen: (String) -> Unit) {
    if (sd.records.isEmpty()) return
    var shown by rememberSaveable(r.from.toString(), r.to.toString()) { mutableIntStateOf(FIRST) }
    val left = sd.records.size - shown
    Card {
        SectionTitle("Records", "${sd.records.size} in this period, newest first")
        sd.records.take(shown).forEach { item ->
            RecordLine(item, r.display, item.date.format(dateFmt), onOpen = onOpen)
        }
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            if (left > 0) TextButton(onClick = { shown += MORE }) { Text("Show ${minOf(left, MORE)} More") }
            if (shown > FIRST) TextButton(onClick = { shown = FIRST }) { Text("Show Less") }
        }
    }
}

/**
 * One record in a compact list, with its amount in [display]. Below it are its amounts in [others], and
 * always the one it was entered with.
 */
@Composable
internal fun RecordLine(item: Item, display: String, details: String, others: List<String> = emptyList(), note: String? = null, signed: Boolean = false, onOpen: (String) -> Unit) {
    val t = item.tx
    fun own(c: String) = t.currency.equals(c, true)
    val below = (if (own(display) || others.any(::own)) others else listOf(t.currency) + others).filter { it != display }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(t.id) }.padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CatIcon(item.category?.icon, item.category?.color ?: NoCategoryColor, 32)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(t.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                Text(item.amounts[display]?.let { Money.format(it, display, signed = signed, negative = signed && !item.isIncome) } ?: "…",
                    fontWeight = FontWeight.SemiBold, color = if (signed && item.isIncome) IncomeGreen else Color.Unspecified)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(details, Modifier.weight(1f), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (below.isNotEmpty()) Text(
                    below.joinToString("  ") { c -> (if (own(c)) t.price else item.amounts[c])?.let { Money.format(it, c) } ?: "…" },
                    Modifier.padding(start = 8.dp), color = Muted, fontSize = if (below.size > 1) 11.sp else 12.sp, maxLines = 1, softWrap = false,
                )
            }
            if (note != null) Text(note, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
