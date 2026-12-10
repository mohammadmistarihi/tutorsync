# TutorSync — Review Findings and Fix List

Review of the AI Studio build, 28 November 2026.
Kotlin/Compose Android app + static web portal, both on Firestore. 72 files, ~13,500 lines.

Each numbered item below is written so it can be handed to Claude Code on its own. Work top to bottom — the order is by how much damage the problem does, not by how hard it is to fix.

Before starting any item, ask Claude Code to explain what it is going to change and why, and read the answer. Commit after each one.

---

## Group A — Produces wrong answers

These are the dangerous ones. The app does not fail; it reports something confident and incorrect.

### 1. The behaviour/performance correlation can never detect a correlation

**Files:** `web/analytics.js` (`computeHonestCorrelation`), `app/src/main/java/com/example/data/model/TutorAnalytics.kt` (`computeHonestCorrelation`)

The function splits graded assessments into "during incident periods" and "clean periods", then compares the averages. But the test it uses to decide which bucket an assessment goes into never looks at the assessment — it asks a question about the whole dataset, so the answer is the same every time through the loop. One bucket always ends up empty, the gap is always zero, and the "Moderate link observed" branch is unreachable.

Verified by running it: grades falling from 93% to 29% alongside three logged incidents still returns *"Attendance does NOT predict grade drop here."* Perfect grades with the same three incidents return the identical verdict.

**Fix:** for each assessment, look at its own `date` and count the non-voided incidents whose `occurredAtMs` falls in a window before that date (14 days is what the code comment intends). Put the assessment in the "with incidents" bucket only if that count is above zero. Require a minimum of two assessments in *each* bucket before reporting any verdict, and say plainly when there isn't enough data instead of defaulting to "no link".

### 2. Exam readiness rewards the student for not giving feedback

**Files:** same two files, `computeCourseStandings`

Weights for a covered topic: understood 1.0, partial 0.6, unclear 0.25, **not yet rated 0.75**. So an unrated topic counts for more than one the student honestly rated "partial".

| Student's rating | Readiness for one covered topic |
|---|---|
| (not rated) | 75% |
| Understood | 100% |
| Partial | 60% |
| Unclear | 25% |

Readiness goes *down* when the student tells the truth. A student who stops responding looks better prepared than one who flags what he is unsure about.

**Fix:** drop the unrated weight to 0.5 or lower — it must sit at or below "partial". Better: report readiness as two numbers, "covered and rated" versus "covered but unrated", so unrated material is visible rather than silently scored.

### 3. "What you need on the remaining assessments" is not bounded

**Files:** same two files, `requiredAverageOnRemaining`

With a 10% midterm at 70% weight and a 90% target, it reports **276.7%** with no indication the target is unreachable.

**Fix:** when the required average exceeds 100, show that the target is no longer attainable and give the highest still-reachable final grade instead. When it is below zero, say the target is already secured.

### 4. No check that assessment weights add up

**Files:** same two files

The code uses `max(sum of weights, 100)`, which silently absorbs a typo — entering 10 instead of 100 produces plausible-looking but wrong standings.

**Fix:** show the current total of entered weights next to the course, and warn when it is not 100. Do not silently correct it.

### 5. The web portal and the Android app disagree about today's date

**Files:** `web/app.js` (`todayIso`), `web/session-log.js` (lines ~26 and ~41), `TutorRepository.kt`

The web uses `new Date().toISOString().slice(0,10)`, which is the **UTC** date. Android uses `SimpleDateFormat` with the device's timezone, which is the **local** date. In Riyadh (UTC+3) these disagree every night between midnight and 3 AM — the web will date a record to the previous day.

`web/session-log.js` is inconsistent with itself: one helper parses a date-time as local, another combines a UTC date string with a local time.

**Fix:** write one local-date helper that builds the string from `getFullYear()`, `getMonth()`, `getDate()`, and use it everywhere in the web code. Never use `toISOString()` for a calendar date.

---

## Group B — Security and privacy

### 6. Invite codes are five characters, never expire, and are never consumed

**Files:** `firestore.rules` (`assignment_invites`), `TutorRepository.kt` (`generateInviteCode`, `redeemInviteCode`), `web/app.js`

Codes are a prefix plus five characters from a 32-letter alphabet — about 33 million possibilities. Any signed-in user may read any code, with no rate limit. Redeeming does not delete the invite and there is no expiry.

