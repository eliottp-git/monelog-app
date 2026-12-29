package com.monelog.app.ui.assistant

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

private val bullet = Regex("^(\\s*)[-*+] +")
private val heading = Regex("^#{1,6} +")
private val bold = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")

/** The little formatting that models use in short answers: bold, lists and headings. Anything else stays as written. */
fun formatAnswer(text: String): AnnotatedString = buildAnnotatedString {
    text.trim().lines().forEachIndexed { i, raw ->
        if (i > 0) append('\n')
        val title = heading.containsMatchIn(raw)
        val line = raw.replace(heading, "").replace(bullet, "$1•  ")
        if (title) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.replace("**", "")) }
            return@forEachIndexed
        }
        var at = 0
        bold.findAll(line).forEach { m ->
            append(line.substring(at, m.range.first))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1].ifEmpty { m.groupValues[2] }) }
            at = m.range.last + 1
        }
        append(line.substring(at))
    }
}
