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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.Money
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
            val t = item.tx
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(t.id) }.padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CatIcon(item.category?.icon, item.category?.color ?: NoCategoryColor, 32)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.date.format(dateFmt), color = Muted, fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(item.amounts[r.display] ?: 0.0, r.display), fontWeight = FontWeight.SemiBold)
                    if (!t.currency.equals(r.display, true)) Text(Money.format(t.price, t.currency), color = Muted, fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            if (left > 0) TextButton(onClick = { shown += MORE }) { Text("Show ${minOf(left, MORE)} More") }
            if (shown > FIRST) TextButton(onClick = { shown = FIRST }) { Text("Show Less") }
        }
    }
}
