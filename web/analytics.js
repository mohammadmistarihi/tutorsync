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
    const totalDefinedWeight = Math.max(
      cAssessments.reduce((s, a) => s + (Number(a.weight) || 0), 0),
      100
    );
    const remainingWeight = Math.max(0, totalDefinedWeight - completedWeight);
    const target = Number(course.targetGrade || 90);
    const targetPointsNeeded = target * (totalDefinedWeight / 100);
    const requiredAverageOnRemaining =
      remainingWeight > 0 ? (targetPointsNeeded - earnedWeightedPoints) / (remainingWeight / 100) : null;

    const examinable = cTopics.filter((t) => t.examinable !== false);
    const coveredExaminable = examinable.filter((t) => !!t.covered);
    let examReadinessPercent = 0;
    if (examinable.length > 0) {
      const weighted = examinable.reduce((sum, t) => {
        if (!t.covered) return sum;
        if (t.latestUnderstanding === "understood") return sum + 1.0;
        if (t.latestUnderstanding === "partial") return sum + 0.6;
        if (t.latestUnderstanding === "unclear") return sum + 0.25;
        return sum + 0.75;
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
      currentWeightedAverage,
      requiredAverageOnRemaining,
      examReadinessPercent,
      coveredExaminableCount: coveredExaminable.length,
      totalExaminableCount: examinable.length,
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
  const avgPct = scored.reduce((s, a) => s + (a.score / a.maxScore) * 100, 0) / scored.length;

  const withInc = [];
  const withoutInc = [];
  for (const a of scored) {
    const pct = (a.score / a.maxScore) * 100;
    if (activeIncidents.length >= 2 && records.some((r) => r.punctualityFlag === "late")) {
      withInc.push(pct);
    } else {
      withoutInc.push(pct);
    }
  }
  const spread =
    withInc.length > 0 && withoutInc.length > 0
      ? Math.abs(withoutInc.reduce((a, b) => a + b, 0) / withoutInc.length - withInc.reduce((a, b) => a + b, 0) / withInc.length)
      : 0;

  if (activeIncidents.length === 0) {
    return {
      sampleCount: scored.length,
      verdict: `No attendance-drop signal (${Math.round(onTimeRate * 100)}% on-time)`,
      detail: `Average grade is ${Math.round(avgPct)}% with zero active attendance incidents; scores track topic preparation rather than punctuality.`
    };
  }
  if (spread < 5) {
    return {
      sampleCount: scored.length,
      verdict: "Attendance does NOT predict grade drop here",
      detail: `Honest check: despite ${activeIncidents.length} active incident(s), assessment average remains ${Math.round(avgPct)}% (${Math.round(onTimeRate * 100)}% on-time). Focus on comprehension gaps rather than attendance.`
    };
  }
  return {
    sampleCount: scored.length,
    verdict: `Moderate link observed (${Math.round(spread)} pt gap)`,
    detail: `Assessments during periods with repeated incidents averaged ${Math.round(spread)} points lower (${Math.round(avgPct)}% overall).`
  };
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
        `- ${s.course.code} (${s.course.title}): Standing ${avg} | Exam Readiness ${s.examReadinessPercent}% (${s.coveredExaminableCount}/${s.totalExaminableCount} examinable topics) | Course File ${s.folderCompletenessCount}/4 folders`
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
