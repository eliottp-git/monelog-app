package com.monelog.app

import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.monelog.app.search.TransactionQuery
import com.monelog.app.ui.analytics.AnalyticsScreen
import com.monelog.app.ui.analytics.AnalyticsViewModel
import com.monelog.app.ui.analytics.CategoryFilter
import com.monelog.app.ui.analytics.Filters
import com.monelog.app.ui.analytics.NO_CATEGORY
import com.monelog.app.ui.analytics.Period
import com.monelog.app.ui.analytics.analyticsFilters
import com.monelog.app.ui.analytics.opensOnIncome
import com.monelog.app.ui.assistant.AssistantSettingsScreen
import com.monelog.app.ui.assistant.ChatScreen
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
import com.monelog.app.ui.location.LocationQuestion
import com.monelog.app.ui.theme.MonelogTheme
import java.time.LocalDate
import java.time.YearMonth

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
                LocationQuestion(services)
                NavHost(nav, startDestination = "calendar") {
                    composable("calendar") {
                        val vm: CalendarViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = CalendarViewModel(services) as T
                        })
                        CalendarScreen(
                            services, vm,
                            onOpenSettings = { nav.navigate("settings") },
                            onOpenAnalytics = { nav.navigate("analytics?month=$it") { launchSingleTop = true } },
                            onOpenCategory = { row ->
                                // A record that is still to come would be missing if only past ones counted.
                                nav.navigate("analytics?month=${YearMonth.from(row.date)}&category=${Uri.encode(row.category?.id ?: NO_CATEGORY)}" +
                                    "&upcoming=${row.date.isAfter(LocalDate.now())}") { launchSingleTop = true }
                            },
                            onOpenSearch = { nav.navigate("search") },
                            onOpenAssistant = { nav.navigate("assistant") { launchSingleTop = true } },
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
                    composable(
                        "analytics?month={month}&category={category}&upcoming={upcoming}&query={query}",
                        arguments = listOf(
                            navArgument("month") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("category") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("upcoming") { type = NavType.BoolType; defaultValue = false },
                            // A TransactionQuery as JSON, instead of the others.
                            navArgument("query") { type = NavType.StringType; nullable = true; defaultValue = null },
                        ),
                        enterTransition = { slideInVertically { it / 8 } + fadeIn() },
                        popExitTransition = { slideOutVertically { it / 8 } + fadeOut() },
                    ) { e ->
                        val query = e.arguments?.getString("query")?.let(TransactionQuery::fromJson)
                        val initial = query?.let { analyticsFilters(it, LocalDate.now()) } ?: Filters(
                            period = Period.Month(e.arguments?.getString("month")?.let(YearMonth::parse) ?: YearMonth.now()),
                            categories = e.arguments?.getString("category")?.let(CategoryFilter::only) ?: CategoryFilter.All,
                            includeUpcoming = e.arguments?.getBoolean("upcoming") ?: false,
                        )
                        val avm: AnalyticsViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = AnalyticsViewModel(services.repo, services.fx, services.prefs, initial) as T
                        })
                        AnalyticsScreen(avm, startIncome = query?.opensOnIncome ?: false, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("details/$it") })
                    }
                    composable("search") {
                        val svm: SearchViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchViewModel(services) as T
                        })
                        SearchScreen(services, svm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("details/$it") })
                    }
                    composable("settings") {
                        SettingsScreen(services, onBack = { nav.popBackStack() }, onCategories = { nav.navigate("categories") }, onAssistant = { nav.navigate("assistant-settings") })
                    }
                    composable("assistant") {
                        ChatScreen(services, onBack = { nav.popBackStack() }, onSetup = { nav.navigate("assistant-settings") { launchSingleTop = true } },
                            onOpen = { nav.navigate("details/$it") }, onAnalytics = { nav.navigate("analytics?query=${Uri.encode(it.toJson())}") })
                    }
                    composable("assistant-settings") { AssistantSettingsScreen(services, onBack = { nav.popBackStack() }) }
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

    override fun onStop() {
        super.onStop()
        // The position is only ever read while the app is on screen.
        if (!isChangingConfigurations) (application as MonelogApp).services.capture.stop()
    }

    override fun onResume() {
        super.onResume()
        val services = (application as MonelogApp).services
        // A new day may have brought recurring occurrences due.
        services.scope.launch { services.repo.materializeDue(); services.repo.nameLocations() }
        services.scheduler.requestSync(1)
    }
}
