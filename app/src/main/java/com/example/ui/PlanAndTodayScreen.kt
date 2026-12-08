package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.model.Course
import com.example.data.model.CoverageMethod
import com.example.data.model.NoteCategory
import com.example.data.model.PlannedSession
import com.example.data.model.PunctualityFlag
import com.example.data.model.SessionRecord
import com.example.data.model.SessionType
import com.example.data.model.UserRole
import com.example.data.model.WeeklyPlan
import com.example.viewmodel.AssignmentBundle
import com.example.viewmodel.TutorViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanAndTodayScreen(
    bundle: AssignmentBundle,
    viewModel: TutorViewModel
) {
    val context = LocalContext.current
    val assignment = bundle.assignment
    val isTeacher = bundle.activeRole == UserRole.TEACHER
    val isStudent = bundle.activeRole == UserRole.STUDENT
    val isSolo = assignment.mode == "solo"
    val isParent = assignment.mode == "parent"

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.triggerTestAlarm()
        }
    }

    var startDialogSession by remember { mutableStateOf<PlannedSession?>(null) }
    var showAdHocStartDialog by remember { mutableStateOf(false) }
    var completeRecordModal by remember { mutableStateOf<SessionRecord?>(null) }
    var showCreatePlanDialog by remember { mutableStateOf(false) }
    var showAddSessionDialog by remember { mutableStateOf(false) }
    var showVersionHistoryDialog by remember { mutableStateOf<WeeklyPlan?>(null) }
    var editTimestampsRecord by remember { mutableStateOf<SessionRecord?>(null) }

    val activeInProgressRecord = bundle.sessionRecords.firstOrNull { it.detailState == "in_progress" }
    val waitingTeacherCompletion = bundle.sessionRecords.firstOrNull { it.detailState == "waiting_details" }
    val latestPlan = bundle.weeklyPlans.firstOrNull()
    val visiblePlan = if (isStudent && !isSolo) {
        bundle.weeklyPlans.firstOrNull { it.publishState == "published" }
    } else {
        latestPlan
    }
    val courseById = remember(bundle.courses) { bundle.courses.associateBy { it.id } }
    val topicById = remember(bundle.topics) { bundle.topics.associateBy { it.id } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Teacher threshold nudge (private to teacher only)
        if (bundle.thresholdNudgeMessage != null && isTeacher) {
            item {
                ScholarlyCard(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    borderColor = MaterialTheme.colorScheme.secondary
                ) {
                    Text(
                        text = "PATTERN NUDGE (TEACHER ONLY)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = bundle.thresholdNudgeMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        // Teacher Live Session Control Card
        if (isTeacher || isSolo) {
            item {
                ScholarlyCard(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "LIVE SESSION CONTROL",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = when {
                                    activeInProgressRecord != null ->
                                        "Started at ${formatMillisTime(activeInProgressRecord.actualStartTimeMs)}"
                                    waitingTeacherCompletion != null ->
                                        "Stopped at ${formatMillisTime(waitingTeacherCompletion.actualEndTimeMs)} · finish <30s log"
                                    else -> "Ready to start session"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        when {
                            activeInProgressRecord != null -> {
                                Button(
                                    onClick = {
                                        viewModel.stopSessionInitial(
                                            assignment.id,
                                            activeInProgressRecord.id,
                                            activeInProgressRecord.plannedSessionId
                                        )
                                        completeRecordModal = activeInProgressRecord.copy(
                                            actualEndTimeMs = System.currentTimeMillis(),
                                            detailState = "waiting_details"
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("stop_session_button")
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = "Stop session")
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Stop")
                                }
                            }
                            waitingTeacherCompletion != null -> {
                                Button(
                                    onClick = { completeRecordModal = waitingTeacherCompletion },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("complete_session_log_button")
                                ) {
                                    Text("Finish Log")
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { showAdHocStartDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("quick_start_session_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Start session")
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Start")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Student Waiting State + Alarm Test Card
        if (isStudent && !isSolo) {
            if (activeInProgressRecord != null || waitingTeacherCompletion != null) {
                item {
                    ScholarlyCard(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                    ) {
                        Text(
                            text = if (activeInProgressRecord != null) {
                                "Session in progress (started ${formatMillisTime(activeInProgressRecord.actualStartTimeMs)})"
                            } else {
                                stringResource(R.string.waiting_for_session_details)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = "Your post-session comprehension form will unlock as soon as the teacher saves topic coverage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        // Native Student Alarm Banner (Student or Solo)
        if (isStudent || isSolo) {
            item {
                ScholarlyCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Native Session Alarms",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Published sessions schedule full-screen alarms locally on your device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.triggerTestAlarm()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("test_alarm_button")
                        ) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = "Test alarm", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Test (5s)")
                        }
                    }
                }
            }
        }

        // Solo mode minimal daily check-in ("Did you study today?")
        if (isSolo && bundle.courses.isNotEmpty()) {
            item {
                val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
                val todayLogs = bundle.studyLogs.filter { it.date == today }
                val streakDays = bundle.studyLogs.map { it.date }.distinct().size
                ScholarlyCard {
                    Text(
                        text = "DID YOU STUDY TODAY? · $streakDays DAY(S) LOGGED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (todayLogs.isEmpty()) "One tap logs today's study momentum." else "Logged today: ${todayLogs.joinToString { it.courseTitle }}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bundle.courses.forEach { course ->
                            OutlinedButton(
                                onClick = { viewModel.logSoloStudy(assignment, course, 45) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("+45m ${course.code}")
                            }
                        }
                    }
                }
            }
        }

        // Weekly Plan Header Card
        item {
            SectionTitle(
                title = "Weekly Plan",
                subtitle = visiblePlan?.let {
                    "Last updated: ${formatTimestampLabel(it.publishedAt ?: it.updatedAt)} · v${it.version} (${it.publishState.uppercase()})"
                } ?: "Published every Saturday",
                trailing = {
                    if (isTeacher || isSolo) {
                        OutlinedButton(
                            onClick = { showCreatePlanDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("manage_weekly_plan_button")
                        ) {
                            Text(if (visiblePlan == null) "Create Plan" else "Publish / Edit")
                        }
                    }
                }
            )
        }

        if (visiblePlan == null) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.CalendarMonth,
                    title = if (isStudent && !isSolo) "No published weekly plan yet" else "No weekly plan created",
                    description = if (isStudent && !isSolo) {
                        "Your teacher publishes the weekly plan every Saturday. Once published, it caches offline here."
                    } else {
                        "Create your Saturday weekly plan and add session slots. Scheduling stays open with zero conflict walls."
                    }
                )
            }
        } else {
            item {
                ScholarlyCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(visiblePlan.title, style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "Week of ${visiblePlan.weekStart} · ${visiblePlan.changeSummary.ifBlank { "Standard weekly schedule" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { showVersionHistoryDialog = visiblePlan },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.History, contentDescription = "Plan version history")
                        }
                    }
                    if (isTeacher || isSolo) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { showAddSessionDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("add_planned_session_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Add session")
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Add Session Slot")
                            }
                            if (visiblePlan.publishState != "published") {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.saveOrPublishPlan(
                                            assignment = assignment,
                                            existingPlan = visiblePlan,
                                            weekStart = visiblePlan.weekStart,
                                            title = visiblePlan.title,
                                            publishNow = true,
                                            changeSummary = "Published Saturday plan"
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("publish_plan_button")
                                ) {
                                    Text("Publish Now")
                                }
                            }
                        }
                    }
                }
            }

            val planSessions = bundle.plannedSessions.filter { it.planId == visiblePlan.id }
            if (planSessions.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.Alarm,
                        title = "No sessions in this week's plan",
                        description = "Add session slots to schedule times, courses, and local student alarms."
                    )
                }
            } else {
                items(planSessions, key = { it.id }) { session ->
                    val courseLabels = session.courseIds.mapNotNull { courseById[it]?.code }.joinToString(", ")
                    val topicLabels = session.topicIds.mapNotNull { topicById[it]?.title }.joinToString(" · ")
                    ScholarlyCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${session.date} · ${session.startTime} (${session.durationMinutes}m)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${SessionType.fromKey(session.sessionType).label} · ${courseLabels.ifBlank { "General" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (topicLabels.isNotBlank()) {
                                    Text(
                                        text = "Topics: $topicLabels",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (session.notes.isNotBlank()) {
                                    Text(
                                        text = session.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = session.status.replace('_', ' ').uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isStudent || isSolo) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(
                                        checked = session.alarmEnabled,
                                        onCheckedChange = { enabled ->
                                            viewModel.toggleSessionAlarm(assignment.id, session.id, enabled, session.alarmLeadMinutes)
                                        }
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text(
                                        text = if (session.alarmEnabled) "Alarm ${session.alarmLeadMinutes}m before" else "Alarm off",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.size(1.dp))
                            }

                            if ((isTeacher || isSolo) && session.status == "planned" && activeInProgressRecord == null) {
                                Button(
                                    onClick = { startDialogSession = session },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Start planned session", modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.size(4.dp))
                                    Text("Start")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Recent Session Records (with editable timestamps for Teacher)
        item {
            SectionTitle(
                title = "Session History",
                subtitle = "${bundle.sessionRecords.size} recorded session(s)"
            )
        }
        if (bundle.sessionRecords.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.PlayArrow,
                    title = "No sessions logged yet",
                    description = "Tap Start on any session (or Quick Start above) to capture device-accurate timestamps."
                )
            }
        } else {
            items(bundle.sessionRecords.take(8), key = { it.id }) { rec ->
                val coursesText = rec.courseIds.mapNotNull { courseById[it]?.code }.joinToString(", ")
                ScholarlyCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${rec.date} · ${formatMillisTime(rec.actualStartTimeMs)} – ${formatMillisTime(rec.actualEndTimeMs)}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "${coursesText.ifBlank { "No course tagged" }} · ${CoverageMethod.fromKey(rec.methodUsed).label} · ${PunctualityFlag.fromKey(rec.punctualityFlag).label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isTeacher || isSolo) {
                            IconButton(
                                onClick = { editTimestampsRecord = rec },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit timestamps")
                            }
                        }
                    }
                }
            }
        }
    }

    // Start Session Modal (One question, 3 options, inline 3-week late count!)
    val targetStartSession = startDialogSession
    if (targetStartSession != null || showAdHocStartDialog) {
        StartSessionDialog(
            recentLateCount = bundle.recentLateCount3Weeks,
            isParentMode = isParent,
            onDismiss = {
                startDialogSession = null
                showAdHocStartDialog = false
            },
            onConfirmStart = { flag, lateMins ->
                viewModel.startSession(assignment, targetStartSession, flag, lateMins)
                startDialogSession = null
                showAdHocStartDialog = false
            }
        )
    }

    // Stop / <30s Post-Session Completion Modal
    val completingRecord = completeRecordModal
    if (completingRecord != null) {
        CompleteSessionDialog(
            bundle = bundle,
            record = completingRecord,
            isParentMode = isParent,
            onDismiss = { completeRecordModal = null },
            onSubmit = { courseIds, topicIds, method, noteCategory, noteComment, createLateIncident ->
                viewModel.completeSessionDetails(
                    assignment, completingRecord, courseIds, topicIds, method, noteCategory, noteComment, createLateIncident
                )
                completeRecordModal = null
            }
        )
    }

    // Create / Publish Weekly Plan Dialog
    if (showCreatePlanDialog) {
        var weekStart by remember {
            mutableStateOf(
                latestPlan?.weekStart ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            )
        }
        var planTitle by remember { mutableStateOf(latestPlan?.title ?: "Weekly Tutoring Plan") }
        var changeSummary by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlanDialog = false },
            title = { Text("Weekly Plan") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = planTitle,
                        onValueChange = { planTitle = it },
                        label = { Text("Plan Title") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = weekStart,
                        onValueChange = { weekStart = it },
                        label = { Text("Week Start (YYYY-MM-DD)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = changeSummary,
                        onValueChange = { changeSummary = it },
                        label = { Text("Change Summary (optional)") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveOrPublishPlan(assignment, latestPlan, weekStart, planTitle, true, changeSummary)
                    showCreatePlanDialog = false
                }) {
                    Text("Publish & Notify")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.saveOrPublishPlan(assignment, latestPlan, weekStart, planTitle, false, changeSummary)
                    showCreatePlanDialog = false
                }) {
                    Text("Save Draft")
                }
            }
        )
    }

    // Add Planned Session Dialog
    if (showAddSessionDialog && visiblePlan != null) {
        AddPlannedSessionDialog(
            courses = bundle.courses,
            onDismiss = { showAddSessionDialog = false },
            onSave = { date, startTime, duration, courseIds, type, notes ->
                viewModel.addPlannedSession(
                    assignment, visiblePlan.id, date, startTime, duration, courseIds, emptyList(), type, notes
                )
                showAddSessionDialog = false
            }
        )
    }

    // Version History Dialog
    val historyPlan = showVersionHistoryDialog
    if (historyPlan != null) {
        AlertDialog(
            onDismissRequest = { showVersionHistoryDialog = null },
            title = { Text("Plan Version History") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (historyPlan.versionHistory.isEmpty()) {
                        Text("No version entries recorded yet.")
                    } else {
                        historyPlan.versionHistory.forEach { entry ->
                            Text("• $entry", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVersionHistoryDialog = null }) { Text("Close") }
            }
        )
    }

    // Post-Facto Timestamp Edit Dialog
    val editRec = editTimestampsRecord
    if (editRec != null) {
        var shiftStartMins by remember { mutableStateOf("0") }
        var durationMins by remember {
            val existingDur = if (editRec.actualEndTimeMs > editRec.actualStartTimeMs) {
                ((editRec.actualEndTimeMs - editRec.actualStartTimeMs) / 60_000L).toInt()
            } else 60
            mutableStateOf(existingDur.toString())
        }
        AlertDialog(
            onDismissRequest = { editTimestampsRecord = null },
            title = { Text("Edit Session Timestamps") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Current start: ${formatMillisTime(editRec.actualStartTimeMs)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = shiftStartMins,
                        onValueChange = { shiftStartMins = it },
                        label = { Text("Adjust start by minutes (e.g. -10 or +15)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = durationMins,
                        onValueChange = { durationMins = it },
                        label = { Text("Actual duration (minutes)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val offset = (shiftStartMins.toLongOrNull() ?: 0L) * 60_000L
                    val dur = (durationMins.toLongOrNull() ?: 60L).coerceAtLeast(5L) * 60_000L
                    val newStart = editRec.actualStartTimeMs + offset
                    viewModel.editSessionTimestamps(assignment.id, editRec.id, newStart, newStart + dur)
                    editTimestampsRecord = null
                }) {
                    Text("Save Timestamps")
                }
            },
            dismissButton = {
                TextButton(onClick = { editTimestampsRecord = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StartSessionDialog(
    recentLateCount: Int,
    isParentMode: Boolean,
    onDismiss: () -> Unit,
    onConfirmStart: (flag: String, lateMinutes: Int) -> Unit
) {
    var selectedFlag by remember { mutableStateOf(PunctualityFlag.ON_TIME) }
    var lateMins by remember { mutableStateOf("15") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start Session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Device clock records now. Teacher judgment decides. Student's device stays silent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                PunctualityFlag.entries.filter { !(isParentMode && it == PunctualityFlag.LATE) }.forEach { flag ->
                    FilterChip(
                        selected = selectedFlag == flag,
                        onClick = { selectedFlag = flag },
                        label = { Text(flag.label) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (selectedFlag == PunctualityFlag.LATE) {
                    if (recentLateCount > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Recent context: ${recentLateCount + 1} late start(s) in the past 3 weeks.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = lateMins,
                        onValueChange = { lateMins = it },
                        label = { Text("Minutes late (<15m is not stored as incident)") },
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mins = if (selectedFlag == PunctualityFlag.LATE) (lateMins.toIntOrNull() ?: 15) else 0
                    onConfirmStart(selectedFlag.key, mins)
                },
                modifier = Modifier.testTag("confirm_start_session_button")
            ) {
                Text("Record Start")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompleteSessionDialog(
    bundle: AssignmentBundle,
    record: SessionRecord,
    isParentMode: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (
        courseIds: List<String>,
        topicIds: List<String>,
        method: String,
        noteCategory: String?,
        noteComment: String,
        createLateIncident: Boolean
    ) -> Unit
) {
    val selectedCourseIds = remember {
        mutableStateListOf<String>().apply {
            addAll(record.courseIds.ifEmpty { listOfNotNull(bundle.courses.firstOrNull()?.id) })
        }
    }
    val selectedTopicIds = remember {
        mutableStateListOf<String>().apply { addAll(record.topicIds) }
    }
    var method by remember { mutableStateOf(CoverageMethod.fromKey(record.methodUsed)) }
    var anythingToNote by remember { mutableStateOf(false) } // Defaulted to NO per spec!
    var selectedNoteCategory by remember { mutableStateOf(NoteCategory.CAME_PREPARED) }
    var noteComment by remember { mutableStateOf("") }
    var logLateIncident by remember {
        mutableStateOf(record.punctualityFlag == "late" && record.lateMinutes >= 15 && !isParentMode)
    }

    val availableTopics = bundle.topics.filter { it.courseId in selectedCourseIds }
    val noteOptions = if (isParentMode) {
        NoteCategory.entries.filter { it.noteType == "positive" }
    } else {
        NoteCategory.entries
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Post-Session Log (<30s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Courses covered", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    bundle.courses.forEach { course ->
                        val selected = course.id in selectedCourseIds
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (selected) selectedCourseIds.remove(course.id)
                                else selectedCourseIds.add(course.id)
                            },
                            label = { Text(course.code) }
                        )
                    }
                }

                if (availableTopics.isNotEmpty()) {
                    Text("Topics / Chapters covered", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableTopics.take(12).forEach { topic ->
                            val selected = topic.id in selectedTopicIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (selected) selectedTopicIds.remove(topic.id)
                                    else selectedTopicIds.add(topic.id)
                                },
                                label = { Text(topic.title) }
                            )
                        }
                    }
                }

                DropdownPicker(
                    label = "Method used",
                    selectedLabel = method.label,
                    options = CoverageMethod.entries.map { it to it.label },
                    onSelected = { method = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Anything to note?", style = MaterialTheme.typography.titleSmall)
                    Switch(checked = anythingToNote, onCheckedChange = { anythingToNote = it })
                }

                if (anythingToNote) {
                    DropdownPicker(
                        label = "Behavior / Exception Note (Teacher & Student only)",
                        selectedLabel = "${selectedNoteCategory.noteType.uppercase()}: ${selectedNoteCategory.label}",
                        options = noteOptions.map { it to "${it.noteType.uppercase()}: ${it.label}" },
                        onSelected = { selectedNoteCategory = it }
                    )
                    OutlinedTextField(
                        value = noteComment,
                        onValueChange = { noteComment = it },
                        label = { Text("Optional short factual comment") }
                    )
                }

                if (!isParentMode && record.punctualityFlag == "late" && record.lateMinutes >= 15) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Log 15+ min late incident", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = logLateIncident, onCheckedChange = { logLateIncident = it })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        selectedCourseIds.toList(),
                        selectedTopicIds.toList(),
                        method.key,
                        if (anythingToNote) selectedNoteCategory.key else null,
                        noteComment,
                        logLateIncident
                    )
                },
                modifier = Modifier.testTag("save_post_session_log_button")
            ) {
                Text("Save Session")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Later") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddPlannedSessionDialog(
    courses: List<Course>,
    onDismiss: () -> Unit,
    onSave: (date: String, time: String, duration: Int, courseIds: List<String>, type: String, notes: String) -> Unit
) {
    var date by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var startTime by remember { mutableStateOf("17:00") }
    var duration by remember { mutableIntStateOf(60) }
    var sessionType by remember { mutableStateOf(SessionType.REGULAR) }
    var notes by remember { mutableStateOf("") }
    val pickedCourses = remember {
        mutableStateListOf<String>().apply { courses.firstOrNull()?.id?.let { add(it) } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Session Slot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(value = startTime, onValueChange = { startTime = it }, label = { Text("Start Time (HH:mm)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(45, 60, 90).forEach { mins ->
                        FilterChip(
                            selected = duration == mins,
                            onClick = { duration = mins },
                            label = { Text("${mins}m") }
                        )
                    }
                }
                DropdownPicker(
                    label = "Session Type",
                    selectedLabel = sessionType.label,
                    options = SessionType.entries.map { it to it.label },
                    onSelected = { sessionType = it }
                )
                if (courses.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        courses.forEach { c ->
                            val sel = c.id in pickedCourses
                            FilterChip(
                                selected = sel,
                                onClick = { if (sel) pickedCourses.remove(c.id) else pickedCourses.add(c.id) },
                                label = { Text(c.code) }
                            )
                        }
                    }
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Focus notes (optional)") })
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(date, startTime, duration, pickedCourses.toList(), sessionType.key, notes)
            }) {
                Text("Add Slot")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
