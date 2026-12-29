package com.monelog.app.ui.location

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.ui.theme.*
import java.time.Duration

/** Android's own question about location, as a function to call. Approximate alone counts as a yes. */
@Composable
fun rememberLocationPermission(onAnswer: (granted: Boolean) -> Unit): () -> Unit {
    val answer by rememberUpdatedState(onAnswer)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> answer(r.values.any { it }) }
    return { launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
}

/** How long after a "Not Now" the question comes back. */
val LOCATION_REMINDER: Duration = Duration.ofDays(14)

/**
 * Asks on the first start of a version with locations, and once more [LOCATION_REMINDER] after a "Not Now".
 * Turning locations off in Settings is a decision and not a "later", so no reminder follows it.
 */
@Composable
fun LocationQuestion(services: Services) {
    val on by services.prefs.locationsOn.collectAsStateWithLifecycle()
    val importing by services.importStatus.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    var due by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    // The app can stay in memory for weeks, so the date is checked each time it comes to the screen.
    LifecycleResumeEffect(services) {
        due = services.prefs.askAboutLocationsAgainAt?.let { it <= System.currentTimeMillis() } == true
        if (blocked && services.position.allowed) { services.prefs.setLocationsOn(true); blocked = false }
        onPauseOrDispose { }
    }
    when {
        importing != null -> Unit
        on == null -> LocationExplanation(services, remindAt = { System.currentTimeMillis() + LOCATION_REMINDER.toMillis() }) { }
        on == false && due -> LocationExplanation(services, reminder = true) { answer ->
            due = false
            // After two refusals Android answers no by itself, without showing anything.
            blocked = answer == LocationAnswer.REFUSED_BY_ANDROID && activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) == false
        }
        blocked -> AlertDialog(
            onDismissRequest = { blocked = false }, containerColor = Surface1,
            title = { Text("Android Didn't Allow It") },
            text = { Text("Allow location in the app's permissions, then come back. Locations turn on by themselves.") },
            confirmButton = { TextButton(onClick = { activity?.startActivity(appPermissions(activity.packageName)) }) { Text("Open Permissions") } },
            dismissButton = { TextButton(onClick = { blocked = false }) { Text("Close") } },
        )
    }
}

/** Android's page about this app, where its permissions are. */
private fun appPermissions(packageName: String) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

enum class LocationAnswer { ON, NOT_NOW, REFUSED_BY_ANDROID }

/**
 * What locations are for and where they go, with yes and no side by side. [onAnswer] gets the outcome.
 * [remindAt] gives the time to ask again if they stay off.
 */
@Composable
fun LocationExplanation(services: Services, reminder: Boolean = false, remindAt: () -> Long? = { null }, onAnswer: (LocationAnswer) -> Unit) {
    fun settle(answer: LocationAnswer) {
        if (answer == LocationAnswer.ON) services.prefs.setLocationsOn(true) else services.prefs.declineLocations(remindAt())
        onAnswer(answer)
    }
    val ask = rememberLocationPermission { settle(if (it) LocationAnswer.ON else LocationAnswer.REFUSED_BY_ANDROID) }
    AlertDialog(
        onDismissRequest = { }, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), containerColor = Surface1,
        icon = { Icon(Icons.Filled.Place, null, tint = Accent) },
        title = { Text("Add a Location to New Records?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (reminder) Text("A reminder: locations are still off, so new records don't get a place on the map. The app won't bring this up again.")
                Point(Icons.Filled.Map, "What it's for", "See your records on a map, and filter them by city, region or country.")
                Point(Icons.Filled.PhoneAndroid, "When it's used", "Only while the app is open, when you add a record or ask for your position. Never in the background.")
                Point(Icons.Filled.Lock, "Where it goes", "It's saved on this phone, and in your own cloud if you sync. To find the city's name, the position goes to your phone's lookup service, usually Google's. The map service sees which area you look at, not your records. Ask AI gives your AI provider place names, never positions, when a question is about places.")
                Point(Icons.Filled.Tune, "Your choice", "You can turn it off, or delete every saved location, in Settings at any time.")
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { settle(LocationAnswer.NOT_NOW) }, modifier = Modifier.weight(1f)) { Text("Not Now") }
                FilledTonalButton(onClick = { if (services.position.allowed) settle(LocationAnswer.ON) else ask() }, modifier = Modifier.weight(1f)) { Text("Turn On") }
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
