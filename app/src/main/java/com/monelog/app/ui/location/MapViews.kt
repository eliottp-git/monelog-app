package com.monelog.app.ui.location

import android.content.Intent
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Free map from OpenStreetMap data, with no key and no account. It gets the area looked at, never a record. */
private const val STYLE = "https://tiles.openfreemap.org/styles/fiord"
/** Shown when the map can't load, so the records still have something to sit on. */
private const val BLANK = """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1B1B24"}}]}"""
private const val COPYRIGHT = "https://www.openstreetmap.org/copyright"
const val MAX_ZOOM = 17.0
/** How long the map may take to appear, in milliseconds. A map saved on the phone needs far less than the first. */
private const val OFFLINE_WAIT = 3_000L
private const val ONLINE_WAIT = 15_000L

/** The map itself. [onStyle] runs each time its look has loaded; what was drawn before is gone then. [overlay] goes on top. */
@Composable
fun BaseMap(modifier: Modifier = Modifier, interactive: Boolean = true, start: CameraPosition? = null, overlay: @Composable BoxScope.() -> Unit = {}, onStyle: (MapLibreMap, Style, blank: Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val styled by rememberUpdatedState(onStyle)
    var failed by remember { mutableStateOf(false) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val view = remember {
        try {
            MapLibre.getInstance(context)
            val o = MapLibreMapOptions.createFromAttributes(context).textureMode(true).logoEnabled(false).attributionEnabled(false)
                .compassEnabled(false).rotateGesturesEnabled(false).tiltGesturesEnabled(false)
            if (start != null) o.camera(start)
            MapView(context, o).also { it.onCreate(null) }
        } catch (e: LinkageError) { null } // built for a kind of phone the map does not support
    }
    if (view == null) {
        Box(modifier.background(Surface2), contentAlignment = Alignment.Center) { Text("The map isn't available on this phone", color = Muted, fontSize = 13.sp) }
        return
    }
    val connection = remember { context.getSystemService(ConnectivityManager::class.java) }
    /** The number of the try that is on; zero once the map has loaded or was given up on. */
    var loading by remember { mutableIntStateOf(0) }
    var tries by remember { mutableIntStateOf(0) }
    var offline by remember { mutableStateOf(false) }
    fun load(m: MapLibreMap) {
        failed = false
        loading = ++tries
        m.setStyle(Style.Builder().fromUri(STYLE)) { loading = 0; styled(m, it, false) }
    }
    fun giveUp() {
        val m = map ?: return
        if (failed) return
        failed = true
        loading = 0
        offline = connection.activeNetwork == null
        m.setStyle(Style.Builder().fromJson(BLANK)) { styled(m, it, true) }
    }
    // Without a connection the library reports no failure and waits, so a map that isn't saved on the phone would stay empty.
    LaunchedEffect(loading) {
        if (loading == 0) return@LaunchedEffect
        delay(if (connection.activeNetwork == null) OFFLINE_WAIT else ONLINE_WAIT)
        giveUp()
    }
    // Loads by itself once there is a connection again. A failure with one is left to Try Again.
    if (failed && offline) DisposableEffect(connection) {
        val main = Handler(Looper.getMainLooper())
        val back = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { main.post { if (failed && offline) map?.let(::load) } }
        }
        connection.registerDefaultNetworkCallback(back)
        onDispose { connection.unregisterNetworkCallback(back); main.removeCallbacksAndMessages(null) }
    }
    DisposableEffect(view, lifecycle) {
        var state = Lifecycle.State.CREATED
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
            state = e.targetState
        }
        lifecycle.addObserver(observer)
        view.addOnDidFailLoadingMapListener { giveUp() }
        view.getMapAsync { m ->
            map = m
            m.uiSettings.setAllGesturesEnabled(interactive)
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.setMaxZoomPreference(MAX_ZOOM)
            load(m)
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (state.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    Box(modifier.background(Color(0xFF1B1B24))) {
        AndroidView({ view }, Modifier.matchParentSize())
        overlay()
        if (failed) Row(
            Modifier.align(Alignment.TopCenter).padding(8.dp).background(Surface2, RoundedCornerShape(12.dp)).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("The map needs a connection", fontSize = 13.sp)
            TextButton(onClick = { map?.let(::load) }) { Text("Try Again") }
        }
        Text(
            "OpenFreeMap © OpenMapTiles Data from OpenStreetMap", color = Color(0xFFC8C8D4), fontSize = 9.sp, lineHeight = 12.sp, textAlign = TextAlign.End,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000), RoundedCornerShape(topStart = 6.dp))
                .clickable(onClickLabel = "Map copyright") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, COPYRIGHT.toUri())) } }
                .padding(horizontal = 6.dp, vertical = 3.dp),
        )
    }
}

