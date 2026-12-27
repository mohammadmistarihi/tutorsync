using System.ComponentModel.DataAnnotations;
using System.Security.Cryptography;
using System.Text.Json.Serialization;
using Microsoft.EntityFrameworkCore;
using TutorSync.Server.Database;

namespace TutorSync.Server;

/// <summary>Creating, showing and changing workspaces, and joining one with an invite code.</summary>
public static class WorkspaceRequests
{
    public static void MapWorkspaceRequests(this IEndpointRouteBuilder server)
    {
        // For everyone who is signed in.
        server.MapGet("/api/workspaces", ShowMine);
        server.MapPost("/api/workspaces", Create);
        server.MapPost("/api/workspaces/join", Join);

        // Inside one workspace. For(...) says who may send each request.
        // Nothing deletes a workspace: that is done on purpose, by hand (fix 10).
        var workspace = server.MapWorkspace();
        workspace.MapGet("", ShowOne).For(Seat.Teacher, Seat.Student, Seat.Supervisor);
        workspace.MapPatch("", Change).For(Seat.Teacher);
        workspace.MapPut("student-preview", PreviewAsStudent).For(Seat.Teacher);
        workspace.MapPost("codes", MakeNewCode).For(Seat.Teacher);
    }

    // ---------- Showing ----------

    /// <summary>The workspaces where this person holds a seat, the one that changed last first.</summary>
    private static async Task<IResult> ShowMine(Person person, TutorSyncDatabase db)
    {
        var uid = person.Uid;
        var mine = await db.Workspaces.WithSeatFor(uid).OrderByDescending(w => w.UpdatedAt).ToArrayAsync();
        return Results.Ok(await View(db, uid, mine));
    }

    private static async Task<IResult> ShowOne(Member me, TutorSyncDatabase db) =>
        Results.Ok((await View(db, me.Uid, me.Workspace)).Single());

    /// <summary>These workspaces as this person may see them. Every answer about a workspace goes through here.</summary>
    private static async Task<WorkspaceView[]> View(TutorSyncDatabase db, string uid, params Workspace[] workspaces)
    {
        // A code works like a key to a seat, so only the teacher of the workspace gets it.
        var taught = workspaces.Where(w => w.TeacherUid == uid).Select(w => w.Id).ToArray();
        var codes = await db.Invites.Where(i => taught.Contains(i.WorkspaceId)).OrderBy(i => i.Role).ToListAsync();
        return [.. workspaces.Select(w => WorkspaceView.Of(w, w.SeatsOf(uid), codes.Where(i => i.WorkspaceId == w.Id)))];
    }

    // ---------- Creating and changing ----------

    /// <summary>Whoever creates a workspace becomes its teacher.</summary>
    private static async Task<IResult> Create(NewWorkspace form, Person person, TutorSyncDatabase db, TimeProvider clock)
    {
        var uid = person.Uid;
        var now = clock.GetUtcNow();
        var workspace = new Workspace
        {
            TeacherUid = uid,
            TeacherName = person.Name ?? "Tutor",
            StudentUid = form.Mode == WorkspaceMode.Solo || form.PreviewAsStudent ? uid : null,
            StudentName = form.StudentName.Trim(),
            Title = form.Title.Trim(),
            Mode = form.Mode,
            TimeZone = form.TimeZone,
            // Today's date where the teacher is, not in London (fix 5).
            StartDate = DateOnly.FromDateTime(TimeZoneInfo.ConvertTimeBySystemTimeZoneId(now, form.TimeZone).DateTime)
        };
        db.Add(workspace);
        db.AddRange(SeatsWithCode(form.Mode).Select(role => NewInvite(workspace, role, now)));
        await db.SaveChangesAsync();
        return Results.Created($"/api/workspaces/{workspace.Id}", (await View(db, uid, workspace)).Single());
    }

    private static async Task<IResult> Change(WorkspaceChanges form, Member me, TutorSyncDatabase db)
    {
        var workspace = me.Workspace;
        if (form.Settings is { } settings)
        {
            workspace.LateThresholdCount = settings.LateThresholdCount;
            workspace.LateThresholdWeeks = settings.LateThresholdWeeks;
            workspace.NoShowThresholdCount = settings.NoShowThresholdCount;
            workspace.NoShowThresholdWeeks = settings.NoShowThresholdWeeks;
            workspace.AgingWeeks = settings.AgingWeeks;
            workspace.TimeZone = settings.TimeZone;
        }
        if (form.Report is { } report)
        {
            workspace.ReportStatus = report.Status;
            workspace.DescriptiveReportText = report.Text;
        }
        await db.SaveChangesAsync();
        return await ShowOne(me, db);
    }

