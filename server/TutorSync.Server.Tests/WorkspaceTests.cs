using System.Text.Json.Nodes;
using Microsoft.EntityFrameworkCore;
using Npgsql;

namespace TutorSync.Server.Tests;

/// <summary>
/// Checks for workspaces: creating them, who sees what, and who may change them. The comments
/// that start with "Today" name the test in firestore.test.js that a check takes over.
/// </summary>
[Collection(ServerChecks.Name)]
public class WorkspaceTests(TestServer server)
{
    private static readonly string[] ForEveryone =
    [
        "id", "title", "mode", "status", "startDate", "teacherName", "studentName", "supervisorName",
        "studentJoined", "supervisorJoined", "updatedAt", "mySeats"
    ];

    // ---------- Creating ----------

    // Today: "Teacher can create, list with memberUids filter, and update assignment" (creating)
    [DatabaseFact(DisplayName = "Whoever creates a workspace becomes its teacher, whatever the app claims")]
    public async Task CreatingAWorkspace()
    {
        TestPerson teacher = server.SignIn("الأستاذ خالد"), other = server.SignIn("Omar");
        var created = await teacher.Ask("POST", "/api/workspaces", new
        {
            title = "  فيزياء · Physics ", mode = "teacher_student", studentName = " سارة ",
            // An app could be changed to send these as well. They do not count.
            id = Guid.NewGuid(), teacherUid = other.Uid, teacherName = "Omar", studentUid = other.Uid, supervisorUid = other.Uid,
            createdAt = "2001-01-01T00:00:00Z", updatedAt = "2100-01-01T00:00:00Z", reportStatus = "submitted"
        });

        Assert.Equal("فيزياء · Physics", (string?)created["title"]);
        Assert.Equal(("الأستاذ خالد", "سارة", ""), ((string?)created["teacherName"], (string?)created["studentName"], (string?)created["supervisorName"]));
        Assert.Equal(("teacher_student", "active"), ((string?)created["mode"], (string?)created["status"]));
        Assert.Equal(["teacher"], created.MySeats());
        Assert.Equal((false, false), ((bool?)created["studentJoined"], (bool?)created["supervisorJoined"]));
        Assert.Equal("""{"lateThresholdCount":3,"lateThresholdWeeks":2,"noShowThresholdCount":2,"noShowThresholdWeeks":4,"agingWeeks":7,"timeZone":"Asia/Riyadh"}""", created["settings"]!.ToJsonString());
        Assert.Equal("""{"status":"not_started","text":""}""", created["report"]!.ToJsonString());
        Assert.InRange((DateTimeOffset)created["updatedAt"]!, DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddMinutes(1));

        Assert.Equal([teacher.Uid], await server.Database.Ask<string>("SELECT teacher_uid FROM workspaces WHERE id = $1", created.Id()));
        Assert.Empty((await other.Ask("GET", "/api/workspaces")).AsArray());
        Assert.Equal(404, (await other.Send("GET", created.Address())).Status);
    }

    [DatabaseFact(DisplayName = "Each kind of workspace starts with the right seats and codes")]
    public async Task SeatsAndCodesPerMode()
    {
        var teacher = server.SignIn("Khaled");
        foreach (var (mode, seats, codes) in new (string, string[], string[])[]
        {
            ("teacher_student", ["teacher"], ["student", "supervisor"]),
            ("parent", ["teacher"], ["student"]), // A family has no supervisor.
            ("solo", ["teacher", "student"], []),
        })
        {
            var created = await teacher.Create(mode);
            Assert.Equal(seats, created.MySeats());
            Assert.Equal(codes, created.CodeRoles());
            Assert.Equal(codes.Length, (await server.Database.Ask<string>("SELECT code FROM invites WHERE workspace_id = $1", created.Id())).Count);
        }
    }

