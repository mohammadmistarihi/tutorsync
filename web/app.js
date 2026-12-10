import {
  onAuthStateChanged,
  signInWithPopup,
  signOut
} from "https://www.gstatic.com/firebasejs/11.6.1/firebase-auth.js";
import {
  addDoc,
  arrayUnion,
  collection,
  deleteDoc,
  deleteField,
  doc,
  getDoc,
  getDocs,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  writeBatch
} from "https://www.gstatic.com/firebasejs/11.6.1/firebase-firestore.js";
import { auth, db, googleProvider } from "./firebase-config.js";
import {
  COVERAGE_METHODS,
  MATERIAL_FOLDERS,
  NOTE_CATEGORIES,
  buildDescriptiveReportDraft,
  computeCourseStandings,
  computeHonestCorrelation,
  countActiveAgedIncidents,
  countRecentLates
} from "./analytics.js";
import { bindSessionLogEvents, renderSessionLogComponent } from "./session-log.js";
import { todayLocalIso } from "./dates.js";

const state = {
  user: null,
  authReady: false,
  assignments: [],
  selectedAssignmentId: null,
  roleOverride: null,
  activeTab: "overview",
  hasPendingWrites: false,
  sessionLogUi: {
    filterCourse: "",
    filterAttendance: "",
    search: "",
    selectedCourseIds: []
  },
  data: {
    courses: [],
    topics: [],
    assessments: [],
    weeklyPlans: [],
    plannedSessions: [],
    sessionRecords: [],
    comprehensionEntries: [],
    sessionNotes: [],
    incidents: [],
    checkIns: [],
    escalations: [],
    rescheduleRequests: [],
    materials: [],
    teachingFeedback: [],
    teachingFeedbackMonthly: [],
    studyLogs: []
  },
  lastSyncedKey: "",
  lastFeedbackCatchUpKey: ""
};

let unsubAssignments = null;
let unsubSubcollections = [];

function esc(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

// Fix 11: a material's link is clickable only if it is a secure web address
// (https://). Anything else, e.g. "javascript:..." which would run code when
// clicked, is shown as plain text instead. Android already opens links only as
// web addresses.
function materialLinkHtml(m) {
  const url = String(m.driveUrl ?? "").trim();
  if (/^https:\/\//i.test(url)) {
    return `<a href="${esc(url)}" target="_blank" rel="noopener">${esc(m.title)} ↗</a>`;
  }
  return `${esc(m.title)} <span class="muted">— ${esc(url)} (not a secure web link)</span>`;
}

// Line shown under exam readiness when some covered topics have no rating yet.
// Returns "" when every covered topic is rated.
function unratedTopicsNote(s, forStudent = false) {
  const n = s.unratedCoveredCount || 0;
  if (n === 0) return "";
  const text = forStudent
    ? `${n} covered ${n === 1 ? "topic" : "topics"} you haven't rated yet`
    : `${n} of ${s.coveredExaminableCount} covered ${s.coveredExaminableCount === 1 ? "topic" : "topics"} not yet rated by the student`;
  return `<div class="muted" style="margin-top:4px;">⚠ ${esc(text)}</div>`;
}

// Teacher-only line showing the total of the entered assessment weights.
// Warns when it is not 100%, because standing figures quietly treat a smaller
// total as 100. Nothing is shown for a course with no assessments yet.
// Same wording on the Android courses screen.
function weightTotalNote(s) {
  if (s.assessments.length === 0) return "";
  if (!s.weightsNeedAttention) {
    return `<div class="muted" style="margin-top:4px;">✓ Weights add up to 100%</div>`;
  }
  const total = Number(s.totalEnteredWeight.toFixed(1));
  return `<div class="card card-warn" style="margin-top:8px; padding:8px;">⚠ Assessment weights add up to <strong>${esc(total)}%</strong>, not 100%. Standing and "needed" figures are unreliable until this is fixed.</div>`;
}

// What to show in the "Needed for target" box: the big value and the small line under it.
// Over 100% needed is impossible, and 0% or less means the target is already secured,
// so neither is shown as a raw percentage. Same rules on the Android courses screen.
function neededForTargetDisplay(s) {
  const needed = s.requiredAverageOnRemaining;
  const left = `${Math.round(s.remainingWeight)}% left`;
  if (needed === null) return { big: "—", small: left };
  if (needed > 100) return { big: "Out of reach", small: `Best possible now: ${Math.round(s.maxReachableGrade)}%` };
  if (needed <= 0) return { big: "Secured ✓", small: "Target reached even with 0% on the rest" };
  return { big: `${Math.round(needed)}%`, small: left };
}

function toast(message) {
  const root = document.getElementById("toast-root");
  if (!root) return;
  const el = document.createElement("div");
  el.className = "toast";
  el.textContent = message;
  root.appendChild(el);
  setTimeout(() => el.remove(), 3500);
}

function todayIso() {
  // Local date, not UTC: see web/dates.js.
  return todayLocalIso();
}

function formatTs(ts) {
  if (!ts) return "Pending sync";
  const d = typeof ts.toDate === "function" ? ts.toDate() : new Date(ts);
  return d.toLocaleString([], { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });
}

function formatTimeMs(ms) {
  if (!ms || ms <= 0) return "—";
  return new Date(ms).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}

function formatDateTimeMs(ms) {
  if (!ms || ms <= 0) return "—";
  return new Date(ms).toLocaleString([], { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });
}

const INVITE_VALID_DAYS = 7;

// Invite codes act as the password for joining an assignment, so they use the
// browser's secure random source (not Math.random) and 10 characters
// (32^10, about a million billion possibilities). 256 divides evenly by 32,
// so every character is equally likely. Same rules in TutorRepository.kt.
function generateInviteCode(prefix) {
  const chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = crypto.getRandomValues(new Uint8Array(10));
  let out = prefix;
  for (const b of bytes) {
    out += chars[b % chars.length];
  }
  return out;
}

function currentAssignment() {
  if (!state.assignments.length) return null;
  return state.assignments.find((a) => a.id === state.selectedAssignmentId) || state.assignments[0];
}

function availableRoles(assignment) {
  if (!assignment || !state.user) return [];
  const uid = state.user.uid;
  const roles = [];
  if (assignment.teacherUid === uid) roles.push("teacher");
  if (assignment.studentUid === uid) roles.push("student");
  if (assignment.supervisorUid === uid && assignment.mode !== "parent") roles.push("supervisor");
  // Fix 22: no seat means no role. The page then says so, rather than quietly
  // showing empty student screens and hiding the misconfiguration.
  return roles;
}

function effectiveRole(assignment) {
  const roles = availableRoles(assignment);
  if (state.roleOverride && roles.includes(state.roleOverride)) return state.roleOverride;
  return roles[0] || null;
}

function clearSubcollectionListeners() {
  for (const unsub of unsubSubcollections) {
    try {
      unsub();
    } catch (e) {
      console.warn("Could not stop a live update (probably already stopped):", e);
    }
  }
  unsubSubcollections = [];
}

function resetDataState() {
  for (const key of Object.keys(state.data)) state.data[key] = [];
}

// Fix 18: Firestore refuses a batch of more than 500 saves, so long lists of
// updates are saved in chunks of 400, one batch after another. Only for saves
// that are safe to repeat (if a chunk fails, the next run finishes the job).
const CHUNK_SIZE = 400;
function chunk(list, size = CHUNK_SIZE) {
  const out = [];
  for (let i = 0; i < list.length; i += size) out.push(list.slice(i, i + size));
  return out;
}
async function commitInChunks(updates, what) {
  for (const part of chunk(updates)) {
    const batch = writeBatch(db);
    part.forEach(({ ref, data }) => batch.update(ref, data));
    try {
      await batch.commit();
    } catch (e) {
      console.error(`Could not save part of the ${what} (${part.length} records):`, e);
    }
  }
}

async function syncMemberUidsAcrossAssignment(assignment) {
  if (!assignment || !state.user || assignment.teacherUid !== state.user.uid) return;
  const allMembers = [assignment.teacherUid, assignment.studentUid, assignment.supervisorUid].filter(Boolean);
  const tsMembers = [assignment.teacherUid, assignment.studentUid].filter(Boolean);
  const tSupMembers = [assignment.teacherUid, assignment.supervisorUid].filter(Boolean);

  const sharedCols = [
    "courses", "topics", "assessments", "weekly_plans", "planned_sessions",
    "session_records", "comprehension_entries", "reschedule_requests",
    "materials", "teaching_feedback_monthly", "study_logs"
  ];

  // Fix 18: collect the updates, then save them in chunks (see commitInChunks).
  const updates = [];

  for (const colName of sharedCols) {
    try {
      const snap = await getDocs(
        query(
          collection(db, "tutoring_assignments", assignment.id, colName),
          where("memberUids", "array-contains", state.user.uid)
        )
      );
      snap.forEach((d) => {
        const cur = d.data().memberUids || [];
        if (cur.length !== allMembers.length || !allMembers.every((u) => cur.includes(u))) {
          updates.push({
            ref: d.ref,
            data: {
              studentUid: assignment.studentUid || "",
              supervisorUid: assignment.supervisorUid || "",
              memberUids: allMembers
            }
          });
        }
      });
    } catch (e) {
      console.error(`Member sync: could not read ${colName} to update their member list:`, e);
    }
  }

  for (const colName of ["session_notes", "incidents"]) {
    try {
      const snap = await getDocs(
        query(
          collection(db, "tutoring_assignments", assignment.id, colName),
          where("memberUids", "array-contains", state.user.uid)
        )
      );
      snap.forEach((d) => {
        const cur = d.data().memberUids || [];
        if (cur.length !== tsMembers.length || !tsMembers.every((u) => cur.includes(u))) {
          updates.push({
            ref: d.ref,
            data: {
              studentUid: assignment.studentUid || "",
              memberUids: tsMembers
            }
          });
        }
      });
    } catch (e) {
      console.error(`Member sync: could not read ${colName} to update their member list:`, e);
    }
  }

  for (const colName of ["check_ins", "escalations"]) {
    try {
      const snap = await getDocs(
        query(
          collection(db, "tutoring_assignments", assignment.id, colName),
          where("memberUids", "array-contains", state.user.uid)
        )
      );
      snap.forEach((d) => {
        const cur = d.data().memberUids || [];
        if (cur.length !== tSupMembers.length || !tSupMembers.every((u) => cur.includes(u))) {
          updates.push({
            ref: d.ref,
            data: {
              supervisorUid: assignment.supervisorUid || "",
              memberUids: tSupMembers
            }
          });
        }
      });
    } catch (e) {
      console.error(`Member sync: could not read ${colName} to update their member list:`, e);
    }
  }

  // Teaching feedback is not touched here: the teacher cannot see or edit it.
  // The student's app catches it up instead (catchUpFeedbackForSupervisor, fix 8).

  await commitInChunks(updates, "member sync");
}

// Fix 8: feedback the student wrote before the supervisor joined names no
// supervisor, so the supervisor cannot see it. Only the student can see his own
// feedback, so the student's app adds the supervisor to it. The rules allow
// changing only the supervisor fields, and only to the workspace's real supervisor.
// Same in TutorRepository.kt (catchUpFeedbackForSupervisor).
async function catchUpFeedbackForSupervisor(assignment) {
  const uid = state.user?.uid;
  if (!uid || assignment.studentUid !== uid || !assignment.supervisorUid) return;
  try {
    const snap = await getDocs(
      query(
        collection(db, "tutoring_assignments", assignment.id, "teaching_feedback"),
        where("memberUids", "array-contains", uid)
      )
    );
    const behind = snap.docs.filter((d) => d.data().supervisorUid !== assignment.supervisorUid);
    if (behind.length === 0) return;
    const batch = writeBatch(db);
    behind.forEach((d) => {
      batch.update(d.ref, {
        supervisorUid: assignment.supervisorUid,
        memberUids: [uid, assignment.supervisorUid]
      });
    });
    await batch.commit();
  } catch (e) {
    console.error("Could not share earlier feedback with the supervisor:", e);
  }
}

function subscribeAssignmentStreams(assignment) {
  clearSubcollectionListeners();
  resetDataState();
  if (!assignment || !state.user) return;
  const uid = state.user.uid;

  if (assignment.teacherUid === uid) {
    const key = `${assignment.id}:${[...(assignment.memberUids || [])].sort().join(",")}`;
    if (key !== state.lastSyncedKey && (assignment.memberUids || []).length > 1) {
      state.lastSyncedKey = key;
      syncMemberUidsAcrossAssignment(assignment);
    }
  }

  if (assignment.studentUid === uid && assignment.supervisorUid) {
    const key = `${assignment.id}:${assignment.supervisorUid}`;
    if (key !== state.lastFeedbackCatchUpKey) {
      state.lastFeedbackCatchUpKey = key;
      catchUpFeedbackForSupervisor(assignment);
    }
  }

  const attach = (colName, dataKey) => {
    const q = query(
      collection(db, "tutoring_assignments", assignment.id, colName),
      where("memberUids", "array-contains", uid)
    );
    const unsub = onSnapshot(
      q,
      (snap) => {
        state.data[dataKey] = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
        render();
      },
      (err) => {
        console.warn(`Stream ${colName}:`, err?.message);
      }
    );
    unsubSubcollections.push(unsub);
  };

  attach("courses", "courses");
  attach("topics", "topics");
  attach("assessments", "assessments");
  attach("weekly_plans", "weeklyPlans");
  attach("planned_sessions", "plannedSessions");
  attach("session_records", "sessionRecords");
  attach("comprehension_entries", "comprehensionEntries");
  attach("reschedule_requests", "rescheduleRequests");
  attach("materials", "materials");
  attach("teaching_feedback_monthly", "teachingFeedbackMonthly");
  attach("study_logs", "studyLogs");

  // Strict visibility matrix subscriptions
  if (assignment.teacherUid === uid || assignment.studentUid === uid) {
    attach("session_notes", "sessionNotes");
    attach("incidents", "incidents");
  }
  if (assignment.teacherUid === uid || assignment.supervisorUid === uid) {
    attach("check_ins", "checkIns");
    attach("escalations", "escalations");
  }
  if (assignment.studentUid === uid || assignment.supervisorUid === uid) {
    attach("teaching_feedback", "teachingFeedback");
  }
}

function startAssignmentsListener(user) {
  if (unsubAssignments) unsubAssignments();
  clearSubcollectionListeners();

  const q = query(
    collection(db, "tutoring_assignments"),
    where("memberUids", "array-contains", user.uid)
  );
  let activeSubId = "";
  unsubAssignments = onSnapshot(
    q,
    { includeMetadataChanges: true },
    (snap) => {
      state.hasPendingWrites = snap.metadata.hasPendingWrites;
      state.assignments = snap.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => (b.updatedAt?.seconds || 0) - (a.updatedAt?.seconds || 0));

      const active = currentAssignment();
      if (active && active.id !== activeSubId) {
        activeSubId = active.id;
        state.selectedAssignmentId = active.id;
        subscribeAssignmentStreams(active);
      } else if (!active) {
        activeSubId = "";
        clearSubcollectionListeners();
        resetDataState();
      }
      render();
    },
    (err) => {
      toast(err.message || "Error loading assignments");
    }
  );
}

