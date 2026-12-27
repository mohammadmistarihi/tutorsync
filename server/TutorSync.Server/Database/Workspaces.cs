using System.ComponentModel.DataAnnotations;

namespace TutorSync.Server.Database;

// The tables of the new database. Each class below, and in the other files of this folder, is
// one table, and each { get; } line is one column. Lists of linked records, such as the topics
// of an assessment, are small tables of their own.
//
// They hold what docs/data-model.md describes, with the same names and the same limits. The
// limits in [square brackets] also become limits in the database itself (TableLimits.cs).
//
// Text that may be left out is stored as "", as today. A missing number, date, link or seat is
// stored as null, which is what the ? after a type allows.

// ---------- What every record has ----------

/// <summary>Anything stored inside a workspace. Who may see it follows from the workspace's seats.</summary>
public abstract class WorkspaceRecord
{
    public Guid Id { get; init; } = Guid.CreateVersion7();
    public required Guid WorkspaceId { get; init; }

    /// <summary>The user ID of the person who wrote it.</summary>
    [StringLength(128, MinimumLength = 1)]
    public required string CreatedByUid { get; init; }

    /// <summary>The server's own time. Nobody can choose or change it (fix 21).</summary>
    public DateTimeOffset CreatedAt { get; private set; }
}

/// <summary>A record that shows when it last changed.</summary>
public abstract class EditableRecord : WorkspaceRecord
{
    /// <summary>The server's own time at the last change.</summary>
    public DateTimeOffset UpdatedAt { get; private set; }
}

// ---------- Workspaces ----------

public enum WorkspaceMode { TeacherStudent, Solo, Parent }

public enum WorkspaceStatus { Active, Paused, Archived }

public enum ReportStatus { NotStarted, Draft, Ready, Submitted }

/// <summary>One teacher, one student and an optional supervisor (before: tutoring_assignments).</summary>
public class Workspace
{
    public Guid Id { get; init; } = Guid.CreateVersion7();

    /// <summary>In solo mode this is the student working alone, who holds the student's seat too.</summary>
    [StringLength(128, MinimumLength = 1)]
    public required string TeacherUid { get; init; }

    /// <summary>Null while the seat is empty.</summary>
    [StringLength(128, MinimumLength = 1)]
    public string? StudentUid { get; set; }

    /// <summary>
    /// Null while the seat is empty. Never the teacher or the student of the same workspace,
    /// or one person would see what must stay hidden between those seats.
    /// </summary>
    [StringLength(128, MinimumLength = 1)]
    public string? SupervisorUid { get; set; }

    [StringLength(120, MinimumLength = 1)]
    public required string Title { get; set; }

    [StringLength(80)]
    public string TeacherName { get; set; } = "";

    [StringLength(80)]
    public string StudentName { get; set; } = "";

    [StringLength(80)]
    public string SupervisorName { get; set; } = "";

    public required WorkspaceMode Mode { get; set; }
    public WorkspaceStatus Status { get; set; } = WorkspaceStatus.Active;
    public required DateOnly StartDate { get; set; }

    /// <summary>
    /// Decides when a day starts in the calculations. New: the apps use the clock of the
    /// teacher's own device, but a server's clock is usually 3 hours behind Riyadh.
    /// </summary>
    [StringLength(64, MinimumLength = 1)]
    public string TimeZone { get; set; } = "Asia/Riyadh";

    // When to nudge the teacher: 3 late starts in 2 weeks, or 2 absences in 4 weeks.
    // Incidents older than 7 weeks stop counting.

    [Range(1, 20)]
    public int LateThresholdCount { get; set; } = 3;

    [Range(1, 16)]
    public int LateThresholdWeeks { get; set; } = 2;

    [Range(1, 20)]
    public int NoShowThresholdCount { get; set; } = 2;

    [Range(1, 16)]
    public int NoShowThresholdWeeks { get; set; } = 4;

    [Range(1, 16)]
    public int AgingWeeks { get; set; } = 7;

    public ReportStatus ReportStatus { get; set; } = ReportStatus.NotStarted;

    /// <summary>The semester report. The supervisor reads it, so a draft never mentions behaviour notes (fix 23).</summary>
    [StringLength(10_000)]
    public string DescriptiveReportText { get; set; } = "";

    public DateTimeOffset CreatedAt { get; private set; }
    public DateTimeOffset UpdatedAt { get; private set; }

    /// <summary>
    /// PostgreSQL changes this by itself with every save. If two people change the same workspace
    /// at the same moment, the second save is refused, so it cannot undo the first.
    /// </summary>
    [Timestamp]
    public uint Version { get; private set; }
}

// ---------- Invite codes ----------

public enum InviteRole { Student, Supervisor }

/// <summary>
/// A code that lets someone take the student's or the supervisor's seat, once (before:
/// assignment_invites). It is deleted when it is used or replaced.
/// </summary>
public class Invite
{
    /// <summary>STU or SUP, and 10 random characters without I, O, 0 and 1, which are easy to mix up.</summary>
    [RegularExpression("^(STU|SUP)[A-HJ-NP-Z2-9]{10}$")]
    public required string Code { get; init; }

    public required Guid WorkspaceId { get; init; }
    public required InviteRole Role { get; init; }

    /// <summary>At most 7 days after it was made.</summary>
    public required DateTimeOffset ExpiresAt { get; init; }

    [StringLength(128, MinimumLength = 1)]
    public required string CreatedByUid { get; init; }

    public DateTimeOffset CreatedAt { get; private set; }
}
