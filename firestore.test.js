const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const TEACHER_UID = "teacher_001";
const STUDENT_UID = "student_002";
const SUPERVISOR_UID = "supervisor_003";
const OUTSIDER_UID = "outsider_999";
const ASSIGNMENT_ID = "assign_001";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function baseAssignmentPayload(ts) {
  return {
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    title: "Physics & Calculus Tutoring",
    teacherName: "Dr. Tariq",
    studentName: "Zaid",
    supervisorName: "Dean Kareem",
    mode: "teacher_student",
    status: "active",
    startDate: "2026-09-01",
    studentInviteCode: "STU12345",
    supervisorInviteCode: "SUP12345",
    lateThresholdCount: 3,
    lateThresholdWeeks: 2,
    noShowThresholdCount: 2,
    noShowThresholdWeeks: 4,
    agingWeeks: 7,
    reportStatus: "draft",
    descriptiveReportText: "",
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Unauthenticated users cannot read or write tutoring_assignments", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);
  await assertFails(unauthDb.collection("tutoring_assignments").get());
  await assertFails(
    unauthDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set(baseAssignmentPayload(past))
  );
});

test("Teacher can create, list with memberUids filter, and update assignment; unfiltered list fails", async () => {
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    teacherDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set({ ...baseAssignmentPayload(past), createdAt: serverTime() })
  );

  await assertSucceeds(
    teacherDb
      .collection("tutoring_assignments")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );

  await assertFails(teacherDb.collection("tutoring_assignments").get());

  await assertSucceeds(
    teacherDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .update({
        reportStatus: "ready",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Reject future timestamp
  await assertFails(
    teacherDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .update({
        reportStatus: "submitted",
        updatedAt: new Date(Date.now() + 60000),
      })
  );
});

test("Outsider cannot read or write assignment or courses", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set(baseAssignmentPayload(past));
  });

  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  await assertFails(
    outsiderDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).get()
  );
  await assertFails(
    outsiderDb
      .collection("tutoring_assignments")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
  await assertFails(
    outsiderDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .collection("courses")
      .doc("c1")
      .set({
        title: "Hack",
        code: "H101",
        semester: "Fall",
        teacherUid: OUTSIDER_UID,
        memberUids: [OUTSIDER_UID],
        createdAt: past,
        updatedAt: past,
      })
  );
});

// ---------- Invites and joining (fix 6, step 6b) ----------
// Joining an assignment must spend a valid invite: the seat claim and the
// deletion of the invite happen in one batch, or the database refuses both.

const DAY_MS = 24 * 60 * 60 * 1000;
const STU_CODE = "STUAAAAAAAAAA";
const SUP_CODE = "SUPBBBBBBBBBB";
const OTHER_ASSIGNMENT_ID = "assign_other";

function invitePayload(overrides = {}) {
  return {
    assignmentId: ASSIGNMENT_ID,
    role: "student",
    assignmentTitle: "Physics & Calculus",
    teacherName: "Dr. Tariq",
    createdByUid: TEACHER_UID,
    createdAt: serverTime(),
    expiresAt: new Date(Date.now() + 7 * DAY_MS),
    ...overrides,
  };
}

// An assignment with empty student and supervisor seats, plus invites for both.
async function seedOpenAssignmentWithInvites(inviteOverrides = {}) {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("tutoring_assignments").doc(ASSIGNMENT_ID).set({
      ...baseAssignmentPayload(past),
      studentUid: "",
      studentName: "",
      supervisorUid: "",
      supervisorName: "",
      memberUids: [TEACHER_UID],
    });
    await db.collection("assignment_invites").doc(STU_CODE).set(invitePayload(inviteOverrides));
    await db
      .collection("assignment_invites")
      .doc(SUP_CODE)
      .set(invitePayload({ role: "supervisor", ...inviteOverrides }));
  });
}

function studentClaim(code, overrides = {}) {
  return {
    studentUid: STUDENT_UID,
    studentName: "Zaid",
    memberUids: [TEACHER_UID, STUDENT_UID],
    joinInviteCode: code,
    updatedAt: new Date(Date.now() - 1000),
    ...overrides,
  };
}

// The way the apps join: claim the seat and delete the invite in one batch.
function joinBatch(db, code, claim = studentClaim(code)) {
  const batch = db.batch();
  batch.update(db.collection("tutoring_assignments").doc(ASSIGNMENT_ID), claim);
  batch.delete(db.collection("assignment_invites").doc(code));
  return batch.commit();
}

test("Invites: student can look up a valid invite by exact code, but cannot list invites", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(studentDb.collection("assignment_invites").doc(STU_CODE).get());
  await assertFails(studentDb.collection("assignment_invites").get());
});

test("Invites: an expired invite cannot be looked up", async () => {
  await seedOpenAssignmentWithInvites({ expiresAt: new Date(Date.now() - 1000) });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(studentDb.collection("assignment_invites").doc(STU_CODE).get());
});

