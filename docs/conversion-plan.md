# Conversion plan: .NET, Angular and PostgreSQL

Started on 27 December 2026. TutorSync is moving from Firebase's database to a server of its own. This page is for the owner and for the developer helping with the project. It records what was decided, the order of the work, and what is still open.

The current version (`web/`, `app/` and Firebase) stays in use and unchanged until step 6. The new work is on the branch `dotnet-conversion` (a branch is a separate line of work in Git).

---

## What was decided

| Part | Decision | Why |
|---|---|---|
| Server | ASP.NET Core on .NET 10, in C# | The owner's choice. Supported by Microsoft until November 2028 |
| Website | Angular 22 | The owner's choice. Supported until June 2028 |
| Database | PostgreSQL 18, from the start | Google's C# library for servers skips the Firestore rules, so the privacy rules must be rebuilt in the server with either database. .NET's standard database tool (Entity Framework Core) works with PostgreSQL but not with Firestore, so starting on Firestore would mean writing the database code twice |
| Google sign-in | Stays on Firebase Authentication | People keep their accounts, and a .NET server can check these sign-ins |
| Phone app | Stays in Kotlin; its database code changes to use the new server | The session alarm is the hardest part to move |
| Checks | xUnit, run by GitHub after every upload | xUnit is the most widely used test tool for .NET |

---

## Rules for the conversion

1. **The server decides who sees what.** It looks up a person's role in the workspace record. It never believes a role sent by the website or the phone app.
2. **No screens before the privacy checks pass** (step 2).
3. **Convert first, improve later.** Each part first gives exactly the same results as today, including the open items in `docs/fixes.md`. Fixes are separate changes. That way, a conversion mistake cannot hide behind an old bug.
4. **The calculations exist three times for now:** `web/analytics.js`, `TutorAnalytics.kt` and `server/TutorSync.Core/Analytics.cs`. A change to one must be made to all three.
5. **Section 2 of `docs/handover.md` still applies:** the visibility model, the history that is never deleted, no secrets in the repository, no feature dropped silently, and the owner decides what goes live.

---

## The steps

| Step | What | Finished when | Status |
|---|---|---|---|
| 1 | The calculations in C# (`server/TutorSync.Core`) | The 17 shared checks pass, and thousands of made-up cases give the same answers as the current portal | ✅ Done, 27 December 2026. 21 checks pass (the 17 shared ones and 4 for the server), and 20,000 made-up cases give the same answers |
| 2 | The database and the privacy rules | Everything the 75 tests in `firestore.test.js` require has a passing check on the server, and so do the supervisor features below | Next |
| 3 | The Angular website: Google sign-in, creating and joining a workspace | Both work, including "You do not have access" for an account with no seat | |
| 4 | The 13 existing tabs, one at a time: 7 teacher, 4 supervisor, 2 student | The owner has tried each one against `docs/features.md` | |
| 4b | Screens for the new supervisor features | The owner has tried them | |
| 5 | The phone app uses the new server | The phone checks at the end of `docs/fixes.md` pass | |
| 6 | Everything online, a full check against `docs/features.md`, and the old version retired | The owner agrees | |

---

## New features for the supervisor

Asked for by the owner in December 2026. The database is designed for them in step 2, because changing it later is harder. Their screens come after the existing tabs work. Points marked *(proposed)* are defaults the owner can still change.

### A. Pairing teachers and students

- Teachers and students join the supervisor's group with a code. The supervisor picks a teacher and a student, and that creates their workspace. *(proposed)*
- A teacher without a supervisor can still create a workspace, as today.
- **Privacy:** a supervisor can never hold the teacher's or the student's seat in a workspace they supervise, because both seats see behaviour notes and incidents.
- **Privacy:** when a teacher is replaced, the new teacher does not see the earlier behaviour notes and incidents. *(proposed)*

### B. Development programs

- A program is a set of materials given over several sessions, for example a study skills course. *(the owner has still to confirm this meaning)*
- The supervisor prepares it as an ordered list of Google Drive links and shares it with one or more teachers.
- The student sees each part only after the teacher adds it to a session. *(proposed)*
- The supervisor can see which parts have been presented.

