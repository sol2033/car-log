package com.carlog.presentation.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.carlog.presentation.screens.accidents.AccidentDetailScreen
import com.carlog.presentation.screens.accidents.AccidentsScreen
import com.carlog.presentation.screens.accidents.AddAccidentScreen
import com.carlog.presentation.screens.breakdowns.AddBreakdownScreen
import com.carlog.presentation.screens.breakdowns.BreakdownDetailScreen
import com.carlog.presentation.screens.breakdowns.BreakdownsScreen
import com.carlog.presentation.screens.car.AddCarScreen
import com.carlog.presentation.screens.cardetail.CarDetailScreen
import com.carlog.presentation.screens.consumables.AddConsumableScreen
import com.carlog.presentation.screens.consumables.CategoryHistoryScreen
import com.carlog.presentation.screens.consumables.ConsumableDetailScreen
import com.carlog.presentation.screens.consumables.ConsumablesHistoryScreen
import com.carlog.presentation.screens.consumables.ConsumablesScreen
import com.carlog.presentation.screens.consumables.ConsumablesSettingsScreen
import com.carlog.presentation.screens.home.CarListScreen
import com.carlog.presentation.screens.parts.AddPartScreen
import com.carlog.presentation.screens.parts.PartDetailScreen
import com.carlog.presentation.screens.parts.PartsScreen

// Легковесные анимации для навигации
private const val ANIMATION_DURATION = 250

private fun enterTransition() = fadeIn(animationSpec = tween(ANIMATION_DURATION))

private fun exitTransition() = fadeOut(animationSpec = tween(ANIMATION_DURATION))

