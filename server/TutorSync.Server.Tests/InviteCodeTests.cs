using System.Text.Json;
using System.Text.Json.Nodes;
using Npgsql;

namespace TutorSync.Server.Tests;

/// <summary>
/// Checks for invite codes and joining. The comments that start with "Today" name the tests in
/// firestore.test.js that a check takes over.
/// </summary>
[Collection(ServerChecks.Name)]
public class InviteCodeTests(TestServer server)
{
    private const string WrongCode = "This code is invalid or has expired. Ask the teacher for a new one.";

    // ---------- Joining ----------

    // Today: "Joining: student joins with a valid invite and it is used up",
    // "Joining: the exact way the apps join (arrayUnion and server time) is accepted" and
    // "Joining: naming an invite but not deleting it is refused"
    [DatabaseFact(DisplayName = "A student joins with a code, and the code works only once")]
    public async Task AStudentJoins()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("سارة"), late = server.SignIn("Omar");
        var workspace = await teacher.Ask("POST", "/api/workspaces", new { title = "Physics", mode = "teacher_student", studentName = "Typed by the teacher" });
        var code = workspace.Code("student");

        // Small letters and spaces around the code do not matter, as today.
        var joined = await student.Join($"  {code.ToLowerInvariant()} ");
        Assert.Equal((workspace.Id(), "سارة"), (joined.Id(), (string?)joined["studentName"]));
        Assert.Equal(["student"], joined.MySeats());
        Assert.Equal([student.Uid], await server.Database.Ask<string>("SELECT student_uid FROM workspaces WHERE id = $1", workspace.Id()));

