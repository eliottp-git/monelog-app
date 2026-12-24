package com.monelog.app.ui.edit

import com.monelog.app.search.TextFold

/** Text filter of the category picker: ignores case and accents, and matches anywhere in the name. */
object CategorySearch {
    fun matches(name: String, query: String): Boolean = TextFold.fold(name).contains(TextFold.fold(query))
}
