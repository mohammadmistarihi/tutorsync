package com.example.data.model

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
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
            // Total of the weights the teacher entered. Shown on screen with a warning
            // when it is not 100, because the figures below quietly treat anything
            // under 100 as 100. Small rounding (33.3 + 33.3 + 33.4) still counts as 100.
            // Same rule in web/analytics.js.
            val totalEnteredWeight = courseAssessments.sumOf { it.weight }
            val weightsNeedAttention = courseAssessments.isNotEmpty() && abs(totalEnteredWeight - 100.0) > 0.01
            val totalDefinedWeight = totalEnteredWeight.coerceAtLeast(100.0)
            val remainingWeight = (totalDefinedWeight - completedWeight).coerceAtLeast(0.0)
            val targetPointsNeeded = course.targetGrade * (totalDefinedWeight / 100.0)
            val requiredAvgOnRemaining = if (remainingWeight > 0.0) {
                ((targetPointsNeeded - earnedWeightedPoints) / (remainingWeight / 100.0))
            } else {
                null
            }
            // Final grade if the student scores 100% on everything not yet graded.
            // Shown when the target is out of reach. Same calculation in web/analytics.js.
            val maxReachableGrade = (earnedWeightedPoints + remainingWeight) / (totalDefinedWeight / 100.0)

            // Exam readiness: examinable topics covered, weighted by student confidence
            val examinable = courseTopics.filter { it.examinable }
            val coveredExaminable = examinable.filter { it.covered }
            // Covered topics the student has not rated yet, shown on screen so missing
            // feedback is visible rather than hidden inside the readiness number.
            val unratedCoveredCount = coveredExaminable.count {
                it.latestUnderstanding !in listOf("understood", "partial", "unclear")
            }
            val readinessPercent = if (examinable.isEmpty()) {
                0
            } else {
                val weightedScore = examinable.sumOf { topic ->
                    if (!topic.covered) 0.0
                    else when (topic.latestUnderstanding) {
                        "understood" -> 1.0
                        "partial" -> 0.6
                        "unclear" -> 0.25
                        // Covered but not yet rated by the student: 0.5 means "unknown".
                        // Must stay at or below "partial" so skipping feedback never scores
                        // higher than honest feedback. Same value in web/analytics.js.
                        else -> 0.5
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
                totalEnteredWeight = totalEnteredWeight,
                weightsNeedAttention = weightsNeedAttention,
                currentWeightedAverage = currentAvg,
                requiredAverageOnRemaining = requiredAvgOnRemaining,
                maxReachableGrade = maxReachableGrade,
                examReadinessPercent = readinessPercent,
                coveredExaminableCount = coveredExaminable.size,
                totalExaminableCount = examinable.size,
                unratedCoveredCount = unratedCoveredCount,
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
        val onTimeText = "${(onTimeRate * 100).roundToInt()}% of sessions on time"

        if (activeIncidents.isEmpty()) {
            return CorrelationSummary(
                sampleCount = scored.size,
                verdict = "No incidents logged, so nothing to compare",
                detail = "There are no active incidents, so grades cannot be compared with and without them ($onTimeText)."
            )
        }

        // Sort each graded assessment by its OWN date: did any active incident
        // happen in the 14 days before it?
        val windowMs = 14L * 24 * 60 * 60 * 1000
        val afterIncidents = mutableListOf<Double>()
        val clean = mutableListOf<Double>()
        var undated = 0
        for (a in scored) {
            val testStartMs = localDateToMs(a.date)
            if (testStartMs == null) {
                undated++
                continue
            }
            val pct = ((a.score ?: 0.0) / a.maxScore) * 100.0
            val incidentsBefore = activeIncidents.count {
                it.occurredAtMs >= testStartMs - windowMs && it.occurredAtMs < testStartMs
            }
            if (incidentsBefore > 0) {
                afterIncidents.add(pct)
            } else {
                clean.add(pct)
            }
        }

        val undatedText = if (undated > 0) " $undated graded assessment(s) have no date and were left out." else ""
        val minPerGroup = 2
        if (afterIncidents.size < minPerGroup || clean.size < minPerGroup) {
            return CorrelationSummary(
                sampleCount = afterIncidents.size + clean.size,
                verdict = "Not enough data to tell yet",
                detail = "${clean.size} graded assessment(s) with no incidents in the 2 weeks before, ${afterIncidents.size} after incidents; need at least $minPerGroup of each to compare.$undatedText"
            )
        }

        val cleanAvg = clean.average()
        val afterAvg = afterIncidents.average()
        val gap = abs(cleanAvg - afterAvg).roundToInt()
        val total = afterIncidents.size + clean.size
        val comparison = "Averaged ${afterAvg.roundToInt()}% after incidents (${afterIncidents.size} assessments) vs ${cleanAvg.roundToInt()}% with none in the 2 weeks before (${clean.size} assessments); $onTimeText."
        val caution = " Based on $total assessments — a small sample; treat as a hint, not proof.$undatedText"

        val verdict = when {
            gap < 5 -> "No clear link between attendance and grades"
            afterAvg < cleanAvg -> "Grades were $gap points lower after incidents"
            else -> "Grades were $gap points higher after incidents"
        }
        return CorrelationSummary(sampleCount = total, verdict = verdict, detail = comparison + caution)
    }

    // Turns a "yyyy-MM-dd" date into the start of that day in the device's own
    // timezone (not UTC). Returns null if the date is missing or malformed.
    private fun localDateToMs(dateStr: String): Long? {
        if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(dateStr)) return null
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        format.isLenient = false
        return try {
            format.parse(dateStr)?.time
        } catch (e: ParseException) {
            null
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
                    val unratedText = if (s.unratedCoveredCount > 0) ", ${s.unratedCoveredCount} covered unrated" else ""
                    appendLine("- ${s.course.code} (${s.course.title}): Standing $avgText | Exam Readiness ${s.examReadinessPercent}% (${s.coveredExaminableCount}/${s.totalExaminableCount} examinable topics$unratedText) | Course File ${s.folderCompletenessCount}/4 folders")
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
