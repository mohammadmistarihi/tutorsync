// Tests for the web copy of the analytics calculations (web/analytics.js).
//
// These are the same example cases as the Android tests in
// app/src/test/java/com/example/data/model/TutorAnalyticsTest.kt, with the same
// names, so both copies of the calculations are held to the same answers.
// If you change a calculation, change it in both files and add the new case to
// both test files.
//
// Run from the project folder:  npm.cmd run test:analytics
// Every test should pass ("fail 0" at the end).

import { test } from "node:test";
import assert from "node:assert/strict";
import { buildDescriptiveReportDraft, computeCourseStandings, computeHonestCorrelation } from "./analytics.js";

// ---------- Helpers to build example data ----------

/** 5 PM on the given day, in the computer's own timezone. */
const at = (year, month, day) => new Date(year, month - 1, day, 17, 0).getTime();

const graded = (title, date, score) => ({ id: title, courseId: "c1", title, date, score, maxScore: 100 });

const sessions = ["on_time", "late", "late", "on_time"].map((punctualityFlag) => ({ punctualityFlag }));

/** Quiz 1 and 2 before any incident; midterm and quiz 3 shortly after incidents. */
const fourTests = [
  graded("Quiz 1", "2026-10-01", 93),
  graded("Quiz 2", "2026-10-15", 90),
  graded("Midterm", "2026-11-05", 35),
  graded("Quiz 3", "2026-11-19", 29)
];

/** Two lates before the midterm, one no-show before quiz 3. */
const threeIncidents = [
  { occurredAtMs: at(2026, 10, 27) },
  { occurredAtMs: at(2026, 11, 1) },
  { occurredAtMs: at(2026, 11, 12) }
];

const correlation = (tests, incidents) => computeHonestCorrelation(tests, sessions, incidents);

/** Builds a course whose topics have the given states ("not_covered", "unrated", or a rating). */
const standingForTopics = (...states) => {
  const topics = states.map((state, i) => ({
    id: `t${i}`,
    courseId: "c1",
    covered: state !== "not_covered",
    latestUnderstanding: state === "not_covered" ? "unrated" : state
  }));
  return computeCourseStandings([{ id: "c1" }], topics, [], [], [])[0];
};

/** Builds a course with the given target and [weight, score or null] assessments. */
const standingForGrades = (target, ...tests) => {
  const assessments = tests.map(([weight, score], i) => ({
    id: `a${i}`,
    courseId: "c1",
    weight,
    ...(score === null ? {} : { score }),
    maxScore: 100
  }));
  return computeCourseStandings([{ id: "c1", targetGrade: target }], [], assessments, [], [])[0];
};

const near = (actual, expected, tolerance) =>
  assert.ok(Math.abs(actual - expected) < tolerance, `expected about ${expected}, got ${actual}`);

// ---------- Fix 1: does attendance go with lower grades? ----------

test("fix1_gradesFallAfterIncidents_reportsTheGap", () => {
  const r = correlation(fourTests, threeIncidents);
  assert.equal(r.verdict, "Grades were 60 points lower after incidents");
  assert.equal(r.sampleCount, 4);
});

test("fix1_sameIncidentsButPerfectGrades_reportsNoClearLink", () => {
  const perfect = fourTests.map((t) => ({ ...t, score: 95 }));
  assert.equal(correlation(perfect, threeIncidents).verdict, "No clear link between attendance and grades");
});

test("fix1_noIncidents_saysNothingToCompare", () => {
  assert.equal(correlation(fourTests, []).verdict, "No incidents logged, so nothing to compare");
});

test("fix1_onlyOneTestAfterIncidents_saysNotEnoughData", () => {
  assert.equal(correlation(fourTests.slice(0, 3), threeIncidents.slice(0, 2)).verdict, "Not enough data to tell yet");
});

test("fix1_voidedIncidents_areIgnored", () => {
  const voided = threeIncidents.map((i) => ({ ...i, voided: true }));
  assert.equal(correlation(fourTests, voided).verdict, "No incidents logged, so nothing to compare");
});

test("fix1_testWithNoDate_isLeftOutAndMentioned", () => {
  const r = correlation([...fourTests, graded("Quiz 0", "", 50)], threeIncidents);
  assert.equal(r.verdict, "Grades were 60 points lower after incidents");
  assert.equal(r.sampleCount, 4);
  assert.ok(r.detail.includes("1 graded assessment(s) have no date and were left out"));
});

// ---------- Fix 2: exam readiness ----------

test("fix2a_allPartial_scores60", () => {
  assert.equal(standingForTopics("partial", "partial", "partial", "partial").examReadinessPercent, 60);
});

test("fix2a_neverRated_scores50_notMoreThanPartial", () => {
  assert.equal(standingForTopics("unrated", "unrated", "unrated", "unrated").examReadinessPercent, 50);
});

test("fix2a_mixedCourse_scores63", () => {
  assert.equal(standingForTopics("understood", "understood", "unrated", "not_covered").examReadinessPercent, 63);
});

test("fix2b_mixedCourse_countsOneUnratedOfThreeCovered", () => {
  const s = standingForTopics("understood", "understood", "unrated", "not_covered");
  assert.equal(s.unratedCoveredCount, 1);
  assert.equal(s.coveredExaminableCount, 3);
});

test("fix2b_uncoveredTopics_areNotCountedAsUnrated", () => {
  assert.equal(standingForTopics("not_covered", "not_covered").unratedCoveredCount, 0);
});

// ---------- Fix 3: what is needed on the rest ----------

test("fix3_targetOutOfReach_givesOver100AndBestPossible37", () => {
  const s = standingForGrades(90, [70, 10], [30, null]);
  near(s.requiredAverageOnRemaining, 276.7, 0.1);
  near(s.maxReachableGrade, 37, 0.01);
});

test("fix3_targetAlreadySecured_givesNegativeNeeded", () => {
  near(standingForGrades(60, [70, 100], [30, null]).requiredAverageOnRemaining, -33.3, 0.1);
});

// ---------- Fix 4: do the weights add up to 100? ----------

test("fix4_weightsAddUpTo37_needAttention", () => {
  const s = standingForGrades(90, [30, null], [7, null]);
  near(s.totalEnteredWeight, 37, 0.001);
  assert.equal(s.weightsNeedAttention, true);
});

test("fix4_smallRounding_countsAs100", () => {
  assert.equal(standingForGrades(90, [33.3, null], [33.3, null], [33.4, null]).weightsNeedAttention, false);
});

test("fix4_noAssessmentsYet_noWarning", () => {
  const s = standingForGrades(90);
  near(s.totalEnteredWeight, 0, 0.001);
  assert.equal(s.weightsNeedAttention, false);
});

// ---------- Fix 23: the report the supervisor reads never mentions behaviour notes ----------

test("fix23_reportDraft_neverMentionsBehaviourNotes", () => {
  const assignment = { title: "Fall 2026", studentName: "S", teacherName: "T", startDate: "2026-09-01" };
  const ratings = [{ understanding: "unclear" }, { understanding: "understood" }];
  const draft = buildDescriptiveReportDraft(assignment, [], [], ratings);
  assert.ok(!/note|observation|exception|concern|behavio/i.test(draft), `the draft mentions behaviour:\n${draft}`);
  assert.ok(draft.includes("Logged comprehension signals: 2 entries (1 flagged for revisiting)."));
});
