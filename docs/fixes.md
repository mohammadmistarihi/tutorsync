# TutorSync — Review Findings and Fix List

Review of the AI Studio build, 28 November 2026.
Kotlin/Compose Android app + static web portal, both on Firestore. 72 files, ~13,500 lines.

Each numbered item below is written so it can be handed to Claude Code on its own. Work top to bottom — the order is by how much damage the problem does, not by how hard it is to fix.

Before starting any item, ask Claude Code to explain what it is going to change and why, and read the answer. Commit after each one.

---

## Status at handover (10 December 2026)

Every item below now has a **Status** line under its fix. This table is the summary. A commit is a saved change on GitHub; `git show <commit>` shows exactly what it changed. "Rules deployed" means the change to `firestore.rules` is live on the real database.

| # | Problem | Status | Commits |
|---|---|---|---|
| 1 | Correlation could never find a link | ✅ Done, both apps | `d811856` |
| 2 | Readiness rewarded skipping feedback | ✅ Done, both apps | `13d5593`, `8d37091` |
| 3 | "Needed on remaining" not bounded | ✅ Done, both apps | `b24201a` |
| 4 | Weights not checked | ✅ Done, both apps | `a3db2cf` |
| 5 | Web used the UTC date | ✅ Done | `69cdd5b` |
| 6 | Weak invite codes that never expired | ✅ Done, rules deployed | `3b3ab25`, `3503645`, `810d3d8`, `0adb5f5` |
| 7 | Teaching feedback guarded by obscurity | ✅ Done, rules deployed | `85ea6f2` |
| 8 | Feedback never reached a late supervisor | ✅ Done, rules deployed; phone check pending | `83ace37` |
| 9 | Own reschedule requests could be approved | ✅ Done, rules deployed; phone check pending | `227b53b` |
| 10 | Deleting a workspace left its data behind | ◐ Partly: apps cannot delete one; deletion by hand; server function later | `feea085` |
| 11 | `javascript:` links | ✅ Done | `6cba8a0` |
| 12 | Approving on the web did not move the session | ✅ Done, rules deployed; phone check pending | `03b2e25` |
| 13 | No push notifications | ⏳ Later phase | — |
| 14 | Offline claimed but not built | ◐ Partly: claims corrected; real offline saving later | `9a0c334` |
| 15 | Nothing could be deleted | ✅ Done, web portal | `f83e617`, `15bb44b`, `d96cf48`, `64243c2`, `57859de` |
| 16 | A score could not be cleared | ✅ Done, both apps | `bc3d9ef` |
| 17 | Rules tests could not run | ✅ Done (75 tests) | `3d2c752` |
| 18 | Member sync did not scale | ✅ Done, both apps | `cb4f847` |
| 19 | Calculations written twice | ⏳ Architecture; tests on both sides keep the copies matched | — |
| 20 | Errors thrown away silently | ✅ Done | `d422a4e` |
| 21 | Backdated times; client-written feedback totals | ✅ Done, rules deployed | `d509a06` |
| 22 | An account with no role treated as a student | ✅ Done on the web; Android later | `2d58a4a` |
| 23 | The report draft counted behaviour notes for the supervisor | ✅ Done, both apps | `59de543` |

Also done, outside the list: no two courses in the same semester may share a code or a title (`dfe5646`).

**Still open** (details under each item):
- **Group E** at the end of the list: items 24–33, found in the handover check (item 23 is done).
- 10: a server function to delete a workspace, so it no longer has to be done by hand.
- 13: notifications.
- 14: real offline saving.
- 15: the weekly plan's "last updated" time; a recycle bin (planned feature).
- 19: one copy of the calculations instead of two.
- 21: decide what the teacher sees in a month with only one feedback response.
- 22: the Android app still treats an account with no seat as a student.
- **Check on a real phone** (last section): four checks waiting until the app can run on a phone.

---

## Group A — Produces wrong answers

These are the dangerous ones. The app does not fail; it reports something confident and incorrect.

### 1. The behaviour/performance correlation can never detect a correlation

**Files:** `web/analytics.js` (`computeHonestCorrelation`), `app/src/main/java/com/example/data/model/TutorAnalytics.kt` (`computeHonestCorrelation`)

The function splits graded assessments into "during incident periods" and "clean periods", then compares the averages. But the test it uses to decide which bucket an assessment goes into never looks at the assessment — it asks a question about the whole dataset, so the answer is the same every time through the loop. One bucket always ends up empty, the gap is always zero, and the "Moderate link observed" branch is unreachable.