onAuthStateChanged(auth, (user) => {
  state.user = user;
  state.authReady = true;
  if (user) {
    startAssignmentsListener(user);
  } else {
    if (unsubAssignments) unsubAssignments();
    unsubAssignments = null;
    clearSubcollectionListeners();
    state.assignments = [];
    resetDataState();
    render();
  }
});

// --- ACTIONS ---

async function handleSignIn() {
  try {
    await signInWithPopup(auth, googleProvider);
  } catch (e) {
    toast(e.message || "Sign-in cancelled or failed");
  }
}

async function handleSignOut() {
  try {
    await signOut(auth);
  } catch (e) {
    toast(e.message || "Sign-out failed");
  }
}

async function createAssignment(title, mode, studentName, linkSelfAsStudent) {
  const uid = state.user.uid;
  const studentUid = mode === "solo" || linkSelfAsStudent ? uid : "";
  const studentCode = generateInviteCode("STU");
  const supervisorCode = generateInviteCode("SUP");
  const members = [...new Set([uid, studentUid].filter(Boolean))];
  const teacherName = (state.user.displayName || "Tutor").slice(0, 80);

  const ref = await addDoc(collection(db, "tutoring_assignments"), {
    teacherUid: uid,
    studentUid,
    supervisorUid: "",
    memberUids: members,
    title: title.trim().slice(0, 120),
    teacherName,
    studentName: (studentName || "").trim().slice(0, 80),
    supervisorName: "",
    mode,
    status: "active",
    startDate: todayIso(),
    studentInviteCode: studentCode,
    supervisorInviteCode: supervisorCode,
    lateThresholdCount: 3,
    lateThresholdWeeks: 2,
    noShowThresholdCount: 2,
    noShowThresholdWeeks: 4,
    agingWeeks: 7,
    reportStatus: "not_started",
    descriptiveReportText: "",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  });

  if (mode !== "solo") {
    // Invites expire after 7 days; the database rules refuse invites without
    // an expiry or with one further ahead. Same in TutorRepository.kt.
    const expiresAt = new Date(Date.now() + INVITE_VALID_DAYS * 24 * 60 * 60 * 1000);
    await setDoc(doc(db, "assignment_invites", studentCode), {
      assignmentId: ref.id,
      role: "student",
      assignmentTitle: title.trim().slice(0, 120),
      teacherName: teacherName || "Tutor",
      createdByUid: uid,
      createdAt: serverTimestamp(),
      expiresAt
    });
    if (mode === "teacher_student") {
      await setDoc(doc(db, "assignment_invites", supervisorCode), {
        assignmentId: ref.id,
        role: "supervisor",
        assignmentTitle: title.trim().slice(0, 120),
        teacherName: teacherName || "Tutor",
        createdByUid: uid,
        createdAt: serverTimestamp(),
        expiresAt
      });
    }
  }
  state.selectedAssignmentId = ref.id;
  toast("Workspace created & synced with Android");
}

async function redeemInviteCode(codeRaw) {
  const code = codeRaw.trim().toUpperCase();
  if (!/^[A-Z0-9_-]+$/.test(code)) throw new Error("Invalid invite code format");
  // The database rules refuse to say whether a wrong or expired code exists
  // (so codes cannot be probed), so both cases arrive as a refusal.
  const invalidCodeMessage = "This code is invalid or has expired. Ask the teacher for a new one.";
  let invSnap;
  try {
    invSnap = await getDoc(doc(db, "assignment_invites", code));
  } catch (e) {
    console.error("Invite lookup refused:", e);
    throw new Error(invalidCodeMessage);
  }
  if (!invSnap.exists()) throw new Error(invalidCodeMessage);
  const inv = invSnap.data();
  const uid = state.user.uid;
  const displayName = (state.user.displayName || "Participant").slice(0, 80);

  // Claim the seat and use up the invite in one batch: the database rules
  // only accept a seat claim that deletes a valid invite in the same save.
  // Same in TutorRepository.kt.
  const updates =
    inv.role === "supervisor"
      ? {
          supervisorUid: uid,
          supervisorName: displayName,
          memberUids: arrayUnion(uid),
          joinInviteCode: code,
          updatedAt: serverTimestamp()
        }
      : {
          studentUid: uid,
          studentName: displayName,
          memberUids: arrayUnion(uid),
          joinInviteCode: code,
          updatedAt: serverTimestamp()
        };
  const batch = writeBatch(db);
  batch.update(doc(db, "tutoring_assignments", inv.assignmentId), updates);
  batch.delete(doc(db, "assignment_invites", code));
  try {
    await batch.commit();
  } catch (e) {
    console.error("Join refused:", e);
    throw new Error("Could not join: the seat may already be taken, or the code was just used.");
  }
  state.selectedAssignmentId = inv.assignmentId;
  toast("Joined workspace! Syncing...");
}

// Teacher replaces the invite code for an empty seat ("student" or "supervisor"),
// e.g. after the old one expired. Step 1 (one batch): create the new invite and
// save the new code on the assignment. Step 2 (separate save): delete the old
// invite so its code stops working. Step 2 is separate because the rules refuse
// to delete an invite that is already gone, which must not block the new code.
// Same in TutorRepository.kt (replaceInviteCode).
async function replaceInviteCode(assignment, seat) {
  const isSupervisor = seat === "supervisor";
  const field = isSupervisor ? "supervisorInviteCode" : "studentInviteCode";
  const oldCode = assignment[field] || "";
  const newCode = generateInviteCode(isSupervisor ? "SUP" : "STU");
  const expiresAt = new Date(Date.now() + INVITE_VALID_DAYS * 24 * 60 * 60 * 1000);

  const batch = writeBatch(db);
  batch.set(doc(db, "assignment_invites", newCode), {
    assignmentId: assignment.id,
    role: isSupervisor ? "supervisor" : "student",
    assignmentTitle: (assignment.title || "Tutoring").slice(0, 120),
    teacherName: (assignment.teacherName || "Tutor").slice(0, 80),
    createdByUid: state.user.uid,
    createdAt: serverTimestamp(),
    expiresAt
  });
  batch.update(doc(db, "tutoring_assignments", assignment.id), {
    [field]: newCode,
    updatedAt: serverTimestamp()
  });
  await batch.commit();

  if (oldCode) {
    try {
      await deleteDoc(doc(db, "assignment_invites", oldCode));
    } catch (e) {
      console.warn("Old invite not deleted (it may already be gone):", oldCode, e);
    }
  }
  toast(`New ${isSupervisor ? "supervisor" : "student"} code created`);
}

// One seat's invite display in the top bar. A filled seat shows "joined";
// an empty seat shows its code, plus a "New code" button for the teacher.
// Codes are shown only to the teacher: they act as passwords for the seat.
function inviteSeatHtml(assignment, role, seat) {
  const isSupervisor = seat === "supervisor";
  const seatExists = isSupervisor ? assignment.mode === "teacher_student" : assignment.mode !== "solo";
  if (!seatExists) return "";
  const label = isSupervisor ? "Supervisor" : "Student";
  const filled = isSupervisor ? assignment.supervisorUid : assignment.studentUid;
  if (filled) return `<span class="pill">${label}: joined ✓</span>`;
  if (role !== "teacher") return "";
  const code = isSupervisor ? assignment.supervisorInviteCode : assignment.studentInviteCode;
  return `<span class="pill">${label} Code: <strong class="mono">${esc(code || "—")}</strong></span>
    <button class="btn btn-outline btn-sm btn-new-invite" data-seat="${seat}">New code</button>`;
}

function inviteCodesHtml(assignment, role) {
  const seats = inviteSeatHtml(assignment, role, "student") + inviteSeatHtml(assignment, role, "supervisor");
  const showsButton = seats.includes("btn-new-invite");
  return seats + (showsButton
    ? `<div class="muted" style="width:100%; font-size:12px;">Codes expire 7 days after they're made. If one stops working, make a new one.</div>`
    : "");
}

// Fix 9: whoever acted last on a reschedule request waits; the other person
// (teacher or student) answers. Older requests without lastActorUid count the
// requester as the last actor. The database rules enforce the same thing.
// Same in FeedbackAndScheduleScreen.kt.
function isOpenReschedule(r) {
  return r.state === "requested" || r.state === "counter_proposed";
}

function canAnswerReschedule(r) {
  const uid = state.user?.uid;
  if (!uid || !isOpenReschedule(r)) return false;
  if (uid !== r.teacherUid && uid !== r.studentUid) return false;
  return uid !== (r.lastActorUid || r.requesterUid);
}

// Fix 15b: deleting a topic or course. Like deleting a folder, what belongs to it
// goes too, after a warning that names it all, in one save (all or nothing).
// Session history blocks a delete, because reports are built from it: session
// records, the student's comprehension ratings and study logs. A course's planned
// sessions also block it (they carry the student's alarms; delete them first).
// Nothing is left pointing at something that is gone.
function countPhrase(n, one, many) {
  return n > 0 ? [`${n} ${n === 1 ? one : many}`] : [];
}

const overlaps = (list, ids) => (list || []).some((id) => ids.includes(id));

// What deleting a topic would do: `blockers` (history that stops it), and the
// assessments and planned sessions it must be taken off.
function topicDeletePlan(topicId, data) {
  const ids = [topicId];
  const historyRecords = data.sessionRecords.filter((r) => overlaps(r.topicIds, ids));
  const ratings = data.comprehensionEntries.filter((c) => c.topicId === topicId);
  return {
    blockers: [
      ...countPhrase(historyRecords.length, "session record", "session records"),
      ...countPhrase(ratings.length, "comprehension rating", "comprehension ratings")
    ],
    assessmentsToUpdate: data.assessments.filter((a) => overlaps(a.coveredTopicIds, ids)),
    sessionsToUpdate: data.plannedSessions.filter((s) => overlaps(s.topicIds, ids)),
    topicIds: ids
  };
}