    [DatabaseFact(DisplayName = "Names come from Google, and someone without a name can still take part")]
    public async Task Names()
    {
        TestPerson nameless = server.SignIn(null), alsoNameless = server.SignIn("  "), longName = server.SignIn(new string('a', 79) + "😀 and more");
        var workspace = await nameless.Create();
        Assert.Equal("Tutor", (string?)workspace["teacherName"]);
        Assert.Equal("Participant", (string?)(await alsoNameless.Join(workspace.Code("student")))["studentName"]);
        Assert.Equal(new string('a', 79), (string?)(await longName.Join(workspace.Code("supervisor")))["supervisorName"]); // Not half an emoji.
    }

    [DatabaseFact(DisplayName = "A workspace starts on today's date where the teacher is, and a time zone must be a real one")]
    public async Task TimeZones()
    {
        var teacher = server.SignIn("Khaled");
        // It is never the same date in these two places. A server that used its own date would fail here.
        foreach (var zone in new[] { "Pacific/Kiritimati", "Pacific/Pago_Pago" })
        {
            var today = Today(zone);
            var created = await teacher.Ask("POST", "/api/workspaces", new { title = "Physics", mode = "solo", timeZone = zone });
            Assert.Contains((string?)created["startDate"], new[] { today, Today(zone) }); // In case midnight passes just now.
            Assert.Equal(zone, (string?)created["settings"]!["timeZone"]);
        }
        foreach (var zone in new[] { "", " ", "Riyadh", "Mars/Olympus", "Asia/Riyadh ", "../../etc/passwd", "/etc/localtime", "/dev/zero", new string('A', 65), null })
        {
            Assert.Equal(400, (await teacher.Send("POST", "/api/workspaces", new { title = "Physics", mode = "solo", timeZone = zone })).Status);
        }

        static string Today(string zone) => TimeZoneInfo.ConvertTimeBySystemTimeZoneId(DateTimeOffset.UtcNow, zone).ToString("yyyy-MM-dd");
    }

    // ---------- Who sees what ----------

