package com.monelog.app.data

import com.monelog.app.ui.CategoryIcons
import java.util.UUID

/**
 * Starter categories for a fresh install that has no categories at all (no imported history,
 * nothing in the cloud). They stay local until the first sync, which uploads them to a new account
 * but drops the unused ones if the account already has categories, so no duplicates are left behind.
 */
object DefaultCategories {
    private val expenses = listOf(
        "Food" to "food", "Transport" to "car", "Restaurant" to "restaurant", "Coffee" to "coffee",
        "Health" to "health", "House" to "home", "Supermarket" to "cart", "Entertainment" to "party",
        "Travel" to "flight", "Sport" to "sport", "Clothing" to "clothing", "Communications" to "phone",
        "Electronics" to "devices", "ATM" to "atm", "Education" to "school", "Fuel" to "fuel",
        "Work" to "work", "Gifts" to "gift", "Donation" to "donate", "Other" to "other",
    )
    private val income = listOf(
        "Salary" to "salary", "Investment" to "invest", "Rental Income" to "building",
        "Gifts" to "gift", "Food" to "food", "Other" to "other",
    )

    fun build(): List<CategoryEntity> =
        expenses.mapIndexed { i, (n, icon) -> make(n, icon, false, i) } + income.mapIndexed { i, (n, icon) -> make(n, icon, true, i) }

    private fun make(name: String, icon: String, isIncome: Boolean, position: Int) = CategoryEntity(
        id = UUID.nameUUIDFromBytes("monelog-default:${if (isIncome) "i" else "e"}:$name".toByteArray()).toString(),
        name = name, icon = icon, color = CategoryIcons.guess(name, isIncome).second,
        isIncome = isIncome, position = position,
    )
}