test("Joining: student joins with a valid invite and it is used up", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(joinBatch(studentDb, STU_CODE));

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const invite = await db.collection("assignment_invites").doc(STU_CODE).get();
    const assignment = await db.collection("tutoring_assignments").doc(ASSIGNMENT_ID).get();
    if (invite.exists) throw new Error("Invite should have been deleted");
    if (assignment.data().studentUid !== STUDENT_UID) throw new Error("Student should hold the seat");
  });
});

test("Joining: the exact way the apps join (arrayUnion and server time) is accepted", async () => {
  const { FieldValue } = require("firebase/compat/app").default.firestore;
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    joinBatch(studentDb, STU_CODE, {
      studentUid: STUDENT_UID,
      studentName: "Zaid",
      memberUids: FieldValue.arrayUnion(STUDENT_UID),
      joinInviteCode: STU_CODE,
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
});

test("Creating invites: the exact way the apps create them (server time, 7-day expiry) is accepted", async () => {
  const { FieldValue } = require("firebase/compat/app").default.firestore;
  await seedOpenAssignmentWithInvites();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(
    teacherDb
      .collection("assignment_invites")
      .doc("STUGGGGGGGGGG")
      .set(invitePayload({ createdAt: FieldValue.serverTimestamp() }))
  );
});

test("Joining: supervisor joins with a valid supervisor invite", async () => {
  await seedOpenAssignmentWithInvites();
  const supervisorDb = testEnv.authenticatedContext(SUPERVISOR_UID).firestore();
  await assertSucceeds(
    joinBatch(supervisorDb, SUP_CODE, {
      supervisorUid: SUPERVISOR_UID,
      supervisorName: "Dean Kareem",
      memberUids: [TEACHER_UID, SUPERVISOR_UID],
      joinInviteCode: SUP_CODE,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Joining: claiming a seat without any invite is refused", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  const { joinInviteCode, ...claimWithoutCode } = studentClaim(STU_CODE);
  await assertFails(
    studentDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).update(claimWithoutCode)
  );
});

test("Joining: naming an invite but not deleting it is refused", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    studentDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).update(studentClaim(STU_CODE))
  );
});

test("Joining: an expired invite is refused", async () => {
  await seedOpenAssignmentWithInvites({ expiresAt: new Date(Date.now() - 1000) });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(joinBatch(studentDb, STU_CODE));
});

test("Joining: a supervisor invite cannot claim the student seat", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(joinBatch(studentDb, SUP_CODE, studentClaim(SUP_CODE)));
});