    /// <summary>Lets the teacher take the empty student's seat to try out the student's side, and leave it again.</summary>
    private static async Task<IResult> PreviewAsStudent(StudentPreview form, Member me, TutorSyncDatabase db)
    {
        var workspace = me.Workspace;
        if (workspace.Mode == WorkspaceMode.Solo) return Refuse("In solo mode you always hold the student's seat.");
        if (workspace.StudentUid is not null && workspace.StudentUid != me.Uid) return Refuse("A student has already joined this workspace.");

        workspace.StudentUid = form.On ? me.Uid : null;
        await db.SaveChangesAsync();
        return await ShowOne(me, db);
    }

    // ---------- Invite codes ----------

    /// <summary>The seats someone can join with a code: nobody joins in solo mode, and a family has no supervisor.</summary>
    private static InviteRole[] SeatsWithCode(WorkspaceMode mode) => mode switch
    {
        WorkspaceMode.TeacherStudent => [InviteRole.Student, InviteRole.Supervisor],
        WorkspaceMode.Parent => [InviteRole.Student],
        _ => []
    };

    private static string? WhoHolds(Workspace workspace, InviteRole role) =>
        role == InviteRole.Student ? workspace.StudentUid : workspace.SupervisorUid;

    private static Invite NewInvite(Workspace workspace, InviteRole role, DateTimeOffset now) => new()
    {
        WorkspaceId = workspace.Id,
        CreatedByUid = workspace.TeacherUid,
        Role = role,
        ExpiresAt = now.AddDays(7),
        // From the computer's secure source of chance, so nobody can work out the next code (fix 6).
        Code = (role == InviteRole.Student ? "STU" : "SUP") + RandomNumberGenerator.GetString("ABCDEFGHJKLMNPQRSTUVWXYZ23456789", 10)
    };

    /// <summary>Makes a new code for an empty seat. The old code stops working.</summary>
    private static async Task<IResult> MakeNewCode(NewCode form, Member me, TutorSyncDatabase db, TimeProvider clock)
    {
        var workspace = me.Workspace;
        if (!SeatsWithCode(workspace.Mode).Contains(form.Role)) return Refuse("Nobody can join this seat with a code.");
        if (WhoHolds(workspace, form.Role) is not null) return Refuse("This seat is already taken.");

        db.RemoveRange(await db.Invites.Where(i => i.WorkspaceId == workspace.Id && i.Role == form.Role).ToListAsync());
        db.Add(NewInvite(workspace, form.Role, clock.GetUtcNow()));
        // Counts as a change to the workspace, as today. It also stops this save if someone joins at the same moment.
        db.Entry(workspace).Property(w => w.UpdatedAt).IsModified = true;
        await db.SaveChangesAsync();
        return await ShowOne(me, db);
    }

    /// <summary>Takes the seat that a code is for. The code is used up in the same save.</summary>
    private static async Task<IResult> Join(JoinCode form, Person person, TutorSyncDatabase db, TimeProvider clock)
    {
        var uid = person.Uid;
        var code = form.Code.Trim().ToUpperInvariant();
        var now = clock.GetUtcNow();
        var invite = await db.Invites.SingleOrDefaultAsync(i => i.Code == code && i.ExpiresAt > now);
        if (invite is null)
        {
            // The same answer for a wrong code and an expired one, so nobody can find out which codes exist.
            return Results.Problem("This code is invalid or has expired. Ask the teacher for a new one.", statusCode: StatusCodes.Status404NotFound);
        }

        var workspace = await db.Workspaces.SingleAsync(w => w.Id == invite.WorkspaceId);
        // One person in two seats would see what must stay hidden between those seats.
        if (workspace.SeatsOf(uid).Length > 0) return Refuse("You already have a seat in this workspace.");
        if (WhoHolds(workspace, invite.Role) is not null) return Refuse("Could not join: this seat is already taken.");

        if (invite.Role == InviteRole.Student)
        {
            workspace.StudentUid = uid;
            workspace.StudentName = person.Name ?? "Participant";
        }
        else
        {
            workspace.SupervisorUid = uid;
            workspace.SupervisorName = person.Name ?? "Participant";
        }
        db.Remove(invite);
        await db.SaveChangesAsync();
        return Results.Ok((await View(db, uid, workspace)).Single());
    }

    private static IResult Refuse(string why) => Results.Problem(why, statusCode: StatusCodes.Status409Conflict);
}

// ---------- What the apps send ----------
// The server refuses a value outside the limits in [square brackets] before it does anything.

public sealed record NewWorkspace
{
    [Required, StringLength(120)]
    public required string Title { get; init; }

    public required WorkspaceMode Mode { get; init; }

    [StringLength(80)]
    public string StudentName { get; init; } = "";

