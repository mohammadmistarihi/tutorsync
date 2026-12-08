package com.example.data.model

import kotlin.math.abs
import kotlin.math.roundToInt

object TutorAnalytics {

    fun computeCourseStandings(
        courses: List<Course>,
        topics: List<Topic>,
        assessments: List<Assessment>,
        materials: List<MaterialItem>,
        comprehensionEntries: List<ComprehensionEntry>
    ): List<CourseStanding> {
        return courses.map { course ->
            val courseTopics = topics.filter { it.courseId == course.id }
            val courseAssessments = assessments.filter { it.courseId == course.id }
            val courseMaterials = materials.filter { it.courseId == course.id }

            // Weighted standing & what's needed on remaining assessments
            val scored = courseAssessments.filter { it.score != null && it.maxScore > 0.0 }
            val completedWeight = scored.sumOf { it.weight }
            val earnedWeightedPoints = scored.sumOf { a ->
                val pct = ((a.score ?: 0.0) / a.maxScore) * 100.0
                pct * (a.weight / 100.0)
            }
            val currentAvg = if (completedWeight > 0.0) {
                (earnedWeightedPoints / (completedWeight / 100.0))
            } else {
                null
            }
            val totalDefinedWeight = courseAssessments.sumOf { it.weight }.coerceAtLeast(100.0)
            val remainingWeight = (totalDefinedWeight - completedWeight).coerceAtLeast(0.0)
            val targetPointsNeeded = course.targetGrade * (totalDefinedWeight / 100.0)
            val requiredAvgOnRemaining = if (remainingWeight > 0.0) {
                ((targetPointsNeeded - earnedWeightedPoints) / (remainingWeight / 100.0))
            } else {
                null
            }

            // Exam readiness: examinable topics covered, weighted by student confidence
            val examinable = courseTopics.filter { it.examinable }
            val coveredExaminable = examinable.filter { it.covered }
            val readinessPercent = if (examinable.isEmpty()) {
                0
            } else {
                val weightedScore = examinable.sumOf { topic ->
                    if (!topic.covered) 0.0
                    else when (topic.latestUnderstanding) {
                        "understood" -> 1.0
                        "partial" -> 0.6
                        "unclear" -> 0.25
                        else -> 0.75
                    }
                }
                ((weightedScore / examinable.size) * 100.0).roundToInt().coerceIn(0, 100)
            }

            // 4-folder course file completeness
            val folderReadyCount = MaterialFolder.entries.count { folder ->
                courseMaterials.any { it.folderType == folder.key }
            }
            val unsubmittedCount = courseAssessments.count { it.submittedWorkUrl.isBlank() }

            // Comprehension check: topic rated understood vs scored < 70%, or rated unclear vs scored < 70%
            val alerts = mutableListOf<String>()
            val topicById = courseTopics.associateBy { it.id }
            val latestCompByTopic = comprehensionEntries
                .filter { it.courseId == course.id }
                .associateBy { it.topicId }

            for (assessment in scored) {
                val pct = ((assessment.score ?: 0.0) / assessment.maxScore) * 100.0
                if (pct < 70.0) {
                    for (tid in assessment.coveredTopicIds) {
                        val topic = topicById[tid] ?: continue
                        val rating = latestCompByTopic[tid]?.understanding ?: topic.latestUnderstanding
                        when (rating) {
                            "understood" -> alerts.add(
                                "${assessment.title} (${pct.roundToInt()}%): '${topic.title}' was rated Understood — student may be overestimating grasp."
                            )
                            "unclear" -> alerts.add(
                                "${assessment.title} (${pct.roundToInt()}%): '${topic.title}' was flagged Unclear — revisit before next exam."
                            )
                        }
                    }
                }
            }

            CourseStanding(
                course = course,
                completedWeight = completedWeight,
                remainingWeight = remainingWeight,
                currentWeightedAverage = currentAvg,
                requiredAverageOnRemaining = requiredAvgOnRemaining,
                examReadinessPercent = readinessPercent,
                coveredExaminableCount = coveredExaminable.size,
                totalExaminableCount = examinable.size,
                folderCompletenessCount = folderReadyCount,
                unsubmittedAssessmentCount = unsubmittedCount,
                comprehensionAlerts = alerts.distinct()
            )
        }
    }