/** A record on the map. */
data class MapPoint(val id: String, val latitude: Double, val longitude: Double, val approximate: Boolean)

/**
 * Records on a map, grouped where they are close together. It moves to show all of them whenever they
 * change. Tapping a group zooms in; [onOpen] gets the records of a spot that can't be split further.
 */
@Composable
fun RecordMap(points: List<MapPoint>, modifier: Modifier = Modifier, interactive: Boolean = true, onOpen: (List<String>) -> Unit = {}) {
    val density = LocalContext.current.resources.displayMetrics.density
    val open by rememberUpdatedState(onOpen)
    var source by remember { mutableStateOf<GeoJsonSource?>(null) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var framed by remember { mutableStateOf<List<MapPoint>?>(null) }

    BaseMap(modifier, interactive) { m, style, blank ->
        val s = GeoJsonSource("records", FeatureCollection.fromFeatures(emptyList<Feature>()),
            GeoJsonOptions().withCluster(true).withClusterMaxZoom(MAX_ZOOM.toInt()).withClusterRadius(44))
        style.addSource(s)
        drawRecords(style, labels = !blank)
        if (interactive && map == null) m.addOnMapClickListener { at -> tapped(m, at, density, open) }
        map = m
        source = s
    }
    LaunchedEffect(source, points) {
        val s = source ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        s.setGeoJson(FeatureCollection.fromFeatures(points.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.longitude, p.latitude)).apply { addStringProperty("id", p.id); addBooleanProperty("approximate", p.approximate) }
        }))
        if (framed != points) { m.frame(points, (36 * density).toInt(), animate = framed != null); framed = points }
    }
}

private fun drawRecords(style: Style, labels: Boolean) {
    val accent = Accent.toArgb()
    val group = has("point_count")
    style.addLayer(CircleLayer("points", "records").withFilter(not(group)).withProperties(
        circleRadius(7f), circleStrokeWidth(2f),
        // Hollow when it is only roughly there.
        circleColor(switchCase(get("approximate"), color(Accent.copy(alpha = 0.25f).toArgb()), color(accent))),
        circleStrokeColor(switchCase(get("approximate"), color(accent), color(android.graphics.Color.WHITE))),
    ))
    style.addLayer(CircleLayer("groups", "records").withFilter(group).withProperties(
        circleColor(accent), circleOpacity(0.9f), circleStrokeWidth(2f), circleStrokeColor(android.graphics.Color.WHITE),
        circleRadius(step(get("point_count"), literal(14f), stop(10, 18f), stop(100, 23f), stop(1000, 28f))),
    ))
    if (labels) style.addLayer(SymbolLayer("counts", "records").withFilter(group).withProperties(
        textField(toString(get("point_count_abbreviated"))), textFont(arrayOf("Noto Sans Bold")), textSize(12f),
        textColor(android.graphics.Color.WHITE), textAllowOverlap(true), textIgnorePlacement(true),
    ))
}

private fun tapped(m: MapLibreMap, at: LatLng, density: Float, open: (List<String>) -> Unit): Boolean {
    val p = m.projection.toScreenLocation(at)
    val r = 14 * density
    val f = m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "groups", "points").firstOrNull() ?: return false
    if (!f.hasProperty("point_count")) { open(listOf(f.getStringProperty("id"))); return true }
    val source = m.style?.getSourceAs<GeoJsonSource>("records") ?: return false
    val zoom = source.getClusterExpansionZoom(f)
    if (zoom > MAX_ZOOM.toInt()) open(source.getClusterLeaves(f, 1000, 0).features().orEmpty().map { it.getStringProperty("id") })
    else (f.geometry() as? Point)?.let { m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude(), it.longitude()), zoom + 0.5), 500) }
    return true
}

private fun MapLibreMap.frame(points: List<MapPoint>, padding: Int, animate: Boolean) {
    val spots = points.map { LatLng(it.latitude, it.longitude) }.distinct()
    val to = when (spots.size) {
        0 -> return
        1 -> CameraUpdateFactory.newLatLngZoom(spots[0], if (points.any { !it.approximate }) 13.0 else 10.0)
        else -> CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(spots).build(), padding)
    }
    if (animate) easeCamera(to, 600) else moveCamera(to)
    // Records a few steps apart should not fill the screen.
    if (!animate && spots.size > 1 && cameraPosition.zoom > 15) moveCamera(CameraUpdateFactory.zoomTo(15.0))
}
