# Private Tutoring Management App — Product Specification

**Version:** 0.1 (concept spec)
**Date:** September 2026
**Author:** M.
**Build status:** sections 1–13 are the original concept specification. Section 14, added in December 2026, records the decisions made while building and where the build differs.

---

## 1. Purpose

A system that organizes the working relationship between a private tutor and a student, with supervisor oversight.

The goal is not note-taking. The goal is **data that improves student performance**: capturing what happens in each session so that planning, revision, and intervention are driven by evidence rather than memory.

Three outputs justify the whole system:

1. **Next week's plan**, shaped by what the student did and didn't understand.
2. **Exam readiness**, measured as material covered against material examinable, weighted by confidence.
3. **Semester deliverables** — the descriptive report and the course file — assembled from data already captured rather than written from scratch.

Anything that does not feed one of these three is optional.

---

## 2. Users and roles

### Teacher (primary operator)
Runs sessions, plans the week, uploads materials, records grades, writes notes, and prepares semester deliverables. Everything in the system is entered or triggered by the teacher.

### Student
Receives the plan, gets alarms and reminders, accesses materials, requests schedule changes, and provides post-session feedback on comprehension. Low-effort interactions only.

### Supervisor
Oversight, not daily use. Sees academic progress, semester deliverable status, confidential teaching feedback, and escalations raised by the teacher. Has authority over the student that the teacher does not — the teacher escalates to him when direct handling has failed.

### Role model note
Store the relationship as a **`tutoring_assignment`** record linking one teacher, one student, and an *optional* supervisor, with a start date. All other data hangs off the assignment.

Current scope is strictly one teacher to one student. Modelling it as an assignment record now — rather than putting a `student_id` on the teacher — costs nothing today and avoids a rewrite if the product later supports institutions, mid-semester handovers, or a second student.

---

## 3. Platform strategy

**Principle: the website is complete; the mobile app is a subset.**

Every teacher-facing feature exists on the web. The app carries only what is bound to the moment or the place.

| Surface | Contents |
|---|---|
| **Web — teacher** | Everything. Weekly planning, materials, course files, grades, notes, reports, escalations, and full session logging. |
| **Web — supervisor** | His entire surface. Dashboards and reports are desktop work. |
| **Web — student** | Minimal read-only view: plan, materials, grades. Not a priority. |
| **App — teacher** | Start/Stop, on-time/late tap, post-session summary and note, today's plan. Roughly five things, under a minute. |
| **App — student** | His whole product. Plan, alarms, reminders, materials, reschedule requests, post-session form, notes from teacher. |

**Rule: never build a teacher feature that exists only in the app.** If the phone dies mid-session, the entire session must be recordable on the web afterward.

**Rationale:** teacher work (uploads, planning, reports) is unavoidably desktop. Student needs are mobile but mostly notification-driven. One responsive web app validates the whole product with real users before any native investment.

### Why native at all
The alarm. A true alarm — not a notification — is straightforward on Android (`AlarmManager` + full-screen intent) and restricted on iOS, where it requires the **Critical Alerts** entitlement (application-only, usually granted for medical/safety apps). Fallbacks: local notification with custom sound (max 30s), or writing events to the system calendar.

This is the single hardest technical piece in the product and it should not drive architecture. Build responsive web first; add a thin native student app for the alarm.

---

## 4. Data model

Core entities:

