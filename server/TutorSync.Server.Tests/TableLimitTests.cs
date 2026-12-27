using Npgsql;

namespace TutorSync.Server.Tests;

/// <summary>
/// Checks that the database itself refuses values outside today's limits.
///
/// The limits below are written out from firestore.rules, not taken from the server's own code.
/// A slip in Workspaces.cs, Courses.cs and the others therefore shows up here.
/// </summary>
[Collection(DatabaseChecks.Name)]
public class TableLimitTests(TestDatabase database)
{
    private static readonly Dictionary<string, Limit[]> Limits = new()
    {
        ["workspaces"] =
        [
            Text("teacher_uid", 1, 128), Text("student_uid", 1, 128), Text("supervisor_uid", 1, 128),
            Text("title", 1, 120), Text("teacher_name", 0, 80), Text("student_name", 0, 80), Text("supervisor_name", 0, 80),
            OneOf("mode", "teacher_student", "solo", "parent"),
            OneOf("status", "active", "paused", "archived"),
            Whole("late_threshold_count", 1, 20), Whole("late_threshold_weeks", 1, 16),
            Whole("no_show_threshold_count", 1, 20), Whole("no_show_threshold_weeks", 1, 16),
            Whole("aging_weeks", 1, 16),
            OneOf("report_status", "not_started", "draft", "ready", "submitted"),
            Text("descriptive_report_text", 0, 10_000),
            Text("time_zone", 1, 64) // New.
        ],
        ["courses"] =
        [
            Text("title", 1, 120), Text("code", 1, 32), Text("instructor", 0, 100), Text("semester", 1, 60),
            Text("schedule", 0, 120), Number("target_grade", 0, 100), Text("drive_root_url", 0, 500)
        ],
        ["topics"] =
        [
            Text("title", 1, 160), Whole("chapter_order", 0, 500),
            OneOf("latest_understanding", "unrated", "understood", "partial", "unclear")
        ],
        ["assessments"] =
        [
            Text("title", 1, 140), OneOf("type", "quiz", "midterm", "final", "assignment", "project"),
            Number("weight", 0, 100), Number("score", 0, 1000),
            new("max_score", [0.5, 1000.0], [0.0, -1.0, 1000.1]), // More than 0.
            Text("submitted_work_url", 0, 500)
        ],
        ["materials"] =
        [
            Text("title", 1, 160), Text("drive_url", 1, 600),
            OneOf("folder_type", "syllabus", "teaching_material", "assessments_given", "assessments_submitted")
        ],
        ["weekly_plans"] =
        [
            Text("title", 1, 120), OneOf("publish_state", "draft", "published"), Whole("version", 1, 10_000),
            Lines("version_history", 30), Text("change_summary", 0, 300)
        ],
        ["planned_sessions"] =
        [
            Whole("duration_minutes", 5, 600), OneOf("session_type", "regular", "special_project", "exam_revision"),
            OneOf("status", "planned", "in_progress", "waiting_details", "completed", "cancelled"),
            Whole("alarm_lead_minutes", 0, 180), Text("notes", 0, 500)
        ],
        ["session_records"] =
        [
            OneOf("punctuality_flag", "on_time", "late", "teacher_delay"), Whole("late_minutes", 0, 300),
            OneOf("method_used", "quiz", "practice_problems", "review_of_material", "new_material", "exam_preparation", "project_work"),
            OneOf("detail_state", "in_progress", "waiting_details", "completed")
        ],
        ["study_logs"] = [Text("course_title", 1, 120), Whole("minutes", 1, 720)],
        ["reschedule_requests"] =
        [
            OneOf("requester_role", "teacher", "student"), Text("original_slot", 1, 120), Text("reason", 1, 300),
            OneOf("state", "requested", "approved", "declined", "counter_proposed"),
            Text("response_note", 0, 300), Text("last_actor_uid", 1, 128)
        ],
        ["comprehension_entries"] =
        [
            Text("topic_title", 1, 160),
            OneOf("understanding", "understood", "partial", "unclear"), // Not "unrated".
            OneOf("flagged_issue", "none", "needs_examples", "needs_review", "prereq_gap", "pacing_fast")
        ],
        ["teaching_feedback"] =
        [
            new("month_key", ["2026-12", "2027-01"], ["2026-13", "2026-00", "2026-1", "December", ""]),
            Whole("pace_rating", 1, 5), Whole("clarity_rating", 1, 5), Whole("method_rating", 1, 5), Whole("delivery_rating", 1, 5),
            Text("comment", 0, 500)
        ],
        ["session_notes"] =
        [
            OneOf("note_type", "positive", "concern"),
            OneOf("category", "came_prepared", "strong_engagement", "completed_assigned_work", "good_progress_difficult_topic",
                "phone_use", "difficulty_maintaining_focus", "left_early", "arrived_15_plus_late", "declined_under_24h"),
            Text("comment", 0, 280)
        ],
        ["incidents"] =
        [
            OneOf("category", "late_15_plus", "unexplained_absence", "no_show_30_plus", "declined_under_24h"),
            OneOf("student_reason", "pending", "traffic", "class_ran_over", "family_obligation", "illness", "forgot", "other")
        ],
        ["check_ins"] = [Text("note", 1, 400)],
        ["escalations"] =
        [
            Text("title", 1, 160), Text("summary", 1, 2000), Lines("evidence_items", 50), Text("check_in_summary", 0, 400),
            OneOf("status", "open", "acknowledged", "resolved"), Text("supervisor_response", 0, 1000)
        ]
    };