test("Joining: an invite for a different assignment is refused", async () => {
  await seedOpenAssignmentWithInvites({ assignmentId: OTHER_ASSIGNMENT_ID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(joinBatch(studentDb, STU_CODE));
});

test("Joining: the joiner cannot remove the teacher from the member list", async () => {
  await seedOpenAssignmentWithInvites();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    joinBatch(studentDb, STU_CODE, studentClaim(STU_CODE, { memberUids: [STUDENT_UID] }))
  );
});

test("Creating invites: teacher can create a 7-day invite for their own assignment, not a 30-day one", async () => {
  await seedOpenAssignmentWithInvites();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(
    teacherDb.collection("assignment_invites").doc("STUCCCCCCCCCC").set(invitePayload())
  );
  await assertFails(
    teacherDb
      .collection("assignment_invites")
      .doc("STUDDDDDDDDDD")
      .set(invitePayload({ expiresAt: new Date(Date.now() + 30 * DAY_MS) }))
  );
});

test("Replacing a code: teacher creates a new invite, updates the assignment, then deletes the old invite", async () => {
  const { FieldValue } = require("firebase/compat/app").default.firestore;
  await seedOpenAssignmentWithInvites();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const NEW_CODE = "STUHHHHHHHHHH";

  // Step 1 (one batch): new invite + new code on the assignment. Same as both apps.
  const batch = teacherDb.batch();
  batch.set(
    teacherDb.collection("assignment_invites").doc(NEW_CODE),
    invitePayload({ createdAt: FieldValue.serverTimestamp() })
  );
  batch.update(teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID), {
    studentInviteCode: NEW_CODE,
    updatedAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(batch.commit());

  // Step 2 (separate save): delete the old invite.
  await assertSucceeds(teacherDb.collection("assignment_invites").doc(STU_CODE).delete());
});

test("Replacing a code: an outsider cannot change an assignment's code or delete its invite", async () => {
  await seedOpenAssignmentWithInvites();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  await assertFails(
    outsiderDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).update({
      studentInviteCode: "STUIIIIIIIIII",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(outsiderDb.collection("assignment_invites").doc(STU_CODE).delete());
});

test("Creating invites: an invite with no expiry is refused", async () => {
  await seedOpenAssignmentWithInvites();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const { expiresAt, ...noExpiry } = invitePayload();
  await assertFails(teacherDb.collection("assignment_invites").doc("STUEEEEEEEEEE").set(noExpiry));
});

test("Creating invites: an outsider cannot create an invite for someone else's assignment", async () => {
  await seedOpenAssignmentWithInvites();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  await assertFails(
    outsiderDb
      .collection("assignment_invites")
      .doc("STUFFFFFFFFFF")
      .set(invitePayload({ createdByUid: OUTSIDER_UID }))
  );
});

test("Visibility matrix: behavior notes hidden from supervisor; escalations hidden from student; teaching feedback hidden from teacher", async () => {
  const past = new Date(Date.now() - 5000);
  const assignRef = (db) =>
    db.collection("tutoring_assignments").doc(ASSIGNMENT_ID);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await assignRef(db).set(baseAssignmentPayload(past));
    await assignRef(db)
      .collection("session_notes")
      .doc("note_1")
      .set({
        sessionRecordId: "rec_1",
        noteType: "positive",
        category: "came_prepared",
        comment: "Brought solved problem set",
        teacherUid: TEACHER_UID,
        studentUid: STUDENT_UID,
        memberUids: [TEACHER_UID, STUDENT_UID],
        createdAt: past,
      });
    await assignRef(db)
      .collection("escalations")
      .doc("esc_1")
      .set({
        title: "Repeated late starts",
        summary: "3 late starts after check-in",
        evidenceItems: ["2026-11-01: +20m (traffic)"],
        checkInSummary: "Spoke on 2026-11-10",
        status: "open",
        teacherUid: TEACHER_UID,
        supervisorUid: SUPERVISOR_UID,
        memberUids: [TEACHER_UID, SUPERVISOR_UID],
        createdAt: past,
        updatedAt: past,
      });
    await assignRef(db)
      .collection("teaching_feedback")
      .doc("fb_1")
      .set({
        sessionRecordId: "rec_1",
        monthKey: "2026-11",
        paceRating: 4,
        clarityRating: 5,
        methodRating: 5,
        deliveryRating: 4,
        comment: "Very clear explanations",
        teacherUid: TEACHER_UID,
        studentUid: STUDENT_UID,
        supervisorUid: SUPERVISOR_UID,
        memberUids: [STUDENT_UID, SUPERVISOR_UID],
        createdAt: past,
      });
    await assignRef(db)
      .collection("teaching_feedback_monthly")
      .doc("2026-11")
      .set({
        monthKey: "2026-11",
        responseCount: 1,
        paceSum: 4,
        claritySum: 5,
        methodSum: 5,
        deliverySum: 4,
        teacherUid: TEACHER_UID,
        studentUid: STUDENT_UID,
        supervisorUid: SUPERVISOR_UID,
        memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
        createdAt: past,
        updatedAt: past,
      });
  });

  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  const supervisorDb = testEnv.authenticatedContext(SUPERVISOR_UID).firestore();

  // Behavior notes: Teacher & Student YES, Supervisor NO
  await assertSucceeds(
    assignRef(teacherDb)
      .collection("session_notes")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
  await assertSucceeds(
    assignRef(studentDb)
      .collection("session_notes")
      .where("memberUids", "array-contains", STUDENT_UID)
      .get()
  );
  await assertFails(assignRef(supervisorDb).collection("session_notes").get());
  await assertFails(
    assignRef(supervisorDb)
      .collection("session_notes")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
  await assertFails(
    assignRef(supervisorDb).collection("session_notes").doc("note_1").get()
  );

  // Escalations: Teacher & Supervisor YES, Student NO
  await assertSucceeds(
    assignRef(teacherDb)
      .collection("escalations")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
  await assertSucceeds(
    assignRef(supervisorDb)
      .collection("escalations")
      .where("memberUids", "array-contains", SUPERVISOR_UID)
      .get()
  );
  await assertFails(assignRef(studentDb).collection("escalations").get());
  await assertFails(
    assignRef(studentDb)
      .collection("escalations")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
  await assertFails(
    assignRef(studentDb).collection("escalations").doc("esc_1").get()
  );

  // Confidential teaching feedback: Student & Supervisor YES, Teacher NO
  await assertSucceeds(
    assignRef(studentDb)
      .collection("teaching_feedback")
      .where("memberUids", "array-contains", STUDENT_UID)
      .get()
  );
  await assertSucceeds(
    assignRef(supervisorDb)
      .collection("teaching_feedback")
      .where("memberUids", "array-contains", SUPERVISOR_UID)
      .get()
  );
  await assertFails(assignRef(teacherDb).collection("teaching_feedback").get());
  await assertFails(
    assignRef(teacherDb)
      .collection("teaching_feedback")
      .where("memberUids", "array-contains", SUPERVISOR_UID)
      .get()
  );
  await assertFails(
    assignRef(teacherDb).collection("teaching_feedback").doc("fb_1").get()
  );

  // Aggregated monthly teaching feedback: Teacher YES
  await assertSucceeds(
    assignRef(teacherDb)
      .collection("teaching_feedback_monthly")
      .where("memberUids", "array-contains", TEACHER_UID)
      .get()
  );
});

test("Academic workflow: courses, topics, assessments, plans, sessions, reschedule & incidents parity", async () => {
  const past = new Date(Date.now() - 5000);
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();

  await assertSucceeds(
    teacherDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set({ ...baseAssignmentPayload(past), createdAt: serverTime() })
  );

  const tRef = teacherDb
    .collection("tutoring_assignments")
    .doc(ASSIGNMENT_ID);
  const sRef = studentDb
    .collection("tutoring_assignments")
    .doc(ASSIGNMENT_ID);

  await assertSucceeds(
    tRef.collection("courses").doc("course_1").set({
      title: "Calculus I",
      code: "MATH101",
      instructor: "Prof. Lin",
      semester: "Fall 2026",
      schedule: "Sat/Mon 5pm",
      targetGrade: 90.0,
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
      createdAt: serverTime(),
      updatedAt: past,
    })
  );

  // Reject extra @DocumentId 'id' key
  await assertFails(
    tRef.collection("courses").doc("course_bad").set({
      id: "course_bad",
      title: "Bad",
      code: "B1",
      semester: "Fall",
      teacherUid: TEACHER_UID,
      memberUids: [TEACHER_UID],
      createdAt: serverTime(),
      updatedAt: past,
    })
  );

  await assertSucceeds(
    tRef.collection("topics").doc("topic_1").set({
      courseId: "course_1",
      title: "Limits & Continuity",
      chapterOrder: 1,
      examinable: true,
      covered: true,
      latestUnderstanding: "unrated",
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
      createdAt: serverTime(),
      updatedAt: past,
    })
  );

  await assertSucceeds(
    sRef.collection("topics").doc("topic_1").update({
      latestUnderstanding: "understood",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    sRef.collection("reschedule_requests").doc("req_1").set({
      plannedSessionId: "sess_1",
      requesterRole: "student",
      requesterUid: STUDENT_UID,
      originalSlot: "2026-11-28 17:00",
      proposedDate: "2026-11-29",
      proposedTime: "18:00",
      reason: "Lab ran late",
      state: "requested",
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
      createdAt: serverTime(),
      updatedAt: past,
    })
  );

  await assertSucceeds(
    tRef.collection("reschedule_requests").doc("req_1").update({
      state: "approved",
      responseNote: "Confirmed for Sunday 6pm",
      lastActorUid: TEACHER_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    tRef.collection("incidents").doc("inc_1").set({
      sessionRecordId: "rec_1",
      category: "late_15_plus",
      studentReason: "pending",
      voided: false,
      occurredAtMs: Date.now() - 10000,
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      memberUids: [TEACHER_UID, STUDENT_UID],
      createdAt: serverTime(),
      updatedAt: past,
    })
  );

  await assertSucceeds(
    sRef.collection("incidents").doc("inc_1").update({
      studentReason: "traffic",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

// --- Fix 7: confidential teaching feedback must name the workspace's real supervisor ---

function feedbackPayload(overrides = {}) {
  return {
    sessionRecordId: "rec_1",
    monthKey: "2026-11",
    paceRating: 4,
    clarityRating: 5,
    methodRating: 5,
    deliveryRating: 4,
    comment: "Very clear explanations",
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [STUDENT_UID, SUPERVISOR_UID],
    createdAt: serverTime(),
    ...overrides,
  };
}

// A workspace whose supervisor has joined, with one feedback record written
// before they joined (so it names no supervisor yet).
async function seedFeedbackBeforeSupervisorJoined() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ref = db.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(new Date(Date.now() - 5000)));
    await ref
      .collection("teaching_feedback")
      .doc("fb_old")
      .set(feedbackPayload({ supervisorUid: "", memberUids: [STUDENT_UID] }));
  });
}

function feedbackRef(db, id) {
  return db
    .collection("tutoring_assignments")
    .doc(ASSIGNMENT_ID)
    .collection("teaching_feedback")
    .doc(id);
}

test("Feedback: teacher cannot point the supervisor field at himself", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(
    feedbackRef(teacherDb, "fb_old").update({
      supervisorUid: TEACHER_UID,
      memberUids: [STUDENT_UID, TEACHER_UID],
    })
  );
});

// Fix 8: catching up older feedback for a late-joining supervisor is done by the
// student's app, not the teacher's. The teacher cannot edit feedback at all.
test("Feedback: teacher cannot edit feedback at all, even to add the real supervisor", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(
    feedbackRef(teacherDb, "fb_old").update({
      supervisorUid: SUPERVISOR_UID,
      memberUids: [STUDENT_UID, SUPERVISOR_UID],
    })
  );
});

test("Feedback: student can add the workspace's real supervisor to his older feedback", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    feedbackRef(studentDb, "fb_old").update({
      supervisorUid: SUPERVISOR_UID,
      memberUids: [STUDENT_UID, SUPERVISOR_UID],
    })
  );
});

test("Feedback: student cannot re-address older feedback to the teacher", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    feedbackRef(studentDb, "fb_old").update({
      supervisorUid: TEACHER_UID,
      memberUids: [STUDENT_UID, TEACHER_UID],
    })
  );
});

test("Feedback: student's catch-up cannot change the ratings", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    feedbackRef(studentDb, "fb_old").update({
      supervisorUid: SUPERVISOR_UID,
      memberUids: [STUDENT_UID, SUPERVISOR_UID],
      paceRating: 1,
    })
  );
});

test("Feedback: the student's catch-up query (his own feedback) is allowed", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    studentDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .collection("teaching_feedback")
      .where("memberUids", "array-contains", STUDENT_UID)
      .get()
  );
});

test("Feedback: student cannot file feedback naming the teacher as supervisor", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    feedbackRef(studentDb, "fb_new").set(
      feedbackPayload({ supervisorUid: TEACHER_UID, memberUids: [STUDENT_UID, TEACHER_UID] })
    )
  );
});

