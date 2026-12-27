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
| 2 | The database and the privacy rules | Everything the 75 tests in `firestore.test.js` require has a passing check on the server, and so do the supervisor features below | In progress: parts 1 and 2 of 6 are done, see below |
| 3 | The Angular website: Google sign-in, creating and joining a workspace | Both work, including "You do not have access" for an account with no seat | |
| 4 | The 13 existing tabs, one at a time: 7 teacher, 4 supervisor, 2 student | The owner has tried each one against `docs/features.md` | |
| 4b | Screens for the new supervisor features | The owner has tried them | |
| 5 | The phone app uses the new server | The phone checks at the end of `docs/fixes.md` pass | |
| 6 | Everything online, a full check against `docs/features.md`, and the old version retired | The owner agrees | |

### Step 2 in six parts

Each of the 75 tests in `firestore.test.js` belongs to one part. A part is finished when what its tests require has a passing check on the server.

| Part | What it builds | Today's tests | Status |
|---|---|---|---|
| 1 | The tables that hold the data, and their limits | none (new checks) | ✅ Done, 27 December 2026. 37 checks pass |
| 2 | Google sign-in, workspaces and invite codes | 21 | ✅ Done, 27 December 2026. 36 checks pass |
| 3 | Who can see each kind of record. Also covers item 29, and replaces "member sync" | 2 | |
| 4 | Who can change courses, grades, plans, sessions and notes | 19 | |
| 5 | Reschedule requests and teaching feedback | 33 | |
| 6 | The supervisor features below | none (new checks) | |

---

## The tables

Built in part 1, in `server/TutorSync.Server/Database/`. There are 17 tables, one for each kind of record in `docs/data-model.md` that is still kept, with the same field names and the same limits. Six small tables hold the lists inside records, such as the topics of an assessment.

| File | What is in it |
|---|---|
| `Workspaces.cs` | Workspaces and invite codes |
| `Courses.cs` | Courses, topics, assessments, material links |
| `Sessions.cs` | Weekly plans, planned sessions, session records, study logs, reschedule requests |
| `Behaviour.cs` | Behaviour notes, incidents, check-ins, escalations |
| `Feedback.cs` | The student's topic ratings and teaching feedback |
| `TableLimits.cs` | Turns the limits written next to each field into limits in the database |
| `TutorSyncDatabase.cs` | How the tables are linked, what deleting does, and the times |

**What the database refuses by itself,** even if the server has a mistake:

- a value outside its limit, such as a weight above 100
- a link from one workspace into another
- a supervisor who is also the teacher or the student of the same workspace
- an invite code that lasts longer than 7 days, or a second code for the same seat
- deleting anything that session history still points at

It does **not** decide who may see or change a record. That is the server's job, in parts 2 to 5.

**What is different from today:**

| Today | In the new tables |
|---|---|
| `tutoring_assignments`, `assignment_invites` | Called `workspaces` and `invites` |
| `memberUids` and the seats, copied onto every record | Not kept: the server reads the seats from the workspace |
| `teaching_feedback_monthly` | Not kept: the server works out the averages from the ratings. The teacher still sees only the averages |
| `requesterUid`, `userId`, and the student's ID on ratings and feedback | `created_by_uid`: who wrote it, on every record |
| Invite codes copied onto the workspace, and the workspace's title and teacher copied onto the code | Each kept in one place |
| `joinInviteCode`, `rescheduleRequestId` | Not kept: only the Firestore rules needed them |
| `occurredAtMs`, `actualStartTimeMs`, `actualEndTimeMs` | `occurred_at`, `actual_start`, `actual_end`. A running session has no end yet (before: 0) |
| No time zone | `time_zone` on the workspace, Riyadh unless it is changed |

**What the server must still check,** because a table cannot:

- Part 2: the time zone is a real one. ✅ Done
- Part 4: at most 10 courses and 30 topics in a session, 50 topics in an assessment, and 20 incidents in a check-in.
- Part 4: no two courses in the same semester share a code or a title.
- Part 4: a planned session can be deleted only if it has not started and has no open reschedule request.
- Part 4: before deleting a topic, a plan or a planned session, take it off the material links and answered requests that name it. They stay (fix 15).

**Changing the tables later.** During step 2, every run of the checks builds the tables from nothing, so they can still change freely. Before the first database that must keep its data (step 3), switch to Entity Framework Core's migrations. A migration is a small file that changes the tables without losing what is in them.

---

## Sign-in, workspaces and invite codes

Built in part 2, in `server/TutorSync.Server/`.

