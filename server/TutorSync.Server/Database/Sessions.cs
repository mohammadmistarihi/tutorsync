using System.ComponentModel.DataAnnotations;
using Microsoft.EntityFrameworkCore;
using TutorSync.Core;

namespace TutorSync.Server.Database;

// ---------- Planning ----------

public enum PublishState { Draft, Published }

public class WeeklyPlan : EditableRecord
{
    public required DateOnly WeekStart { get; set; }

    [StringLength(120, MinimumLength = 1)]
    public required string Title { get; set; }

    public PublishState PublishState { get; set; } = PublishState.Draft;
    public DateTimeOffset? PublishedAt { get; set; }

    [Range(1, 10_000)]
    public int Version { get; set; } = 1;

    [Length(0, 30)]
    public List<string> VersionHistory { get; set; } = [];

    [StringLength(300)]
    public string ChangeSummary { get; set; } = "";
}

public enum SessionType { Regular, SpecialProject, ExamRevision }

public enum SessionStatus { Planned, InProgress, WaitingDetails, Completed, Cancelled }

public class PlannedSession : EditableRecord
{
    public required Guid PlanId { get; set; }
    public required DateOnly Date { get; set; }
    public required TimeOnly StartTime { get; set; }

    [Range(5, 600)]
    public required int DurationMinutes { get; set; }

    public required SessionType SessionType { get; set; }
    public SessionStatus Status { get; set; } = SessionStatus.Planned;
    public required bool AlarmEnabled { get; set; }

    [Range(0, 180)]
    public required int AlarmLeadMinutes { get; set; }

    [StringLength(500)]
    public string Notes { get; set; } = "";

    public List<PlannedSessionCourse> Courses { get; } = [];
    public List<PlannedSessionTopic> Topics { get; } = [];
}

[PrimaryKey(nameof(WorkspaceId), nameof(PlannedSessionId), nameof(CourseId))]
public class PlannedSessionCourse
{
    public Guid WorkspaceId { get; init; }
    public Guid PlannedSessionId { get; init; }
    public required Guid CourseId { get; init; }
}

[PrimaryKey(nameof(WorkspaceId), nameof(PlannedSessionId), nameof(TopicId))]
public class PlannedSessionTopic
{
    public Guid WorkspaceId { get; init; }
    public Guid PlannedSessionId { get; init; }
    public required Guid TopicId { get; init; }
}

// ---------- What actually happened ----------

public enum TeachingMethod { Quiz, PracticeProblems, ReviewOfMaterial, NewMaterial, ExamPreparation, ProjectWork }

public enum DetailState { InProgress, WaitingDetails, Completed }

public class SessionRecord : EditableRecord
{
    /// <summary>Null if the session was not planned.</summary>
    public Guid? PlannedSessionId { get; set; }

    public required DateOnly Date { get; set; }

    /// <summary>The time on the teacher's device, which the teacher may correct (before: actualStartTimeMs).</summary>
    public required DateTimeOffset ActualStart { get; set; }

    /// <summary>Null while the session is running (before: actualEndTimeMs, with 0 for running).</summary>
    public DateTimeOffset? ActualEnd { get; set; }

    public required Punctuality PunctualityFlag { get; set; }

    [Range(0, 300)]
    public int LateMinutes { get; set; }

    public required TeachingMethod MethodUsed { get; set; }
    public required DetailState DetailState { get; set; }
    public bool StudentFeedbackSubmitted { get; set; }

    // What was covered.
    public List<SessionRecordCourse> Courses { get; } = [];
    public List<SessionRecordTopic> Topics { get; } = [];
}

[PrimaryKey(nameof(WorkspaceId), nameof(SessionRecordId), nameof(CourseId))]
public class SessionRecordCourse
{
    public Guid WorkspaceId { get; init; }
    public Guid SessionRecordId { get; init; }
    public required Guid CourseId { get; init; }
}

[PrimaryKey(nameof(WorkspaceId), nameof(SessionRecordId), nameof(TopicId))]
public class SessionRecordTopic
{
    public Guid WorkspaceId { get; init; }
    public Guid SessionRecordId { get; init; }
    public required Guid TopicId { get; init; }
}

/// <summary>Solo mode: "did you study today?". CreatedByUid is who studied (before: userId).</summary>
public class StudyLog : WorkspaceRecord
{
    public required DateOnly Date { get; init; }
    public required Guid CourseId { get; init; }

    [StringLength(120, MinimumLength = 1)]
    public required string CourseTitle { get; init; }

    [Range(1, 720)]
    public required int Minutes { get; init; }
}

// ---------- Moving a session ----------

public enum RequesterRole { Teacher, Student }

public enum RequestState { Requested, Approved, Declined, CounterProposed }

/// <summary>A request to move a session. CreatedByUid is who asked (before: requesterUid).</summary>
public class RescheduleRequest : EditableRecord
{
    /// <summary>Null once the session is deleted. The answered request stays, as the record of what was agreed.</summary>
    public required Guid? PlannedSessionId { get; set; }

    public required RequesterRole RequesterRole { get; init; }

    /// <summary>When the session was, in words.</summary>
    [StringLength(120, MinimumLength = 1)]
    public required string OriginalSlot { get; init; }

    public required DateOnly ProposedDate { get; init; }
    public required TimeOnly ProposedTime { get; init; }

    [StringLength(300, MinimumLength = 1)]
    public required string Reason { get; init; }

    public RequestState State { get; set; } = RequestState.Requested;
    public DateOnly? CounterDate { get; set; }
    public TimeOnly? CounterTime { get; set; }

    [StringLength(300)]
    public string ResponseNote { get; set; } = "";

    /// <summary>Who acted last. Only the other person may answer (fix 9).</summary>
    [StringLength(128, MinimumLength = 1)]
    public required string LastActorUid { get; set; }
}
