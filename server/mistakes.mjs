// TEMPORARY, only on the side branch: puts one deliberate mistake at a time into the tables,
// and shows which checks notice it. Usage: node mistakes.mjs <part> <parts>, or "try" to only test the replacements.
import { spawnSync } from "node:child_process";
import fs from "node:fs";
const folder = "server/TutorSync.Server/Database/";
const D = "TutorSyncDatabase.cs";
const mistakes = [
  ["A teaching rating of 6 is allowed", "Feedback.cs", "[Range(1, 5)]\n    public required int DeliveryRating", "[Range(1, 6)]\n    public required int DeliveryRating"],
  ["The limit on a note's comment is forgotten", "Behaviour.cs", "[StringLength(280)]\n    public string Comment", "public string Comment"],
  ["A topic title may have only 159 letters", "Courses.cs", "[StringLength(160, MinimumLength = 1)]\n    public required string Title { get; set; }\n\n    [Range(0, 500)]", "[StringLength(159, MinimumLength = 1)]\n    public required string Title { get; set; }\n\n    [Range(0, 500)]"],
  ["A maximum score of 0 is allowed", "Courses.cs", "[Range(0.0, 1000.0, MinimumIsExclusive = true)]", "[Range(0.0, 1000.0)]"],
  ["A word is changed: left_early", "Behaviour.cs", "LeftEarly", "LeftSoon"],
  ["A choice gets a word it does not have today", "Sessions.cs", "Declined, CounterProposed }", "Declined, CounterProposed, Withdrawn }"],
  ["Unrated is accepted as a rating", "Feedback.cs", "    [DeniedValues(Understanding.Unrated)]\n", ""],
  ["The teacher may be the supervisor", D, "supervisor_uid <> teacher_uid AND ", ""],
  ["The student may be the supervisor", D, " AND supervisor_uid <> student_uid", ""],
  ["An invite code lasts 8 days", D, "'168 hours'", "'192 hours'"],
  ["A seat may have two codes", D, ".IsUnique()", ""],
  ["A code may have 5 characters", "Workspaces.cs", "{10}$", "{5,10}$"],
  ["A supervisor's code opens the student's seat", D, "(role = 'student') = (code LIKE 'STU%')", "code IS NOT NULL"],
  ["A material may point into another workspace", D, "Link<Material, Topic>(model, nameof(Material.TopicId), StopsIt);", "model.Entity<Material>().HasOne<Topic>().WithMany().HasForeignKey(m => m.TopicId).OnDelete(StopsIt);"],
  ["A course's topics stop its deletion", D, "nameof(Topic.CourseId), GoesAlong", "nameof(Topic.CourseId), StopsIt"],
  ["Deleting a course deletes study logs", D, "nameof(StudyLog.CourseId), StopsIt", "nameof(StudyLog.CourseId), GoesAlong"],
  ["A planned session stops a topic's deletion", D, "nameof(PlannedSessionTopic.TopicId), GoesAlong", "nameof(PlannedSessionTopic.TopicId), StopsIt"],
  ["Deleting a session record deletes its incidents", D, "nameof(Incident.SessionRecordId), StopsIt", "nameof(Incident.SessionRecordId), GoesAlong"],
  ["Deleting a workspace leaves escalations behind", D, "if (table.FindProperty(nameof(WorkspaceRecord.WorkspaceId)) is not null)", "if (table.FindProperty(nameof(WorkspaceRecord.WorkspaceId)) is not null && table.ClrType != typeof(Escalation))"],
  ["A backdated creation time is kept", D, "record.Property(nameof(WorkspaceRecord.CreatedAt)).CurrentValue = now;", "if (Equals(record.Property(\"CreatedAt\").CurrentValue, default(DateTimeOffset))) record.Property(\"CreatedAt\").CurrentValue = now;"],
  ["The creation time can be changed later", D, " or nameof(WorkspaceRecord.CreatedAt))", ")"],
  ["The writer can be changed later", D, " or nameof(WorkspaceRecord.CreatedByUid)", ""],
  ["Changing a list does not count as a change", D, "\n                    || (record.State == EntityState.Unchanged && record.Collections.Any(ListChanged))", ""],
  ["5 PM in Riyadh is stored as 5 PM in London", "TableLimits.cs", "given => given.ToUniversalTime()", "given => new DateTimeOffset(given.DateTime, TimeSpan.Zero)"],
  ["Incidents count for 8 weeks instead of 7", "Workspaces.cs", "AgingWeeks { get; set; } = 7", "AgingWeeks { get; set; } = 8"],
  ["The comment of a note is not saved", D, "        // To find someone's workspaces quickly.\n", "        model.Entity<SessionNote>().Ignore(n => n.Comment);\n"],
  ["An assessment may have no date", "Courses.cs", "public required DateOnly Date", "public required DateOnly? Date"],
  ["A new field has no check for its limit", "Courses.cs", "    public required bool Examinable { get; set; }\n", "    public required bool Examinable { get; set; }\n\n    [StringLength(10)]\n    public string Extra { get; set; } = \"\";\n"],
  ["Lists are not loaded with their record", D, "        model.Entity<TRecord>().Navigation(list).AutoInclude();\n", ""],
];
const read = (file) => fs.readFileSync(folder + file, "utf8").replace(/\r\n/g, "\n");
const [part, parts] = process.argv.slice(2).map(Number);
let missed = 0;
mistakes.forEach(([what, file, from, to], i) => {
  const text = read(file);
  if (text.split(from).length !== 2) throw new Error(`"${what}": the text to replace is not there exactly once`);
  if (process.argv[2] === "try" || i % parts !== part) return;
  fs.writeFileSync(folder + file, text.replace(from, () => to));
  const run = spawnSync("dotnet", ["test", "server/TutorSync.Server.Tests", "--logger", "console;verbosity=normal"], { encoding: "utf8" });
  fs.writeFileSync(folder + file, text);
  const noticed = [...run.stdout.matchAll(/^  Failed (.*) \[[^\]]*\]$/gm)].map((m) => m[1]), passed = (run.stdout.match(/^  Passed /gm) || []).length;
  if (noticed.length === 0) missed++;
  const say = noticed.length ? `noticed by ${noticed.length} (${passed} still pass): ${noticed.join(" | ")}` : `NOT NOTICED (${passed} pass). ${run.stdout.split("\n").filter((l) => /error/i.test(l)).slice(0, 3).join(" ")}`;
  console.log(`::${noticed.length ? "notice" : "error"}::${what}: ${say}`);
});
console.log(`${mistakes.length} mistakes in the list, ${missed} missed in this part`);
process.exit(missed ? 1 : 0);
