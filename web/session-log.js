import {
  addDoc,
  collection,
  doc,
  serverTimestamp,
  updateDoc,
  writeBatch
} from "https://www.gstatic.com/firebasejs/11.6.1/firebase-firestore.js";
import { COVERAGE_METHODS, NOTE_CATEGORIES } from "./analytics.js";
import { todayLocalIso } from "./dates.js";

const UNDERSTANDING_OPTIONS = [
  { key: "understood", label: "Understood" },
  { key: "partial", label: "Partially clear" },
  { key: "unclear", label: "Unclear / Revisit" }
];

const INCIDENT_OPTIONS = [
  { key: "", label: "No attendance incident" },
  { key: "late_15_plus", label: "Late 15+ minutes" },
  { key: "unexplained_absence", label: "Unexplained absence" },
  { key: "no_show_30_plus", label: "No-show (30+ min)" },
  { key: "declined_under_24h", label: "Declined under 24h notice" }
];

function parseDateTimeToMs(dateStr, timeStr) {
  const safeDate = dateStr || todayLocalIso();
  const safeTime = timeStr || "17:00";
  const parsed = new Date(`${safeDate}T${safeTime}:00`);
  return Number.isNaN(parsed.getTime()) ? Date.now() : parsed.getTime();
}

function toTimeInputValue(ms) {
  if (!ms || ms <= 0) return "17:00";
  const d = new Date(ms);
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  return `${hh}:${mm}`;
}

function defaultEndTimeFromStart(startTimeStr, minutes = 60) {
  const startMs = parseDateTimeToMs(todayLocalIso(), startTimeStr);
  return toTimeInputValue(startMs + minutes * 60000);
}

