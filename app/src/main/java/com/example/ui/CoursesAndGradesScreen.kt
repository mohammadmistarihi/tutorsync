package com.example.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.Assessment
import com.example.data.model.Course
import com.example.data.model.MaterialFolder
import com.example.data.model.UnderstandingLevel
import com.example.data.model.UserRole
import com.example.viewmodel.AssignmentBundle
import com.example.viewmodel.TutorViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun CoursesAndGradesScreen(
    bundle: AssignmentBundle,
    viewModel: TutorViewModel
) {
    val context = LocalContext.current
    val assignment = bundle.assignment
    val isTeacher = bundle.activeRole == UserRole.TEACHER
    val isSolo = assignment.mode == "solo"
    val canEditAcademic = isTeacher || isSolo

    var showAddCourseDialog by remember { mutableStateOf(false) }
    var addTopicForCourse by remember { mutableStateOf<Course?>(null) }
    var addAssessmentForCourse by remember { mutableStateOf<Course?>(null) }
    var enterScoreAssessment by remember { mutableStateOf<Assessment?>(null) }
    var addMaterialForCourse by remember { mutableStateOf<Course?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionTitle(
                title = "Courses, Readiness & Grades",
                subtitle = "Exam readiness weighted by student confidence + Drive course files",
                trailing = {
                    if (canEditAcademic) {
                        Button(
                            onClick = { showAddCourseDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("add_course_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add course", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Course")
                        }
                    }
                }
            )
        }

        // Honest Correlation Card
        item {
            ScholarlyCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "HONEST CORRELATION CHECK",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = bundle.correlation.verdict,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = bundle.correlation.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (bundle.standings.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.MenuBook,
                    title = "No courses added yet",
                    description = "Add courses manually first (topics and assessments attach cleanly without needing a syllabus PDF)."
                )
            }
        } else {
            items(bundle.standings, key = { it.course.id }) { standing ->
                val course = standing.course
                val courseTopics = bundle.topics.filter { it.courseId == course.id }
                val courseAssessments = bundle.assessments.filter { it.courseId == course.id }
                val courseMaterials = bundle.materials.filter { it.courseId == course.id }

                ScholarlyCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${course.code} · ${course.title}",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "${course.semester} · Target ${course.targetGrade.roundToInt()}% · ${course.schedule.ifBlank { "Flexible schedule" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Exam Readiness Bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Exam Readiness (covered × confidence)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = "${standing.examReadinessPercent}% (${standing.coveredExaminableCount}/${standing.totalExaminableCount})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { standing.examReadinessPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = MaterialTheme.colorScheme.tertiary
                    )

                    // Covered topics the student has not rated yet (same wording as the web portal)
                    if (standing.unratedCoveredCount > 0) {
                        val n = standing.unratedCoveredCount
                        val covered = standing.coveredExaminableCount
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (bundle.activeRole == UserRole.STUDENT) {
                                "⚠ $n covered ${if (n == 1) "topic" else "topics"} you haven't rated yet"
                            } else {
                                "⚠ $n of $covered covered ${if (covered == 1) "topic" else "topics"} not yet rated by the student"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Total of entered assessment weights, for whoever can edit them
                    // (same wording as weightTotalNote in web/app.js). Nothing shown
                    // for a course with no assessments yet.
                    if (canEditAcademic) {
                        val rounded = (standing.totalEnteredWeight * 10).roundToInt() / 10.0
                        val totalText = if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
                        if (standing.weightsNeedAttention) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "⚠ Assessment weights add up to $totalText%, not 100%. Standing and \"needed\" figures are unreliable until this is fixed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (standing.totalEnteredWeight > 0.0) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "✓ Weights add up to 100%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Weighted Standing & Needed on Remaining
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("CURRENT STANDING", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    text = standing.currentWeightedAverage?.let { "${it.roundToInt()}%" } ?: "Pending",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${standing.completedWeight.roundToInt()}% graded",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                // Over 100% needed is impossible, and 0% or less means the target is
                                // already secured, so neither is shown as a raw percentage.
                                // Same rules as neededForTargetDisplay in web/app.js.
                                val needed = standing.requiredAverageOnRemaining
                                val remainingText = "${standing.remainingWeight.roundToInt()}% remaining"
                                val (bigText, smallText) = when {
                                    needed == null -> "—" to remainingText
                                    needed > 100.0 -> "Out of reach" to "Best possible now: ${standing.maxReachableGrade.roundToInt()}%"
                                    needed <= 0.0 -> "Secured ✓" to "Target reached even with 0% on the rest"
                                    else -> "${needed.roundToInt()}%" to remainingText
                                }
                                Text("NEEDED FOR ${course.targetGrade.roundToInt()}%", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    text = bigText,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = smallText,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }

                    // Comprehension Check Mismatch Alerts
                    if (standing.comprehensionAlerts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("COMPREHENSION CHECK", style = MaterialTheme.typography.labelSmall)
                                standing.comprehensionAlerts.forEach { alert ->
                                    Text(alert, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    // Topics list
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Topics (${courseTopics.size})", style = MaterialTheme.typography.titleSmall)
                        if (canEditAcademic) {
                            TextButton(onClick = { addTopicForCourse = course }) {
                                Text("+ Topic")
                            }
                        }
                    }
                    courseTopics.forEach { topic ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${topic.chapterOrder}. ${topic.title}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${if (topic.covered) "Covered" else "Pending"} · ${UnderstandingLevel.fromKey(topic.latestUnderstanding).label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Assessments list (with mid-session grade entry!)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Assessments (${courseAssessments.size})", style = MaterialTheme.typography.titleSmall)
                        if (canEditAcademic) {
                            TextButton(onClick = { addAssessmentForCourse = course }) {
                                Text("+ Assessment")
                            }
                        }
                    }
                    courseAssessments.forEach { a ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${a.title} (${a.weight.roundToInt()}%)", style = MaterialTheme.typography.bodyMedium)
                                Text("${a.type.uppercase()} · ${a.date}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (a.score != null) {
                                Text(
                                    text = "${a.score.roundToInt()}/${a.maxScore.roundToInt()}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else if (canEditAcademic) {
                                OutlinedButton(
                                    onClick = { enterScoreAssessment = a },
                                    modifier = Modifier.height(40.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Enter Score")
                                }
                            } else {
                                Text("Outstanding", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // 4-Folder Course File Completeness + Google Drive References
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Course File (${standing.folderCompletenessCount}/4 folders)",
                            style = MaterialTheme.typography.titleSmall
                        )
                        TextButton(onClick = { addMaterialForCourse = course }) {
                            Text("+ Drive File")
                        }
                    }
                    MaterialFolder.entries.forEach { folder ->
                        val itemsInFolder = courseMaterials.filter { it.folderType == folder.key }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(folder.label, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = if (itemsInFolder.isEmpty()) "Empty" else "${itemsInFolder.size} file(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (itemsInFolder.isEmpty()) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
                            )
                        }
                        itemsInFolder.forEach { mat ->
                            TextButton(
                                onClick = {
                                    val url = if (mat.driveUrl.startsWith("http")) mat.driveUrl else "https://${mat.driveUrl}"
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    } catch (_: Exception) {
                                    }
                                }
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = mat.title, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(mat.title, modifier = Modifier.weight(1f, fill = false))
                                Spacer(modifier = Modifier.size(4.dp))
                                Icon(Icons.Default.OpenInNew, contentDescription = "Open Drive link", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // Add Course Dialog
    if (showAddCourseDialog) {
        var title by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var instructor by remember { mutableStateOf("") }
        var semester by remember { mutableStateOf("Fall 2026") }
        var schedule by remember { mutableStateOf("Sat/Mon 5:00 PM") }
        var target by remember { mutableStateOf("90") }
        // No two courses in the same semester with the same code or the same
        // title, ignoring capitals and extra spaces. Same rule on the web
        // (findDuplicateCourse).
        val norm = { s: String -> s.trim().replace(Regex("\\s+"), " ").uppercase() }
        val twin = bundle.courses.firstOrNull {
            norm(it.semester) == norm(semester) && (
                (code.isNotBlank() && norm(it.code) == norm(code)) ||
                    (title.isNotBlank() && norm(it.title) == norm(title))
                )
        }

        AlertDialog(
            onDismissRequest = { showAddCourseDialog = false },
            title = { Text("Add Course") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (twin != null) {
                        Text(
                            "${twin.semester} already has ${twin.code} · ${twin.title}. " +
                                "Use that course, or change the code, title or semester.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Course Title") }, singleLine = true)
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Course Code (e.g. MATH101)") }, singleLine = true)
                    OutlinedTextField(value = instructor, onValueChange = { instructor = it }, label = { Text("Instructor (optional)") }, singleLine = true)
                    OutlinedTextField(value = semester, onValueChange = { semester = it }, label = { Text("Semester") }, singleLine = true)
                    OutlinedTextField(value = schedule, onValueChange = { schedule = it }, label = { Text("Class Schedule") }, singleLine = true)
                    OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("Target Grade %") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createCourse(
                            assignment, title, code, instructor, semester, schedule, target.toDoubleOrNull() ?: 90.0
                        )
                        showAddCourseDialog = false
                    },
                    enabled = title.isNotBlank() && code.isNotBlank() && twin == null
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddCourseDialog = false }) { Text("Cancel") } }
        )
    }

    // Add Topic Dialog
    val topicCourse = addTopicForCourse
    if (topicCourse != null) {
        var title by remember { mutableStateOf("") }
        var order by remember { mutableStateOf((bundle.topics.count { it.courseId == topicCourse.id } + 1).toString()) }
        var examinable by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { addTopicForCourse = null },
            title = { Text("Add Topic to ${topicCourse.code}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Chapter / Topic Title") }, singleLine = true)
                    OutlinedTextField(value = order, onValueChange = { order = it }, label = { Text("Chapter Order") }, singleLine = true)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Examinable material")
                        Switch(checked = examinable, onCheckedChange = { examinable = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createTopic(assignment, topicCourse.id, title, order.toIntOrNull() ?: 1, examinable)
                        addTopicForCourse = null
                    },
                    enabled = title.isNotBlank()
                ) { Text("Add Topic") }
            },
            dismissButton = { TextButton(onClick = { addTopicForCourse = null }) { Text("Cancel") } }
        )
    }

    // Add Assessment Dialog
    val assessCourse = addAssessmentForCourse
    if (assessCourse != null) {
        AddAssessmentDialog(
            course = assessCourse,
            topics = bundle.topics.filter { it.courseId == assessCourse.id },
            onDismiss = { addAssessmentForCourse = null },
            onSave = { title, type, date, weight, maxScore, topicIds, score ->
                viewModel.createAssessment(assignment, assessCourse.id, title, type, date, weight, maxScore, topicIds, score)
                addAssessmentForCourse = null
            }
        )
    }

    // Mid-Session Grade Entry Dialog
    val scoreTarget = enterScoreAssessment
    if (scoreTarget != null) {
        var scoreInput by remember { mutableStateOf(scoreTarget.score?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { enterScoreAssessment = null },
            title = { Text("Enter Grade: ${scoreTarget.title}") },
            text = {
                OutlinedTextField(
                    value = scoreInput,
                    onValueChange = { scoreInput = it },
                    label = { Text("Score (out of ${scoreTarget.maxScore.roundToInt()})") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val s = scoreInput.toDoubleOrNull()
                        if (s != null) {
                            viewModel.updateAssessmentScore(assignment.id, scoreTarget.id, s)
                            enterScoreAssessment = null
                        }
                    },
                    enabled = scoreInput.toDoubleOrNull() != null
                ) { Text("Save Grade") }
            },
            dismissButton = {
                Row {
                    // Fix 16: a grade entered by mistake can be removed (shows as pending again).
                    if (scoreTarget.score != null) {
                        TextButton(onClick = {
                            viewModel.clearAssessmentScore(assignment.id, scoreTarget.id)
                            enterScoreAssessment = null
                        }) { Text("Clear grade") }
                    }
                    TextButton(onClick = { enterScoreAssessment = null }) { Text("Cancel") }
                }
            }
        )
    }

    // Add Google Drive Material Dialog
    val matCourse = addMaterialForCourse
    if (matCourse != null) {
        var title by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://drive.google.com/") }
        var folder by remember { mutableStateOf(MaterialFolder.TEACHING_MATERIAL) }
        val folderOptions = if (bundle.activeRole == UserRole.STUDENT && !isSolo) {
            listOf(MaterialFolder.ASSESSMENTS_SUBMITTED)
        } else {
            MaterialFolder.entries
        }
        AlertDialog(
            onDismissRequest = { addMaterialForCourse = null },
            title = { Text("Add Google Drive File (${matCourse.code})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("File Title") }, singleLine = true)
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Google Drive Link") }, singleLine = true)
                    DropdownPicker(
                        label = "Course File Folder",
                        selectedLabel = folder.label,
                        options = folderOptions.map { it to it.label },
                        onSelected = { folder = it }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addMaterial(assignment, title, url, folder.key, matCourse.id)
                        addMaterialForCourse = null
                    },
                    enabled = title.isNotBlank() && url.isNotBlank()
                ) { Text("Attach") }
            },
            dismissButton = { TextButton(onClick = { addMaterialForCourse = null }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddAssessmentDialog(
    course: Course,
    topics: List<com.example.data.model.Topic>,
    onDismiss: () -> Unit,
    onSave: (title: String, type: String, date: String, weight: Double, maxScore: Double, topicIds: List<String>, score: Double?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("quiz") }
    var date by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var weight by remember { mutableStateOf("20") }
    var maxScore by remember { mutableStateOf("100") }
    var score by remember { mutableStateOf("") }
    val selectedTopics = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Assessment (${course.code})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title (e.g. Midterm 1)") }, singleLine = true)
                DropdownPicker(
                    label = "Type",
                    selectedLabel = type.uppercase(),
                    options = listOf("quiz", "midterm", "final", "assignment", "project").map { it to it.uppercase() },
                    onSelected = { type = it }
                )
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = weight, onValueChange = { weight = it }, label = { Text("Weight %") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = maxScore, onValueChange = { maxScore = it }, label = { Text("Max") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                OutlinedTextField(value = score, onValueChange = { score = it }, label = { Text("Score (leave blank if pending)") }, singleLine = true)
                if (topics.isNotEmpty()) {
                    Text("Covered Topics", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        topics.take(10).forEach { t ->
                            val sel = t.id in selectedTopics
                            FilterChip(
                                selected = sel,
                                onClick = { if (sel) selectedTopics.remove(t.id) else selectedTopics.add(t.id) },
                                label = { Text(t.title) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        title, type, date,
                        weight.toDoubleOrNull() ?: 10.0,
                        maxScore.toDoubleOrNull() ?: 100.0,
                        selectedTopics.toList(),
                        score.toDoubleOrNull()
                    )
                },
                enabled = title.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