- **`tutoring_assignment`** — teacher, student, optional supervisor, start date, status
- **`course`** — title, code, instructor, semester, schedule; belongs to assignment
- **`topic`** — chapter or unit within a course; the unit of coverage and comprehension
- **`assessment`** — course, title, type, date, weight, covered topics, score (nullable)
- **`weekly_plan`** — week, publish state, published timestamp, version history
- **`planned_session`** — plan, date, time, duration, course(s), topics, session type, attached materials
- **`session_record`** — actual start time, actual end time, punctuality flag, topics actually covered, method used
- **`comprehension_entry`** — session, topic, student's self-rated understanding, flagged issues
- **`session_note`** — session, type (positive/concern), structured category, optional comment
- **`incident`** — session, category, student-stated reason, void flag, created timestamp
- **`check_in`** — teacher logged that he addressed a pattern with the student, timestamp
- **`escalation`** — raised by teacher to supervisor, with assembled evidence
- **`reschedule_request`** — requester, original slot, proposed slot, state, reason
- **`material`** — file reference, course, topic, session; backed by Drive
- **`teaching_feedback`** — student's confidential rating of teaching; supervisor-visible only

### Session types
1. Regular session
2. Special project / extra session
3. Exam revision session

### Coverage method (dropdown, pre-built from course structure)
Quiz · Practice problems · Review of material · New material · Exam preparation · Project work

---

## 5. Feature specifications

### 5.1 Weekly plan

- Teacher publishes the plan every **Saturday**.
- Student is notified on publication.
- Plan is modifiable during the week; student is notified of each change.
- Plan shows a **"last updated"** timestamp so a stale cached copy on the student's phone is visible rather than invisible.
- Materials can be attached to the weekly plan or to individual sessions.

**No conflict detection.** Scheduling stays fully open — final exam periods, class cancellations, and Ramadan all require flexibility the teacher must not have to fight.

### 5.2 Session recording

**At start:** teacher taps **Start**. One question, teacher-only, three options:
- On time
- Late
- Delay on my end

Device timestamp is recorded. The clock informs the default; the teacher's judgment decides. If both parties agreed to shift the session by thirty minutes, the teacher taps *On time* and no incident exists.

If the teacher taps *Late*, the app shows him the recent count inline — *3rd late start in the past 3 weeks*, or nothing if it is the first. This equips the conversation without accusing anyone.

**The student's device stays silent at session start.** No prompt, no notification. He is not put in a defensive frame at the moment he needs to be ready to learn.

**At end:** teacher taps **Stop**, then a single screen:
- Which course(s) covered — dropdown, pre-built from course structure
- Which topics/chapters — dropdown
- Method used — dropdown
- "Anything to note?" — **defaulted to no**

Under thirty seconds when the session was normal.

**Timestamps must be editable after the fact.** Teachers forget to tap Stop.

### 5.3 Behavior notes — visible to student, not to supervisor

The design tension: the student has already sat through university or school classes. These sessions must feel like relief, not more monitoring. But actions must have consequences.

**Resolution: log exceptions, not sessions.**

- Default state of every session is **no record**. No rating, no score, no checkbox. Most sessions have nothing.
- Notes are **structured options plus an optional short comment** — factual descriptors, not character judgments: *phone use during session*, *difficulty maintaining focus*, *left early*, *arrived 15+ min late*, *session declined with under 24h notice*.
- **Positive notes use the same picker** — *came prepared*, *strong engagement*, *completed assigned work*, *good progress on a difficult topic*. Essential: if the only note the student ever receives is a complaint, he stops reading them.
- **The student sees these notes.** They are delivered at the end of his post-session form, after his own comprehension input, so it reads as an exchange rather than a verdict.
- **The supervisor does not see them.** They travel to him only through a deliberate escalation.

Intended loop: note logged after session one → student reads it → teacher mentions it at the start of session two → student knows why → behavior changes → nothing is ever filed anywhere.

### 5.4 Incidents and escalation

**Nothing is automatic.** The app cannot detect attendance, timing, or focus. It only knows what a person enters. It is a filing cabinet with a calculator attached, not an observer.

1. **Teacher logs it.** If he doesn't, nothing exists.
2. **Student states the reason** — dropdown at the *end* of the session: traffic, class ran over, family obligation, illness, forgot, other. Self-authored, which removes the sting and makes the eventual evidence far more defensible.
3. **App counts.** The only automated step, and it is arithmetic. It creates nothing and sends nothing.
4. **Teacher decides.** Nudge, check-in, escalate, or void.

