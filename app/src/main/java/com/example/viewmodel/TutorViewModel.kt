package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.alarm.SessionAlarmScheduler
import com.example.data.model.Assessment
import com.example.data.model.CheckIn
import com.example.data.model.ComprehensionEntry
import com.example.data.model.CorrelationSummary
import com.example.data.model.Course
import com.example.data.model.CourseStanding
import com.example.data.model.Escalation
import com.example.data.model.Incident
import com.example.data.model.MaterialItem
import com.example.data.model.PlannedSession
import com.example.data.model.RescheduleRequest
import com.example.data.model.SessionNote
import com.example.data.model.SessionRecord
import com.example.data.model.StudyLog
import com.example.data.model.TeachingFeedback
import com.example.data.model.TeachingFeedbackMonthly
import com.example.data.model.Topic
import com.example.data.model.TutorAnalytics
import com.example.data.model.TutoringAssignment
import com.example.data.model.UserRole
import com.example.data.model.WeeklyPlan
import com.example.data.remote.TutorRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class AssignmentBundle(
    val assignment: TutoringAssignment,
    val activeRole: UserRole,
    val availableRoles: List<UserRole>,
    val courses: List<Course> = emptyList(),
    val topics: List<Topic> = emptyList(),
    val assessments: List<Assessment> = emptyList(),
    val weeklyPlans: List<WeeklyPlan> = emptyList(),
    val plannedSessions: List<PlannedSession> = emptyList(),
    val sessionRecords: List<SessionRecord> = emptyList(),
    val comprehensionEntries: List<ComprehensionEntry> = emptyList(),
    val sessionNotes: List<SessionNote> = emptyList(),
    val incidents: List<Incident> = emptyList(),
    val checkIns: List<CheckIn> = emptyList(),
    val escalations: List<Escalation> = emptyList(),
    val rescheduleRequests: List<RescheduleRequest> = emptyList(),
    val materials: List<MaterialItem> = emptyList(),
    val teachingFeedback: List<TeachingFeedback> = emptyList(),
    val teachingFeedbackMonthly: List<TeachingFeedbackMonthly> = emptyList(),
    val studyLogs: List<StudyLog> = emptyList(),
    val standings: List<CourseStanding> = emptyList(),
    val correlation: CorrelationSummary = CorrelationSummary(0, "Insufficient data", ""),
    val recentLateCount3Weeks: Int = 0,
    val thresholdNudgeMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TutorViewModel(
    private val repository: TutorRepository,
    private val alarmScheduler: SessionAlarmScheduler,
    val currentUserId: String,
    val userDisplayName: String
) : ViewModel() {

    private val _selectedAssignmentId = MutableStateFlow<String?>(null)
    private val _roleOverride = MutableStateFlow<UserRole?>(null)
    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _hasPendingSync = MutableStateFlow(false)
    val hasPendingSync: StateFlow<Boolean> = _hasPendingSync.asStateFlow()

    private var lastSyncedMemberKey: String = ""
    private var lastFeedbackCatchUpKey: String = ""

    val assignmentsState: StateFlow<UiState<List<TutoringAssignment>>> =
        repository.observeAssignmentsWithSyncState()
            .map<Pair<List<TutoringAssignment>, Boolean>, UiState<List<TutoringAssignment>>> { (list, pending) ->
                _hasPendingSync.value = pending
                UiState.Success(list.sortedByDescending { it.updatedAt?.seconds ?: 0L })
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing assignments", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load assignments"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    private val selectedAssignmentFlow: Flow<TutoringAssignment?> =
        combine(assignmentsState, _selectedAssignmentId) { state, selectedId ->
            val list = (state as? UiState.Success)?.data ?: return@combine null
            list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
        }

    val activeBundleState: StateFlow<UiState<AssignmentBundle?>> =
        combine(selectedAssignmentFlow, _roleOverride) { assignment, roleOverride ->
            assignment to roleOverride
        }.flatMapLatest { (assignment, roleOverride) ->
            if (assignment == null) {
                flowOf(UiState.Success(null))
            } else {
                val roles = buildList {
                    if (assignment.teacherUid == currentUserId) add(UserRole.TEACHER)
                    if (assignment.studentUid == currentUserId) add(UserRole.STUDENT)
                    if (assignment.supervisorUid == currentUserId && assignment.mode != "parent") {
                        add(UserRole.SUPERVISOR)
                    }
                }.ifEmpty { listOf(UserRole.STUDENT) }

                val effectiveRole = if (roleOverride != null && roleOverride in roles) {
                    roleOverride
                } else {
                    roles.first()
                }

                // Auto-sync memberUids if teacher and new member joined
                if (assignment.teacherUid == currentUserId) {
                    val syncKey = "${assignment.id}:${assignment.memberUids.sorted().joinToString(",")}"
                    if (syncKey != lastSyncedMemberKey && assignment.memberUids.size > 1) {
                        lastSyncedMemberKey = syncKey
                        viewModelScope.launch {
                            repository.syncMemberUidsAcrossAssignment(assignment)
                        }
                    }
                }

                // Fix 8: the student's app shares earlier feedback with a supervisor
                // who joined later. Once per workspace and supervisor. Same in web/app.js.
                if (assignment.studentUid == currentUserId && assignment.supervisorUid.isNotBlank()) {
                    val catchUpKey = "${assignment.id}:${assignment.supervisorUid}"
                    if (catchUpKey != lastFeedbackCatchUpKey) {
                        lastFeedbackCatchUpKey = catchUpKey
                        viewModelScope.launch {
                            repository.catchUpFeedbackForSupervisor(assignment)
                        }
                    }
                }

                val sharedFlow = combine(
                    safeStream(repository.observeCourses(assignment.id), emptyList()),
                    safeStream(repository.observeTopics(assignment.id), emptyList()),
                    safeStream(repository.observeAssessments(assignment.id), emptyList()),
                    safeStream(repository.observeWeeklyPlans(assignment.id), emptyList()),
                    safeStream(repository.observePlannedSessions(assignment.id), emptyList())
                ) { courses, topics, assessments, plans, sessions ->
                    SharedPack(courses, topics, assessments, plans, sessions)
                }

                val activityFlow = combine(
                    safeStream(repository.observeSessionRecords(assignment.id), emptyList()),
                    safeStream(repository.observeComprehensionEntries(assignment.id), emptyList()),
                    safeStream(repository.observeRescheduleRequests(assignment.id), emptyList()),
                    safeStream(repository.observeMaterials(assignment.id), emptyList()),
                    safeStream(repository.observeStudyLogs(assignment.id), emptyList())
                ) { records, comp, reschedules, materials, studyLogs ->
                    ActivityPack(records, comp, reschedules, materials, studyLogs)
                }

                // Visibility-matrix scoped streams: only attach listeners the user's UID is allowed to read
                val notesFlow = if (assignment.teacherUid == currentUserId || assignment.studentUid == currentUserId) {
                    safeStream(repository.observeSessionNotes(assignment.id), emptyList())
                } else {
                    flowOf(emptyList())
                }
                val incidentsFlow = if (assignment.teacherUid == currentUserId || assignment.studentUid == currentUserId) {
                    safeStream(repository.observeIncidents(assignment.id), emptyList())
                } else {
                    flowOf(emptyList())
                }
                val checkInsFlow = if (assignment.teacherUid == currentUserId || assignment.supervisorUid == currentUserId) {
                    safeStream(repository.observeCheckIns(assignment.id), emptyList())
                } else {
                    flowOf(emptyList())
                }
                val escalationsFlow = if (assignment.teacherUid == currentUserId || assignment.supervisorUid == currentUserId) {
                    safeStream(repository.observeEscalations(assignment.id), emptyList())
                } else {
                    flowOf(emptyList())
                }
                val feedbackFlow = if (assignment.studentUid == currentUserId || assignment.supervisorUid == currentUserId) {
                    safeStream(repository.observeTeachingFeedback(assignment.id), emptyList())
                } else {
                    flowOf(emptyList())
                }
                val monthlyFeedbackFlow = safeStream(repository.observeTeachingFeedbackMonthly(assignment.id), emptyList())

                val oversightFlow = combine(
                    notesFlow,
                    incidentsFlow,
                    checkInsFlow,
                    escalationsFlow,
                    combine(feedbackFlow, monthlyFeedbackFlow) { fb, mfb -> fb to mfb }
                ) { notes, incidents, checkIns, escalations, fbPair ->
                    OversightPack(notes, incidents, checkIns, escalations, fbPair.first, fbPair.second)
                }

                combine(sharedFlow, activityFlow, oversightFlow) { shared, activity, oversight ->
                    val standings = TutorAnalytics.computeCourseStandings(
                        courses = shared.courses,
                        topics = shared.topics,
                        assessments = shared.assessments,
                        materials = activity.materials,
                        comprehensionEntries = activity.comprehensionEntries
                    )
                    val correlation = TutorAnalytics.computeHonestCorrelation(
                        assessments = shared.assessments,
                        records = activity.records,
                        incidents = oversight.incidents
                    )
                    val recentLateCount = TutorAnalytics.countRecentLates(activity.records, weeksWindow = 3)
                    val agedLates = TutorAnalytics.countActiveAgedIncidents(
                        oversight.incidents,
                        agingWeeks = assignment.agingWeeks,
                        windowWeeks = assignment.lateThresholdWeeks,
                        categories = setOf("late_15_plus")
                    )
                    val agedNoShows = TutorAnalytics.countActiveAgedIncidents(
                        oversight.incidents,
                        agingWeeks = assignment.agingWeeks,
                        windowWeeks = assignment.noShowThresholdWeeks,
                        categories = setOf("unexplained_absence", "no_show_30_plus", "declined_under_24h")
                    )
                    val nudge = when {
                        effectiveRole != UserRole.TEACHER || assignment.mode == "parent" -> null
                        agedNoShows.size >= assignment.noShowThresholdCount ->
                            "Threshold reached: ${agedNoShows.size} absences/no-shows in ${assignment.noShowThresholdWeeks}w. Consider logging a check-in."
                        agedLates.size >= assignment.lateThresholdCount ->
                            "Threshold reached: ${agedLates.size} late starts (15m+) in ${assignment.lateThresholdWeeks}w. Consider logging a check-in."
                        else -> null
                    }

                    // Sync native alarms whenever student or solo mode views planned sessions
                    if (effectiveRole == UserRole.STUDENT || assignment.mode == "solo") {
                        val publishedPlanIds = shared.plans
                            .filter { it.publishState == "published" }
                            .map { it.id }
                            .toSet()
                        val publishedSessions = shared.sessions.filter { it.planId in publishedPlanIds }
                        val courseNames = shared.courses.associate { it.id to it.code.ifBlank { it.title } }
                        alarmScheduler.syncAlarmsForSessions(publishedSessions, courseNames)
                    }

                    val bundle = AssignmentBundle(
                        assignment = assignment,
                        activeRole = effectiveRole,
                        availableRoles = roles,
                        courses = shared.courses.sortedBy { it.code },
                        topics = shared.topics.sortedBy { it.chapterOrder },
                        assessments = shared.assessments.sortedBy { it.date },
                        weeklyPlans = shared.plans.sortedByDescending { it.weekStart },
                        plannedSessions = shared.sessions.sortedWith(compareBy({ it.date }, { it.startTime })),
                        sessionRecords = activity.records.sortedByDescending { it.actualStartTimeMs },
                        comprehensionEntries = activity.comprehensionEntries,
                        sessionNotes = oversight.notes.sortedByDescending { it.createdAt?.seconds ?: 0L },
                        incidents = oversight.incidents.sortedByDescending { it.occurredAtMs },
                        checkIns = oversight.checkIns.sortedByDescending { it.occurredAtMs },
                        escalations = oversight.escalations.sortedByDescending { it.createdAt?.seconds ?: 0L },
                        rescheduleRequests = activity.reschedules.sortedByDescending { it.createdAt?.seconds ?: 0L },
                        materials = activity.materials.sortedBy { it.folderType },
                        teachingFeedback = oversight.feedback.sortedByDescending { it.createdAt?.seconds ?: 0L },
                        teachingFeedbackMonthly = oversight.monthlyFeedback.sortedByDescending { it.monthKey },
                        studyLogs = activity.studyLogs.sortedByDescending { it.date },
                        standings = standings,
                        correlation = correlation,
                        recentLateCount3Weeks = recentLateCount,
                        thresholdNudgeMessage = nudge
                    )
                    UiState.Success(bundle) as UiState<AssignmentBundle?>
                }.catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing assignment bundle", rootError)
                    emit(UiState.Error(rootError.message ?: "Failed to sync workspace"))
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    private fun <T> safeStream(flow: Flow<T>, fallback: T): Flow<T> =
        flow.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Stream fallback triggered: ${firestoreError?.message ?: error.message}")
            emit(fallback)
        }

    fun selectAssignment(assignmentId: String) {
        _selectedAssignmentId.value = assignmentId
        _roleOverride.value = null
    }

    fun switchRole(role: UserRole) {
        _roleOverride.value = role
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun triggerTestAlarm() {
        alarmScheduler.scheduleTestAlarmInSeconds(5)
        _bannerMessage.value = "Test alarm armed — will ring full-screen in 5 seconds"
    }

    fun createAssignment(title: String, mode: String, studentName: String, linkSelfAsStudent: Boolean) {
        viewModelScope.launch {
            repository.createAssignment(
                title = title,
                mode = mode,
                teacherName = userDisplayName.ifBlank { "Tutor" },
                studentName = studentName,
                linkSelfAsStudent = linkSelfAsStudent
            ).onSuccess { id ->
                _selectedAssignmentId.value = id
                _bannerMessage.value = "Workspace created & synced"
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to create workspace"
            }
        }
    }

    fun joinByInviteCode(code: String) {
        viewModelScope.launch {
            repository.redeemInviteCode(code, userDisplayName.ifBlank { "Participant" })
                .onSuccess { id ->
                    _selectedAssignmentId.value = id
                    _bannerMessage.value = "Joined workspace! Syncing data..."
                }
                .onFailure {
                    _bannerMessage.value = it.localizedMessage ?: "Could not redeem invite code"
                }
        }
    }

    fun replaceInviteCode(assignment: TutoringAssignment, seat: String) {
        viewModelScope.launch {
            repository.replaceInviteCode(assignment, seat)
                .onSuccess {
                    _bannerMessage.value = "New ${if (seat == "supervisor") "supervisor" else "student"} code created"
                }
                .onFailure {
                    _bannerMessage.value = it.localizedMessage ?: "Could not create a new code. Please try again."
                }
        }
    }

    fun toggleSelfStudentLink(assignment: TutoringAssignment, enable: Boolean) {
        viewModelScope.launch {
            repository.toggleSelfStudentLink(assignment, enable)
                .onSuccess {
                    _bannerMessage.value = if (enable) {
                        "Linked as Student too — use the role pill to switch Teacher/Student"
                    } else {
                        "Unlinked self-student testing mode"
                    }
                }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Update failed" }
        }
    }

    fun createCourse(
        assignment: TutoringAssignment,
        title: String,
        code: String,
        instructor: String,
        semester: String,
        schedule: String,
        targetGrade: Double
    ) {
        viewModelScope.launch {
            repository.createCourse(assignment, title, code, instructor, semester, schedule, targetGrade)
                .onSuccess { _bannerMessage.value = "Course $code added" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not add course" }
        }
    }

    fun createTopic(assignment: TutoringAssignment, courseId: String, title: String, order: Int, examinable: Boolean) {
        viewModelScope.launch {
            repository.createTopic(assignment, courseId, title, order, examinable)
                .onSuccess { _bannerMessage.value = "Topic added" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not add topic" }
        }
    }

    fun createAssessment(
        assignment: TutoringAssignment,
        courseId: String,
        title: String,
        type: String,
        date: String,
        weight: Double,
        maxScore: Double,
        coveredTopicIds: List<String>,
        score: Double?
    ) {
        viewModelScope.launch {
            repository.createAssessment(assignment, courseId, title, type, date, weight, maxScore, coveredTopicIds, score)
                .onSuccess { _bannerMessage.value = "Assessment saved" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not save assessment" }
        }
    }

    fun updateAssessmentScore(assignmentId: String, assessmentId: String, score: Double) {
        viewModelScope.launch {
            repository.updateAssessmentScore(assignmentId, assessmentId, score)
                .onSuccess { _bannerMessage.value = "Score updated & synced" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not update score" }
        }
    }

    fun clearAssessmentScore(assignmentId: String, assessmentId: String) {
        viewModelScope.launch {
            repository.clearAssessmentScore(assignmentId, assessmentId)
                .onSuccess { _bannerMessage.value = "Grade cleared" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not clear grade" }
        }
    }

    fun saveOrPublishPlan(
        assignment: TutoringAssignment,
        existingPlan: WeeklyPlan?,
        weekStart: String,
        title: String,
        publishNow: Boolean,
        changeSummary: String
    ) {
        viewModelScope.launch {
            repository.createOrPublishWeeklyPlan(assignment, existingPlan, weekStart, title, publishNow, changeSummary)
                .onSuccess {
                    _bannerMessage.value = if (publishNow) "Weekly plan published & student notified" else "Plan saved"
                }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Plan save failed" }
        }
    }

    fun addPlannedSession(
        assignment: TutoringAssignment,
        planId: String,
        date: String,
        startTime: String,
        durationMinutes: Int,
        courseIds: List<String>,
        topicIds: List<String>,
        sessionType: String,
        notes: String
    ) {
        viewModelScope.launch {
            repository.createPlannedSession(assignment, planId, date, startTime, durationMinutes, courseIds, topicIds, sessionType, notes)
                .onSuccess { _bannerMessage.value = "Session added to weekly plan" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not add session" }
        }
    }

    fun toggleSessionAlarm(assignmentId: String, sessionId: String, enabled: Boolean, leadMinutes: Int) {
        viewModelScope.launch {
            repository.toggleSessionAlarm(assignmentId, sessionId, enabled, leadMinutes)
                .onSuccess { _bannerMessage.value = if (enabled) "Alarm armed (${leadMinutes}m before)" else "Alarm muted" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Alarm update failed" }
        }
    }

    fun startSession(assignment: TutoringAssignment, plannedSession: PlannedSession?, punctualityFlag: String, lateMinutes: Int) {
        viewModelScope.launch {
            repository.startSession(assignment, plannedSession, punctualityFlag, lateMinutes)
                .onSuccess { _bannerMessage.value = "Session started (device clock recorded)" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Could not start session" }
        }
    }

    fun stopSessionInitial(assignmentId: String, recordId: String, plannedSessionId: String) {
        viewModelScope.launch {
            repository.markSessionStoppedWaitingDetails(assignmentId, recordId, plannedSessionId)
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to record stop time" }
        }
    }

    fun completeSessionDetails(
        assignment: TutoringAssignment,
        record: SessionRecord,
        courseIds: List<String>,
        topicIds: List<String>,
        methodUsed: String,
        noteCategory: String?,
        noteComment: String,
        createLateIncident: Boolean
    ) {
        viewModelScope.launch {
            repository.completeSessionDetails(
                assignment, record, courseIds, topicIds, methodUsed, noteCategory, noteComment, createLateIncident
            ).onSuccess {
                _bannerMessage.value = "Session saved — student post-session form ready"
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to save session details"
            }
        }
    }

    fun editSessionTimestamps(assignmentId: String, recordId: String, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            repository.updateSessionRecordTimestamps(assignmentId, recordId, startMs, endMs)
                .onSuccess { _bannerMessage.value = "Timestamps updated" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Invalid timestamps" }
        }
    }

    fun submitPostSessionFeedback(
        assignment: TutoringAssignment,
        record: SessionRecord,
        topicRatings: List<Triple<Topic, String, String>>,
        paceRating: Int,
        clarityRating: Int,
        methodRating: Int,
        deliveryRating: Int,
        teachingComment: String,
        incidentToUpdate: Incident?,
        incidentReason: String?
    ) {
        viewModelScope.launch {
            repository.submitStudentPostSessionFeedback(
                assignment, record, topicRatings, paceRating, clarityRating, methodRating, deliveryRating,
                teachingComment, incidentToUpdate, incidentReason
            ).onSuccess {
                _bannerMessage.value = "Feedback submitted — thank you!"
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to submit feedback"
            }
        }
    }

    fun requestReschedule(
        assignment: TutoringAssignment,
        plannedSession: PlannedSession,
        requesterRole: String,
        proposedDate: String,
        proposedTime: String,
        reason: String
    ) {
        viewModelScope.launch {
            repository.createRescheduleRequest(assignment, plannedSession, requesterRole, proposedDate, proposedTime, reason)
                .onSuccess { _bannerMessage.value = "Reschedule request sent" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Request failed" }
        }
    }

    fun respondReschedule(
        assignmentId: String,
        request: RescheduleRequest,
        newState: String,
        counterDate: String = "",
        counterTime: String = "",
        note: String = ""
    ) {
        viewModelScope.launch {
            repository.respondToRescheduleRequest(assignmentId, request, newState, counterDate, counterTime, note)
                .onSuccess { _bannerMessage.value = "Reschedule updated ($newState)" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Update failed" }
        }
    }

    fun logIncident(assignment: TutoringAssignment, recordId: String, category: String) {
        viewModelScope.launch {
            repository.logIncidentManually(assignment, recordId, category)
                .onSuccess { _bannerMessage.value = "Incident logged" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to log incident" }
        }
    }

    fun voidIncident(assignmentId: String, incidentId: String, voided: Boolean) {
        viewModelScope.launch {
            repository.voidIncident(assignmentId, incidentId, voided)
                .onSuccess { _bannerMessage.value = if (voided) "Incident voided" else "Incident restored" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update incident" }
        }
    }

    fun logCheckIn(assignment: TutoringAssignment, note: String, relatedIncidentIds: List<String>) {
        viewModelScope.launch {
            repository.logCheckIn(assignment, note, relatedIncidentIds)
                .onSuccess { _bannerMessage.value = "Check-in logged" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to log check-in" }
        }
    }

    fun createEscalation(
        assignment: TutoringAssignment,
        title: String,
        summary: String,
        evidenceItems: List<String>,
        checkInSummary: String
    ) {
        viewModelScope.launch {
            repository.createEscalation(assignment, title, summary, evidenceItems, checkInSummary)
                .onSuccess { _bannerMessage.value = "Escalated to supervisor" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Escalation failed" }
        }
    }

    fun updateEscalationStatus(assignmentId: String, escalationId: String, status: String, response: String) {
        viewModelScope.launch {
            repository.updateEscalationStatus(assignmentId, escalationId, status, response)
                .onSuccess { _bannerMessage.value = "Escalation updated" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update escalation" }
        }
    }

    fun addMaterial(assignment: TutoringAssignment, title: String, driveUrl: String, folderType: String, courseId: String) {
        viewModelScope.launch {
            repository.addMaterial(assignment, title, driveUrl, folderType, courseId)
                .onSuccess { _bannerMessage.value = "Drive material added" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to add material" }
        }
    }

    fun logSoloStudy(assignment: TutoringAssignment, course: Course, minutes: Int) {
        viewModelScope.launch {
            repository.logSoloStudy(assignment, course, minutes)
                .onSuccess { _bannerMessage.value = "Logged ${minutes}m study for ${course.code}" }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to log study" }
        }
    }

    fun saveThresholdsAndReport(
        assignment: TutoringAssignment,
        lateCount: Int,
        lateWeeks: Int,
        noShowCount: Int,
        noShowWeeks: Int,
        agingWeeks: Int,
        reportStatus: String,
        reportText: String
    ) {
        viewModelScope.launch {
            repository.updateThresholdsAndReport(
                assignment, lateCount, lateWeeks, noShowCount, noShowWeeks, agingWeeks, reportStatus, reportText
            ).onSuccess {
                _bannerMessage.value = "Settings & semester report saved"
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Save failed"
            }
        }
    }

    private data class SharedPack(
        val courses: List<Course>,
        val topics: List<Topic>,
        val assessments: List<Assessment>,
        val plans: List<WeeklyPlan>,
        val sessions: List<PlannedSession>
    )

    private data class ActivityPack(
        val records: List<SessionRecord>,
        val comprehensionEntries: List<ComprehensionEntry>,
        val reschedules: List<RescheduleRequest>,
        val materials: List<MaterialItem>,
        val studyLogs: List<StudyLog>
    )

    private data class OversightPack(
        val notes: List<SessionNote>,
        val incidents: List<Incident>,
        val checkIns: List<CheckIn>,
        val escalations: List<Escalation>,
        val feedback: List<TeachingFeedback>,
        val monthlyFeedback: List<TeachingFeedbackMonthly>
    )

    private companion object {
        const val TAG = "TutorViewModel"
    }
}