    [DatabaseFact(DisplayName = "Workspaces: a missing title, an unknown mode or 21 late starts is refused")]
    public Task Workspaces() => LimitsHold("workspaces");

    [DatabaseFact(DisplayName = "Courses: a missing code or a target grade above 100 is refused")]
    public Task Courses() => LimitsHold("courses");

    [DatabaseFact(DisplayName = "Topics: a missing title or an unknown rating is refused")]
    public Task Topics() => LimitsHold("topics");

    [DatabaseFact(DisplayName = "Assessments: a weight above 100 or a grade above 1,000 is refused")]
    public Task Assessments() => LimitsHold("assessments");

    [DatabaseFact(DisplayName = "Material links: a missing link or an unknown folder is refused")]
    public Task Materials() => LimitsHold("materials");

    [DatabaseFact(DisplayName = "Weekly plans: a missing title or a 31st history line is refused")]
    public Task WeeklyPlans() => LimitsHold("weekly_plans");

    [DatabaseFact(DisplayName = "Planned sessions: under 5 minutes or over 10 hours is refused")]
    public Task PlannedSessions() => LimitsHold("planned_sessions");

    [DatabaseFact(DisplayName = "Session records: over 300 late minutes or an unknown method is refused")]
    public Task SessionRecords() => LimitsHold("session_records");

    [DatabaseFact(DisplayName = "Study logs: 0 minutes or over 12 hours is refused")]
    public Task StudyLogs() => LimitsHold("study_logs");

    [DatabaseFact(DisplayName = "Reschedule requests: a missing reason or an unknown answer is refused")]
    public Task RescheduleRequests() => LimitsHold("reschedule_requests");

    [DatabaseFact(DisplayName = "Topic ratings: only understood, partial or unclear is accepted")]
    public Task ComprehensionEntries() => LimitsHold("comprehension_entries");

    [DatabaseFact(DisplayName = "Teaching feedback: a rating below 1 or above 5 is refused")]
    public Task TeachingFeedback() => LimitsHold("teaching_feedback");

    [DatabaseFact(DisplayName = "Behaviour notes: an unknown category or a comment over 280 characters is refused")]
    public Task SessionNotes() => LimitsHold("session_notes");

    [DatabaseFact(DisplayName = "Incidents: an unknown kind or an unknown reason is refused")]
    public Task Incidents() => LimitsHold("incidents");

    [DatabaseFact(DisplayName = "Check-ins: an empty note is refused")]
    public Task CheckIns() => LimitsHold("check_ins");

    [DatabaseFact(DisplayName = "Escalations: a missing summary or a 51st line of evidence is refused")]
    public Task Escalations() => LimitsHold("escalations");