**Tolerances:** lateness under 15 minutes is not an incident and is not stored. Only unexplained absences, repeated lateness, or 30+ minutes without notice create a record. Thresholds must be configurable.

**Escalation sequence:**
- Incidents accumulate quietly; neither party sees a running score.
- On crossing a threshold (e.g. 3 lates in 2 weeks, 2 no-shows in a month) the app privately nudges **the teacher only**.
- Teacher logs a **check-in** — a note that he spoke to the student. Not disciplinary, just a timestamp.
- If the pattern continues *after* the check-in, the teacher may escalate. The app assembles the case: dates, durations, the student's own stated reasons, and the date he was spoken to.

**Ageing:** incidents older than 6–8 weeks stop counting toward thresholds. A rough patch in October should not follow the student into December.

**Voiding:** the teacher can delete an incident entirely. He controls the record; it does not accumulate mechanically.

**What the student sees:** he knows attendance is tracked. He can view his own record — dates and his own stated reasons — if he goes looking. No dashboard score, no percentage, no badge, no notification when something is logged. The difference between *"I can check my record"* and *"my record is displayed at me"* is the whole difference between accountability and surveillance.

### 5.5 Student post-session feedback

Two separate streams, routed differently:

**Comprehension signals — visible to the teacher.**
Which topics landed, which didn't, what needs revisiting. This is the highest-value data in the system because it directly changes next week's plan. Dropdown-driven; the student should never be required to type.

**Teaching evaluation — confidential, supervisor only.**
Pace, clarity, method, delivery style. The teacher receives an **aggregated view** — monthly, no per-session attribution — because a teacher who never sees any signal cannot improve.

### 5.6 Reschedule requests

Full state machine: `requested → approved / declined / counter-proposed → both notified → logged`. Either party may initiate. Without defined states this becomes WhatsApp with extra steps.

### 5.7 Grades and assessments

Assessments are created **ahead of time** — from the syllabus, or manually — carrying title, type, date, weight, and covered topics. Scores arrive whenever the professor releases them; an assessment sits unscored comfortably, and the app shows which results are still outstanding.

Entry is a **table on the web**, filled a column at a time, since grades arrive in bunches. Also available in the app for the case where a grade comes up mid-session.

**What grades unlock:**
- **Weighted standing** — where the student sits in a course now, and what he needs on the final to reach a target grade.
- **The comprehension check** — student rated a topic as understood but scored badly on it: he is overestimating his grasp. Rated it unclear and scored badly: a planning failure on the teacher's side. Both actionable, neither visible without linking assessments to topics.
- **Coverage against examinable material** — chapters covered in sessions versus chapters on the upcoming assessment. The most useful thing the app can surface two weeks before a final.
- **Correlation** — behavior and attendance patterns tested against actual results. This must be honest: if attendance does not predict performance, the app should say so rather than quietly justifying its own data collection.

**Student visibility:** full. His grades, his standing, what's outstanding. These are his own academic results and seeing them is motivating — categorically different from a punctuality score.

### 5.8 Materials and the course file

Backed by Google Drive rather than custom storage.

Each course automatically gets four folders, matching the required end-of-semester course file:
1. Syllabus
2. Teaching course material
3. Assessments given to the student
4. Assessments submitted by the student

**Add a completeness view:** which folders are empty, which assessments have no submitted work attached, how close the file is to being submission-ready. This converts an end-of-semester scramble into a progress bar that fills during the semester — and for an institution, guaranteed compliant course files with no chasing is a compelling pitch on its own.

### 5.9 Offline behavior

**Local first, sync when connected.** The teacher's session flow is self-contained and needs the network only to *share*, not to be correct.