    // Today: "Teacher can create, list with memberUids filter, and update assignment; unfiltered list fails" (the lists)
    [DatabaseFact(DisplayName = "Everyone sees only the workspaces where they hold a seat, the last changed first")]
    public async Task OnlyYourOwnWorkspaces()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), outsider = server.SignIn("Omar");
        var first = await teacher.Create(title: "First");
        var second = await teacher.Create(title: "Second");
        await outsider.Create(title: "Someone else's");
        Assert.Equal(["Second", "First"], await Titles(teacher));

        await student.Join(first.Code("student"));
        Assert.Equal(["First", "Second"], await Titles(teacher)); // Joining was the last change.
        Assert.Equal(["First"], await Titles(student));
        Assert.Equal(["Someone else's"], await Titles(outsider));
        Assert.Empty(await Titles(server.SignIn("New")));

        static async Task<string[]> Titles(TestPerson person) =>
            [.. (await person.Ask("GET", "/api/workspaces")).AsArray().Select(w => (string)w!["title"]!)];
    }

    [DatabaseFact(DisplayName = "Codes and settings are sent only to the teacher, and the report never to the student")]
    public async Task EveryoneGetsTheirOwnShare()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara"), supervisor = server.SignIn("Huda");
        var workspace = await teacher.Create();
        await teacher.Ask("PATCH", workspace.Address(), new { report = new { status = "draft", text = "The report text" } });
        var (forStudent, forSupervisor) = (workspace.Code("student"), workspace.Code("supervisor"));

        // The student joins first, so the supervisor's code still exists while the student looks.
        var joined = await student.Join(forStudent);
        foreach (var seen in new[] { joined, await student.Ask("GET", workspace.Address()), await FromList(student) })
        {
            Assert.Equal(ForEveryone, Fields(seen));
            Assert.Equal(["student"], seen.MySeats());
            Assert.DoesNotContain("SUP", seen.ToJsonString());
            Assert.DoesNotContain("The report text", seen.ToJsonString());
        }

        joined = await supervisor.Join(forSupervisor);
        await teacher.Ask("GET", workspace.Address());
        foreach (var seen in new[] { joined, await supervisor.Ask("GET", workspace.Address()), await FromList(supervisor) })
        {
            Assert.Equal([.. ForEveryone, "report"], Fields(seen));
            Assert.Equal(["supervisor"], seen.MySeats());
            Assert.Equal("""{"status":"draft","text":"The report text"}""", seen["report"]!.ToJsonString());
        }

        foreach (var seen in new[] { await teacher.Ask("GET", workspace.Address()), await FromList(teacher) })
        {
            Assert.Equal([.. ForEveryone, "settings", "codes", "report"], Fields(seen));
            Assert.Equal(["teacher"], seen.MySeats());
            Assert.Equal((true, true), ((bool?)seen["studentJoined"], (bool?)seen["supervisorJoined"]));
            Assert.Equal(("Khaled", "Sara", "Huda"), ((string?)seen["teacherName"], (string?)seen["studentName"], (string?)seen["supervisorName"]));
        }

        static string[] Fields(JsonNode workspace) => [.. workspace.AsObject().Select(field => field.Key)];
        async Task<JsonNode> FromList(TestPerson person) => (await person.Ask("GET", "/api/workspaces")).AsArray().Single()!;
    }

    // Today: "Outsider cannot read or write assignment or courses",
    // "Replacing a code: an outsider cannot change an assignment's code or delete its invite" and
    // "Creating invites: an outsider cannot create an invite for someone else's assignment"
    [DatabaseFact(DisplayName = "For someone without a seat, a workspace looks as if it does not exist")]
    public async Task OutsidersFindNothing()
    {
        var teacher = server.SignIn("Khaled");
        var workspace = await teacher.Create();
        var before = await Record(workspace.Id());
        var outsider = server.SignIn("Omar");

        foreach (var (request, _, body) in InsideAWorkspace)
        {
            var real = await Send(outsider, request, workspace.Id(), body);
            var madeUp = await Send(outsider, request, Guid.NewGuid(), body);
            Assert.True(real.Status == 404, $"{request} was answered with {real.Status}");
            Assert.Equal("You do not have access to this workspace.", real.Why);
            Assert.Equal(madeUp, real); // Not one letter tells them apart.
        }
        Assert.Equal(before, await Record(workspace.Id()));
        Assert.Equal(["student", "supervisor"], (await teacher.Ask("GET", workspace.Address())).CodeRoles());
    }

    // ---------- Who may do what ----------

    /// <summary>
    /// Every request inside a workspace, the seats that may send it, and an example of what goes
    /// with it. A new request must be added here, so that someone decides who it is for.
    /// </summary>
    private static readonly (string Request, string[] For, object? Body)[] InsideAWorkspace =
    [
        ("GET /api/workspaces/{id}", ["teacher", "student", "supervisor"], null),
        ("PATCH /api/workspaces/{id}", ["teacher"], new { report = new { status = "ready", text = "Changed" } }),
        ("PUT /api/workspaces/{id}/student-preview", ["teacher"], new { on = true }),
        ("POST /api/workspaces/{id}/codes", ["teacher"], new { role = "supervisor" }),
    ];

    /// <summary>The requests that need no seat yet: seeing your own list, creating and joining.</summary>
    private static readonly string[] OutsideAWorkspace = ["GET /api/workspaces", "POST /api/workspaces", "POST /api/workspaces/join"];

    [DatabaseFact(DisplayName = "Every request is on the list of who may do what")]
    public void EveryRequestIsOnTheList() =>
        Assert.Equal(InsideAWorkspace.Select(r => r.Request).Concat(OutsideAWorkspace).Order(), server.Requests.Order());

    [DatabaseFact(DisplayName = "The student and the supervisor cannot do what is only for the teacher")]
    public async Task OnlyTheRightSeat()
    {
        var full = await server.FullWorkspace();
        var id = Guid.Parse(full.Address.Split('/')[^1]);
        var before = await Record(id);
        foreach (var (request, meantFor, body) in InsideAWorkspace)
        {
            foreach (var (seat, person) in new[] { ("student", full.Student), ("supervisor", full.Supervisor) })
            {
                var answer = await Send(person, request, id, body);
                Assert.True(answer.Status == (meantFor.Contains(seat) ? 200 : 403), $"{request} by the {seat} was answered with {answer.Status} {answer.Text}");
                if (answer.Status == 403) Assert.Equal("Only the teacher can do this.", answer.Why);
            }
        }
        Assert.Equal(before, await Record(id));
    }

    // Today: "Teacher can create, list with memberUids filter, and update assignment" (updating)
    [DatabaseFact(DisplayName = "The teacher can change the settings and the report, together or one at a time")]
    public async Task ChangingAWorkspace()
    {
        var teacher = server.SignIn("Khaled");
        var workspace = await teacher.Create();
        var settings = new { lateThresholdCount = 20, lateThresholdWeeks = 16, noShowThresholdCount = 1, noShowThresholdWeeks = 1, agingWeeks = 16, timeZone = "Europe/London" };
        var report = new { status = "submitted", text = new string('ق', 10_000) };
        string Json(object part) => JsonNode.Parse(System.Text.Json.JsonSerializer.Serialize(part))!.ToJsonString();

        var changed = await teacher.Ask("PATCH", workspace.Address(), new { settings });
        Assert.Equal((Json(settings), workspace["report"]!.ToJsonString()), (changed["settings"]!.ToJsonString(), changed["report"]!.ToJsonString()));

        // The time is the server's own. An app cannot choose it.
        changed = await teacher.Ask("PATCH", workspace.Address(), new { report, updatedAt = "2100-01-01T00:00:00Z" });
        Assert.Equal((Json(settings), Json(report)), (changed["settings"]!.ToJsonString(), changed["report"]!.ToJsonString()));
        Assert.InRange((DateTimeOffset)changed["updatedAt"]!, (DateTimeOffset)workspace["updatedAt"]!, DateTimeOffset.UtcNow.AddMinutes(1));

        // Sending nothing changes nothing, and everything was really saved.
        await teacher.Ask("PATCH", workspace.Address(), new { });
        var saved = await teacher.Ask("GET", workspace.Address());
        Assert.Equal((Json(settings), Json(report)), (saved["settings"]!.ToJsonString(), saved["report"]!.ToJsonString()));

        changed = await teacher.Ask("PATCH", workspace.Address(), new { settings = workspace["settings"], report = workspace["report"] });
        Assert.Equal((workspace["settings"]!.ToJsonString(), workspace["report"]!.ToJsonString()), (changed["settings"]!.ToJsonString(), changed["report"]!.ToJsonString()));
    }

    [DatabaseFact(DisplayName = "A value outside its limits is refused, and nothing is saved")]
    public async Task WrongValues()
    {
        var teacher = server.SignIn("Khaled");
        var workspace = await teacher.Create();
        var before = await Record(workspace.Id());
        var accepted = new List<string>();

        foreach (var (field, wrong) in new (string, JsonNode?)[]
        {
            ("lateThresholdCount", 0), ("lateThresholdCount", 21), ("lateThresholdCount", -1), ("lateThresholdCount", 2.5), ("lateThresholdCount", null),
            ("lateThresholdWeeks", 0), ("lateThresholdWeeks", 17), ("noShowThresholdCount", 0), ("noShowThresholdCount", 21),
            ("noShowThresholdWeeks", 0), ("noShowThresholdWeeks", 17), ("agingWeeks", 0), ("agingWeeks", 17),
            ("timeZone", "Mars/Olympus"), ("timeZone", ""), ("timeZone", null)
        })
        {
            var settings = workspace["settings"]!.DeepClone();
            settings[field] = wrong;
            await Refused($"{field} = {wrong}", "PATCH", workspace.Address(), new JsonObject { ["settings"] = settings });
        }
        var incomplete = workspace["settings"]!.DeepClone().AsObject();
        incomplete.Remove("agingWeeks");
        await Refused("a setting is missing", "PATCH", workspace.Address(), new { settings = incomplete });

        await Refused("a report that is too long", "PATCH", workspace.Address(), new { report = new { status = "draft", text = new string('a', 10_001) } });
        await Refused("a report without text", "PATCH", workspace.Address(), new { report = new { status = "draft", text = (string?)null } });
        await Refused("an unknown status", "PATCH", workspace.Address(), new { report = new { status = "finished", text = "" } });
        await Refused("a number instead of a status", "PATCH", workspace.Address(), new { report = new { status = 2, text = "" } });
        await Refused("one good part, one wrong part", "PATCH", workspace.Address(), new { report = new { status = "draft", text = "Good" }, settings = incomplete });

        await Refused("no title", "POST", "/api/workspaces", new { title = "", mode = "solo" });
        await Refused("a title of spaces", "POST", "/api/workspaces", new { title = "   ", mode = "solo" });
        await Refused("a title that is too long", "POST", "/api/workspaces", new { title = new string('a', 121), mode = "solo" });
        await Refused("a student's name that is too long", "POST", "/api/workspaces", new { title = "Physics", mode = "solo", studentName = new string('a', 81) });
        await Refused("an unknown mode", "POST", "/api/workspaces", new { title = "Physics", mode = "school" });
        await Refused("no mode", "POST", "/api/workspaces", new { title = "Physics" });

        // A forgotten value is never guessed.
        await Refused("a preview without on or off", "PUT", workspace.Address() + "/student-preview", new { });
        await Refused("a new code without a seat", "POST", workspace.Address() + "/codes", new { });
        await Refused("nothing at all", "PATCH", workspace.Address(), null);

        Assert.Empty(accepted);
        Assert.Equal(before, await Record(workspace.Id()));
        Assert.Single((await teacher.Ask("GET", "/api/workspaces")).AsArray());
        await teacher.Ask("POST", "/api/workspaces", new { title = new string('a', 120), mode = "solo", studentName = new string('ق', 80) }); // Exactly at the limit is fine.

        async Task Refused(string what, string method, string address, object? body)
        {
            if ((await teacher.Send(method, address, body)).Status != 400) accepted.Add(what);
        }
    }

    // Today: "Workspace: the teacher cannot delete a workspace record from an app"
    [DatabaseFact(DisplayName = "No app can delete a workspace, not even the teacher's")]
    public async Task NobodyDeletesAWorkspace()
    {
        var full = await server.FullWorkspace();
        foreach (var person in new[] { full.Teacher, full.Student, full.Supervisor })
        {
            Assert.Equal(405, (await person.Send("DELETE", full.Address)).Status); // "There is no such request."
            await person.Ask("GET", full.Address);
        }
        Assert.DoesNotContain(server.Requests, request => request.StartsWith("DELETE"));
    }

    // ---------- Trying out the student's side ----------

    [DatabaseFact(DisplayName = "A teacher can try out the student's side, and leave the seat free again")]
    public async Task PreviewingAsTheStudent()
    {
        var teacher = server.SignIn("Khaled");
        var workspace = await teacher.Create();
        var preview = workspace.Address() + "/student-preview";

        var on = await teacher.Ask("PUT", preview, new { on = true });
        Assert.Equal(["teacher", "student"], on.MySeats());
        Assert.True((bool?)on["studentJoined"]);
        await teacher.Ask("PUT", preview, new { on = true }); // Twice is fine.

        var off = await teacher.Ask("PUT", preview, new { on = false });
        Assert.Equal(["teacher"], off.MySeats());
        Assert.False((bool?)off["studentJoined"]);

        // It can also start with the preview on.
        var created = await teacher.Ask("POST", "/api/workspaces", new { title = "Physics", mode = "parent", previewAsStudent = true });
        Assert.Equal(["teacher", "student"], created.MySeats());

        // In solo mode the teacher is the student, always.
        var solo = await teacher.Create("solo");
        Assert.Equal(409, (await teacher.Send("PUT", solo.Address() + "/student-preview", new { on = false })).Status);
        Assert.Equal(["teacher", "student"], (await teacher.Ask("GET", solo.Address())).MySeats());
    }

    [DatabaseFact(DisplayName = "The teacher cannot take the seat of a student who has joined, or push them out")]
    public async Task ThePreviewNeverReplacesAStudent()
    {
        var full = await server.FullWorkspace();
        foreach (var on in new[] { true, false })
        {
            var answer = await full.Teacher.Send("PUT", full.Address + "/student-preview", new { on });
            Assert.Equal((409, "A student has already joined this workspace."), (answer.Status, answer.Why));
        }
        Assert.Equal(["student"], (await full.Student.Ask("GET", full.Address)).MySeats());
        Assert.Equal(["teacher"], (await full.Teacher.Ask("GET", full.Address)).MySeats());
    }

    // ---------- Two people at the same moment ----------

    [DatabaseFact(DisplayName = "If two people change a workspace at the same moment, the second is asked to try again")]
    public async Task TwoChangesAtTheSameMoment()
    {
        TestPerson teacher = server.SignIn("Khaled"), student = server.SignIn("Sara");
        var workspace = await teacher.Create();
        var code = workspace.Code("student");

        // One change has started but is not finished yet. Meanwhile the student joins.
        await using var connection = new NpgsqlConnection(server.Database.Address);
        await connection.OpenAsync();
        await using var firstChange = await connection.BeginTransactionAsync();
        await using var command = new NpgsqlCommand("UPDATE workspaces SET title = 'Changed' WHERE id = $1", connection, firstChange);
        command.Parameters.Add(new NpgsqlParameter { Value = workspace.Id() });
        await command.ExecuteNonQueryAsync();
        var joining = student.TryToJoin(code);
        await server.Database.UntilWaiting(1);
        await firstChange.CommitAsync();

        var answer = await joining;
        Assert.Equal((409, "Someone else changed this at the same moment. Please try again."), (answer.Status, answer.Why));

        // The first change is kept, nothing of the second is saved, and the code still works.
        var after = await teacher.Ask("GET", workspace.Address());
        Assert.Equal(("Changed", false), ((string?)after["title"], (bool?)after["studentJoined"]));
        Assert.Equal(["student"], (await student.Join(code)).MySeats());
    }

    [DatabaseFact(DisplayName = "The database refuses a save that is based on an old copy of the workspace")]
    public async Task OldCopies()
    {
        var workspace = await server.SignIn("Khaled").Create();
        await using TutorSync.Server.Database.TutorSyncDatabase first = server.Database.Open(), second = server.Database.Open();
        var id = workspace.Id();
        var firstCopy = await first.Workspaces.SingleAsync(w => w.Id == id);
        var secondCopy = await second.Workspaces.SingleAsync(w => w.Id == id);

        firstCopy.StudentUid = "the-student";
        secondCopy.StudentUid = "someone-else";
        await first.SaveChangesAsync();
        await Assert.ThrowsAsync<DbUpdateConcurrencyException>(() => second.SaveChangesAsync());
        Assert.Equal(["the-student"], await server.Database.Ask<string>("SELECT student_uid FROM workspaces WHERE id = $1", id));
    }

    // ---------- Helpers ----------

    private static Task<Answer> Send(TestPerson person, string request, Guid id, object? body) =>
        person.Send(request.Split(' ')[0], request.Split(' ')[1].Replace("{id}", id.ToString()), body);

    /// <summary>The whole record as the database holds it, to see whether anything changed.</summary>
    private async Task<string> Record(Guid id) =>
        (await server.Database.Ask<string>("SELECT to_jsonb(w)::text FROM workspaces w WHERE id = $1", id)).Single();
}