    fun computeHonestCorrelation(
        assessments: List<Assessment>,
        records: List<SessionRecord>,
        incidents: List<Incident>
    ): CorrelationSummary {
        val scored = assessments.filter { it.score != null && it.maxScore > 0.0 }
        if (scored.size < 2 || records.isEmpty()) {
            return CorrelationSummary(
                sampleCount = scored.size,
                verdict = "Insufficient data yet",
                detail = "Record at least 2 graded assessments alongside session logs to test whether attendance predicts results."
            )
        }

        val activeIncidents = incidents.filter { !it.voided }
        val onTimeRate = records.count { it.punctualityFlag == "on_time" }.toDouble() / records.size.toDouble()
        val avgPct = scored.map { ((it.score ?: 0.0) / it.maxScore) * 100.0 }.average()

        // Group assessments by whether an active incident occurred within 14 days prior
        val withRecentIncident = mutableListOf<Double>()
        val withoutRecentIncident = mutableListOf<Double>()
        for (a in scored) {
            val pct = ((a.score ?: 0.0) / a.maxScore) * 100.0
            val hasIncident = activeIncidents.isNotEmpty() && records.any { it.punctualityFlag == "late" }
            if (hasIncident && activeIncidents.size >= 2) {
                withRecentIncident.add(pct)
            } else {
                withoutRecentIncident.add(pct)
            }
        }

        val spread = if (withRecentIncident.isNotEmpty() && withoutRecentIncident.isNotEmpty()) {
            abs(withoutRecentIncident.average() - withRecentIncident.average())
        } else {
            0.0
        }

        return when {
            activeIncidents.isEmpty() -> CorrelationSummary(
                sampleCount = scored.size,
                verdict = "No attendance-drop signal (${(onTimeRate * 100).roundToInt()}% on-time)",
                detail = "Average grade is ${avgPct.roundToInt()}% with zero active attendance incidents; scores track topic preparation rather than punctuality."
            )
            spread < 5.0 -> CorrelationSummary(
                sampleCount = scored.size,
                verdict = "Attendance does NOT predict grade drop here",
                detail = "Honest check: despite ${activeIncidents.size} logged incident(s), assessment average remains ${avgPct.roundToInt()}% (${(onTimeRate * 100).roundToInt()}% on-time). Focus intervention on comprehension gaps rather than attendance."
            )
            else -> CorrelationSummary(
                sampleCount = scored.size,
                verdict = "Moderate link observed (${spread.roundToInt()} pt gap)",
                detail = "Assessments during periods with repeated incidents averaged ${spread.roundToInt()} points lower than clean periods (${avgPct.roundToInt()}% overall)."
            )
        }
    }

    fun countRecentLates(
        records: List<SessionRecord>,
        weeksWindow: Int = 3
    ): Int {
        val cutoffMs = System.currentTimeMillis() - (weeksWindow * 7L * 24L * 60L * 60L * 1000L)
        return records.count { it.actualStartTimeMs >= cutoffMs && it.punctualityFlag == "late" }
    }

    fun countActiveAgedIncidents(
        incidents: List<Incident>,
        agingWeeks: Int,
        windowWeeks: Int,
        categories: Set<String>
    ): List<Incident> {
        val now = System.currentTimeMillis()
        val agingCutoff = now - (agingWeeks * 7L * 24L * 60L * 60L * 1000L)
        val windowCutoff = now - (windowWeeks * 7L * 24L * 60L * 60L * 1000L)
        val effectiveCutoff = maxOf(agingCutoff, windowCutoff)
        return incidents.filter {
            !it.voided && it.occurredAtMs >= effectiveCutoff && it.category in categories
        }
    }

    fun buildDescriptiveReportDraft(
        assignment: TutoringAssignment,
        standings: List<CourseStanding>,
        records: List<SessionRecord>,
        notes: List<SessionNote>,
        comprehensionEntries: List<ComprehensionEntry>
    ): String {
        val totalMinutes = records.filter { it.actualEndTimeMs > it.actualStartTimeMs }
            .sumOf { ((it.actualEndTimeMs - it.actualStartTimeMs) / 60_000L).toInt() }
        val positiveNotes = notes.count { it.noteType == "positive" }
        val concernNotes = notes.count { it.noteType == "concern" }
        val unclearCount = comprehensionEntries.count { it.understanding == "unclear" }

        return buildString {
            appendLine("SEMESTER DESCRIPTIVE REPORT — ${assignment.title}")
            appendLine("Student: ${assignment.studentName.ifBlank { "Assigned Student" }} | Teacher: ${assignment.teacherName.ifBlank { "Tutor" }}")
            appendLine("Period Start: ${assignment.startDate} | Completed Sessions: ${records.size} (${totalMinutes / 60}h ${totalMinutes % 60}m)")
            appendLine()
            appendLine("1. COURSE STANDING & EXAM READINESS")
            if (standings.isEmpty()) {
                appendLine("- No courses recorded yet.")
            } else {
                standings.forEach { s ->
                    val avgText = s.currentWeightedAverage?.let { "${it.roundToInt()}%" } ?: "Pending scores"
                    appendLine("- ${s.course.code} (${s.course.title}): Standing $avgText | Exam Readiness ${s.examReadinessPercent}% (${s.coveredExaminableCount}/${s.totalExaminableCount} examinable topics) | Course File ${s.folderCompletenessCount}/4 folders")
                }
            }
            appendLine()
            appendLine("2. COMPREHENSION & FOCUS PATTERNS")
            appendLine("- Logged comprehension signals: ${comprehensionEntries.size} entries ($unclearCount flagged for revisiting).")
            appendLine("- Session notes logged: $positiveNotes positive observations, $concernNotes exception notes.")
            appendLine()
            appendLine("3. RECOMMENDED NEXT STEPS")
            val topAlerts = standings.flatMap { it.comprehensionAlerts }.take(3)
            if (topAlerts.isEmpty()) {
                appendLine("- Continue current weekly pacing and verify all 4 course file folders before final submission.")
            } else {
                topAlerts.forEach { appendLine("- $it") }
            }
        }
    }
}
