export const MATERIAL_FOLDERS = [
  { key: "syllabus", label: "1. Syllabus" },
  { key: "teaching_material", label: "2. Teaching course material" },
  { key: "assessments_given", label: "3. Assessments given" },
  { key: "assessments_submitted", label: "4. Assessments submitted" }
];

export const COVERAGE_METHODS = [
  { key: "new_material", label: "New material" },
  { key: "practice_problems", label: "Practice problems" },
  { key: "review_of_material", label: "Review of material" },
  { key: "quiz", label: "Quiz" },
  { key: "exam_preparation", label: "Exam preparation" },
  { key: "project_work", label: "Project work" }
];

export const NOTE_CATEGORIES = [
  { key: "came_prepared", type: "positive", label: "Came prepared" },
  { key: "strong_engagement", type: "positive", label: "Strong engagement" },
  { key: "completed_assigned_work", type: "positive", label: "Completed assigned work" },
  { key: "good_progress_difficult_topic", type: "positive", label: "Good progress on a difficult topic" },
  { key: "phone_use", type: "concern", label: "Phone use during session" },
  { key: "difficulty_maintaining_focus", type: "concern", label: "Difficulty maintaining focus" },
  { key: "left_early", type: "concern", label: "Left early" },
  { key: "arrived_15_plus_late", type: "concern", label: "Arrived 15+ min late" },
  { key: "declined_under_24h", type: "concern", label: "Session declined under 24h notice" }
];

export function computeCourseStandings(courses, topics, assessments, materials, comprehensionEntries) {
  return courses.map((course) => {
    const cTopics = topics.filter((t) => t.courseId === course.id);
    const cAssessments = assessments.filter((a) => a.courseId === course.id);
    const cMaterials = materials.filter((m) => m.courseId === course.id);

    const scored = cAssessments.filter((a) => typeof a.score === "number" && a.maxScore > 0);
    const completedWeight = scored.reduce((s, a) => s + (Number(a.weight) || 0), 0);
    const earnedWeightedPoints = scored.reduce((s, a) => {
      const pct = (a.score / a.maxScore) * 100;
      return s + pct * ((Number(a.weight) || 0) / 100);
    }, 0);
    const currentWeightedAverage = completedWeight > 0 ? earnedWeightedPoints / (completedWeight / 100) : null;
    // Total of the weights the teacher entered. Shown on screen with a warning
    // when it is not 100, because the figures below quietly treat anything
    // under 100 as 100. Small rounding (33.3 + 33.3 + 33.4) still counts as 100.
    // Same rule in TutorAnalytics.kt.
    const totalEnteredWeight = cAssessments.reduce((s, a) => s + (Number(a.weight) || 0), 0);
    const weightsNeedAttention = cAssessments.length > 0 && Math.abs(totalEnteredWeight - 100) > 0.01;
    const totalDefinedWeight = Math.max(totalEnteredWeight, 100);
    const remainingWeight = Math.max(0, totalDefinedWeight - completedWeight);
    const target = Number(course.targetGrade || 90);
    const targetPointsNeeded = target * (totalDefinedWeight / 100);
    const requiredAverageOnRemaining =
      remainingWeight > 0 ? (targetPointsNeeded - earnedWeightedPoints) / (remainingWeight / 100) : null;
    // Final grade if the student scores 100% on everything not yet graded.
    // Shown when the target is out of reach. Same calculation in TutorAnalytics.kt.
    const maxReachableGrade = (earnedWeightedPoints + remainingWeight) / (totalDefinedWeight / 100);

    const examinable = cTopics.filter((t) => t.examinable !== false);
    const coveredExaminable = examinable.filter((t) => !!t.covered);
    // Covered topics the student has not rated yet, shown on screen so missing
    // feedback is visible rather than hidden inside the readiness number.
    const unratedCoveredCount = coveredExaminable.filter(
      (t) => !["understood", "partial", "unclear"].includes(t.latestUnderstanding)
    ).length;
    let examReadinessPercent = 0;
    if (examinable.length > 0) {
      const weighted = examinable.reduce((sum, t) => {
        if (!t.covered) return sum;
        if (t.latestUnderstanding === "understood") return sum + 1.0;
        if (t.latestUnderstanding === "partial") return sum + 0.6;
        if (t.latestUnderstanding === "unclear") return sum + 0.25;
        // Covered but not yet rated by the student: 0.5 means "unknown".
        // Must stay at or below "partial" so skipping feedback never scores
        // higher than honest feedback. Same value in TutorAnalytics.kt.
        return sum + 0.5;
      }, 0);
      examReadinessPercent = Math.min(100, Math.max(0, Math.round((weighted / examinable.length) * 100)));
    }

    const folderCompletenessCount = MATERIAL_FOLDERS.filter((f) =>
      cMaterials.some((m) => m.folderType === f.key)
    ).length;
    const unsubmittedAssessmentCount = cAssessments.filter((a) => !a.submittedWorkUrl).length;

    const alerts = [];
    const topicById = Object.fromEntries(cTopics.map((t) => [t.id, t]));
    const latestCompByTopic = {};
    for (const ce of comprehensionEntries) {
      if (ce.courseId === course.id) latestCompByTopic[ce.topicId] = ce.understanding;
    }
    for (const a of scored) {
      const pct = (a.score / a.maxScore) * 100;
      if (pct < 70) {
        for (const tid of a.coveredTopicIds || []) {
          const topic = topicById[tid];
          if (!topic) continue;
          const rating = latestCompByTopic[tid] || topic.latestUnderstanding;
          if (rating === "understood") {
            alerts.push(
              `${a.title} (${Math.round(pct)}%): "${topic.title}" was rated Understood — student may be overestimating grasp.`
            );
          } else if (rating === "unclear") {
            alerts.push(
              `${a.title} (${Math.round(pct)}%): "${topic.title}" was flagged Unclear — revisit before next exam.`
            );
          }
        }
      }
    }

    return {
      course,
      topics: cTopics,
      assessments: cAssessments,
      materials: cMaterials,
      completedWeight,
      remainingWeight,
      totalEnteredWeight,
      weightsNeedAttention,
      currentWeightedAverage,
      requiredAverageOnRemaining,
      maxReachableGrade,
      examReadinessPercent,
      coveredExaminableCount: coveredExaminable.length,
      totalExaminableCount: examinable.length,
      unratedCoveredCount,
      folderCompletenessCount,
      unsubmittedAssessmentCount,
      comprehensionAlerts: [...new Set(alerts)]
    };
  });
}

