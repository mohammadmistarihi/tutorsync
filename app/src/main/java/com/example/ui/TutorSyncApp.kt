package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.AssignmentMode
import com.example.viewmodel.TutorViewModel
import com.example.viewmodel.UiState

const val ROUTE_PLAN = "plan"
const val ROUTE_COURSES = "courses"
const val ROUTE_FEEDBACK = "feedback"
const val ROUTE_DELIVERABLES = "deliverables"

private data class NavTab(
    val label: String,
    val icon: ImageVector,
    val route: String,
    val tag: String
)

private val NAV_TABS = listOf(
    NavTab("Plan", Icons.Default.CalendarMonth, ROUTE_PLAN, "tab_plan"),
    NavTab("Courses", Icons.Default.MenuBook, ROUTE_COURSES, "tab_courses"),
    NavTab("Feedback", Icons.Default.RateReview, ROUTE_FEEDBACK, "tab_feedback"),
    NavTab("Reports", Icons.Default.Description, ROUTE_DELIVERABLES, "tab_deliverables")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TutorSyncApp(
    viewModel: TutorViewModel,
    onSignOut: () -> Unit
) {
    val assignmentsState by viewModel.assignmentsState.collectAsStateWithLifecycle()
    val bundleState by viewModel.activeBundleState.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val hasPendingSync by viewModel.hasPendingSync.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    var showNewWorkspaceDialog by remember { mutableStateOf(false) }
    var showJoinCodeDialog by remember { mutableStateOf(false) }

    when (val aState = assignmentsState) {
        UiState.Loading -> {
            Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Syncing TutorSync workspace...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        is UiState.Error -> {
            Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateCard(
                        icon = Icons.Default.CalendarMonth,
                        title = "Sync Error",
                        description = aState.message,
                        action = {
                            Button(onClick = onSignOut) { Text("Sign out") }
                        }
                    )
                }
            }
        }
        is UiState.Success -> {
            val allAssignments = aState.data
            if (allAssignments.isEmpty()) {
                Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        OnboardingWorkspaceScreen(
                            userDisplayName = viewModel.userDisplayName,
                            onCreateAssignment = { title, mode, studentName, linkSelf ->
                                viewModel.createAssignment(title, mode, studentName, linkSelf)
                            },
                            onJoinByCode = { code -> viewModel.joinByInviteCode(code) },
                            onSignOut = onSignOut
                        )
                    }
                }
            } else {
                when (val bState = bundleState) {
                    UiState.Loading -> {
                        Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                    is UiState.Error -> {
                        Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                EmptyStateCard(
                                    icon = Icons.Default.CalendarMonth,
                                    title = "Workspace Sync Error",
                                    description = bState.message
                                )
                            }
                        }
                    }
                    is UiState.Success -> {
                        val bundle = bState.data
                        if (bundle == null) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val navController = rememberNavController()
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentRoute = navBackStackEntry?.destination?.route ?: ""

                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val useRail = maxWidth >= 680.dp

                                Scaffold(
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                    topBar = {
                                        TopAppBar(
                                            colors = TopAppBarDefaults.topAppBarColors(
                                                containerColor = MaterialTheme.colorScheme.background
                                            ),
                                            title = {
                                                Column {
                                                    Text(
                                                        text = bundle.assignment.title,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        maxLines = 1
                                                    )
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "${bundle.activeRole.label} view",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (bundle.availableRoles.size > 1) {
                                                            bundle.availableRoles.filter { it != bundle.activeRole }.forEach { alt ->
                                                                TextButton(
                                                                    onClick = { viewModel.switchRole(alt) },
                                                                    modifier = Modifier.testTag("switch_role_${alt.key}")
                                                                ) {
                                                                    Text("Switch to ${alt.label}", style = MaterialTheme.typography.labelSmall)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            actions = {
                                                SyncStatusChip(
                                                    hasPendingWrites = hasPendingSync,
                                                    modifier = Modifier.padding(end = 12.dp)
                                                )
                                            }
                                        )
                                    },
                                    bottomBar = {
                                        if (!useRail) {
                                            NavigationBar {
                                                NAV_TABS.forEach { tab ->
                                                    val selected = currentRoute == tab.route
                                                    NavigationBarItem(
                                                        selected = selected,
                                                        onClick = {
                                                            navController.navigate(tab.route) {
                                                                launchSingleTop = true
                                                                restoreState = true
                                                                popUpTo(ROUTE_PLAN) { saveState = true }
                                                            }
                                                        },
                                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                                        label = { Text(tab.label) },
                                                        modifier = Modifier.testTag(tab.tag)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) { innerPadding ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(innerPadding)
                                    ) {
                                        if (useRail) {
                                            NavigationRail {
                                                NAV_TABS.forEach { tab ->
                                                    val selected = currentRoute == tab.route
                                                    NavigationRailItem(
                                                        selected = selected,
                                                        onClick = {
                                                            navController.navigate(tab.route) {
                                                                launchSingleTop = true
                                                                restoreState = true
                                                                popUpTo(ROUTE_PLAN) { saveState = true }
                                                            }
                                                        },
                                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                                        label = { Text(tab.label) },
                                                        modifier = Modifier.testTag(tab.tag)
                                                    )
                                                }
                                            }
                                        }

                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            Box(modifier = Modifier.widthIn(max = 920.dp).fillMaxSize()) {
                                                NavHost(
                                                    navController = navController,
                                                    startDestination = ROUTE_PLAN
                                                ) {
                                                    composable(ROUTE_PLAN) {
                                                        PlanAndTodayScreen(bundle = bundle, viewModel = viewModel)
                                                    }
                                                    composable(ROUTE_COURSES) {
                                                        BackHandler { navController.popBackStack() }
                                                        CoursesAndGradesScreen(bundle = bundle, viewModel = viewModel)
                                                    }
                                                    composable(ROUTE_FEEDBACK) {
                                                        BackHandler { navController.popBackStack() }
                                                        FeedbackAndScheduleScreen(bundle = bundle, viewModel = viewModel)
                                                    }
                                                    composable(ROUTE_DELIVERABLES) {
                                                        BackHandler { navController.popBackStack() }
                                                        DeliverablesAndSettingsScreen(
                                                            bundle = bundle,
                                                            allAssignments = allAssignments,
                                                            viewModel = viewModel,
                                                            onOpenNewWorkspace = { showNewWorkspaceDialog = true },
                                                            onOpenJoinCode = { showJoinCodeDialog = true },
                                                            onSignOut = onSignOut
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewWorkspaceDialog) {
        var title by remember { mutableStateOf("") }
        var studentName by remember { mutableStateOf("") }
        var mode by remember { mutableStateOf(AssignmentMode.TEACHER_STUDENT) }
        var linkSelf by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showNewWorkspaceDialog = false },
            title = { Text("Create Workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssignmentMode.entries.forEach { m ->
                            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                        }
                    }
                    if (mode != AssignmentMode.SOLO) {
                        OutlinedTextField(value = studentName, onValueChange = { studentName = it }, label = { Text("Student Name") }, singleLine = true)
                    }
                    if (mode == AssignmentMode.TEACHER_STUDENT) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Preview Student view too")
                            Switch(checked = linkSelf, onCheckedChange = { linkSelf = it })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createAssignment(title, mode.key, studentName, linkSelf)
                        showNewWorkspaceDialog = false
                    },
                    enabled = title.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewWorkspaceDialog = false }) { Text("Cancel") } }
        )
    }

    if (showJoinCodeDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinCodeDialog = false },
            title = { Text("Join Workspace via Invite Code") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase() },
                    label = { Text("Invite Code") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.joinByInviteCode(code)
                        showJoinCodeDialog = false
                    },
                    enabled = code.trim().length >= 4
                ) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { showJoinCodeDialog = false }) { Text("Cancel") } }
        )
    }
}
