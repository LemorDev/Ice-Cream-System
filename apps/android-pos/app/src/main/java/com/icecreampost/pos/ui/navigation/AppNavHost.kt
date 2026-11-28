package com.icecreampost.pos.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.icecreampost.pos.ui.PosViewModel
import com.icecreampost.pos.ui.PosUpdateViewModel
import com.icecreampost.pos.ui.screen.activation.ActivationScreen
import com.icecreampost.pos.ui.screen.catalog.ProductCatalogScreen
import com.icecreampost.pos.ui.screen.history.TransactionHistoryScreen
import com.icecreampost.pos.ui.screen.home.HomeScreen
import com.icecreampost.pos.ui.screen.inventory.InventoryScreen
import com.icecreampost.pos.ui.screen.loading.LoadingScreen
import com.icecreampost.pos.ui.screen.login.FingerprintSetupOffer
import com.icecreampost.pos.ui.screen.login.LoginScreen
import com.icecreampost.pos.ui.screen.more.MoreScreen
import com.icecreampost.pos.ui.screen.operations.OperationsScreen
import com.icecreampost.pos.ui.screen.receipt.HistoricalReceiptScreen
import com.icecreampost.pos.ui.screen.receipt.ReceiptScreen
import com.icecreampost.pos.ui.screen.settings.DeviceInformationScreen
import com.icecreampost.pos.ui.screen.settings.PosUpdatesScreen
import com.icecreampost.pos.ui.screen.settings.SettingsScreen
import com.icecreampost.pos.ui.screen.settings.SyncScreen

private const val NAVIGATION_DURATION_MS = 180

