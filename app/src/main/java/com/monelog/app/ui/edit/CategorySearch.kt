package com.monelog.app.ui.edit

import java.text.Normalizer
import java.util.Locale

/** Text filter of the category picker: ignores case and accents, and matches anywhere in the name. */
object CategorySearch {
    private val accents = Regex("\\p{Mn}+")

    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(accents, "").lowercase(Locale.ROOT).trim()

    fun matches(name: String, query: String): Boolean = fold(name).contains(fold(query))
}