test("Feedback: student files feedback the way the app does (real supervisor)", async () => {
  await seedFeedbackBeforeSupervisorJoined();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(feedbackRef(studentDb, "fb_new").set(feedbackPayload()));
});

// --- Fix 9: reschedule requests: whoever acted last waits; the other person answers ---

function reschedulePayload(overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    plannedSessionId: "sess_1",
    requesterRole: "student",
    requesterUid: STUDENT_UID,
    originalSlot: "2026-11-28 17:00",
    proposedDate: "2026-11-29",
    proposedTime: "18:00",
    reason: "Lab ran late",
    state: "requested",
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

async function seedRescheduleRequest(overrides = {}) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ref = db.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(new Date(Date.now() - 5000)));
    await ref.collection("reschedule_requests").doc("req_9").set(reschedulePayload(overrides));
  });
}

function rescheduleRef(db) {
  return db
    .collection("tutoring_assignments")
    .doc(ASSIGNMENT_ID)
    .collection("reschedule_requests")
    .doc("req_9");
}

function answer(uid, fields) {
  return { ...fields, lastActorUid: uid, updatedAt: new Date(Date.now() - 1000) };
}

test("Reschedule: the student cannot approve his own request", async () => {
  await seedRescheduleRequest();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(rescheduleRef(studentDb).update(answer(STUDENT_UID, { state: "approved" })));
});

