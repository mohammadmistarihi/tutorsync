# TutorSync data model

What is stored in the database, who can read it and who can change it. Written at the handover (10 December 2026) from `firestore.rules`, which is the source of truth: if this page and the rules disagree, the rules win. AI Studio's original data model, `firebase-blueprint.json`, is out of date (`docs/fixes.md`, item 32).

The database is Cloud Firestore: database `ai-studio-android-tutorsyn-8a71fca2-7562-4d18-8b8d-db8c64094061` in Firebase project `gen-lang-client-0140437376`. People sign in with Google (Firebase Authentication), and each person is identified by their user ID (`uid`).

---

## Layout

```
assignment_invites/{code}                  invite codes
tutoring_assignments/{assignmentId}        a workspace: one teacher, one student, optional supervisor
  ├─ courses/{id}
  ├─ topics/{id}
  ├─ assessments/{id}
  ├─ weekly_plans/{id}
  ├─ planned_sessions/{id}
  ├─ session_records/{id}
  ├─ comprehension_entries/{id}
  ├─ session_notes/{id}                    behaviour notes
  ├─ incidents/{id}
  ├─ check_ins/{id}
  ├─ escalations/{id}
  ├─ reschedule_requests/{id}
  ├─ materials/{id}                        Google Drive links
  ├─ teaching_feedback/{id}                confidential
  ├─ teaching_feedback_monthly/{YYYY-MM}
  └─ study_logs/{id}                       solo mode
```

The specification calls the top record a `tutoring_assignment`; the apps call it a "workspace" on screen.

---

## Who sees what

Every record under a workspace carries its own list of readers, `memberUids`. Who is on the list depends on the collection, and this is how the visibility model (specification, section 6) is enforced:

| Collection | `memberUids` | Teacher | Student | Supervisor |
|---|---|---|---|---|
| `session_notes` (behaviour notes) | teacher, student | ✅ | ✅ | ❌ never |
| `incidents` | teacher, student | ✅ | ✅ | ❌ only as escalation evidence |
| `check_ins` | teacher, supervisor | ✅ | ❌ | ✅ (decision pending: item 28) |
| `escalations` | teacher, supervisor | ✅ | ❌ | ✅ |
| `teaching_feedback` | student, supervisor | ❌ never | ✅ | ✅ |
| every other collection | teacher, student, supervisor | ✅ | ✅ | ✅ |

For these five collections the rules check twice: the list may hold only those seats, and reading a single record also checks the seat fields (`teacherUid`, `studentUid`, `supervisorUid`). The teacher sees teaching feedback only as monthly totals (`teaching_feedback_monthly`). An escalation copies incident details into its own `evidenceItems` as text, which is the only way incidents reach the supervisor.

A person who joins is not yet on the lists of existing records. The teacher's app adds them the next time the teacher opens the workspace ("member sync": fix 18, items 31 and 33).

---

## Rules that apply to every record

- **Reading:** a person may list or read a record only if their user ID is in its `memberUids`. Firestore rules are not filters: every query must include `where("memberUids", "array-contains", uid)`, or Firestore refuses the whole query.
- **Creating:** `createdAt` must be the server's time (`serverTimestamp()`), so it cannot be backdated (fix 21). Where `updatedAt` is required, it must not be in the future.
- **Never changing:** `teacherUid` and `createdAt` stay as they were created.
- **Seat fields:** `teacherUid` is always set. `studentUid` and `supervisorUid` hold a user ID, or an empty string `""` while the seat is empty.
- **`memberUids`:** 1 to 3 user IDs. When one person holds two seats, the web lists them twice and Android once (item 33).
- **IDs:** document IDs may use letters, digits, `_` and `-`, up to 128 characters. A record must not store its own ID in an `id` field; the apps add it when reading.
- **Extra fields:** the workspace and invite records accept only the fields listed below. Records under a workspace may also carry fields the rules do not check.
- **Everything else is refused.** The rules start by refusing every read and write, then allow only what is listed.

---

## Formats

| Kind | Format | Fields |
|---|---|---|
| Calendar date | text `YYYY-MM-DD`, the device's own date, never UTC (fix 5) | `date`, `startDate`, `weekStart`, `proposedDate`, `counterDate` |
| Time of day | text `HH:MM`, 24-hour clock | `startTime`, `proposedTime`, `counterTime` |
| Moment from the device | number: milliseconds since 1 January 1970 | fields ending in `Ms` |
| Moment from the server | Firestore timestamp | `createdAt`, `updatedAt`, `publishedAt`, `expiresAt` |
| Month | text `YYYY-MM` | `monthKey` |