export function renderSessionLogComponent({
  assignment,
  courses,
  topics,
  plannedSessions,
  sessionRecords,
  sessionNotes,
  incidents,
  recentLateCount,
  uiState,
  esc,
  formatTimeMs,
  formatDateTimeMs,
  todayIso
}) {
  const isParent = assignment.mode === "parent";
  const records = [...sessionRecords].sort((a, b) => (b.actualStartTimeMs || 0) - (a.actualStartTimeMs || 0));
  const waitingRec = records.find((r) => r.detailState === "waiting_details") || null;
  const upcomingPlanned = [...plannedSessions]
    .filter((s) => s.status === "planned")
    .sort((a, b) => `${a.date} ${a.startTime}`.localeCompare(`${b.date} ${b.startTime}`));

  const courseMap = Object.fromEntries(courses.map((c) => [c.id, c]));
  const topicMap = Object.fromEntries(topics.map((t) => [t.id, t]));

  // Summary metrics
  const completedRecords = records.filter((r) => r.detailState === "completed");
  const totalMinutes = completedRecords
    .filter((r) => (r.actualEndTimeMs || 0) > (r.actualStartTimeMs || 0))
    .reduce((sum, r) => sum + Math.round((r.actualEndTimeMs - r.actualStartTimeMs) / 60000), 0);
  const onTimeCount = completedRecords.filter((r) => r.punctualityFlag === "on_time").length;
  const onTimePct = completedRecords.length ? Math.round((onTimeCount / completedRecords.length) * 100) : 100;
  const coveredTopicsCount = topics.filter((t) => t.covered).length;

  // Filters
  const filterCourse = uiState.filterCourse || "";
  const filterAttendance = uiState.filterAttendance || "";
  const searchTerm = (uiState.search || "").trim().toLowerCase();

  const filteredRecords = records.filter((rec) => {
    if (filterCourse && !(rec.courseIds || []).includes(filterCourse)) return false;
    if (filterAttendance === "incident") {
      const hasInc = incidents.some((i) => i.sessionRecordId === rec.id && !i.voided);
      if (!hasInc) return false;
    } else if (filterAttendance && rec.punctualityFlag !== filterAttendance) {
      return false;
    }
    if (searchTerm) {
      const notesText = sessionNotes
        .filter((n) => n.sessionRecordId === rec.id)
        .map((n) => `${n.category} ${n.comment || ""}`)
        .join(" ")
        .toLowerCase();
      const topicText = (rec.topicIds || []).map((id) => topicMap[id]?.title || "").join(" ").toLowerCase();
      const courseText = (rec.courseIds || []).map((id) => `${courseMap[id]?.code || ""} ${courseMap[id]?.title || ""}`).join(" ").toLowerCase();
      const hay = `${rec.date} ${rec.methodUsed} ${notesText} ${topicText} ${courseText}`;
      if (!hay.includes(searchTerm)) return false;
    }
    return true;
  });

  // Pre-fill defaults for the log form (either completing a stopped session or logging a session)
  const draft = uiState.draft || {};
  const formDate = draft.date || waitingRec?.date || todayIso();
  const formStart = draft.startTime || (waitingRec ? toTimeInputValue(waitingRec.actualStartTimeMs) : "17:00");
  const formEnd = draft.endTime || (waitingRec?.actualEndTimeMs ? toTimeInputValue(waitingRec.actualEndTimeMs) : defaultEndTimeFromStart(formStart, 60));
  const formPunctuality = draft.punctualityFlag || waitingRec?.punctualityFlag || "on_time";
  const formLateMinutes = draft.lateMinutes ?? waitingRec?.lateMinutes ?? 0;
  const formMethod = draft.methodUsed || waitingRec?.methodUsed || "new_material";
  const formUnderstanding = draft.observedUnderstanding || "understood";
  const formNoteCat = draft.noteCategory || "came_prepared";
  const formNoteComment = draft.noteComment || "";
  const selectedCourseSet = new Set(
    uiState.selectedCourseIds?.length
      ? uiState.selectedCourseIds
      : waitingRec?.courseIds?.length
      ? waitingRec.courseIds
      : courses[0]
      ? [courses[0].id]
      : []
  );
  const availableTopics = topics.filter((t) => selectedCourseSet.size === 0 || selectedCourseSet.has(t.courseId));
  const noteOptions = NOTE_CATEGORIES.filter((n) => !isParent || n.type === "positive");

  return `
    <div class="session-log-shell">
      <section class="grid-3">
        <div class="stat-box">
          <div class="stat-label">Sessions Logged</div>
          <div class="stat-val">${completedRecords.length}</div>
          <div class="muted">${Math.floor(totalMinutes / 60)}h ${totalMinutes % 60}m total logged</div>
        </div>
        <div class="stat-box">
          <div class="stat-label">Attendance On-Time</div>
          <div class="stat-val" style="color:var(--tertiary);">${onTimePct}%</div>
          <div class="muted">${onTimeCount}/${completedRecords.length || 0} on-time · ${recentLateCount} late (3w)</div>
        </div>
        <div class="stat-box">
          <div class="stat-label">Student Progress</div>
          <div class="stat-val">${coveredTopicsCount}/${topics.length}</div>
          <div class="muted">Topics marked covered · ${sessionNotes.length} note(s)</div>
        </div>
      </section>

      <section class="card ${waitingRec ? "card-highlight" : ""}" style="margin-top:16px;">
        <div class="row-between">
          <div>
            <div class="brand-eyebrow">${waitingRec ? "Finish Stopped Session" : "Post-Session Entry"}</div>
            <h3>${waitingRec ? `Complete Session Log (${esc(waitingRec.date)} · ${esc(formatTimeMs(waitingRec.actualStartTimeMs))}–${esc(formatTimeMs(waitingRec.actualEndTimeMs))})` : "Record Session Log (Attendance, Progress & Meeting Notes)"}</h3>
            <div class="muted">Captures attendance, topics covered &amp; student grasp, and private Teacher–Student meeting notes.</div>
          </div>
          ${waitingRec ? `<span class="pill secondary">Awaiting Details</span>` : ""}
        </div>

        <form id="form-session-log-entry" data-waiting-id="${esc(waitingRec?.id || "")}" style="margin-top:14px;">
          <div class="form-grid">
            ${
              !waitingRec && upcomingPlanned.length > 0
                ? `<label class="field">Planned Slot (Optional)
                    <select name="plannedSessionId" id="sl-planned-select">
                      <option value="">Ad-hoc / Unscheduled session</option>
                      ${upcomingPlanned
                        .map(
                          (s) =>
                            `<option value="${esc(s.id)}" ${draft.plannedSessionId === s.id ? "selected" : ""} data-date="${esc(s.date)}" data-start="${esc(s.startTime)}" data-dur="${s.durationMinutes}" data-courses="${esc((s.courseIds || []).join(","))}">${esc(s.date)} · ${esc(s.startTime)} (${s.durationMinutes}m)</option>`
                        )
                        .join("")}
                    </select>
                  </label>`
                : `<input type="hidden" name="plannedSessionId" value="${esc(waitingRec?.plannedSessionId || "")}" />`
            }
            <label class="field">Session Date
              <input name="date" id="sl-date" type="date" required value="${esc(formDate)}" />
            </label>
            <label class="field">Start Time
              <input name="startTime" id="sl-start" type="time" required value="${esc(formStart)}" />
            </label>
            <label class="field">End Time
              <input name="endTime" id="sl-end" type="time" required value="${esc(formEnd)}" />
            </label>
          </div>

          <div class="sl-subsection">
            <div class="sl-subhead">1. Attendance &amp; Punctuality</div>
            <div class="form-grid">
              <label class="field">Attendance Status
                <select name="punctualityFlag" id="sl-punctuality">
                  <option value="on_time" ${formPunctuality === "on_time" ? "selected" : ""}>Present · On time</option>
                  ${!isParent ? `<option value="late" ${formPunctuality === "late" ? "selected" : ""}>Present · Student Late</option>` : ""}
                  <option value="teacher_delay" ${formPunctuality === "teacher_delay" ? "selected" : ""}>Present · Delay on tutor's end</option>
                </select>
              </label>
              ${
                !isParent
                  ? `<label class="field">Late Minutes (if late)
                      <input name="lateMinutes" id="sl-late-mins" type="number" min="0" max="300" value="${esc(formLateMinutes)}" />
                    </label>
                    <label class="field">Attendance Incident (Optional)
                      <select name="incidentCategory" id="sl-incident">
                        ${INCIDENT_OPTIONS.map((o) => `<option value="${esc(o.key)}">${esc(o.label)}</option>`).join("")}
                      </select>
                    </label>`
                  : ""
              }
            </div>
          </div>

          <div class="sl-subsection">
            <div class="sl-subhead">2. Student Progress &amp; Topic Coverage</div>
            <div class="form-grid">
              <label class="field">Primary Method Used
                <select name="methodUsed" id="sl-method">
                  ${COVERAGE_METHODS.map(
                    (m) =>
                      `<option value="${esc(m.key)}" ${formMethod === m.key ? "selected" : ""}>${esc(m.label)}</option>`
                  ).join("")}
                </select>
              </label>
              <label class="field">Observed Student Progress
                <select name="observedUnderstanding" id="sl-understanding">
                  ${UNDERSTANDING_OPTIONS.map((u) => `<option value="${esc(u.key)}" ${formUnderstanding === u.key ? "selected" : ""}>${esc(u.label)}</option>`).join("")}
                </select>
              </label>
            </div>

            ${
              courses.length > 0
                ? `<div style="margin-top:10px;">
                    <div class="muted" style="margin-bottom:6px;">Courses Covered:</div>
                    <div class="chip-group">
                      ${courses
                        .map(
                          (c) => `<label class="check-chip">
                            <input type="checkbox" class="sl-course-cb" name="courseIds" value="${esc(c.id)}" ${selectedCourseSet.has(c.id) ? "checked" : ""} />
                            <span>${esc(c.code)} · ${esc(c.title)}</span>
                          </label>`
                        )
                        .join("")}
                    </div>
                  </div>`
                : `<p class="muted" style="margin-top:8px;">Add courses under "Courses &amp; Bulk Grades" to tag specific topics here.</p>`
            }

            ${
              availableTopics.length > 0
                ? `<div style="margin-top:10px;">
                    <div class="muted" style="margin-bottom:6px;">Topics Covered (automatically marked Covered &amp; updated with progress rating):</div>
                    <div class="chip-group">
                      ${availableTopics
                        .map((t) => {
                          const checked = (draft.topicIds || waitingRec?.topicIds || []).includes(t.id);
                          return `<label class="check-chip">
                            <input type="checkbox" name="topicIds" value="${esc(t.id)}" ${checked ? "checked" : ""} />
                            <span>${t.chapterOrder}. ${esc(t.title)}</span>
                          </label>`;
                        })
                        .join("")}
                    </div>
                  </div>`
                : ""
            }
          </div>

          <div class="sl-subsection">
            <div class="sl-subhead">3. Meeting Notes (Teacher &amp; Student Only — Hidden from Supervisor)</div>
            <div class="form-grid">
              <label class="field">Observation Tag
                <select name="noteCategory" id="sl-note-cat">
                  <option value="came_prepared" ${formNoteCat === "came_prepared" ? "selected" : ""}>Positive: Came prepared</option>
                  ${noteOptions
                    .filter((n) => n.key !== "came_prepared")
                    .map((n) => `<option value="${esc(n.key)}" ${formNoteCat === n.key ? "selected" : ""}>${esc(n.type === "positive" ? "Positive" : "Concern")}: ${esc(n.label)}</option>`)
                    .join("")}
                </select>
              </label>
              <label class="field" style="grid-column: span 2;">Meeting Notes &amp; Next-Session Action Items (<span id="sl-note-count">${formNoteComment.length}</span>/280)
                <textarea name="noteComment" id="sl-note-comment" maxlength="280" rows="2" placeholder="Summarize what went well, homework assigned, or focus areas for next session...">${esc(formNoteComment)}</textarea>
              </label>
            </div>
          </div>

          <div class="row-between" style="margin-top:14px;">
            <span class="muted">Saves to Cloud &amp; syncs immediately with the Student Android app.</span>
            <button type="submit" class="btn btn-primary">${waitingRec ? "Complete & Sync Session Log" : "Save Session Log"}</button>
          </div>
        </form>
      </section>

      <section class="card" style="margin-top:16px;">
        <div class="row-between">
          <div>
            <h3>Session Log History (${filteredRecords.length})</h3>
            <div class="muted">Review attendance, topic progress, meeting notes, or append follow-up notes.</div>
          </div>
          <div class="row-gap">
            <input id="sl-filter-search" type="search" value="${esc(uiState.search || "")}" placeholder="Search notes or topics..." style="width:190px;" />
            <select id="sl-filter-course" style="width:auto;">
              <option value="">All Courses</option>
              ${courses.map((c) => `<option value="${esc(c.id)}" ${filterCourse === c.id ? "selected" : ""}>${esc(c.code)}</option>`).join("")}
            </select>
            <select id="sl-filter-attendance" style="width:auto;">
              <option value="">All Attendance</option>
              <option value="on_time" ${filterAttendance === "on_time" ? "selected" : ""}>On time</option>
              <option value="late" ${filterAttendance === "late" ? "selected" : ""}>Late</option>
              <option value="teacher_delay" ${filterAttendance === "teacher_delay" ? "selected" : ""}>Tutor delay</option>
              <option value="incident" ${filterAttendance === "incident" ? "selected" : ""}>Has incident</option>
            </select>
          </div>
        </div>

        <div class="sl-history-list" style="margin-top:14px;">
          ${
            filteredRecords.length === 0
              ? `<p class="muted">No matching session logs yet.</p>`
              : filteredRecords
                  .map((rec) => {
                    const recCourses = (rec.courseIds || []).map((id) => courseMap[id]?.code).filter(Boolean);
                    const recTopics = (rec.topicIds || []).map((id) => topicMap[id]).filter(Boolean);
                    const recNotes = sessionNotes.filter(
                      (n) => n.sessionRecordId === rec.id && (!isParent || n.noteType === "positive")
                    );
                    const recIncidents = incidents.filter((i) => i.sessionRecordId === rec.id);
                    const durMins =
                      (rec.actualEndTimeMs || 0) > (rec.actualStartTimeMs || 0)
                        ? Math.round((rec.actualEndTimeMs - rec.actualStartTimeMs) / 60000)
                        : 0;
                    const punctBadge =
                      rec.punctualityFlag === "late"
                        ? `secondary`
                        : rec.punctualityFlag === "teacher_delay"
                        ? `primary`
                        : `tertiary`;
                    const punctLabel =
                      rec.punctualityFlag === "late"
                        ? `Late (+${rec.lateMinutes || 0}m)`
                        : rec.punctualityFlag === "teacher_delay"
                        ? `Tutor Delay`
                        : `On Time`;

                    return `
                      <article class="card card-tint sl-entry-card">
                        <div class="row-between">
                          <div class="row-gap">
                            <strong>${esc(rec.date)}</strong>
                            <span class="mono">${esc(formatTimeMs(rec.actualStartTimeMs))} – ${esc(formatTimeMs(rec.actualEndTimeMs))}${durMins ? ` (${durMins}m)` : ""}</span>
                            <span class="pill ${punctBadge}">${esc(punctLabel)}</span>
                            <span class="pill">${esc(COVERAGE_METHODS.find((m) => m.key === rec.methodUsed)?.label || rec.methodUsed)}</span>
                            ${rec.studentFeedbackSubmitted ? `<span class="pill tertiary">Student Reflected</span>` : `<span class="pill">Pending Reflection</span>`}
                          </div>
                          <div class="row-gap">
                            <input type="number" class="ts-dur-input" data-id="${esc(rec.id)}" value="${durMins || 60}" min="5" max="600" style="width:68px;" title="Duration in minutes" />
                            <button class="btn btn-outline btn-sm btn-save-ts" data-id="${esc(rec.id)}" data-start="${rec.actualStartTimeMs}">Fix Duration</button>
                          </div>
                        </div>

                        <div class="grid-2" style="margin-top:10px;">
                          <div>
                            <div class="stat-label">Student Progress</div>
                            <div style="margin-top:4px; font-size:13px;">
                              <strong>Courses:</strong> ${esc(recCourses.join(", ") || "General")}
                            </div>
                            <div style="margin-top:4px; display:flex; flex-wrap:wrap; gap:6px;">
                              ${
                                recTopics.length === 0
                                  ? `<span class="muted">No specific topics tagged</span>`
                                  : recTopics
                                      .map(
                                        (t) =>
                                          `<span class="pill">${esc(t.title)} · <strong>${esc(t.latestUnderstanding || "covered")}</strong></span>`
                                      )
                                      .join("")
                              }
                            </div>
                            ${recIncidents
                              .map(
                                (inc) => `<div class="muted" style="margin-top:6px;">
                                  Incident: <strong>${esc(inc.category)}</strong> (${esc(inc.studentReason)}) ${inc.voided ? "· VOIDED" : ""}
                                  · ${esc(formatDateTimeMs(inc.occurredAtMs))}
                                </div>`
                              )
                              .join("")}
                          </div>

                          <div>
                            <div class="stat-label">Meeting Notes</div>
                            ${
                              recNotes.length === 0
                                ? `<div class="muted" style="margin-top:4px;">No meeting notes logged for this session.</div>`
                                : recNotes
                                    .map(
                                      (n) => `<div style="margin-top:6px; font-size:13px;">
                                        <span class="pill ${n.noteType === "concern" ? "secondary" : "tertiary"}">${esc(n.category)}</span>
                                        <div style="margin-top:3px;">${esc(n.comment || "Logged without comment")}</div>
                                      </div>`
                                    )
                                    .join("")
                            }
                            <form class="form-inline-note row-gap" data-record-id="${esc(rec.id)}" style="margin-top:8px;">
                              <select name="category" style="width:auto; font-size:12px;">
                                ${noteOptions.map((n) => `<option value="${esc(n.key)}">${esc(n.label)}</option>`).join("")}
                              </select>
                              <input name="comment" maxlength="280" required placeholder="Add meeting note..." style="flex:1; font-size:12px;" />
                              <button type="submit" class="btn btn-outline btn-sm">+ Note</button>
                            </form>
                          </div>
                        </div>
                      </article>
                    `;
                  })
                  .join("")
          }
        </div>
      </section>
    </div>
  `;
}

