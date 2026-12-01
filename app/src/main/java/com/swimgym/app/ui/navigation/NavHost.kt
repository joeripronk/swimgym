package com.swimgym.app.ui.navigation

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.swimgym.app.di.SwimGymAppContainer
import com.swimgym.app.data.model.Mappers.toEntity
import com.swimgym.app.domain.model.BookingStatus
import com.swimgym.app.ui.screens.ClubInfoScreen
import com.swimgym.app.ui.screens.LoginScreen
import com.swimgym.app.ui.screens.MyBookingsScreen
import com.swimgym.app.ui.screens.ScheduleScreen
import com.swimgym.app.ui.screens.TrainingDetailScreen
import com.swimgym.app.ui.screens.SettingsScreen
import com.swimgym.app.ui.viewmodel.ClubInfoViewModel
import com.swimgym.app.ui.viewmodel.ScheduleViewModel
import com.swimgym.app.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.internal.toLongOrDefault

@ExperimentalComposeUiApi
@Composable
fun SwimGymNavigation(
    context: Context,
    loginRequiredCount: Int = 0
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val container = SwimGymAppContainer.getInstance()
    
    var hasCookies by remember { mutableStateOf(false) }
    
    LaunchedEffect(Unit) {
        val cookies = container.sessionRepository.loadCookies()
        var lid: Long = 0
        if (cookies.contains("virtuagym_u")) {
            val uid = cookies.get("virtuagym_u")
            lid = uid?.toLongOrDefault(1L) ?: 1L
        }
        hasCookies = lid > 1
        if (!hasCookies) {
            if (navController.currentDestination?.route != Screen.Login.route) {
                navController.navigate(Screen.Login.route) {
                    popUpTo(Screen.Schedule.route) { inclusive = true }
                    launchSingleTop = true
                }
            }
        } else if (navController.currentDestination?.route != Screen.Schedule.route) {
            navController.navigate(Screen.Schedule.route) {
                popUpTo(0) { inclusive = true }
            }
        }
    }
    
    LaunchedEffect(loginRequiredCount) {
        if (loginRequiredCount > 0) {
            container.sessionRepository.clearCookies()
            hasCookies = false
            if (navController.currentDestination?.route != Screen.Login.route) {
                navController.navigate(Screen.Login.route) {
                    popUpTo(Screen.Schedule.route) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }
    
    val scheduleViewModel: ScheduleViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ScheduleViewModel(
                getScheduleUseCase = container.getScheduleUseCase,
                getTrainingDetailsUseCase = container.getTrainingDetailsUseCase,
                getMyBookingsUseCase = container.getMyBookingsUseCase,
                bookTrainingUseCase = container.bookTrainingUseCase,
                cancelBookingUseCase = container.cancelBookingUseCase,
                refreshScheduleUseCase = container.refreshScheduleUseCase,
                getSyncStatusUseCase = container.getSyncStatusUseCase,
                sessionRepository = container.sessionRepository,
                scheduledBookingRepo = container.scheduledBookingRepository,
                alarmScheduler = container.alarmScheduler,
                trainerImageCache = container.trainerImageCache,
                dao = container.dao,
                applicationContext = context.applicationContext,
                bookingScheduler = container.bookingScheduler
            ) as T
        }
    )
    
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(
                sessionRepository = container.sessionRepository,
                calendarRepository = container.calendarRepository
            ) as T
        }
    )

    val clubInfoViewModel: ClubInfoViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ClubInfoViewModel(
                getClubInfoUseCase = container.getClubInfoUseCase
            ) as T
        }
    )

    NavHost(
        navController = navController,
        startDestination = if (hasCookies) Screen.Schedule.route else Screen.Login.route
    ) {
        composable(Screen.Login.route) {
            LoginScreen(
                onLoginSuccess = { cookies ->
                    scope.launch {
                        // Save in NavHost's scope: LoginScreen is removed from the
                        // composition by the navigation below, which would cancel
                        // any DataStore write started from its own LaunchedEffect.
                        withContext(Dispatchers.IO) {
                            container.sessionRepository.saveCookies(cookies)
                        }
                        scheduleViewModel.refreshSchedule()
                        navController.navigate(Screen.Schedule.route) {
                            popUpTo(Screen.Login.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(Screen.Schedule.route) {
            LaunchedEffect(Unit) {
                if (hasCookies) {
                    scheduleViewModel.loadSchedule()
                }
            }
            ScheduleScreen(
                onTrainingClick = { training ->
                    navController.navigate(Screen.TrainingDetail.createRoute(training.id))
                },
                onMyBookingsClick = {
                    navController.navigate(Screen.MyBookings.route)
                },
                onSettingsClick = {
                    navController.navigate(Screen.Settings.route)
                },
                onClubInfoClick = {
                    navController.navigate(Screen.ClubInfo.route)
                },
                onLogout = {
                    scope.launch {
                        container.sessionRepository.clearCookies()
                    }
                    hasCookies = false
                    navController.navigate(Screen.Login.route) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                viewModel = scheduleViewModel
            )
        }

        composable(
            route = Screen.TrainingDetail.route,
            arguments = listOf(
                navArgument("id") { type = NavType.StringType }
            )
         ) { backStackEntry ->
            val encodedId = backStackEntry.arguments?.getString("id") ?: return@composable
            val id = Screen.decodeId(encodedId)
            android.util.Log.d("NavHost", "Navigating to training details: $id")
            LaunchedEffect(id) {
                android.util.Log.d("NavHost", "Calling loadTrainingDetails for: $id")
                // Never show the previous training or a stale error dialog while
                // the details for this id are being loaded.
                scheduleViewModel.clearSelectedTraining()
                scheduleViewModel.clearDialogErrors()
                scheduleViewModel.loadTrainingDetails(id)
            }
            val selectedTraining by scheduleViewModel.selectedTraining.collectAsState(initial = null)

            val uiState by scheduleViewModel.uiState.collectAsState()
            val isLoading = uiState.isLoading
            val justBookedTrainingId by scheduleViewModel.justBookedTrainingId.collectAsState()
            val trainingForDisplay = selectedTraining?.let { t ->
                t.copy(imageUrl = scheduleViewModel.resolveTrainerImage(t.instructor, t.imageUrl))
            }
            // Close view if booking was just verified
            LaunchedEffect(justBookedTrainingId) {
                if (justBookedTrainingId == id) {
                    scheduleViewModel.clearJustBookedTrainingId()
                    // navController.popBackStack()
                }
            }

            TrainingDetailScreen(
                 training = trainingForDisplay,
                 onBack = { navController.popBackStack() },
                 onBook = { training ->
                     scheduleViewModel.bookTraining(training.toEntity())
                 },
                 onCancel = { training ->
                     val booking = com.swimgym.app.domain.model.Booking(
                         id = 0,
                         trainingId = training.id,
                         className = training.title,
                         startTime = training.startTime,
                         endTime = training.endTime,
                         status = BookingStatus.BOOKED
                     )
                     scheduleViewModel.cancelBooking(booking)
                 },
                 onSchedule = { training, maxRepeat ->
                     scheduleViewModel.scheduleRecurringBooking(
                         training = training,
                         maxRepeatCount = maxRepeat
                     )
                 },
                  onNavigateToMyBookings = {
                      navController.navigate(Screen.MyBookings.route)
                  },


                 isBookingInProgress = uiState.isBookingInProgress,
                 isCancellingInProgress = uiState.isCancellingInProgress,
                 bookingError = uiState.bookingError,
                 cancelError = uiState.cancelError,
                 onClearBookingError = {
                     scheduleViewModel.clearBookingError()
                 },
                 onClearCancelError = {
                     scheduleViewModel.clearCancelError()
                 },
                  onClearCalendarError = {
                      scheduleViewModel.clearCalendarError()
                  },
                  calendarRefreshVersion = uiState.calendarRefreshVersion
             )
        }

        composable(Screen.MyBookings.route) {
            val scheduleState by scheduleViewModel.uiState.collectAsState()
            val scheduledBookingsFlow = scheduleViewModel.getScheduledBookings()
            val scheduledBookings by scheduledBookingsFlow.collectAsState(initial = emptyList())

            MyBookingsScreen(
                bookings = scheduleState.bookings,
                scheduledBookings = scheduledBookings,
                isRefreshing = scheduleState.isRefreshing,
                onRefresh = { scheduleViewModel.refreshSchedule() },
                onBack = { navController.popBackStack() },
                onCancelBooking = { booking ->
                    scheduleViewModel.cancelBooking(booking)
                },
                onPauseScheduled = { bookingId ->
                    scheduleViewModel.pauseScheduledBooking(bookingId)
                },
                onResumeScheduled = { bookingId ->
                    scheduleViewModel.resumeScheduledBooking(bookingId)
                },
                onDeleteScheduled = { bookingId ->
                    scheduleViewModel.deleteScheduledBooking(bookingId)
                },
                onSkipOccurrence = { bookingId, startTime ->
                    scheduleViewModel.skipOccurrence(bookingId, startTime)
                },
                onScheduledBookingClick = { trainingId ->
                    navController.navigate(Screen.TrainingDetail.createRoute(trainingId))
                },
                onBookingClick = { booking ->
                    navController.navigate(Screen.TrainingDetail.createRoute(booking.trainingId))
                }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                viewModel = settingsViewModel,
                onBack = { navController.popBackStack() },
                onClubInfoClick = { navController.navigate(Screen.ClubInfo.route) }
            )
        }

        composable(Screen.ClubInfo.route) {
            ClubInfoScreen(
                viewModel = clubInfoViewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}