Moments a person may correct, such as when a session started, use the device's milliseconds. `createdAt` is always the server's time.

---

## Collections

"Text 1–120" means text of 1 to 120 characters, and "optional" means the field may be missing. Besides the fields listed, every record under a workspace has the seat fields, `memberUids` and `createdAt`; `updatedAt` is listed where the rules require it.

### `assignment_invites/{code}`

An invite code. The document ID is the code itself: `STU` or `SUP` plus 10 random characters (fix 6).

| Field | Value |
|---|---|
| `assignmentId` | the workspace it opens |
| `role` | `student` or `supervisor` |
| `assignmentTitle` | text 1–120, shown before joining |
| `teacherName` | text 1–80 |
| `createdByUid` | the teacher who made it |
| `createdAt` | server time |
| `expiresAt` | timestamp, up to 8 days ahead (the apps use 7) |

- **Read:** any signed-in person who knows the exact code, until it expires. Listing invites is refused.
- **Create:** the workspace's teacher.
- **Delete:** the teacher who made it, or the person using it to fill the matching empty seat, in the same batch as the join.
- **Update:** never.

### `tutoring_assignments/{assignmentId}`: the workspace

| Field | Value |
|---|---|
| `teacherUid` | the teacher (in solo mode, the student working alone) |
| `studentUid`, `supervisorUid` | a user ID, or `""` while the seat is empty |
| `memberUids` | everyone with a seat |
| `title` | text 1–120 |
| `teacherName`, `studentName`, `supervisorName` | optional, text up to 80 |
| `mode` | `teacher_student`, `solo` or `parent` |
| `status` | `active`, `paused` or `archived` |
| `startDate` | date |
| `studentInviteCode`, `supervisorInviteCode` | optional: the current codes |
| `lateThresholdCount` (1–20), `lateThresholdWeeks` (1–16) | optional; the apps default to 3 late starts in 2 weeks |
| `noShowThresholdCount` (1–20), `noShowThresholdWeeks` (1–16) | optional; default 2 in 4 weeks |
| `agingWeeks` | optional, 1–16; default 7 |
| `reportStatus` | optional: `not_started`, `draft`, `ready` or `submitted` |
| `descriptiveReportText` | optional, text up to 10,000. The supervisor can read it, so the draft never mentions behaviour notes (fix 23) |
| `joinInviteCode` | written by a person joining: the invite they used |
| `createdAt`, `updatedAt` | timestamps |

- **Read:** its members.
- **Create:** any signed-in person, who becomes its teacher.
- **Update:** the teacher, any field except `teacherUid`, `createdAt` and `joinInviteCode`. Or a person filling the empty student or supervisor seat, who may add only themselves and must use up a valid invite for that seat in the same batch (fix 6).
- **Delete:** never by an app (fix 10). See `CLAUDE.md`, "Fully delete a workspace".

### `courses`

| Field | Value |
|---|---|
| `title` | text 1–120 |
| `code` | text 1–32 |
| `instructor` | optional, text up to 100 |
| `semester` | text 1–60 |
| `schedule` | optional, text up to 120 |
| `targetGrade` | optional, 0–100. The web treats a missing or 0 target as 90 (item 32) |
| `driveRootUrl` | optional, text up to 500 |
| `updatedAt` | required |

- The teacher creates, changes and deletes. Members read.
- The apps refuse a second course in the same semester with the same code or the same title. The rules do not check this.

### `topics`

| Field | Value |
|---|---|
| `courseId` | the course |
| `title` | text 1–160 |
| `chapterOrder` | whole number 0–500 |
| `examinable` | true or false |
| `covered` | true or false |
| `latestUnderstanding` | `unrated`, `understood`, `partial` or `unclear` |
| `updatedAt` | required |

- The teacher creates, changes and deletes. The student may change only `latestUnderstanding`.

### `assessments`

| Field | Value |
|---|---|
| `courseId` | the course |
| `title` | text 1–140 |
| `type` | `quiz`, `midterm`, `final`, `assignment` or `project` |
| `date` | date |
| `weight` | 0–100, percent of the course |
| `coveredTopicIds` | up to 50 topic IDs |
| `score` | optional, 0–1000. Missing means not graded yet (fix 16) |
| `maxScore` | more than 0, up to 1000 |
| `submittedWorkUrl` | optional, text up to 500 |
| `updatedAt` | required |

