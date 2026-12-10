package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class UserRole(val key: String, val label: String) {
    TEACHER("teacher", "Teacher"),
    STUDENT("student", "Student"),
    SUPERVISOR("supervisor", "Supervisor")
}

enum class AssignmentMode(val key: String, val label: String) {
    TEACHER_STUDENT("teacher_student", "Teacher–Student"),
    SOLO("solo", "Solo Study"),
    PARENT("parent", "Parent–Child");

    companion object {
        fun fromKey(raw: String): AssignmentMode =
            entries.firstOrNull { it.key == raw } ?: TEACHER_STUDENT
    }
}

enum class SessionType(val key: String, val label: String) {
    REGULAR("regular", "Regular session"),
    SPECIAL_PROJECT("special_project", "Special project / extra"),
    EXAM_REVISION("exam_revision", "Exam revision");

    companion object {
        fun fromKey(raw: String): SessionType =
            entries.firstOrNull { it.key == raw } ?: REGULAR
    }
}

enum class CoverageMethod(val key: String, val label: String) {
    NEW_MATERIAL("new_material", "New material"),
    PRACTICE_PROBLEMS("practice_problems", "Practice problems"),
    REVIEW_OF_MATERIAL("review_of_material", "Review of material"),
    QUIZ("quiz", "Quiz"),
    EXAM_PREPARATION("exam_preparation", "Exam preparation"),
    PROJECT_WORK("project_work", "Project work");

    companion object {
        fun fromKey(raw: String): CoverageMethod =
            entries.firstOrNull { it.key == raw } ?: NEW_MATERIAL
    }
}

enum class PunctualityFlag(val key: String, val label: String) {
    ON_TIME("on_time", "On time"),
    LATE("late", "Late"),
    TEACHER_DELAY("teacher_delay", "Delay on my end");

    companion object {
        fun fromKey(raw: String): PunctualityFlag =
            entries.firstOrNull { it.key == raw } ?: ON_TIME
    }
}

enum class UnderstandingLevel(val key: String, val label: String) {
    UNRATED("unrated", "Unrated"),
    UNDERSTOOD("understood", "Understood"),
    PARTIAL("partial", "Partially clear"),
    UNCLEAR("unclear", "Unclear / Revisit");

    companion object {
        fun fromKey(raw: String): UnderstandingLevel =
            entries.firstOrNull { it.key == raw } ?: UNRATED
    }
}

enum class ComprehensionIssue(val key: String, val label: String) {
    NONE("none", "No issue"),
    NEEDS_EXAMPLES("needs_examples", "Needs more examples"),
    NEEDS_REVIEW("needs_review", "Needs revisiting"),
    PREREQ_GAP("prereq_gap", "Prerequisite gap"),
    PACING_FAST("pacing_fast", "Covered too fast");

    companion object {
        fun fromKey(raw: String): ComprehensionIssue =
            entries.firstOrNull { it.key == raw } ?: NONE
    }
}

enum class NoteCategory(val key: String, val noteType: String, val label: String) {
    CAME_PREPARED("came_prepared", "positive", "Came prepared"),
    STRONG_ENGAGEMENT("strong_engagement", "positive", "Strong engagement"),
    COMPLETED_ASSIGNED_WORK("completed_assigned_work", "positive", "Completed assigned work"),
    GOOD_PROGRESS_DIFFICULT_TOPIC("good_progress_difficult_topic", "positive", "Good progress on a difficult topic"),
    PHONE_USE("phone_use", "concern", "Phone use during session"),
    DIFFICULTY_MAINTAINING_FOCUS("difficulty_maintaining_focus", "concern", "Difficulty maintaining focus"),
    LEFT_EARLY("left_early", "concern", "Left early"),
    ARRIVED_15_PLUS_LATE("arrived_15_plus_late", "concern", "Arrived 15+ min late"),
    DECLINED_UNDER_24H("declined_under_24h", "concern", "Session declined under 24h notice");