| File | What is in it |
|---|---|
| `Program.cs` | Starts the server and connects its parts |
| `SignIn.cs` | Checks Google's proof that someone has signed in, and reads their user ID and name from it |
| `Seats.cs` | Looks up which seat a person holds in a workspace, and stops a request that is not meant for that seat |
| `WorkspaceRequests.cs` | The requests below: what an app sends with them, and what comes back |
| `appsettings.json` | The settings that are not secret. A database password never goes in here |

**What an app can ask the server.** `{id}` stands for the ID of a workspace.

| Request | What it does | Who may send it |
|---|---|---|
| `GET /api/workspaces` | Shows your own workspaces, the last changed first | Anyone who has signed in |
| `POST /api/workspaces` | Creates a workspace. You become its teacher | Anyone who has signed in |
| `POST /api/workspaces/join` | Takes the seat that a code is for | Anyone who has signed in |
| `GET /api/workspaces/{id}` | Shows one workspace | All three seats |
| `PATCH /api/workspaces/{id}` | Changes the settings, the semester report, or both | Teacher |
| `PUT /api/workspaces/{id}/student-preview` | Takes the empty student's seat to try out the student's side, or leaves it again | Teacher |
| `POST /api/workspaces/{id}/codes` | Makes a new code for an empty seat. The old code stops working | Teacher |

There is no request that deletes a workspace (fix 10).

**What the server makes sure of:**

- Nobody gets an answer without signing in. This includes requests that are added later.
- It looks up the person's seat in the database every time. What an app says about its own role does not count.
- What a seat must not see is not sent at all. Codes and settings go only to the teacher, and the semester report only to the teacher and the supervisor.
- To someone without a seat, a workspace looks as if it does not exist.
- One person holds one seat. There are two exceptions: solo mode, and a teacher who tries out the student's side while no student has joined.
- When two people change the same workspace at the same moment, the second is asked to try again. Nothing is overwritten.
- It does not store or send the email address that comes with the sign-in.

**Adding a request in a later part.** Inside a workspace, write `For(...)` behind it to say which seats may send it, and add it to the list in `WorkspaceTests.cs`. Without `For(...)` the request is refused for everyone, and without the list a check fails.

**What is different from today:**

| Today | On the new server |
|---|---|
| Someone without a name at Google: the phone app uses their email address as their name | "Tutor" or "Participant", as on the web |
| A workspace starts on the date of the teacher's device | On today's date in the teacher's time zone, which the app sends along. Riyadh if it does not |
| The apps make the invite codes | The server makes them |

**Still to do:**

- Step 3: sign in with a real Google account. The checks use made-up people, and a key made for the checks in place of Google's.
- Part 5: show a student only the teaching feedback they wrote themselves (`created_by_uid`). The seat alone is not enough, because it can change hands.
- Step 6: limit how many requests one person can send.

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
- **"Last updated" times.** `TutorSyncDatabase` sets them when a record is saved with `SaveChanges`. Entity Framework Core's shortcut `ExecuteUpdate` skips that, so do not change records with it.

---

## Running the checks

GitHub runs them after every upload that touches the server or the portal's calculations. Open the repository on GitHub, then the **Actions** tab. A green tick means everything passed, and the page of a run lists every check in plain words. The settings are in `.github/workflows/server-checks.yml`.

By hand, from the project folder, with the .NET 10 SDK and Node.js installed:

```
dotnet test server/TutorSync.slnx
node server/compare-with-portal/compare.mjs
```

The checks for the server also need PostgreSQL 18, and are skipped without it. GitHub starts an empty one for every run. To run them by hand, say where yours is before `dotnet test`, for example in PowerShell:

```
$env:TUTORSYNC_TEST_DATABASE = "Host=localhost;Username=postgres;Password=..."
```

They make a database of their own with a new name, and delete only that one afterwards.

On Windows, Smart App Control can block newly built programs: "An Application Control policy has blocked this file". Nothing is broken; use the results on GitHub.

---

## Questions for the owner

1. **Is there real student data in the current version?** If there is, or will be before the switch, copying it over becomes an extra step.
2. **Does "development program" mean what section B says?**
3. **Who does which step:** the owner with Claude, or the developer? Two people building the same part means one version is wasted.
4. **How will the owner try the new website (step 3)?** Smart App Control stops a newly built server from running on the owner's computer. The choices are an online test copy, or turning that protection off.
5. **Where will the server and the database run (before step 6)?** It costs money every month, someone must look after updates and backups, and the location must fit Saudi data protection law (PDPL).
6. **The first three questions in section 14.3 of the specification.** The fourth, where the one copy of the calculations should live, is now answered: in the server.
