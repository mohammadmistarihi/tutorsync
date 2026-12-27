using System.Globalization;
using System.Text.RegularExpressions;

namespace TutorSync.Core.Tests;

/// <summary>
/// Checks for the server's copy of the calculations (TutorSync.Core/Analytics.cs).
///
/// The first 17 are the same example cases, with the same names, as web/analytics.test.js and
/// TutorAnalyticsTest.kt on Android, so all three copies are held to the same answers.
/// If you change a calculation, change it in all three and add the case to all three.
///
/// The last 4 cover what those cases do not: the time zone, the calendar, and the two
/// functions that count lateness and incidents.
///
/// Run from the project folder:  dotnet test server/TutorSync.slnx
/// </summary>
public class AnalyticsTests
{
    // ---------- Helpers to build example data ----------

    private static readonly TimeZoneInfo Riyadh = TimeZoneInfo.FindSystemTimeZoneById("Asia/Riyadh");

    /// <summary>A moment in Riyadh time, 5 PM unless another time is given.</summary>
    private static DateTimeOffset At(int year, int month, int day, int hour = 17, int minute = 0) =>
        new(year, month, day, hour, minute, 0, TimeSpan.FromHours(3));

    private static Assessment Graded(string title, DateOnly? date, double score) =>
        new() { Id = title, CourseId = "c1", Title = title, Date = date, Score = score, MaxScore = 100 };

    private static readonly SessionRecord[] Sessions =
    [
        new() { Punctuality = Punctuality.OnTime },
        new() { Punctuality = Punctuality.Late },
        new() { Punctuality = Punctuality.Late },
        new() { Punctuality = Punctuality.OnTime }
    ];

    /// <summary>Quiz 1 and 2 before any incident; midterm and quiz 3 shortly after incidents.</summary>
    private static readonly Assessment[] FourTests =
    [
        Graded("Quiz 1", new DateOnly(2026, 10, 1), 93),
        Graded("Quiz 2", new DateOnly(2026, 10, 15), 90),
        Graded("Midterm", new DateOnly(2026, 11, 5), 35),
        Graded("Quiz 3", new DateOnly(2026, 11, 19), 29)
    ];

    /// <summary>Two lates before the midterm, one no-show before quiz 3.</summary>
    private static readonly Incident[] ThreeIncidents =
    [
        new() { OccurredAt = At(2026, 10, 27) },
        new() { OccurredAt = At(2026, 11, 1) },
        new() { OccurredAt = At(2026, 11, 12) }
    ];

    private static CorrelationResult Correlation(IEnumerable<Assessment> tests, IEnumerable<Incident> incidents) =>
        Analytics.ComputeHonestCorrelation(tests.ToList(), Sessions, incidents.ToList(), Riyadh);

    /// <summary>Builds a course from its topics' ratings. Null means the topic is not covered yet.</summary>
    private static CourseStanding StandingForTopics(params Understanding?[] ratings)
    {
        var topics = ratings.Select((rating, i) => new Topic
        {
            Id = $"t{i}",
            CourseId = "c1",
            Covered = rating is not null,
            LatestUnderstanding = rating ?? Understanding.Unrated
        }).ToList();
        return Analytics.ComputeCourseStandings([new Course { Id = "c1" }], topics, [], [], []).Single();
    }

    /// <summary>Builds a course with the given target and assessments. A null score means not graded yet.</summary>
    private static CourseStanding StandingForGrades(double target, params (double Weight, double? Score)[] tests)
    {
        var assessments = tests.Select((test, i) => new Assessment
        {
            Id = $"a{i}",
            CourseId = "c1",
            Weight = test.Weight,
            Score = test.Score,
            MaxScore = 100
        }).ToList();
        return Analytics.ComputeCourseStandings(
            [new Course { Id = "c1", TargetGrade = target }], [], assessments, [], []).Single();
    }

    // ---------- Fix 1: does attendance go with lower grades? ----------

    [Fact]
    public void fix1_gradesFallAfterIncidents_reportsTheGap()
    {
        var result = Correlation(FourTests, ThreeIncidents);
        Assert.Equal("Grades were 60 points lower after incidents", result.Verdict);
        Assert.Equal(4, result.SampleCount);
    }

