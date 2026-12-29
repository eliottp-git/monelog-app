package com.monelog.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A position from the phone. */
data class Fix(val latitude: Double, val longitude: Double, val accuracy: Double?, val approximate: Boolean)

/** Reads the phone's position once, when asked. */
interface PositionSource {
    val allowed: Boolean
    /** Whether location is on in the phone's own settings. */
    val enabled: Boolean
    suspend fun current(): Fix?
}

class PhonePosition(private val context: Context) : PositionSource {
    private val manager get() = context.getSystemService(LocationManager::class.java)
    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    private val precise get() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    override val allowed get() = precise || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    override val enabled get() = LocationManagerCompat.isLocationEnabled(manager)

    @SuppressLint("MissingPermission") // checked through [allowed]
    override suspend fun current(): Fix? {
        if (!allowed) return null
        return try {
            val providers = buildList {
                if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                if (precise) add(LocationManager.GPS_PROVIDER)
            }.filter { manager.allProviders.contains(it) && manager.isProviderEnabled(it) }
            val recent = providers.mapNotNull { manager.getLastKnownLocation(it) }.filter { it.ageMs() < RECENT_MS && it.accuracy <= GOOD_M }.minByOrNull { it.accuracy }
            (recent ?: withTimeoutOrNull(TIMEOUT_MS) { best(providers) })?.let {
                Fix(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy.toDouble() else null, !precise)
            }
        } catch (e: SecurityException) { null } // taken back in the meantime
    }

    private fun Location.ageMs() = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000

    /** Asks every provider at once and takes the first good answer, else the best of them. */
    private suspend fun best(providers: List<String>): Location? = coroutineScope {
        if (providers.isEmpty()) return@coroutineScope null
        val answers = kotlinx.coroutines.channels.Channel<Location?>(providers.size)
        val jobs = providers.map { p -> launch { answers.send(one(p)) } }
        var best: Location? = null
        for (i in providers.indices) {
            val l = answers.receive() ?: continue
            if (best == null || l.accuracy < best.accuracy) best = l
            if (l.accuracy <= GOOD_M) break
        }
        jobs.forEach { it.cancel() }
        best
    }

    @SuppressLint("MissingPermission")
    private suspend fun one(provider: String): Location? = suspendCancellableCoroutine { c ->
        val signal = CancellationSignal()
        c.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context)) { if (c.isActive) c.resume(it) }
    }

    private companion object {
        const val RECENT_MS = 60_000L
        const val GOOD_M = 100f
        const val TIMEOUT_MS = 25_000L
    }
}

/**
 * Finds the position for the record being written. It belongs to the app and not to the form, so a
 * record can be saved at once and get its position a moment later; [stop] ends it when the app leaves
 * the screen, so nothing is ever read in the background.
 */
class LocationCapture(private val scope: CoroutineScope, private val source: PositionSource) {
    private var running: Deferred<Fix?>? = null

    @Synchronized
    fun start(): Deferred<Fix?> {
        running?.cancel()
        return scope.async { runCatching { source.current() }.getOrNull() }.also { running = it }
    }

    @Synchronized
    fun stop() { running?.cancel(); running = null }
}
