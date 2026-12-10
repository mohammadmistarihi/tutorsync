package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Report
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import com.example.data.model.Escalation
import com.example.data.model.TutorAnalytics
import com.example.data.model.TutoringAssignment
import com.example.data.model.UserRole
import com.example.viewmodel.AssignmentBundle
import com.example.viewmodel.TutorViewModel

@Composable
fun DeliverablesAndSettingsScreen(
    bundle: AssignmentBundle,
    allAssignments: List<TutoringAssignment>,
    viewModel: TutorViewModel,
    onOpenNewWorkspace: () -> Unit,
    onOpenJoinCode: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val assignment = bundle.assignment
    val isTeacher = bundle.activeRole == UserRole.TEACHER
    val isSupervisor = bundle.activeRole == UserRole.SUPERVISOR
    val isSolo = assignment.mode == "solo"

    var reportStatus by remember(assignment.id, assignment.reportStatus) {
        mutableStateOf(assignment.reportStatus.ifBlank { "not_started" })
    }
    var reportText by remember(assignment.id, assignment.descriptiveReportText) {
        mutableStateOf(assignment.descriptiveReportText)
    }
    var lateCount by remember(assignment.id, assignment.lateThresholdCount) {
        mutableStateOf(assignment.lateThresholdCount.toString())
    }
    var lateWeeks by remember(assignment.id, assignment.lateThresholdWeeks) {
        mutableStateOf(assignment.lateThresholdWeeks.toString())
    }
    var noShowCount by remember(assignment.id, assignment.noShowThresholdCount) {
        mutableStateOf(assignment.noShowThresholdCount.toString())
    }
    var noShowWeeks by remember(assignment.id, assignment.noShowThresholdWeeks) {
        mutableStateOf(assignment.noShowThresholdWeeks.toString())
    }
    var agingWeeks by remember(assignment.id, assignment.agingWeeks) {
        mutableStateOf(assignment.agingWeeks.toString())
    }
    var respondEscalation by remember { mutableStateOf<Escalation?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. SUPERVISOR ESCALATION INBOX
        if (isSupervisor) {
            item {
                SectionTitle(
                    title = "Supervisor Oversight Inbox",
                    subtitle = "Escalated patterns with teacher-assembled evidence & check-ins"
                )
            }
            if (bundle.escalations.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.Report,
                        title = "No escalations",
                        description = "Private behavior notes and minor incidents remain with the teacher unless escalated here."
                    )
                }
            } else {
                items(bundle.escalations, key = { it.id }) { esc ->
                    ScholarlyCard {
                        Text(esc.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Status: ${esc.status.uppercase()} · ${formatTimestampLabel(esc.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(esc.summary, style = MaterialTheme.typography.bodyMedium)
                        if (esc.checkInSummary.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("Prior Check-In: ${esc.checkInSummary}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (esc.evidenceItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            esc.evidenceItems.forEach { ev ->
                                Text("• $ev", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (esc.supervisorResponse.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("Your Response: ${esc.supervisorResponse}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { respondEscalation = esc },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Update Status / Respond")
                        }
                    }
                }
            }
        }

        // 2. SEMESTER DELIVERABLES (Descriptive Report + 4-Folder Readiness)
        item {
            SectionTitle(
                title = "Semester Deliverables",
                subtitle = "Descriptive report & 4-folder Google Drive completeness"
            )
        }

        item {
            ScholarlyCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Descriptive Report", style = MaterialTheme.typography.titleLarge)
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = reportStatus.replace('_', ' ').uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))

                if (isTeacher || isSolo) {
                    DropdownPicker(
                        label = "Report Status",
                        selectedLabel = reportStatus.replace('_', ' ').uppercase(),
                        options = listOf(
                            "not_started" to "Not started",
                            "draft" to "Draft",
                            "ready" to "Ready for review",
                            "submitted" to "Submitted"
                        ),
                        onSelected = { reportStatus = it }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = reportText,
                        onValueChange = { reportText = it },
                        label = { Text("Semester Descriptive Report") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                reportText = TutorAnalytics.buildDescriptiveReportDraft(
                                    assignment, bundle.standings, bundle.sessionRecords,
                                    bundle.sessionNotes, bundle.comprehensionEntries
                                )
                                if (reportStatus == "not_started") reportStatus = "draft"
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Auto-Draft")
                        }
                        Button(
                            onClick = {
                                viewModel.saveThresholdsAndReport(
                                    assignment,
                                    lateCount.toIntOrNull() ?: 3,
                                    lateWeeks.toIntOrNull() ?: 2,
                                    noShowCount.toIntOrNull() ?: 2,
                                    noShowWeeks.toIntOrNull() ?: 4,
                                    agingWeeks.toIntOrNull() ?: 7,
                                    reportStatus,
                                    reportText
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Save Report")
                        }
                    }
                } else {
                    Text(
                        text = reportText.ifBlank { "No descriptive report drafted yet." },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        // 3. INVITE CODES, WORKSPACES & WEB PORTAL SYNC
        item {
            SectionTitle(
                title = "Workspaces, Invites & Web Sync",
                subtitle = "Full real-time sync with TutorSync Web Portal"
            )
        }

        item {
            ScholarlyCard {
                Text("Assignment: ${assignment.title}", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Mode: ${assignment.mode.replace('_', ' ')} · Teacher: ${assignment.teacherName.ifBlank { "You" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // One line per seat: "joined" once filled; otherwise the code, plus a
                // "New code" button for the teacher. Same in web/app.js (inviteSeatHtml).
                if (assignment.mode != "solo") {
                    Spacer(modifier = Modifier.height(8.dp))
                    InviteSeatRow(
                        label = "Student",
                        code = assignment.studentInviteCode,
                        filled = assignment.studentUid.isNotBlank(),
                        isTeacher = isTeacher,
                        color = MaterialTheme.colorScheme.primary,
                        onNewCode = { viewModel.replaceInviteCode(assignment, "student") }
                    )
                }
                if (assignment.mode == "teacher_student") {
                    InviteSeatRow(
                        label = "Supervisor",
                        code = assignment.supervisorInviteCode,
                        filled = assignment.supervisorUid.isNotBlank(),
                        isTeacher = isTeacher,
                        color = MaterialTheme.colorScheme.secondary,
                        onNewCode = { viewModel.replaceInviteCode(assignment, "supervisor") }
                    )
                }
                val hasEmptySeat = (assignment.mode != "solo" && assignment.studentUid.isBlank()) ||
                    (assignment.mode == "teacher_student" && assignment.supervisorUid.isBlank())
                if (isTeacher && hasEmptySeat) {
                    Text(
                        text = "Codes expire 7 days after they're made. If one stops working, make a new one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isTeacher && assignment.mode == "teacher_student") {
                    Spacer(modifier = Modifier.height(10.dp))
                    val selfLinked = assignment.studentUid == viewModel.currentUserId
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Self-Student Preview Mode", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Test Student alarms & reflection forms on this account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = selfLinked,
                            onCheckedChange = { viewModel.toggleSelfStudentLink(assignment, it) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenNewWorkspace,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("+ New Workspace")
                    }
                    OutlinedButton(
                        onClick = onOpenJoinCode,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Join Invite Code")
                    }
                }

                if (allAssignments.size > 1) {
                    Spacer(modifier = Modifier.height(10.dp))
                    DropdownPicker(
                        label = "Switch Active Assignment",
                        selectedLabel = assignment.title,
                        options = allAssignments.map { it.id to "${it.title} (${it.mode})" },
                        onSelected = { viewModel.selectAssignment(it) }
                    )
                }
            }
        }

        // Web Portal Sync Info Card
        item {
            ScholarlyCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("SYNCHRONIZED WEBSITE PORTAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Sign in with the same Google account on the TutorSync Web Portal for table grade entry, full supervisor oversight, and Saturday plan editing.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Project: gen-lang-client-0140437376 · DB: ai-studio-android-tutorsyn-8a71fca2-7562-4d18-8b8d-db8c64094061",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://gen-lang-client-0140437376.web.app"))
                            )
                        } catch (_: Exception) {
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Open Hosted Web Portal")
                }
            }
        }

        // 4. CONFIGURABLE TEACHER THRESHOLDS
        if (isTeacher && assignment.mode == "teacher_student") {
            item {
                ScholarlyCard {
                    Text("Incident Pattern Thresholds", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Advisory nudges only — you always decide when to check in or escalate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = lateCount,
                            onValueChange = { lateCount = it },
                            label = { Text("Late count") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = lateWeeks,
                            onValueChange = { lateWeeks = it },
                            label = { Text("In weeks") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = noShowCount,
                            onValueChange = { noShowCount = it },
                            label = { Text("No-show count") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = noShowWeeks,
                            onValueChange = { noShowWeeks = it },
                            label = { Text("In weeks") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = agingWeeks,
                        onValueChange = { agingWeeks = it },
                        label = { Text("Incident aging window (6–8 weeks)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            viewModel.saveThresholdsAndReport(
                                assignment,
                                lateCount.toIntOrNull() ?: 3,
                                lateWeeks.toIntOrNull() ?: 2,
                                noShowCount.toIntOrNull() ?: 2,
                                noShowWeeks.toIntOrNull() ?: 4,
                                (agingWeeks.toIntOrNull() ?: 7).coerceIn(1, 16),
                                reportStatus,
                                reportText
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Save Thresholds")
                    }
                }
            }
        }

        // 5. SIGN OUT
        item {
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("sign_out_button")
            ) {
                Text("Sign out (${viewModel.userDisplayName.ifBlank { "Google Account" }})")
            }
        }
    }

    // Supervisor Escalation Response Dialog
    val escTarget = respondEscalation
    if (escTarget != null) {
        var newStatus by remember { mutableStateOf(escTarget.status) }
        var responseText by remember { mutableStateOf(escTarget.supervisorResponse) }
        AlertDialog(
            onDismissRequest = { respondEscalation = null },
            title = { Text("Supervisor Escalation Response") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownPicker(
                        label = "Status",
                        selectedLabel = newStatus.uppercase(),
                        options = listOf(
                            "open" to "Open",
                            "acknowledged" to "Acknowledged",
                            "resolved" to "Resolved"
                        ),
                        onSelected = { newStatus = it }
                    )
                    OutlinedTextField(
                        value = responseText,
                        onValueChange = { responseText = it },
                        label = { Text("Supervisor Guidance / Response") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateEscalationStatus(assignment.id, escTarget.id, newStatus, responseText)
                    respondEscalation = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { respondEscalation = null }) { Text("Cancel") } }
        )
    }
}

/**
 * One invite seat. A filled seat shows "joined"; an empty seat shows its code and a
 * "New code" button, to the teacher only (codes act as passwords for the seat).
 * Same in web/app.js (inviteSeatHtml).
 */
@Composable
private fun InviteSeatRow(
    label: String,
    code: String,
    filled: Boolean,
    isTeacher: Boolean,
    color: androidx.compose.ui.graphics.Color,
    onNewCode: () -> Unit
) {
    if (filled) {
        Text(text = "$label: joined ✓", style = MaterialTheme.typography.titleSmall, color = color)
        return
    }
    if (!isTeacher) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label Invite Code: ${code.ifBlank { "—" }}",
            style = MaterialTheme.typography.titleSmall,
            color = color,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onNewCode) { Text("New code") }
    }
}
