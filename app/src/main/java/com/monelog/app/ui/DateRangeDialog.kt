package com.monelog.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Picks a first and last day; a single tap means that one day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangeDialog(from: LocalDate?, to: LocalDate?, onDismiss: () -> Unit, onApply: (LocalDate, LocalDate) -> Unit) {
    fun millis(d: LocalDate?) = d?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
    // The picker takes an end only together with a start.
    val st = rememberDateRangePickerState(initialSelectedStartDateMillis = millis(from), initialSelectedEndDateMillis = millis(to).takeIf { from != null })
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = st.selectedStartDateMillis != null, onClick = {
                val a = day(st.selectedStartDateMillis!!)
                onApply(a, st.selectedEndDateMillis?.let(::day) ?: a)
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DateRangePicker(st, Modifier.weight(1f), title = { Text("Choose Dates", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
}
