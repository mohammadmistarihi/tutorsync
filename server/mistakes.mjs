// TEMPORARY, only on the side branch: puts one deliberate mistake at a time into the server,
// and shows which checks notice it. Usage: node mistakes.mjs <part> <parts>
//   or "try": only see whether every text to replace is there exactly once
//   or "build <part> <parts>": see whether the server still builds with each mistake
import { spawnSync } from "node:child_process";
import fs from "node:fs";
const folder = "server/TutorSync.Server/";
const [IN, SEATS, REQ, PROG] = ["SignIn.cs", "Seats.cs", "WorkspaceRequests.cs", "Program.cs"];
const mistakes = [
  // Signing in
  ["A proof that has run out is accepted", IN, "            options.Events =", "            options.TokenValidationParameters.ValidateLifetime = false;\n            options.Events ="],
  ["A proof without an end is accepted", IN, "            options.Events =", "            options.TokenValidationParameters.RequireExpirationTime = false;\n            options.Events ="],
  ["A proof for another project is accepted", IN, "            options.Events =", "            options.TokenValidationParameters.ValidateAudience = false;\n            options.Events ="],
  ["A proof from another project is accepted", IN, "            options.Events =", "            options.TokenValidationParameters.ValidateIssuer = false;\n            options.Events ="],
  ["Any way of signing is accepted", IN, "            options.TokenValidationParameters.ValidAlgorithms = [\"RS256\"];\n", ""],
  ["The signature is not checked", IN, "            options.Events =", "            options.TokenValidationParameters.SignatureValidator = (proof, _) => new Microsoft.IdentityModel.JsonWebTokens.JsonWebToken(proof);\n            options.Events ="],
  ["A proof without a signature is accepted", IN, "            options.Events =", "            options.TokenValidationParameters.RequireSignedTokens = false;\n            options.TokenValidationParameters.ValidAlgorithms = null;\n            options.Events ="],
  ["A proof that names nobody is accepted", IN, "is not { Length: >= 1 and <= 128 })", "is \"never\")"],
  ["Nobody has to sign in", IN, "            .SetFallbackPolicy(new AuthorizationPolicyBuilder().RequireAuthenticatedUser().Build())", ""],
  ["Real use: proofs for another project", "appsettings.json", "gen-lang-client-0140437376", "another-project"],
  ["Real use: Google's keys over a connection without encryption", IN, "            options.Events =", "            options.RequireHttpsMetadata = false;\n            options.Events ="],
  ["A long name is cut through an emoji", IN, "(char.IsHighSurrogate(name[79]) ? 79 : 80)", "80"],
  ["Someone without a name gets an empty name", IN, "string.IsNullOrEmpty(name) ? null : name", "name ?? \"\""],

  // Seats
  ["The seat check is not connected", PROG, "server.UseSeatCheck();", ""],
  ["Every seat may do everything", SEATS, "!workspace.SeatsOf(uid).Intersect(meantFor).Any()", "workspace.SeatsOf(uid).Length > 9"],
  ["An outsider can find out that a workspace exists", SEATS, "db.Workspaces.WithSeatFor(uid).SingleOrDefaultAsync", "db.Workspaces.SingleOrDefaultAsync"],
  ["The supervisor's workspaces are not found", SEATS, " || w.SupervisorUid == uid)", ")"],
  ["The student counts as a teacher", SEATS, "if (workspace.StudentUid == uid) seats.Add(Seat.Student);", "if (workspace.StudentUid == uid) seats.Add(Seat.Teacher);"],
  ["The student may change the settings", REQ, "workspace.MapPatch(\"\", Change).For(Seat.Teacher)", "workspace.MapPatch(\"\", Change).For(Seat.Teacher, Seat.Student)"],
  ["The supervisor may make codes", REQ, "MakeNewCode).For(Seat.Teacher)", "MakeNewCode).For(Seat.Teacher, Seat.Supervisor)"],
  ["A request does not say who it is for", REQ, "PreviewAsStudent).For(Seat.Teacher)", "PreviewAsStudent)"],
  ["A request to delete a workspace is added", REQ, "        workspace.MapPatch(", "        workspace.MapDelete(\"\", async (Member me, TutorSyncDatabase db) => { db.Remove(me.Workspace); await db.SaveChangesAsync(); return Results.Ok(); }).For(Seat.Teacher);\n        workspace.MapPatch("],

  // Who sees what
  ["The codes are sent to everyone with a seat", REQ, "workspaces.Where(w => w.TeacherUid == uid).Select(w => w.Id)", "workspaces.Select(w => w.Id)", "Codes = !teacher ? null : [", "Codes = ["],
  ["The report is sent to the student", REQ, "Report = !teacher && !supervisor ? null : new()", "Report = new()"],
  ["The report is not sent to the supervisor", REQ, "Report = !teacher && !supervisor ? null", "Report = !teacher ? null"],
  ["The settings are sent to the supervisor", REQ, "Settings = !teacher ? null", "Settings = !teacher && !supervisor ? null"],
  ["The list shows everyone's workspaces", REQ, "db.Workspaces.WithSeatFor(uid).OrderByDescending", "db.Workspaces.OrderByDescending"],
  ["The list is the wrong way round", REQ, "OrderByDescending(w => w.UpdatedAt)", "OrderBy(w => w.UpdatedAt)"],

  // Creating and changing
  ["The start date is the server's own date", REQ, "TimeZoneInfo.ConvertTimeBySystemTimeZoneId(now, form.TimeZone).DateTime", "now.DateTime"],
  ["Spaces around the title stay", REQ, "Title = form.Title.Trim()", "Title = form.Title"],
  ["Any time zone is accepted", REQ, "&& TimeZoneInfo.TryFindSystemTimeZoneById(name, out _)", ""],
  ["In solo mode the student's seat is empty", REQ, "form.Mode == WorkspaceMode.Solo || form.PreviewAsStudent", "form.PreviewAsStudent"],
  ["The preview pushes a student out", REQ, "        if (workspace.StudentUid is not null && workspace.StudentUid != me.Uid) return Refuse(\"A student has already joined this workspace.\");\n", ""],
  ["In solo mode the teacher can leave the student's seat", REQ, "        if (workspace.Mode == WorkspaceMode.Solo) return Refuse(\"In solo mode you always hold the student's seat.\");\n", ""],
  ["The report is not saved", REQ, "            workspace.DescriptiveReportText = report.Text;\n", ""],
  ["Two settings are mixed up", REQ, "workspace.NoShowThresholdWeeks = settings.NoShowThresholdWeeks", "workspace.NoShowThresholdWeeks = settings.NoShowThresholdCount"],
  ["The time zone cannot be changed", REQ, "            workspace.TimeZone = settings.TimeZone;\n", ""],
  ["A limit is one too high", REQ, "[Range(1, 16)]\n    public required int AgingWeeks", "[Range(1, 17)]\n    public required int AgingWeeks"],
  ["A report may be one letter too long", REQ, "[StringLength(10_000)]", "[StringLength(10_001)]"],
  ["The limits are not checked at all", PROG, "builder.Services.AddValidation();", ""],
  ["A number is accepted as a choice", PROG, "allowIntegerValues: false", "allowIntegerValues: true"],
  ["An empty value is accepted", PROG, "RespectNullableAnnotations = true", "RespectNullableAnnotations = false"],
  ["A missing value is guessed", PROG, "RespectRequiredConstructorParameters = true", "RespectRequiredConstructorParameters = false"],
  ["Two changes at the same moment overwrite each other", "Database/Workspaces.cs", "    [Timestamp]\n", ""],
  ["Two changes at the same moment end in an error", PROG, "catch (DbUpdateConcurrencyException)", "catch (TimeoutException)"],

  // Codes
  ["A family can get a supervisor", REQ, "WorkspaceMode.Parent => [InviteRole.Student]", "WorkspaceMode.Parent => [InviteRole.Student, InviteRole.Supervisor]"],
  ["A code for a seat that does not exist", REQ, "        if (!SeatsWithCode(workspace.Mode).Contains(form.Role)) return Refuse(\"Nobody can join this seat with a code.\");\n", ""],
  ["A code for a seat that is taken", REQ, "        if (WhoHolds(workspace, form.Role) is not null) return Refuse(\"This seat is already taken.\");\n", ""],
  ["A new code does not count as a change", REQ, "        db.Entry(workspace).Property(w => w.UpdatedAt).IsModified = true;\n", ""],
  ["A code lasts 6 days", REQ, "now.AddDays(7)", "now.AddDays(6)"],
  ["A code that has run out still works", REQ, " && i.ExpiresAt > now)", ")"],
  ["A code works again and again", REQ, "        db.Remove(invite);\n", ""],
  ["One person can take two seats", REQ, "        if (workspace.SeatsOf(uid).Length > 0) return Refuse(\"You already have a seat in this workspace.\");\n", ""],
  ["A code opens a seat that someone holds", REQ, "        if (WhoHolds(workspace, invite.Role) is not null) return Refuse(\"Could not join: this seat is already taken.\");\n", ""],
  ["A supervisor's code opens the student's seat", REQ, "if (invite.Role == InviteRole.Student)", "if (invite.Role == InviteRole.Student || workspace.StudentUid is null)"],
  ["Small letters in a code do not work", REQ, "form.Code.Trim().ToUpperInvariant()", "form.Code.Trim()"],
  ["Codes can be guessed", REQ, "RandomNumberGenerator.GetString(\"ABCDEFGHJKLMNPQRSTUVWXYZ23456789\", 10)", "\"AAAA\" + RandomNumberGenerator.GetString(\"ABCDEFGHJKLMNPQRSTUVWXYZ23456789\", 6)"],
];
const read = (file) => fs.readFileSync(folder + file, "utf8").replace(/\r\n/g, "\n");
const [mode, part, parts] = process.argv[2] === "build" || process.argv[2] === "try" ? [process.argv[2], +process.argv[3], +process.argv[4]] : ["check", +process.argv[2], +process.argv[3]];
let missed = 0;
mistakes.forEach(([what, file, ...swaps], i) => {
  const text = read(file);
  let wrong = text;
  for (let s = 0; s < swaps.length; s += 2) {
    if (wrong.split(swaps[s]).length !== 2) throw new Error(`"${what}": the text to replace is not there exactly once: ${swaps[s].slice(0, 60)}`);
    wrong = wrong.replace(swaps[s], () => swaps[s + 1]);
  }
  if (mode === "try" || i % parts !== part) return;
  fs.writeFileSync(folder + file, wrong);
  const args = mode === "build"
    ? ["build", "server/TutorSync.Server", "--no-restore", "-p:UseSharedCompilation=false", "-v", "quiet", "--nologo"]
    : ["test", "server/TutorSync.Server.Tests", "--logger", "console;verbosity=normal"];
  const run = spawnSync(process.env.DOTNET || "dotnet", args, { encoding: "utf8" });
  fs.writeFileSync(folder + file, text);
  if (mode === "build") {
    if (run.status !== 0) { missed++; console.log(`DOES NOT BUILD: ${what}: ${[...new Set(run.stdout.split("\n").filter((l) => /error/.test(l)))].slice(0, 2).join(" ").slice(0, 400)}`); }
    return;
  }
  const noticed = [...run.stdout.matchAll(/^  Failed (.*) \[[^\]]*\]$/gm)].map((m) => m[1]), passed = (run.stdout.match(/^  Passed /gm) || []).length;
  if (noticed.length === 0) missed++;
  const say = noticed.length ? `noticed by ${noticed.length} (${passed} still pass): ${noticed.join(" | ")}` : `NOT NOTICED (${passed} pass). ${run.stdout.split("\n").filter((l) => /error/i.test(l)).slice(0, 3).join(" ")}`;
  console.log(`::${noticed.length ? "notice" : "error"}::${what}: ${say}`);
});
console.log(`${mistakes.length} mistakes in the list, ${missed} missed in this part`);
process.exit(missed ? 1 : 0);
