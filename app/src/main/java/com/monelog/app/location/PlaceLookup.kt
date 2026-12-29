package com.monelog.app.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A place found by name. */
data class FoundPlace(val title: String, val details: String, val latitude: Double, val longitude: Double, val place: Place, val approximate: Boolean)

/** Looks up places. Both throw [IOException] when the phone can't look anything up right now. */
interface PlaceLookup {
    /** The place at a position; one with no country when there is nothing to name, such as at sea. */
    suspend fun nameOf(latitude: Double, longitude: Double): Place
    suspend fun search(text: String): List<FoundPlace>
}

/**
 * Android's own lookup. The phone passes the position or the text to the service it came with, which on
 * most phones is Google's. Nothing else about a record is sent.
 */
class AndroidPlaceLookup(private val context: Context) : PlaceLookup {
    private val english = ConcurrentHashMap<String, String>()

    private fun geocoder(): Geocoder {
        if (!Geocoder.isPresent()) throw IOException("This phone has no place lookup")
        return Geocoder(context, Locale.ENGLISH)
    }

    // The newer calls with a listener need Android 13; these do the same on every version.
    @Suppress("DEPRECATION")
    override suspend fun nameOf(latitude: Double, longitude: Double): Place = withContext(Dispatchers.IO) {
        val a = geocoder().getFromLocation(latitude, longitude, 1)?.firstOrNull() ?: return@withContext Place(null)
        inEnglish(a.place())
    }

    @Suppress("DEPRECATION")
    override suspend fun search(text: String): List<FoundPlace> = withContext(Dispatchers.IO) {
        geocoder().getFromLocationName(text, 6).orEmpty().filter { it.hasLatitude() && it.hasLongitude() }.map { a ->
            val p = inEnglish(a.place())
            val title = a.featureName?.takeIf { f -> f.any(Char::isLetter) } ?: a.thoroughfare ?: a.getAddressLine(0) ?: p.label
            // A whole town, region or country rather than a spot in it.
            val whole = a.thoroughfare == null && a.premises == null && a.subThoroughfare == null &&
                a.featureName in listOf(a.locality, a.subAdminArea, a.adminArea, a.countryName, a.subLocality, null)
            FoundPlace(title, p.label, a.latitude, a.longitude, p, whole)
        }.distinctBy { it.title to it.details }
    }

    private fun Address.place() = PlaceNames.place(countryCode, adminArea, subAdminArea, locality)

    /** Asked by its own name, the lookup gives the English one for places it otherwise names in another script. */
    private fun inEnglish(p: Place): Place {
        fun Place.fits() = countryCode == p.countryCode
        return p.copy(
            region = p.region?.let { r -> english(r, p) { it.takeIf { it.fits() }?.region } },
            city = p.city?.let { c -> english(c, p) { it.takeIf { it.fits() }?.city } },
        )
    }

    @Suppress("DEPRECATION")
    private fun english(name: String, p: Place, pick: (Place) -> String?): String {
        if (PlaceNames.isLatin(name)) return name
        return english.getOrPut("${p.countryCode}/$name") {
            geocoder().getFromLocationName(name, 3).orEmpty().firstNotNullOfOrNull { a -> pick(a.place())?.takeIf(PlaceNames::isLatin) } ?: name
        }
    }
}