    [Fact]
    public void fix1_sameIncidentsButPerfectGrades_reportsNoClearLink()
    {
        var result = Correlation(FourTests.Select(t => t with { Score = 95 }), ThreeIncidents);
        Assert.Equal("No clear link between attendance and grades", result.Verdict);
    }

    [Fact]
    public void fix1_noIncidents_saysNothingToCompare()
    {
        Assert.Equal("No incidents logged, so nothing to compare", Correlation(FourTests, []).Verdict);
    }

    [Fact]
    public void fix1_onlyOneTestAfterIncidents_saysNotEnoughData()
    {
        var result = Correlation(FourTests.Take(3), ThreeIncidents.Take(2));
        Assert.Equal("Not enough data to tell yet", result.Verdict);
    }

    [Fact]
    public void fix1_voidedIncidents_areIgnored()
    {
        var result = Correlation(FourTests, ThreeIncidents.Select(i => i with { Voided = true }));
        Assert.Equal("No incidents logged, so nothing to compare", result.Verdict);
    }

    [Fact]
    public void fix1_testWithNoDate_isLeftOutAndMentioned()
    {
        var result = Correlation(FourTests.Append(Graded("Quiz 0", null, 50)), ThreeIncidents);
        Assert.Equal("Grades were 60 points lower after incidents", result.Verdict);
        Assert.Equal(4, result.SampleCount);
        Assert.Contains("1 graded assessment(s) have no date and were left out", result.Detail);
    }

    // ---------- Fix 2: exam readiness ----------

    [Fact]
    public void fix2a_allPartial_scores60()
    {
        var standing = StandingForTopics(
            Understanding.Partial, Understanding.Partial, Understanding.Partial, Understanding.Partial);
        Assert.Equal(60, standing.ExamReadinessPercent);
    }

    [Fact]
    public void fix2a_neverRated_scores50_notMoreThanPartial()
    {
        var standing = StandingForTopics(
            Understanding.Unrated, Understanding.Unrated, Understanding.Unrated, Understanding.Unrated);
        Assert.Equal(50, standing.ExamReadinessPercent);
    }

    /// <summary>The exact answer is 62.5, so this also checks that a half rounds up.</summary>
    [Fact]
    public void fix2a_mixedCourse_scores63()
    {
        var standing = StandingForTopics(
            Understanding.Understood, Understanding.Understood, Understanding.Unrated, null);
        Assert.Equal(63, standing.ExamReadinessPercent);
    }

    [Fact]
    public void fix2b_mixedCourse_countsOneUnratedOfThreeCovered()
    {
        var standing = StandingForTopics(
            Understanding.Understood, Understanding.Understood, Understanding.Unrated, null);
        Assert.Equal(1, standing.UnratedCoveredCount);
        Assert.Equal(3, standing.CoveredExaminableCount);
    }

    [Fact]
    public void fix2b_uncoveredTopics_areNotCountedAsUnrated()
    {
        Assert.Equal(0, StandingForTopics(null, null).UnratedCoveredCount);
    }

    // ---------- Fix 3: what is needed on the rest ----------

    [Fact]
    public void fix3_targetOutOfReach_givesOver100AndBestPossible37()
    {
        var standing = StandingForGrades(90, (70, 10), (30, null));
        Assert.Equal(276.7, standing.RequiredAverageOnRemaining!.Value, 0.1);
        Assert.Equal(37, standing.MaxReachableGrade, 0.01);
    }

    [Fact]
    public void fix3_targetAlreadySecured_givesNegativeNeeded()
    {
        var standing = StandingForGrades(60, (70, 100), (30, null));
        Assert.Equal(-33.3, standing.RequiredAverageOnRemaining!.Value, 0.1);
    }

    // ---------- Fix 4: do the weights add up to 100? ----------

    [Fact]
    public void fix4_weightsAddUpTo37_needAttention()
    {
        var standing = StandingForGrades(90, (30, null), (7, null));
        Assert.Equal(37, standing.TotalEnteredWeight, 0.001);
        Assert.True(standing.WeightsNeedAttention);
    }

    [Fact]
    public void fix4_smallRounding_countsAs100()
    {
        Assert.False(StandingForGrades(90, (33.3, null), (33.3, null), (33.4, null)).WeightsNeedAttention);
    }