- **Timestamps come from the device, not the server.** Start tapped at 5:22 offline and synced at 9pm must record 5:22.
- **Student sees a state, not silence** — *waiting for session details* — so a sync delay does not read as the teacher not bothering.
- **Cache the plan and materials on the student's device.** Alarms are local and fire regardless.
- **Queue outgoing actions.** A reschedule request made offline is accepted and marked *sending*, never rejected.

---

## 6. Visibility matrix

| Data | Teacher | Student | Supervisor |
|---|---|---|---|
| Weekly plan, materials | ✅ | ✅ | ✅ |
| Session records, coverage | ✅ | ✅ | ✅ |
| Comprehension feedback | ✅ | ✅ (own) | ✅ |
| Behavior notes (both kinds) | ✅ | ✅ | ❌ |
| Incidents & counts | ✅ | own record on request | only via escalation |
| Escalations | ✅ | — | ✅ |
| Teaching evaluation | aggregated, monthly | ✅ (own) | ✅ full |
| Grades & standing | ✅ | ✅ | ✅ |

---

## 7. Supervisor dashboard

Kept deliberately narrow so it is opened when it matters:

1. **Escalation inbox** — cases the teacher has raised, with assembled evidence
2. **Academic progress** — grades, coverage, comprehension trends
3. **Semester deliverables** — descriptive report status, course file completeness
4. **Teaching feedback** — confidential student input, reviewed periodically

Everything on it either needs a decision or is something he would otherwise have to chase the teacher for.

---

## 8. Modes

### Teacher–student (primary)
The product. Three roles, as specified above.

### Solo mode (on-ramp, low priority)
The same product with the teacher role removed. The student occupies both seats — plans his own week, logs his own sessions. All analysis works identically.

**The retention problem is real:** the app asks for data before it returns value, and most study apps die in that gap. Mitigations, in order:

1. **Day-one value from setup data alone** — enter courses, assessments, and weights (ten minutes, no ongoing logging) and immediately get: what's needed on each final to hit a target, which course is most at risk, where remaining assessment weight actually sits.
2. **Minimal daily interaction** — *did you study today?* One tap plus a course. Streaks and coverage from that alone. Richer logging optional.
3. **Generated weekly plan** — given assessment dates, weights, and coverage so far, a suggested week the student edits. The closest thing to a teacher the app can offer.
4. **Notifications tied to something real** — an exam in five days covering barely-touched chapters. Never "you haven't opened the app in three days."
5. **Study companion** — see 9.1. This is the strongest answer to the retention problem, because it returns value on first use rather than after weeks of logging. It is also the largest piece of work in this document, and belongs after the core product is proven.

**Upgrade path:** a solo student who later gets a tutor keeps his history and adds a teacher to the account. Easy now, painful to retrofit.

**Cheap validation:** the assessment calculator alone — courses, weights, grades, what's needed on the final — is a working web page in a week. If students use it, solo mode has a foundation.

### Parent mode (second on-ramp, low priority)
A parent occupies the teacher role for a young child.

**Transfers unchanged:** weekly plan, materials, assessments, session logging, reminders.

**Switched off:**
- **Supervisor role** — there is no third party in a family.
- **Critical behavior notes and lateness** — a parent logging *phone use* about their own child, read back in an app, formalizes what should be a kitchen-table conversation. Keep positive notes only.
- **Syllabus scanner** — young students rarely have one.

**Simplest version: the child has no account.** The parent is the sole user; the child is a subject, not a user. This removes the child-facing interface problem entirely, and the data-protection questions around minors' accounts. If the child is a teenager, the student side can be enabled and works normally.

---

## 9. AI features (deferred)

All AI work is **downstream of the data model** and depends on the underlying records being right. Lock the schema first.

