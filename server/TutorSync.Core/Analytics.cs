using static System.FormattableString;

namespace TutorSync.Core;

/// <summary>
/// The calculations: course standings, exam readiness, the attendance check, the
/// incident counts and the semester report draft.
/// </summary>
/// <remarks>
/// Converted from web/analytics.js, and the answers must stay the same. Until the current
/// portal and phone app are retired there are three copies: this one, web/analytics.js and
/// TutorAnalytics.kt. A change to one must be made to all three.
///
/// Three things are different here because this runs on a server, not on the teacher's device:
/// - The current time is handed in ("now"), so that it can be tested.
/// - The teacher's time zone is handed in, because a server's own clock is usually set to UTC.
/// - Text is built with Invariant(...). Without it, a server set to Arabic (Saudi Arabia)
///   would write dates in the Hijri calendar.
/// </remarks>
public static class Analytics
{
    /// <summary>Used when a course has no target grade.</summary>
    private const double DefaultTargetGrade = 90;

    /// <summary>Below this, an assessment is compared with how the student rated its topics.</summary>
    private const double LowScorePercent = 70;

    // ---------- Course standings ----------

    public static IReadOnlyList<CourseStanding> ComputeCourseStandings(
        IReadOnlyList<Course> courses,
        IReadOnlyList<Topic> topics,
        IReadOnlyList<Assessment> assessments,
        IReadOnlyList<Material> materials,
        IReadOnlyList<ComprehensionEntry> comprehensionEntries) =>
        courses.Select(course => ComputeStanding(
            course,
            topics.Where(t => t.CourseId == course.Id).ToList(),
            assessments.Where(a => a.CourseId == course.Id).ToList(),
            materials.Where(m => m.CourseId == course.Id).ToList(),
            comprehensionEntries.Where(c => c.CourseId == course.Id).ToList())).ToList();

    private static CourseStanding ComputeStanding(
        Course course,
        List<Topic> topics,
        List<Assessment> assessments,
        List<Material> materials,
        List<ComprehensionEntry> ratings)
    {
        // The weighted average so far.
        var graded = assessments.Where(IsGraded).ToList();
        var completedWeight = graded.Sum(a => a.Weight);
        var earnedWeightedPoints = graded.Sum(a => Percent(a) * (a.Weight / 100));
        double? currentWeightedAverage =
            completedWeight > 0 ? earnedWeightedPoints / (completedWeight / 100) : null;

        // The total of the weights the teacher entered. Shown with a warning when it is not
        // 100, because the figures below quietly treat anything under 100 as 100.
        // Small rounding (33.3 + 33.3 + 33.4) still counts as 100.
        var totalEnteredWeight = assessments.Sum(a => a.Weight);
        var weightsNeedAttention = assessments.Count > 0 && Math.Abs(totalEnteredWeight - 100) > 0.01;

        // What is needed on the rest to reach the target, and the best grade still possible.
        var totalDefinedWeight = Math.Max(totalEnteredWeight, 100);
        var remainingWeight = Math.Max(0, totalDefinedWeight - completedWeight);
        var target = course.TargetGrade is null or 0 ? DefaultTargetGrade : course.TargetGrade.Value;
        var targetPointsNeeded = target * (totalDefinedWeight / 100);
        double? requiredAverageOnRemaining =
            remainingWeight > 0 ? (targetPointsNeeded - earnedWeightedPoints) / (remainingWeight / 100) : null;
        var maxReachableGrade = (earnedWeightedPoints + remainingWeight) / (totalDefinedWeight / 100);

        // Exam readiness: examinable topics covered, weighted by how well the student rated them.
        var examinable = topics.Where(t => t.Examinable).ToList();
        var covered = examinable.Where(t => t.Covered).ToList();
        var examReadinessPercent = examinable.Count == 0
            ? 0
            : Math.Clamp(RoundHalfUp(covered.Sum(ReadinessWeight) / examinable.Count * 100), 0, 100);

        return new CourseStanding
        {
            Course = course,
            CompletedWeight = completedWeight,
            RemainingWeight = remainingWeight,
            TotalEnteredWeight = totalEnteredWeight,
            WeightsNeedAttention = weightsNeedAttention,
            CurrentWeightedAverage = currentWeightedAverage,
            RequiredAverageOnRemaining = requiredAverageOnRemaining,
            MaxReachableGrade = maxReachableGrade,
            ExamReadinessPercent = examReadinessPercent,
            CoveredExaminableCount = covered.Count,
            TotalExaminableCount = examinable.Count,
            // Shown on screen, so missing feedback is visible and not hidden in the readiness number.
            UnratedCoveredCount = covered.Count(t => t.LatestUnderstanding == Understanding.Unrated),
            FolderCompletenessCount = materials.Select(m => m.Folder).Distinct().Count(),
            UnsubmittedAssessmentCount = assessments.Count(a => string.IsNullOrEmpty(a.SubmittedWorkUrl)),
            ComprehensionAlerts = ComprehensionAlerts(graded, topics, ratings)
        };
    }

