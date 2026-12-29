package com.monelog.app.ui.location

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.Services
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.PlaceSource
import com.monelog.app.location.Fix
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The location of the record in the form. A new record gets the phone's position on its own when
 * locations are on, but only while it is dated today and does not repeat: anything else was, or will be,
 * made somewhere else.
 */
@Stable
class LocationFormState(private val services: Services) {
    private var saved: LocationEntity? = null
    /** What the user picked or removed; it wins over anything found automatically. */
    private var chosen by mutableStateOf<LocationEntity?>(null)
    private var touched by mutableStateOf(false)
    private var auto by mutableStateOf<LocationEntity?>(null)
    private var search: Deferred<Fix?>? = null
    var searching by mutableStateOf(false)
        private set
    /** Set by the form: whether the record is one that was made here and now. */
    var hereAndNow by mutableStateOf(false)

    val value get() = if (touched) chosen else auto?.takeIf { hereAndNow } ?: chosen
    val looking get() = searching && hereAndNow && !touched

    suspend fun load(id: String) { saved = services.repo.getLocation(id); chosen = saved }

    suspend fun find() {
        searching = true
        val fix = try { services.capture.start().also { search = it }.await() } finally { searching = false }
        val found = fix?.toLocation() ?: return
        auto = found
        auto = try { found.named(services.placeLookup.nameOf(found.latitude, found.longitude), PlaceSource.LOOKUP) } catch (e: IOException) { return }
    }

    fun set(l: LocationEntity?) { chosen = l; touched = true }

    /** Called when the form closes; a search still on for a saved record goes on. */
    fun close() { if (!handedOver) search?.cancel() }
    private var handedOver = false

    /** Saves the location for the record [id], now or as soon as it is found. */
    suspend fun save(id: String) {
        val l = value
        val pending = search?.takeIf { looking }
        when {
            l == null && pending != null -> {
                handedOver = true
                services.scope.launch { pending.await()?.let { attach(id, it.toLocation()) } }
            }
            l?.copy(id = "") != saved?.copy(id = "") -> attach(id, l)
        }
    }

    private suspend fun attach(id: String, l: LocationEntity?) {
        // The record may have been left out by a change to its series, or deleted since.
        if (services.db.transactions().get(id)?.deleted != false) return
        services.repo.setLocations(listOf(id), l)
        services.scope.launch { services.repo.nameLocations() }
    }
}

@Composable
fun LocationField(state: LocationFormState, onClick: () -> Unit) {
    val l = state.value
    OutlinedCard(onClick = onClick, shape = RoundedCornerShape(20.dp), colors = CardDefaults.outlinedCardColors(containerColor = Bg), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 14.dp)) {
                Text(if (l == null) "Location" else "Location · ${precisionText(l)}", color = Muted, fontSize = 12.sp)
                when {
                    l != null -> Text(placeText(l), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    state.looking -> Text("Finding where you are…", color = Muted)
                    else -> Text("Add a location", color = Muted)
                }
            }
            when {
                l != null -> IconButton(onClick = { state.set(null) }) { Icon(Icons.Filled.Close, "Remove location", tint = Muted) }
                state.looking -> Row { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); IconButton(onClick = { state.set(null) }) { Icon(Icons.Filled.Close, "Don't add a location", tint = Muted) } }
                else -> Icon(Icons.Filled.Place, null, Modifier.padding(end = 12.dp), tint = Muted)
            }
        }
    }
}