    [DatabaseFact(DisplayName = "Every limit in the database is covered by these checks")]
    public async Task NoLimitIsForgotten()
    {
        var expected = Limits.SelectMany(table => table.Value.Select(limit => $"{table.Key}.{limit.Column}"))
            .Concat(Limits.Keys.Where(table => table != "workspaces").Select(table => $"{table}.created_by_uid"))
            // These have their own checks in TableTests.cs.
            .Concat(["workspaces.supervisor_is_someone_else", "invites.code", "invites.code_matches_role", "invites.created_by_uid", "invites.lasts_7_days", "invites.role"]);

        var inDatabase = await database.Ask<string>(
            """
            SELECT table_name || '.' || column_name FROM information_schema.columns
            WHERE table_schema = 'public' AND character_maximum_length IS NOT NULL
            UNION
            SELECT conrelid::regclass || '.' || substr(conname, length('ck_' || conrelid::regclass || '_') + 1) FROM pg_constraint
            WHERE contype = 'c' AND connamespace = 'public'::regnamespace
            """);

        Assert.Equal(expected.Order(StringComparer.Ordinal), inDatabase.Order(StringComparer.Ordinal));
    }

    // ---------- Helpers ----------

    /// <summary>Values a column must accept, at the very edge of its limit, and values it must refuse, just past it.</summary>
    private sealed record Limit(string Column, object[] Accepted, object[] Refused)
    {
        /// <summary>For a choice: all the words it may be.</summary>
        public string[]? Words { get; init; }
    }

    // Arabic letters take two bytes each, so this also checks that the limits count letters, not bytes.
    private static string Letters(int count) => new('س', count);

    private static Limit Text(string column, int shortest, int longest) => new(column,
        [Letters(shortest), Letters(longest)],
        shortest == 0 ? [Letters(longest + 1)] : [Letters(shortest - 1), Letters(longest + 1)]);

    private static Limit Whole(string column, int lowest, int highest) => new(column, [lowest, highest], [lowest - 1, highest + 1]);

    private static Limit Number(string column, double lowest, double highest) =>
        new(column, [lowest, 33.3, highest], [lowest - 0.1, highest + 0.1, double.NaN]);

    private static Limit OneOf(string column, params string[] words) =>
        new(column, [.. words], ["something_else", words[0].ToUpperInvariant(), ""]) { Words = words };

    private static Limit Lines(string column, int most) =>
        new(column, [Array.Empty<string>(), new string[most].Select(_ => "line").ToArray()], [new string[most + 1].Select(_ => "line").ToArray()]);

    /// <summary>Tries every value on a saved record of this table, past the server, and lists what went wrong.</summary>
    private async Task LimitsHold(string table)
    {
        var workspace = (await new ExampleWorkspace().SaveIn(database)).Workspace.Id;
        var limits = Limits[table];
        if (table != "workspaces") limits = [.. limits, Text("created_by_uid", 1, 128)];

        var problems = new List<string>();
        foreach (var limit in limits)
        {
            var change = $"UPDATE {table} SET {limit.Column} = $1 WHERE {(table == "workspaces" ? "id" : "workspace_id")} = $2";
            foreach (var value in limit.Accepted)
            {
                var refusal = await database.Attempt(change, value, workspace);
                if (refusal is not null) problems.Add($"{limit.Column} should accept {Short(value)}, but: {refusal.MessageText}");
            }
            foreach (var value in limit.Refused)
            {
                var refusal = await database.Attempt(change, value, workspace);
                var rightReason = refusal?.SqlState == PostgresErrorCodes.StringDataRightTruncation
                    || refusal?.ConstraintName == $"ck_{table}_{limit.Column}";
                if (!rightReason) problems.Add($"{limit.Column} should refuse {Short(value)}, but: {refusal?.MessageText ?? "it was accepted"}");
            }
            if (limit.Words is not null)
            {
                var allowed = await database.Ask<string>(
                    "SELECT (regexp_matches(pg_get_constraintdef(oid), '''(\\w*)''', 'g'))[1] FROM pg_constraint WHERE conname = $1",
                    $"ck_{table}_{limit.Column}");
                if (!allowed.ToHashSet().SetEquals(limit.Words)) problems.Add($"{limit.Column} allows other words than today: {string.Join(", ", allowed)}");
            }
        }
        Assert.True(problems.Count == 0, string.Join("\n", problems));
    }

    private static string Short(object value) => value switch
    {
        string { Length: > 40 } text => $"{text.Length} characters",
        string text => $"\"{text}\"",
        string[] lines => $"{lines.Length} lines",
        _ => $"{value}"
    };
}
