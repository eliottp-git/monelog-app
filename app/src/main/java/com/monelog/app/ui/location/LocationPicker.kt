package com.monelog.app.ui.location

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.Services
import com.monelog.app.data.LocationEntity
import com.monelog.app.data.PlaceSource
import com.monelog.app.location.Fix
import com.monelog.app.location.FoundPlace
import com.monelog.app.location.Place
import com.monelog.app.ui.SearchField
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.IOException
import java.util.Locale

/** A location that does not belong to a record yet. */
fun Fix.toLocation() = LocationEntity("", latitude, longitude, accuracy, approximate)

/**
 * Picks a location by searching for a place, moving the map under the pin, or taking the phone's
 * position. The name can be corrected by hand. [confirm] is what the button says.
 */
@Composable
fun LocationPicker(services: Services, initial: LocationEntity?, confirm: String, onPick: (LocationEntity) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var picked by remember { mutableStateOf(initial) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<FoundPlace>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(initial != null) }
    var around by remember { mutableStateOf(initial) }
    LaunchedEffect(Unit) { if (initial == null) { around = services.repo.lastLocation(); ready = true } }

    fun show(l: LocationEntity) {
        picked = l; message = null
        map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(l.latitude, l.longitude), if (l.approximate) 10.0 else 15.0), 600)
    }
    fun locate() = scope.launch {
        locating = true; message = null
        val fix = try { services.capture.start().await() } finally { locating = false }
        if (fix != null) show(fix.toLocation())
        else message = if (services.position.enabled) "Couldn't find your position. Try again, or search for a place." else "Location is off in your phone's settings."
    }
    val ask = rememberLocationPermission { granted -> if (granted) locate() else message = "Without the permission, search for a place or move the map." }

    // The search waits for a pause in typing.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { found = null; return@LaunchedEffect }
        delay(500)
        found = try { services.placeLookup.search(q).also { message = null } } catch (e: IOException) { message = "Searching needs a connection."; emptyList() }
    }
    // So does the name of a spot, until the map stands still.
    LaunchedEffect(picked) {
        val p = picked ?: return@LaunchedEffect
        if (p.placeSource != PlaceSource.PENDING) return@LaunchedEffect
        delay(600)
        try { picked = p.named(services.placeLookup.nameOf(p.latitude, p.longitude), PlaceSource.LOOKUP) } catch (e: IOException) { /* named later */ }
    }

    Surface(Modifier.fillMaxSize(), color = Bg, contentColor = Color(0xFFF2F2F7)) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                SearchField(query, { query = it }, "Search places", Modifier.weight(1f), hint = "City, address or place")
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (ready) {
                    val a = around
                    BaseMap(Modifier.matchParentSize(), start = a?.let { CameraPosition.Builder().target(LatLng(it.latitude, it.longitude)).zoom(if (it.approximate || initial == null) 10.0 else 15.0).build() }, overlay = {
                        // The tip of the pin is at the middle of the map.
                        Icon(Icons.Filled.Place, null, Modifier.align(Alignment.Center).offset(y = (-20).dp).size(44.dp), tint = if (picked != null) Accent else Muted)
                    }) { m, _, _ ->
                        if (map == null) {
                            // The spot stays where the finger leaves it.
                            m.uiSettings.isFlingVelocityAnimationEnabled = false
                            var moved = false
                            m.addOnCameraMoveStartedListener { why -> if (why == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved = true }
                            m.addOnCameraIdleListener {
                                if (moved) { moved = false; m.cameraPosition.target?.let { t -> picked = LocationEntity("", t.latitude, t.longitude) } }
                            }
                        }
                        map = m
                    }
                }
                val list = found
                if (list != null) LazyColumn(Modifier.fillMaxSize().background(Bg)) {
                    if (list.isEmpty()) item {
                        Text(message ?: "No place found. Try adding the country, such as “Granada, Spain”.", Modifier.padding(horizontal = 24.dp, vertical = 28.dp), color = Muted)
                    }
                    items(list) { f ->
                        Row(Modifier.fillMaxWidth().clickable {
                            focus.clearFocus(); query = ""; found = null
                            show(LocationEntity("", f.latitude, f.longitude, approximate = f.approximate).named(f.place, PlaceSource.LOOKUP))
                        }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Place, null, tint = Muted)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(f.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(f.details, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            val p = picked
            if (renaming && p != null) PlaceNameForm(p.place, onCancel = { renaming = false }) { picked = p.named(it, PlaceSource.MANUAL); renaming = false }
            else Column(Modifier.background(Surface1).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (p == null) "Move the map to the spot, or search" else placeText(p), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (p != null) Text(precisionText(p), color = Muted, fontSize = 12.sp)
                        message?.let { Text(it, color = ExpenseRed, fontSize = 13.sp) }
                    }
                    if (p != null) IconButton(onClick = { renaming = true }) { Icon(Icons.Filled.Edit, "Correct the place name") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { if (services.position.allowed) locate() else ask() }, enabled = !locating, shape = RoundedCornerShape(16.dp)) {
                        if (locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.MyLocation, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("I'm Here")
                    }
                    Button(onClick = { picked?.let(onPick) }, enabled = p != null, shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
                        Text(confirm, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** "Granada, Andalusia, Spain", or what is known before the name is. */
internal fun placeText(l: LocationEntity) =
    if (l.countryCode == null && l.city == null && l.region == null) (if (l.placeSource == PlaceSource.PENDING) "%.5f, %.5f".format(Locale.US, l.latitude, l.longitude) else Place.UNNAMED)
    else l.place.label

internal fun precisionText(l: LocationEntity) = when {
    l.approximate -> "Approximate"
    l.accuracy != null -> "Within ${l.accuracy.toInt().coerceAtLeast(1)} m"
    else -> "Exact spot"
}

/** Corrects the name of a place, in the panel under the map. */
@Composable
private fun PlaceNameForm(place: Place, onCancel: () -> Unit, onSave: (Place) -> Unit) {
    BackHandler(onBack = onCancel)
    var city by remember { mutableStateOf(place.city.orEmpty()) }
    var region by remember { mutableStateOf(place.region.orEmpty()) }
    var code by remember { mutableStateOf(place.countryCode) }
    var country by remember { mutableStateOf(place.country.orEmpty()) }
    val all = remember { Locale.getISOCountries().map { it to Place.countryName(it) }.sortedBy { it.second } }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.background(Surface1).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Place Name", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        OutlinedTextField(city, { city = it }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true, shape = shape)
        OutlinedTextField(region, { region = it }, Modifier.fillMaxWidth(), label = { Text("Region") }, singleLine = true, shape = shape)
        OutlinedTextField(country, { t -> country = t; code = all.firstOrNull { it.second.equals(t.trim(), ignoreCase = true) }?.first },
            Modifier.fillMaxWidth(), label = { Text("Country") }, singleLine = true, isError = code == null, shape = shape)
        // Until it is one of the countries, the ones it could be.
        if (code == null) all.filter { it.second.contains(country.trim(), ignoreCase = true) }.take(4).forEach { (c, n) ->
            Text(n, Modifier.fillMaxWidth().clickable { code = c; country = n }.padding(horizontal = 16.dp, vertical = 12.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, shape = shape, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(onClick = { onSave(Place(code, region.trim().ifEmpty { null }, city.trim().ifEmpty { null })) }, enabled = code != null, shape = shape, modifier = Modifier.weight(1f)) { Text("Save Name") }
        }
    }
}
