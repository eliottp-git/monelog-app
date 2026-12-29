package com.monelog.app.ui.location

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.ui.theme.*

/** Android's own question about location, as a function to call. Approximate alone counts as a yes. */
@Composable
fun rememberLocationPermission(onAnswer: (granted: Boolean) -> Unit): () -> Unit {
    val answer by rememberUpdatedState(onAnswer)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> answer(r.values.any { it }) }
    return { launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
}

/** Asks once, on the first start of a version with locations. Android's question only follows a yes. */
@Composable
fun LocationQuestion(services: Services) {
    val on by services.prefs.locationsOn.collectAsStateWithLifecycle()
    val importing by services.importStatus.collectAsStateWithLifecycle()
    if (on == null && importing == null) LocationExplanation(services) { }
}

/** What locations are for and where they go, with yes and no side by side. [onAnswer] gets the outcome. */
@Composable
fun LocationExplanation(services: Services, onAnswer: (on: Boolean) -> Unit) {
    fun settle(on: Boolean) { services.prefs.setLocationsOn(on); onAnswer(on) }
    val ask = rememberLocationPermission(::settle)
    AlertDialog(
        onDismissRequest = { }, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), containerColor = Surface1,
        icon = { Icon(Icons.Filled.Place, null, tint = Accent) },
        title = { Text("Add a Location to New Records?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Point(Icons.Filled.Map, "What it's for", "See your records on a map, and filter them by city, region or country.")
                Point(Icons.Filled.PhoneAndroid, "When it's used", "Only while the app is open, when you add a record or ask for your position. Never in the background.")
                Point(Icons.Filled.Lock, "Where it goes", "It's saved on this phone, and in your own cloud if you sync. To find the city's name, the position goes to your phone's lookup service, usually Google's. The map service sees which area you look at, not your records.")
                Point(Icons.Filled.Settings, "Your choice", "You can turn it off, or delete every saved location, in Settings at any time.")
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { settle(false) }, modifier = Modifier.weight(1f)) { Text("Not Now") }
                FilledTonalButton(onClick = { if (services.position.allowed) settle(true) else ask() }, modifier = Modifier.weight(1f)) { Text("Turn On") }
            }
        },
    )
}

@Composable
private fun Point(icon: ImageVector, title: String, text: String) = Row {
    Icon(icon, null, Modifier.padding(top = 2.dp).size(20.dp), tint = Accent)
    Spacer(Modifier.width(12.dp))
    Column {
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(text, color = Muted, fontSize = 13.sp)
    }
}