test("Reschedule: the teacher cannot approve his own request", async () => {
  await seedRescheduleRequest({ requesterRole: "teacher", requesterUid: TEACHER_UID });
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(rescheduleRef(teacherDb).update(answer(TEACHER_UID, { state: "approved" })));
});

test("Reschedule: the other person can approve", async () => {
  await seedRescheduleRequest();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(rescheduleRef(teacherDb).update(answer(TEACHER_UID, { state: "approved" })));
});

test("Reschedule: after a counter-proposal, the counter-proposer cannot approve it", async () => {
  await seedRescheduleRequest({
    state: "counter_proposed",
    counterDate: "2026-11-30",
    counterTime: "17:00",
    lastActorUid: TEACHER_UID,
  });
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(rescheduleRef(teacherDb).update(answer(TEACHER_UID, { state: "approved" })));
});

test("Reschedule: after a counter-proposal, the original requester can approve it", async () => {
  await seedRescheduleRequest({
    state: "counter_proposed",
    counterDate: "2026-11-30",
    counterTime: "17:00",
    lastActorUid: TEACHER_UID,
  });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(rescheduleRef(studentDb).update(answer(STUDENT_UID, { state: "approved" })));
});

test("Reschedule: an approved request is final", async () => {
  await seedRescheduleRequest({ state: "approved", lastActorUid: TEACHER_UID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(rescheduleRef(studentDb).update(answer(STUDENT_UID, { state: "declined" })));
});

test("Reschedule: a response cannot rewrite the proposed date", async () => {
  await seedRescheduleRequest();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(
    rescheduleRef(teacherDb).update(
      answer(TEACHER_UID, { state: "approved", proposedDate: "2026-12-25" })
    )
  );
});

test("Reschedule: a response that does not record who answered is refused", async () => {
  await seedRescheduleRequest();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(
    rescheduleRef(teacherDb).update({ state: "approved", updatedAt: new Date(Date.now() - 1000) })
  );
});

test("Reschedule: the supervisor cannot answer", async () => {
  await seedRescheduleRequest();
  const supervisorDb = testEnv.authenticatedContext(SUPERVISOR_UID).firestore();
  await assertFails(rescheduleRef(supervisorDb).update(answer(SUPERVISOR_UID, { state: "approved" })));
});

test("Reschedule: the teacher's member sync still works", async () => {
  await seedRescheduleRequest({ supervisorUid: "", memberUids: [TEACHER_UID, STUDENT_UID] });
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(
    rescheduleRef(teacherDb).update({
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    })
  );
});

// --- Fix 10: no app may delete a workspace record (it would strand all its data) ---

test("Workspace: the teacher cannot delete a workspace record from an app", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set(baseAssignmentPayload(new Date(Date.now() - 5000)));
  });
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).delete());
});

// --- Fix 12: approving a reschedule moves the session in the same save ---

