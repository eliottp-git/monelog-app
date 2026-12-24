package com.monelog.app.search

import java.text.Normalizer
import java.util.Locale

/** How text is compared everywhere in the app: ignoring case, accents and extra spaces. */
object TextFold {
    // Only the marks added to Latin, Greek and Cyrillic letters. Scripts whose vowels are marks of
    // their own (Hindi, Hebrew points, ...) keep them, as dropping those would change the word.
    private val accents = Regex("[\\u0300-\\u036F]+")
    private val spaces = Regex("\\s+")

    fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKD).replace(accents, "").lowercase(Locale.ROOT).replace(spaces, " ").trim()
}