export function computeHonestCorrelation(assessments, records, incidents) {
  const scored = assessments.filter((a) => typeof a.score === "number" && a.maxScore > 0);
  if (scored.length < 2 || records.length === 0) {
    return {
      sampleCount: scored.length,
      verdict: "Insufficient data yet",
      detail: "Record at least 2 graded assessments alongside session logs to test whether attendance predicts results."
    };
  }
  const activeIncidents = incidents.filter((i) => !i.voided);
  const onTimeRate = records.filter((r) => r.punctualityFlag === "on_time").length / records.length;
  const onTimeText = `${Math.round(onTimeRate * 100)}% of sessions on time`;

  if (activeIncidents.length === 0) {
    return {
      sampleCount: scored.length,
      verdict: "No incidents logged, so nothing to compare",
      detail: `There are no active incidents, so grades cannot be compared with and without them (${onTimeText}).`
    };
  }

  // Sort each graded assessment by its OWN date: did any active incident
  // happen in the 14 days before it?
  const WINDOW_MS = 14 * 24 * 60 * 60 * 1000;
  const afterIncidents = [];
  const clean = [];
  let undated = 0;
  for (const a of scored) {
    const testStartMs = localDateToMs(a.date);
    if (testStartMs === null) {
      undated++;
      continue;
    }
    const pct = (a.score / a.maxScore) * 100;
    const incidentsBefore = activeIncidents.filter(
      (i) => (i.occurredAtMs || 0) >= testStartMs - WINDOW_MS && (i.occurredAtMs || 0) < testStartMs
    ).length;
    if (incidentsBefore > 0) {
      afterIncidents.push(pct);
    } else {
      clean.push(pct);
    }
  }

  const undatedText = undated > 0 ? ` ${undated} graded assessment(s) have no date and were left out.` : "";
  const MIN_PER_GROUP = 2;
  if (afterIncidents.length < MIN_PER_GROUP || clean.length < MIN_PER_GROUP) {
    return {
      sampleCount: afterIncidents.length + clean.length,
      verdict: "Not enough data to tell yet",
      detail: `${clean.length} graded assessment(s) with no incidents in the 2 weeks before, ${afterIncidents.length} after incidents; need at least ${MIN_PER_GROUP} of each to compare.${undatedText}`
    };
  }

  const average = (list) => list.reduce((s, x) => s + x, 0) / list.length;
  const cleanAvg = average(clean);
  const afterAvg = average(afterIncidents);
  const gap = Math.round(Math.abs(cleanAvg - afterAvg));
  const total = afterIncidents.length + clean.length;
  const comparison = `Averaged ${Math.round(afterAvg)}% after incidents (${afterIncidents.length} assessments) vs ${Math.round(cleanAvg)}% with none in the 2 weeks before (${clean.length} assessments); ${onTimeText}.`;
  const caution = ` Based on ${total} assessments — a small sample; treat as a hint, not proof.${undatedText}`;

  let verdict;
  if (gap < 5) {
    verdict = "No clear link between attendance and grades";
  } else if (afterAvg < cleanAvg) {
    verdict = `Grades were ${gap} points lower after incidents`;
  } else {
    verdict = `Grades were ${gap} points higher after incidents`;
  }
  return { sampleCount: total, verdict, detail: comparison + caution };
}