    /// <summary>Where the teacher is. Browsers and phones know it, so nobody has to type it.</summary>
    [TimeZoneName]
    public string TimeZone { get; init; } = "Asia/Riyadh";

    /// <summary>The teacher takes the student's seat too, to try out the student's side.</summary>
    public bool PreviewAsStudent { get; init; }
}

/// <summary>What the teacher can change later. A part that is not sent stays as it is.</summary>
public sealed record WorkspaceChanges
{
    public WorkspaceSettings? Settings { get; init; }
    public SemesterReport? Report { get; init; }
}

public sealed record StudentPreview(bool On);

public sealed record NewCode(InviteRole Role);

public sealed record JoinCode(string Code);

/// <summary>When to nudge the teacher about lateness and absences, and where the teacher is.</summary>
public sealed record WorkspaceSettings
{
    [Range(1, 20)]
    public required int LateThresholdCount { get; init; }

    [Range(1, 16)]
    public required int LateThresholdWeeks { get; init; }

    [Range(1, 20)]
    public required int NoShowThresholdCount { get; init; }

    [Range(1, 16)]
    public required int NoShowThresholdWeeks { get; init; }

    [Range(1, 16)]
    public required int AgingWeeks { get; init; }

    [TimeZoneName]
    public required string TimeZone { get; init; }
}

public sealed record SemesterReport
{
    public required ReportStatus Status { get; init; }

    [StringLength(10_000)]
    public required string Text { get; init; }
}

/// <summary>A real time zone by its worldwide name, such as Asia/Riyadh.</summary>
public sealed class TimeZoneNameAttribute() : ValidationAttribute("This is not a time zone.")
{
    public override bool IsValid(object? value) =>
        value is string { Length: >= 1 and <= 64 } name
        && name.All(c => char.IsAsciiLetterOrDigit(c) || c is '/' or '_' or '-' or '+') && name[0] != '/' // Nothing that could lead to another file.
        && TimeZoneInfo.TryFindSystemTimeZoneById(name, out _);
}

// ---------- What the server answers ----------

/// <summary>
/// A workspace as one person may see it. What their seat must not see is not sent at all, so
/// no app has to hide it.
/// </summary>
public sealed record WorkspaceView
{
    public required Guid Id { get; init; }
    public required string Title { get; init; }
    public required WorkspaceMode Mode { get; init; }
    public required WorkspaceStatus Status { get; init; }
    public required DateOnly StartDate { get; init; }
    public required string TeacherName { get; init; }
    public required string StudentName { get; init; }
    public required string SupervisorName { get; init; }
    public required bool StudentJoined { get; init; }
    public required bool SupervisorJoined { get; init; }
    public required DateTimeOffset UpdatedAt { get; init; }

    /// <summary>The seats of the person who is asking.</summary>
    public required Seat[] MySeats { get; init; }

    /// <summary>For the teacher only.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public WorkspaceSettings? Settings { get; init; }

    /// <summary>For the teacher only.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public InviteCode[]? Codes { get; init; }

    /// <summary>For the teacher and the supervisor.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public SemesterReport? Report { get; init; }

    public static WorkspaceView Of(Workspace workspace, Seat[] seats, IEnumerable<Invite> codes)
    {
        var teacher = seats.Contains(Seat.Teacher);
        var supervisor = seats.Contains(Seat.Supervisor);
        return new()
        {
            Id = workspace.Id,
            Title = workspace.Title,
            Mode = workspace.Mode,
            Status = workspace.Status,
            StartDate = workspace.StartDate,
            TeacherName = workspace.TeacherName,
            StudentName = workspace.StudentName,
            SupervisorName = workspace.SupervisorName,
            StudentJoined = workspace.StudentUid is not null,
            SupervisorJoined = workspace.SupervisorUid is not null,
            UpdatedAt = workspace.UpdatedAt,
            MySeats = seats,
            Settings = !teacher ? null : new()
            {
                LateThresholdCount = workspace.LateThresholdCount,
                LateThresholdWeeks = workspace.LateThresholdWeeks,
                NoShowThresholdCount = workspace.NoShowThresholdCount,
                NoShowThresholdWeeks = workspace.NoShowThresholdWeeks,
                AgingWeeks = workspace.AgingWeeks,
                TimeZone = workspace.TimeZone
            },
            Codes = !teacher ? null : [.. codes.Select(i => new InviteCode(i.Role, i.Code, i.ExpiresAt))],
            Report = !teacher && !supervisor ? null : new()
            {
                Status = workspace.ReportStatus,
                Text = workspace.DescriptiveReportText
            }
        };
    }
}

public sealed record InviteCode(InviteRole Role, string Code, DateTimeOffset ExpiresAt);
