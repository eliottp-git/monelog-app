package com.monelog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.theme.Accent
import com.monelog.app.ui.theme.Muted
import com.monelog.app.ui.theme.Surface2

/** A search box slimmer than Material's 56 dp text field. [label] is read out by screen readers. */
@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String = "Search") {
    val focus = LocalFocusManager.current
    BasicTextField(
        value = query, onValueChange = onQuery, singleLine = true,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = TextStyle(color = Color.White, fontSize = 15.sp), cursorBrush = SolidColor(Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        decorationBox = { field ->
            Row(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(Surface2).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = Muted)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(hint, color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Close, "Clear search", Modifier.size(18.dp), tint = Muted)
                } else Spacer(Modifier.width(12.dp))
            }
        },
    )
}