function plannedSessionPayload(overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    planId: "plan_1",
    date: "2026-11-28",
    startTime: "17:00",
    durationMinutes: 60,
    courseIds: [],
    topicIds: [],
    sessionType: "regular",
    status: "planned",
    alarmEnabled: true,
    alarmLeadMinutes: 15,
    notes: "",
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

// A workspace with sessions sess_1 and sess_2, and request req_9 to move sess_1.
async function seedSessionAndRequest(requestOverrides = {}) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ref = db.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(new Date(Date.now() - 5000)));
    await ref.collection("planned_sessions").doc("sess_1").set(plannedSessionPayload());
    await ref.collection("planned_sessions").doc("sess_2").set(plannedSessionPayload());
    await ref
      .collection("reschedule_requests")
      .doc("req_9")
      .set(reschedulePayload({ counterDate: "", counterTime: "", ...requestOverrides }));
  });
}

function sessionRef(db, id) {
  return db
    .collection("tutoring_assignments")
    .doc(ASSIGNMENT_ID)
    .collection("planned_sessions")
    .doc(id);
}

// The save both apps make when approving: request approved + session moved.
function approveAndMove(db, uid, sessionId, date, time) {
  const batch = db.batch();
  batch.update(rescheduleRef(db), answer(uid, { state: "approved" }));
  batch.update(sessionRef(db, sessionId), {
    date,
    startTime: time,
    rescheduleRequestId: "req_9",
    updatedAt: new Date(Date.now() - 1000),
  });
  return batch.commit();
}

test("Session move: teacher approves the student's request and moves the session in one save", async () => {
  await seedSessionAndRequest();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(approveAndMove(teacherDb, TEACHER_UID, "sess_1", "2026-11-29", "18:00"));
});

test("Session move: student approves the teacher's request and moves the session in one save", async () => {
  await seedSessionAndRequest({ requesterRole: "teacher", requesterUid: TEACHER_UID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(approveAndMove(studentDb, STUDENT_UID, "sess_1", "2026-11-29", "18:00"));
});

test("Session move: student approves the teacher's counter-proposal and moves to the counter date", async () => {
  await seedSessionAndRequest({
    state: "counter_proposed",
    counterDate: "2026-11-30",
    counterTime: "16:00",
    lastActorUid: TEACHER_UID,
  });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(approveAndMove(studentDb, STUDENT_UID, "sess_1", "2026-11-30", "16:00"));
});

test("Session move: student cannot move a session without approving a request", async () => {
  await seedSessionAndRequest({ requesterRole: "teacher", requesterUid: TEACHER_UID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    sessionRef(studentDb, "sess_1").update({
      date: "2026-11-29",
      startTime: "18:00",
      rescheduleRequestId: "req_9",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Session move: student cannot move it to a date other than the agreed one", async () => {
  await seedSessionAndRequest({ requesterRole: "teacher", requesterUid: TEACHER_UID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(approveAndMove(studentDb, STUDENT_UID, "sess_1", "2026-12-25", "18:00"));
});

test("Session move: student cannot move a different session with the request", async () => {
  await seedSessionAndRequest({ requesterRole: "teacher", requesterUid: TEACHER_UID });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(approveAndMove(studentDb, STUDENT_UID, "sess_2", "2026-11-29", "18:00"));
});

test("Session move: student cannot reuse an already-approved request to move it again", async () => {
  await seedSessionAndRequest({
    requesterRole: "teacher",
    requesterUid: TEACHER_UID,
    state: "approved",
    lastActorUid: STUDENT_UID,
  });
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    sessionRef(studentDb, "sess_1").update({
      date: "2026-11-29",
      startTime: "18:00",
      rescheduleRequestId: "req_9",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Session move: student still can change only his alarm settings", async () => {
  await seedSessionAndRequest();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    sessionRef(studentDb, "sess_1").update({ alarmEnabled: false, updatedAt: new Date(Date.now() - 1000) })
  );
});

// --- Fix 15a: only the teacher may delete materials and assessments ---

async function seedDeletables() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const ref = ctx.firestore().collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(new Date(Date.now() - 5000)));
    const shared = {
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    };
    await ref.collection("materials").doc("mat_1").set({ title: "Week 3", driveUrl: "https://drive.google.com/x", ...shared });
    await ref.collection("assessments").doc("asmt_1").set({ title: "Midterm 1", score: 78, ...shared });
  });
}

for (const [col, id] of [["materials", "mat_1"], ["assessments", "asmt_1"]]) {
  test(`Delete ${col}: the teacher can delete one`, async () => {
    await seedDeletables();
    const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
    await assertSucceeds(
      teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection(col).doc(id).delete()
    );
  });

  test(`Delete ${col}: the student, supervisor and outsiders cannot`, async () => {
    await seedDeletables();
    for (const uid of [STUDENT_UID, SUPERVISOR_UID, OUTSIDER_UID]) {
      const otherDb = testEnv.authenticatedContext(uid).firestore();
      await assertFails(
        otherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection(col).doc(id).delete()
      );
    }
  });
}

// --- Fix 15b: only the teacher may delete courses and topics ---

async function seedCourseAndTopic() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const ref = ctx.firestore().collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(new Date(Date.now() - 5000)));
    const shared = {
      teacherUid: TEACHER_UID,
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    };
    await ref.collection("courses").doc("course_1").set({ title: "Calculus", code: "MATH101", ...shared });
    await ref.collection("topics").doc("topic_1").set({ title: "Limits", courseId: "course_1", ...shared });
  });
}

for (const [col, id] of [["courses", "course_1"], ["topics", "topic_1"]]) {
  test(`Delete ${col}: the teacher can delete one`, async () => {
    await seedCourseAndTopic();
    const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
    await assertSucceeds(
      teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection(col).doc(id).delete()
    );
  });

  test(`Delete ${col}: the student, supervisor and outsiders cannot`, async () => {
    await seedCourseAndTopic();
    for (const uid of [STUDENT_UID, SUPERVISOR_UID, OUTSIDER_UID]) {
      const otherDb = testEnv.authenticatedContext(uid).firestore();
      await assertFails(
        otherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection(col).doc(id).delete()
      );
    }
  });
}

// --- Fix 15b (cascade): a course goes with its topics, assessments and links;
// a topic is taken off assessments and planned sessions ---

async function seedFullCourse() {
  const past = new Date(Date.now() - 5000);
  const shared = {
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
  };
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const ref = ctx.firestore().collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(past));
    await ref.collection("courses").doc("course_1").set({ title: "Calculus", code: "MATH101", ...shared });
    await ref.collection("topics").doc("topic_1").set({ title: "Limits", courseId: "course_1", ...shared });
    await ref.collection("materials").doc("mat_1").set({ title: "Week 3", courseId: "course_1", ...shared });
    await ref.collection("assessments").doc("asmt_1").set({
      courseId: "course_1",
      title: "Midterm 1",
      type: "midterm",
      date: "2026-11-20",
      weight: 30,
      coveredTopicIds: ["topic_1", "topic_2"],
      score: 78,
      maxScore: 100,
      ...shared,
      createdAt: past,
      updatedAt: past,
    });
    await ref.collection("planned_sessions").doc("sess_1").set(plannedSessionPayload({ topicIds: ["topic_1"] }));
  });
}

