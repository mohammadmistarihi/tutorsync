using System.Collections;
using System.Text.Json;
using Microsoft.EntityFrameworkCore;
using Npgsql;
using TutorSync.Server.Database;
using static TutorSync.Server.Tests.ExampleWorkspace;

namespace TutorSync.Server.Tests;

/// <summary>Checks for the tables: what they keep, how they are linked, what deleting does, and the times.</summary>
[Collection(DatabaseChecks.Name)]
public class TableTests(TestDatabase database)
{
    // ---------- Keeping records ----------

    [DatabaseFact(DisplayName = "Every kind of record comes back exactly as it was saved, Arabic included")]
    public async Task RecordsComeBackUnchanged()
    {
        var example = await new ExampleWorkspace().SaveIn(database);
        await using var db = database.Open();
        foreach (var saved in example.Records)
        {
            var key = saved is Invite invite ? (object)invite.Code : db.Entry(saved).Property("Id").CurrentValue!;
            var loaded = await db.FindAsync(saved.GetType(), key);
            Assert.NotNull(loaded);
            Assert.NotSame(saved, loaded);
            Assert.Equal(Describe(saved), Describe(loaded));
            Assert.DoesNotContain(": null", Describe(saved)); // The example must fill in every field.
        }
    }

    [DatabaseFact(DisplayName = "The example has a record of every kind, so no table is left out of these checks")]
    public async Task TheExampleIsComplete()
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        Assert.All(await RecordsPerTable(workspace), table => Assert.True(table.Count > 0, $"{table.Name} is empty"));
    }

    [DatabaseFact(DisplayName = "Only a grade, a target, an answer, a link or a seat that does not exist yet may be empty")]
    public async Task OnlyTheseMayBeEmpty()
    {
        string[] expected =
        [
            "assessments.score", "courses.target_grade",
            "materials.plan_id", "materials.planned_session_id", "materials.topic_id",
            "reschedule_requests.counter_date", "reschedule_requests.counter_time", "reschedule_requests.planned_session_id",
            "session_records.actual_end", "session_records.planned_session_id",
            "weekly_plans.published_at", "workspaces.student_uid", "workspaces.supervisor_uid"
        ];
        var inDatabase = await database.Ask<string>(
            "SELECT table_name || '.' || column_name FROM information_schema.columns WHERE table_schema = 'public' AND is_nullable = 'YES'");
        Assert.Equal(expected.Order(StringComparer.Ordinal), inDatabase.Order(StringComparer.Ordinal));
    }

    [DatabaseFact(DisplayName = "A new workspace starts with today's settings, and with Riyadh time")]
    public async Task NewWorkspacesHaveTodaysSettings()
    {
        var created = new Workspace { TeacherUid = Teacher, Title = "Maths", Mode = WorkspaceMode.TeacherStudent, StartDate = Sunday };
        await Save(created);
        await using var db = database.Open();
        var w = await db.Workspaces.SingleAsync(w => w.Id == created.Id);

        Assert.Equal((3, 2), (w.LateThresholdCount, w.LateThresholdWeeks));
        Assert.Equal((2, 4), (w.NoShowThresholdCount, w.NoShowThresholdWeeks));
        Assert.Equal(7, w.AgingWeeks);
        Assert.Equal((WorkspaceStatus.Active, ReportStatus.NotStarted), (w.Status, w.ReportStatus));
        Assert.Equal((null, null), (w.StudentUid, w.SupervisorUid));
        Assert.Equal(TimeSpan.FromHours(3), TimeZoneInfo.FindSystemTimeZoneById(w.TimeZone).GetUtcOffset(Saved));
    }

    // ---------- Seats and invite codes ----------

    [DatabaseFact(DisplayName = "The supervisor cannot also be the teacher or the student of the same workspace")]
    public async Task TheSupervisorIsSomeoneElse()
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        foreach (var person in new[] { Teacher, Student })
        {
            var refusal = await database.Attempt("UPDATE workspaces SET supervisor_uid = $1 WHERE id = $2", person, workspace);
            Assert.Equal("ck_workspaces_supervisor_is_someone_else", refusal?.ConstraintName);
        }
        // Also while the student's seat is still empty.
        var early = await database.Attempt("UPDATE workspaces SET student_uid = NULL, supervisor_uid = $1 WHERE id = $2", Teacher, workspace);
        Assert.Equal("ck_workspaces_supervisor_is_someone_else", early?.ConstraintName);
    }

    [DatabaseFact(DisplayName = "One person may hold both the teacher's and the student's seat, as in solo mode")]
    public async Task SoloModeWorks()
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        Assert.Null(await database.Attempt("UPDATE workspaces SET student_uid = $1 WHERE id = $2", Teacher, workspace));
    }

    [DatabaseFact(DisplayName = "An invite code has 10 random characters and opens only the seat it is for")]
    public async Task InviteCodesAreLongEnough()
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        const string change = "UPDATE invites SET code = $1, role = $2 WHERE workspace_id = $3";

        Assert.Null(await database.Attempt(change, NewCode("STU"), "student", workspace));
        Assert.Null(await database.Attempt(change, NewCode("SUP"), "supervisor", workspace));
        foreach (var code in new[] { "STUABCDE", "STUABCDEFGHJ", "STUABCDEFGHJKL", "STUabcdefghjk", "STUABCDEFGHJ0", "" })
        {
            Assert.Equal("ck_invites_code", (await database.Attempt(change, code, "student", workspace))?.ConstraintName);
        }
        Assert.Equal("ck_invites_code_matches_role", (await database.Attempt(change, NewCode("SUP"), "student", workspace))?.ConstraintName);
        Assert.Equal("ck_invites_code_matches_role", (await database.Attempt(change, NewCode("STU"), "supervisor", workspace))?.ConstraintName);
        Assert.Equal("ck_invites_role", (await database.Attempt(change, NewCode("SUP"), "teacher", workspace))?.ConstraintName);
        Assert.Equal("ck_invites_created_by_uid", (await database.Attempt("UPDATE invites SET created_by_uid = '' WHERE workspace_id = $1", workspace))?.ConstraintName);
    }

    [DatabaseFact(DisplayName = "An invite code lasts 7 days at most, and each seat has one code at a time")]
    public async Task InviteCodesExpire()
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        const string change = "UPDATE invites SET expires_at = $1 WHERE workspace_id = $2";
        var made = Saved.ToUniversalTime();

        Assert.Null(await database.Attempt(change, made.AddDays(7), workspace));
        Assert.Equal("ck_invites_lasts_7_days", (await database.Attempt(change, made.AddDays(7).AddSeconds(1), workspace))?.ConstraintName);
        Assert.Equal("ck_invites_lasts_7_days", (await database.Attempt(change, made, workspace))?.ConstraintName);

        const string another = "INSERT INTO invites (code, workspace_id, role, expires_at, created_by_uid, created_at) VALUES ($1, $2, $3, $4, 'teacher-uid', $5)";
        Assert.Null(await database.Attempt(another, NewCode("SUP"), workspace, "supervisor", made.AddDays(7), made));
        Assert.Equal(PostgresErrorCodes.UniqueViolation, (await database.Attempt(another, NewCode("STU"), workspace, "student", made.AddDays(7), made))?.SqlState);
    }

    // ---------- Links ----------

    [DatabaseFact(DisplayName = "No record can point at anything in another workspace")]
    public async Task LinksStayInsideTheWorkspace()
    {
        var mine = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        var other = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        await using var db = database.Open();
        var links = db.Model.GetEntityTypes().SelectMany(table => table.GetForeignKeys())
            .Where(link => link.PrincipalEntityType.ClrType != typeof(Workspace)).ToList();
        Assert.NotEmpty(links);

        var problems = new List<string>();
        foreach (var link in links)
        {
            var table = link.DeclaringEntityType.GetTableName();
            var column = link.Properties.Single(p => p.Name != nameof(WorkspaceRecord.WorkspaceId)).GetColumnName();
            var target = link.PrincipalEntityType.GetTableName();
            var change = $"""
                UPDATE {table} SET {column} = (SELECT id FROM {target} WHERE workspace_id = $1 LIMIT 1)
                WHERE ctid = (SELECT ctid FROM {table} WHERE workspace_id = $2 LIMIT 1)
                """;
            if ((await database.Attempt(change, other, mine))?.SqlState != PostgresErrorCodes.ForeignKeyViolation)
            {
                problems.Add($"{table}.{column} can point into another workspace");
            }
            if ((await database.Attempt(change, mine, mine))?.SqlState == PostgresErrorCodes.ForeignKeyViolation)
            {
                problems.Add($"{table}.{column} cannot point at its own workspace");
            }
        }
        Assert.True(problems.Count == 0, string.Join("\n", problems));
    }

    // ---------- Deleting ----------

    [DatabaseFact(DisplayName = "Deleting a course takes its topics, assessments and links along, and nothing else")]
    public async Task DeletingACourse()
    {
        var w = new Workspace { TeacherUid = Teacher, Title = "Two courses", Mode = WorkspaceMode.TeacherStudent, StartDate = Sunday };
        var (course, topic, assessment, link) = CourseWithEverything(w, "A");
        var (otherCourse, otherTopic, otherAssessment, otherLink) = CourseWithEverything(w, "B");
        var plan = new WeeklyPlan { WorkspaceId = w.Id, CreatedByUid = Teacher, WeekStart = Sunday, Title = "Week 1" };
        var planned = new PlannedSession
        {
            WorkspaceId = w.Id, CreatedByUid = Teacher, PlanId = plan.Id, Date = Sunday, StartTime = new(17, 0), DurationMinutes = 60,
            SessionType = SessionType.Regular, AlarmEnabled = true, AlarmLeadMinutes = 30, Courses = { new() { CourseId = otherCourse.Id } }
        };
        // The other course's assessment and session also list a topic of the deleted course.
        otherAssessment.CoveredTopics.Add(new() { TopicId = topic.Id });
        planned.Topics.Add(new() { TopicId = otherTopic.Id });
        planned.Topics.Add(new() { TopicId = topic.Id });
        await Save(w, course, topic, assessment, link, otherCourse, otherTopic, otherAssessment, otherLink, plan, planned);

        await using var db = database.Open();
        Assert.Equal(1, await db.Courses.Where(c => c.Id == course.Id).ExecuteDeleteAsync());

        Assert.Equal([otherCourse.Id], await db.Courses.Where(c => c.WorkspaceId == w.Id).Select(c => c.Id).ToListAsync());
        Assert.Equal([otherTopic.Id], await db.Topics.Where(t => t.WorkspaceId == w.Id).Select(t => t.Id).ToListAsync());
        Assert.Equal([otherLink.Id], await db.Materials.Where(m => m.WorkspaceId == w.Id).Select(m => m.Id).ToListAsync());
        var kept = await db.Assessments.SingleAsync(a => a.WorkspaceId == w.Id);
        Assert.Equal(otherAssessment.Id, kept.Id);
        Assert.Equal([otherTopic.Id], kept.CoveredTopics.Select(t => t.TopicId));
        Assert.Equal([otherTopic.Id], (await db.PlannedSessions.SingleAsync(s => s.WorkspaceId == w.Id)).Topics.Select(t => t.TopicId));
    }

    [DatabaseFact(DisplayName = "Deleting a topic takes it off assessments and planned sessions, which stay")]
    public async Task DeletingATopic()
    {
        var e = new ExampleWorkspace();
        await Save(e.Workspace, e.Course, e.Topic, e.SecondTopic, e.Assessment, e.Plan, e.Planned);

        await using var db = database.Open();
        Assert.Equal(1, await db.Topics.Where(t => t.Id == e.Topic.Id).ExecuteDeleteAsync());

        Assert.Equal([e.SecondTopic.Id], (await db.Assessments.SingleAsync(a => a.Id == e.Assessment.Id)).CoveredTopics.Select(t => t.TopicId));
        Assert.Empty((await db.PlannedSessions.SingleAsync(s => s.Id == e.Planned.Id)).Topics);
    }

    [DatabaseFact(DisplayName = "A course with planned sessions, session records, ratings or study logs cannot be deleted")]
    public async Task CoursesInUseStay()
    {
        var e = await new ExampleWorkspace().SaveIn(database);
        Assert.Equal(
            ["comprehension_entries", "planned_session_courses", "session_record_courses", "session_record_topics", "study_logs"],
            await database.WhatStopsDeleting("courses", e.Course.Id));
    }

    [DatabaseFact(DisplayName = "A topic with session records or ratings cannot be deleted")]
    public async Task TopicsInUseStay()
    {
        var e = await new ExampleWorkspace().SaveIn(database);
        // Material links also stop it here: the server takes the topic off them first.
        Assert.Equal(["comprehension_entries", "materials", "session_record_topics"], await database.WhatStopsDeleting("topics", e.Topic.Id));
    }

    [DatabaseFact(DisplayName = "A plan with sessions, and a planned session that took place, cannot be deleted")]
    public async Task PlansInUseStay()
    {
        var e = await new ExampleWorkspace().SaveIn(database);
        // The server takes links and answered requests off first: they stay, without the plan or session.
        Assert.Equal(["materials", "planned_sessions"], await database.WhatStopsDeleting("weekly_plans", e.Plan.Id));
        Assert.Equal(["materials", "reschedule_requests", "session_records"], await database.WhatStopsDeleting("planned_sessions", e.Planned.Id));
    }

    [DatabaseFact(DisplayName = "A session record with ratings, feedback, notes or incidents cannot be deleted")]
    public async Task SessionHistoryStays()
    {
        var e = await new ExampleWorkspace().SaveIn(database);
        Assert.Equal(["comprehension_entries", "incidents", "session_notes", "teaching_feedback"], await database.WhatStopsDeleting("session_records", e.Session.Id));
        Assert.Equal(["check_in_incidents"], await database.WhatStopsDeleting("incidents", e.Incident.Id));
    }

    [DatabaseFact(DisplayName = "Deleting a workspace removes everything in it, and nothing from another workspace")]
    public async Task DeletingAWorkspace()
    {
        var deleted = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        var kept = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        var keptBefore = await RecordsPerTable(kept);

        await using var db = database.Open();
        Assert.Equal(1, await db.Workspaces.Where(w => w.Id == deleted).ExecuteDeleteAsync());

        Assert.All(await RecordsPerTable(deleted), table => Assert.True(table.Count == 0, $"{table.Name} still has {table.Count}"));
        Assert.Equal(keptBefore, await RecordsPerTable(kept));
    }

    // ---------- Times ----------

    [DatabaseFact(DisplayName = "The server sets the time a record was made: a backdated one is ignored")]
    public async Task TheServerSetsTheCreationTime()
    {
        var e = new ExampleWorkspace();
        await Save(e.Workspace);

        await using var db = database.Open(Saved);
        db.Add(e.Course);
        db.Entry(e.Course).Property(c => c.CreatedAt).CurrentValue = Saved.AddMonths(-1);
        await db.SaveChangesAsync();
        Assert.Equal([Saved], await database.Ask<DateTimeOffset>("SELECT created_at FROM courses WHERE id = $1", e.Course.Id));
    }

    [DatabaseFact(DisplayName = "Who made a record, when, and in which workspace can never change")]
    public async Task TheOriginNeverChanges()
    {
        var example = await new ExampleWorkspace().SaveIn(database);
        var changes = new Dictionary<string, object>
        {
            ["CreatedByUid"] = "someone-else", ["CreatedAt"] = Saved.AddMonths(-1), ["WorkspaceId"] = Guid.CreateVersion7()
        };
        foreach (var record in example.Records.OfType<WorkspaceRecord>())
        {
            foreach (var (field, value) in changes)
            {
                await using var db = database.Open();
                var saved = db.Entry((await db.FindAsync(record.GetType(), record.Id))!);
                await Assert.ThrowsAsync<InvalidOperationException>(async () =>
                {
                    saved.Property(field).CurrentValue = value;
                    await db.SaveChangesAsync();
                });
            }
        }
    }

    [DatabaseFact(DisplayName = "The last-updated time follows every change, also to a list such as the topics of an assessment")]
    public async Task TheUpdateTimeFollowsChanges()
    {
        var e = new ExampleWorkspace();
        await Save(e.Workspace, e.Course, e.Topic, e.SecondTopic, e.Assessment);

        async Task Change(int day, Action<Course, Assessment> change)
        {
            await using var db = database.Open(Saved.AddDays(day));
            change(await db.Courses.SingleAsync(c => c.Id == e.Course.Id), await db.Assessments.SingleAsync(a => a.Id == e.Assessment.Id));
            await db.SaveChangesAsync();
        }
        async Task LastUpdated(int course, int assessment)
        {
            await using var db = database.Open();
            var c = await db.Courses.SingleAsync(c => c.Id == e.Course.Id);
            var a = await db.Assessments.SingleAsync(a => a.Id == e.Assessment.Id);
            Assert.Equal((Saved, Saved), (c.CreatedAt, a.CreatedAt));
            Assert.Equal((Saved.AddDays(course), Saved.AddDays(assessment)), (c.UpdatedAt, a.UpdatedAt));
        }

        await LastUpdated(course: 0, assessment: 0);
        await Change(1, (course, _) => course.Title = "Mechanics");
        await LastUpdated(course: 1, assessment: 0);
        await Change(2, (_, assessment) => assessment.CoveredTopics.RemoveAll(t => t.TopicId == e.Topic.Id));
        await LastUpdated(course: 1, assessment: 2);
        await Change(3, (_, assessment) => assessment.CoveredTopics.Add(new() { TopicId = e.Topic.Id }));
        await LastUpdated(course: 1, assessment: 3);
        await Change(4, (_, _) => { });
        await LastUpdated(course: 1, assessment: 3);
    }

    [DatabaseFact(DisplayName = "5:20 PM in Riyadh is kept as the same moment, and Sunday stays Sunday")]
    public async Task TimesKeepTheirMoment()
    {
        var e = await new ExampleWorkspace().SaveIn(database);
        Assert.Equal(
            ["2026-12-27, 14:20 to 15:25 UTC"],
            await database.Ask<string>(
                """
                SELECT date || ', ' || to_char(actual_start AT TIME ZONE 'UTC', 'HH24:MI') || ' to ' || to_char(actual_end AT TIME ZONE 'UTC', 'HH24:MI') || ' UTC'
                FROM session_records WHERE id = $1
                """, e.Session.Id));
    }

    // ---------- Helpers ----------

    private async Task Save(params object[] records)
    {
        await using var db = database.Open(Saved);
        db.AddRange(records);
        await db.SaveChangesAsync();
    }

    private static (Course, Topic, Assessment, Material) CourseWithEverything(Workspace w, string name)
    {
        var course = new Course { WorkspaceId = w.Id, CreatedByUid = Teacher, Title = $"Course {name}", Code = name, Semester = "Fall 2026" };
        var topic = new Topic { WorkspaceId = w.Id, CreatedByUid = Teacher, CourseId = course.Id, Title = $"Topic {name}", ChapterOrder = 1, Examinable = true };
        var assessment = new Assessment
        {
            WorkspaceId = w.Id, CreatedByUid = Teacher, CourseId = course.Id, Title = $"Quiz {name}", Type = AssessmentType.Quiz,
            Date = Sunday, Weight = 10, MaxScore = 20, CoveredTopics = { new() { TopicId = topic.Id } }
        };
        var link = new Material
        {
            WorkspaceId = w.Id, CreatedByUid = Teacher, CourseId = course.Id, TopicId = topic.Id, Title = $"Handout {name}",
            DriveUrl = "https://drive.google.com/x", FolderType = Core.MaterialFolder.TeachingMaterial
        };
        return (course, topic, assessment, link);
    }

    private sealed record TableCount(string Name, long Count);

    /// <summary>How many records a workspace has in each table.</summary>
    private async Task<List<TableCount>> RecordsPerTable(Guid workspace)
    {
        await using var db = database.Open();
        var counts = new List<TableCount>();
        foreach (var table in db.Model.GetEntityTypes())
        {
            var column = table.ClrType == typeof(Workspace) ? "id" : "workspace_id";
            var count = await database.Ask<long>($"SELECT count(*) FROM {table.GetTableName()} WHERE {column} = $1", workspace);
            counts.Add(new(table.GetTableName()!, count.Single()));
        }
        return counts;
    }

    /// <summary>All fields of a record as text, one per line, so that two copies can be compared.</summary>
    private static string Describe(object record) =>
        string.Join("\n", record.GetType().GetProperties().Select(field => $"{field.Name}: {Value(field.GetValue(record))}"));

    private static string Value(object? value) => value switch
    {
        DateTimeOffset moment => moment.UtcDateTime.ToString("O"),
        IEnumerable<string> lines => string.Join(" | ", lines),
        IEnumerable entries and not string => string.Join(" | ", entries.Cast<object>().Select(Describe).Order(StringComparer.Ordinal)),
        _ => JsonSerializer.Serialize(value)
    };
}