    private static double ReadinessWeight(Topic topic) => topic.LatestUnderstanding switch
    {
        Understanding.Understood => 1.0,
        Understanding.Partial => 0.6,
        Understanding.Unclear => 0.25,
        // Covered but not rated yet: 0.5 means "unknown". It must stay at or below Partial,
        // so that skipping feedback never scores higher than honest feedback.
        _ => 0.5
    };

    /// <summary>Low scores on topics the student rated Understood or Unclear.</summary>
    private static List<string> ComprehensionAlerts(
        List<Assessment> graded, List<Topic> topics, List<ComprehensionEntry> ratings)
    {
        var topicById = topics.ToDictionary(t => t.Id);

        // Keeps whichever rating comes last in the list, exactly as the current portal does.
        // It should be the newest one: docs/fixes.md, item 24, still open in all three copies.
        var ratingByTopic = new Dictionary<string, Understanding>();
        foreach (var rating in ratings)
        {
            ratingByTopic[rating.TopicId] = rating.Understanding;
        }

        var alerts = new List<string>();
        foreach (var assessment in graded)
        {
            var percent = Percent(assessment);
            if (percent >= LowScorePercent) continue;

            foreach (var topicId in assessment.CoveredTopicIds)
            {
                if (!topicById.TryGetValue(topicId, out var topic)) continue;

                var understanding = ratingByTopic.TryGetValue(topicId, out var rated)
                    ? rated
                    : topic.LatestUnderstanding;
                if (understanding == Understanding.Understood)
                {
                    alerts.Add(Invariant(
                        $"{assessment.Title} ({RoundHalfUp(percent)}%): \"{topic.Title}\" was rated Understood — student may be overestimating grasp."));
                }
                else if (understanding == Understanding.Unclear)
                {
                    alerts.Add(Invariant(
                        $"{assessment.Title} ({RoundHalfUp(percent)}%): \"{topic.Title}\" was flagged Unclear — revisit before next exam."));
                }
            }
        }
        return alerts.Distinct().ToList();
    }

    // ---------- Does attendance go with lower grades? ----------