@Composable
fun AppNavHost(viewModel: PosViewModel, appUpdates: PosUpdateViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalContext.current.findActivity()
    DisposableEffect(lifecycleOwner, viewModel, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> if (activity?.isChangingConfigurations != true) viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val session by viewModel.session.collectAsStateWithLifecycle()
    val sessionReady by viewModel.sessionReady.collectAsStateWithLifecycle()
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val canCheckForUpdates = session?.isActivated == true && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(canCheckForUpdates) {
        if (canCheckForUpdates) appUpdates.check(automatic = true)
    }
    if (!sessionReady) {
        LoadingScreen()
        return
    }
    val activeSession = session
    val isActivated = activeSession?.isActivated == true
    if (isActivated && activeSession?.transferReady == false) FingerprintSetupOffer(viewModel)
    // Discard saved tab stacks at a session boundary as well as visible routes.
    key(activeSession?.userId, activeSession?.stallId, activeSession?.deviceId, isActivated) {
        val navController = rememberNavController()
        val entry by navController.currentBackStackEntryAsState()
        val currentRoute = entry?.destination?.route
        val businessDay by viewModel.businessDay.collectAsStateWithLifecycle()
        val openDay = businessDay?.takeIf { it.closedAt == null && it.stallId == activeSession?.stallId }
        var focusedDayId by rememberSaveable { mutableStateOf<String?>(null) }
        val isSaleRoute = currentRoute == Routes.CATALOG || currentRoute == Routes.RECEIPT
        val focusedSale = focusedDayId != null && focusedDayId == openDay?.id && isSaleRoute
        val catalogInFocus by rememberUpdatedState(focusedSale)
        val focusableDayId by rememberUpdatedState(openDay?.id)
        val forwardDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1

        LaunchedEffect(businessDay, currentRoute) {
            val leftSale = currentRoute != null && !isSaleRoute
            val dayChanged = businessDay != null && focusedDayId != openDay?.id
            if (leftSale || dayChanged) focusedDayId = null
        }
        DisposableEffect(focusedSale, activity) {
            if (focusedSale && activity != null) {
                val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                val previousBehavior = controller.systemBarsBehavior
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                onDispose {
                    controller.systemBarsBehavior = previousBehavior
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            } else {
                onDispose { }
            }
        }
        val start = when {
            activeSession == null -> Routes.LOGIN
            !isActivated -> Routes.ACTIVATION
            else -> Routes.HOME
        }
        val showNavigation = isActivated && !focusedSale && currentRoute.isPrimaryRoute()
        fun openTab(route: String) {
            val currentTab = navController.currentDestination?.route
            if (!currentTab.isPrimaryRoute() || currentTab == route) return
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        fun openDetail(from: NavBackStackEntry, route: String) {
            if (navController.currentBackStackEntry == from) {
                navController.navigate(route) { launchSingleTop = true }
            }
        }
        fun goBack(from: NavBackStackEntry): Boolean =
            navController.currentBackStackEntry == from && navController.popBackStack()

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (showNavigation) PosNavigationBar(selectedRoute = currentRoute, onNavigate = ::openTab)
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = start,
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                enterTransition = {
                    val fade = fadeIn(tween(NAVIGATION_DURATION_MS))
                    if (isTabChange()) fade else fade + slideInHorizontally(tween(NAVIGATION_DURATION_MS)) {
                        forwardDirection * it / 12
                    }
                },
                exitTransition = { fadeOut(tween(NAVIGATION_DURATION_MS)) },
                popEnterTransition = { fadeIn(tween(NAVIGATION_DURATION_MS)) },
                popExitTransition = {
                    val fade = fadeOut(tween(NAVIGATION_DURATION_MS))
                    if (isTabChange()) fade else fade + slideOutHorizontally(tween(NAVIGATION_DURATION_MS)) {
                        forwardDirection * it / 12
                    }
                },
            ) {
                composable(Routes.LOGIN) { LoginScreen(viewModel) }
                composable(Routes.ACTIVATION) {
                    ActivationScreen(viewModel, onSuccess = {}) // Activation state selects Home.
                }
                composable(Routes.HOME) { home ->
                    HomeScreen(
                        viewModel,
                        onCatalog = { if (navController.currentBackStackEntry == home) openTab(Routes.CATALOG) },
                        onOperatingDay = { openDetail(home, Routes.OPERATING_DAY) },
                        onInventory = { if (navController.currentBackStackEntry == home) openTab(Routes.INVENTORY) },
                    )
                }
                composable(Routes.CATALOG) { catalog ->
                    ProductCatalogScreen(
                        viewModel,
                        onSaleComplete = { openDetail(catalog, Routes.RECEIPT) },
                        onOperatingDay = { openDetail(catalog, Routes.OPERATING_DAY) },
                        focusMode = catalogInFocus,
                        onToggleFocusMode = {
                            if (navController.currentBackStackEntry == catalog) {
                                focusedDayId = if (catalogInFocus) null else focusableDayId
                            }
                        },
                    )
                }
                composable(Routes.RECEIPT) { receipt ->
                    ReceiptScreen(viewModel, onDone = {
                        if (goBack(receipt)) viewModel.dismissReceipt()
                    })
                }
                composable(Routes.HISTORY) { history ->
                    TransactionHistoryScreen(viewModel, onReceipt = { transactionId ->
                        openDetail(history, Routes.historyReceipt(transactionId))
                    })
                }
                composable(
                    Routes.HISTORY_RECEIPT,
                    arguments = listOf(navArgument(Routes.TRANSACTION_ID) { type = NavType.StringType }),
                ) { receipt ->
                    HistoricalReceiptScreen(
                        viewModel = viewModel,
                        transactionId = requireNotNull(receipt.arguments?.getString(Routes.TRANSACTION_ID)),
                        onBack = { goBack(receipt) },
                    )
                }
                composable(Routes.INVENTORY) {
                    InventoryScreen(viewModel)
                }
                composable(Routes.MORE) { more ->
                    val update by appUpdates.state.collectAsStateWithLifecycle()
                    MoreScreen(viewModel, update.release?.versionName, onNavigate = { route ->
                        openDetail(more, route)
                    })
                }
                composable(Routes.OPERATING_DAY) { operations ->
                    OperationsScreen(viewModel, onBack = { goBack(operations) })
                }
                composable(Routes.DEDUCTIONS) { deductions ->
                    OperationsScreen(viewModel, onBack = { goBack(deductions) }, deductionsOnly = true)
                }
                composable(Routes.SETTINGS) { settings ->
                    SettingsScreen(
                        viewModel,
                        onBack = { goBack(settings) },
                        onSync = { openDetail(settings, Routes.SYNC) },
                        onDevice = { openDetail(settings, Routes.DEVICE) },
                    )
                }
                composable(Routes.SYNC) { sync ->
                    SyncScreen(viewModel, onBack = { goBack(sync) })
                }
                composable(Routes.DEVICE) { device ->
                    DeviceInformationScreen(viewModel, onBack = { goBack(device) })
                }
                composable(Routes.UPDATES) { updates ->
                    PosUpdatesScreen(appUpdates, onBack = { goBack(updates) })
                }
            }
        }
    }
}

private fun String?.isPrimaryRoute(): Boolean = primaryDestinations.any { it.route == this }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabChange(): Boolean =
    initialState.destination.route.isPrimaryRoute() && targetState.destination.route.isPrimaryRoute()

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