// What deleting a course would do: `blockers`, and what goes with it. Its topics
// are also taken off any other assessment or planned session that lists them.
function courseDeletePlan(courseId, data) {
  const is = (x) => x.courseId === courseId;
  const topics = data.topics.filter(is);
  const topicIds = topics.map((t) => t.id);
  const assessments = data.assessments.filter(is);
  const touchesCourse = (x) => (x.courseIds || []).includes(courseId) || overlaps(x.topicIds, topicIds);
  return {
    blockers: [
      ...countPhrase(data.plannedSessions.filter((s) => (s.courseIds || []).includes(courseId)).length, "planned session", "planned sessions"),
      ...countPhrase(data.sessionRecords.filter(touchesCourse).length, "session record", "session records"),
      ...countPhrase(
        data.comprehensionEntries.filter((c) => is(c) || topicIds.includes(c.topicId)).length,
        "comprehension rating",
        "comprehension ratings"
      ),
      ...countPhrase(data.studyLogs.filter(is).length, "study log", "study logs")
    ],
    topics,
    assessments,
    scoredCount: assessments.filter((a) => a.score !== null && a.score !== undefined).length,
    materials: data.materials.filter(is),
    otherAssessmentsToUpdate: data.assessments.filter((a) => !is(a) && overlaps(a.coveredTopicIds, topicIds)),
    sessionsToUpdate: data.plannedSessions.filter(
      (s) => !(s.courseIds || []).includes(courseId) && overlaps(s.topicIds, topicIds)
    ),
    topicIds
  };
}

// Fix 15c: what deleting a planned session would do. `blocker` is a reason it
// cannot be deleted (or ""); `materials` are links attached to it, which stay
// but lose their link to the session.
function sessionDeletePlan(sessionId, data) {
  const s = data.plannedSessions.find((x) => x.id === sessionId);
  if (!s) return { blocker: "This session no longer exists.", materials: [] };
  let blocker = "";
  if (s.status !== "planned" || data.sessionRecords.some((r) => r.plannedSessionId === sessionId)) {
    blocker = "This session has already started; it is part of the session history.";
  } else if (
    data.rescheduleRequests.some(
      (r) => r.plannedSessionId === sessionId && (r.state === "requested" || r.state === "counter_proposed")
    )
  ) {
    blocker = "Answer the open reschedule request for this session first.";
  }
  return { blocker, materials: data.materials.filter((m) => m.plannedSessionId === sessionId) };
}

// A course in the same semester with the same code or the same title, ignoring
// capitals and extra spaces; null if there is none. Same rule in
// CoursesAndGradesScreen.kt.
function findDuplicateCourse(courses, code, title, semester) {
  const norm = (v) => (v || "").toString().trim().replace(/\s+/g, " ").toUpperCase();
  return (
    (courses || []).find(
      (c) =>
        norm(c.semester) === norm(semester) &&
        (norm(c.code) === norm(code) || (norm(title) !== "" && norm(c.title) === norm(title)))
    ) || null
  );
}

function joinPhrases(parts) {
  return parts.length <= 1 ? parts.join("") : `${parts.slice(0, -1).join(", ")} and ${parts[parts.length - 1]}`;
}

// Fix 15: delete one document, show the result, and log any failure.
async function deleteWithMessage(ref, btn, doneMessage) {
  btn.disabled = true;
  try {
    await deleteDoc(ref);
    toast(doneMessage);
  } catch (e) {
    console.error("Could not delete:", ref.path, e);
    toast("Could not delete. Nothing was changed. Please try again.");
    btn.disabled = false;
  }
}

function baseMembersPayload(a) {
  return {
    teacherUid: a.teacherUid,
    studentUid: a.studentUid || "",
    supervisorUid: a.supervisorUid || "",
    memberUids: a.memberUids || [a.teacherUid]
  };
}

// --- RENDERERS ---

function render() {
  const root = document.getElementById("app");
  if (!root) return;

  if (!state.authReady) {
    root.innerHTML = `<div class="boot-screen"><div class="spinner"></div><p>Loading TutorSync...</p></div>`;
    return;
  }

  if (!state.user) {
    root.innerHTML = `
      <main class="auth-shell">
        <section class="auth-card">
          <div class="brand-eyebrow">TutorSync · Web Portal</div>
          <h1>Evidence-Driven Tutoring, Synced Everywhere</h1>
          <p class="subtitle">Sign in with Google to access the Teacher command desk, Supervisor oversight dashboard, or read-only Student view—live-synced with the Android app.</p>
          <div class="feature-pills">
            <span class="pill primary">Bulk Table Grading</span>
            <span class="pill tertiary">4-Folder Course File</span>
            <span class="pill secondary">Supervisor Escalations</span>
          </div>
          <button id="btn-google-signin" class="btn btn-primary btn-block">Sign in with Google</button>
        </section>
      </main>
    `;
    document.getElementById("btn-google-signin")?.addEventListener("click", handleSignIn);
    return;
  }

  const assignment = currentAssignment();
  if (!assignment) {
    root.innerHTML = renderOnboarding();
    bindOnboardingEvents();
    return;
  }

  const roles = availableRoles(assignment);
  if (roles.length === 0) {
    root.innerHTML = renderNoAccess(assignment);
    bindLayoutEvents(assignment, null, []);
    return;
  }
  const role = effectiveRole(assignment);
  const tabs = getTabsForRole(role, assignment);
  if (!tabs.some((t) => t.key === state.activeTab)) {
    state.activeTab = tabs[0].key;
  }

  const standings = computeCourseStandings(
    state.data.courses,
    state.data.topics,
    state.data.assessments,
    state.data.materials,
    state.data.comprehensionEntries
  );
  const correlation = computeHonestCorrelation(
    state.data.assessments,
    state.data.sessionRecords,
    state.data.incidents
  );

  root.innerHTML = `
    <div class="app-layout">
      <aside class="sidebar">
        <div class="sidebar-brand">
          <div>
            <div class="brand-eyebrow">TutorSync</div>
            <h2>Web Portal</h2>
          </div>
          <span class="sync-badge ${state.hasPendingWrites ? "pending" : ""}">
            ${state.hasPendingWrites ? "Queued" : "Live Sync"}
          </span>
        </div>

        <label class="field">
          Workspace
          <select id="workspace-select">
            ${state.assignments
              .map(
                (a) =>
                  `<option value="${esc(a.id)}" ${a.id === assignment.id ? "selected" : ""}>${esc(a.title)} (${esc(a.mode)})</option>`
              )
              .join("")}
          </select>
        </label>

        ${
          roles.length > 1
            ? `<label class="field">
                Active Role View
                <select id="role-select">
                  ${roles
                    .map(
                      (r) =>
                        `<option value="${esc(r)}" ${r === role ? "selected" : ""}>${esc(r.toUpperCase())}</option>`
                    )
                    .join("")}
                </select>
              </label>`
            : `<div class="pill primary">Role: ${esc(role.toUpperCase())}</div>`
        }

        <nav class="nav-list">
          ${tabs
            .map(
              (t) =>
                `<button class="nav-item ${state.activeTab === t.key ? "active" : ""}" data-tab="${esc(t.key)}">${esc(t.label)}</button>`
            )
            .join("")}
        </nav>

        <div class="sidebar-footer">
          <div class="muted">${esc(state.user.displayName || state.user.email || "Signed in")}</div>
          <button id="btn-new-workspace" class="btn btn-outline btn-sm">+ New / Join Workspace</button>
          <button id="btn-sign-out" class="btn btn-outline btn-sm">Sign out</button>
        </div>
      </aside>

      <main class="main-area">
        <header class="topbar">
          <div>
            <h1>${esc(assignment.title)}</h1>
            <div class="muted">Mode: ${esc(assignment.mode.replace("_", " "))} · Teacher: ${esc(assignment.teacherName || "—")} · Student: ${esc(assignment.studentName || "Pending join")}</div>
          </div>
          <div class="topbar-meta">
            ${inviteCodesHtml(assignment, role)}
          </div>
        </header>

        <div id="tab-content">
          ${renderActiveTab(role, assignment, standings, correlation)}
        </div>
      </main>
    </div>
  `;

  bindLayoutEvents(assignment, role, standings);
}

// Fix 22: shown when the signed-in account holds no seat in the chosen
// workspace. Keeps the workspace picker, New / Join and Sign out.
function renderNoAccess(assignment) {
  return `
    <div class="app-layout">
      <aside class="sidebar">
        <div class="sidebar-brand">
          <div>
            <div class="brand-eyebrow">TutorSync</div>
            <h2>Web Portal</h2>
          </div>
        </div>
        <label class="field">
          Workspace
          <select id="workspace-select">
            ${state.assignments
              .map(
                (a) =>
                  `<option value="${esc(a.id)}" ${a.id === assignment.id ? "selected" : ""}>${esc(a.title)} (${esc(a.mode)})</option>`
              )
              .join("")}
          </select>
        </label>
        <div class="sidebar-footer">
          <div class="muted">${esc(state.user.displayName || state.user.email || "Signed in")}</div>
          <button id="btn-new-workspace" class="btn btn-outline btn-sm">+ New / Join Workspace</button>
          <button id="btn-sign-out" class="btn btn-outline btn-sm">Sign out</button>
        </div>
      </aside>
      <main class="main-area">
        <section class="card">
          <h3>You do not have access to this workspace</h3>
          <p>Your account is not the teacher, student or supervisor of <strong>${esc(assignment.title)}</strong>.</p>
          <p class="muted">Ask the teacher for an invite code, or choose another workspace.</p>
        </section>
      </main>
    </div>
  `;
}

function getTabsForRole(role, assignment) {
  if (role === "supervisor") {
    return [
      { key: "sup_escalations", label: "Escalation Inbox" },
      { key: "sup_academics", label: "Academic Progress" },
      { key: "sup_deliverables", label: "Semester Deliverables" },
      { key: "sup_feedback", label: "Teaching Feedback" }
    ];
  }
  if (role === "student" && assignment.mode !== "solo") {
    return [
      { key: "stu_plan", label: "Weekly Plan" },
      { key: "stu_courses", label: "Materials & Grades" }
    ];
  }
  const tabs = [
    { key: "overview", label: "Today & Sessions" },
    { key: "session_log", label: "Session Log" },
    { key: "plan", label: "Weekly Plan" },
    { key: "courses", label: "Courses & Bulk Grades" },
    { key: "materials", label: "4-Folder Drive Files" }
  ];
  if (assignment.mode !== "solo") {
    tabs.push({ key: "oversight", label: "Behavior & Escalations" });
  }
  tabs.push({ key: "deliverables", label: "Reports & Settings" });
  return tabs;
}

function renderOnboarding() {
  return `
    <main class="auth-shell">
      <section class="auth-card" style="max-width: 580px;">
        <div class="row-between">
          <div>
            <div class="brand-eyebrow">TutorSync Setup</div>
            <h2>Create or Join Workspace</h2>
          </div>
          <button id="btn-onboard-signout" class="btn btn-outline btn-sm">Sign out</button>
        </div>

        <div class="card card-tint" style="margin-top: 18px;">
          <h3>Join via Invite Code</h3>
          <p class="muted" style="margin: 4px 0 10px;">Paste the Student or Supervisor invite code from the teacher.</p>
          <div class="row-gap">
            <input id="join-code-input" placeholder="e.g. STU7K2M9QX4PH" style="flex:1;" />
            <button id="btn-join-code" class="btn btn-outline">Join</button>
          </div>
        </div>

        <form id="form-create-assignment" class="card" style="margin-top: 16px;">
          <h3>Create Tutoring Assignment</h3>
          <div class="form-grid">
            <label class="field">Title
              <input name="title" required placeholder="Fall 2026 Math & Physics" />
            </label>
            <label class="field">Mode
              <select name="mode">
                <option value="teacher_student">Teacher–Student</option>
                <option value="solo">Solo Study</option>
                <option value="parent">Parent–Child</option>
              </select>
            </label>
            <label class="field">Student Name (optional)
              <input name="studentName" placeholder="Student name" />
            </label>
          </div>
          <label class="row-gap" style="margin-top: 12px; font-size: 13px;">
            <input type="checkbox" name="linkSelf" style="width:auto;" />
            Also link my account as Student (for testing Android + Web together)
          </label>
          <button type="submit" class="btn btn-primary btn-block" style="margin-top: 14px;">Create & Sync</button>
        </form>
      </section>
    </main>
  `;
}