@Composable
fun NavGraph(
    navController: NavHostController = rememberNavController(),
    startDestination: String = Screen.CarList.route
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { enterTransition() },
        exitTransition = { exitTransition() },
        popEnterTransition = { enterTransition() },
        popExitTransition = { exitTransition() }
    ) {
        // Language Selection Screen (First Launch)
        composable(route = Screen.LanguageSelection.route) { backStackEntry ->
            com.carlog.presentation.screens.language.LanguageSelectionScreen(
                onLanguageSelected = {
                    navController.navigateFrom(backStackEntry, Screen.Welcome.route) {
                        popUpTo(Screen.LanguageSelection.route) { inclusive = true }
                    }
                }
            )
        }
        
        // Welcome Screen (First Launch)
        composable(route = Screen.Welcome.route) { backStackEntry ->
            com.carlog.presentation.screens.welcome.WelcomeScreen(
                onSkip = {
                    navController.navigateFrom(backStackEntry, Screen.CarList.route) {
                        popUpTo(Screen.Welcome.route) { inclusive = true }
                    }
                },
                onReadInfo = {
                    navController.navigateFrom(backStackEntry, "${Screen.AppInfo.route}?firstTime=true") {
                        popUpTo(Screen.Welcome.route) { inclusive = true }
                    }
                }
            )
        }
        
        // App Info Screen
        composable(
            route = Screen.AppInfo.route + "?firstTime={firstTime}",
            arguments = listOf(
                navArgument("firstTime") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val isFirstTime = backStackEntry.arguments?.getBoolean("firstTime") ?: false
            com.carlog.presentation.screens.info.AppInfoScreen(
                isFirstTime = isFirstTime,
                onNavigateBack = {
                    navController.leaveAppInfo(backStackEntry, isFirstTime)
                }
            )
        }
        
        // Car List Screen
        composable(route = Screen.CarList.route) { backStackEntry ->
            CarListScreen(
                onCarClick = { carId ->
                    navController.navigateFrom(backStackEntry, Screen.CarDetail.createRoute(carId))
                },
                onAddCarClick = {
                    navController.navigateFrom(backStackEntry, Screen.AddCar.route)
                },
                onBackupClick = {
                    navController.navigateFrom(backStackEntry, Screen.Backup.route)
                },
                onSettingsClick = {
                    navController.navigateFrom(backStackEntry, Screen.Settings.route)
                },
                onInfoClick = {
                    navController.navigateFrom(backStackEntry, Screen.AppInfo.route)
                }
            )
        }
        
        // Add Car Screen
        composable(route = Screen.AddCar.route) { backStackEntry ->
            AddCarScreen(
                onNavigateBack = {
                    navController.popFrom(backStackEntry)
                }
            )
        }
        
        // Car Detail Screen
        composable(
            route = Screen.CarDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            CarDetailScreen(
                carId = carId,
                onNavigateBack = {
                    navController.popFrom(backStackEntry)
                },
                onNavigateToEdit = { id ->
                    navController.navigateFrom(backStackEntry, Screen.EditCar.createRoute(id))
                },
                onNavigateToParts = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Parts.createRoute(id))
                },
                onNavigateToBreakdowns = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Breakdowns.createRoute(id))
                },
                onNavigateToAccidents = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Accidents.createRoute(id))
                },
                onNavigateToConsumables = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Consumables.createRoute(id))
                },
                onNavigateToStatistics = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Statistics.createRoute(id))
                },
                onNavigateToRefuelings = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Refuelings.createRoute(id))
                },
                onNavigateToExpenses = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Expenses.createRoute(id))
                },
                onNavigateToFines = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Fines.createRoute(id))
                },
                onNavigateToDocuments = { id ->
                    navController.navigateFrom(backStackEntry, Screen.Documents.createRoute(id))
                }
            )
        }
        
        // Edit Car Screen
        composable(
            route = Screen.EditCar.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddCarScreen(
                onNavigateBack = {
                    navController.popFrom(backStackEntry)
                }
            )
        }
        
        // Settings Screen
        composable(route = Screen.Settings.route) { backStackEntry ->
            com.carlog.presentation.screens.settings.SettingsScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToDataCheck = { navController.navigateFrom(backStackEntry, Screen.DataCheck.route) },
                onNavigateToDiagnostics = { navController.navigateFrom(backStackEntry, Screen.Diagnostics.route) }
            )
        }

        // Проверка данных: находки и точечные исправления
        composable(route = Screen.Diagnostics.route) { backStackEntry ->
            com.carlog.presentation.screens.diagnostics.DiagnosticsScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }

        composable(route = Screen.DataCheck.route) { backStackEntry ->
            com.carlog.presentation.screens.integrity.DataCheckScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToBackup = { navController.navigateFrom(backStackEntry, Screen.Backup.route) }
            )
        }
        
        // Backup Screen
        composable(route = Screen.Backup.route) { backStackEntry ->
            com.carlog.presentation.screens.backup.BackupScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToRestoreBackup = { navController.navigateFrom(backStackEntry, Screen.RestoreBackup.route) }
            )
        }
        
        // Restore Backup Screen
        composable(route = Screen.RestoreBackup.route) { backStackEntry ->
            com.carlog.presentation.screens.settings.RestoreBackupScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Parts List Screen
        composable(
            route = Screen.Parts.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            PartsScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddPart = { id ->
                    navController.navigateFrom(backStackEntry, Screen.AddPart.createRoute(id))
                },
                onNavigateToPartDetail = { cId, partId ->
                    navController.navigateFrom(backStackEntry, Screen.PartDetail.createRoute(cId, partId))
                }
            )
        }
        
        // Part Detail Screen
        composable(
            route = Screen.PartDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("partId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val partId = backStackEntry.arguments?.getLong("partId") ?: return@composable
            PartDetailScreen(
                carId = carId,
                partId = partId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { cId, pId ->
                    navController.navigateFrom(backStackEntry, Screen.EditPart.createRoute(cId, pId))
                },
                onNavigateToAddPart = { cId ->
                    navController.navigateFrom(backStackEntry, Screen.AddPart.createRoute(cId))
                }
            )
        }
        
        // Add Part Screen
        composable(
            route = Screen.AddPart.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddPartScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Edit Part Screen
        composable(
            route = Screen.EditPart.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("partId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddPartScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Breakdowns List Screen
        composable(
            route = Screen.Breakdowns.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            BreakdownsScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddBreakdown = { id ->
                    navController.navigateFrom(backStackEntry, Screen.AddBreakdown.createRoute(id))
                },
                onNavigateToBreakdownDetail = { cId, breakdownId ->
                    navController.navigateFrom(backStackEntry, Screen.BreakdownDetail.createRoute(cId, breakdownId))
                }
            )
        }
        
        // Breakdown Detail Screen
        composable(
            route = Screen.BreakdownDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("breakdownId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val breakdownId = backStackEntry.arguments?.getLong("breakdownId") ?: return@composable
            BreakdownDetailScreen(
                carId = carId,
                breakdownId = breakdownId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { cId, bId ->
                    navController.navigateFrom(backStackEntry, Screen.EditBreakdown.createRoute(cId, bId))
                }
            )
        }
        
        // Add Breakdown Screen
        composable(
            route = Screen.AddBreakdown.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddBreakdownScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }

        // Edit Breakdown Screen
        composable(
            route = Screen.EditBreakdown.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("breakdownId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddBreakdownScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Accidents List Screen
        composable(
            route = Screen.Accidents.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            AccidentsScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddAccident = { id ->
                    navController.navigateFrom(backStackEntry, Screen.AddAccident.createRoute(id))
                },
                onNavigateToAccidentDetail = { cId, accidentId ->
                    navController.navigateFrom(backStackEntry, Screen.AccidentDetail.createRoute(cId, accidentId))
                }
            )
        }
        
        // Accident Detail Screen
        composable(
            route = Screen.AccidentDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("accidentId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val accidentId = backStackEntry.arguments?.getLong("accidentId") ?: return@composable
            AccidentDetailScreen(
                accidentId = accidentId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { aId ->
                    navController.navigateFrom(backStackEntry, Screen.EditAccident.createRoute(carId, aId))
                }
            )
        }
        
        // Add Accident Screen
        composable(
            route = Screen.AddAccident.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            AddAccidentScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Edit Accident Screen
        composable(
            route = Screen.EditAccident.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("accidentId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val accidentId = backStackEntry.arguments?.getLong("accidentId") ?: return@composable
            AddAccidentScreen(
                accidentId = accidentId,
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Consumables Screen
        composable(
            route = Screen.Consumables.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            ConsumablesScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToConsumableDetail = { consumableId ->
                    navController.navigateFrom(backStackEntry, Screen.ConsumableDetail.createRoute(carId, consumableId))
                },
                onNavigateToAddConsumable = { id, category ->
                    navController.navigateFrom(backStackEntry, Screen.AddConsumable.createRoute(id, category))
                },
                onNavigateToHistory = { id ->
                    navController.navigateFrom(backStackEntry, Screen.ConsumablesHistory.createRoute(id))
                },
                onNavigateToSettings = { id ->
                    navController.navigateFrom(backStackEntry, Screen.ConsumablesSettings.createRoute(id))
                },
                wheelsTile = {
                    com.carlog.presentation.screens.wheels.WheelsTile(
                        viewModel = androidx.hilt.navigation.compose.hiltViewModel(),
                        onOpen = { navController.navigateFrom(backStackEntry, Screen.Wheels.createRoute(carId)) },
                        onEditSet = { setId -> navController.navigateFrom(backStackEntry, Screen.WheelForm.edit(carId, setId)) }
                    )
                }
            )
        }
        
        // Колёса
        composable(
            route = Screen.Wheels.route,
            arguments = listOf(navArgument("carId") { type = NavType.LongType })
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.wheels.WheelsScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onAddSet = { spare -> navController.navigateFrom(backStackEntry, Screen.WheelForm.newSet(carId, spare)) },
                onEditSet = { setId -> navController.navigateFrom(backStackEntry, Screen.WheelForm.edit(carId, setId)) },
                onReplace = { setId, kind, position ->
                    navController.navigateFrom(backStackEntry, Screen.WheelForm.replace(carId, setId, kind.name, position?.name))
                },
                onOpenSettings = { navController.navigateFrom(backStackEntry, Screen.Settings.route) }
            )
        }

        composable(
            route = Screen.WheelForm.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("setId") { type = NavType.LongType; defaultValue = -1L },
                navArgument("spare") { type = NavType.BoolType; defaultValue = false },
                navArgument("kind") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("position") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.wheels.WheelFormScreen(onNavigateBack = { navController.popFrom(backStackEntry) })
        }

        // Consumable Detail Screen
        composable(
            route = Screen.ConsumableDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("consumableId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val consumableId = backStackEntry.arguments?.getLong("consumableId") ?: return@composable
            ConsumableDetailScreen(
                carId = carId,
                consumableId = consumableId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { cId, conId ->
                    navController.navigateFrom(backStackEntry, Screen.EditConsumable.createRoute(cId, conId))
                },
                onNavigateToAddConsumable = { cId, category ->
                    navController.navigateFrom(backStackEntry, Screen.AddConsumable.createRoute(cId, category))
                },
                onNavigateToReplacement = { cId, category, date, mileage ->
                    navController.navigateFrom(backStackEntry, Screen.AddConsumable.createReplacementRoute(cId, category, date, mileage))
                },
                oldTires = { old ->
                    com.carlog.presentation.screens.wheels.OldTiresCard(
                        old = old,
                        viewModel = androidx.hilt.navigation.compose.hiltViewModel(),
                        onOpenWheels = { navController.navigateFrom(backStackEntry, Screen.Wheels.createRoute(carId)) },
                        onEditSet = { setId -> navController.navigateFrom(backStackEntry, Screen.WheelForm.edit(carId, setId)) }
                    )
                }
            )
        }
        
        // Add Consumable Screen
        composable(
            route = Screen.AddConsumable.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("category") { 
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                // -1 — не задано: дата «сегодня», пробег — текущий у машины
                navArgument("date") {
                    type = NavType.LongType
                    defaultValue = -1L
                },
                navArgument("mileage") {
                    type = NavType.IntType
                    defaultValue = -1
                }
            )
        ) { backStackEntry ->
            AddConsumableScreen(
                consumableId = null,
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Edit Consumable Screen
        composable(
            route = Screen.EditConsumable.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("consumableId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val consumableId = backStackEntry.arguments?.getLong("consumableId") ?: return@composable
            AddConsumableScreen(
                consumableId = consumableId,
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Consumables History Screen
        composable(
            route = Screen.ConsumablesHistory.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            ConsumablesHistoryScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToCategoryHistory = { id, category ->
                    navController.navigateFrom(backStackEntry, Screen.CategoryHistory.createRoute(id, category))
                }
            )
        }
        
        // Category History Screen
        composable(
            route = Screen.CategoryHistory.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("category") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val encodedCategory = backStackEntry.arguments?.getString("category") ?: return@composable
            val category = java.net.URLDecoder.decode(encodedCategory, "UTF-8")
            CategoryHistoryScreen(
                category = category,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onConsumableClick = { consumableId ->
                    navController.navigateFrom(backStackEntry, Screen.ConsumableDetail.createRoute(carId, consumableId))
                }
            )
        }
        
        // Consumables Settings Screen
        composable(
            route = Screen.ConsumablesSettings.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            ConsumablesSettingsScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Statistics Screen
        composable(
            route = Screen.Statistics.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.statistics.StatisticsScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToBreakdowns = { 
                    navController.navigateFrom(backStackEntry, Screen.Breakdowns.createRoute(carId))
                },
                onNavigateToConsumables = {
                    navController.navigateFrom(backStackEntry, Screen.Consumables.createRoute(carId))
                },
                onNavigateToReport = {
                    navController.navigateFrom(backStackEntry, Screen.ReportExport.createRoute(carId))
                }
            )
        }

        // Отчёт в PDF — вход с экрана статистики
        composable(
            route = Screen.ReportExport.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.report.ReportExportScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Refuelings Screen
        composable(
            route = Screen.Refuelings.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.refuelings.RefuelingsScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddRefueling = { cId, refuelingId ->
                    navController.navigateFrom(backStackEntry, Screen.AddRefueling.createRoute(cId, refuelingId))
                }
            )
        }
        
        // Add/Edit Refueling Screen
        composable(
            route = Screen.AddRefueling.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("refuelingId") { 
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            val refuelingIdString = backStackEntry.arguments?.getString("refuelingId")
            val refuelingId = refuelingIdString?.toLongOrNull()
            com.carlog.presentation.screens.refuelings.AddRefuelingScreen(
                carId = carId,
                refuelingId = refuelingId,
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Expenses Screen
        composable(
            route = Screen.Expenses.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.expenses.ExpensesScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddExpense = { cId, expenseId ->
                    navController.navigateFrom(backStackEntry, Screen.AddExpense.createRoute(cId, expenseId))
                },
                onNavigateToExpenseDetail = { expenseId ->
                    navController.navigateFrom(backStackEntry, Screen.ExpenseDetail.createRoute(expenseId))
                }
            )
        }
        
        // Add/Edit Expense Screen
        composable(
            route = Screen.AddExpense.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("expenseId") { 
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.expenses.AddExpenseScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
        
        // Expense Detail Screen
        composable(
            route = Screen.ExpenseDetail.route,
            arguments = listOf(
                navArgument("expenseId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.expenses.ExpenseDetailScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { cId, eId ->
                    navController.navigateFrom(backStackEntry, Screen.AddExpense.createRoute(cId, eId))
                }
            )
        }

        // Fines Screen
        composable(
            route = Screen.Fines.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.fines.FinesScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToAddFine = { cId, fineId ->
                    navController.navigateFrom(backStackEntry, Screen.AddFine.createRoute(cId, fineId))
                },
                onNavigateToAddTollPayment = { cId, paymentId ->
                    navController.navigateFrom(backStackEntry, Screen.AddTollPayment.createRoute(cId, paymentId))
                }
            )
        }

        // Add/Edit Fine Screen
        composable(
            route = Screen.AddFine.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("fineId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.fines.AddFineScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }

        // Add/Edit Toll Payment Screen
        composable(
            route = Screen.AddTollPayment.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("tollPaymentId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.fines.AddTollPaymentScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }

        // Documents Screen
        composable(
            route = Screen.Documents.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.documents.DocumentsScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToDocumentDetail = { documentId ->
                    navController.navigateFrom(backStackEntry, Screen.DocumentDetail.createRoute(carId, documentId))
                },
                onNavigateToAddDocument = { cId, type ->
                    navController.navigateFrom(backStackEntry, Screen.AddDocument.createRoute(cId, type = type))
                }
            )
        }

        // Document Detail Screen
        composable(
            route = Screen.DocumentDetail.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("documentId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val carId = backStackEntry.arguments?.getLong("carId") ?: return@composable
            com.carlog.presentation.screens.documents.DocumentDetailScreen(
                carId = carId,
                onNavigateBack = { navController.popFrom(backStackEntry) },
                onNavigateToEdit = { cId, dId ->
                    navController.navigateFrom(backStackEntry, Screen.AddDocument.createRoute(cId, documentId = dId))
                },
                onNavigateToRenew = { cId, dId ->
                    navController.navigateFrom(backStackEntry, Screen.AddDocument.createRoute(cId, renewFromId = dId))
                }
            )
        }

        // Add/Edit/Renew Document Screen
        composable(
            route = Screen.AddDocument.route,
            arguments = listOf(
                navArgument("carId") { type = NavType.LongType },
                navArgument("documentId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("renewFromId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("type") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            com.carlog.presentation.screens.documents.AddDocumentScreen(
                onNavigateBack = { navController.popFrom(backStackEntry) }
            )
        }
    }
}
