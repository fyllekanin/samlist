package app.samlist.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigationevent.NavigationEvent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.samlist.SharedIncomingText
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.repository.NoteRepository
import app.samlist.data.sync.LivePresenceClient
import app.samlist.data.update.AppUpdateChecker
import app.samlist.ui.collection.CollectionDetailScreen
import app.samlist.ui.collection.CollectionDetailViewModel
import app.samlist.ui.common.ThemePreferences
import app.samlist.ui.editor.AddManyInbox
import app.samlist.ui.editor.EditorScreen
import app.samlist.ui.editor.EditorViewModel
import app.samlist.ui.home.HomeScreen
import app.samlist.ui.home.HomeViewModel

private const val ROUTE_HOME = "home"
private const val KEY_OPEN_CLOUD_SHEET = "open_cloud_sheet"
private const val ROUTE_COLLECTION = "collection/{collectionId}"
private const val ROUTE_EDITOR = "editor/{noteId}"
private const val TRANSITION_MS = 260

@Composable
fun SamlistNavHost(
    repository: NoteRepository,
    geofenceManager: StoreGeofenceManager,
    nearbyStoreFinder: NearbyStoreFinder,
    themePreferences: ThemePreferences,
    appUpdateChecker: AppUpdateChecker,
    livePresenceClientFactory: () -> LivePresenceClient,
    isOnline: Boolean,
    deepLinkNoteId: String?,
    onConsumeDeepLink: () -> Unit,
    pendingSharedText: SharedIncomingText?,
    onConsumeSharedText: () -> Unit,
    onConnectGoogleDrive: () -> Unit,
    onDisconnectGoogleDrive: () -> Unit
) {
    val navController = rememberNavController()

    LaunchedEffect(deepLinkNoteId) {
        if (!deepLinkNoteId.isNullOrBlank()) {
            val collectionId = app.samlist.ui.common.collectionIdFromOpenTarget(deepLinkNoteId)
            // Not launchSingleTop: with another list open that keeps its screen, and shows the old list
            val open = navController.currentBackStackEntry?.arguments
            val isOpen = if (collectionId != null) open?.getString("collectionId") == collectionId else open?.getString("noteId") == deepLinkNoteId
            if (!isOpen) navController.navigate(if (collectionId != null) "collection/$collectionId" else "editor/$deepLinkNoteId")
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(pendingSharedText) {
        // An AI was asked from the list that is open: this is its answer
        val waiting = AddManyInbox.waiting?.noteId
        if (pendingSharedText != null && waiting != null &&
            navController.currentBackStackEntry?.arguments?.getString("noteId") == waiting
        ) {
            AddManyInbox.put(waiting, pendingSharedText.text)
            onConsumeSharedText()
            return@LaunchedEffect
        }
        if (pendingSharedText != null && navController.currentDestination?.route != ROUTE_HOME) {
            navController.popBackStack(ROUTE_HOME, inclusive = false)
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_HOME,
        // Swiping back: the screen follows the finger off to the side (the library's own effect shrinks it on the spot)
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { swipeEdge ->
            slideOutOfContainer(
                towards = if (swipeEdge == NavigationEvent.EDGE_RIGHT) {
                    AnimatedContentTransitionScope.SlideDirection.Left
                } else {
                    AnimatedContentTransitionScope.SlideDirection.Right
                },
                animationSpec = tween(TRANSITION_MS, easing = LinearEasing)
            )
        }
    ) {
        composable(
            route = ROUTE_HOME,
            exitTransition = { fadeOut(animationSpec = tween(TRANSITION_MS)) },
            popEnterTransition = { fadeIn(animationSpec = tween(TRANSITION_MS)) }
        ) { homeEntry ->
            val openCloudSheetRequested by homeEntry.savedStateHandle
                .getStateFlow(KEY_OPEN_CLOUD_SHEET, false)
                .collectAsState()
            val homeViewModel: HomeViewModel = viewModel(
                factory = HomeViewModel.Factory(repository)
            )
            HomeScreen(
                viewModel = homeViewModel,
                repository = repository,
                geofenceManager = geofenceManager,
                nearbyStoreFinder = nearbyStoreFinder,
                themePreferences = themePreferences,
                appUpdateChecker = appUpdateChecker,
                isOnline = isOnline,
                pendingSharedText = pendingSharedText,
                onConsumeSharedText = onConsumeSharedText,
                onOpenNote = { noteId ->
                    navController.navigate("editor/$noteId")
                },
                onOpenCollection = { collectionId ->
                    navController.navigate("collection/$collectionId")
                },
                onConnectGoogleDrive = onConnectGoogleDrive,
                onDisconnectGoogleDrive = onDisconnectGoogleDrive,
                openCloudSheetRequested = openCloudSheetRequested,
                onCloudSheetRequestConsumed = { homeEntry.savedStateHandle[KEY_OPEN_CLOUD_SHEET] = false }
            )
        }

        composable(
            route = ROUTE_COLLECTION,
            arguments = listOf(navArgument("collectionId") { type = NavType.StringType }),
            enterTransition = {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = tween(TRANSITION_MS)
                ) + fadeIn(animationSpec = tween(TRANSITION_MS))
            },
            popExitTransition = {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = tween(TRANSITION_MS)
                ) + fadeOut(animationSpec = tween(TRANSITION_MS))
            }
        ) { backStackEntry ->
            val collectionId = backStackEntry.arguments?.getString("collectionId") ?: return@composable
            val collectionViewModel: CollectionDetailViewModel = viewModel(
                factory = CollectionDetailViewModel.Factory(collectionId, repository)
            )
            CollectionDetailScreen(
                viewModel = collectionViewModel,
                onNavigateBack = { navController.popBackStack() },
                onOpenNote = { noteId ->
                    navController.navigate("editor/$noteId")
                }
            )
        }

        composable(
            route = ROUTE_EDITOR,
            arguments = listOf(navArgument("noteId") { type = NavType.StringType }),
            enterTransition = {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = tween(TRANSITION_MS)
                ) + fadeIn(animationSpec = tween(TRANSITION_MS))
            },
            popExitTransition = {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = tween(TRANSITION_MS)
                ) + fadeOut(animationSpec = tween(TRANSITION_MS))
            }
        ) { backStackEntry ->
            val noteId = backStackEntry.arguments?.getString("noteId") ?: return@composable
            val editorViewModel: EditorViewModel = viewModel(
                factory = EditorViewModel.Factory(noteId, repository, livePresenceClientFactory)
            )
            EditorScreen(
                viewModel = editorViewModel,
                repository = repository,
                geofenceManager = geofenceManager,
                nearbyStoreFinder = nearbyStoreFinder,
                isOnline = isOnline,
                onOpenNote = { targetNoteId ->
                    navController.navigate("editor/$targetNoteId")
                },
                onNavigateBack = { navController.popBackStack() },
                onConnectCloud = {
                    navController.getBackStackEntry(ROUTE_HOME).savedStateHandle[KEY_OPEN_CLOUD_SHEET] = true
                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                }
            )
        }
    }
}
