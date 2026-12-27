using System.ComponentModel.DataAnnotations;
using Microsoft.EntityFrameworkCore;
using TutorSync.Core;

namespace TutorSync.Server.Database;

public class Course : EditableRecord
{
    [StringLength(120, MinimumLength = 1)]
    public required string Title { get; set; }

    [StringLength(32, MinimumLength = 1)]
    public required string Code { get; set; }

    [StringLength(100)]
    public string Instructor { get; set; } = "";

    [StringLength(60, MinimumLength = 1)]
    public required string Semester { get; set; }

    [StringLength(120)]
    public string Schedule { get; set; } = "";

    /// <summary>The grade to aim for. Null or 0 counts as 90, as on the current portal.</summary>
    [Range(0.0, 100.0)]
    public double? TargetGrade { get; set; }

    [StringLength(500)]
    public string DriveRootUrl { get; set; } = "";
}

/// <summary>A chapter or unit of a course.</summary>
public class Topic : EditableRecord
{
    public required Guid CourseId { get; set; }

    [StringLength(160, MinimumLength = 1)]
    public required string Title { get; set; }

    [Range(0, 500)]
    public required int ChapterOrder { get; set; }

    public required bool Examinable { get; set; }
    public bool Covered { get; set; }
    public Understanding LatestUnderstanding { get; set; } = Understanding.Unrated;
}

public enum AssessmentType { Quiz, Midterm, Final, Assignment, Project }

/// <summary>A quiz, exam, assignment or project.</summary>
public class Assessment : EditableRecord
{
    public required Guid CourseId { get; set; }

    [StringLength(140, MinimumLength = 1)]
    public required string Title { get; set; }

    public required AssessmentType Type { get; set; }
    public required DateOnly Date { get; set; }

    /// <summary>Percent of the course.</summary>
    [Range(0.0, 100.0)]
    public required double Weight { get; set; }

    /// <summary>Null means not graded yet.</summary>
    [Range(0.0, 1000.0)]
    public double? Score { get; set; }

    [Range(0.0, 1000.0, MinimumIsExclusive = true)]
    public required double MaxScore { get; set; }

    [StringLength(500)]
    public string SubmittedWorkUrl { get; set; } = "";

    /// <summary>What it examines (before: coveredTopicIds).</summary>
    public List<AssessmentTopic> CoveredTopics { get; } = [];
}

/// <summary>One topic that an assessment examines.</summary>
[PrimaryKey(nameof(WorkspaceId), nameof(AssessmentId), nameof(TopicId))]
public class AssessmentTopic
{
    public Guid WorkspaceId { get; init; }
    public Guid AssessmentId { get; init; }
    public required Guid TopicId { get; init; }
}

/// <summary>A Google Drive link, filed in one of the four folders of the course file.</summary>
public class Material : EditableRecord
{
    [StringLength(160, MinimumLength = 1)]
    public required string Title { get; set; }

    /// <summary>Shown as a link only if it starts with https:// (fix 11).</summary>
    [StringLength(600, MinimumLength = 1)]
    public required string DriveUrl { get; set; }

    public required MaterialFolder FolderType { get; set; }
    public required Guid CourseId { get; set; }

    // Where else it belongs, if anywhere.
    public Guid? TopicId { get; set; }
    public Guid? PlanId { get; set; }
    public Guid? PlannedSessionId { get; set; }
}