- The teacher creates, changes and deletes.

### `weekly_plans`

| Field | Value |
|---|---|
| `weekStart` | date |
| `title` | text 1–120 |
| `publishState` | `draft` or `published` |
| `publishedAt` | optional timestamp |
| `version` | 1–10,000 |
| `versionHistory` | up to 30 text entries |
| `changeSummary` | optional, text up to 300 |
| `updatedAt` | required |

- The teacher creates, changes and deletes.

### `planned_sessions`

| Field | Value |
|---|---|
| `planId` | the weekly plan |
| `date`, `startTime` | when |
| `durationMinutes` | 5–600 |
| `courseIds`, `topicIds` | up to 10 courses and 30 topics |
| `sessionType` | `regular`, `special_project` or `exam_revision` |
| `status` | `planned`, `in_progress`, `waiting_details`, `completed` or `cancelled` |
| `alarmEnabled` | true or false |
| `alarmLeadMinutes` | 0–180 |
| `notes` | optional, text up to 500 |
| `rescheduleRequestId` | written when an approved request moved the session (fix 12) |
| `updatedAt` | required |

- The teacher creates, changes and deletes. The web deletes only sessions that have not started and have no open request (fix 15).
- The student may change `alarmEnabled` and `alarmLeadMinutes`. The student may move `date` and `startTime` only in the same save as approving a reschedule request for this session, and only to the agreed time (fix 12).

### `session_records`: what actually happened

| Field | Value |
|---|---|
| `plannedSessionId` | optional |
| `date` | date |
| `actualStartTimeMs` | device milliseconds, more than 0 |
| `actualEndTimeMs` | device milliseconds, 0 or more |
| `punctualityFlag` | `on_time`, `late` or `teacher_delay` |
| `lateMinutes` | 0–300 |
| `courseIds`, `topicIds` | what was covered: up to 10 courses and 30 topics |
| `methodUsed` | `quiz`, `practice_problems`, `review_of_material`, `new_material`, `exam_preparation` or `project_work` |
| `detailState` | `in_progress`, `waiting_details` or `completed` |
| `studentFeedbackSubmitted` | true or false |
| `updatedAt` | required |

- The teacher creates and changes. The student may set only `studentFeedbackSubmitted`.
- The rules let the teacher delete, but the apps never do: reports are built from this history.

### `comprehension_entries`: the student's rating of a topic

| Field | Value |
|---|---|
| `sessionRecordId`, `courseId`, `topicId` | what it rates |
| `topicTitle` | text 1–160 |
| `understanding` | `understood`, `partial` or `unclear` |
| `flaggedIssue` | `none`, `needs_examples`, `needs_review`, `prereq_gap` or `pacing_fast` |
| `studentUid` | required |

- Created by the student (or the teacher). All members read. Only member sync may change one. The student or the teacher may delete.

### `session_notes`: behaviour notes, never the supervisor

| Field | Value |
|---|---|
| `sessionRecordId` | the session |
| `noteType` | `positive` or `concern` |
| `category` | positive: `came_prepared`, `strong_engagement`, `completed_assigned_work`, `good_progress_difficult_topic`. Concern: `phone_use`, `difficulty_maintaining_focus`, `left_early`, `arrived_15_plus_late`, `declined_under_24h` |
| `comment` | optional, text up to 280 |

- `memberUids` may contain only the teacher and the student. The teacher creates, changes and deletes; the teacher and the student read.
- In parent mode the apps offer positive notes only.

### `incidents`: the supervisor sees them only through an escalation

| Field | Value |
|---|---|
| `sessionRecordId` | the session |
| `category` | `late_15_plus`, `unexplained_absence`, `no_show_30_plus` or `declined_under_24h` |
| `studentReason` | `pending` until the student answers, then `traffic`, `class_ran_over`, `family_obligation`, `illness`, `forgot` or `other` |
| `voided` | true or false. A voided incident stops counting and can be restored |
| `occurredAtMs` | device milliseconds |
| `updatedAt` | required |

- `memberUids` may contain only the teacher and the student. The teacher creates and changes; the student may set only `studentReason`.
- The rules let the teacher delete, but the apps void instead.

### `check_ins`

| Field | Value |
|---|---|
| `note` | text 1–400 |
| `relatedIncidentIds` | up to 20 incident IDs |
| `occurredAtMs` | device milliseconds |

- `memberUids` may contain only the teacher and the supervisor (item 28). The teacher creates and deletes; only member sync may change one.

