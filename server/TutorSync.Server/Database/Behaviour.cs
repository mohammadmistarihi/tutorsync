using System.ComponentModel.DataAnnotations;
using Microsoft.EntityFrameworkCore;
using TutorSync.Core;

namespace TutorSync.Server.Database;

public enum NoteType { Positive, Concern }

public enum NoteCategory
{
    // Positive
    CamePrepared, StrongEngagement, CompletedAssignedWork, GoodProgressDifficultTopic,

    // Concern
    PhoneUse, DifficultyMaintainingFocus, LeftEarly, Arrived15PlusLate, DeclinedUnder24h
}

/// <summary>A behaviour note. For the teacher and the student only, NEVER the supervisor.</summary>
public class SessionNote : WorkspaceRecord
{
    public required Guid SessionRecordId { get; init; }
    public required NoteType NoteType { get; set; }
    public required NoteCategory Category { get; set; }

    [StringLength(280)]
    public string Comment { get; set; } = "";
}

public enum StudentReason { Pending, Traffic, ClassRanOver, FamilyObligation, Illness, Forgot, Other }

/// <summary>For the teacher and the student only. The supervisor learns of one only through an escalation.</summary>
public class Incident : EditableRecord
{
    public required Guid SessionRecordId { get; init; }
    public required IncidentCategory Category { get; set; }

    /// <summary>Pending until the student answers.</summary>
    public StudentReason StudentReason { get; set; } = StudentReason.Pending;

    /// <summary>A voided incident is kept, but no longer counts.</summary>
    public bool Voided { get; set; }

    /// <summary>Before: occurredAtMs.</summary>
    public required DateTimeOffset OccurredAt { get; set; }
}

/// <summary>The teacher spoke to the student about a pattern. For the teacher and the supervisor, as today (item 28).</summary>
public class CheckIn : WorkspaceRecord
{
    [StringLength(400, MinimumLength = 1)]
    public required string Note { get; init; }

    /// <summary>Before: occurredAtMs.</summary>
    public required DateTimeOffset OccurredAt { get; init; }

    public List<CheckInIncident> RelatedIncidents { get; } = [];
}

[PrimaryKey(nameof(WorkspaceId), nameof(CheckInId), nameof(IncidentId))]
public class CheckInIncident
{
    public Guid WorkspaceId { get; init; }
    public Guid CheckInId { get; init; }
    public required Guid IncidentId { get; init; }
}

public enum EscalationStatus { Open, Acknowledged, Resolved }

/// <summary>A case the teacher raises with the supervisor. Never shown to the student.</summary>
public class Escalation : EditableRecord
{
    [StringLength(160, MinimumLength = 1)]
    public required string Title { get; set; }

    [StringLength(2000, MinimumLength = 1)]
    public required string Summary { get; set; }

    /// <summary>
    /// Incident details copied in as text: the only way incidents reach the supervisor. It is
    /// a copy, not a link, so an escalation never opens the incidents themselves.
    /// </summary>
    [Length(0, 50)]
    public List<string> EvidenceItems { get; set; } = [];

    [StringLength(400)]
    public string CheckInSummary { get; set; } = "";

    public EscalationStatus Status { get; set; } = EscalationStatus.Open;

    [StringLength(1000)]
    public string SupervisorResponse { get; set; } = "";
}