Verified by running it: grades falling from 93% to 29% alongside three logged incidents still returns *"Attendance does NOT predict grade drop here."* Perfect grades with the same three incidents return the identical verdict.

**Fix:** for each assessment, look at its own `date` and count the non-voided incidents whose `occurredAtMs` falls in a window before that date (14 days is what the code comment intends). Put the assessment in the "with incidents" bucket only if that count is above zero. Require a minimum of two assessments in *each* bucket before reporting any verdict, and say plainly when there isn't enough data instead of defaulting to "no link".

**Status (8 December 2026): done in both apps.** Each graded assessment is now compared with the non-voided incidents in the 14 days before its own date. At least two assessments are needed in each group; otherwise the verdict is "Not enough data to tell yet". A gap under 5 points is reported as "No clear link". Tested in `TutorAnalyticsTest.kt` and `web/analytics.test.js`.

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

**Status (8 December 2026): done in both apps.** A covered topic the student has not rated counts 0.5 (part A), and the course shows how many covered topics are still unrated (part B).

### 3. "What you need on the remaining assessments" is not bounded

**Files:** same two files, `requiredAverageOnRemaining`

With a 10% midterm at 70% weight and a 90% target, it reports **276.7%** with no indication the target is unreachable.

**Fix:** when the required average exceeds 100, show that the target is no longer attainable and give the highest still-reachable final grade instead. When it is below zero, say the target is already secured.

**Status (9 December 2026): done in both apps.** Above 100% the course shows "Out of reach" with the best final grade still possible; at 0% or below it shows "Secured".

### 4. No check that assessment weights add up

**Files:** same two files

The code uses `max(sum of weights, 100)`, which silently absorbs a typo — entering 10 instead of 100 produces plausible-looking but wrong standings.

**Fix:** show the current total of entered weights next to the course, and warn when it is not 100. Do not silently correct it.

**Status (10 December 2026): done in both apps.** The total of the entered weights is shown next to the course, with a warning when it is not 100% (rounding such as 33.3 + 33.3 + 33.4 counts as 100).

### 5. The web portal and the Android app disagree about today's date

**Files:** `web/app.js` (`todayIso`), `web/session-log.js` (lines ~26 and ~41), `TutorRepository.kt`

The web uses `new Date().toISOString().slice(0,10)`, which is the **UTC** date. Android uses `SimpleDateFormat` with the device's timezone, which is the **local** date. In Riyadh (UTC+3) these disagree every night between midnight and 3 AM — the web will date a record to the previous day.

`web/session-log.js` is inconsistent with itself: one helper parses a date-time as local, another combines a UTC date string with a local time.

**Fix:** write one local-date helper that builds the string from `getFullYear()`, `getMonth()`, `getDate()`, and use it everywhere in the web code. Never use `toISOString()` for a calendar date.

**Status (10 December 2026): done.** `web/dates.js` has one helper, `todayLocalIso()`, which builds the date from the device's own calendar; the web code uses it everywhere instead of `toISOString()`.

---

## Group B — Security and privacy

### 6. Invite codes are five characters, never expire, and are never consumed

**Files:** `firestore.rules` (`assignment_invites`), `TutorRepository.kt` (`generateInviteCode`, `redeemInviteCode`), `web/app.js`

Codes are a prefix plus five characters from a 32-letter alphabet — about 33 million possibilities. Any signed-in user may read any code, with no rate limit. Redeeming does not delete the invite and there is no expiry.

Worse: the rules do not require the invite at all to join. Claiming an empty student or supervisor seat only requires knowing the assignment ID, which the invite is the only way to discover. So the five-character code is the real password.

**Fix:** generate at least 10 random characters using a cryptographic random source (`SecureRandom` on Android, `crypto.getRandomValues` in the browser, not `Math.random`). Store an `expiresAt` on the invite and have the rules reject reads after it. Delete the invite document as part of redemption.

**Status (10 December 2026): done; rules deployed.** Codes are a prefix (`STU` or `SUP`) plus 10 characters from each app's secure random source. An invite expires after 7 days and is deleted when used, and the rules refuse to fill a seat without a valid, unexpired invite for that workspace. The teacher can replace a code at any time ("New code").

### 7. Confidential teaching feedback is protected only by unguessable document IDs

