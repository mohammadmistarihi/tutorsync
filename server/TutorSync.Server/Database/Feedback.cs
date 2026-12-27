using System.ComponentModel.DataAnnotations;
using TutorSync.Core;

namespace TutorSync.Server.Database;

public enum FlaggedIssue { None, NeedsExamples, NeedsReview, PrereqGap, PacingFast }

/// <summary>The student's rating of one topic after a session. Once given, it never changes.</summary>
public class ComprehensionEntry : WorkspaceRecord
{
    public required Guid SessionRecordId { get; init; }
    public required Guid CourseId { get; init; }
    public required Guid TopicId { get; init; }

    /// <summary>The topic's title when it was rated.</summary>
    [StringLength(160, MinimumLength = 1)]
    public required string TopicTitle { get; init; }

    [DeniedValues(Understanding.Unrated)]
    public required Understanding Understanding { get; init; }

    public required FlaggedIssue FlaggedIssue { get; init; }
}

/// <summary>
/// The student's confidential rating of the teaching. For the student and the supervisor only,
/// NEVER the teacher, who sees only monthly averages. The server works those out from these
/// records (before: teaching_feedback_monthly).
/// </summary>
public class TeachingFeedback : WorkspaceRecord
{
    public required Guid SessionRecordId { get; init; }

    /// <summary>The month of the session, such as 2026-12.</summary>
    [RegularExpression("^[0-9]{4}-(0[1-9]|1[0-2])$")]
    public required string MonthKey { get; init; }

    [Range(1, 5)]
    public required int PaceRating { get; init; }

    [Range(1, 5)]
    public required int ClarityRating { get; init; }

    [Range(1, 5)]
    public required int MethodRating { get; init; }

    [Range(1, 5)]
    public required int DeliveryRating { get; init; }

    [StringLength(500)]
    public string Comment { get; init; } = "";
}
