package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The line to type in below a list. */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(fontFamily = Urbanist, fontSize = 20.sp, color = Ink.Primary),
        cursorBrush = SolidColor(Ink.Primary),
        decorationBox = { field ->
            Column {
                Box {
                    if (query.isEmpty()) Text("search", fontSize = 20.sp, color = Ink.Dim)
                    field()
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = Ink.Dim)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** What was found, best first, above a [SearchField]. Another [query] begins at the top again. */
@Composable
fun <T> ColumnScope.SearchResults(query: String, results: List<T>, row: @Composable (T) -> Unit) {
    val list = key(query) { rememberLazyListState() }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().fadesBelow(list.canScrollForward), state = list) {
        items(results) { row(it) }
    }
}