**Files:** `firestore.rules`, `teaching_feedback` block

The rules let the teacher rewrite `supervisorUid` and `memberUids` on a feedback document, and reading is granted to whoever `supervisorUid` names. A teacher who could point that field at himself could read feedback meant only for the supervisor. The only thing preventing it is that he cannot list the documents to learn their IDs.

This is the one piece of data the specification says the teacher must never see, and it is guarded by obscurity rather than by a rule.

**Fix:** in the `teaching_feedback` update rule, require that the incoming `supervisorUid` matches the supervisor recorded on the parent assignment document. Add a test that a teacher attempting this is rejected.

**Status (10 December 2026): done; rules deployed.** New feedback must name the workspace's real supervisor, and the teacher cannot change feedback at all. Tested, including the attack described above.

### 8. Teaching-feedback backfill queries a field the rules forbid

**File:** `web/app.js`, around line 233

When a supervisor joins late, the portal tries to backfill existing feedback records so the supervisor can see them — but queries by `teacherUid`, which the rules deny for this collection. The failure is swallowed by an empty `catch`, so feedback written before the supervisor joined stays invisible to him permanently, with no error shown anywhere.

**Fix:** this backfill cannot work from the teacher's client by design, and should not. Either have the student's client perform it, or stamp the supervisor onto feedback at write time. Remove the silent failure either way.

**Status (10 December 2026): done; rules deployed; not yet tried on a phone.** The teacher's backfill and its silent `catch` were removed. The student's app now adds a late-joining supervisor to the student's own earlier feedback (`catchUpFeedbackForSupervisor`), and the rules allow only that change.

### 9. Either party can approve their own reschedule request

**File:** `firestore.rules`, `reschedule_requests` update rule

The rule permits the teacher *or* the student to set any state, including `approved`. Neither client blocks it.

**Fix:** require that a move to `approved`, `declined`, or `counter_proposed` is made by someone who is **not** the `requesterUid`.

**Status (10 December 2026): done; rules deployed; not yet tried on a phone.** Whoever acted last (the requester, or whoever made the last counter-proposal, recorded in `lastActorUid`) cannot answer; the other person approves, declines or counter-proposes, and the supervisor cannot answer at all. Both apps hide the answer buttons from the person who must wait.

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

**Status (10 December 2026): done.** A material link is clickable only when it starts with `https://`; anything else is shown as plain text.

---

## Group C — Features that do not work as specified

### 12. Approving a reschedule on the web does not move the session

**Files:** `web/app.js` (approve/decline handlers, ~line 1848), `TutorRepository.kt` (`respondToRescheduleRequest`)

Android updates the planned session's date and time on approval. The web only flips the request's state to "approved" — the session stays where it was, and the student's alarm still fires at the old time. The web portal is the teacher's main surface.

Separately, the Android path performs two writes with no transaction, so a partial failure leaves a request marked approved against a session that never moved.

**Fix:** make the web do what Android does. Then convert both to a single batched write so the two documents cannot disagree.

**Status (10 December 2026): done; rules deployed; not yet tried on a phone.** On both apps, approving marks the request approved and moves the session to the agreed time (the counter-proposal if there is one) in one batched save. The rules let the student move a session only through a request he is approving in that same save.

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

**Status (10 December 2026): done.** `package.json` declares the test tools, and `npm.cmd run test:rules` starts the emulator and runs the suite. It now has 75 tests, including the write paths for fixes 6–10, 12, 15, 16, 18 and 21. Run them before every rules change; all must pass.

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

## Group E — Found in the handover check (10 December 2026)

A full check before handing the project over: all 75 rules tests, the 20 Android unit tests and the 16 calculation cases (run against both copies) pass, and no secrets, silent errors or unescaped page output were found. These are the problems it turned up. Item 23 has since been fixed; the others are open. Each is written, like the items above, so it can be handed to Claude Code on its own.

### 23. The semester report draft tells the supervisor how many behaviour notes there are

**Files:** `buildDescriptiveReportDraft` in `web/analytics.js` and `TutorAnalytics.kt`. The report is saved on the workspace (`descriptiveReportText`) and shown on the supervisor's Semester Deliverables tab (`renderSupervisorDeliverables` in `web/app.js`).

