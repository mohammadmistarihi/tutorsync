// TEMPORARY, only on the side branch: puts one deliberate mistake at a time into the server,
// and shows which checks notice it. Usage: node mistakes.mjs <part> <parts>
//   or "try": only see whether every text to replace is there exactly once
//   or "build <part> <parts>": see whether the server still builds with each mistake
import { spawnSync } from "node:child_process";
import fs from "node:fs";
const folder = "server/TutorSync.Server/";
const [IN, SEATS, REQ, PROG] = ["SignIn.cs", "Seats.cs", "WorkspaceRequests.cs", "Program.cs"];
const mistakes = [
  ["Someone without a name gets their email address as a name", IN, "proof.FindFirstValue(\"name\")?.Trim()", "(proof.FindFirstValue(\"name\") ?? proof.FindFirstValue(\"email\"))?.Trim()"],
  ["Everyone gets their email address as a name", IN, "proof.FindFirstValue(\"name\")?.Trim()", "proof.FindFirstValue(\"email\")?.Trim()"],
  ["A proof is still accepted an hour after its end", IN, "            options.Events =", "            options.TokenValidationParameters.ClockSkew = TimeSpan.FromHours(1);\n            options.Events ="],
  ["Joining also changes the teacher's name", REQ, "        db.Remove(invite);\n", "        workspace.TeacherName = person.Name ?? \"\";\n        db.Remove(invite);\n"],
  ["Joining also changes a setting", REQ, "        db.Remove(invite);\n", "        workspace.AgingWeeks = 8;\n        db.Remove(invite);\n"],
  ["A request to look codes up is added", REQ, "        workspace.MapPatch(", "        workspace.MapGet(\"codes\", async (Member me, TutorSyncDatabase db) => Results.Ok(await db.Invites.Where(i => i.WorkspaceId == me.Workspace.Id).Select(i => i.Code).ToListAsync())).For(Seat.Teacher, Seat.Student, Seat.Supervisor);\n        workspace.MapPatch("],
  ["The old code stays when a new one is made", REQ, "        db.RemoveRange(await db.Invites.Where(i => i.WorkspaceId == workspace.Id && i.Role == form.Role).ToListAsync());\n", ""],
  ["A code that has run out gets an answer of its own", REQ, "        if (invite is null)\n", "        if (invite is null && await db.Invites.AnyAsync(i => i.Code == code)) return Refuse(\"This code has expired.\");\n        if (invite is null)\n"],
  ["Everyone is sent one field more", REQ, "    /// <summary>The seats of the person who is asking.</summary>\n", "    public string Extra => \"more\";\n    /// <summary>The seats of the person who is asking.</summary>\n"],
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