- **Syllabus extraction** — upload a PDF, extract assessment dates, deadlines, and **weightings** into the course structure. Highest value per unit of effort. Requires a **confirmation step** before writing to the calendar; syllabi are messy and a hallucinated exam date is worse than no date.
- **Descriptive report drafting** — assembled from session logs, coverage, comprehension trends, behavior notes, and grades. The teacher edits rather than writes.
- **Next-week suggestions** — driven by comprehension gaps and upcoming assessment weights.
- **Correlation analysis** — behavior and attendance against results.

### 9.1 Study companion (future direction)

The features above serve the teacher. This one serves the student directly, and it is what changes solo mode from a planning tool into a studying tool — the difference between an app that asks for data and an app that gives something back on the first use.

**Core idea:** the student records the instructor's lecture. The system aligns that recording with the course material — slides, chapter, handout — and produces something to study from in which the emphasis comes from the instructor rather than from the textbook. What the professor dwelt on, returned to, or flagged as examinable is what surfaces. This is the actual problem: students do not know which parts of forty slides matter, and the lecture is where that is decided.

**Extension — external sources.** A student finds an hour-long video on the topic. Rather than watching all of it, the system identifies the overlap between the video and the material actually being studied, and explains those points in the way the video explains them. The output is an explanation, not a summary — a second teaching of the same material, in whichever framing the student finds easier. Different explanations of one concept is often exactly what an unstuck student needs.

**Why it matters strategically:** it makes the product a study tool rather than a time-management tool. Time management is a crowded, low-retention category. Helping someone understand a chapter before an exam is not.

**Scope warning.** Aligning an audio recording to specific slides is substantial engineering — accurate transcription of accented and code-switched lecture speech, segmentation, matching to the right slide, and a UI for reviewing it. It is plausibly its own product. It must not jump the queue ahead of the core loop, and nothing in Phases 0–5 depends on it.

**Placement:** Phase 6 or later, and only after the core product has been proven with real users.

**Cheaper first step, if it is wanted sooner:** skip alignment entirely. Take a recording and the chapter, and produce a list of what the instructor emphasized. No slide-level mapping, no synchronized view. If students find that useful, the harder version is worth building.

**Consent note:** recording lectures requires the instructor's permission. The feature should assume this is obtained, and should not be designed in a way that encourages covert recording.

**Manual entry is the primitive, not the scanner.** Course → topics → assessments must be enterable by hand, because school students have no syllabus and university syllabi arrive late, malformed, or not at all. The scanner is an accelerator on top of a structure that already works without it.

---

## 10. Build sequence

### Validate first
Build the **weekly plan and session log only** — no supervisor, no notes, no grades — and use it with one real student for six weeks. This surfaces workflow realities no design conversation can, and establishes whether the student actually engages.

### MVP
1. Roles and course structure (manual entry)
2. Weekly plan with publish-and-notify
3. Structured session log (Start/Stop, coverage dropdowns)
4. Dual post-session forms (comprehension + notes)

That is the complete data loop.

### Then
5. Reschedule request workflow
6. Grades and assessments
7. Drive-backed course files with completeness view
8. Incident thresholds, check-ins, escalation
9. Supervisor dashboard

### Later
10. Syllabus scanner
11. Report generator
12. Native student app (alarms)
13. Solo mode
14. Parent mode
15. Study companion (9.1)

**Do not build the full specification before anyone has used any of it.** The design is coherent but untested; parts will be wrong in practice, and finding out at small scale is far cheaper.

---

## 11. Implementation notes

- **Get the API and data model right first.** Keep logic server-side; keep both clients thin. The alarm then sits in a small, well-defined corner instead of pulling the architecture around it.
- **Two very different interfaces on one backend** — student is app-first, teacher is web-first. Plan for this rather than discovering it.
- **Data protection:** the system stores behavioral and academic records, potentially about minors. Saudi Arabia's PDPL applies. Consent, retention limits, and a defined access policy should be designed in from the start, not retrofitted.

---

## 12. Open questions

