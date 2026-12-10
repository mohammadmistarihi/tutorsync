package com.example.data.model

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the Android copy of the analytics calculations (TutorAnalytics.kt).
 *
 * The same example cases were checked against the web copy (web/analytics.js)
 * when fixes 1–4 were made, so both copies should give these same answers.
 * If you change a calculation, change it in both files and update these tests.
 *
 * Run: open this file in Android Studio and click the green arrow next to
 * "class TutorAnalyticsTest". Every test should show a green tick.
 */
class TutorAnalyticsTest {

    // ---------- Helpers to build example data ----------

    /** 5 PM on the given day, in the computer's own timezone. */
    private fun at(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 17, 0)
        }.timeInMillis

    private fun graded(title: String, date: String, score: Double) =
        Assessment(id = title, courseId = "c1", title = title, date = date, score = score, maxScore = 100.0)

    private val sessions = listOf(
        SessionRecord(punctualityFlag = "on_time"),
        SessionRecord(punctualityFlag = "late"),
        SessionRecord(punctualityFlag = "late"),
        SessionRecord(punctualityFlag = "on_time")
    )

    /** Quiz 1 and 2 before any incident; midterm and quiz 3 shortly after incidents. */
    private val fourTests = listOf(
        graded("Quiz 1", "2026-10-01", 93.0),
        graded("Quiz 2", "2026-10-15", 90.0),
        graded("Midterm", "2026-11-05", 35.0),
        graded("Quiz 3", "2026-11-19", 29.0)
    )

    /** Two lates before the midterm, one no-show before quiz 3. */
    private val threeIncidents = listOf(
        Incident(occurredAtMs = at(2026, 10, 27)),
        Incident(occurredAtMs = at(2026, 11, 1)),
        Incident(occurredAtMs = at(2026, 11, 12))
    )

    private fun correlation(tests: List<Assessment>, incidents: List<Incident>) =
        TutorAnalytics.computeHonestCorrelation(tests, sessions, incidents)

    /** Builds a course whose topics have the given states ("not_covered", "unrated", or a rating). */
    private fun standingForTopics(vararg states: String): CourseStanding {
        val topics = states.mapIndexed { i, state ->
            Topic(
                id = "t$i",
                courseId = "c1",
                covered = state != "not_covered",
                latestUnderstanding = if (state == "not_covered") "unrated" else state
            )
        }
        return TutorAnalytics.computeCourseStandings(
            listOf(Course(id = "c1")), topics, emptyList(), emptyList(), emptyList()
        ).single()
    }

    /** Builds a course with the given target and (weight, score or null) assessments. */
    private fun standingForGrades(target: Double, vararg tests: Pair<Double, Double?>): CourseStanding {
        val assessments = tests.mapIndexed { i, (weight, score) ->
            Assessment(id = "a$i", courseId = "c1", weight = weight, score = score, maxScore = 100.0)
        }
        return TutorAnalytics.computeCourseStandings(
            listOf(Course(id = "c1", targetGrade = target)), emptyList(), assessments, emptyList(), emptyList()
        ).single()
    }

    // ---------- Fix 1: honest correlation check ----------

    @Test
    fun fix1_gradesFallAfterIncidents_reportsTheGap() {
        val result = correlation(fourTests, threeIncidents)
        assertEquals("Grades were 60 points lower after incidents", result.verdict)
        assertEquals(4, result.sampleCount)
    }

    @Test
    fun fix1_sameIncidentsButPerfectGrades_reportsNoClearLink() {
        val result = correlation(fourTests.map { it.copy(score = 95.0) }, threeIncidents)
        assertEquals("No clear link between attendance and grades", result.verdict)
    }

    @Test
    fun fix1_noIncidents_saysNothingToCompare() {
        val result = correlation(fourTests, emptyList())
        assertEquals("No incidents logged, so nothing to compare", result.verdict)
    }

    @Test
    fun fix1_onlyOneTestAfterIncidents_saysNotEnoughData() {
        val result = correlation(fourTests.take(3), threeIncidents.take(2))
        assertEquals("Not enough data to tell yet", result.verdict)
    }

    @Test
    fun fix1_voidedIncidents_areIgnored() {
        val result = correlation(fourTests, threeIncidents.map { it.copy(voided = true) })
        assertEquals("No incidents logged, so nothing to compare", result.verdict)
    }

    @Test
    fun fix1_testWithNoDate_isLeftOutAndMentioned() {
        val result = correlation(fourTests + graded("Quiz 0", "", 50.0), threeIncidents)
        assertEquals("Grades were 60 points lower after incidents", result.verdict)
        assertEquals(4, result.sampleCount)
        assertTrue(result.detail.contains("1 graded assessment(s) have no date and were left out"))
    }

    // ---------- Fix 2A: unrated topics count 50% towards readiness ----------

    @Test
    fun fix2a_allPartial_scores60() {
        assertEquals(60, standingForTopics("partial", "partial", "partial", "partial").examReadinessPercent)
    }

    @Test
    fun fix2a_neverRated_scores50_notMoreThanPartial() {
        assertEquals(50, standingForTopics("unrated", "unrated", "unrated", "unrated").examReadinessPercent)
    }

    @Test
    fun fix2a_mixedCourse_scores63() {
        assertEquals(63, standingForTopics("understood", "understood", "unrated", "not_covered").examReadinessPercent)
    }

    // ---------- Fix 2B: count of covered topics not yet rated ----------

    @Test
    fun fix2b_mixedCourse_countsOneUnratedOfThreeCovered() {
        val s = standingForTopics("understood", "understood", "unrated", "not_covered")
        assertEquals(1, s.unratedCoveredCount)
        assertEquals(3, s.coveredExaminableCount)
    }

    @Test
    fun fix2b_uncoveredTopics_areNotCountedAsUnrated() {
        assertEquals(0, standingForTopics("not_covered", "not_covered").unratedCoveredCount)
    }

    // ---------- Fix 3: needed on remaining, and best possible grade ----------

    @Test
    fun fix3_targetOutOfReach_givesOver100AndBestPossible37() {
        val s = standingForGrades(90.0, 70.0 to 10.0, 30.0 to null)
        assertEquals(276.7, s.requiredAverageOnRemaining!!, 0.1)
        assertEquals(37.0, s.maxReachableGrade, 0.01)
    }

    @Test
    fun fix3_targetAlreadySecured_givesNegativeNeeded() {
        val s = standingForGrades(60.0, 70.0 to 100.0, 30.0 to null)
        assertEquals(-33.3, s.requiredAverageOnRemaining!!, 0.1)
    }

    // ---------- Fix 4: weight total and warning ----------

    @Test
    fun fix4_weightsAddUpTo37_needAttention() {
        val s = standingForGrades(90.0, 30.0 to null, 7.0 to null)
        assertEquals(37.0, s.totalEnteredWeight, 0.001)
        assertTrue(s.weightsNeedAttention)
    }

    @Test
    fun fix4_smallRounding_countsAs100() {
        val s = standingForGrades(90.0, 33.3 to null, 33.3 to null, 33.4 to null)
        assertFalse(s.weightsNeedAttention)
    }

    @Test
    fun fix4_noAssessmentsYet_noWarning() {
        val s = standingForGrades(90.0)
        assertEquals(0.0, s.totalEnteredWeight, 0.001)
        assertFalse(s.weightsNeedAttention)
    }

    // ---------- Fix 23: the report the supervisor reads never mentions behaviour notes ----------

    @Test
    fun fix23_reportDraft_neverMentionsBehaviourNotes() {
        val assignment = TutoringAssignment(title = "Fall 2026", studentName = "S", teacherName = "T", startDate = "2026-09-01")
        val ratings = listOf(ComprehensionEntry(understanding = "unclear"), ComprehensionEntry(understanding = "understood"))
        val draft = TutorAnalytics.buildDescriptiveReportDraft(assignment, emptyList(), emptyList(), ratings)
        val mentionsBehaviour = Regex("note|observation|exception|concern|behavio", RegexOption.IGNORE_CASE).containsMatchIn(draft)
        assertFalse("the draft mentions behaviour:\n$draft", mentionsBehaviour)
        assertTrue(draft.contains("Logged comprehension signals: 2 entries (1 flagged for revisiting)."))
    }
}