function renderActiveTab(role, assignment, standings, correlation) {
  switch (state.activeTab) {
    case "overview": return renderTeacherOverview(assignment, correlation);
    case "session_log":
      return renderSessionLogComponent({
        assignment,
        courses: state.data.courses,
        topics: state.data.topics,
        plannedSessions: state.data.plannedSessions,
        sessionRecords: state.data.sessionRecords,
        sessionNotes: state.data.sessionNotes,
        incidents: state.data.incidents,
        recentLateCount: countRecentLates(state.data.sessionRecords, 3),
        uiState: state.sessionLogUi,
        esc,
        formatTimeMs,
        formatDateTimeMs,
        todayIso
      });
    case "plan": return renderTeacherPlan(assignment);
    case "courses": return renderTeacherCoursesAndBulkGrades(assignment, standings, correlation);
    case "materials": return renderTeacherMaterials(assignment, standings);
    case "oversight": return renderTeacherOversight(assignment);
    case "deliverables": return renderTeacherDeliverablesAndSettings(assignment, standings);
    case "sup_escalations": return renderSupervisorEscalations();
    case "sup_academics": return renderSupervisorAcademics(standings, correlation);
    case "sup_deliverables": return renderSupervisorDeliverables(assignment, standings);
    case "sup_feedback": return renderSupervisorFeedback();
    case "stu_plan": return renderStudentReadOnlyPlan();
    case "stu_courses": return renderStudentReadOnlyCourses(standings);
    default: return "";
  }
}

function renderTeacherOverview(assignment, correlation) {
  const records = [...state.data.sessionRecords].sort((a, b) => (b.actualStartTimeMs || 0) - (a.actualStartTimeMs || 0));
  const activeRec = records.find((r) => r.detailState === "in_progress");
  const waitingRec = records.find((r) => r.detailState === "waiting_details");
  const recentLateCount = countRecentLates(records, 3);
  const reschedules = [...state.data.rescheduleRequests].sort((a, b) => (b.createdAt?.seconds || 0) - (a.createdAt?.seconds || 0));
  const courseMap = Object.fromEntries(state.data.courses.map((c) => [c.id, c]));

  const agedLates = countActiveAgedIncidents(state.data.incidents, assignment.agingWeeks || 7, assignment.lateThresholdWeeks || 2, ["late_15_plus"]);
  const agedNoShows = countActiveAgedIncidents(state.data.incidents, assignment.agingWeeks || 7, assignment.noShowThresholdWeeks || 4, ["unexplained_absence", "no_show_30_plus", "declined_under_24h"]);
  let nudge = "";
  if (assignment.mode !== "parent") {
    if (agedNoShows.length >= (assignment.noShowThresholdCount || 2)) {
      nudge = `Threshold reached: ${agedNoShows.length} absences/no-shows in ${assignment.noShowThresholdWeeks || 4} weeks. Consider logging a check-in.`;
    } else if (agedLates.length >= (assignment.lateThresholdCount || 3)) {
      nudge = `Threshold reached: ${agedLates.length} late starts (15m+) in ${assignment.lateThresholdWeeks || 2} weeks. Consider logging a check-in.`;
    }
  }

  return `
    ${nudge ? `<div class="card card-warn"><strong>Pattern Nudge (Teacher Only):</strong> ${esc(nudge)}</div>` : ""}

    <section class="card card-highlight">
      <div class="row-between">
        <div>
          <div class="brand-eyebrow">Live Session Control</div>
          <h3>${activeRec ? `In progress since ${formatTimeMs(activeRec.actualStartTimeMs)}` : waitingRec ? `Stopped at ${formatTimeMs(waitingRec.actualEndTimeMs)} — complete details` : "Ready to log a session"}</h3>
          ${recentLateCount > 0 && assignment.mode !== "parent" ? `<div class="muted">Recent context: ${recentLateCount} late start(s) in the past 3 weeks.</div>` : ""}
        </div>
        <div class="row-gap">
          ${
            activeRec
              ? `<button id="btn-stop-session" class="btn btn-secondary">Stop Session</button>`
              : !waitingRec
              ? `
                <select id="start-punctuality" style="width:auto;">
                  <option value="on_time">On time</option>
                  ${assignment.mode !== "parent" ? `<option value="late">Late (15m+ logs incident)</option>` : ""}
                  <option value="teacher_delay">Delay on my end</option>
                </select>
                <input id="start-late-mins" type="number" value="15" min="1" max="180" style="width:80px;" title="Late minutes" />
                <button id="btn-start-session" class="btn btn-primary">Start Now</button>
              `
              : ""
          }
        </div>
      </div>

      ${
        waitingRec
          ? `<form id="form-complete-session" class="card" style="margin-top:14px;">
              <h4>Complete Post-Session Log (&lt;30s)</h4>
              <div class="form-grid">
                <label class="field">Course
                  <select name="courseId">
                    ${state.data.courses.map((c) => `<option value="${esc(c.id)}">${esc(c.code)} · ${esc(c.title)}</option>`).join("")}
                  </select>
                </label>
                <label class="field">Method Used
                  <select name="methodUsed">
                    ${COVERAGE_METHODS.map((m) => `<option value="${esc(m.key)}">${esc(m.label)}</option>`).join("")}
                  </select>
                </label>
                <label class="field">Behavior / Exception Note (optional)
                  <select name="noteCategory">
                    <option value="">None (No note)</option>
                    ${NOTE_CATEGORIES.filter((n) => assignment.mode !== "parent" || n.type === "positive")
                      .map((n) => `<option value="${esc(n.key)}">${esc(n.type.toUpperCase())}: ${esc(n.label)}</option>`)
                      .join("")}
                  </select>
                </label>
                <label class="field">Note Comment
                  <input name="noteComment" placeholder="Optional detail" />
                </label>
              </div>
              <button type="submit" class="btn btn-primary" style="margin-top:12px;">Save Session Details</button>
            </form>`
          : ""
      }
    </section>

    <div class="grid-2" style="margin-top:16px;">
      <section class="card">
        <h3>Reschedule Queue (${reschedules.length})</h3>
        ${
          reschedules.length === 0
            ? `<p class="muted" style="margin-top:8px;">No reschedule requests.</p>`
            : reschedules
                .map(
                  (r) => `
              <div class="card card-tint" style="margin-top:10px; padding:12px;">
                <div class="row-between">
                  <strong>${esc(r.proposedDate)} at ${esc(r.proposedTime)}</strong>
                  <span class="pill">${esc(r.state.toUpperCase())}</span>
                </div>
                <div class="muted">Original: ${esc(r.originalSlot)} · Reason: ${esc(r.reason)}</div>
                ${
                  r.state === "counter_proposed" && r.counterDate
                    ? `<div class="muted">Counter-proposal: ${esc(r.counterDate)} at ${esc(r.counterTime || "")}</div>`
                    : ""
                }
                ${
                  canAnswerReschedule(r)
                    ? `<div class="row-gap" style="margin-top:8px;">
                        <button class="btn btn-primary btn-sm btn-resched-approve" data-id="${esc(r.id)}">Approve</button>
                        <button class="btn btn-outline btn-sm btn-resched-decline" data-id="${esc(r.id)}">Decline</button>
                      </div>`
                    : isOpenReschedule(r)
                      ? `<div class="muted" style="margin-top:8px;">Waiting for the other person to answer.</div>`
                      : ""
                }
              </div>`
                )
                .join("")
        }
      </section>

      <section class="card">
        <h3>Honest Correlation Check</h3>
        <div class="stat-val" style="font-size:20px; margin-top:8px;">${esc(correlation.verdict)}</div>
        <p class="muted" style="margin-top:6px;">${esc(correlation.detail)}</p>
      </section>
    </div>

    <section class="card" style="margin-top:16px;">
      <div class="row-between">
        <h3>Session Log &amp; Post-Facto Timestamp Editor</h3>
        <button id="btn-open-session-log" class="btn btn-outline btn-sm">Open Full Session Log →</button>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Date</th>
              <th>Start</th>
              <th>End</th>
              <th>Courses</th>
              <th>Method</th>
              <th>Punctuality</th>
              <th>Adjust (min)</th>
            </tr>
          </thead>
          <tbody>
            ${
              records.length === 0
                ? `<tr><td colspan="7" class="muted">No sessions recorded yet.</td></tr>`
                : records
                    .map((rec) => {
                      const cNames = (rec.courseIds || []).map((id) => courseMap[id]?.code || "").filter(Boolean).join(", ");
                      const dur = rec.actualEndTimeMs > rec.actualStartTimeMs ? Math.round((rec.actualEndTimeMs - rec.actualStartTimeMs) / 60000) : 60;
                      return `
                        <tr>
                          <td>${esc(rec.date)}</td>
                          <td class="mono">${esc(formatTimeMs(rec.actualStartTimeMs))}</td>
                          <td class="mono">${esc(formatTimeMs(rec.actualEndTimeMs))}</td>
                          <td>${esc(cNames || "General")}</td>
                          <td>${esc(rec.methodUsed)}</td>
                          <td><span class="pill">${esc(rec.punctualityFlag)}</span></td>
                          <td>
                            <div class="row-gap">
                              <input type="number" class="ts-dur-input" data-id="${esc(rec.id)}" value="${dur}" style="width:70px;" />
                              <button class="btn btn-outline btn-sm btn-save-ts" data-id="${esc(rec.id)}" data-start="${rec.actualStartTimeMs}">Update</button>
                            </div>
                          </td>
                        </tr>`;
                    })
                    .join("")
            }
          </tbody>
        </table>
      </div>
    </section>
  `;
}

function renderTeacherPlan(assignment) {
  const plans = [...state.data.weeklyPlans].sort((a, b) => (b.weekStart || "").localeCompare(a.weekStart || ""));
  const activePlan = plans[0] || null;
  const sessions = [...state.data.plannedSessions]
    .filter((s) => !activePlan || s.planId === activePlan.id)
    .sort((a, b) => `${a.date} ${a.startTime}`.localeCompare(`${b.date} ${b.startTime}`));
  const courseMap = Object.fromEntries(state.data.courses.map((c) => [c.id, c]));

  return `
    <section class="card">
      <div class="row-between">
        <div>
          <h3>Weekly Plan Editor (Saturday Publish)</h3>
          <div class="muted">${activePlan ? `Current: ${esc(activePlan.title)} · v${activePlan.version} (${esc(activePlan.publishState.toUpperCase())}) · Last updated ${esc(formatTs(activePlan.publishedAt || activePlan.updatedAt))}` : "No weekly plan created yet."}</div>
        </div>
      </div>
      <form id="form-weekly-plan" class="form-grid">
        <label class="field">Plan Title
          <input name="title" required value="${esc(activePlan?.title || "Weekly Tutoring Plan")}" />
        </label>
        <label class="field">Week Start (YYYY-MM-DD)
          <input name="weekStart" required value="${esc(activePlan?.weekStart || todayIso())}" />
        </label>
        <label class="field">Change Summary
          <input name="changeSummary" placeholder="e.g. Added exam prep slot" />
        </label>
        <div class="row-gap" style="align-items:end;">
          <button type="submit" data-publish="true" class="btn btn-primary">Publish to Student</button>
          <button type="submit" data-publish="false" class="btn btn-outline">Save Draft</button>
        </div>
      </form>
      ${
        activePlan?.versionHistory?.length
          ? `<div class="muted" style="margin-top:10px;">Version history: ${activePlan.versionHistory.map(esc).join(" · ")}</div>`
          : ""
      }
    </section>

    ${
      activePlan
        ? `<section class="card">
            <h3>Add Session Slot (Open Scheduling — Zero Conflict Locks)</h3>
            <form id="form-add-planned-session" class="form-grid">
              <label class="field">Date
                <input name="date" type="date" required value="${todayIso()}" />
              </label>
              <label class="field">Start Time
                <input name="startTime" type="time" required value="17:00" />
              </label>
              <label class="field">Duration (min)
                <input name="durationMinutes" type="number" required value="60" min="15" max="360" />
              </label>
              <label class="field">Session Type
                <select name="sessionType">
                  <option value="regular">Regular session</option>
                  <option value="special_project">Special project / extra</option>
                  <option value="exam_revision">Exam revision</option>
                </select>
              </label>
              <label class="field">Course
                <select name="courseId">
                  <option value="">General</option>
                  ${state.data.courses.map((c) => `<option value="${esc(c.id)}">${esc(c.code)} · ${esc(c.title)}</option>`).join("")}
                </select>
              </label>
              <label class="field">Notes
                <input name="notes" placeholder="Topics or prep" />
              </label>
              <div style="display:flex;align-items:end;">
                <button type="submit" class="btn btn-primary">Add Slot</button>
              </div>
            </form>

            <div class="table-wrap">
              <table>
                <thead><tr><th>Date</th><th>Time</th><th>Duration</th><th>Type</th><th>Course</th><th>Status</th><th></th></tr></thead>
                <tbody>
                  ${
                    sessions.length === 0
                      ? `<tr><td colspan="7" class="muted">No slots in this week's plan yet.</td></tr>`
                      : sessions
                          .map((s) => {
                            const cText = (s.courseIds || []).map((id) => courseMap[id]?.code || "").filter(Boolean).join(", ");
                            return `<tr>
                              <td>${esc(s.date)}</td>
                              <td class="mono">${esc(s.startTime)}</td>
                              <td>${s.durationMinutes}m</td>
                              <td>${esc(s.sessionType)}</td>
                              <td>${esc(cText || "General")}</td>
                              <td><span class="pill">${esc(s.status)}</span></td>
                              <td><button class="btn btn-outline btn-sm btn-delete-session" data-id="${esc(s.id)}" title="Delete this session">Delete</button></td>
                            </tr>`;
                          })
                          .join("")
                  }
                </tbody>
              </table>
            </div>
          </section>`
        : ""
    }
  `;
}