1. What should the app be able to tell you at the end of a semester that you cannot determine today? This answer keeps the feature list honest — anything not feeding it is optional.
2. Does the AI-assisted route work for a non-programmer? The Phase 0 gate answers this by the end of October 2026; if it fails, hiring a developer becomes the path.
3. Does the correlation between behavior data and academic results actually hold? The system should be built to answer this honestly, including in the negative.

---

## 13. Development roadmap

### Build approach

**AI-assisted development using Claude Code**, built by the author, who has no prior programming experience. This is a directing skill rather than a traditional coding skill, and it is slower than demonstrations suggest.

**Setup requirements:** Claude Code requires a paid Claude plan (Pro, Max, Team, or an API account) — the free tier does not include access. The native installer requires no Node.js and runs on macOS, Windows, and Linux. Git is required.

**Working practices, non-negotiable:**

- **Explanation before code.** Ask what files will be created and what each does, before anything is written. Read the answer.
- **Learning log.** Ten minutes after each session: what was built, how it works, what remains unclear. This is what converts building into understanding.
- **Stop when lost.** If three features have passed without comprehension, go back. Six features you cannot explain is worse than three you can.
- **Commit constantly.** Git is the undo button. Learn the three commands needed to revert a broken change.
- **Boring technology.** Instruct Claude Code to choose the most standard, best-documented option available and then do not change stacks.
- **This spec lives in the project as `CLAUDE.md`** so it is read automatically as context.

**The primary risk** is producing working software that the author does not understand — unable to debug it, describe it, or judge its quality. The practices above exist to counter that specifically.

### Time budget

Sessions run Saturday–Wednesday, 5–8 PM, plus material preparation. Available build time:

| Period | Realistic hours/week |
|---|---|
| Normal semester weeks | 6–10 |
| Midterm and finals periods | ~0 — plan for zero |
| Semester breaks (January, summer) | 20–30 |

**Almost all substantive progress happens during semester breaks.** Semesters maintain momentum; breaks produce features. Exam periods are planned dead time — tutoring income and student results take priority, and the schedule must assume this rather than treat it as slippage.

**Total realistic timeline to a version usable by others: 18–24 months.** The constraint is not the size of the work but the leftover hours around a demanding job, plus the requirement that the product survive two real semesters before anyone else depends on it.

### Phases

**Phase 0 — Foundations (Sept–Oct 2026)**
The skeleton, with no tutoring features: page running locally, database saving and reading, login and roles, deployed to the internet. Six to eight weeks.
*Gate:* can add a page that saves and displays data largely unaided, and can revert a broken change with Git.
*If this gate fails, the AI-assisted route is not working and hiring a developer is the correct path.* Better learned in month two than month nine.

**Phase 1 — First vertical slice (Nov–Dec 2026)**
Courses, topics, weekly plan. Published Saturday, visible on the student's phone. Nothing more. Progress will be slow — this lands in finals season.
*Gate:* a real plan published, and the student has looked at it more than once.

**Phase 2 — January window (Jan 2027)**
First serious build block. Session start/stop, coverage dropdowns, post-session forms. This completes the core loop.
Well-timed: the descriptive report and course file are being assembled by hand in the same weeks the features meant to automate them are being built.
*Gate:* the loop works end to end for one week of real sessions.

**Phase 3 — Live use, feature freeze (Spring 2027)**
An entire semester of real use with one student. **Add nothing new.** Fix what breaks, smooth what annoys, delete what goes unused. Parts of this specification will prove wrong; discovering that over five months with a single user is the cheapest it will ever be.
*Gate:* losing the system would be an annoyance. If the old way of working has quietly returned by May, the design needs rethinking before anything further is built.

**Phase 4 — Summer window (Jun–Aug 2027)**
Second major block. Grades and assessments, Drive-backed course files with completeness view, reschedule workflow, incident thresholds and escalation, supervisor dashboard.
*Gate:* the supervisor has an account and has opened it unprompted.

