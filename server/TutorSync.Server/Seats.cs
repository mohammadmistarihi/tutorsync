using System.Text.Json.Serialization;
using Microsoft.EntityFrameworkCore;
using TutorSync.Server.Database;

namespace TutorSync.Server;

/// <summary>The three seats of a workspace.</summary>
public enum Seat { Teacher, Student, Supervisor }

/// <summary>
/// The person who is asking, and the workspace where they hold a seat. Any request inside a
/// workspace can use it. One person can hold two seats: in solo mode the teacher is also the
/// student, and a teacher can try out the student's side while no student has joined.
/// </summary>
/// <param name="Uid">Their user ID.</param>
/// <param name="Workspace">The whole record. It never goes to an app as it is: a seat may not see all of it.</param>
public sealed record Member(string Uid, [property: JsonIgnore] Workspace Workspace)
{
    /// <summary>Hands a request the member that the seat check below has found.</summary>
    public static ValueTask<Member?> BindAsync(HttpContext request) => ValueTask.FromResult(request.Features.Get<Member>());
}

/// <summary>Written on a request by For(...): the seats that may send it.</summary>
public sealed record MeantFor(Seat[] Seats);

/// <summary>
/// The seat check. It runs before every request inside a workspace, and looks up in the database
/// which seat the person holds. What an app says about its own role does not count.
/// </summary>
public static class Seats
{
    /// <summary>The address of everything inside one workspace.</summary>
    public static RouteGroupBuilder MapWorkspace(this IEndpointRouteBuilder server) =>
        server.MapGroup("/api/workspaces/{workspaceId:guid}");

    /// <summary>Says which seats may send a request.</summary>
    public static RouteHandlerBuilder For(this RouteHandlerBuilder request, params Seat[] seats) =>
        request.WithMetadata(new MeantFor(seats));

    public static void UseSeatCheck(this WebApplication server) => server.Use(async (http, next) =>
    {
        if (http.GetRouteValue("workspaceId") is not string id)
        {
            await next(http); // This request is not about one workspace.
            return;
        }

        // A forgotten For(...) stops the request for everyone, so it cannot let the wrong person in.
        var meantFor = http.GetEndpoint()?.Metadata.GetMetadata<MeantFor>()?.Seats
            ?? throw new InvalidOperationException($"{http.GetEndpoint()?.DisplayName} does not say which seats it is for. Add For(...).");

        var uid = Person.From(http.User).Uid;
        var db = http.RequestServices.GetRequiredService<TutorSyncDatabase>();
        var workspace = Guid.TryParse(id, out var workspaceId)
            ? await db.Workspaces.WithSeatFor(uid).SingleOrDefaultAsync(w => w.Id == workspaceId)
            : null;

        if (workspace is null)
        {
            // The same answer whether the workspace exists or not, so nobody can find out.
            await Results.Problem("You do not have access to this workspace.", statusCode: StatusCodes.Status404NotFound).ExecuteAsync(http);
        }
        else if (!workspace.SeatsOf(uid).Intersect(meantFor).Any())
        {
            var who = string.Join(" or ", meantFor.Select(seat => $"the {seat.ToString().ToLowerInvariant()}"));
            await Results.Problem($"Only {who} can do this.", statusCode: StatusCodes.Status403Forbidden).ExecuteAsync(http);
        }
        else
        {
            http.Features.Set(new Member(uid, workspace));
            await next(http);
        }
    });

    /// <summary>Only the workspaces where this person holds a seat.</summary>
    public static IQueryable<Workspace> WithSeatFor(this IQueryable<Workspace> workspaces, string uid) =>
        workspaces.Where(w => w.TeacherUid == uid || w.StudentUid == uid || w.SupervisorUid == uid);

    /// <summary>The seats this person holds in a workspace. None for an outsider.</summary>
    public static Seat[] SeatsOf(this Workspace workspace, string uid)
    {
        var seats = new List<Seat>();
        if (workspace.TeacherUid == uid) seats.Add(Seat.Teacher);
        if (workspace.StudentUid == uid) seats.Add(Seat.Student);
        if (workspace.SupervisorUid == uid) seats.Add(Seat.Supervisor);
        return [.. seats];
    }
}
