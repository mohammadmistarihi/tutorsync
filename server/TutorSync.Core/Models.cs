// What the calculations work with, described in C#.
//
// Each type matches a collection in docs/data-model.md, but holds only the fields the
// calculations use. The other fields come with the database (docs/conversion-plan.md, step 2).

namespace TutorSync.Core;

// ---------- Fixed lists of choices ----------

/// <summary>How well the student says a topic landed.</summary>
public enum Understanding { Unrated, Understood, Partial, Unclear }

/// <summary>How a session started, as the teacher marked it.</summary>
public enum Punctuality { OnTime, Late, TeacherDelay }

/// <summary>The four folders of the end-of-semester course file.</summary>
public enum MaterialFolder { Syllabus, TeachingMaterial, AssessmentsGiven, AssessmentsSubmitted }

public enum IncidentCategory { Late15Plus, UnexplainedAbsence, NoShow30Plus, DeclinedUnder24h }

// ---------- What goes into the calculations ----------

/// <summary>A workspace: one teacher, one student and an optional supervisor.</summary>
public record TutoringAssignment
{
    public string Title { get; init; } = "";
    public string? StudentName { get; init; }
    public string? TeacherName { get; init; }
    public DateOnly StartDate { get; init; }
}

public record Course
{
    public required string Id { get; init; }
    public string Title { get; init; } = "";
    public string Code { get; init; } = "";

    /// <summary>The grade to aim for, 0 to 100. Missing or 0 counts as 90, as on the current portal.</summary>
    public double? TargetGrade { get; init; }
}

/// <summary>A chapter or unit of a course.</summary>
public record Topic
{
    public required string Id { get; init; }
    public required string CourseId { get; init; }
    public string Title { get; init; } = "";
    public bool Examinable { get; init; } = true;
    public bool Covered { get; init; }
    public Understanding LatestUnderstanding { get; init; } = Understanding.Unrated;
}

/// <summary>A quiz, exam, assignment or project.</summary>
public record Assessment
{
    public required string Id { get; init; }
    public required string CourseId { get; init; }
    public string Title { get; init; } = "";
    public DateOnly? Date { get; init; }

    /// <summary>Percent of the course, 0 to 100.</summary>
    public double Weight { get; init; }

    /// <summary>Missing means not graded yet.</summary>
    public double? Score { get; init; }
    public double MaxScore { get; init; }
    public IReadOnlyList<string> CoveredTopicIds { get; init; } = [];
    public string? SubmittedWorkUrl { get; init; }
}

/// <summary>A Google Drive link filed in one of the four course-file folders.</summary>
public record Material
{
    public required string CourseId { get; init; }
    public MaterialFolder Folder { get; init; }
}

/// <summary>The student's rating of one topic after a session.</summary>
public record ComprehensionEntry
{
    public required string CourseId { get; init; }
    public required string TopicId { get; init; }
    public Understanding Understanding { get; init; }
}

/// <summary>What actually happened in a session.</summary>
public record SessionRecord
{
    public DateTimeOffset ActualStart { get; init; }

    /// <summary>Missing while the session is still running.</summary>
    public DateTimeOffset? ActualEnd { get; init; }
    public Punctuality Punctuality { get; init; }
}

public record Incident
{
    public IncidentCategory Category { get; init; }
    public DateTimeOffset OccurredAt { get; init; }

    /// <summary>A voided incident is kept, but no longer counts.</summary>
    public bool Voided { get; init; }
}

// ---------- What comes out of the calculations ----------

/// <summary>Everything calculated about one course.</summary>
public record CourseStanding
{
    public required Course Course { get; init; }

    /// <summary>Total weight of the assessments that have a grade.</summary>
    public double CompletedWeight { get; init; }
    public double RemainingWeight { get; init; }
    public double TotalEnteredWeight { get; init; }

    /// <summary>True when the entered weights do not add up to 100.</summary>
    public bool WeightsNeedAttention { get; init; }

    /// <summary>Missing until something is graded.</summary>
    public double? CurrentWeightedAverage { get; init; }

    /// <summary>Above 100 means the target is out of reach; 0 or less means it is already secured.</summary>
    public double? RequiredAverageOnRemaining { get; init; }

    /// <summary>The final grade if the student scores 100% on everything not graded yet.</summary>
    public double MaxReachableGrade { get; init; }
    public int ExamReadinessPercent { get; init; }
    public int CoveredExaminableCount { get; init; }
    public int TotalExaminableCount { get; init; }

    /// <summary>Covered topics the student has not rated yet.</summary>
    public int UnratedCoveredCount { get; init; }

    /// <summary>How many of the four course-file folders hold at least one link.</summary>
    public int FolderCompletenessCount { get; init; }
    public int UnsubmittedAssessmentCount { get; init; }
    public required IReadOnlyList<string> ComprehensionAlerts { get; init; }
}

/// <summary>The answer to "does attendance go with lower grades?"</summary>
public record CorrelationResult(int SampleCount, string Verdict, string Detail);
