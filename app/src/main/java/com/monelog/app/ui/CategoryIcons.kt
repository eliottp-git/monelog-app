package com.monelog.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Icon keys stored on categories. Material icons. */
object CategoryIcons {
    val all: LinkedHashMap<String, ImageVector> = linkedMapOf(
        "food" to Icons.Filled.LunchDining,
        "coffee" to Icons.Filled.LocalCafe,
        "delivery" to Icons.Filled.DeliveryDining,
        "restaurant" to Icons.Filled.Restaurant,
        "cart" to Icons.Filled.ShoppingCart,
        "bag" to Icons.Filled.ShoppingBag,
        "car" to Icons.Filled.DirectionsCar,
        "bus" to Icons.Filled.DirectionsBus,
        "taxi" to Icons.Filled.LocalTaxi,
        "fuel" to Icons.Filled.LocalGasStation,
        "clothing" to Icons.Filled.Checkroom,
        "home" to Icons.Filled.Home,
        "party" to Icons.Filled.Celebration,
        "movie" to Icons.Filled.Movie,
        "gift" to Icons.Filled.CardGiftcard,
        "redeem" to Icons.Filled.Redeem,
        "health" to Icons.Filled.LocalHospital,
        "pharmacy" to Icons.Filled.LocalPharmacy,
        "invest" to Icons.Filled.TrendingUp,
        "flight" to Icons.Filled.Flight,
        "hotel" to Icons.Filled.Hotel,
        "sport" to Icons.Filled.FitnessCenter,
        "phone" to Icons.Filled.PhoneIphone,
        "wifi" to Icons.Filled.Wifi,
        "building" to Icons.Filled.Apartment,
        "salary" to Icons.Filled.Payments,
        "bank" to Icons.Filled.AccountBalance,
        "receipt" to Icons.Filled.ReceiptLong,
        "devices" to Icons.Filled.Devices,
        "sell" to Icons.Filled.Sell,
        "atm" to Icons.Filled.LocalAtm,
        "school" to Icons.Filled.School,
        "work" to Icons.Filled.Work,
        "pets" to Icons.Filled.Pets,
        "donate" to Icons.Filled.VolunteerActivism,
        "beauty" to Icons.Filled.Spa,
        "kids" to Icons.Filled.ChildCare,
        "music" to Icons.Filled.MusicNote,
        "game" to Icons.Filled.SportsEsports,
        "book" to Icons.Filled.MenuBook,
        "bolt" to Icons.Filled.Bolt,
        "water" to Icons.Filled.WaterDrop,
        "savings" to Icons.Filled.Savings,
        "card" to Icons.Filled.CreditCard,
        "other" to Icons.Filled.MoreHoriz,
    )

    fun get(key: String?): ImageVector = all[key] ?: Icons.Filled.Category

    val colors: List<Int> = listOf(
        0xFFE5484D, 0xFFF76B15, 0xFFFFB224, 0xFF46A758, 0xFF12A594, 0xFF0090FF,
        0xFF3E63DD, 0xFF8E4EC6, 0xFFD6409F, 0xFFE93D82, 0xFFAD7F58, 0xFF8B8D98,
    ).map { it.toInt() }

    /** Icon and colour for a category name, from common keywords. */
    fun guess(name: String, isIncome: Boolean): Pair<String, Int> {
        val n = name.lowercase()
        val c = colors
        return when {
            n == "food" -> "food" to c[0]
            "coffee" in n -> "coffee" to c[10]
            "deliver" in n -> "delivery" to c[1]
            "restaurant" in n -> "restaurant" to c[1]
            "supermarket" in n || "grocer" in n -> "cart" to c[3]
            "shop" in n -> "bag" to c[1]
            "transport" in n -> "car" to c[5]
            "fuel" in n -> "fuel" to c[5]
            "cloth" in n -> "clothing" to c[6]
            "house" in n || "home" in n -> "home" to c[11]
            "entertain" in n -> "party" to c[9]
            "gift" in n -> "gift" to c[8]
            "health" in n -> "health" to c[0]
            "invest" in n -> "invest" to c[3]
            "travel" in n -> "flight" to c[4]
            "sport" in n -> "sport" to c[4]
            "communic" in n -> "phone" to c[6]
            "rental" in n -> "building" to c[4]
            "salary" in n -> "salary" to c[3]
            "fee" in n -> "receipt" to c[11]
            "electronic" in n -> "devices" to c[7]
            "atm" in n -> "atm" to c[3]
            "educat" in n -> "school" to c[5]
            "work" in n -> "work" to c[10]
            "pet" in n -> "pets" to c[10]
            "donat" in n -> "donate" to c[9]
            else -> "other" to (if (isIncome) c[3] else c[11])
        }
    }
}