    /// <param name="timeZone">The teacher's time zone. It decides when the day of an assessment starts.</param>
    public static CorrelationResult ComputeHonestCorrelation(
        IReadOnlyList<Assessment> assessments,
        IReadOnlyList<SessionRecord> records,
        IReadOnlyList<Incident> incidents,
        TimeZoneInfo timeZone)
    {
        var graded = assessments.Where(IsGraded).ToList();
        if (graded.Count < 2 || records.Count == 0)
        {
            return new CorrelationResult(
                graded.Count,
                "Insufficient data yet",
                "Record at least 2 graded assessments alongside session logs to test whether attendance predicts results.");
        }

        var activeIncidents = incidents.Where(i => !i.Voided).ToList();
        var onTimeRate = (double)records.Count(r => r.Punctuality == Punctuality.OnTime) / records.Count;
        var onTimeText = Invariant($"{RoundHalfUp(onTimeRate * 100)}% of sessions on time");

        if (activeIncidents.Count == 0)
        {
            return new CorrelationResult(
                graded.Count,
                "No incidents logged, so nothing to compare",
                $"There are no active incidents, so grades cannot be compared with and without them ({onTimeText}).");
        }

        // Sort each graded assessment by its OWN date: did any active incident happen in the
        // 14 days before it?
        var window = TimeSpan.FromDays(14);
        var afterIncidents = new List<double>();
        var clean = new List<double>();
        var undated = 0;
        foreach (var assessment in graded)
        {
            if (assessment.Date is not { } date)
            {
                undated++;
                continue;
            }

            var dayStart = StartOfDay(date, timeZone);
            var hadIncident = activeIncidents.Any(i => i.OccurredAt >= dayStart - window && i.OccurredAt < dayStart);
            (hadIncident ? afterIncidents : clean).Add(Percent(assessment));
        }

        var undatedText = undated > 0
            ? Invariant($" {undated} graded assessment(s) have no date and were left out.")
            : "";
        const int minPerGroup = 2;
        var total = afterIncidents.Count + clean.Count;
        if (afterIncidents.Count < minPerGroup || clean.Count < minPerGroup)
        {
            return new CorrelationResult(
                total,
                "Not enough data to tell yet",
                Invariant($"{clean.Count} graded assessment(s) with no incidents in the 2 weeks before, {afterIncidents.Count} after incidents; need at least {minPerGroup} of each to compare.{undatedText}"));
        }

        var cleanAverage = clean.Average();
        var afterAverage = afterIncidents.Average();
        var gap = RoundHalfUp(Math.Abs(cleanAverage - afterAverage));
        var comparison = Invariant(
            $"Averaged {RoundHalfUp(afterAverage)}% after incidents ({afterIncidents.Count} assessments) vs {RoundHalfUp(cleanAverage)}% with none in the 2 weeks before ({clean.Count} assessments); {onTimeText}.");
        var caution = Invariant(
            $" Based on {total} assessments — a small sample; treat as a hint, not proof.{undatedText}");

        string verdict;
        if (gap < 5)
        {
            verdict = "No clear link between attendance and grades";
        }
        else if (afterAverage < cleanAverage)
        {
            verdict = Invariant($"Grades were {gap} points lower after incidents");
        }
        else
        {
            verdict = Invariant($"Grades were {gap} points higher after incidents");
        }
        return new CorrelationResult(total, verdict, comparison + caution);
    }

    // ---------- Counting lateness and incidents ----------

    /// <summary>How many sessions started late in the last few weeks.</summary>
    public static int CountRecentLates(IReadOnlyList<SessionRecord> records, DateTimeOffset now, int weeksWindow = 3)
    {
        var cutoff = now - TimeSpan.FromDays(7 * weeksWindow);
        return records.Count(r => r.ActualStart >= cutoff && r.Punctuality == Punctuality.Late);
    }

    /// <summary>
    /// The incidents that still count towards a threshold: not voided, one of the given
    /// categories, and inside both the counting window and the ageing window.
    /// Called countActiveAgedIncidents in the other two copies.
    /// </summary>
    public static IReadOnlyList<Incident> FindActiveAgedIncidents(
        IReadOnlyList<Incident> incidents,
        DateTimeOffset now,
        int agingWeeks,
        int windowWeeks,
        IReadOnlyCollection<IncidentCategory> categories)
    {
        var cutoff = now - TimeSpan.FromDays(7 * Math.Min(agingWeeks, windowWeeks));
        return incidents
            .Where(i => !i.Voided && i.OccurredAt >= cutoff && categories.Contains(i.Category))
            .ToList();
    }