### `escalations`

| Field | Value |
|---|---|
| `title` | text 1–160 |
| `summary` | text 1–2,000 |
| `evidenceItems` | up to 50 text lines: incident dates, categories and the student's reasons |
| `checkInSummary` | optional, text up to 400 |
| `status` | `open`, `acknowledged` or `resolved` |
| `supervisorResponse` | optional, text up to 1,000 |
| `supervisorUid` | required |
| `updatedAt` | required |

- `memberUids` may contain only the teacher and the supervisor. The teacher creates, changes and deletes. The supervisor may change only `status` and `supervisorResponse`.

### `reschedule_requests`

| Field | Value |
|---|---|
| `plannedSessionId` | the session to move |
| `requesterRole` | `teacher` or `student` |
| `requesterUid` | who asked |
| `originalSlot` | text 1–120: when the session was |
| `proposedDate`, `proposedTime` | the new time asked for |
| `reason` | text 1–300 |
| `state` | `requested`, `approved`, `declined` or `counter_proposed` |
| `counterDate`, `counterTime`, `responseNote` | optional |
| `lastActorUid` | who acted last (fix 9) |
| `studentUid` | required |
| `updatedAt` | required |

- The teacher or the student creates one, as the requester, in state `requested`.
- An answer (approve, decline or counter-propose) may come only from whichever of the teacher and the student did not act last, while the state is `requested` or `counter_proposed`. Approved and declined are final, and the supervisor cannot answer (fix 9).
- The teacher or the requester may delete.

### `materials`: Google Drive links

| Field | Value |
|---|---|
| `title` | text 1–160 |
| `driveUrl` | text 1–600. Shown as a link only if it starts with `https://` (fix 11) |
| `folderType` | `syllabus`, `teaching_material`, `assessments_given` or `assessments_submitted` |
| `courseId` | the course |
| `topicId`, `planId`, `plannedSessionId` | optional |
| `updatedAt` | required |

- The teacher creates, changes and deletes. The student may also add links to `assessments_submitted` (the Android app offers this).

### `teaching_feedback`: confidential, never the teacher

| Field | Value |
|---|---|
| `sessionRecordId` | the session |
| `monthKey` | `YYYY-MM` |
| `paceRating`, `clarityRating`, `methodRating`, `deliveryRating` | whole numbers 1–5 |
| `comment` | optional, text up to 500 |
| `teacherUid`, `studentUid` | required |
| `supervisorUid` | required; `""` while there is no supervisor |

- `memberUids` may contain only the student and the supervisor.
- Created by the student, and `teacherUid` and `supervisorUid` must match the workspace record (fix 7).
- The student may later change only `supervisorUid` and `memberUids`, to add the workspace's real supervisor (fix 8). The student may delete. The teacher can never read or change it.

### `teaching_feedback_monthly/{YYYY-MM}`: what the teacher sees

| Field | Value |
|---|---|
| `monthKey` | `YYYY-MM`, also the document ID |
| `responseCount` | 0–500 |
| `paceSum`, `claritySum`, `methodSum`, `deliverySum` | totals of the ratings |
| `updatedAt` | required |

- All members read; the teacher sees averages (each total divided by `responseCount`).
- Only the student writes the numbers. A month starts with one response, and each later save adds exactly one response with ratings of 1–5 (fix 21). The teacher may change only the member fields (member sync). Never deleted.
- A month with one response shows that one session's ratings (fix 21, decision pending).

### `study_logs`: solo mode, "did you study today?"

| Field | Value |
|---|---|
| `date` | date |
| `courseId` | the course |
| `courseTitle` | text 1–120 |
| `minutes` | 1–720 |
| `userId` | who studied |
| `teacherUid` | optional in this collection |

- Any member may create one for themselves; only that person may delete it. Nothing may change one, which breaks member sync (item 33).

---

## Changes that must be saved together

Some changes touch several records. The apps save them in one batch, which Firestore applies all or nothing, and for some of them the rules pass only when the records arrive together:

- **Joining:** the workspace update and the deletion of the invite that was used (fix 6).
- **Approving a reschedule:** the request becomes `approved` and the session moves (fix 12).
- **Deleting a course or topic:** everything that goes with it (fix 15).
- **Member sync:** chunks of up to 400 updates, because Firestore refuses more than 500 in one batch (fix 18).

## Order

Firestore returns records in document-ID order, which for automatic IDs is effectively random. Sort in the app before showing a list or picking "the latest" (items 24 and 30).