test("Delete course: the teacher deletes a course with its topics, assessments and links in one save", async () => {
  await seedFullCourse();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
  const batch = teacherDb.batch();
  batch.delete(ref.collection("materials").doc("mat_1"));
  batch.delete(ref.collection("topics").doc("topic_1"));
  batch.delete(ref.collection("assessments").doc("asmt_1"));
  batch.delete(ref.collection("courses").doc("course_1"));
  await assertSucceeds(batch.commit());
});

test("Delete topic: the teacher takes it off an assessment and a planned session, then deletes it, in one save", async () => {
  await seedFullCourse();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
  const now = new Date(Date.now() - 1000);
  const batch = teacherDb.batch();
  batch.update(ref.collection("assessments").doc("asmt_1"), { coveredTopicIds: ["topic_2"], updatedAt: now });
  batch.update(ref.collection("planned_sessions").doc("sess_1"), { topicIds: [], updatedAt: now });
  batch.delete(ref.collection("topics").doc("topic_1"));
  await assertSucceeds(batch.commit());
});

test("Delete topic: the student cannot take a topic off an assessment", async () => {
  await seedFullCourse();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    studentDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .collection("assessments")
      .doc("asmt_1")
      .update({ coveredTopicIds: [], updatedAt: new Date(Date.now() - 1000) })
  );
});

// --- Fix 15c: only the teacher may delete a planned session ---

test("Delete planned session: the teacher can delete one", async () => {
  await seedSessionAndRequest();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(sessionRef(teacherDb, "sess_2").delete());
});

test("Delete planned session: the student, supervisor and outsiders cannot", async () => {
  await seedSessionAndRequest();
  for (const uid of [STUDENT_UID, SUPERVISOR_UID, OUTSIDER_UID]) {
    const otherDb = testEnv.authenticatedContext(uid).firestore();
    await assertFails(sessionRef(otherDb, "sess_2").delete());
  }
});

// --- Fix 16: a score can be cleared (the field is removed, so it shows as pending) ---

test("Clear score: the teacher can remove a score", async () => {
  await seedFullCourse();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("assessments").doc("asmt_1");
  await assertSucceeds(
    ref.update({ score: require("firebase/compat/app").default.firestore.FieldValue.delete(), updatedAt: new Date(Date.now() - 1000) })
  );
});

test("Clear score: the student cannot remove a score", async () => {
  await seedFullCourse();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  const ref = studentDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("assessments").doc("asmt_1");
  await assertFails(
    ref.update({ score: require("firebase/compat/app").default.firestore.FieldValue.delete(), updatedAt: new Date(Date.now() - 1000) })
  );
});

test("Clear score: an empty (null) score is still refused", async () => {
  await seedFullCourse();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("assessments").doc("asmt_1");
  await assertFails(ref.update({ score: null, updatedAt: new Date(Date.now() - 1000) }));
});

// --- Fix 18: member sync is saved in chunks of 400; a full chunk is accepted ---

