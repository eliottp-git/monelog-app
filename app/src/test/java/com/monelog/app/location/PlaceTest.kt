package com.monelog.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.monelog.app.ui.location.togglePlace

class PlaceTest {
    private val granada = Place("ES", "Andalusia", "Granada")
    private val seville = Place("ES", "Andalusia", "Seville")
    private val madrid = Place("ES", "Madrid", "Madrid")
    private val kyoto = Place("JP", "Kyoto", "Kyoto")

    @Test fun addressPartsBecomeOneSpelling() {
        assertEquals(Place("JP", "Kyoto", "Kyoto"), PlaceNames.place("jp", "Kyoto Prefecture", null, "Kyoto"))
        assertEquals(Place("DE", "Bavaria", "Munich"), PlaceNames.place("DE", "Bayern", "München", "München"))
        assertEquals(Place("ID", "Bali", "Badung"), PlaceNames.place("ID", "Provinsi Bali", "Kabupaten Badung", "Kecamatan Kuta"))
        assertEquals(Place("CZ", "Prague", "Prague"), PlaceNames.place("CZ", "Hlavní město Praha", null, "Praha"))
        assertEquals(Place(null), PlaceNames.place(null, null, null, null))
        assertEquals(Place("IS"), PlaceNames.place("IS", " ", null, ""))
    }

    @Test fun labelsDoNotRepeatACityThatIsItsOwnRegion() {
        assertEquals("Granada, Andalusia, Spain", granada.label)
        assertEquals("Kyoto, Japan", kyoto.label)
        assertEquals(Place.UNNAMED, Place(null).label)
    }

    @Test fun filtersMatchCountryRegionCityAndNoLocation() {
        assertTrue(PlaceKey.matches(emptySet(), null))
        assertTrue(PlaceKey.matches(setOf("ES"), granada))
        assertTrue(PlaceKey.matches(setOf("ES/andalusia"), granada))
        assertTrue(PlaceKey.matches(setOf("ES/andalusia/granada"), granada.copy(city = "GRANADA")))
        assertFalse(PlaceKey.matches(setOf("ES/andalusia/granada"), seville))
        assertFalse(PlaceKey.matches(setOf("ES"), null))
        assertTrue(PlaceKey.matches(setOf("none"), null))
        assertTrue(PlaceKey.matches(setOf("unnamed"), Place(null)))
        assertFalse(PlaceKey.matches(setOf("none"), Place(null)))
    }

    @Test fun treeCountsRecordsAtEveryLevel() {
        val t = placeTree(listOf(granada, granada, seville, madrid, kyoto, null, null, Place(null)))
        assertEquals(listOf("Spain 4", "Japan 1", "Unnamed place 1", "No Location 2"), t.map { "${it.name} ${it.count}" })
        assertEquals(listOf("Andalusia 3", "Madrid 1"), t[0].children.map { "${it.name} ${it.count}" })
        assertEquals(listOf("Granada 2", "Seville 1"), t[0].children[0].children.map { "${it.name} ${it.count}" })
        assertTrue("a city that is its region needs no second level", t[0].children[1].children.isEmpty())
        assertEquals("Granada", placesLabel(setOf("ES/andalusia/granada"), t))
        assertEquals("2 Places", placesLabel(setOf("ES", "none"), t))
    }

    @Test fun pickingAPlaceTakesInWhatIsInsideAndNarrowsWhatIsAround() {
        val spain = placeTree(listOf(granada, seville, madrid))[0]
        val andalusia = spain.children.first { it.name == "Andalusia" }
        val city = andalusia.children.first { it.name == "Granada" }
        val one = togglePlace(emptySet(), city, listOf(spain.key, andalusia.key))
        assertEquals(setOf(city.key), one)
        assertEquals(setOf("ES"), togglePlace(one, spain, emptyList()))
        assertEquals(setOf(city.key), togglePlace(setOf("ES"), city, listOf(spain.key, andalusia.key)))
        assertEquals(emptySet<String>(), togglePlace(setOf("ES"), spain, emptyList()))
    }
}
