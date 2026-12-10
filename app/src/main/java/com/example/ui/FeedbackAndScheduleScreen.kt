package com.example.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.ComprehensionIssue
import com.example.data.model.Incident
import com.example.data.model.IncidentReason
import com.example.data.model.NoteCategory
import com.example.data.model.PlannedSession
import com.example.data.model.RescheduleRequest
import com.example.data.model.SessionRecord
import com.example.data.model.Topic
import com.example.data.model.UnderstandingLevel
import com.example.data.model.UserRole
import com.example.viewmodel.AssignmentBundle
import com.example.viewmodel.TutorViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FeedbackAndScheduleScreen(
    bundle: AssignmentBundle,
    viewModel: TutorViewModel
) {
    val assignment = bundle.assignment
    val isTeacher = bundle.activeRole == UserRole.TEACHER
    val isStudent = bundle.activeRole == UserRole.STUDENT
    val isSupervisor = bundle.activeRole == UserRole.SUPERVISOR
    val isSolo = assignment.mode == "solo"
    val isParent = assignment.mode == "parent"

    var postSessionTarget by remember { mutableStateOf<SessionRecord?>(null) }
    var showRequestRescheduleFor by remember { mutableStateOf<PlannedSession?>(null) }
    var showPickSessionForReschedule by remember { mutableStateOf(false) }
    var respondRescheduleTarget by remember { mutableStateOf<RescheduleRequest?>(null) }
    var showAttendanceModal by remember { mutableStateOf(false) }
    var showManualIncidentDialog by remember { mutableStateOf(false) }
    var showCheckInDialog by remember { mutableStateOf(false) }
    var showEscalationDialog by remember { mutableStateOf(false) }

    val pendingStudentForms = remember(bundle.sessionRecords) {
        bundle.sessionRecords.filter { it.detailState == "completed" && !it.studentFeedbackSubmitted }
    }
    val topicById = remember(bundle.topics) { bundle.topics.associateBy { it.id } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. STUDENT POST-SESSION FEEDBACK FORMS (Dual Form + Behavior Notes at End)
        if ((isStudent || isSolo) && !isSupervisor) {
            item {
                SectionTitle(
                    title = "Post-Session Reflection",
                    subtitle = "Comprehension signals go to your teacher; teaching evaluation goes confidentially to your supervisor.",
                    trailing = if (!isParent && !isSolo) {
                        {
                            OutlinedButton(
                                onClick = { showAttendanceModal = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("view_attendance_record_button")
                            ) {
                                Text("Attendance")
                            }
                        }
                    } else null
                )
            }

            if (pendingStudentForms.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.AssignmentTurnedIn,
                        title = "All caught up",
                        description = "When a session is completed by your teacher, your 1-minute reflection & topic check unlocks here."
                    )
                }
            } else {
                items(pendingStudentForms, key = { "pending_${it.id}" }) { record ->
                    val topicNames = record.topicIds.mapNotNull { topicById[it]?.title }.joinToString(", ")
                    val attachedNotes = bundle.sessionNotes.filter { it.sessionRecordId == record.id }
                    ScholarlyCard(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    ) {
                        Text(
                            text = "SESSION READY FOR REFLECTION · ${record.date}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${formatMillisTime(record.actualStartTimeMs)} – ${formatMillisTime(record.actualEndTimeMs)}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = topicNames.ifBlank { "General session coverage" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (attachedNotes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${attachedNotes.size} teacher note(s) will appear at the end of your form.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { postSessionTarget = record },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_student_feedback_button")
                        ) {
                            Text("Open Reflection Form")
                        }
                    }
                }
            }
        }

        // 2. RESCHEDULE WORKFLOW (Offline-safe state machine)
        if (!isSupervisor) {
            item {
                val upcomingSessions = bundle.plannedSessions.filter { it.status == "planned" }
                SectionTitle(
                    title = "Reschedule Requests",
                    // Fix 14: saves wait for the server, so be honest about offline.
                    subtitle = "Without signal, requests are kept on this phone and sent when you're back online. The screen may wait until then.",
                    trailing = {
                        if (upcomingSessions.isNotEmpty() && !isSolo) {
                            OutlinedButton(
                                onClick = { showPickSessionForReschedule = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("request_reschedule_button")
                            ) {
                                Icon(Icons.Default.EventRepeat, contentDescription = "Request reschedule", modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Reschedule")
                            }
                        }
                    }
                )
            }

            if (bundle.rescheduleRequests.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.CalendarToday,
                        title = "No reschedule requests",
                        description = "Proposed slot changes from either student or teacher appear here with approve, decline, or counter-propose actions."
                    )
                }
            } else {
                items(bundle.rescheduleRequests, key = { it.id }) { req ->
                    val badgeColor = when (req.state) {
                        "approved" -> MaterialTheme.colorScheme.tertiaryContainer
                        "declined" -> MaterialTheme.colorScheme.errorContainer
                        "counter_proposed" -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    ScholarlyCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Original: ${req.originalSlot}", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    text = "Proposed: ${req.proposedDate} at ${req.proposedTime}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "By ${req.requesterRole.replaceFirstChar { it.uppercase() }} · Reason: ${req.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (req.state == "counter_proposed" && req.counterDate.isNotBlank()) {
                                    Text(
                                        text = "Counter-proposal: ${req.counterDate} at ${req.counterTime}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                if (req.responseNote.isNotBlank()) {
                                    Text(
                                        text = "Note: ${req.responseNote}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            Surface(color = badgeColor, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    text = req.state.replace('_', ' ').uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        // Fix 9: whoever acted last waits; the other person (teacher or
                        // student) answers. Older requests without lastActorUid count the
                        // requester as the last actor. The database rules enforce the same.
                        // Same in web/app.js (canAnswerReschedule).
                        val me = viewModel.currentUserId
                        val lastActor = req.lastActorUid.ifBlank { req.requesterUid }
                        val canRespond = (isTeacher || isStudent) &&
                            (req.state == "requested" || req.state == "counter_proposed") &&
                            (me == req.teacherUid || me == req.studentUid) &&
                            me != lastActor

                        if (canRespond) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.respondReschedule(assignment.id, req, "approved") },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Approve")
                                }
                                OutlinedButton(
                                    onClick = { respondRescheduleTarget = req },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Counter / Decline")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. BEHAVIOR NOTES (Teacher + Student ONLY — NEVER Supervisor!)
        if (isTeacher || isStudent) {
            item {
                SectionTitle(
                    title = "Session Behavior Notes",
                    subtitle = "Private to Teacher & Student only (never shown to Supervisor)"
                )
            }
            val visibleNotes = if (isParent) {
                bundle.sessionNotes.filter { it.noteType == "positive" }
            } else {
                bundle.sessionNotes
            }
            if (visibleNotes.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.RateReview,
                        title = "No behavior notes logged",
                        description = if (isParent) {
                            "Positive progress notes added during session wrap-up appear here."
                        } else {
                            "Optional positive observations and exception notes appear here and at the end of student reflections."
                        }
                    )
                }
            } else {
                items(visibleNotes.take(10), key = { it.id }) { note ->
                    val isConcern = note.noteType == "concern"
                    ScholarlyCard(
                        containerColor = if (isConcern) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f)
                        }
                    ) {
                        Text(
                            text = "${note.noteType.uppercase()} · ${NoteCategory.fromKey(note.category).label}",
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (note.comment.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(note.comment, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            text = formatTimestampLabel(note.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 4. TEACHER INCIDENTS, CHECK-INS & DELIBERATE ESCALATION (Hidden in Parent mode)
        if (isTeacher && !isParent && !isSolo) {
            item {
                SectionTitle(
                    title = "Incidents & Check-Ins",
                    subtitle = "Supervisor never sees raw incidents unless you explicitly escalate",
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { showManualIncidentDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("+ Incident")
                            }
                        }
                    }
                )
            }

            if (bundle.incidents.isEmpty()) {
                item {
                    ScholarlyCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            "No attendance or punctuality incidents logged.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                items(bundle.incidents, key = { it.id }) { inc ->
                    ScholarlyCard(
                        containerColor = if (inc.voided) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = inc.category.replace('_', ' ').uppercase() + if (inc.voided) " (VOIDED)" else "",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "${formatMillisDateTime(inc.occurredAtMs)} · Student reason: ${IncidentReason.fromKey(inc.studentReason).label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { viewModel.voidIncident(assignment.id, inc.id, !inc.voided) }) {
                                Text(if (inc.voided) "Restore" else "Void")
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showCheckInDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Log Check-In (${bundle.checkIns.size})")
                    }
                    Button(
                        onClick = { showEscalationDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("escalate_to_supervisor_button")
                    ) {
                        Icon(Icons.Default.ReportProblem, contentDescription = "Escalate", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Escalate")
                    }
                }
            }
        }

        // 5. CONFIDENTIAL TEACHING FEEDBACK SUMMARY (Student + Supervisor + Monthly Anonymous Averages)
        if (isSupervisor) {
            item {
                SectionTitle(
                    title = "Confidential Teaching Feedback",
                    subtitle = "Direct student session ratings (never shown individually to Teacher)"
                )
            }
            if (bundle.teachingFeedback.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.VerifiedUser,
                        title = "No teaching evaluations yet",
                        description = "Student post-session ratings (1–5) on pace, clarity, method, and delivery appear here confidentially."
                    )
                }
            } else {
                items(bundle.teachingFeedback, key = { it.id }) { fb ->
                    ScholarlyCard {
                        Text("Month ${fb.monthKey}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Pace ${fb.paceRating}/5 · Clarity ${fb.clarityRating}/5 · Method ${fb.methodRating}/5 · Delivery ${fb.deliveryRating}/5",
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (fb.comment.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(fb.comment, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else if (isTeacher && bundle.teachingFeedbackMonthly.isNotEmpty()) {
            item {
                SectionTitle(
                    title = "Monthly Teaching Feedback Aggregates",
                    subtitle = "Anonymized monthly averages only — individual session ratings stay confidential"
                )
            }
            items(bundle.teachingFeedbackMonthly, key = { it.id }) { agg ->
                val count = agg.responseCount.coerceAtLeast(1).toDouble()
                ScholarlyCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Text("${agg.monthKey} (${agg.responseCount} response(s))", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = String.format(
                            Locale.US,
                            "Pace %.1f · Clarity %.1f · Method %.1f · Delivery %.1f",
                            agg.paceSum / count,
                            agg.claritySum / count,
                            agg.methodSum / count,
                            agg.deliverySum / count
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }

    // Student Post-Session Form Dialog (Comprehension + Confidential Teaching Feedback + Reason + Behavior Notes at END!)
    val reflectionRecord = postSessionTarget
    if (reflectionRecord != null) {
        StudentPostSessionDialog(
            bundle = bundle,
            record = reflectionRecord,
            onDismiss = { postSessionTarget = null },
            onSubmit = { topicRatings, pace, clarity, method, delivery, comment, inc, reason ->
                viewModel.submitPostSessionFeedback(
                    assignment, reflectionRecord, topicRatings, pace, clarity, method, delivery, comment, inc, reason
                )
                postSessionTarget = null
            }
        )
    }

    // Pick Session to Reschedule
    if (showPickSessionForReschedule) {
        val upcoming = bundle.plannedSessions.filter { it.status == "planned" }
        AlertDialog(
            onDismissRequest = { showPickSessionForReschedule = false },
            title = { Text("Select Session to Reschedule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    upcoming.forEach { s ->
                        OutlinedButton(
                            onClick = {
                                showPickSessionForReschedule = false
                                showRequestRescheduleFor = s
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${s.date} · ${s.startTime} (${s.durationMinutes}m)")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPickSessionForReschedule = false }) { Text("Cancel") } }
        )
    }

    // Create Reschedule Request Dialog
    val reschedSession = showRequestRescheduleFor
    if (reschedSession != null) {
        var proposedDate by remember { mutableStateOf(reschedSession.date) }
        var proposedTime by remember { mutableStateOf(reschedSession.startTime) }
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRequestRescheduleFor = null },
            title = { Text("Propose New Slot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Original: ${reschedSession.date} at ${reschedSession.startTime}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = proposedDate, onValueChange = { proposedDate = it }, label = { Text("Proposed Date (YYYY-MM-DD)") }, singleLine = true)
                    OutlinedTextField(value = proposedTime, onValueChange = { proposedTime = it }, label = { Text("Proposed Time (HH:MM)") }, singleLine = true)
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Reason") })
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.requestReschedule(
                            assignment, reschedSession, bundle.activeRole.key, proposedDate, proposedTime, reason
                        )
                        showRequestRescheduleFor = null
                    },
                    enabled = reason.isNotBlank()
                ) { Text("Send Request") }
            },
            dismissButton = { TextButton(onClick = { showRequestRescheduleFor = null }) { Text("Cancel") } }
        )
    }

    // Counter / Decline Reschedule Dialog
    val respondTarget = respondRescheduleTarget
    if (respondTarget != null) {
        var counterDate by remember { mutableStateOf(respondTarget.proposedDate) }
        var counterTime by remember { mutableStateOf(respondTarget.proposedTime) }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { respondRescheduleTarget = null },
            title = { Text("Respond to Reschedule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = counterDate, onValueChange = { counterDate = it }, label = { Text("Counter Date (if proposing)") }, singleLine = true)
                    OutlinedTextField(value = counterTime, onValueChange = { counterTime = it }, label = { Text("Counter Time (HH:MM)") }, singleLine = true)
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Response Note") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.respondReschedule(assignment.id, respondTarget, "counter_proposed", counterDate, counterTime, note)
                    respondRescheduleTarget = null
                }) { Text("Counter-Propose") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.respondReschedule(assignment.id, respondTarget, "declined", note = note)
                    respondRescheduleTarget = null
                }) { Text("Decline") }
            }
        )
    }

    // Student On-Request Attendance Record Dialog (Dates & Reasons ONLY, NO percentage/badge)
    if (showAttendanceModal) {
        AlertDialog(
            onDismissRequest = { showAttendanceModal = false },
            title = { Text("Attendance Record") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Plain record of logged sessions and any stated reasons. No score or percentage is computed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (bundle.sessionRecords.isEmpty() && bundle.incidents.isEmpty()) {
                        Text("No attendance entries yet.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        bundle.sessionRecords.forEach { rec ->
                            Text(
                                text = "• ${rec.date} (${formatMillisTime(rec.actualStartTimeMs)}): ${rec.punctualityFlag.replace('_', ' ')}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        bundle.incidents.filter { !it.voided }.forEach { inc ->
                            Text(
                                text = "• Incident ${formatMillisDateTime(inc.occurredAtMs)}: ${inc.category.replace('_', ' ')} — Reason: ${IncidentReason.fromKey(inc.studentReason).label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAttendanceModal = false }) { Text("Close") } }
        )
    }

    // Manual Incident Dialog (Teacher)
    if (showManualIncidentDialog) {
        var cat by remember { mutableStateOf("unexplained_absence") }
        val latestRecordId = bundle.sessionRecords.firstOrNull()?.id ?: "manual_${System.currentTimeMillis()}"
        AlertDialog(
            onDismissRequest = { showManualIncidentDialog = false },
            title = { Text("Log Attendance Incident") },
            text = {
                DropdownPicker(
                    label = "Category",
                    selectedLabel = cat.replace('_', ' ').uppercase(),
                    options = listOf(
                        "late_15_plus" to "Late 15+ minutes",
                        "unexplained_absence" to "Unexplained absence",
                        "no_show_30_plus" to "No-show (30+ min)",
                        "declined_under_24h" to "Declined under 24h notice"
                    ),
                    onSelected = { cat = it }
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.logIncident(assignment, latestRecordId, cat)
                    showManualIncidentDialog = false
                }) { Text("Save Incident") }
            },
            dismissButton = { TextButton(onClick = { showManualIncidentDialog = false }) { Text("Cancel") } }
        )
    }

    // Check-In Dialog (Teacher)
    if (showCheckInDialog) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCheckInDialog = false },
            title = { Text("Log Student Check-In") },
            text = {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("What was discussed with the student?") }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val activeIds = bundle.incidents.filter { !it.voided }.take(5).map { it.id }
                        viewModel.logCheckIn(assignment, note, activeIds)
                        showCheckInDialog = false
                    },
                    enabled = note.isNotBlank()
                ) { Text("Save Check-In") }
            },
            dismissButton = { TextButton(onClick = { showCheckInDialog = false }) { Text("Cancel") } }
        )
    }

    // Escalation Builder Dialog (Teacher -> Supervisor)
    if (showEscalationDialog) {
        val activeIncidents = bundle.incidents.filter { !it.voided }
        var title by remember { mutableStateOf("Attendance / Progress Pattern Escalation") }
        var summary by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEscalationDialog = false },
            title = { Text("Escalate to Supervisor") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Supervisor does NOT see private behavior notes or raw incidents until you assemble and send this escalation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Escalation Title") }, singleLine = true)
                    OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text("Context & Summary") })
                    Text(
                        text = "Auto-attached evidence: ${activeIncidents.size} active incident(s), ${bundle.checkIns.size} check-in(s)",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val evidence = activeIncidents.map {
                            "${formatMillisDateTime(it.occurredAtMs)}: ${it.category} (reason: ${it.studentReason})"
                        }
                        val checkSummary = bundle.checkIns.firstOrNull()?.note ?: "Check-in logged prior to escalation"
                        viewModel.createEscalation(assignment, title, summary, evidence, checkSummary)
                        showEscalationDialog = false
                    },
                    enabled = title.isNotBlank() && summary.isNotBlank()
                ) { Text("Send to Supervisor") }
            },
            dismissButton = { TextButton(onClick = { showEscalationDialog = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudentPostSessionDialog(
    bundle: AssignmentBundle,
    record: SessionRecord,
    onDismiss: () -> Unit,
    onSubmit: (
        topicRatings: List<Triple<Topic, String, String>>,
        pace: Int,
        clarity: Int,
        method: Int,
        delivery: Int,
        comment: String,
        incidentToUpdate: Incident?,
        incidentReason: String?
    ) -> Unit
) {
    val coveredTopics = bundle.topics.filter { it.id in record.topicIds }
        .ifEmpty { bundle.topics.filter { it.courseId in record.courseIds }.take(4) }

    val understandingMap = remember {
        mutableStateMapOf<String, UnderstandingLevel>().apply {
            coveredTopics.forEach { put(it.id, UnderstandingLevel.UNDERSTOOD) }
        }
    }
    val issueMap = remember {
        mutableStateMapOf<String, ComprehensionIssue>().apply {
            coveredTopics.forEach { put(it.id, ComprehensionIssue.NONE) }
        }
    }

    var pace by remember { mutableIntStateOf(4) }
    var clarity by remember { mutableIntStateOf(4) }
    var method by remember { mutableIntStateOf(4) }
    var delivery by remember { mutableIntStateOf(4) }
    var comment by remember { mutableStateOf("") }

    val openIncident = bundle.incidents.firstOrNull {
        it.sessionRecordId == record.id && !it.voided && it.studentReason == "pending"
    }
    var selectedReason by remember { mutableStateOf(IncidentReason.TRAFFIC) }

    val attachedNotes = bundle.sessionNotes.filter {
        it.sessionRecordId == record.id &&
            !(bundle.assignment.mode == "parent" && it.noteType == "concern")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Session Reflection (${record.date})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("1. Topic Comprehension (shared with Teacher)", style = MaterialTheme.typography.titleSmall)
                if (coveredTopics.isEmpty()) {
                    Text("No specific topics attached to this session.", style = MaterialTheme.typography.bodySmall)
                } else {
                    coveredTopics.forEach { topic ->
                        val level = understandingMap[topic.id] ?: UnderstandingLevel.UNDERSTOOD
                        val issue = issueMap[topic.id] ?: ComprehensionIssue.NONE
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(topic.title, style = MaterialTheme.typography.bodyMedium)
                            DropdownPicker(
                                label = "Understanding",
                                selectedLabel = level.label,
                                options = listOf(
                                    UnderstandingLevel.UNDERSTOOD,
                                    UnderstandingLevel.PARTIAL,
                                    UnderstandingLevel.UNCLEAR
                                ).map { it to it.label },
                                onSelected = { understandingMap[topic.id] = it }
                            )
                            if (level != UnderstandingLevel.UNDERSTOOD) {
                                DropdownPicker(
                                    label = "Flag specific issue",
                                    selectedLabel = issue.label,
                                    options = ComprehensionIssue.entries.map { it to it.label },
                                    onSelected = { issueMap[topic.id] = it }
                                )
                            }
                        }
                    }
                }

                if (openIncident != null) {
                    Text("2. Attendance Reason (shared with Teacher)", style = MaterialTheme.typography.titleSmall)
                    DropdownPicker(
                        label = "What caused the delay?",
                        selectedLabel = selectedReason.label,
                        options = IncidentReason.entries.filter { it != IncidentReason.PENDING }.map { it to it.label },
                        onSelected = { selectedReason = it }
                    )
                }

                if (bundle.assignment.mode != "solo") {
                    Text("Confidential Teaching Feedback (Supervisor only)", style = MaterialTheme.typography.titleSmall)
                    RatingChipsRow("Pace", pace) { pace = it }
                    RatingChipsRow("Clarity", clarity) { clarity = it }
                    RatingChipsRow("Method", method) { method = it }
                    RatingChipsRow("Delivery", delivery) { delivery = it }
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it },
                        label = { Text("Optional confidential comment") }
                    )
                }

                // Behavior Notes delivered AT THE END of the form per spec!
                if (attachedNotes.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("TEACHER SESSION NOTES", style = MaterialTheme.typography.labelSmall)
                            attachedNotes.forEach { n ->
                                Text(
                                    text = "• ${NoteCategory.fromKey(n.category).label}${if (n.comment.isNotBlank()) " — ${n.comment}" else ""}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val ratings = coveredTopics.map { topic ->
                        Triple(
                            topic,
                            (understandingMap[topic.id] ?: UnderstandingLevel.UNDERSTOOD).key,
                            (issueMap[topic.id] ?: ComprehensionIssue.NONE).key
                        )
                    }
                    onSubmit(
                        ratings, pace, clarity, method, delivery, comment,
                        openIncident, openIncident?.let { selectedReason.key }
                    )
                },
                modifier = Modifier.testTag("submit_student_feedback_button")
            ) {
                Text("Submit")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Later") } }
    )
}

@Composable
private fun RatingChipsRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..5).forEach { n ->
                FilterChip(
                    selected = value == n,
                    onClick = { onChange(n) },
                    label = { Text("$n") }
                )
            }
        }
    }
}