Worse: the rules do not require the invite at all to join. Claiming an empty student or supervisor seat only requires knowing the assignment ID, which the invite is the only way to discover. So the five-character code is the real password.

**Fix:** generate at least 10 random characters using a cryptographic random source (`SecureRandom` on Android, `crypto.getRandomValues` in the browser, not `Math.random`). Store an `expiresAt` on the invite and have the rules reject reads after it. Delete the invite document as part of redemption.

### 7. Confidential teaching feedback is protected only by unguessable document IDs

**Files:** `firestore.rules`, `teaching_feedback` block

The rules let the teacher rewrite `supervisorUid` and `memberUids` on a feedback document, and reading is granted to whoever `supervisorUid` names. A teacher who could point that field at himself could read feedback meant only for the supervisor. The only thing preventing it is that he cannot list the documents to learn their IDs.

This is the one piece of data the specification says the teacher must never see, and it is guarded by obscurity rather than by a rule.

**Fix:** in the `teaching_feedback` update rule, require that the incoming `supervisorUid` matches the supervisor recorded on the parent assignment document. Add a test that a teacher attempting this is rejected.

### 8. Teaching-feedback backfill queries a field the rules forbid

**File:** `web/app.js`, around line 233

When a supervisor joins late, the portal tries to backfill existing feedback records so the supervisor can see them — but queries by `teacherUid`, which the rules deny for this collection. The failure is swallowed by an empty `catch`, so feedback written before the supervisor joined stays invisible to him permanently, with no error shown anywhere.

**Fix:** this backfill cannot work from the teacher's client by design, and should not. Either have the student's client perform it, or stamp the supervisor onto feedback at write time. Remove the silent failure either way.

### 9. Either party can approve their own reschedule request

**File:** `firestore.rules`, `reschedule_requests` update rule

The rule permits the teacher *or* the student to set any state, including `approved`. Neither client blocks it.

**Fix:** require that a move to `approved`, `declined`, or `counter_proposed` is made by someone who is **not** the `requesterUid`.

### 10. Deleting an assignment leaves all of its data behind

**File:** `firestore.rules`

Firestore does not cascade deletes. Removing an assignment orphans every course, session record, behaviour note and feedback entry underneath it, permanently.

The specification flags Saudi PDPL compliance — under that, a deletion request has to actually delete the data.

**Fix:** this needs a server-side function, which is a later phase. For now, record it as a known gap and do not offer a delete button that implies the data is gone.

**Status (10 December 2026): partly done, known gap remains.** The database rules now forbid any app from deleting a workspace record, so nothing can half-delete one. A real deletion request is handled by hand with the Firebase tool, which deletes the workspace and everything under it — the steps are in `CLAUDE.md`, "Fully delete a workspace". Still to do in a later phase: a server function so deletion does not depend on doing it by hand, and possibly an Archive button (the `archived` status already exists).

### 11. A Drive link starting with `javascript:` would execute

**File:** `web/app.js`, around lines 1188 and 1496

Links are escaped for HTML but the URL scheme is not checked.

**Fix:** before rendering, confirm the URL begins with `https://`; otherwise show it as plain text.

---

## Group C — Features that do not work as specified

### 12. Approving a reschedule on the web does not move the session

**Files:** `web/app.js` (approve/decline handlers, ~line 1848), `TutorRepository.kt` (`respondToRescheduleRequest`)

Android updates the planned session's date and time on approval. The web only flips the request's state to "approved" — the session stays where it was, and the student's alarm still fires at the old time. The web portal is the teacher's main surface.

Separately, the Android path performs two writes with no transaction, so a partial failure leaves a request marked approved against a session that never moved.

**Fix:** make the web do what Android does. Then convert both to a single batched write so the two documents cannot disagree.

### 13. There are no push notifications anywhere

**Files:** none — Firebase Cloud Messaging is not used in the project

The alarm only exists if the student opens the Android app after the plan is published. There is no notice when a plan is published, when a reschedule is answered, or when session feedback is waiting.

The specification's reasoning for building a native app at all rests on notification-driven student contact. That part is not built.

**Fix:** a later phase, but note it now — it changes what the student app is for. Until it exists, the alarm is only as reliable as the student's habit of opening the app.

### 14. Offline-first is claimed in the interface but not implemented

**Files:** `TutorRepository.kt` throughout, `TutorViewModel.kt`

The interface says *"Works offline — requests queue automatically until synced"* and *"device timestamp recorded, works offline-first"*. Every write waits for the server to acknowledge before reporting success. Offline, the write does land in the local cache and listeners update, but the confirmation never comes and genuine failures are never surfaced — several screens will look stuck.

