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
      .set(baseAssignmentPayload(past))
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

test("Invite join flow: student can look up invite by exact code and claim empty studentUid", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .set({
        ...baseAssignmentPayload(past),
        studentUid: "",
        studentName: "",
        memberUids: [TEACHER_UID],
      });
    await db.collection("assignment_invites").doc("STU12345").set({
      assignmentId: ASSIGNMENT_ID,
      role: "student",
      assignmentTitle: "Physics & Calculus",
      teacherName: "Dr. Tariq",
      createdByUid: TEACHER_UID,
      createdAt: past,
    });
  });

  const studentDb = testEnv.authenticatedContext(STUDENT_UID).firestore();
  await assertSucceeds(
    studentDb.collection("assignment_invites").doc("STU12345").get()
  );
  await assertFails(studentDb.collection("assignment_invites").get());

  await assertSucceeds(
    studentDb
      .collection("tutoring_assignments")
      .doc(ASSIGNMENT_ID)
      .update({
        studentUid: STUDENT_UID,
        studentName: "Zaid",
        memberUids: [TEACHER_UID, STUDENT_UID],
        updatedAt: new Date(Date.now() - 1000),
      })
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
      .set(baseAssignmentPayload(past))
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
      createdAt: past,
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
      createdAt: past,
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
      createdAt: past,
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
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    tRef.collection("reschedule_requests").doc("req_1").update({
      state: "approved",
      responseNote: "Confirmed for Sunday 6pm",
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
      createdAt: past,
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