The Auto-Draft button writes a line such as *"Session notes logged: 3 positive observations, 5 exception notes."* If the teacher saves the draft as it is, the supervisor can read that line, although behaviour notes must never be visible to the supervisor (specification, section 6; CLAUDE.md). Only the counts go, not the notes themselves, but how many concern notes a student has is exactly what that rule protects. The specification's own idea for an AI-drafted report (section 9) also lists behaviour notes as a source, so the two parts of the specification disagree.

**Fix:** remove the behaviour-notes line from the draft in both copies of the calculations, unless the owner decides the report may mention them. The teacher can still write anything by hand.

**Status (10 December 2026): done in both apps.** The owner decided that the draft may not mention behaviour notes. The line counting them is gone, and the report-drafting code is no longer given the notes at all, so it cannot mention them by accident later. Section 2 of the draft is now headed "2. COMPREHENSION". A report saved before the fix keeps its old line until the teacher deletes it. Tested in `TutorAnalyticsTest.kt` and `web/analytics.test.js`.

### 24. The comprehension check can use an old rating instead of the latest

**Files:** `web/analytics.js` and `TutorAnalytics.kt` (`computeCourseStandings`, the `latestCompByTopic` lookup)

When an assessment scores under 70%, the app looks up how the student rated each topic it covered, and warns "may be overestimating" (rated Understood) or "revisit" (rated Unclear). It is meant to use the latest rating, but it keeps whichever rating comes last in the list, and neither app sorts that list. Firestore returns records in document-ID order, which is effectively random.

Shown by running it: the same two ratings of one topic, an older "Unclear" and a newer "Understood", give opposite warnings depending only on their order.

**Fix:** for each topic, use the rating with the newest `createdAt`. Make the same change in both files (the calculations exist twice), and add a test to `TutorAnalyticsTest.kt` and `web/analytics.test.js` that gives the same answer whichever order the ratings come in.

### 25. The web portal cannot ask to move a session or counter-propose

**Files:** `web/app.js` (Reschedule tab); compare `createRescheduleRequest` in `TutorRepository.kt` and the request dialog in `FeedbackAndScheduleScreen.kt`

On Android, the teacher and the student can ask to move a session. On the web nobody can: the web can only approve or decline a request, and cannot counter-propose another time either (Android can). The specification says either party may start a request (5.6) and that no teacher feature may exist only in the app (section 3).

**Fix:** add an "ask to move a session" form to the web that writes the request exactly as `createRescheduleRequest` does, and a counter-proposal (date, time, note) next to Approve and Decline, written as `respondToRescheduleRequest` does. The database rules already allow both.

### 26. On the web, a session's start time cannot be corrected