function captureDraftFromForm() {
  const form = document.getElementById("form-session-log-entry");
  if (!form) return {};
  const fd = new FormData(form);
  return {
    plannedSessionId: (fd.get("plannedSessionId") || "").toString(),
    date: (fd.get("date") || "").toString(),
    startTime: (fd.get("startTime") || "").toString(),
    endTime: (fd.get("endTime") || "").toString(),
    punctualityFlag: (fd.get("punctualityFlag") || "on_time").toString(),
    lateMinutes: (fd.get("lateMinutes") || "0").toString(),
    methodUsed: (fd.get("methodUsed") || "new_material").toString(),
    observedUnderstanding: (fd.get("observedUnderstanding") || "understood").toString(),
    noteCategory: (fd.get("noteCategory") || "came_prepared").toString(),
    noteComment: (fd.get("noteComment") || "").toString(),
    topicIds: fd.getAll("topicIds").map((x) => x.toString())
  };
}

export function bindSessionLogEvents({
  db,
  assignment,
  sessionRecords,
  uiState,
  baseMembersPayload,
  onUiStateChange,
  toast
}) {
  // Character count for meeting notes
  const noteInput = document.getElementById("sl-note-comment");
  const noteCounter = document.getElementById("sl-note-count");
  noteInput?.addEventListener("input", () => {
    if (noteCounter) noteCounter.textContent = String(noteInput.value.length);
  });

  // Auto-fill date/times when selecting a planned slot
  document.getElementById("sl-planned-select")?.addEventListener("change", (e) => {
    const opt = e.target.selectedOptions?.[0];
    if (!opt || !opt.value) return;
    const dateInp = document.getElementById("sl-date");
    const startInp = document.getElementById("sl-start");
    const endInp = document.getElementById("sl-end");
    if (dateInp && opt.dataset.date) dateInp.value = opt.dataset.date;
    if (startInp && opt.dataset.start) {
      startInp.value = opt.dataset.start;
      if (endInp) endInp.value = defaultEndTimeFromStart(opt.dataset.start, Number(opt.dataset.dur || 60));
    }
    const slotCourses = (opt.dataset.courses || "").split(",").filter(Boolean);
    if (slotCourses.length) {
      uiState.selectedCourseIds = slotCourses;
      uiState.draft = captureDraftFromForm();
      onUiStateChange();
    }
  });

  // Update available topics when course selection changes while keeping form draft
  document.querySelectorAll(".sl-course-cb").forEach((cb) => {
    cb.addEventListener("change", () => {
      uiState.selectedCourseIds = Array.from(document.querySelectorAll(".sl-course-cb:checked")).map((c) => c.value);
      uiState.draft = captureDraftFromForm();
      onUiStateChange();
    });
  });

  // Filters (preserve search input focus and caret position)
  document.getElementById("sl-filter-search")?.addEventListener("input", (e) => {
    const pos = e.target.selectionStart ?? e.target.value.length;
    uiState.search = e.target.value;
    uiState.draft = captureDraftFromForm();
    onUiStateChange();
    const nextInput = document.getElementById("sl-filter-search");
    if (nextInput) {
      nextInput.focus();
      try {
        nextInput.setSelectionRange(pos, pos);
      } catch (e) {
        console.warn("Could not keep the cursor position in the search box:", e);
      }
    }
  });
  document.getElementById("sl-filter-course")?.addEventListener("change", (e) => {
    uiState.filterCourse = e.target.value;
    uiState.draft = captureDraftFromForm();
    onUiStateChange();
  });
  document.getElementById("sl-filter-attendance")?.addEventListener("change", (e) => {
    uiState.filterAttendance = e.target.value;
    uiState.draft = captureDraftFromForm();
    onUiStateChange();
  });

  // Main Session Log submission
  document.getElementById("form-session-log-entry")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const form = e.target;
    const waitingId = form.dataset.waitingId || "";
    const fd = new FormData(form);

    const date = (fd.get("date") || "").toString().trim();
    const startTime = (fd.get("startTime") || "17:00").toString().trim();
    const endTime = (fd.get("endTime") || "18:00").toString().trim();
    const startMs = parseDateTimeToMs(date, startTime);
    let endMs = parseDateTimeToMs(date, endTime);
    if (endMs <= startMs) endMs = startMs + 30 * 60000;

    const plannedSessionId = (fd.get("plannedSessionId") || "").toString();
    const punctualityFlag = (fd.get("punctualityFlag") || "on_time").toString();
    const lateMinutes = punctualityFlag === "late" ? Math.min(300, Math.max(0, parseInt(fd.get("lateMinutes") || "0", 10) || 0)) : 0;
    const methodUsed = (fd.get("methodUsed") || "new_material").toString();
    const observedUnderstanding = (fd.get("observedUnderstanding") || "understood").toString();
    const courseIds = fd.getAll("courseIds").map((x) => x.toString()).filter(Boolean).slice(0, 10);
    const topicIds = fd.getAll("topicIds").map((x) => x.toString()).filter(Boolean).slice(0, 30);
    const noteCategory = (fd.get("noteCategory") || "came_prepared").toString();
    const noteComment = (fd.get("noteComment") || "").toString().trim().slice(0, 280);
    const incidentCategory = (fd.get("incidentCategory") || "").toString();

    let recordId = waitingId;
    if (waitingId) {
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "session_records", waitingId), {
        date,
        actualStartTimeMs: startMs,
        actualEndTimeMs: endMs,
        punctualityFlag,
        lateMinutes,
        courseIds,
        topicIds,
        methodUsed,
        detailState: "completed",
        updatedAt: serverTimestamp()
      });
    } else {
      const recRef = await addDoc(collection(db, "tutoring_assignments", assignment.id, "session_records"), {
        plannedSessionId,
        date,
        actualStartTimeMs: startMs,
        actualEndTimeMs: endMs,
        punctualityFlag,
        lateMinutes,
        courseIds,
        topicIds,
        methodUsed,
        detailState: "completed",
        studentFeedbackSubmitted: false,
        ...baseMembersPayload(assignment),
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      });
      recordId = recRef.id;
    }

    const batch = writeBatch(db);
    let batchOps = 0;

    // Mark covered topics & record teacher-observed progress
    for (const tid of topicIds) {
      batch.update(doc(db, "tutoring_assignments", assignment.id, "topics", tid), {
        covered: true,
        latestUnderstanding: observedUnderstanding,
        updatedAt: serverTimestamp()
      });
      batchOps++;
    }

    // Mark planned slot completed if linked
    if (plannedSessionId) {
      batch.update(doc(db, "tutoring_assignments", assignment.id, "planned_sessions", plannedSessionId), {
        status: "completed",
        updatedAt: serverTimestamp()
      });
      batchOps++;
    }

    if (batchOps > 0) {
      await batch.commit();
    }

    // Save Meeting Notes into session_notes (Teacher + Student only, NEVER Supervisor)
    if (noteComment.length > 0) {
      const catMeta = NOTE_CATEGORIES.find((n) => n.key === noteCategory);
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "session_notes"), {
        sessionRecordId: recordId,
        noteType: catMeta?.type || "positive",
        category: noteCategory,
        comment: noteComment,
        teacherUid: assignment.teacherUid,
        studentUid: assignment.studentUid || "",
        memberUids: [assignment.teacherUid, assignment.studentUid].filter(Boolean),
        createdAt: serverTimestamp()
      });
    }

    // Log attendance incident if selected or if late >= 15m
    const resolvedIncidentCat =
      incidentCategory || (punctualityFlag === "late" && lateMinutes >= 15 && assignment.mode !== "parent" ? "late_15_plus" : "");
    if (resolvedIncidentCat && assignment.mode !== "parent") {
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "incidents"), {
        sessionRecordId: recordId,
        category: resolvedIncidentCat,
        studentReason: "pending",
        voided: false,
        occurredAtMs: startMs,
        teacherUid: assignment.teacherUid,
        studentUid: assignment.studentUid || "",
        memberUids: [assignment.teacherUid, assignment.studentUid].filter(Boolean),
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      });
    }

    uiState.selectedCourseIds = [];
    uiState.draft = null;
    toast("Session log saved & synced with Android");
  });

  // Inline follow-up meeting note per session entry
  document.querySelectorAll(".form-inline-note").forEach((form) => {
    form.addEventListener("submit", async (e) => {
      e.preventDefault();
      const recId = form.dataset.recordId;
      const fd = new FormData(form);
      const category = (fd.get("category") || "came_prepared").toString();
      const comment = (fd.get("comment") || "").toString().trim().slice(0, 280);
      if (!recId || !comment) return;
      const catMeta = NOTE_CATEGORIES.find((n) => n.key === category);
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "session_notes"), {
        sessionRecordId: recId,
        noteType: catMeta?.type || "positive",
        category,
        comment,
        teacherUid: assignment.teacherUid,
        studentUid: assignment.studentUid || "",
        memberUids: [assignment.teacherUid, assignment.studentUid].filter(Boolean),
        createdAt: serverTimestamp()
      });
      toast("Meeting note added");
    });
  });

  // Post-facto duration fix buttons inside Session Log history
  document.querySelectorAll(".sl-history-list .btn-save-ts").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const id = btn.dataset.id;
      const startMs = parseInt(btn.dataset.start, 10);
      const durInput = document.querySelector(`.sl-history-list .ts-dur-input[data-id="${id}"]`);
      const durMins = Math.min(600, Math.max(5, parseInt(durInput?.value || "60", 10)));
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "session_records", id), {
        actualEndTimeMs: startMs + durMins * 60000,
        updatedAt: serverTimestamp()
      });
      toast("Session duration updated");
    });
  });
}