**Phase 5 — Second full semester (Fall 2027)**
All three roles live across a semester. The first version worth showing anyone. Two semesters of data, a working system, semester deliverables generated from it.
*Gate:* first outside user is one personally known tutor — not a public launch.

**Phase 6 — Expansion (2028+)**
Native student app and alarms, a second teacher–student pair, then solo mode and parent mode. Each contingent on the previous phase having genuinely worked.

### Principles governing the schedule

1. **Protect the breaks.** January and summer are the plan. If they are consumed by other work, everything slips roughly six months.
2. **Ship something usable at the end of every phase.** Never spend a month on work that cannot be used when the month ends. Half-finished features are how solo projects die.
3. **Plan exam periods as zero.** Building this into the schedule prevents the sense of failure during weeks when the right thing is being done.

### Immediate next task

Install Claude Code. Place this specification in the project folder as `CLAUDE.md`. State plainly that the author is a beginner. Get a single page running locally. Nothing else this week.

---

## 14. Decisions and build status (December 2026)

*Added on 10 December 2026, when the code was handed to a developer. Sections 1–13 above are the original concept specification and have not been changed. This section records what was decided while fixing the AI Studio build, where the build still differs from sections 1–13, and the questions only the owner can answer. Item numbers refer to `docs/fixes.md`.*

### 14.1 Decisions made while building

