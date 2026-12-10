# TutorSync feature checklist

Everything the two apps do at the handover (10 December 2026, Git tag `handover-2026-12-10`), by role. Use it as the checklist for a rebuild: each line should work in the new version, unless the owner has agreed to drop it.

✅ available · — not available · the last column gives the screen and any note. Item numbers refer to `docs/fixes.md`.

The specification's rule (section 3): **the web is complete for the teacher and the supervisor; the phone app is a subset.** A teacher feature that exists only in the app is a gap, marked ⚠.

---

## Everyone

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Sign in with Google | ✅ | ✅ | The web works only on `localhost` or an address added to Firebase sign-in's authorised domains |
| Create a workspace: title, mode (teacher–student, solo or parent), student's name, "Preview Student view too" (the teacher also takes the student seat) | ✅ | ✅ | Web: sidebar, New / Join. Android: onboarding, Reports tab |
| Join with an invite code | ✅ | ✅ | Codes expire after 7 days and work once (fix 6) |
| Switch workspace | ✅ | ✅ | |
| Switch role when holding two seats | ✅ | ✅ | |
| "You do not have access" for an account with no seat | ✅ | — | Android still treats it as a student (fix 22) |
| Live updates: a change on one device appears on the others | ✅ | ✅ | Firestore live listeners |
| Read without signal | ✅ | ✅ | Both keep a copy of the data (the web in the browser, once the page has loaded). Saving waits for the server (fix 14) |
| Sign out | ✅ | ✅ | |

---

## Teacher

### Today and sessions

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Start a session: On time / Late / Delay on my end, showing the recent late count when Late is chosen | ✅ | ✅ | Web: Today & Sessions. Android: Plan tab. Lateness under 15 minutes is not stored as an incident |
| Stop, then the post-session log: courses, topics, method, "Anything to note?" (behaviour note: category and comment) | ✅ | ✅ | 15+ minutes late creates an incident, except in parent mode |
| Record a whole session afterwards: date, times, attendance, method, progress, notes, optional incident | ✅ | — | Web: Session Log. The specification requires this on the web (section 3) |
| Session history | ✅ | ✅ | |
| Correct a session's length | ✅ | ✅ | |
| Correct a session's start time | ⚠ — | ✅ | Item 26 |
| Add a behaviour note to a past session | ✅ | — | Web: Session Log, "+ Note" |
| Pattern nudge when an incident threshold is crossed, teacher only | ✅ | ✅ | Never in parent mode |

### Weekly plan

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Write the week's plan: title, week start, change summary | ✅ | ✅ | Web: Weekly Plan |
| Save as draft, or publish to the student | ✅ | ✅ | Android's button says "Publish & Notify", but no notification is sent (fix 13) |
| Plan version history | ✅ | ✅ | |
| Add a session: date, time, duration, courses, topics, type, alarm | ✅ | ✅ | No conflict checks, by design (specification 5.1) |
| Delete a session that has not started and has no open request | ✅ | — | Fix 15 |

### Courses and grades

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Add a course: title, code, instructor, semester, schedule, target grade | ✅ | ✅ | No two courses in one semester may share a code or a title |
| Add a topic or chapter: order, examinable or not | ✅ | ✅ | |
| Add an assessment: type, date, weight, maximum score, covered topics | ✅ | ✅ | |
| Enter many grades at once in a table | ✅ | — | Web: Courses & Bulk Grades |
| Enter one grade | ✅ | ✅ | |
| Clear a grade | ✅ | ✅ | Web: empty the box and save. Android: Clear grade (fix 16) |
| Delete a course, topic or assessment, after a warning naming everything that goes with it | ✅ | — | Blocked where session history exists (fix 15) |
| Course standing: weighted average so far; what is needed on the rest, or Out of reach / Secured; exam readiness; unrated topics; weights total with warning | ✅ | ✅ | Fixes 2–4. The same calculations exist in both apps (fix 19) |
| Comprehension check: low scores on topics the student rated Understood or Unclear | ✅ | ✅ | Can use an old rating (item 24) |
| Honest correlation check: attendance against grades | ✅ | ✅ | Fix 1 |

### Materials and the course file

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Attach a Google Drive link to one of the four course-file folders | ✅ | ✅ | Web: 4-Folder Drive Files. Only `https://` links are clickable (fix 11) |
| Course-file completeness: how many of the four folders have a link | ✅ | ✅ | |
| Delete a link | ✅ | — | |

### Reschedule requests

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Ask to move a session | ⚠ — | ✅ | Item 25 |
| Approve or decline the student's request | ✅ | ✅ | Web: Today & Sessions, Reschedule Queue |
| Counter-propose another time | ⚠ — | ✅ | Item 25 |
| Approving moves the session to the agreed time, in one save | ✅ | ✅ | Fix 12. Whoever acted last cannot answer (fix 9) |

