package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.AssignmentMode

@Composable
fun OnboardingWorkspaceScreen(
    userDisplayName: String,
    onCreateAssignment: (title: String, mode: String, studentName: String, linkSelfAsStudent: Boolean) -> Unit,
    onJoinByCode: (code: String) -> Unit,
    onSignOut: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var studentName by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(AssignmentMode.TEACHER_STUDENT) }
    var linkSelfAsStudent by remember { mutableStateOf(false) }
    var inviteCode by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Welcome, ${userDisplayName.ifBlank { "Educator" }}",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Create a tutoring assignment workspace or join an existing one with an 8-character invite code. Every change syncs automatically with the Web Portal.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ScholarlyCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Join as Student or Supervisor",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Enter the invite code shared by the teacher from the Web Portal or mobile app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it.uppercase() },
                        label = { Text("Invite Code (e.g. STU7K2M9QX4PH)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_invite_code_input")
                    )
                    OutlinedButton(
                        onClick = { onJoinByCode(inviteCode) },
                        enabled = inviteCode.trim().length >= 4,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("join_workspace_button")
                    ) {
                        Text("Join Workspace")
                    }
                }
            }

            ScholarlyCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Create Tutoring Assignment",
                        style = MaterialTheme.typography.titleLarge
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Assignment Title (e.g. Fall 2026 Physics & Math)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("assignment_title_input")
                    )
                    Text(
                        text = "Workspace Mode",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AssignmentMode.entries.forEach { mode ->
                            FilterChip(
                                selected = selectedMode == mode,
                                onClick = { selectedMode = mode },
                                label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }

                    if (selectedMode != AssignmentMode.SOLO) {
                        OutlinedTextField(
                            value = studentName,
                            onValueChange = { studentName = it },
                            label = { Text("Student Name (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (selectedMode == AssignmentMode.TEACHER_STUDENT) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Also preview Student view on this account",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Leave off if another Google account will join as Student via invite code.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = linkSelfAsStudent,
                                onCheckedChange = { linkSelfAsStudent = it }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onCreateAssignment(title, selectedMode.key, studentName, linkSelfAsStudent)
                        },
                        enabled = title.trim().isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("create_assignment_button")
                    ) {
                        Text("Create & Start Syncing")
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Sign out")
            }
        }
    }
}