**Fix:** do not await the write result for confirmation. Treat the local write as success, show the queued state from Firestore's pending-writes metadata, and surface errors separately. Alternatively, remove the offline claims from the interface until this is true.

**Status (10 December 2026): claims corrected, real offline saving still to do.** The two screens that overstated it (Reschedule, sign-in) now say what is true: reading works without signal (the app keeps a copy of the data, and alarms are set on the phone), but saves wait for the server. Still to do, once the app can be tried on a real phone with the signal off: stop waiting for the server on each save (52 places in `TutorRepository.kt`), show the queued state, and report errors separately.

### 15. Nothing can ever be deleted

**Files:** both clients

The rules grant delete permission on every collection but neither client ever calls delete. A mistyped course, a duplicate assessment, or a session started by accident is permanent.

**Fix:** add delete for courses, topics, assessments, planned sessions and materials, with a confirmation step. Session records should keep the existing void/flag approach rather than being deleted outright.

**Status (10 December 2026): done, web portal only** (the web is the teacher's complete tool; the Android teacher app is deliberately small).
- Done: material links and assessments (15a); courses and topics (15b). Deleting works like deleting a folder: after a warning that names everything, a course goes with its topics, assessments (and their grades) and material links, and a topic is taken off any assessment or planned session that lists it — all in one save. Session history blocks a delete, because reports are built from it: session records, the student's comprehension ratings and study logs. A course's planned sessions also block it (they carry the student's alarms).
- Done: planned sessions (15c), only ones that have not started and have no open reschedule request. Answered requests stay as the record of what was agreed; attached material links stay with their course. The Android app removes the student's alarm for a deleted session.
- Found along the way, still to do: adding or deleting a session does not update the weekly plan's "last updated" time, which the specification uses to show the student that the plan changed (section 5.1).

**Planned feature, after the fix list: a recycle bin.** Instead of deleting at once, items would be marked as in the bin, with a Recycle Bin tab to restore them or delete them for good. Every screen in both apps and both copies of the calculations (`web/analytics.js`, `TutorAnalytics.kt`) would have to hide binned items, and the bin must empty itself after 30 days, because under PDPL binned data is still stored data.

### 16. A score, once entered, cannot be cleared

**Files:** both clients, assessment score handling

Both clients only ever write a number. Writing `null` would be rejected by the rules as written.

**Fix:** allow clearing a score — have the client remove the field and adjust the rule to accept its absence.

**Status (10 December 2026): done.** The rules already accepted a missing score, so no rules change was needed. Web: emptying a score box and saving clears that grade after a confirmation. Android: the grade box has a Clear grade button. Both calculation files already treat a missing score as not graded yet.

---

## Group D — Will bite later

### 17. The rules tests cannot be run

**File:** `firestore.test.js`, and the missing `package.json`

The project ships a 486-line test suite covering the confidentiality matrix — the most valuable thing in the repository — but there is no `package.json`, no declared dependency on `@firebase/rules-unit-testing`, and no way to start the emulator. The tests are inert.

They also only test *reads*. The write path in item 7 is untested, which is why that hole exists.

**Fix:** add a `package.json` with the test dependency and a script that starts the Firestore emulator and runs the suite. Then add a failing test for item 7 and fix the rule until it passes. Run these before every rules change.

### 18. Member synchronisation does not scale

**Files:** `TutorRepository.kt` (`syncMemberUidsAcrossAssignment`), `web/app.js` (same function)

Android updates documents one at a time across fifteen collections, waiting for each. The web batches but does not split into chunks — Firestore rejects batches above 500 operations, so this will start throwing once there is a semester of data.

**Fix:** batch on Android too, and split both into chunks of 400.

**Status (10 December 2026): done.** Both apps collect the member-list updates and save them in batches of up to 400, one after another. The sync is safe to repeat, so if one batch fails, the next time the teacher opens the workspace finishes the job; the web now shows such a failure as an error in the console.

### 19. The same logic is written twice, in two languages

**Files:** `web/analytics.js` and `TutorAnalytics.kt`

Every calculation exists in both Kotlin and JavaScript. This is why items 1 and 2 appear in both places identically, and why item 12 diverged — one side was fixed and the other was not.

**Fix:** no quick fix; it is a consequence of the architecture. For now, treat every analytics change as two changes and check both. When you next restructure, consider moving the calculations server-side so there is one copy.

### 20. Errors are discarded silently

**Files:** `web/app.js` (five empty `catch` blocks), `web/session-log.js` (one)

Item 8 was invisible because of one of these.

**Fix:** log the error to the console in every one, with a note of what was being attempted.

**Status (10 December 2026): done.** Five were left (fix 8 had already removed one). The three in member sync now log a red error naming the kind of record that could not be read; the two harmless ones (stopping a live update, keeping the cursor in the search box) log a yellow warning. The Android app had none.

### 21. Timestamps can be backdated, and feedback aggregates are client-written

**File:** `firestore.rules`

`createdAt` and `updatedAt` are supplied by the client and only checked as "not in the future". The monthly teaching-feedback aggregates are written by the client, and the teacher is allowed to write his own.

**Fix:** require `request.time` exactly for `createdAt` on creation. Move the aggregate calculation server-side when server functions arrive; until then, treat the teacher's monthly feedback view as advisory.

**Status (10 December 2026): done.** On every create, `createdAt` must now be the server's own time (both apps already sent it that way, so they did not change). Times people may correct, such as when a session started, are separate fields and stay editable. The monthly teaching-feedback summary can now be written only by the student's app: a month starts with one response, and each later save adds exactly one response with ratings of 1–5. The teacher can only update its member list (member sync, fix 18). Moving the calculation to a server function is still the long-term answer.

**Found along the way, for a decision later: a month with one response shows that session's rating.** The teacher's monthly view is meant to have no per-session attribution (specification 5.5), but when a month has a single response, its "average" is exactly how that one session was rated. A possible fix: show the teacher a month only once it has, say, 3 or more responses.

### 22. A user with no role is treated as a student

**File:** `web/app.js`, `availableRoles`

The fallback returns `["student"]`. The database rules would block the data anyway, but the fallback hides misconfiguration rather than showing it.

**Fix:** return an empty list and display "you do not have access to this assignment".

**Status (10 December 2026): done on the web; Android still to do.** The web portal now shows "You do not have access to this workspace", keeping the workspace picker, New / Join and Sign out. The Android app (`TutorViewModel.kt`, where the role list is built) still falls back to student; its error screen has no way to switch workspace, so doing it there needs a small redesign of that screen first.

---

## What is working well

Worth recording so it does not get discarded in a rewrite.

- **The visibility model is sound.** Every record carries a `memberUids` list; behaviour notes list only teacher and student, teaching feedback only student and supervisor, escalations only teacher and supervisor. The rules enforce it and every query filters by it correctly — which Firestore requires and which is easy to get wrong.
- **The incident logic matches the specification**: 15-minute threshold, parent mode excluded from lateness entirely, student reason starting as "pending", recent-late count shown to the teacher at the moment of tapping Late.
- **The note categories are exactly as specified**, positives included.
- **The threshold nudge is correctly gated** — teacher only, never in parent mode.
- **The alarm implementation is competent**: checks for exact-alarm permission, falls back cleanly when denied, reschedules after reboot, uses an alarm-category channel that bypasses Do Not Disturb, fires a full-screen intent over the lock screen.
- **Output is escaped consistently** in the web portal.
- **No secrets were committed.** The Firebase key in `google-services.json` is public by design, though it should be restricted in the Google Cloud console.

The data model here is better than the one in the specification. Whatever happens to this code, that is worth keeping.

---

## Check on a real phone

Some fixes are proven by the database-rules tests but have never been tried end to end, because the Android app cannot run on a phone yet (it needs a `debug.keystore`). Do these the first time it does, with three Google accounts: teacher, student, supervisor.

- [ ] **Fix 8 — feedback reaches a late supervisor.** Create a Teacher–Student workspace; the student joins; the student fills in a post-session form, including teaching feedback. Only then does the supervisor join. The student opens the app once. The supervisor should now see that feedback; the teacher must not.
- [ ] **Fix 9 / 12 — reschedule from the student's side.** The student asks to move a session. On the student's phone the request shows no Approve button. The teacher approves (web or phone): the session's date and time change at once, and the student's alarm follows the new time.
- [ ] **Fix 12 — the teacher asks, the student approves.** The teacher asks to move a session; the student approves on the phone. The session moves. Also try a counter-proposal: the session moves to the counter date.
- [ ] **Fix 21 — teaching feedback still saves.** The student fills in two post-session forms in the same month, with teaching feedback. Both save without an error; the teacher's monthly view shows 2 responses; the supervisor sees both individual ratings.