// Turns a "YYYY-MM-DD" date into the start of that day in the device's own
// timezone (not UTC). Returns null if the date is missing or malformed.
function localDateToMs(dateStr) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateStr || "");
  if (!m) return null;
  return new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3])).getTime();
}

export function countRecentLates(records, weeksWindow = 3) {
  const cutoff = Date.now() - weeksWindow * 7 * 24 * 60 * 60 * 1000;
  return records.filter((r) => (r.actualStartTimeMs || 0) >= cutoff && r.punctualityFlag === "late").length;
}

export function countActiveAgedIncidents(incidents, agingWeeks, windowWeeks, categories) {
  const now = Date.now();
  const agingCutoff = now - agingWeeks * 7 * 24 * 60 * 60 * 1000;
  const windowCutoff = now - windowWeeks * 7 * 24 * 60 * 60 * 1000;
  const effective = Math.max(agingCutoff, windowCutoff);
  return incidents.filter((i) => !i.voided && (i.occurredAtMs || 0) >= effective && categories.includes(i.category));
}

export function buildDescriptiveReportDraft(assignment, standings, records, notes, comprehensionEntries) {
  const totalMinutes = records
    .filter((r) => (r.actualEndTimeMs || 0) > (r.actualStartTimeMs || 0))
    .reduce((sum, r) => sum + Math.floor((r.actualEndTimeMs - r.actualStartTimeMs) / 60000), 0);
  const pos = notes.filter((n) => n.noteType === "positive").length;
  const con = notes.filter((n) => n.noteType === "concern").length;
  const unclear = comprehensionEntries.filter((c) => c.understanding === "unclear").length;

  const lines = [
    `SEMESTER DESCRIPTIVE REPORT — ${assignment.title}`,
    `Student: ${assignment.studentName || "Assigned Student"} | Teacher: ${assignment.teacherName || "Tutor"}`,
    `Period Start: ${assignment.startDate} | Completed Sessions: ${records.length} (${Math.floor(totalMinutes / 60)}h ${totalMinutes % 60}m)`,
    "",
    "1. COURSE STANDING & EXAM READINESS"
  ];
  if (standings.length === 0) {
    lines.push("- No courses recorded yet.");
  } else {
    for (const s of standings) {
      const avg = s.currentWeightedAverage !== null ? `${Math.round(s.currentWeightedAverage)}%` : "Pending scores";
      lines.push(
        `- ${s.course.code} (${s.course.title}): Standing ${avg} | Exam Readiness ${s.examReadinessPercent}% (${s.coveredExaminableCount}/${s.totalExaminableCount} examinable topics${s.unratedCoveredCount > 0 ? `, ${s.unratedCoveredCount} covered unrated` : ""}) | Course File ${s.folderCompletenessCount}/4 folders`
      );
    }
  }
  lines.push(
    "",
    "2. COMPREHENSION & FOCUS PATTERNS",
    `- Logged comprehension signals: ${comprehensionEntries.length} entries (${unclear} flagged for revisiting).`,
    `- Session notes logged: ${pos} positive observations, ${con} exception notes.`,
    "",
    "3. RECOMMENDED NEXT STEPS"
  );
  const topAlerts = standings.flatMap((s) => s.comprehensionAlerts).slice(0, 3);
  if (topAlerts.length === 0) {
    lines.push("- Continue current weekly pacing and verify all 4 course file folders before final submission.");
  } else {
    for (const a of topAlerts) lines.push(`- ${a}`);
  }
  return lines.join("\n");
}
