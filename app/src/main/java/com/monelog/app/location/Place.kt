package com.monelog.app.location

import com.monelog.app.search.TextFold
import java.util.Locale

/** The named place a location is in. Any part can be missing. */
data class Place(val countryCode: String?, val region: String? = null, val city: String? = null) {
    val country: String? get() = countryCode?.let { countryName(it) }

    /** "Granada, Andalusia, Spain", without repeating a city that is its own region. */
    val label: String get() = parts(city, region, country)
    /** "Granada, Spain" */
    val short: String get() = parts(city ?: region, country)

    private fun parts(vararg p: String?) = p.filterNotNull().distinctBy { PlaceKey.fold(it) }.joinToString(", ").ifEmpty { UNNAMED }

    companion object {
        const val UNNAMED = "Unnamed place"
        fun countryName(code: String): String = Locale("", code).getDisplayCountry(Locale.ENGLISH).ifEmpty { code }
    }
}

/**
 * A country, a region or a city as text, for filters: "ES", "ES/andalusia", "ES/andalusia/granada". Names are
 * compared without case, accents, spaces or hyphens, as lookups don't always spell them the same way.
 */
object PlaceKey {
    /** Stands for records without a location. */
    const val NO_LOCATION = "none"
    /** Stands for records with a location that has no name (yet), such as one out at sea. */
    const val UNNAMED = "unnamed"

    fun fold(name: String) = TextFold.fold(name).filter { it.isLetterOrDigit() || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }

    fun country(p: Place) = p.countryCode?.uppercase(Locale.ROOT) ?: UNNAMED
    fun region(p: Place) = country(p) + "/" + fold(p.region.orEmpty())
    fun city(p: Place) = region(p) + "/" + fold(p.city.orEmpty())

    /** Every key a record matches: its country, its region and its city. */
    fun of(p: Place?): List<String> = when {
        p == null -> listOf(NO_LOCATION)
        p.countryCode == null -> listOf(UNNAMED)
        else -> listOf(country(p), region(p), city(p))
    }

    /** Whether a record in [p] (null = no location) passes a filter; an empty one lets everything through. */
    fun matches(filter: Set<String>, p: Place?) = filter.isEmpty() || of(p).any { it in filter }
}

/** A country, region or city that records are in, with the ones inside it. */
data class PlaceNode(val key: String, val name: String, val count: Int, val children: List<PlaceNode> = emptyList())

/** The places records are in, as countries, regions and cities, the ones with most records first. */
fun placeTree(places: List<Place?>): List<PlaceNode> {
    fun List<PlaceNode>.sorted() = sortedWith(compareByDescending<PlaceNode> { it.count }.thenBy { it.name })
    fun name(of: List<Place>, part: (Place) -> String?) = of.mapNotNull(part).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val (named, rest) = places.partition { it?.countryCode != null }
    val countries = named.filterNotNull().groupBy(PlaceKey::country).map { (ck, inCountry) ->
        val regions = inCountry.groupBy(PlaceKey::region).map { (rk, inRegion) ->
            val cities = inRegion.filter { it.city != null }.groupBy(PlaceKey::city)
                .map { (k, v) -> PlaceNode(k, name(v) { it.city }!!, v.size) }.sorted()
            val region = name(inRegion) { it.region }
            // A city that is its own region (Berlin, Singapore) needs no second level.
            val only = cities.singleOrNull()
            when {
                region == null -> cities
                only != null && only.count == inRegion.size && PlaceKey.fold(only.name) == PlaceKey.fold(region) -> listOf(PlaceNode(rk, region, inRegion.size))
                else -> listOf(PlaceNode(rk, region, inRegion.size, cities))
            }
        }.flatten().sorted()
        PlaceNode(ck, Place.countryName(ck), inCountry.size, regions)
    }.sorted()
    val none = rest.count { it == null }
    val unnamed = rest.size - none
    return countries +
        listOfNotNull(PlaceNode(PlaceKey.UNNAMED, Place.UNNAMED, unnamed).takeIf { unnamed > 0 }, PlaceNode(PlaceKey.NO_LOCATION, "No Location", none).takeIf { none > 0 })
}

/** The name of a filter key, from the places records are in. */
fun List<PlaceNode>.nameOf(key: String): String? = firstNotNullOfOrNull { n -> if (n.key == key) n.name else n.children.nameOf(key) }

/** "Granada", or "3 Places". */
fun placesLabel(keys: Set<String>, tree: List<PlaceNode>): String {
    val one = keys.singleOrNull() ?: return "${keys.size} Places"
    return when (one) {
        PlaceKey.NO_LOCATION -> "No Location"
        PlaceKey.UNNAMED -> Place.UNNAMED
        else -> tree.nameOf(one) ?: "1 Place"
    }
}