    // ---------- The semester report draft ----------

    /// <remarks>
    /// The supervisor reads the saved report, so the draft must never use behaviour notes,
    /// which are for the teacher and student only. It is not even given them (fix 23).
    /// </remarks>
    public static string BuildDescriptiveReportDraft(
        TutoringAssignment assignment,
        IReadOnlyList<CourseStanding> standings,
        IReadOnlyList<SessionRecord> records,
        IReadOnlyList<ComprehensionEntry> comprehensionEntries)
    {
        var totalMinutes = records
            .Where(r => r.ActualEnd > r.ActualStart)
            .Sum(r => (r.ActualEnd!.Value - r.ActualStart).Ticks / TimeSpan.TicksPerMinute);
        var unclear = comprehensionEntries.Count(c => c.Understanding == Understanding.Unclear);
        var studentName = string.IsNullOrEmpty(assignment.StudentName) ? "Assigned Student" : assignment.StudentName;
        var teacherName = string.IsNullOrEmpty(assignment.TeacherName) ? "Tutor" : assignment.TeacherName;

        var lines = new List<string>
        {
            $"SEMESTER DESCRIPTIVE REPORT — {assignment.Title}",
            $"Student: {studentName} | Teacher: {teacherName}",
            Invariant($"Period Start: {assignment.StartDate:yyyy-MM-dd} | Completed Sessions: {records.Count} ({totalMinutes / 60}h {totalMinutes % 60}m)"),
            "",
            "1. COURSE STANDING & EXAM READINESS"
        };

        if (standings.Count == 0)
        {
            lines.Add("- No courses recorded yet.");
        }
        foreach (var s in standings)
        {
            var average = s.CurrentWeightedAverage is { } value
                ? Invariant($"{RoundHalfUp(value)}%")
                : "Pending scores";
            var unrated = s.UnratedCoveredCount > 0
                ? Invariant($", {s.UnratedCoveredCount} covered unrated")
                : "";
            lines.Add(Invariant(
                $"- {s.Course.Code} ({s.Course.Title}): Standing {average} | Exam Readiness {s.ExamReadinessPercent}% ({s.CoveredExaminableCount}/{s.TotalExaminableCount} examinable topics{unrated}) | Course File {s.FolderCompletenessCount}/4 folders"));
        }

        lines.Add("");
        lines.Add("2. COMPREHENSION");
        lines.Add(Invariant(
            $"- Logged comprehension signals: {comprehensionEntries.Count} entries ({unclear} flagged for revisiting)."));
        lines.Add("");
        lines.Add("3. RECOMMENDED NEXT STEPS");

        var topAlerts = standings.SelectMany(s => s.ComprehensionAlerts).Take(3).ToList();
        if (topAlerts.Count == 0)
        {
            lines.Add("- Continue current weekly pacing and verify all 4 course file folders before final submission.");
        }
        lines.AddRange(topAlerts.Select(alert => $"- {alert}"));

        return string.Join("\n", lines);
    }

    // ---------- Helpers ----------

    private static bool IsGraded(Assessment assessment) => assessment.Score is not null && assessment.MaxScore > 0;

    /// <summary>The score as a percentage. Only for assessments that are graded.</summary>
    private static double Percent(Assessment assessment) => assessment.Score!.Value / assessment.MaxScore * 100;

    /// <summary>
    /// Rounds the way the current portal does: a half always goes up, so 62.5 becomes 63.
    /// C#'s own Math.Round would give 62.
    /// </summary>
    private static int RoundHalfUp(double value) => (int)Math.Floor(value + 0.5);

    /// <summary>The moment a calendar day begins in the given time zone.</summary>
    private static DateTimeOffset StartOfDay(DateOnly date, TimeZoneInfo timeZone)
    {
        var midnight = date.ToDateTime(TimeOnly.MinValue);
        return new DateTimeOffset(midnight, timeZone.GetUtcOffset(midnight));
    }
}