### Behaviour, incidents and escalations (not in solo mode)

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Behaviour notes for each session | ✅ | ✅ | Web: Behavior & Escalations. Android: Feedback tab |
| Incidents with the student's stated reason; void and restore | ✅ | ✅ | |
| Log a check-in ("I spoke to the student") | ✅ | ✅ | |
| Escalate to the supervisor with assembled evidence | ✅ | ✅ | Evidence ignores ageing and lacks the check-in date (item 27) |
| Monthly teaching-feedback averages, never individual ratings | ✅ | ✅ | A month with one response shows that rating (fix 21) |

### Reports and settings

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Semester descriptive report: Auto-Draft, edit, status, save | ✅ | ✅ | The supervisor can read the saved report, so the draft never mentions behaviour notes (fix 23) |
| Print the report or save it as PDF | ✅ | — | |
| Incident thresholds and ageing window | ✅ | ✅ | Defaults: 3 late starts in 2 weeks, 2 no-shows in 4 weeks, ageing 7 weeks |
| Invite codes for the student and supervisor; New code | ✅ | ✅ | |

---

## Student (teacher–student and parent modes)

The phone app is the student's product; the web view is a minimal read-only one (specification, section 3).

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| See the published plan | ✅ | ✅ | Drafts stay hidden from the student |
| Session alarms: full-screen, set on the phone, survive a restart; test alarm | — | ✅ | Android: Plan tab. Needs the exact-alarm permission |
| "Waiting for session details" while the teacher finishes the log | — | ✅ | |
| Post-session reflection: how well each topic landed, plus any flagged issue | — | ✅ | Android: Feedback tab. Goes to the teacher |
| Confidential teaching evaluation: pace, clarity, method, delivery (1–5) and a comment | — | ✅ | Goes to the supervisor, never the teacher |
| State the reason for an incident | — | ✅ | Part of the reflection form |
| Read the teacher's behaviour notes, shown after the reflection | — | ✅ | |
| Own attendance record: dates and own reasons, on request | — | ✅ | Android: Feedback tab, Attendance |
| Ask to move a session; answer the teacher's requests | — | ✅ | |
| Courses, grades, standing and materials | ✅ | ✅ | Web: Materials & Grades |
| Add a link to submitted work | — | ✅ | |
| Share earlier feedback with a supervisor who joined late | — | ✅ | Automatic, when the student opens the app (fix 8) |

---

## Supervisor

| Feature | Web | Android | Where, notes |
|---|---|---|---|
| Escalation inbox: read the evidence, set the status, respond | ✅ | ✅ | Web: Escalation Inbox. Android: Reports tab |
| Academic progress: standings and the correlation check | ✅ | ✅ | |
| Semester deliverables: the report and course-file completeness | ✅ | ✅ | |
| Confidential teaching feedback, each rating | ✅ | ✅ | |
| Behaviour notes, incidents | — | — | Never, by design. Incidents arrive only inside an escalation |

---

## Modes

| Feature | Web | Android | Notes |
|---|---|---|---|
| **Solo:** the student holds the teacher's seat and plans, logs and grades alone | ✅ | ✅ | No Behavior & Escalations tab |
| **Solo:** "Did you study today?", one tap per course, with a count of days logged | — | ✅ | Android: Plan tab |
| **Parent:** no supervisor seat, no lateness incidents, positive notes only | ✅ | ✅ | Specification, section 8 |

---

## Behaviour that must survive a rebuild

None of this shows as a button, and all of it is easy to lose:

- **The visibility model:** who sees what is stored on each record and enforced by the database rules. See `docs/data-model.md`. The 75 rules tests (`npm.cmd run test:rules`) must keep passing. The semester report, which the supervisor reads, never draws on behaviour notes (fix 23).
- **The calculations:** the numbers must not change. `npm.cmd run test:analytics` (web) and `TutorAnalyticsTest.kt` (Android) hold both copies to the same answers. The rules are in the specification, section 14.1.
- **Times:** calendar dates are the device's own date (never UTC). `createdAt` is the server's time. Session start and end can be corrected.
- **Saves that must go together:** joining with an invite; approving a reschedule; deleting a course or topic (`docs/data-model.md`).
- **History is kept:** session records are never deleted, and incidents are voided rather than deleted.
- **No silent errors:** a failed save or read is shown or logged, never swallowed (fix 20).
- **Safe output:** text typed by users is always escaped on the web, and links open only if they start with `https://`.

---

## In the specification but not built

| Feature | Specification | Item |
|---|---|---|
| Notifications: new plan, changed plan, reschedule answers | 5.1, 5.4, 5.6 | 13 |
| Saving without signal | 5.9 | 14 |
| "Last updated" changes when a session is added or deleted | 5.1 | 15 |
| Recycle bin, emptied after 30 days | — (decided December 2026) | 15 |
| Server functions: workspace deletion, one copy of the calculations | 11 | 10, 19 |
| Drive folders created automatically | 5.8 | — |
| Web portal published on the internet | 13 (Phase 0) | 32 |
| Consent step and retention limits (PDPL) | 11 | — |
| AI features: syllabus scanner, report drafting, suggestions | 9 | — |