**Files:** `web/session-log.js` (the history list's duration buttons); compare the timestamp dialog in `PlanAndTodayScreen.kt`

The specification says timestamps must be editable after the fact (5.2). The web can only change a saved session's length (its end time). Android can also move its start time ("Adjust start by minutes").

**Fix:** add a start-time correction to the web history list, like Android's.

### 27. Escalation evidence ignores ageing and leaves out when the student was spoken to

**Files:** `web/app.js` (`form-escalation`), `FeedbackAndScheduleScreen.kt` (escalation dialog)

- Both apps attach every incident that is not voided, including ones older than the ageing window. The specification says old incidents stop counting ("a rough patch in October should not follow the student into December", 5.4).
- The specification says the case includes "the date he was spoken to". Both apps attach the check-in's note but not its date.
- The web attaches the note of an arbitrary check-in, because its list is not sorted (see 30). Android uses the latest.

**Fix:** the owner decides whether incidents older than the ageing window belong in the evidence (the specification suggests not). Attach the date and note of the latest check-in. Same change in both apps.

### 28. The supervisor can read check-ins without an escalation — decision needed

**Files:** `firestore.rules` (`check_ins`); the member lists written by both apps (`form-checkin` in `web/app.js`, `logCheckIn` in `TutorRepository.kt`) and the member sync (fix 18)

Check-ins (the teacher's note that he spoke to the student about a pattern) are visible to the teacher and the supervisor. The visibility matrix (specification, section 6) does not mention check-ins. Incidents are teacher and student only and reach the supervisor only through an escalation, but a check-in already tells the supervisor that a pattern exists.

**Fix:** the owner decides who should see check-ins before an escalation. If that changes, update the rules, both apps' member lists and the member sync, add tests, and deploy.

### 29. No test locks in that incidents are hidden from the supervisor

**File:** `firestore.test.js`

The rules do hide incidents from the supervisor, but the "Visibility matrix" test covers behaviour notes, escalations and teaching feedback only. A later change could expose incidents without any test failing.

**Fix:** add tests that the supervisor cannot list or read incidents (and check-ins, once 28 is decided). This protects the visibility model during any rewrite.

### 30. The web shows several lists in random order

**File:** `web/app.js`

Firestore returns records in document-ID order, which is effectively random, unless the app sorts them. The web shows behaviour notes, incidents, escalations, teaching feedback and monthly summaries unsorted; Android sorts them newest first. For the same reason, a new check-in's "related incidents" (`form-checkin`) are the first five in that random order, not the latest five.

**Fix:** sort newest first before showing or picking, as Android does (by `occurredAtMs`, or `createdAt` where there is no occurred time).

### 31. A new member sees older records only after the teacher next opens the workspace

**Files:** `syncMemberUidsAcrossAssignment` in `web/app.js` and `TutorRepository.kt`

Who may see a record is stored on the record itself (`memberUids`). When a student or supervisor joins, only the teacher's app may add them to the existing records, and it does so each time the teacher opens the workspace. Until then, the new member sees the workspace but not its earlier courses, plans or sessions.

**Fix:** for now, after someone joins, the teacher opens the workspace once (web or phone). Longer term: a server function that runs when someone joins.

### 32. Housekeeping

- `README.md` was AI Studio's template and wrong for this project (it asked for a Gemini key the app does not use). Replaced at handover; the original is kept in `docs/ai-studio-original-readme.md`.
- `.env.example` and `metadata.json` are AI Studio leftovers that mention Gemini. The app does not use Gemini. Kept; harmless.
- `firebase-blueprint.json` is AI Studio's original data model and is out of date: it lacks `expiresAt` (invites, fix 6), `joinInviteCode` (workspaces, fix 6), `lastActorUid` (reschedule requests, fix 9) and `rescheduleRequestId` (planned sessions, fix 12). The rules are the source of truth; `docs/data-model.md` describes the current model.
- The web portal has never been published online. `firebase.json` is set up to publish `web/` with Firebase Hosting, and the Android app has an "Open Hosted Web Portal" button (Reports tab, `DeliverablesAndSettingsScreen.kt`) that opens https://gen-lang-client-0140437376.web.app, but that address shows "not found" (checked 10 December 2026). Either publish the portal (`npx.cmd firebase deploy --only hosting --project gen-lang-client-0140437376`; the owner decides when it goes on the internet) or hide the button until it is.
- There are no Gradle wrapper scripts (`gradlew`, `gradlew.bat`), so the Android app is built from Android Studio. Adding them (for the same Gradle version, 9.3.1) would allow command-line builds and automatic checks on GitHub.
- The web calculations had no tests of their own. `web/analytics.test.js`, added at handover, runs the same cases as `TutorAnalyticsTest.kt` (`npm.cmd run test:analytics`).
- Two tiny differences between the calculation copies: the comprehension warning puts the topic name in "double" quotes on the web and 'single' quotes on Android, and a course target grade of 0 is treated as 90 on the web but as 0 on Android.

### 33. Member sync can fail completely in a workspace with study logs

**Files:** `firestore.rules` (`study_logs`); `syncMemberUidsAcrossAssignment` in `web/app.js` and `TutorRepository.kt`

Both apps' member sync (fix 18) includes `study_logs`, but the rules allow no updates to study logs. Firestore saves a batch all or nothing, so one study log that needs a new member list makes its whole batch of up to 400 updates fail, and none of the other records in that batch get the new member either. Study logs exist only in solo mode, so this hits a workspace that is or was solo when its member list changes, for example when a supervisor joins.

A second difference makes it worse. Where the teacher also holds the student seat (solo mode, or "Preview Student view too"), the web builds member lists with that person twice and Android with that person once (`.distinct()`). Each app then sees the other's records as out of date and rewrites them whenever it opens the workspace. In a solo workspace with study logs, every web sync therefore fails (a red error in the console).

The 75 rules tests have no study-log cases. Found while writing `docs/data-model.md`, just after the handover check.

**Fix:** either let the teacher update a study log's member fields in the rules (as for the other collections: only `studentUid`, `supervisorUid` and `memberUids`, with a test), or take `study_logs` out of both sync lists. Make the web remove duplicates from member lists, as Android does.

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
