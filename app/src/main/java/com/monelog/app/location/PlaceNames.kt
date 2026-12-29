package com.monelog.app.location

/**
 * Turns the parts of an address, as Android's lookup returns them, into a region and city that are
 * spelled the same way every time. The lookup is asked for English, but it still mixes languages and
 * often adds the local word for province, district or city, which is taken off here.
 */
object PlaceNames {
    /** [adminArea], [subAdminArea] and [locality] as in android.location.Address. */
    fun place(countryCode: String?, adminArea: String?, subAdminArea: String?, locality: String?): Place {
        fun String?.tidy() = this?.trim()?.takeIf { it.isNotEmpty() }
        val cc = countryCode.tidy()?.uppercase() ?: return Place(null)
        val town = locality.tidy()?.takeUnless { t -> minorPrefixes.any(t::startsWith) || t.endsWith(" Village") }
        val minorTown = locality.tidy()?.takeIf { town == null }?.let(::strip)
        val district = subAdminArea.tidy()?.let(::strip)
        // Some countries call the district around a regional capital "capital" plus its name.
        val capital = district?.let { d -> capitals.firstNotNullOfOrNull { p -> d.removePrefix(p).takeIf { it != d } } }
        val city = when {
            capital != null -> capital
            town != null -> town.withoutPrefix(townPrefixes + capitals)
            // A district written in another script whose main village is known in English.
            district != null && !isLatin(district) && minorTown != null && isLatin(minorTown) -> minorTown
            else -> district ?: minorTown
        }
        return Place(cc, adminArea.tidy()?.let(::strip)?.let(::english), city?.trim()?.let(::english))
    }

    fun isLatin(s: String) = s.none { it.isLetter() && Character.UnicodeScript.of(it.code) !in latin }
    private val latin = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED)

    private fun english(s: String) = english[s] ?: s
    private fun String.withoutPrefix(prefixes: List<String>) = prefixes.firstOrNull(::startsWith)?.let(::removePrefix) ?: this
    private fun strip(s: String): String {
        val t = s.withoutPrefix(areaPrefixes + townPrefixes + minorPrefixes)
        return (suffixes.firstOrNull(t::endsWith)?.let(t::removeSuffix) ?: t).trim()
    }

    private val capitals = listOf("Mueang ", "Muang ", "เมือง")
    /** Words for areas smaller than a town. */
    private val minorPrefixes = listOf("Tambon ", "Khwaeng ", "Kecamatan ", "Kelurahan ", "Phường ", "Xã ", "ตำบล", "แขวง")
    private val townPrefixes = listOf("Kota ", "Krong ", "Thành phố ", "Thị xã ", "City of ", "Hlavní město ")
    private val areaPrefixes = listOf(
        "Chang Wat ", "Amphoe ", "Khet ", "จังหวัด", "อำเภอ", "เขต", "Provinsi ", "Kabupaten ", "Tỉnh ", "Quận ", "Huyện ",
        "Wilayah Persekutuan ", "Województwo ", "Powiat ", "Comunidad de ", "Città metropolitana di ", "Provincia di ", "Provincia de ",
        "County ", "Greater ",
    )
    private val suffixes = listOf(" District", " Province", " Prefecture", " Governorate", " Regency", " Region", " Municipality", " Council", " Shi", " Sheng", " Qu")

    /** Well-known places the lookup gives in the local language. */
    private val english = mapOf(
        "Krung Thep Maha Nakhon" to "Bangkok", "Hà Nội" to "Hanoi", "Hồ Chí Minh" to "Ho Chi Minh City", "Shang Hai" to "Shanghai", "Bei Jing" to "Beijing",
        "İstanbul" to "Istanbul", "T'bilisi" to "Tbilisi", "Athina" to "Athens", "Genève" to "Geneva", "Zürich" to "Zurich", "München" to "Munich",
        "Köln" to "Cologne", "Bayern" to "Bavaria", "Wien" to "Vienna", "Roma" to "Rome", "Roma Capitale" to "Rome", "Milano" to "Milan", "Firenze" to "Florence",
        "Venezia" to "Venice", "Napoli" to "Naples", "Torino" to "Turin", "Lisboa" to "Lisbon", "Sevilla" to "Seville", "Praha" to "Prague",
        "Warszawa" to "Warsaw", "Kraków" to "Krakow", "Bruxelles" to "Brussels", "København" to "Copenhagen", "Ciudad de México" to "Mexico City",
    )
}