function renderTeacherCoursesAndBulkGrades(assignment, standings) {
  const assessments = [...state.data.assessments].sort((a, b) => (a.date || "").localeCompare(b.date || ""));
  const courseMap = Object.fromEntries(state.data.courses.map((c) => [c.id, c]));

  return `
    <div class="grid-2">
      <section class="card">
        <h3>Add Course</h3>
        <form id="form-add-course" class="form-grid">
          <label class="field">Title<input name="title" required placeholder="Calculus I" /></label>
          <label class="field">Code<input name="code" required placeholder="MATH101" /></label>
          <label class="field">Semester<input name="semester" required value="Fall 2026" /></label>
          <label class="field">Target Grade %<input name="targetGrade" type="number" value="90" min="0" max="100" /></label>
          <label class="field">Schedule<input name="schedule" placeholder="Sat/Mon 17:00" /></label>
          <div style="display:flex;align-items:end;">
            <button type="submit" class="btn btn-primary">Add Course</button>
          </div>
        </form>
      </section>

      <section class="card">
        <h3>Add Topic / Chapter</h3>
        <form id="form-add-topic" class="form-grid">
          <label class="field">Course
            <select name="courseId" required>
              ${state.data.courses.map((c) => `<option value="${esc(c.id)}">${esc(c.code)}</option>`).join("")}
            </select>
          </label>
          <label class="field">Topic Title<input name="title" required placeholder="Derivatives & Chain Rule" /></label>
          <label class="field">Order<input name="chapterOrder" type="number" value="1" min="1" /></label>
          <label class="field">Examinable
            <select name="examinable">
              <option value="true">Yes (Exam readiness)</option>
              <option value="false">No (Supplementary)</option>
            </select>
          </label>
          <div style="display:flex;align-items:end;">
            <button type="submit" class="btn btn-outline">Add Topic</button>
          </div>
        </form>
      </section>
    </div>

    <section class="card" style="margin-top:16px;">
      <div class="row-between">
        <div>
          <h3>Bulk Table Grade Entry</h3>
          <div class="muted">Spreadsheet-style entry — edit multiple scores and save together.</div>
        </div>
        ${assessments.length ? `<button id="btn-save-bulk-grades" class="btn btn-primary">Save All Grades</button>` : ""}
      </div>

      <form id="form-add-assessment" class="form-grid" style="margin-top:12px; padding-top:12px; border-top:1px solid var(--border);">
        <label class="field">Course
          <select name="courseId" required>
            ${state.data.courses.map((c) => `<option value="${esc(c.id)}">${esc(c.code)}</option>`).join("")}
          </select>
        </label>
        <label class="field">Assessment Title<input name="title" required placeholder="Midterm 1" /></label>
        <label class="field">Type
          <select name="type">
            <option value="quiz">Quiz</option>
            <option value="midterm">Midterm</option>
            <option value="final">Final</option>
            <option value="assignment">Assignment</option>
            <option value="project">Project</option>
          </select>
        </label>
        <label class="field">Date<input name="date" type="date" value="${todayIso()}" required /></label>
        <label class="field">Weight %<input name="weight" type="number" value="20" min="0" max="100" required /></label>
        <label class="field">Max Score<input name="maxScore" type="number" value="100" min="1" max="1000" required /></label>
        <div style="display:flex;align-items:end;"><button type="submit" class="btn btn-outline">+ Assessment</button></div>
      </form>

      <div class="table-wrap">
        <table>
          <thead>
            <tr><th>Course</th><th>Assessment</th><th>Type</th><th>Date</th><th>Weight</th><th>Score</th><th>Max</th><th></th></tr>
          </thead>
          <tbody>
            ${
              assessments.length === 0
                ? `<tr><td colspan="8" class="muted">No assessments created yet.</td></tr>`
                : assessments
                    .map(
                      (a) => `
                  <tr>
                    <td><strong>${esc(courseMap[a.courseId]?.code || "—")}</strong></td>
                    <td>${esc(a.title)}</td>
                    <td>${esc(a.type.toUpperCase())}</td>
                    <td class="mono">${esc(a.date)}</td>
                    <td>${a.weight}%</td>
                    <td><input type="number" step="0.1" class="bulk-score-input" data-id="${esc(a.id)}" value="${a.score ?? ""}" placeholder="Pending" style="width:95px;" /></td>
                    <td>${a.maxScore}</td>
                    <td><button class="btn btn-outline btn-sm btn-delete-assessment" data-id="${esc(a.id)}" title="Delete this assessment">Delete</button></td>
                  </tr>`
                    )
                    .join("")
            }
          </tbody>
        </table>
      </div>
    </section>

    <section class="grid-2" style="margin-top:16px;">
      ${standings
        .map(
          (s) => `
        <div class="card">
          <div class="row-between">
            <h4>${esc(s.course.code)} · ${esc(s.course.title)}</h4>
            <span class="pill primary">Readiness ${s.examReadinessPercent}%</span>
          </div>
          <div class="progress-bar"><div class="progress-fill" style="width:${s.examReadinessPercent}%;"></div></div>
          ${unratedTopicsNote(s)}
          ${weightTotalNote(s)}
          <div class="grid-2" style="margin-top:12px;">
            <div class="stat-box">
              <div class="stat-label">Current Standing</div>
              <div class="stat-val">${s.currentWeightedAverage !== null ? `${Math.round(s.currentWeightedAverage)}%` : "Pending"}</div>
              <div class="muted">${Math.round(s.completedWeight)}% graded</div>
            </div>
            <div class="stat-box">
              <div class="stat-label">Needed for ${Math.round(s.course.targetGrade)}%</div>
              <div class="stat-val" style="color:var(--secondary);">${esc(neededForTargetDisplay(s).big)}</div>
              <div class="muted">${esc(neededForTargetDisplay(s).small)}</div>
            </div>
          </div>
          ${
            s.comprehensionAlerts.length
              ? `<div class="card card-warn" style="margin-top:10px; padding:10px;">
                  <strong>Comprehension Check:</strong>
                  ${s.comprehensionAlerts.map((a) => `<div style="font-size:12px;margin-top:4px;">• ${esc(a)}</div>`).join("")}
                </div>`
              : ""
          }
          <div style="margin-top:10px;">
            ${s.topics
              .map(
                (t) => `<div class="row-between" style="padding:4px 0; border-bottom:1px dashed var(--border);">
                  <span>${t.chapterOrder}. ${esc(t.title)}</span>
                  <span class="row-gap">
                    <button class="btn btn-outline btn-sm btn-toggle-topic" data-id="${esc(t.id)}" data-covered="${t.covered ? "true" : "false"}">${t.covered ? "Covered" : "Mark Covered"}</button>
                    <button class="btn btn-outline btn-sm btn-delete-topic" data-id="${esc(t.id)}" title="Delete this topic">Delete</button>
                  </span>
                </div>`
              )
              .join("")}
          </div>
          <div style="margin-top:10px; text-align:right;">
            <button class="btn btn-outline btn-sm btn-delete-course" data-id="${esc(s.course.id)}" title="Delete this course">Delete course</button>
          </div>
        </div>`
        )
        .join("")}
    </section>
  `;
}

function renderTeacherMaterials(assignment, standings) {
  return `
    <section class="card">
      <h3>Attach Google Drive Course File</h3>
      <form id="form-add-material" class="form-grid">
        <label class="field">Course
          <select name="courseId" required>
            ${state.data.courses.map((c) => `<option value="${esc(c.id)}">${esc(c.code)}</option>`).join("")}
          </select>
        </label>
        <label class="field">Folder
          <select name="folderType" required>
            ${MATERIAL_FOLDERS.map((f) => `<option value="${esc(f.key)}">${esc(f.label)}</option>`).join("")}
          </select>
        </label>
        <label class="field">File Title<input name="title" required placeholder="Week 3 Problem Set" /></label>
        <label class="field">Google Drive URL<input name="driveUrl" required value="https://drive.google.com/" /></label>
        <div style="display:flex;align-items:end;"><button type="submit" class="btn btn-primary">Attach File</button></div>
      </form>
    </section>

    <section class="grid-2" style="margin-top:16px;">
      ${standings
        .map(
          (s) => `
        <div class="card">
          <div class="row-between">
            <h4>${esc(s.course.code)} · Course File</h4>
            <span class="pill ${s.folderCompletenessCount === 4 ? "tertiary" : "secondary"}">${s.folderCompletenessCount}/4 Folders Complete</span>
          </div>
          ${MATERIAL_FOLDERS.map((f) => {
            const items = s.materials.filter((m) => m.folderType === f.key);
            return `<div style="margin-top:10px;">
              <div class="row-between">
                <strong>${esc(f.label)}</strong>
                <span class="muted">${items.length ? `${items.length} file(s)` : "Empty"}</span>
              </div>
              ${items
                .map(
                  (m) => `<div class="row-between">
                    <span>${materialLinkHtml(m)}</span>
                    <button class="btn btn-outline btn-sm btn-delete-material" data-id="${esc(m.id)}" title="Remove this link">Delete</button>
                  </div>`
                )
                .join("")}
            </div>`;
          }).join("")}
        </div>`
        )
        .join("")}
    </section>
  `;
}

