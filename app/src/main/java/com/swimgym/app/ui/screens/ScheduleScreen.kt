package com.swimgym.app.ui.screens

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ContentScale.Companion.Fit
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat.startActivity
import com.swimgym.app.R
import com.swimgym.app.data.repository.CalendarService
import com.swimgym.app.di.SwimGymAppContainer
import com.swimgym.app.domain.model.Training
import com.swimgym.app.domain.repository.SwodLevel
import com.swimgym.app.ui.viewmodel.ScheduleViewModel
import java.text.SimpleDateFormat
import java.util.*


@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterialApi::class)
@Composable
fun ScheduleScreen(
    viewModel: ScheduleViewModel,
    onTrainingClick: (Training) -> Unit,
    onMyBookingsClick: () -> Unit,
    onLogout: () -> Unit,
    onSettingsClick: () -> Unit,
    onClubInfoClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var trainingToAddToCalendar by remember { mutableStateOf<Training?>(null) }
    var showLevelMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()



    var calendarAddError by remember { mutableStateOf<String?>(null) }
    var retryTraining by remember { mutableStateOf<Training?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val pending = trainingToAddToCalendar
        trainingToAddToCalendar = null
        when {
            pending == null -> Unit
            permissions[Manifest.permission.WRITE_CALENDAR] == true &&
                permissions[Manifest.permission.READ_CALENDAR] == true -> {
                coroutineScope.launch {
                    val calendarService = SwimGymAppContainer.getInstance().calendarService
                    val result = calendarService.addTrainingToCalendar(pending)
                    if (result == null) {
                        calendarAddError = "Failed to add training to calendar"
                        retryTraining = pending
                    }
                }
            }
            else -> calendarAddError = "Calendar permission denied"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = R.mipmap.ic_launcher),
                            contentDescription = "SwimGym",
                            modifier = Modifier.size(30.dp).clip(CircleShape),
                            tint = Color.Unspecified
                        )
                    }
                },
                actions = {
                    Box {
                        TextButton(onClick = { showLevelMenu = true }) {
                            Text(uiState.selectedLevel.name)
                        }
                        DropdownMenu(
                            expanded = showLevelMenu,
                            onDismissRequest = { showLevelMenu = false }
                        ) {
                            SwodLevel.values().forEach { level ->
                                 DropdownMenuItem(
                                     text = { Text(level.name) },
                                     onClick = {
                                         viewModel.setLevel(level)
                                         showLevelMenu = false
                                     }
                                 )
                             }
                         }
                     }
                    IconButton(onClick = onMyBookingsClick) {
                        Icon(Icons.Default.List, contentDescription = "My Bookings")
                    }
                    IconButton(onClick = onClubInfoClick) {
                        Icon(Icons.Default.Info, contentDescription = "SwimGym Info")
                    }
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    IconButton(onClick = onLogout) {
                        Text("Log out")
                    }
                    IconButton(
                        onClick = { viewModel.refreshSchedule() },
                        enabled = !uiState.isRefreshing
                    ) {
                        if (uiState.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                        }
                    }
                }
            )
        }
    ) { padding ->
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            uiState.error != null && uiState.trainings.isEmpty() -> {
                val pullRefreshState = rememberPullRefreshState(
                    refreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refreshSchedule() }
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .pullRefresh(pullRefreshState)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = uiState.error ?: "Error",
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { viewModel.loadSchedule() }) {
                            Text("Retry")
                        }
                    }
                    PullRefreshIndicator(
                        refreshing = uiState.isRefreshing,
                        state = pullRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
            uiState.trainings.isEmpty() -> {
                val pullRefreshState = rememberPullRefreshState(
                    refreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refreshSchedule() }
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .pullRefresh(pullRefreshState)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No trainings scheduled")
                    }
                    PullRefreshIndicator(
                        refreshing = uiState.isRefreshing,
                        state = pullRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
            else -> {
                val shouldLoadMore by remember {
                    derivedStateOf {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        lastVisible >= uiState.trainings.size - 3
                    }
                }
                // weeksLoaded is part of the key: if a fetched week contributes no
                // surviving trainings, shouldLoadMore stays true but the list size
                // does not change, so the effect must re-fire to load the next one.
                LaunchedEffect(shouldLoadMore, uiState.weeksLoaded) {
                    if (shouldLoadMore) viewModel.loadNextWeek()
                }
                val pullRefreshState = rememberPullRefreshState(
                    refreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refreshSchedule() }
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .pullRefresh(pullRefreshState)
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(uiState.trainings) { training ->
                        TrainingCard(
                            training = training,
                            onClick = { onTrainingClick(training) }
                        )
                    }
                    item {
                        when {
                            uiState.isLoadingMore -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Loading more weeks...")
                            }
                            uiState.loadMoreError != null -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uiState.loadMoreError ?: "Error",
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.loadNextWeek() }) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
                PullRefreshIndicator(
                    refreshing = uiState.isRefreshing,
                    state = pullRefreshState,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
                }
            }
        }
    }

    if (calendarAddError != null) {
        AlertDialog(
            onDismissRequest = { calendarAddError = null },
            title = { Text("Calendar Error") },
            text = { Text(calendarAddError ?: "") },
            confirmButton = {
                Button(onClick = {
                    calendarAddError = null
                    retryTraining?.let { training ->
                        trainingToAddToCalendar = training
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.WRITE_CALENDAR,
                                Manifest.permission.READ_CALENDAR
                            )
                        )
                    }
                }) {
                    Text("Retry")
                }
            },
            dismissButton = {
                Button(onClick = { calendarAddError = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrainingCard(
    training: Training,
    onClick: () -> Unit
) {
    val now = System.currentTimeMillis() / 1000
    val dateFormat = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    val dayFormat = remember { SimpleDateFormat("EEE HH:mm", Locale.getDefault()) }

    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (training.isJoined) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Text(
                    text = "${dayFormat.format(Date(training.startTime*1000))} ${training.title}",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = training.instructor,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${dateFormat.format(Date(training.startTime*1000))} ${timeFormat.format(Date(training.startTime*1000))}-${timeFormat.format(Date(training.endTime*1000))}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (training.isJoined) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Registered",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Registered",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (training.startTime>now+7*86400) {
                        Text(
                            text = "too early to book",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (!training.isFull) {
                        Text(
                            text = "spot available",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = "Full",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }



            }
            if (training.imageUrl.isNotEmpty()) {
                AsyncImage(
                    model = training.imageUrl,
                    contentDescription = "Instructor image",

                    modifier = Modifier
                        .size(108.dp)
                        .clip(CircleShape)
                        .align(Alignment.CenterEnd),
                    contentScale = ContentScale.Crop
                )
            }
        }
    }
}