    [Fact]
    public void fix4_noAssessmentsYet_noWarning()
    {
        var standing = StandingForGrades(90);
        Assert.Equal(0, standing.TotalEnteredWeight, 0.001);
        Assert.False(standing.WeightsNeedAttention);
    }

    // ---------- Fix 23: the report the supervisor reads never mentions behaviour notes ----------

    [Fact]
    public void fix23_reportDraft_neverMentionsBehaviourNotes()
    {
        var draft = ExampleDraft();
        Assert.DoesNotMatch(new Regex("note|observation|exception|concern|behavio", RegexOptions.IgnoreCase), draft);
        Assert.Contains("Logged comprehension signals: 2 entries (1 flagged for revisiting).", draft);
    }

    private static string ExampleDraft() => Analytics.BuildDescriptiveReportDraft(
        new TutoringAssignment
        {
            Title = "Fall 2026",
            StudentName = "S",
            TeacherName = "T",
            StartDate = new DateOnly(2026, 9, 1)
        },
        [],
        [],
        [
            new ComprehensionEntry { CourseId = "c1", TopicId = "t1", Understanding = Understanding.Unclear },
            new ComprehensionEntry { CourseId = "c1", TopicId = "t2", Understanding = Understanding.Understood }
        ]);

    // ---------- Only on the server: time zone, calendar, and the two counting functions ----------

    /// <summary>
    /// Both incidents happen just after midnight in Riyadh, on the day of the test. That is still
    /// the evening before in UTC, so a server that used its own clock would count them as "before".
    /// </summary>
    [Fact]
    public void server_theDayStartsInTheTeachersTimeZone()
    {
        Incident[] sameDay =
        [
            new() { OccurredAt = At(2026, 11, 5, 0, 30) },
            new() { OccurredAt = At(2026, 11, 19, 0, 30) }
        ];
        var result = Correlation(FourTests, sameDay);

        // Quiz 3 is within 14 days of the midterm's incident. The midterm itself has none before it.
        Assert.StartsWith("3 graded assessment(s) with no incidents in the 2 weeks before, 1 after", result.Detail);
    }

    [Fact]
    public void server_reportDates_areNotHijri_whenTheServerIsSetToArabic()
    {
        var before = CultureInfo.CurrentCulture;
        try
        {
            CultureInfo.CurrentCulture = new CultureInfo("ar-SA");
            Assert.Contains("Period Start: 2026-09-01 |", ExampleDraft());
        }
        finally
        {
            CultureInfo.CurrentCulture = before;
        }
    }

    [Fact]
    public void recentLates_countsOnlyLateSessionsInsideTheWindow()
    {
        var now = At(2026, 12, 27);
        SessionRecord[] records =
        [
            new() { Punctuality = Punctuality.Late, ActualStart = now.AddDays(-21) },
            new() { Punctuality = Punctuality.Late, ActualStart = now.AddDays(-21).AddSeconds(-1) },
            new() { Punctuality = Punctuality.OnTime, ActualStart = now.AddDays(-1) },
            new() { Punctuality = Punctuality.TeacherDelay, ActualStart = now.AddDays(-1) }
        ];
        Assert.Equal(1, Analytics.CountRecentLates(records, now));
    }

    [Fact]
    public void agedIncidents_leaveOutVoidedOldAndOtherKinds()
    {
        var now = At(2026, 12, 27);
        Incident Late(int daysAgo) =>
            new() { Category = IncidentCategory.Late15Plus, OccurredAt = now.AddDays(-daysAgo) };
        Incident[] incidents =
        [
            Late(3),
            Late(20),
            Late(3) with { Voided = true },
            Late(3) with { Category = IncidentCategory.NoShow30Plus }
        ];

        int Count(int agingWeeks, int windowWeeks) => Analytics
            .FindActiveAgedIncidents(incidents, now, agingWeeks, windowWeeks, [IncidentCategory.Late15Plus]).Count;

        Assert.Equal(1, Count(agingWeeks: 7, windowWeeks: 2));
        Assert.Equal(2, Count(agingWeeks: 7, windowWeeks: 4));
        Assert.Equal(1, Count(agingWeeks: 1, windowWeeks: 4));
    }
}