**Joining a workspace (section 2)**
- A workspace (the code's name for a `tutoring_assignment`) has one of three modes: teacher–student, solo or parent.
- People join with an invite code: `STU` or `SUP` followed by 10 random characters. A code works for 7 days and only once, and the teacher can replace it at any time ("New code"). The database refuses to fill a seat without a valid code *(fix 6)*.
- An account that holds no seat in a workspace sees "You do not have access to this workspace" on the web *(fix 22; Android still to do)*.
- Who may read a record is stored on the record itself. When someone joins, the teacher's app adds them to the existing records the next time the teacher opens the workspace *(item 31)*.

**Visibility (section 6)**
- The matrix in section 6 is enforced by the database rules, not only by the screens. Teaching feedback must name the workspace's real supervisor, and the teacher cannot change it *(fix 7)*. A supervisor who joins late receives earlier feedback when the student next opens the app *(fix 8)*.
- The teacher's monthly view of teaching feedback is calculated from totals that only the student's app can write, one response at a time, each rating 1–5 *(fix 21)*.
- Check-ins are visible to the teacher and the supervisor. Section 6 does not mention them *(item 28, decision needed)*.
- The semester report draft never mentions behaviour notes, because the supervisor can read the saved report. Section 9 lists behaviour notes as a source for an AI-drafted report; the owner decided against that in December 2026. The teacher can still write anything by hand *(fix 23)*.

**Sessions and times (sections 5.2 and 5.9)**
- Calendar dates use the device's own date, not UTC *(fix 5)*.
- The time a record was created is the server's time and cannot be backdated. Times a person may correct, such as when a session started and ended, are separate and stay editable *(fix 21)*.

**Incidents (section 5.4)**
- Default thresholds: 3 late starts in 2 weeks, or 2 absences or no-shows in 4 weeks. Incidents older than 7 weeks stop counting. All three are set per workspace, on Reports & Settings.
- Voiding marks an incident as no longer counting and can be undone; the record is kept.
- In parent mode there are no lateness incidents and only positive notes (section 8).

**Reschedule requests (section 5.6)**
- Whoever acted last waits, and the other person answers: approve, decline or counter-propose. The supervisor cannot answer. Approved and declined are final *(fix 9)*.
- Approving moves the session to the agreed time (the counter-proposal if there is one) in the same save, so the request and the session cannot disagree *(fix 12)*.

**Grades and calculations (section 5.7)**
- **Exam readiness** for a course: each examinable topic counts understood 1.0, partial 0.6, unclear 0.25, covered but not yet rated 0.5, not covered 0. Not rating a topic must never score higher than an honest "partial". The course also shows how many covered topics are still unrated *(fix 2)*.
- **What is needed on the rest:** above 100% the course shows "Out of reach" and the best final grade still possible; at 0% or below it shows "Secured" *(fix 3)*. The target grade is set per course (90% unless the teacher sets another).
- **Weights:** the total of the entered weights is shown, with a warning when it is not 100% *(fix 4)*.
- **Comprehension check:** when an assessment scores under 70%, each topic it covered that the student rated Understood is flagged "may be overestimating", and each rated Unclear is flagged "revisit before next exam". It should use the student's latest rating; today it can use an older one *(item 24)*.
- **Correlation (sections 5.7 and 12.3):** each graded assessment is compared with the non-voided incidents in the 14 days before its date. At least 2 assessments with incidents before them and 2 without are needed; until then the answer is "Not enough data to tell yet". A gap under 5 points is "No clear link". Every answer carries a small-sample caution *(fix 1)*.
- A grade can be cleared *(fix 16)*.
- No two courses in the same semester may share a code or a title.

**Materials and the course file (section 5.8)**
- Materials are links to Google Drive files, each filed under one of the four course-file folders. The app does not create Drive folders or store files; the completeness view counts how many of the four folders hold at least one link. Only links starting with `https://` are clickable *(fix 11)*.

**Deleting (sections 4 and 11)**
- No app can delete a workspace, because Firestore would delete only the top record and leave everything under it stored. A real deletion request is carried out by hand with the Firebase tool, which removes everything (steps in `CLAUDE.md`) *(fix 10)*.
- On the web, the teacher can delete material links, assessments, topics, courses and planned sessions, after a warning that names everything that goes with them. Session history is never deleted: a course or topic with session records, comprehension ratings or study logs cannot be deleted, and a session that has started cannot be deleted *(fix 15)*.
- Planned: a recycle bin that empties itself after 30 days.

**Offline (section 5.9)**
- Reading works without signal: the phone keeps a copy of the data, and alarms are set on the phone. Saving waits for the server *(fix 14)*.

### 14.2 Where the build still differs from sections 1–13

- **Notifications:** there are none. The student sees a new plan, a changed plan or a reschedule answer only by opening the app *(fix 13)*.
- **Offline saving:** not built *(fix 14)*.
- **"Last updated":** adding or deleting a session does not change the plan's "last updated" time *(fix 15)*.
- **Web and app parity (section 3):** the web cannot ask to move a session or counter-propose another time *(item 25)* or correct when a session started *(item 26)*.
- **Escalation evidence:** it includes incidents older than the ageing window and leaves out the date the student was spoken to *(item 27)*.
- **Server-side logic (section 11):** there is no server code. Each app does its own calculations, so they exist twice *(fix 19)*, and the database rules are the only protection on the server. Deleting a workspace *(fix 10)*, notifications *(fix 13)*, the monthly feedback totals *(fix 21)* and giving a new member access to older records *(item 31)* would all be simpler and safer as server functions.
- **Publishing the web portal (Phase 0):** the portal runs only on the teacher's own computer. The project is set up for Firebase Hosting, and the Android app has a button that opens the hosted portal, but nothing has been published there yet *(item 32)*.
- **Data protection (section 11):** there is no consent step and no retention limit yet, and a deletion request is handled by hand *(fix 10)*.
- **AI features (section 9):** not built, as planned.

### 14.3 Questions for the owner

1. Who should see check-ins before an escalation *(item 28)*?
2. Should escalation evidence include incidents older than the ageing window *(item 27)*?
3. What should the teacher see for a month with only one or two feedback responses, given that section 5.5 promises no per-session attribution *(fix 21)*?
4. Where should the single copy of the calculations live: in server functions (which need Firebase's pay-as-you-go plan), or in one shared file, if a new framework lets the web and the app use the same code *(fix 19)*?
