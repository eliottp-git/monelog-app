package com.monelog.app.ui.edit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategorySearchTest {
    @Test fun emptyQueryShowsEverything() {
        assertTrue(CategorySearch.matches("Groceries", ""))
        assertTrue(CategorySearch.matches("Groceries", "  "))
    }

    @Test fun matchesAnywhereIgnoringCaseAndSpaces() {
        assertTrue(CategorySearch.matches("Public transport", " TRANS "))
        assertFalse(CategorySearch.matches("Groceries", "rent"))
    }

    @Test fun ignoresAccentsBothWays() {
        assertTrue(CategorySearch.matches("Café", "cafe"))
        assertTrue(CategorySearch.matches("Cafe", "café"))
    }
}