    companion object {
        fun fromKey(raw: String): NoteCategory =
            entries.firstOrNull { it.key == raw } ?: CAME_PREPARED
    }
}

enum class IncidentReason(val key: String, val label: String) {
    PENDING("pending", "Select reason..."),
    TRAFFIC("traffic", "Traffic"),
    CLASS_RAN_OVER("class_ran_over", "Class ran over"),
    FAMILY_OBLIGATION("family_obligation", "Family obligation"),
    ILLNESS("illness", "Illness"),
    FORGOT("forgot", "Forgot"),
    OTHER("other", "Other");

    companion object {
        fun fromKey(raw: String): IncidentReason =
            entries.firstOrNull { it.key == raw } ?: PENDING
    }
}

enum class MaterialFolder(val key: String, val label: String) {
    SYLLABUS("syllabus", "1. Syllabus"),
    TEACHING_MATERIAL("teaching_material", "2. Teaching course material"),
    ASSESSMENTS_GIVEN("assessments_given", "3. Assessments given"),
    ASSESSMENTS_SUBMITTED("assessments_submitted", "4. Assessments submitted");

    companion object {
        fun fromKey(raw: String): MaterialFolder =
            entries.firstOrNull { it.key == raw } ?: TEACHING_MATERIAL
    }
}