test("Member sync: a batch of 450 member-list updates by the teacher is accepted", async () => {
  const past = new Date(Date.now() - 5000);
  const before = { teacherUid: TEACHER_UID, studentUid: STUDENT_UID, supervisorUid: "", memberUids: [TEACHER_UID, STUDENT_UID] };
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const ref = ctx.firestore().collection("tutoring_assignments").doc(ASSIGNMENT_ID);
    await ref.set(baseAssignmentPayload(past));
    const seed = ctx.firestore().batch();
    for (let i = 0; i < 450; i++) {
      seed.set(ref.collection("courses").doc(`course_${i}`), {
        title: `Course ${i}`,
        code: `C${i}`,
        semester: "Fall 2026",
        ...before,
        createdAt: past,
        updatedAt: past,
      });
    }
    await seed.commit();
  });
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID);
  const batch = teacherDb.batch();
  for (let i = 0; i < 450; i++) {
    batch.update(ref.collection("courses").doc(`course_${i}`), {
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    });
  }
  await assertSucceeds(batch.commit());
});

// --- Fix 21: createdAt must be the server's time; only the student's app
// writes the monthly teaching-feedback numbers ---

const serverTime = () => require("firebase/compat/app").default.firestore.FieldValue.serverTimestamp();
const increment = (n) => require("firebase/compat/app").default.firestore.FieldValue.increment(n);

async function seedAssignmentOnly() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("tutoring_assignments").doc(ASSIGNMENT_ID).set(baseAssignmentPayload(new Date(Date.now() - 5000)));
  });
}

function newCourse(createdAt) {
  return {
    title: "Physics",
    code: "PHY101",
    semester: "Fall 2026",
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    createdAt,
    updatedAt: serverTime(),
  };
}

test("Created time: a course created with the server's time is accepted", async () => {
  await seedAssignmentOnly();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("courses").doc("new_course");
  await assertSucceeds(ref.set(newCourse(serverTime())));
});

test("Created time: a course backdated to last month is refused", async () => {
  await seedAssignmentOnly();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  const ref = teacherDb.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("courses").doc("new_course");
  await assertFails(ref.set(newCourse(new Date(Date.now() - 30 * 24 * 3600 * 1000))));
});

function monthlyPayload(overrides = {}) {
  return {
    monthKey: "2026-12",
    responseCount: 1,
    paceSum: 4,
    claritySum: 5,
    methodSum: 3,
    deliverySum: 4,
    teacherUid: TEACHER_UID,
    studentUid: STUDENT_UID,
    supervisorUid: SUPERVISOR_UID,
    memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    createdAt: serverTime(),
    updatedAt: serverTime(),
    ...overrides,
  };
}

const monthlyRef = (db) =>
  db.collection("tutoring_assignments").doc(ASSIGNMENT_ID).collection("teaching_feedback_monthly").doc("2026-12");

async function seedMonthly() {
  await seedAssignmentOnly();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const past = new Date(Date.now() - 5000);
    await monthlyRef(ctx.firestore()).set({ ...monthlyPayload(), createdAt: past, updatedAt: past });
  });
}

test("Monthly feedback: the student's app creates the month with one response", async () => {
  await seedAssignmentOnly();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(monthlyRef(studentDb).set(monthlyPayload()));
});

test("Monthly feedback: the teacher cannot create the month", async () => {
  await seedAssignmentOnly();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(monthlyRef(teacherDb).set(monthlyPayload({ paceSum: 5, claritySum: 5, methodSum: 5, deliverySum: 5 })));
});

test("Monthly feedback: the student cannot start a month with made-up totals", async () => {
  await seedAssignmentOnly();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(monthlyRef(studentDb).set(monthlyPayload({ responseCount: 20, paceSum: 100 })));
});

test("Monthly feedback: the student's app adds one response, as the app does it", async () => {
  await seedMonthly();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    monthlyRef(studentDb).update({
      responseCount: increment(1),
      paceSum: increment(3),
      claritySum: increment(4),
      methodSum: increment(5),
      deliverySum: increment(1),
      updatedAt: serverTime(),
    })
  );
});

test("Monthly feedback: the student cannot add several responses at once", async () => {
  await seedMonthly();
  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertFails(
    monthlyRef(studentDb).update({
      responseCount: increment(5),
      paceSum: increment(25),
      claritySum: increment(25),
      methodSum: increment(25),
      deliverySum: increment(25),
      updatedAt: serverTime(),
    })
  );
});

test("Monthly feedback: the teacher cannot change the numbers", async () => {
  await seedMonthly();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertFails(
    monthlyRef(teacherDb).update({
      responseCount: increment(1),
      paceSum: increment(5),
      claritySum: increment(5),
      methodSum: increment(5),
      deliverySum: increment(5),
      updatedAt: serverTime(),
    })
  );
});

test("Monthly feedback: the teacher can still update the member list (member sync)", async () => {
  await seedMonthly();
  const teacherDb = testEnv.authenticatedContext(TEACHER_UID).firestore();
  await assertSucceeds(
    monthlyRef(teacherDb).update({
      studentUid: STUDENT_UID,
      supervisorUid: SUPERVISOR_UID,
      memberUids: [TEACHER_UID, STUDENT_UID, SUPERVISOR_UID],
    })
  );
});