### C. "Received" check marks

- Something new shows "New" until the person presses **Received**. The other person then sees a check mark with the date. Opening a page does not count. *(proposed)*
- The teacher confirms files and programs from the supervisor. The supervisor confirms progress on a program, and the semester report when it is ready. *(proposed)* Escalations already work this way: the supervisor marks one "Acknowledged".
- When a link or an update changes in TutorSync, it goes back to "New". Changes made inside a Google Drive document cannot be detected.
- **Privacy:** the student's teaching feedback never gets a check mark that the teacher can see. Even that would show the student had written something.

### Who sees what in the new features

| | Teacher | Student | Supervisor |
|---|---|---|---|
| The supervisor's list of teachers and students | ❌ | ❌ | ✅ |
| A development program | ✅ once it is shared with them | ✅ each part, once it is in a session | ✅ |
| Which parts were presented | ✅ | ✅ in their own sessions | ✅ |
| "Received" check marks | ✅ | ❌ | ✅ |

The existing visibility model (specification, section 6) does not change.

---

## What replaces what

| Today | In the new version |
|---|---|
| `firestore.rules` and its 75 tests | Checks in the server, with their own tests |
| `memberUids` on every record, and "member sync" | Not needed: the server looks at the workspace's seats. This also solves items 31 and 33 in `docs/fixes.md` |
| `web/analytics.js` and `TutorAnalytics.kt` | `server/TutorSync.Core/Analytics.cs` only, once both old copies are gone (item 19) |
| Firestore batches, for changes that must be saved together | Database transactions, which do the same |
| `createdAt: serverTimestamp()` | The server sets the time itself |
| Invite codes: 10 random characters, 7 days, one use | The same rules |
| Live updates, free with Firestore | Must be built. How to do it is decided in step 3 |
| Reading without signal, free with Firestore | Must be built for the phone in step 5 |
| Deleting a workspace by hand | Can become a function of the server (item 10) |
| No notifications | Possible once there is a server (item 13) |

---

## Easy to get wrong on a server

Found while converting the calculations. The checks cover the first three.

- **Rounding.** A half goes up, so 62.5 becomes 63. C#'s own `Math.Round` gives 62. Use `RoundHalfUp` in `Analytics.cs`.
- **Time zone.** The portal used the clock of the teacher's own device. A server's clock is usually set to UTC, 3 hours behind Riyadh. The calculations therefore ask for the teacher's time zone, so **the new database must store one for each workspace**.
- **Calendar.** On a computer set to Arabic (Saudi Arabia), .NET writes dates in the Hijri calendar. Build text with `Invariant(...)`, as `Analytics.cs` does.
- **Order.** A database returns records in no particular order unless it is asked to sort them. Always sort (items 24 and 30 come from this).

---

## Running the checks

GitHub runs them after every upload that touches the server or the portal's calculations. Open the repository on GitHub, then the **Actions** tab. A green tick means everything passed. The settings are in `.github/workflows/server-checks.yml`.

By hand, from the project folder, with the .NET 10 SDK and Node.js installed:

```
dotnet test server/TutorSync.slnx
node server/compare-with-portal/compare.mjs
```

On Windows, Smart App Control can block newly built programs: "An Application Control policy has blocked this file". Nothing is broken; use the results on GitHub.

---

## Questions for the owner

1. **Is there real student data in the current version?** If there is, or will be before the switch, copying it over becomes an extra step.
2. **Does "development program" mean what section B says?**
3. **Who does which step:** the owner with Claude, or the developer? Two people building the same part means one version is wasted.
4. **How will the owner try the new website (step 3)?** Smart App Control stops a newly built server from running on the owner's computer. The choices are an online test copy, or turning that protection off.
5. **Where will the server and the database run (before step 6)?** It costs money every month, someone must look after updates and backups, and the location must fit Saudi data protection law (PDPL).
6. **The first three questions in section 14.3 of the specification.** The fourth, where the one copy of the calculations should live, is now answered: in the server.
