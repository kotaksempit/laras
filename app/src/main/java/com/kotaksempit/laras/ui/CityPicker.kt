package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.data.WatchId

@Composable
fun CityPicker(watch: WatchId, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val results = Watch.tables.search(query)

    ModuleScaffold("time › world city", onBack, scroll = false) {
        SearchResults(query, results) { city ->
            LineRow(onClick = {
                Watch.act { Watch.runner(watch).setWtCity(city.cityNo) }
                onBack()
            }) { RowLabel((Watch.tables.cityName(city.cityNo) ?: city.name).lowercase(), city.country.lowercase().ifEmpty { null }) }
        }
        Spacer(Modifier.height(12.dp))
        SearchField(query) { query = it }
    }
}