        Assert.Equal(["supervisor"], (await teacher.Ask("GET", workspace.Address())).CodeRoles());
        Assert.Empty(await server.Database.Ask<string>("SELECT code FROM invites WHERE code = $1", code));
        await Refused(late, code, 404, WrongCode);
        await Refused(student, code, 404, WrongCode);
    }

    // Today: "Joining: supervisor joins with a valid supervisor invite"
    [DatabaseFact(DisplayName = "A supervisor joins with a supervisor's code")]
    public async Task ASupervisorJoins()
    {
        TestPerson teacher = server.SignIn("Khaled"), supervisor = server.SignIn("Huda");
        var workspace = await teacher.Create();
        var joined = await supervisor.Join(workspace.Code("supervisor"));
        Assert.Equal(["supervisor"], joined.MySeats());
        Assert.Equal((false, true, "Huda"), ((bool?)joined["studentJoined"], (bool?)joined["supervisorJoined"], (string?)joined["supervisorName"]));
        Assert.Equal(["student"], (await teacher.Ask("GET", workspace.Address())).CodeRoles());
    }

    // Today: "Joining: claiming a seat without any invite is refused"
    [DatabaseFact(DisplayName = "Without a valid code nobody gets a seat")]
    public async Task NoCodeNoSeat()
    {
        TestPerson teacher = server.SignIn("Khaled"), outsider = server.SignIn("Omar");
        var workspace = await teacher.Create();
        var code = workspace.Code("student");
        foreach (var wrong in new[]
        {
            "", " ", "STU", "STUAAAAAAAAAA", "SUP" + code[3..], code[..^1], code + "A", code[..^1] + (code[^1] == 'A' ? 'B' : 'A'),
            workspace.Id().ToString(), "%", "' OR 1=1 --"
        })
        {
            await Refused(outsider, wrong, 404, WrongCode);
        }
        Assert.Equal(400, (await outsider.TryToJoin(null)).Status);
        Assert.Equal(400, (await outsider.Send("POST", "/api/workspaces/join", new { workspaceId = workspace.Id(), role = "student" })).Status);
        Assert.Equal(404, (await outsider.Send("GET", workspace.Address())).Status);
    }

    // Today: "Joining: a supervisor invite cannot claim the student seat" and
    // "Joining: an invite for a different assignment is refused"
    [DatabaseFact(DisplayName = "A code opens only its own seat in its own workspace, whatever the app asks for")]
    public async Task ACodeOpensOneSeat()
    {
        TestPerson teacher = server.SignIn("Khaled"), person = server.SignIn("Huda");
        var workspace = await teacher.Create();
        var other = await teacher.Create();
        var joined = await person.Ask("POST", "/api/workspaces/join", new
        {
            code = workspace.Code("supervisor"), role = "student", seat = "student", workspaceId = other.Id(), assignmentId = other.Id()
        });
        Assert.Equal(workspace.Id(), joined.Id());
        Assert.Equal(["supervisor"], joined.MySeats());
        Assert.Equal(404, (await person.Send("GET", other.Address())).Status);
    }

    // Today: "Joining: the joiner cannot remove the teacher from the member list"
    [DatabaseFact(DisplayName = "Joining changes nothing but the empty seat")]
    public async Task JoiningChangesOneSeat()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), supervisor = server.SignIn("Huda");
        var workspace = await teacher.Create();
        var before = await Record(workspace.Id());
        await student.Ask("POST", "/api/workspaces/join", new { code = workspace.Code("student"), teacherUid = student.Uid, title = "Mine now", memberUids = new[] { student.Uid } });
        var between = await Record(workspace.Id());
        Assert.Equal(["student_name", "student_uid", "updated_at"], Changed(before, between));
        await supervisor.Join(workspace.Code("supervisor"));
        Assert.Equal(["supervisor_name", "supervisor_uid", "updated_at"], Changed(between, await Record(workspace.Id())));

        static string[] Changed(JsonObject before, JsonObject after) =>
            [.. before.Where(field => !JsonNode.DeepEquals(field.Value, after[field.Key])).Select(field => field.Key).Order()];
        async Task<JsonObject> Record(Guid id) =>
            JsonNode.Parse((await server.Database.Ask<string>("SELECT to_jsonb(w)::text FROM workspaces w WHERE id = $1", id)).Single())!.AsObject();
    }

    // Two seats for one person would show them what must stay hidden between those seats. For
    // example: the student sees behaviour notes, and the supervisor must never see them.
    [DatabaseFact(DisplayName = "Nobody can take a second seat with a code")]
    public async Task OneSeatPerPerson()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), supervisor = server.SignIn("Huda");
        var (first, second) = (await teacher.Create(), await teacher.Create());
        await student.Join(first.Code("student"));
        await supervisor.Join(second.Code("supervisor"));

        foreach (var (person, code) in new[]
        {
            (teacher, first.Code("supervisor")), (student, first.Code("supervisor")),
            (teacher, second.Code("student")), (supervisor, second.Code("student"))
        })
        {
            await Refused(person, code, 409, "You already have a seat in this workspace.");
        }

        // The codes are not used up: the right person can still join.
        await supervisor.Join(first.Code("supervisor"));
        await student.Join(second.Code("student"));
        Assert.Equal(["teacher"], (await teacher.Ask("GET", first.Address())).MySeats());
    }

    [DatabaseFact(DisplayName = "A code does not open a seat that someone holds")]
    public async Task ATakenSeatStaysTaken()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara");
        var workspace = await teacher.Create();
        await teacher.Ask("PUT", workspace.Address() + "/student-preview", new { on = true });
        await Refused(student, workspace.Code("student"), 409, "Could not join: this seat is already taken.");
        Assert.Equal(["teacher", "student"], (await teacher.Ask("GET", workspace.Address())).MySeats());

        // Once the teacher stops the preview, the same code works.
        await teacher.Ask("PUT", workspace.Address() + "/student-preview", new { on = false });
        Assert.Equal(["student"], (await student.Join(workspace.Code("student"))).MySeats());
    }

    [DatabaseFact(DisplayName = "If two people use the same code at the same moment, only one gets the seat")]
    public async Task TheSameCodeAtTheSameMoment()
    {
        TestPerson teacher = server.SignIn("Khaled"), first = server.SignIn("First"), second = server.SignIn("Second");
        var workspace = await teacher.Create();
        var code = workspace.Code("student");

        // Hold the code for a moment, so that both are really busy with it at the same time.
        await using var connection = new NpgsqlConnection(server.Database.Address);
        await connection.OpenAsync();
        await using var hold = await connection.BeginTransactionAsync();
        await using var command = new NpgsqlCommand("SELECT 1 FROM invites WHERE code = $1 FOR UPDATE", connection, hold);
        command.Parameters.Add(new NpgsqlParameter { Value = code });
        Assert.NotNull(await command.ExecuteScalarAsync());
        var joining = new[] { first.TryToJoin(code), second.TryToJoin(code) };
        await server.Database.UntilWaiting(2);
        await hold.RollbackAsync();

        var answers = await Task.WhenAll(joining);
        Assert.Equal([200, 409], answers.Select(answer => answer.Status).Order());
        var winner = answers[0].Status == 200 ? first : second;
        Assert.Equal([winner.Uid], await server.Database.Ask<string>("SELECT student_uid FROM workspaces WHERE id = $1", workspace.Id()));
        await Refused(winner == first ? second : first, code, 404, WrongCode);
    }

    // ---------- How long a code works ----------

    // Today: "Joining: an expired invite is refused", "Invites: an expired invite cannot be looked up",
    // "Creating invites: the exact way the apps create them (server time, 7-day expiry) is accepted",
    // "Creating invites: teacher can create a 7-day invite for their own assignment, not a 30-day one" and
    // "Creating invites: an invite with no expiry is refused"
    [DatabaseFact(DisplayName = "A code works for 7 days, and nobody can make one that works longer")]
    public async Task CodesRunOut()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), supervisor = server.SignIn("Huda");
        var workspace = await teacher.Create();
        AssertSevenDays(workspace, "student");
        AssertSevenDays(workspace, "supervisor");
        foreach (var expiresAt in new object?[] { DateTimeOffset.UtcNow.AddDays(30), null })
        {
            workspace = await teacher.Ask("POST", workspace.Address() + "/codes", new { role = "student", expiresAt, days = 30 });
            AssertSevenDays(workspace, "student");
        }

        // Almost 7 days later the code still works. Just after 7 days it does not.
        await Later(workspace.Code("student"), TimeSpan.FromDays(7) - TimeSpan.FromMinutes(1));
        await Later(workspace.Code("supervisor"), TimeSpan.FromDays(7) + TimeSpan.FromSeconds(1));
        await student.Join(workspace.Code("student"));
        await Refused(supervisor, workspace.Code("supervisor"), 404, WrongCode); // The same answer as for a wrong code.
        Assert.Equal(404, (await supervisor.Send("GET", workspace.Address())).Status);

        // The teacher makes a new one.
        workspace = await teacher.Ask("POST", workspace.Address() + "/codes", new { role = "supervisor" });
        AssertSevenDays(workspace, "supervisor");
        await supervisor.Join(workspace.Code("supervisor"));

        static void AssertSevenDays(JsonNode workspace, string role)
        {
            var code = workspace["codes"]!.AsArray().Single(code => (string?)code!["role"] == role)!;
            Assert.InRange((DateTimeOffset)code["expiresAt"]!, DateTimeOffset.UtcNow.AddDays(7).AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(7));
        }

        // Moves the code into the past, as if this much time had gone by.
        async Task Later(string code, TimeSpan time) => Assert.Single(await server.Database.Ask<string>(
            "UPDATE invites SET created_at = created_at - $1, expires_at = expires_at - $1 WHERE code = $2 RETURNING code", time, code));
    }

    // ---------- New codes ----------

    // Today: "Replacing a code: teacher creates a new invite, updates the assignment, then deletes the old invite"
    [DatabaseFact(DisplayName = "The teacher can replace a code: the new one works and the old one stops")]
    public async Task ReplacingACode()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), supervisor = server.SignIn("Huda");
        var before = await teacher.Create();
        await teacher.Create(title: "Another");
        var after = await teacher.Ask("POST", before.Address() + "/codes", new { role = "student" });

        Assert.NotEqual(before.Code("student"), after.Code("student"));
        Assert.Equal(before.Code("supervisor"), after.Code("supervisor")); // The other code stays.
        Assert.Equal(before.Id(), (await teacher.Ask("GET", "/api/workspaces")).AsArray()[0]!.Id()); // It counts as a change, as today.
        await Refused(student, before.Code("student"), 404, WrongCode);
        Assert.Equal(["student"], (await student.Join(after.Code("student"))).MySeats());
        Assert.Equal(["supervisor"], (await supervisor.Join(before.Code("supervisor"))).MySeats());
    }

    [DatabaseFact(DisplayName = "There is no code for a seat that is taken or that does not exist")]
    public async Task NoCodeForThisSeat()
    {
        var full = await server.FullWorkspace();
        TestPerson teacher = full.Teacher;
        foreach (var (address, role) in new[]
        {
            (full.Address, "student"), (full.Address, "supervisor"),
            ((await teacher.Create("parent")).Address(), "supervisor"),
            ((await teacher.Create("solo")).Address(), "student"), ((await teacher.Create("solo")).Address(), "supervisor")
        })
        {
            Assert.Equal(409, (await teacher.Send("POST", address + "/codes", new { role })).Status);
        }
        foreach (var role in new object?[] { "teacher", "", 0, null })
        {
            Assert.Equal(400, (await teacher.Send("POST", full.Address + "/codes", new { role })).Status);
        }
        Assert.Empty((await teacher.Ask("GET", full.Address)).CodeRoles());
    }

    // Today: "Invites: student can look up a valid invite by exact code, but cannot list invites"
    [DatabaseFact(DisplayName = "Nobody can look codes up: the server has no request for it")]
    public async Task NobodyLooksCodesUp()
    {
        var full = await server.FullWorkspace();
        var open = await full.Teacher.Create();
        foreach (var person in new[] { full.Teacher, full.Student, full.Supervisor })
        {
            Assert.Equal(405, (await person.Send("GET", open.Address() + "/codes")).Status); // "There is no such request."
            Assert.Equal(404, (await person.Send("GET", $"{open.Address()}/codes/{open.Code("student")}")).Status);
        }
        Assert.DoesNotContain(server.Requests, request => request.StartsWith("GET") && request.Contains("code"));
    }

    [DatabaseFact(DisplayName = "Every code is different, with 10 random letters and digits")]
    public async Task CodesAreRandom()
    {
        var teacher = server.SignIn("Khaled");
        var workspace = await teacher.Create();
        var codes = new List<string> { workspace.Code("student"), workspace.Code("supervisor") };
        for (var i = 0; i < 40; i++)
        {
            var role = i % 2 == 0 ? "student" : "supervisor";
            codes.Add((await teacher.Ask("POST", workspace.Address() + "/codes", new { role })).Code(role));
        }
        Assert.All(codes, code => Assert.Matches("^(STU|SUP)[A-HJ-NP-Z2-9]{10}$", code));
        Assert.Equal(codes.Count, codes.Select(code => code[3..]).Distinct().Count());
        // In every place, many different letters and digits turn up.
        Assert.All(Enumerable.Range(3, 10), place => Assert.True(codes.Select(code => code[place]).Distinct().Count() > 10));
    }

    private static async Task Refused(TestPerson person, string code, int status, string why)
    {
        var answer = await person.TryToJoin(code);
        Assert.Equal((status, why), (answer.Status, answer.Status is 404 or 409 ? answer.Why : answer.Text));
    }
}