function renderTeacherOversight(assignment) {
  const isParent = assignment.mode === "parent";
  const notes = isParent
    ? state.data.sessionNotes.filter((n) => n.noteType === "positive")
    : state.data.sessionNotes;

  return `
    <div class="grid-2">
      <section class="card">
        <h3>Session Behavior Notes (Teacher &amp; Student Only)</h3>
        <p class="muted">Never exposed to Supervisor unless you explicitly escalate.</p>
        ${
          notes.length === 0
            ? `<p class="muted" style="margin-top:10px;">No notes recorded yet.</p>`
            : notes
                .map(
                  (n) => `<div class="card card-tint" style="margin-top:10px; padding:10px;">
                    <span class="pill ${n.noteType === "concern" ? "secondary" : "tertiary"}">${esc(n.noteType.toUpperCase())}</span>
                    <strong style="margin-left:6px;">${esc(n.category)}</strong>
                    ${n.comment ? `<div class="muted" style="margin-top:4px;">${esc(n.comment)}</div>` : ""}
                  </div>`
                )
                .join("")
        }
      </section>

      <section class="card">
        <h3>Monthly Teaching Feedback Aggregates</h3>
        <p class="muted">Anonymized monthly averages only — individual session feedback remains confidential to Supervisor.</p>
        ${
          state.data.teachingFeedbackMonthly.length === 0
            ? `<p class="muted" style="margin-top:10px;">No monthly aggregates yet.</p>`
            : state.data.teachingFeedbackMonthly
                .map((m) => {
                  const c = Math.max(1, m.responseCount || 1);
                  return `<div class="card card-tint" style="margin-top:10px; padding:12px;">
                    <strong>${esc(m.monthKey)} (${m.responseCount} response(s))</strong>
                    <div class="mono" style="margin-top:4px;">
                      Pace ${(m.paceSum / c).toFixed(1)} · Clarity ${(m.claritySum / c).toFixed(1)} · Method ${(m.methodSum / c).toFixed(1)} · Delivery ${(m.deliverySum / c).toFixed(1)}
                    </div>
                  </div>`;
                })
                .join("")
        }
      </section>
    </div>

    ${
      !isParent
        ? `<div class="grid-2" style="margin-top:16px;">
            <section class="card">
              <h3>Incidents &amp; Check-Ins</h3>
              <form id="form-checkin" class="row-gap" style="margin-top:10px;">
                <input name="note" required placeholder="Log private check-in with student..." style="flex:1;" />
                <button type="submit" class="btn btn-outline">Save Check-In</button>
              </form>
              ${state.data.incidents
                .map(
                  (inc) => `<div class="row-between" style="padding:8px 0; border-bottom:1px solid var(--border);">
                    <div>
                      <strong>${esc(inc.category)}</strong> ${inc.voided ? "(VOIDED)" : ""}
                      <div class="muted">${esc(formatDateTimeMs(inc.occurredAtMs))} · Reason: ${esc(inc.studentReason)}</div>
                    </div>
                    <button class="btn btn-outline btn-sm btn-void-incident" data-id="${esc(inc.id)}" data-voided="${inc.voided ? "true" : "false"}">${inc.voided ? "Restore" : "Void"}</button>
                  </div>`
                )
                .join("")}
            </section>

            <section class="card">
              <h3>Deliberate Escalation to Supervisor</h3>
              <form id="form-escalation" style="margin-top:10px; display:flex; flex-direction:column; gap:8px;">
                <input name="title" required placeholder="Escalation title" />
                <textarea name="summary" required placeholder="Describe pattern and prior student check-in..."></textarea>
                <button type="submit" class="btn btn-secondary">Send Escalation with Evidence</button>
              </form>
              ${state.data.escalations
                .map(
                  (e) => `<div class="card card-tint" style="margin-top:10px; padding:10px;">
                    <div class="row-between"><strong>${esc(e.title)}</strong><span class="pill">${esc(e.status.toUpperCase())}</span></div>
                    <div class="muted">${esc(e.summary)}</div>
                    ${e.supervisorResponse ? `<div style="margin-top:4px; color:var(--primary);">Supervisor: ${esc(e.supervisorResponse)}</div>` : ""}
                  </div>`
                )
                .join("")}
            </section>
          </div>`
        : ""
    }
  `;
}

function renderTeacherDeliverablesAndSettings(assignment, standings) {
  return `
    <section class="card">
      <div class="row-between">
        <div>
          <h3>Semester Descriptive Report</h3>
          <div class="muted">Auto-drafts from course standing, readiness, session hours, and comprehension patterns.</div>
        </div>
        <div class="row-gap no-print">
          <button id="btn-autodraft-report" class="btn btn-outline">Auto-Draft</button>
          <button id="btn-print-report" class="btn btn-outline">Print / PDF</button>
        </div>
      </div>

      <form id="form-report-settings" style="margin-top:14px;">
        <div class="form-grid">
          <label class="field">Report Status
            <select name="reportStatus">
              ${["not_started", "draft", "ready", "submitted"]
                .map((st) => `<option value="${st}" ${assignment.reportStatus === st ? "selected" : ""}>${st.replace("_", " ").toUpperCase()}</option>`)
                .join("")}
            </select>
          </label>
          <label class="field">Late Threshold Count<input name="lateThresholdCount" type="number" value="${assignment.lateThresholdCount || 3}" /></label>
          <label class="field">Late Window (Weeks)<input name="lateThresholdWeeks" type="number" value="${assignment.lateThresholdWeeks || 2}" /></label>
          <label class="field">No-Show Threshold Count<input name="noShowThresholdCount" type="number" value="${assignment.noShowThresholdCount || 2}" /></label>
          <label class="field">No-Show Window (Weeks)<input name="noShowThresholdWeeks" type="number" value="${assignment.noShowThresholdWeeks || 4}" /></label>
          <label class="field">Incident Aging (6–8w)<input name="agingWeeks" type="number" value="${assignment.agingWeeks || 7}" /></label>
        </div>
        <label class="field" style="margin-top:12px;">Descriptive Report Body
          <textarea id="report-textarea" name="descriptiveReportText" rows="10">${esc(assignment.descriptiveReportText || "")}</textarea>
        </label>
        <button type="submit" class="btn btn-primary" style="margin-top:12px;">Save Report &amp; Settings</button>
      </form>
    </section>
  `;
}

function renderSupervisorEscalations() {
  return `
    <section class="card">
      <h3>Supervisor Escalation Inbox</h3>
      <p class="muted">Shows only escalations explicitly assembled and sent by the teacher. Private behavior notes and minor incidents remain hidden.</p>
      ${
        state.data.escalations.length === 0
          ? `<p class="muted" style="margin-top:12px;">No active escalations.</p>`
          : state.data.escalations
              .map(
                (e) => `<form class="card card-tint form-sup-esc" data-id="${esc(e.id)}" style="margin-top:12px;">
                  <div class="row-between">
                    <h4>${esc(e.title)}</h4>
                    <span class="pill secondary">${esc(e.status.toUpperCase())}</span>
                  </div>
                  <p style="margin-top:6px;">${esc(e.summary)}</p>
                  ${e.checkInSummary ? `<div class="muted" style="margin-top:4px;">Check-in: ${esc(e.checkInSummary)}</div>` : ""}
                  ${(e.evidenceItems || []).map((ev) => `<div class="mono" style="margin-top:2px;">• ${esc(ev)}</div>`).join("")}
                  <div class="form-grid" style="margin-top:10px;">
                    <label class="field">Status
                      <select name="status">
                        <option value="open" ${e.status === "open" ? "selected" : ""}>Open</option>
                        <option value="acknowledged" ${e.status === "acknowledged" ? "selected" : ""}>Acknowledged</option>
                        <option value="resolved" ${e.status === "resolved" ? "selected" : ""}>Resolved</option>
                      </select>
                    </label>
                    <label class="field">Supervisor Response
                      <input name="supervisorResponse" value="${esc(e.supervisorResponse || "")}" placeholder="Guidance or follow-up decision..." />
                    </label>
                  </div>
                  <button type="submit" class="btn btn-primary btn-sm" style="margin-top:10px;">Update Escalation</button>
                </form>`
              )
              .join("")
      }
    </section>
  `;
}

function renderSupervisorAcademics(standings, correlation) {
  return `
    <section class="card card-tint">
      <h3>Honest Correlation Check</h3>
      <div class="stat-val" style="font-size:20px; margin-top:6px;">${esc(correlation.verdict)}</div>
      <p class="muted">${esc(correlation.detail)}</p>
    </section>
    <div class="grid-2" style="margin-top:16px;">
      ${standings
        .map(
          (s) => `<div class="card">
            <h4>${esc(s.course.code)} · ${esc(s.course.title)}</h4>
            <div class="muted">Exam Readiness: ${s.examReadinessPercent}% (${s.coveredExaminableCount}/${s.totalExaminableCount} topics)</div>
            <div class="progress-bar"><div class="progress-fill" style="width:${s.examReadinessPercent}%;"></div></div>
            ${unratedTopicsNote(s)}
            <div style="margin-top:10px;">Weighted Standing: <strong>${s.currentWeightedAverage !== null ? `${Math.round(s.currentWeightedAverage)}%` : "Pending"}</strong></div>
          </div>`
        )
        .join("")}
    </div>
  `;
}

function renderSupervisorDeliverables(assignment, standings) {
  return `
    <section class="card">
      <div class="row-between">
        <h3>Semester Descriptive Report</h3>
        <span class="pill primary">${esc((assignment.reportStatus || "not_started").replace("_", " ").toUpperCase())}</span>
      </div>
      <pre style="white-space:pre-wrap; font-family:var(--font-sans); margin-top:12px;">${esc(assignment.descriptiveReportText || "Not drafted yet.")}</pre>
    </section>
    <section class="card" style="margin-top:16px;">
      <h3>4-Folder Course File Completeness</h3>
      ${standings
        .map(
          (s) => `<div class="row-between" style="padding:8px 0; border-bottom:1px solid var(--border);">
            <strong>${esc(s.course.code)} · ${esc(s.course.title)}</strong>
            <span class="pill ${s.folderCompletenessCount === 4 ? "tertiary" : "secondary"}">${s.folderCompletenessCount}/4 folders ready</span>
          </div>`
        )
        .join("")}
    </section>
  `;
}

function renderSupervisorFeedback() {
  return `
    <section class="card">
      <h3>Confidential Student Teaching Feedback</h3>
      <p class="muted">Only Student &amp; Supervisor can read individual session evaluations. Teacher sees monthly averages only.</p>
      ${
        state.data.teachingFeedback.length === 0
          ? `<p class="muted" style="margin-top:12px;">No evaluations submitted yet.</p>`
          : state.data.teachingFeedback
              .map(
                (f) => `<div class="card card-tint" style="margin-top:10px;">
                  <div class="mono">${esc(f.monthKey)} · Pace ${f.paceRating}/5 · Clarity ${f.clarityRating}/5 · Method ${f.methodRating}/5 · Delivery ${f.deliveryRating}/5</div>
                  ${f.comment ? `<p style="margin-top:6px;">${esc(f.comment)}</p>` : ""}
                </div>`
              )
              .join("")
      }
    </section>
  `;
}

function renderStudentReadOnlyPlan() {
  const published = [...state.data.weeklyPlans]
    .filter((p) => p.publishState === "published")
    .sort((a, b) => (b.weekStart || "").localeCompare(a.weekStart || ""))[0];
  const sessions = published
    ? state.data.plannedSessions
        .filter((s) => s.planId === published.id)
        .sort((a, b) => `${a.date} ${a.startTime}`.localeCompare(`${b.date} ${b.startTime}`))
    : [];

  return `
    <div class="card card-highlight">
      <strong>Mobile Companion:</strong> Use the <strong>TutorSync Android App</strong> for native offline session alarms and post-session reflections. This web portal gives a clean read-only view of your schedule, materials, and grades.
    </div>
    <section class="card" style="margin-top:16px;">
      <h3>Weekly Plan</h3>
      <div class="muted">${published ? `${esc(published.title)} · Last updated: ${esc(formatTs(published.publishedAt || published.updatedAt))}` : "Waiting for teacher's Saturday publish."}</div>
      <div class="table-wrap">
        <table>
          <thead><tr><th>Date</th><th>Time</th><th>Duration</th><th>Type</th><th>Notes</th></tr></thead>
          <tbody>
            ${
              sessions.length === 0
                ? `<tr><td colspan="5" class="muted">No published sessions yet.</td></tr>`
                : sessions
                    .map(
                      (s) => `<tr>
                        <td>${esc(s.date)}</td>
                        <td class="mono">${esc(s.startTime)}</td>
                        <td>${s.durationMinutes}m</td>
                        <td>${esc(s.sessionType)}</td>
                        <td>${esc(s.notes)}</td>
                      </tr>`
                    )
                    .join("")
            }
          </tbody>
        </table>
      </div>
    </section>
  `;
}

function renderStudentReadOnlyCourses(standings) {
  return `
    <div class="grid-2">
      ${standings
        .map(
          (s) => `<section class="card">
            <h4>${esc(s.course.code)} · ${esc(s.course.title)}</h4>
            <div class="muted">Standing: ${s.currentWeightedAverage !== null ? `${Math.round(s.currentWeightedAverage)}%` : "Pending"} · Exam Readiness: ${s.examReadinessPercent}%</div>
            ${unratedTopicsNote(s, true)}
            <div style="margin-top:10px;">
              ${s.assessments
                .map(
                  (a) => `<div class="row-between" style="padding:4px 0; border-bottom:1px dashed var(--border);">
                    <span>${esc(a.title)} (${a.weight}%)</span>
                    <strong class="mono">${a.score !== null && a.score !== undefined ? `${a.score}/${a.maxScore}` : "Pending"}</strong>
                  </div>`
                )
                .join("")}
            </div>
            <div style="margin-top:10px;">
              <strong>Materials:</strong>
              ${s.materials.map((m) => `<div>${materialLinkHtml(m)}</div>`).join("") || `<div class="muted">None attached</div>`}
            </div>
          </section>`
        )
        .join("")}
    </div>
  `;
}