@Keep
@IgnoreExtraProperties
data class TutoringAssignment(
    @DocumentId val id: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val teacherName: String = "",
    val studentName: String = "",
    val supervisorName: String = "",
    val mode: String = "teacher_student",
    val status: String = "active",
    val startDate: String = "",
    val studentInviteCode: String = "",
    val supervisorInviteCode: String = "",
    val lateThresholdCount: Int = 3,
    val lateThresholdWeeks: Int = 2,
    val noShowThresholdCount: Int = 2,
    val noShowThresholdWeeks: Int = 4,
    val agingWeeks: Int = 7,
    val reportStatus: String = "not_started",
    val descriptiveReportText: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Course(
    @DocumentId val id: String = "",
    val title: String = "",
    val code: String = "",
    val instructor: String = "",
    val semester: String = "",
    val schedule: String = "",
    val targetGrade: Double = 90.0,
    val driveRootUrl: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Topic(
    @DocumentId val id: String = "",
    val courseId: String = "",
    val title: String = "",
    val chapterOrder: Int = 1,
    val examinable: Boolean = true,
    val covered: Boolean = false,
    val latestUnderstanding: String = "unrated",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Assessment(
    @DocumentId val id: String = "",
    val courseId: String = "",
    val title: String = "",
    val type: String = "quiz",
    val date: String = "",
    val weight: Double = 10.0,
    val coveredTopicIds: List<String> = emptyList(),
    val score: Double? = null,
    val maxScore: Double = 100.0,
    val submittedWorkUrl: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WeeklyPlan(
    @DocumentId val id: String = "",
    val weekStart: String = "",
    val title: String = "",
    val publishState: String = "draft",
    val publishedAt: Timestamp? = null,
    val version: Int = 1,
    val versionHistory: List<String> = emptyList(),
    val changeSummary: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PlannedSession(
    @DocumentId val id: String = "",
    val planId: String = "",
    val date: String = "",
    val startTime: String = "",
    val durationMinutes: Int = 60,
    val courseIds: List<String> = emptyList(),
    val topicIds: List<String> = emptyList(),
    val sessionType: String = "regular",
    val status: String = "planned",
    val alarmEnabled: Boolean = true,
    val alarmLeadMinutes: Int = 15,
    val notes: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SessionRecord(
    @DocumentId val id: String = "",
    val plannedSessionId: String = "",
    val date: String = "",
    val actualStartTimeMs: Long = 0L,
    val actualEndTimeMs: Long = 0L,
    val punctualityFlag: String = "on_time",
    val lateMinutes: Int = 0,
    val courseIds: List<String> = emptyList(),
    val topicIds: List<String> = emptyList(),
    val methodUsed: String = "new_material",
    val detailState: String = "in_progress",
    val studentFeedbackSubmitted: Boolean = false,
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ComprehensionEntry(
    @DocumentId val id: String = "",
    val sessionRecordId: String = "",
    val courseId: String = "",
    val topicId: String = "",
    val topicTitle: String = "",
    val understanding: String = "understood",
    val flaggedIssue: String = "none",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SessionNote(
    @DocumentId val id: String = "",
    val sessionRecordId: String = "",
    val noteType: String = "positive",
    val category: String = "came_prepared",
    val comment: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Incident(
    @DocumentId val id: String = "",
    val sessionRecordId: String = "",
    val category: String = "late_15_plus",
    val studentReason: String = "pending",
    val voided: Boolean = false,
    val occurredAtMs: Long = 0L,
    val teacherUid: String = "",
    val studentUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CheckIn(
    @DocumentId val id: String = "",
    val note: String = "",
    val relatedIncidentIds: List<String> = emptyList(),
    val occurredAtMs: Long = 0L,
    val teacherUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Escalation(
    @DocumentId val id: String = "",
    val title: String = "",
    val summary: String = "",
    val evidenceItems: List<String> = emptyList(),
    val checkInSummary: String = "",
    val status: String = "open",
    val supervisorResponse: String = "",
    val teacherUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RescheduleRequest(
    @DocumentId val id: String = "",
    val plannedSessionId: String = "",
    val requesterRole: String = "student",
    val requesterUid: String = "",
    val originalSlot: String = "",
    val proposedDate: String = "",
    val proposedTime: String = "",
    val reason: String = "",
    val state: String = "requested",
    val counterDate: String = "",
    val counterTime: String = "",
    val responseNote: String = "",
    // Fix 9: who made the last move (the request, or a counter-proposal).
    // Blank on older requests, which count the requester as the last actor.
    val lastActorUid: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MaterialItem(
    @DocumentId val id: String = "",
    val title: String = "",
    val driveUrl: String = "",
    val folderType: String = "teaching_material",
    val courseId: String = "",
    val topicId: String = "",
    val planId: String = "",
    val plannedSessionId: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TeachingFeedback(
    @DocumentId val id: String = "",
    val sessionRecordId: String = "",
    val monthKey: String = "",
    val paceRating: Int = 4,
    val clarityRating: Int = 4,
    val methodRating: Int = 4,
    val deliveryRating: Int = 4,
    val comment: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TeachingFeedbackMonthly(
    @DocumentId val id: String = "",
    val monthKey: String = "",
    val responseCount: Int = 0,
    val paceSum: Int = 0,
    val claritySum: Int = 0,
    val methodSum: Int = 0,
    val deliverySum: Int = 0,
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StudyLog(
    @DocumentId val id: String = "",
    val date: String = "",
    val courseId: String = "",
    val courseTitle: String = "",
    val minutes: Int = 30,
    val userId: String = "",
    val teacherUid: String = "",
    val studentUid: String = "",
    val supervisorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class CourseStanding(
    val course: Course,
    val completedWeight: Double,
    val remainingWeight: Double,
    val totalEnteredWeight: Double,
    val weightsNeedAttention: Boolean,
    val currentWeightedAverage: Double?,
    val requiredAverageOnRemaining: Double?,
    val maxReachableGrade: Double,
    val examReadinessPercent: Int,
    val coveredExaminableCount: Int,
    val totalExaminableCount: Int,
    val unratedCoveredCount: Int,
    val folderCompletenessCount: Int,
    val unsubmittedAssessmentCount: Int,
    val comprehensionAlerts: List<String>
)

data class CorrelationSummary(
    val sampleCount: Int,
    val verdict: String,
    val detail: String
)
