package com.monelog.app

import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.monelog.app.ui.analytics.AnalyticsScreen
import com.monelog.app.ui.analytics.AnalyticsViewModel
import com.monelog.app.ui.calendar.CalendarScreen
import com.monelog.app.ui.calendar.CalendarViewModel
import com.monelog.app.ui.categories.CategoriesScreen
import com.monelog.app.ui.categories.EditCategoryScreen
import com.monelog.app.ui.details.DetailsScreen
import com.monelog.app.ui.edit.EditTransactionScreen
import com.monelog.app.ui.search.SearchScreen
import com.monelog.app.ui.search.SearchViewModel
import com.monelog.app.ui.settings.SettingsScreen
import com.monelog.app.ui.theme.Bg
import com.monelog.app.ui.theme.MonelogTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Bg.toArgb()),
        )
        val services = (application as MonelogApp).services
        setContent {
            MonelogTheme {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "calendar") {
                    composable("calendar") {
                        val vm: CalendarViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = CalendarViewModel(services) as T
                        })
                        CalendarScreen(
                            services, vm,
                            onOpenSettings = { nav.navigate("settings") },
                            onOpenAnalytics = { nav.navigate("analytics") },
                            onOpenSearch = { nav.navigate("search") },
                            onAdd = { income, cat -> nav.navigate("edit?income=$income" + (cat?.let { "&category=$it" } ?: "")) },
                            onOpen = { nav.navigate("details/$it") },
                        )
                    }
                    composable(
                        "edit?id={id}&income={income}&category={category}",
                        arguments = listOf(
                            navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("income") { type = NavType.BoolType; defaultValue = false },
                            navArgument("category") { type = NavType.StringType; nullable = true; defaultValue = null },
                        ),
                    ) { e ->
                        EditTransactionScreen(
                            services,
                            id = e.arguments?.getString("id"),
                            startIncome = e.arguments?.getBoolean("income") ?: false,
                            presetCategoryId = e.arguments?.getString("category"),
                            onDone = { nav.popBackStack() },
                        )
                    }
                    composable("details/{id}") { e ->
                        val id = e.arguments?.getString("id")!!
                        DetailsScreen(services, id, onBack = { nav.popBackStack() }, onEdit = { nav.navigate("edit?id=$id") })
                    }
                    composable("analytics") {
                        val avm: AnalyticsViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = AnalyticsViewModel(services) as T
                        })
                        AnalyticsScreen(avm, onBack = { nav.popBackStack() })
                    }
                    composable("search") {
                        val svm: SearchViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchViewModel(services) as T
                        })
                        SearchScreen(svm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("details/$it") })
                    }
                    composable("settings") {
                        SettingsScreen(services, onBack = { nav.popBackStack() }, onCategories = { nav.navigate("categories") })
                    }
                    composable("categories") {
                        CategoriesScreen(services, onBack = { nav.popBackStack() }, onEdit = { id, income ->
                            nav.navigate("category?income=$income" + (id?.let { "&id=$it" } ?: ""))
                        })
                    }
                    composable(
                        "category?id={id}&income={income}",
                        arguments = listOf(
                            navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("income") { type = NavType.BoolType; defaultValue = false },
                        ),
                    ) { e ->
                        EditCategoryScreen(services, e.arguments?.getString("id"), e.arguments?.getBoolean("income") ?: false, onDone = { nav.popBackStack() })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val services = (application as MonelogApp).services
        // A new day may have brought recurring occurrences due.
        services.scope.launch { services.repo.materializeDue() }
        services.scheduler.requestSync(1)
    }
}