// --- EVENT BINDINGS ---

function bindOnboardingEvents() {
  document.getElementById("btn-onboard-signout")?.addEventListener("click", handleSignOut);
  document.getElementById("btn-join-code")?.addEventListener("click", async () => {
    try {
      const code = document.getElementById("join-code-input")?.value || "";
      await redeemInviteCode(code);
    } catch (e) {
      toast(e.message || "Could not redeem code");
    }
  });
  document.getElementById("form-create-assignment")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    try {
      await createAssignment(
        fd.get("title"),
        fd.get("mode"),
        fd.get("studentName"),
        fd.get("linkSelf") === "on"
      );
    } catch (err) {
      toast(err.message || "Failed to create workspace");
    }
  });
}

function bindLayoutEvents(assignment, role, standings) {
  document.getElementById("btn-sign-out")?.addEventListener("click", handleSignOut);
  document.querySelectorAll(".btn-new-invite").forEach((btn) => {
    btn.addEventListener("click", async () => {
      btn.disabled = true;
      try {
        await replaceInviteCode(assignment, btn.dataset.seat);
      } catch (e) {
        console.error("Could not create a new invite code:", e);
        toast("Could not create a new code. Please try again.");
        btn.disabled = false;
      }
    });
  });
  document.getElementById("btn-new-workspace")?.addEventListener("click", () => {
    state.assignments = [];
    render();
  });
  document.getElementById("workspace-select")?.addEventListener("change", (e) => {
    state.selectedAssignmentId = e.target.value;
    state.roleOverride = null;
    subscribeAssignmentStreams(currentAssignment());
    render();
  });
  document.getElementById("role-select")?.addEventListener("change", (e) => {
    state.roleOverride = e.target.value;
    render();
  });
  document.querySelectorAll(".nav-item").forEach((btn) => {
    btn.addEventListener("click", () => {
      state.activeTab = btn.dataset.tab;
      render();
    });
  });

  // Start session
  document.getElementById("btn-start-session")?.addEventListener("click", async () => {
    const flag = document.getElementById("start-punctuality")?.value || "on_time";
    const mins = parseInt(document.getElementById("start-late-mins")?.value || "0", 10);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "session_records"), {
      plannedSessionId: "",
      date: todayIso(),
      actualStartTimeMs: Date.now(),
      actualEndTimeMs: 0,
      punctualityFlag: flag,
      lateMinutes: flag === "late" ? Math.max(0, mins) : 0,
      courseIds: [],
      topicIds: [],
      methodUsed: "new_material",
      detailState: "in_progress",
      studentFeedbackSubmitted: false,
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    toast("Session started");
  });

  // Stop session
  document.getElementById("btn-stop-session")?.addEventListener("click", async () => {
    const active = state.data.sessionRecords.find((r) => r.detailState === "in_progress");
    if (!active) return;
    await updateDoc(doc(db, "tutoring_assignments", assignment.id, "session_records", active.id), {
      actualEndTimeMs: Date.now(),
      detailState: "waiting_details",
      updatedAt: serverTimestamp()
    });
  });

  // Complete session details
  document.getElementById("form-complete-session")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const waiting = state.data.sessionRecords.find((r) => r.detailState === "waiting_details");
    if (!waiting) return;
    const fd = new FormData(e.target);
    const courseId = fd.get("courseId");
    const methodUsed = fd.get("methodUsed");
    const noteCategory = fd.get("noteCategory");
    const noteComment = (fd.get("noteComment") || "").toString().slice(0, 280);

    await updateDoc(doc(db, "tutoring_assignments", assignment.id, "session_records", waiting.id), {
      courseIds: courseId ? [courseId] : [],
      methodUsed,
      detailState: "completed",
      updatedAt: serverTimestamp()
    });

    if (noteCategory) {
      const catMeta = NOTE_CATEGORIES.find((n) => n.key === noteCategory);
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "session_notes"), {
        sessionRecordId: waiting.id,
        noteType: catMeta?.type || "positive",
        category: noteCategory,
        comment: noteComment,
        teacherUid: assignment.teacherUid,
        studentUid: assignment.studentUid || "",
        memberUids: [assignment.teacherUid, assignment.studentUid].filter(Boolean),
        createdAt: serverTimestamp()
      });
    }
    if (waiting.punctualityFlag === "late" && (waiting.lateMinutes || 0) >= 15 && assignment.mode !== "parent") {
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "incidents"), {
        sessionRecordId: waiting.id,
        category: "late_15_plus",
        studentReason: "pending",
        voided: false,
        occurredAtMs: waiting.actualStartTimeMs || Date.now(),
        teacherUid: assignment.teacherUid,
        studentUid: assignment.studentUid || "",
        memberUids: [assignment.teacherUid, assignment.studentUid].filter(Boolean),
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      });
    }
    toast("Session details saved & synced");
  });

  // Shortcut to full Session Log tab
  document.getElementById("btn-open-session-log")?.addEventListener("click", () => {
    state.activeTab = "session_log";
    render();
  });

  if (state.activeTab === "session_log") {
    bindSessionLogEvents({
      db,
      assignment,
      sessionRecords: state.data.sessionRecords,
      uiState: state.sessionLogUi,
      baseMembersPayload,
      onUiStateChange: () => render(),
      toast
    });
  }

  // Post-facto timestamp update
  document.querySelectorAll(".btn-save-ts").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const id = btn.dataset.id;
      const startMs = parseInt(btn.dataset.start, 10);
      const durInput = document.querySelector(`.ts-dur-input[data-id="${id}"]`);
      const durMins = Math.max(5, parseInt(durInput?.value || "60", 10));
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "session_records", id), {
        actualEndTimeMs: startMs + durMins * 60000,
        updatedAt: serverTimestamp()
      });
      toast("Session duration updated");
    });
  });

  // Weekly plan save/publish
  document.getElementById("form-weekly-plan")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const publishNow = e.submitter?.dataset?.publish === "true";
    const fd = new FormData(e.target);
    const existing = [...state.data.weeklyPlans].sort((a, b) => (b.weekStart || "").localeCompare(a.weekStart || ""))[0];
    const title = fd.get("title").toString().slice(0, 120);
    const weekStart = fd.get("weekStart").toString();
    const changeSummary = fd.get("changeSummary").toString().slice(0, 300);

    if (!existing) {
      await addDoc(collection(db, "tutoring_assignments", assignment.id, "weekly_plans"), {
        weekStart,
        title,
        publishState: publishNow ? "published" : "draft",
        ...(publishNow ? { publishedAt: serverTimestamp() } : {}),
        version: 1,
        versionHistory: [`v1 · ${publishNow ? "Published" : "Draft"}`],
        changeSummary,
        ...baseMembersPayload(assignment),
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      });
    } else {
      const nextVer = (existing.version || 1) + 1;
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "weekly_plans", existing.id), {
        weekStart,
        title,
        publishState: publishNow ? "published" : existing.publishState,
        ...(publishNow ? { publishedAt: serverTimestamp() } : {}),
        version: nextVer,
        versionHistory: [...(existing.versionHistory || []), `v${nextVer} · ${changeSummary || "Updated"}`].slice(-30),
        changeSummary,
        updatedAt: serverTimestamp()
      });
    }
    toast(publishNow ? "Weekly plan published to Android & Web" : "Draft saved");
  });

  // Add planned session
  document.getElementById("form-add-planned-session")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const activePlan = [...state.data.weeklyPlans].sort((a, b) => (b.weekStart || "").localeCompare(a.weekStart || ""))[0];
    if (!activePlan) return;
    const fd = new FormData(e.target);
    const cid = fd.get("courseId");
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "planned_sessions"), {
      planId: activePlan.id,
      date: fd.get("date"),
      startTime: fd.get("startTime"),
      durationMinutes: parseInt(fd.get("durationMinutes"), 10) || 60,
      courseIds: cid ? [cid] : [],
      topicIds: [],
      sessionType: fd.get("sessionType"),
      status: "planned",
      alarmEnabled: true,
      alarmLeadMinutes: 15,
      notes: fd.get("notes").toString().slice(0, 500),
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    toast("Session slot added");
  });

  // Add course
  document.getElementById("form-add-course")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    const code = fd.get("code").toString().trim().toUpperCase().slice(0, 32);
    const semester = fd.get("semester").toString().trim().slice(0, 60);
    const title = fd.get("title").toString().trim().slice(0, 120);
    // No two courses with the same code or title in the same semester (same check on Android).
    const twin = findDuplicateCourse(state.data.courses, code, title, semester);
    if (twin) {
      window.alert(
        `${twin.semester} already has ${twin.code} · ${twin.title}.\n\n` +
          "Use that course, or change the code, title or semester."
      );
      return;
    }
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "courses"), {
      title,
      code,
      instructor: "",
      semester,
      schedule: fd.get("schedule").toString().slice(0, 120),
      targetGrade: Number(fd.get("targetGrade") || 90),
      driveRootUrl: "",
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    e.target.reset();
    toast("Course added");
  });

  // Add topic
  document.getElementById("form-add-topic")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "topics"), {
      courseId: fd.get("courseId"),
      title: fd.get("title").toString().slice(0, 160),
      chapterOrder: parseInt(fd.get("chapterOrder"), 10) || 1,
      examinable: fd.get("examinable") === "true",
      covered: false,
      latestUnderstanding: "unrated",
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    e.target.reset();
    toast("Topic added");
  });

  // Toggle topic covered
  document.querySelectorAll(".btn-toggle-topic").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const covered = btn.dataset.covered === "true";
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "topics", btn.dataset.id), {
        covered: !covered,
        updatedAt: serverTimestamp()
      });
    });
  });

  // Add assessment
  document.getElementById("form-add-assessment")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "assessments"), {
      courseId: fd.get("courseId"),
      title: fd.get("title").toString().slice(0, 140),
      type: fd.get("type"),
      date: fd.get("date"),
      weight: Number(fd.get("weight") || 10),
      coveredTopicIds: [],
      maxScore: Number(fd.get("maxScore") || 100),
      submittedWorkUrl: "",
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    e.target.reset();
    toast("Assessment added");
  });

  // Bulk save grades. Fix 16: a box that had a score and is now empty clears
  // that grade (the score field is removed, so it shows as Pending again),
  // after a confirmation. Grades and clears go in one save.
  document.getElementById("btn-save-bulk-grades")?.addEventListener("click", async () => {
    const batch = writeBatch(db);
    let count = 0;
    const toClear = [];
    document.querySelectorAll(".bulk-score-input").forEach((inp) => {
      const val = inp.value.trim();
      const ref = doc(db, "tutoring_assignments", assignment.id, "assessments", inp.dataset.id);
      if (val !== "" && !Number.isNaN(Number(val))) {
        batch.update(ref, { score: Number(val), updatedAt: serverTimestamp() });
        count++;
      } else if (val === "") {
        const a = state.data.assessments.find((x) => x.id === inp.dataset.id);
        if (a && typeof a.score === "number") toClear.push({ a, ref });
      }
    });
    if (toClear.length > 0) {
      const list = toClear.map(({ a }) => `• ${a.title} (was ${a.score})`).join("\n");
      const ok = window.confirm(
        `Clear ${toClear.length === 1 ? "this grade" : `these ${toClear.length} grades`}? ` +
          `${toClear.length === 1 ? "It" : "They"} will show as Pending again.\n\n${list}`
      );
      if (!ok) return;
      toClear.forEach(({ ref }) => batch.update(ref, { score: deleteField(), updatedAt: serverTimestamp() }));
    }
    if (count > 0 || toClear.length > 0) {
      try {
        await batch.commit();
        const parts = [];
        if (count > 0) parts.push(`Saved ${count} grade(s)`);
        if (toClear.length > 0) parts.push(`cleared ${toClear.length}`);
        toast(parts.join(", "));
      } catch (e) {
        console.error("Could not save grades:", e);
        toast("Could not save grades. Nothing was changed. Please try again.");
      }
    }
  });

  // Add Drive material
  document.getElementById("form-add-material")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "materials"), {
      title: fd.get("title").toString().slice(0, 160),
      driveUrl: fd.get("driveUrl").toString().slice(0, 600),
      folderType: fd.get("folderType"),
      courseId: fd.get("courseId"),
      topicId: "",
      planId: "",
      plannedSessionId: "",
      ...baseMembersPayload(assignment),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    e.target.reset();
    toast("Google Drive material linked");
  });

  // Reschedule responses
  // Fix 15a: the teacher can delete a material link or an assessment, after
  // confirming. Nothing else points at these, so nothing is left dangling.
  // (A material's Drive file itself is not touched, only the link.)
  document.querySelectorAll(".btn-delete-material").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const m = (state.data.materials || []).find((x) => x.id === btn.dataset.id);
      if (!m) return;
      const ok = window.confirm(
        `Remove the link "${m.title}"?\n\nThe file in Google Drive is not deleted, only this link. This can't be undone.`
      );
      if (!ok) return;
      await deleteWithMessage(
        doc(db, "tutoring_assignments", assignment.id, "materials", m.id),
        btn,
        "Link removed"
      );
    });
  });
  document.querySelectorAll(".btn-delete-assessment").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const a = (state.data.assessments || []).find((x) => x.id === btn.dataset.id);
      if (!a) return;
      const scoreNote =
        a.score !== null && a.score !== undefined ? ` Its score (${a.score} / ${a.maxScore}) will be lost.` : "";
      const ok = window.confirm(`Delete the assessment "${a.title}"?${scoreNote}\n\nThis can't be undone.`);
      if (!ok) return;
      await deleteWithMessage(
        doc(db, "tutoring_assignments", assignment.id, "assessments", a.id),
        btn,
        "Assessment deleted"
      );
    });
  });

  // Fix 15b: delete a topic or course with what belongs to it, after a warning
  // that names it all, in one save. Session history blocks it (see courseDeletePlan).
  const removeTopicsFrom = (batch, col, records, field, topicIds) => {
    records.forEach((r) =>
      batch.update(doc(db, "tutoring_assignments", assignment.id, col, r.id), {
        [field]: (r[field] || []).filter((id) => !topicIds.includes(id)),
        updatedAt: serverTimestamp()
      })
    );
  };
  const commitDelete = async (batch, btn, doneMessage, what) => {
    btn.disabled = true;
    try {
      await batch.commit();
      toast(doneMessage);
    } catch (e) {
      console.error(`Could not delete ${what}:`, e);
      toast("Could not delete. Nothing was changed. Please try again.");
      btn.disabled = false;
    }
  };

  document.querySelectorAll(".btn-delete-topic").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const t = (state.data.topics || []).find((x) => x.id === btn.dataset.id);
      if (!t) return;
      const plan = topicDeletePlan(t.id, state.data);
      if (plan.blockers.length > 0) {
        window.alert(
          `Can't delete the topic "${t.title}": it is part of the session history (${joinPhrases(plan.blockers)}).`
        );
        return;
      }
      const takenOff = [
        ...countPhrase(plan.assessmentsToUpdate.length, "assessment", "assessments"),
        ...countPhrase(plan.sessionsToUpdate.length, "planned session", "planned sessions")
      ];
      const note = takenOff.length ? `\n\nIt will be taken off ${joinPhrases(takenOff)} (they stay).` : "";
      if (!window.confirm(`Delete the topic "${t.title}"?${note}\n\nThis can't be undone.`)) return;
      const batch = writeBatch(db);
      removeTopicsFrom(batch, "assessments", plan.assessmentsToUpdate, "coveredTopicIds", plan.topicIds);
      removeTopicsFrom(batch, "planned_sessions", plan.sessionsToUpdate, "topicIds", plan.topicIds);
      batch.delete(doc(db, "tutoring_assignments", assignment.id, "topics", t.id));
      await commitDelete(batch, btn, "Topic deleted", `topic ${t.id}`);
    });
  });

  document.querySelectorAll(".btn-delete-course").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const c = (state.data.courses || []).find((x) => x.id === btn.dataset.id);
      if (!c) return;
      const plan = courseDeletePlan(c.id, state.data);
      if (plan.blockers.length > 0) {
        window.alert(
          `Can't delete ${c.code}: it still has ${joinPhrases(plan.blockers)}.\n\n` +
            "Session history is kept for reports, and planned sessions must be deleted first."
        );
        return;
      }
      const goes = [
        ...countPhrase(plan.topics.length, "topic", "topics"),
        ...countPhrase(plan.assessments.length, "assessment", "assessments"),
        ...countPhrase(plan.materials.length, "material link", "material links")
      ];
      const scoreNote = plan.scoredCount
        ? ` ${plan.scoredCount === 1 ? "1 assessment has a score" : `${plan.scoredCount} assessments have scores`} that will be lost.`
        : "";
      const driveNote = plan.materials.length ? " The files in Google Drive are not deleted." : "";
      const note = goes.length ? `\n\nThis also deletes its ${joinPhrases(goes)}.${scoreNote}${driveNote}` : "";
      if (!window.confirm(`Delete the course ${c.code} · ${c.title}?${note}\n\nThis can't be undone.`)) return;
      const batch = writeBatch(db);
      const del = (col, items) =>
        items.forEach((x) => batch.delete(doc(db, "tutoring_assignments", assignment.id, col, x.id)));
      del("materials", plan.materials);
      del("assessments", plan.assessments);
      del("topics", plan.topics);
      removeTopicsFrom(batch, "assessments", plan.otherAssessmentsToUpdate, "coveredTopicIds", plan.topicIds);
      removeTopicsFrom(batch, "planned_sessions", plan.sessionsToUpdate, "topicIds", plan.topicIds);
      batch.delete(doc(db, "tutoring_assignments", assignment.id, "courses", c.id));
      await commitDelete(batch, btn, goes.length ? `Course deleted with its ${joinPhrases(goes)}` : "Course deleted", `course ${c.id}`);
    });
  });

  // Fix 15c: delete a planned session that has not started. Answered reschedule
  // requests stay as the record of what was agreed. Attached material links stay
  // with their course. The student's alarm is removed by the Android app.
  document.querySelectorAll(".btn-delete-session").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const s = (state.data.plannedSessions || []).find((x) => x.id === btn.dataset.id);
      if (!s) return;
      const plan = sessionDeletePlan(s.id, state.data);
      if (plan.blocker) {
        window.alert(`Can't delete the session on ${s.date} at ${s.startTime}: ${plan.blocker}`);
        return;
      }
      const courseCodes = (s.courseIds || [])
        .map((id) => state.data.courses.find((c) => c.id === id)?.code)
        .filter(Boolean)
        .join(", ");
      const linkNote = plan.materials.length
        ? `\n\nIts ${plan.materials.length === 1 ? "material link stays" : `${plan.materials.length} material links stay`} with the course.`
        : "";
      const ok = window.confirm(
        `Delete the session on ${s.date} at ${s.startTime}${courseCodes ? ` (${courseCodes})` : ""}?\n\n` +
          `The student's alarm for it will be removed.${linkNote}\n\nThis can't be undone.`
      );
      if (!ok) return;
      const batch = writeBatch(db);
      plan.materials.forEach((m) =>
        batch.update(doc(db, "tutoring_assignments", assignment.id, "materials", m.id), {
          plannedSessionId: "",
          updatedAt: serverTimestamp()
        })
      );
      batch.delete(doc(db, "tutoring_assignments", assignment.id, "planned_sessions", s.id));
      await commitDelete(batch, btn, "Session deleted", `session ${s.id}`);
    });
  });

  // Fix 12: approving marks the request approved AND moves the session to the
  // agreed slot (the counter-proposal if there is one, otherwise the proposal),
  // in one batch, so the two can never disagree. Same in TutorRepository.kt
  // (respondToRescheduleRequest).
  document.querySelectorAll(".btn-resched-approve").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const r = (state.data.rescheduleRequests || []).find((x) => x.id === btn.dataset.id);
      if (!r) return;
      btn.disabled = true;
      try {
        const batch = writeBatch(db);
        batch.update(doc(db, "tutoring_assignments", assignment.id, "reschedule_requests", r.id), {
          state: "approved",
          lastActorUid: state.user.uid,
          updatedAt: serverTimestamp()
        });
        batch.update(doc(db, "tutoring_assignments", assignment.id, "planned_sessions", r.plannedSessionId), {
          date: r.counterDate || r.proposedDate,
          startTime: r.counterTime || r.proposedTime,
          rescheduleRequestId: r.id,
          updatedAt: serverTimestamp()
        });
        await batch.commit();
        toast("Reschedule approved — session moved");
      } catch (e) {
        console.error("Could not approve the reschedule:", e);
        toast("Could not approve: nothing was changed. Please try again.");
        btn.disabled = false;
      }
    });
  });
  document.querySelectorAll(".btn-resched-decline").forEach((btn) => {
    btn.addEventListener("click", async () => {
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "reschedule_requests", btn.dataset.id), {
        state: "declined",
        lastActorUid: state.user.uid,
        updatedAt: serverTimestamp()
      });
      toast("Reschedule declined");
    });
  });

  // Check-in & Void Incident & Escalation
  document.getElementById("form-checkin")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "check_ins"), {
      note: fd.get("note").toString().slice(0, 400),
      relatedIncidentIds: state.data.incidents.filter((i) => !i.voided).slice(0, 5).map((i) => i.id),
      occurredAtMs: Date.now(),
      teacherUid: assignment.teacherUid,
      supervisorUid: assignment.supervisorUid || "",
      memberUids: [assignment.teacherUid, assignment.supervisorUid].filter(Boolean),
      createdAt: serverTimestamp()
    });
    e.target.reset();
    toast("Check-in logged");
  });

  document.querySelectorAll(".btn-void-incident").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const voided = btn.dataset.voided === "true";
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "incidents", btn.dataset.id), {
        voided: !voided,
        updatedAt: serverTimestamp()
      });
    });
  });

  document.getElementById("form-escalation")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    const activeInc = state.data.incidents.filter((i) => !i.voided);
    await addDoc(collection(db, "tutoring_assignments", assignment.id, "escalations"), {
      title: fd.get("title").toString().slice(0, 160),
      summary: fd.get("summary").toString().slice(0, 2000),
      evidenceItems: activeInc.map((i) => `${formatDateTimeMs(i.occurredAtMs)}: ${i.category} (${i.studentReason})`),
      checkInSummary: state.data.checkIns[0]?.note || "Check-in logged prior to escalation",
      status: "open",
      supervisorResponse: "",
      teacherUid: assignment.teacherUid,
      supervisorUid: assignment.supervisorUid || "",
      memberUids: [assignment.teacherUid, assignment.supervisorUid].filter(Boolean),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    e.target.reset();
    toast("Escalated to supervisor");
  });

  // Supervisor escalation response
  document.querySelectorAll(".form-sup-esc").forEach((form) => {
    form.addEventListener("submit", async (e) => {
      e.preventDefault();
      const fd = new FormData(form);
      await updateDoc(doc(db, "tutoring_assignments", assignment.id, "escalations", form.dataset.id), {
        status: fd.get("status"),
        supervisorResponse: fd.get("supervisorResponse").toString().slice(0, 1000),
        updatedAt: serverTimestamp()
      });
      toast("Escalation updated");
    });
  });

  // Report & settings
  document.getElementById("btn-autodraft-report")?.addEventListener("click", () => {
    const draft = buildDescriptiveReportDraft(
      assignment,
      standings,
      state.data.sessionRecords,
      state.data.sessionNotes,
      state.data.comprehensionEntries
    );
    const ta = document.getElementById("report-textarea");
    if (ta) ta.value = draft;
    toast("Semester draft generated");
  });
  document.getElementById("btn-print-report")?.addEventListener("click", () => window.print());
  document.getElementById("form-report-settings")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    await updateDoc(doc(db, "tutoring_assignments", assignment.id), {
      reportStatus: fd.get("reportStatus"),
      descriptiveReportText: fd.get("descriptiveReportText").toString().slice(0, 10000),
      lateThresholdCount: parseInt(fd.get("lateThresholdCount"), 10) || 3,
      lateThresholdWeeks: parseInt(fd.get("lateThresholdWeeks"), 10) || 2,
      noShowThresholdCount: parseInt(fd.get("noShowThresholdCount"), 10) || 2,
      noShowThresholdWeeks: parseInt(fd.get("noShowThresholdWeeks"), 10) || 4,
      agingWeeks: Math.min(16, Math.max(1, parseInt(fd.get("agingWeeks"), 10) || 7)),
      updatedAt: serverTimestamp()
    });
    toast("Report & thresholds saved");
  });
}
