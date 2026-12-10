package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.model.Assessment
import com.example.data.model.CheckIn
import com.example.data.model.ComprehensionEntry
import com.example.data.model.Course
import com.example.data.model.Escalation
import com.example.data.model.Incident
import com.example.data.model.MaterialItem
import com.example.data.model.PlannedSession
import com.example.data.model.RescheduleRequest
import com.example.data.model.SessionNote
import com.example.data.model.SessionRecord
import com.example.data.model.StudyLog
import com.example.data.model.TeachingFeedback
import com.example.data.model.TeachingFeedbackMonthly
import com.example.data.model.Topic
import com.example.data.model.TutoringAssignment
import com.example.data.model.WeeklyPlan
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TutorRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        createConfiguredFirestore(context.applicationContext)
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> observeAssignmentCollection(
        assignmentId: String,
        collectionName: String,
        clazz: Class<T>
    ): Flow<List<T>> = flow {
        val uid = requireUserId()
        if (assignmentId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "tutoring_assignments/$assignmentId/$collectionName"
        emitAll(
            db.collection("tutoring_assignments")
                .document(assignmentId)
                .collection(collectionName)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeAssignmentsWithSyncState(): Flow<Pair<List<TutoringAssignment>, Boolean>> = flow {
        val uid = requireUserId()
        val path = "tutoring_assignments"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    val list = snapshot.toObjects(
                        TutoringAssignment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                    val hasPending = snapshot.metadata.hasPendingWrites()
                    list to hasPending
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCourses(assignmentId: String) = observeAssignmentCollection(assignmentId, "courses", Course::class.java)
    fun observeTopics(assignmentId: String) = observeAssignmentCollection(assignmentId, "topics", Topic::class.java)
    fun observeAssessments(assignmentId: String) = observeAssignmentCollection(assignmentId, "assessments", Assessment::class.java)
    fun observeWeeklyPlans(assignmentId: String) = observeAssignmentCollection(assignmentId, "weekly_plans", WeeklyPlan::class.java)
    fun observePlannedSessions(assignmentId: String) = observeAssignmentCollection(assignmentId, "planned_sessions", PlannedSession::class.java)
    fun observeSessionRecords(assignmentId: String) = observeAssignmentCollection(assignmentId, "session_records", SessionRecord::class.java)
    fun observeComprehensionEntries(assignmentId: String) = observeAssignmentCollection(assignmentId, "comprehension_entries", ComprehensionEntry::class.java)
    fun observeSessionNotes(assignmentId: String) = observeAssignmentCollection(assignmentId, "session_notes", SessionNote::class.java)
    fun observeIncidents(assignmentId: String) = observeAssignmentCollection(assignmentId, "incidents", Incident::class.java)
    fun observeCheckIns(assignmentId: String) = observeAssignmentCollection(assignmentId, "check_ins", CheckIn::class.java)
    fun observeEscalations(assignmentId: String) = observeAssignmentCollection(assignmentId, "escalations", Escalation::class.java)
    fun observeRescheduleRequests(assignmentId: String) = observeAssignmentCollection(assignmentId, "reschedule_requests", RescheduleRequest::class.java)
    fun observeMaterials(assignmentId: String) = observeAssignmentCollection(assignmentId, "materials", MaterialItem::class.java)
    fun observeTeachingFeedback(assignmentId: String) = observeAssignmentCollection(assignmentId, "teaching_feedback", TeachingFeedback::class.java)
    fun observeTeachingFeedbackMonthly(assignmentId: String) = observeAssignmentCollection(assignmentId, "teaching_feedback_monthly", TeachingFeedbackMonthly::class.java)
    fun observeStudyLogs(assignmentId: String) = observeAssignmentCollection(assignmentId, "study_logs", StudyLog::class.java)

    suspend fun createAssignment(
        title: String,
        mode: String,
        teacherName: String,
        studentName: String,
        linkSelfAsStudent: Boolean = false
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("tutoring_assignments").document()
        val path = docRef.path
        return try {
            require(title.trim().isNotEmpty()) { "Assignment title cannot be blank" }
            val studentUid = if (mode == "solo" || linkSelfAsStudent) uid else ""
            val studentCode = generateInviteCode("STU")
            val supervisorCode = generateInviteCode("SUP")
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val members = listOf(uid, studentUid).filter { it.isNotBlank() }.distinct()

            val payload = mapOf(
                "teacherUid" to uid,
                "studentUid" to studentUid,
                "supervisorUid" to "",
                "memberUids" to members,
                "title" to title.trim().take(120),
                "teacherName" to teacherName.trim().take(80),
                "studentName" to studentName.trim().take(80),
                "supervisorName" to "",
                "mode" to mode,
                "status" to "active",
                "startDate" to today,
                "studentInviteCode" to studentCode,
                "supervisorInviteCode" to supervisorCode,
                "lateThresholdCount" to 3,
                "lateThresholdWeeks" to 2,
                "noShowThresholdCount" to 2,
                "noShowThresholdWeeks" to 4,
                "agingWeeks" to 7,
                "reportStatus" to "not_started",
                "descriptiveReportText" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()

            // Create invite lookup tokens for non-solo modes.
            // Invites expire after 7 days; the database rules refuse invites without
            // an expiry or with one further ahead. Same in web/app.js.
            if (mode != "solo") {
                val expiresAt = Timestamp(Date(System.currentTimeMillis() + INVITE_VALID_DAYS * 24L * 60 * 60 * 1000))
                db.collection("assignment_invites").document(studentCode).set(
                    mapOf(
                        "assignmentId" to docRef.id,
                        "role" to "student",
                        "assignmentTitle" to title.trim().take(120),
                        "teacherName" to teacherName.trim().ifBlank { "Tutor" }.take(80),
                        "createdByUid" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "expiresAt" to expiresAt
                    )
                ).await()
                if (mode == "teacher_student") {
                    db.collection("assignment_invites").document(supervisorCode).set(
                        mapOf(
                            "assignmentId" to docRef.id,
                            "role" to "supervisor",
                            "assignmentTitle" to title.trim().take(120),
                            "teacherName" to teacherName.trim().ifBlank { "Tutor" }.take(80),
                            "createdByUid" to uid,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "expiresAt" to expiresAt
                        )
                    ).await()
                }
            }
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun redeemInviteCode(codeRaw: String, displayName: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val code = codeRaw.trim().uppercase(Locale.US)
        val invitePath = "assignment_invites/$code"
        return try {
            require(code.matches(Regex("^[A-Z0-9_\\-]+$"))) { "Invalid invite code format" }
            // The database rules refuse to say whether a wrong or expired code exists
            // (so codes cannot be probed), so both cases arrive as a refusal.
            val invalidCodeMessage = "This code is invalid or has expired. Ask the teacher for a new one."
            val inviteRef = db.collection("assignment_invites").document(code)
            val inviteSnap = try {
                inviteRef.get().await()
            } catch (e: FirebaseFirestoreException) {
                Log.e("TutorRepository", "Invite lookup refused", e)
                return Result.failure(IllegalArgumentException(invalidCodeMessage))
            }
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException(invalidCodeMessage))
            }
            val assignmentId = inviteSnap.getString("assignmentId") ?: ""
            val role = inviteSnap.getString("role") ?: "student"
            require(assignmentId.isNotBlank()) { "Invite is malformed" }

            // Claim the seat and use up the invite in one batch: the database rules
            // only accept a seat claim that deletes a valid invite in the same save.
            // Same in web/app.js.
            val assignRef = db.collection("tutoring_assignments").document(assignmentId)
            val updates = if (role == "supervisor") {
                mapOf(
                    "supervisorUid" to uid,
                    "supervisorName" to displayName.trim().take(80),
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "joinInviteCode" to code,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            } else {
                mapOf(
                    "studentUid" to uid,
                    "studentName" to displayName.trim().take(80),
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "joinInviteCode" to code,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            }
            val batch = db.batch()
            batch.update(assignRef, updates)
            batch.delete(inviteRef)
            try {
                batch.commit().await()
            } catch (e: FirebaseFirestoreException) {
                Log.e("TutorRepository", "Join refused", e)
                return Result.failure(
                    IllegalStateException("Could not join: the seat may already be taken, or the code was just used.")
                )
            }
            Result.success(assignmentId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, invitePath)
            Result.failure(e)
        }
    }

    /**
     * Teacher replaces the invite code for an empty seat ("student" or "supervisor"),
     * e.g. after the old one expired. Step 1 (one batch): create the new invite and
     * save the new code on the assignment. Step 2 (separate save): delete the old
     * invite so its code stops working. Step 2 is separate because the rules refuse
     * to delete an invite that is already gone, which must not block the new code.
     * Same in web/app.js (replaceInviteCode).
     */
    suspend fun replaceInviteCode(assignment: TutoringAssignment, seat: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val isSupervisor = seat == "supervisor"
        val field = if (isSupervisor) "supervisorInviteCode" else "studentInviteCode"
        val oldCode = if (isSupervisor) assignment.supervisorInviteCode else assignment.studentInviteCode
        val newCode = generateInviteCode(if (isSupervisor) "SUP" else "STU")
        val expiresAt = Timestamp(Date(System.currentTimeMillis() + INVITE_VALID_DAYS * 24L * 60 * 60 * 1000))
        return try {
            val batch = db.batch()
            batch.set(
                db.collection("assignment_invites").document(newCode),
                mapOf(
                    "assignmentId" to assignment.id,
                    "role" to if (isSupervisor) "supervisor" else "student",
                    "assignmentTitle" to assignment.title.ifBlank { "Tutoring" }.take(120),
                    "teacherName" to assignment.teacherName.ifBlank { "Tutor" }.take(80),
                    "createdByUid" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "expiresAt" to expiresAt
                )
            )
            batch.update(
                db.collection("tutoring_assignments").document(assignment.id),
                mapOf(field to newCode, "updatedAt" to FieldValue.serverTimestamp())
            )
            batch.commit().await()

            if (oldCode.isNotBlank()) {
                try {
                    db.collection("assignment_invites").document(oldCode).delete().await()
                } catch (e: FirebaseFirestoreException) {
                    Log.w("TutorRepository", "Old invite not deleted (it may already be gone): $oldCode", e)
                }
            }
            Result.success(newCode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("TutorRepository", "Could not create a new invite code", e)
            Result.failure(IllegalStateException("Could not create a new code. Please try again."))
        }
    }

    /**
     * Fix 8: feedback the student wrote before the supervisor joined names no
     * supervisor, so the supervisor cannot see it. Only the student can see his own
     * feedback, so the student's app adds the supervisor to it. The rules allow
     * changing only the supervisor fields, and only to the workspace's real supervisor.
     * Same in web/app.js (catchUpFeedbackForSupervisor).
     */
    suspend fun catchUpFeedbackForSupervisor(assignment: TutoringAssignment): Result<Int> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        if (assignment.studentUid != uid || assignment.supervisorUid.isBlank()) return Result.success(0)
        return try {
            val snap = db.collection("tutoring_assignments").document(assignment.id)
                .collection("teaching_feedback")
                .whereArrayContains("memberUids", uid)
                .get().await()
            val behind = snap.documents.filter { it.getString("supervisorUid") != assignment.supervisorUid }
            if (behind.isNotEmpty()) {
                val batch = db.batch()
                behind.forEach { doc ->
                    batch.update(
                        doc.reference,
                        mapOf(
                            "supervisorUid" to assignment.supervisorUid,
                            "memberUids" to listOf(uid, assignment.supervisorUid)
                        )
                    )
                }
                batch.commit().await()
            }
            Result.success(behind.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("TutorRepository", "Could not share earlier feedback with the supervisor", e)
            Result.failure(e)
        }
    }

    suspend fun syncMemberUidsAcrossAssignment(assignment: TutoringAssignment): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        if (assignment.teacherUid != uid) return Result.success(Unit)
        val path = "tutoring_assignments/${assignment.id}"
        return try {
            val allMembers = listOf(assignment.teacherUid, assignment.studentUid, assignment.supervisorUid)
                .filter { it.isNotBlank() }.distinct()
            val teacherStudentMembers = listOf(assignment.teacherUid, assignment.studentUid)
                .filter { it.isNotBlank() }.distinct()
            val teacherSupervisorMembers = listOf(assignment.teacherUid, assignment.supervisorUid)
                .filter { it.isNotBlank() }.distinct()

            val sharedCols = listOf(
                "courses", "topics", "assessments", "weekly_plans",
                "planned_sessions", "session_records", "comprehension_entries",
                "reschedule_requests", "materials", "teaching_feedback_monthly", "study_logs"
            )
            val baseRef = db.collection("tutoring_assignments").document(assignment.id)
            // Fix 18: collect the updates, then save them in batches of 400
            // (Firestore refuses more than 500 in one batch). Same on the web.
            val updates = mutableListOf<Pair<DocumentReference, Map<String, Any>>>()
            for (col in sharedCols) {
                val snap = baseRef.collection(col).whereArrayContains("memberUids", uid).get().await()
                for (doc in snap.documents) {
                    val existingMembers = (doc.get("memberUids") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    if (existingMembers.toSet() != allMembers.toSet()) {
                        updates.add(
                            doc.reference to mapOf(
                                "studentUid" to assignment.studentUid,
                                "supervisorUid" to assignment.supervisorUid,
                                "memberUids" to allMembers,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
            }
            for (col in listOf("session_notes", "incidents")) {
                val snap = baseRef.collection(col).whereArrayContains("memberUids", uid).get().await()
                for (doc in snap.documents) {
                    val existingMembers = (doc.get("memberUids") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    if (existingMembers.toSet() != teacherStudentMembers.toSet()) {
                        val payload = mutableMapOf<String, Any>(
                            "studentUid" to assignment.studentUid,
                            "memberUids" to teacherStudentMembers
                        )
                        if (col == "incidents") payload["updatedAt"] = FieldValue.serverTimestamp()
                        updates.add(doc.reference to payload)
                    }
                }
            }
            for (col in listOf("check_ins", "escalations")) {
                val snap = baseRef.collection(col).whereArrayContains("memberUids", uid).get().await()
                for (doc in snap.documents) {
                    val existingMembers = (doc.get("memberUids") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    if (existingMembers.toSet() != teacherSupervisorMembers.toSet()) {
                        val payload = mutableMapOf<String, Any>(
                            "supervisorUid" to assignment.supervisorUid,
                            "memberUids" to teacherSupervisorMembers
                        )
                        if (col == "escalations") payload["updatedAt"] = FieldValue.serverTimestamp()
                        updates.add(doc.reference to payload)
                    }
                }
            }
            for (part in updates.chunked(400)) {
                val batch = db.batch()
                for ((ref, data) in part) batch.update(ref, data)
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleSelfStudentLink(assignment: TutoringAssignment, enable: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "tutoring_assignments/${assignment.id}"
        return try {
            val newStudentUid = if (enable) uid else ""
            val members = listOf(assignment.teacherUid, newStudentUid, assignment.supervisorUid)
                .filter { it.isNotBlank() }.distinct()
            db.collection("tutoring_assignments").document(assignment.id).update(
                mapOf(
                    "studentUid" to newStudentUid,
                    "memberUids" to members,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateThresholdsAndReport(
        assignment: TutoringAssignment,
        lateCount: Int,
        lateWeeks: Int,
        noShowCount: Int,
        noShowWeeks: Int,
        agingWeeks: Int,
        reportStatus: String,
        reportText: String
    ): Result<Unit> {
        val path = "tutoring_assignments/${assignment.id}"
        return try {
            requireUserId()
            db.collection("tutoring_assignments").document(assignment.id).update(
                mapOf(
                    "lateThresholdCount" to lateCount.coerceIn(1, 20),
                    "lateThresholdWeeks" to lateWeeks.coerceIn(1, 16),
                    "noShowThresholdCount" to noShowCount.coerceIn(1, 20),
                    "noShowThresholdWeeks" to noShowWeeks.coerceIn(1, 16),
                    "agingWeeks" to agingWeeks.coerceIn(1, 16),
                    "reportStatus" to reportStatus,
                    "descriptiveReportText" to reportText.take(10000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun createCourse(
        assignment: TutoringAssignment,
        title: String,
        code: String,
        instructor: String,
        semester: String,
        schedule: String,
        targetGrade: Double
    ): Result<String> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id).collection("courses").document()
        return try {
            requireUserId()
            require(title.isNotBlank() && code.isNotBlank()) { "Title and course code are required" }
            val payload = mapOf(
                "title" to title.trim().take(120),
                "code" to code.trim().uppercase(Locale.US).take(32),
                "instructor" to instructor.trim().take(100),
                "semester" to semester.trim().ifBlank { "Fall 2026" }.take(60),
                "schedule" to schedule.trim().take(120),
                "targetGrade" to targetGrade.coerceIn(0.0, 100.0),
                "driveRootUrl" to "",
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid,
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createTopic(
        assignment: TutoringAssignment,
        courseId: String,
        title: String,
        chapterOrder: Int,
        examinable: Boolean
    ): Result<String> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id).collection("topics").document()
        return try {
            requireUserId()
            require(title.isNotBlank()) { "Topic title is required" }
            val payload = mapOf(
                "courseId" to courseId,
                "title" to title.trim().take(160),
                "chapterOrder" to chapterOrder.coerceIn(0, 500),
                "examinable" to examinable,
                "covered" to false,
                "latestUnderstanding" to "unrated",
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid,
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createAssessment(
        assignment: TutoringAssignment,
        courseId: String,
        title: String,
        type: String,
        date: String,
        weight: Double,
        maxScore: Double,
        coveredTopicIds: List<String>,
        score: Double?
    ): Result<String> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id).collection("assessments").document()
        return try {
            requireUserId()
            require(title.isNotBlank()) { "Assessment title is required" }
            val payload = mutableMapOf<String, Any>(
                "courseId" to courseId,
                "title" to title.trim().take(140),
                "type" to type,
                "date" to date,
                "weight" to weight.coerceIn(0.0, 100.0),
                "coveredTopicIds" to coveredTopicIds.take(50),
                "maxScore" to maxScore.coerceIn(1.0, 1000.0),
                "submittedWorkUrl" to "",
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid,
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (score != null) {
                payload["score"] = score.coerceIn(0.0, 1000.0)
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAssessmentScore(
        assignmentId: String,
        assessmentId: String,
        score: Double
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("assessments").document(assessmentId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "score" to score.coerceIn(0.0, 1000.0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // Fix 16: clear a grade. The score field is removed (the rules refuse an
    // empty value), so the assessment shows as pending again. Same on the web.
    suspend fun clearAssessmentScore(
        assignmentId: String,
        assessmentId: String
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("assessments").document(assessmentId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "score" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createOrPublishWeeklyPlan(
        assignment: TutoringAssignment,
        existingPlan: WeeklyPlan?,
        weekStart: String,
        title: String,
        publishNow: Boolean,
        changeSummary: String
    ): Result<String> {
        val plansCol = db.collection("tutoring_assignments").document(assignment.id).collection("weekly_plans")
        val docRef = if (existingPlan != null) plansCol.document(existingPlan.id) else plansCol.document()
        return try {
            requireUserId()
            val stamp = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date())
            if (existingPlan == null) {
                val history = listOf("v1 ($stamp): ${changeSummary.ifBlank { "Created weekly plan" }}")
                val payload = mutableMapOf<String, Any>(
                    "weekStart" to weekStart,
                    "title" to title.trim().ifBlank { "Week of $weekStart" }.take(120),
                    "publishState" to if (publishNow) "published" else "draft",
                    "version" to 1,
                    "versionHistory" to history,
                    "changeSummary" to changeSummary.take(300),
                    "teacherUid" to assignment.teacherUid,
                    "studentUid" to assignment.studentUid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to assignment.memberUids,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (publishNow) payload["publishedAt"] = FieldValue.serverTimestamp()
                docRef.set(payload).await()
            } else {
                val nextVer = existingPlan.version + 1
                val entry = "v$nextVer ($stamp): ${changeSummary.ifBlank { if (publishNow) "Published update" else "Saved draft" }}"
                val history = (listOf(entry) + existingPlan.versionHistory).take(20)
                val updates = mutableMapOf<String, Any>(
                    "title" to title.trim().take(120),
                    "publishState" to if (publishNow) "published" else existingPlan.publishState,
                    "version" to nextVer,
                    "versionHistory" to history,
                    "changeSummary" to changeSummary.take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (publishNow) updates["publishedAt"] = FieldValue.serverTimestamp()
                docRef.update(updates).await()
            }
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createPlannedSession(
        assignment: TutoringAssignment,
        planId: String,
        date: String,
        startTime: String,
        durationMinutes: Int,
        courseIds: List<String>,
        topicIds: List<String>,
        sessionType: String,
        notes: String
    ): Result<String> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("planned_sessions").document()
        return try {
            requireUserId()
            val payload = mapOf(
                "planId" to planId,
                "date" to date,
                "startTime" to startTime,
                "durationMinutes" to durationMinutes.coerceIn(15, 300),
                "courseIds" to courseIds.take(10),
                "topicIds" to topicIds.take(30),
                "sessionType" to sessionType,
                "status" to "planned",
                "alarmEnabled" to true,
                "alarmLeadMinutes" to 15,
                "notes" to notes.trim().take(500),
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid,
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun toggleSessionAlarm(
        assignmentId: String,
        sessionId: String,
        enabled: Boolean,
        leadMinutes: Int
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("planned_sessions").document(sessionId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "alarmEnabled" to enabled,
                    "alarmLeadMinutes" to leadMinutes.coerceIn(0, 180),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // Device timestamp recorded at Start tap, so the time is right even if the
    // save is sent later. Note (fix 14): like every save here, this waits for the
    // server to confirm, so without signal the caller waits until it is back.
    suspend fun startSession(
        assignment: TutoringAssignment,
        plannedSession: PlannedSession?,
        punctualityFlag: String,
        lateMinutes: Int
    ): Result<String> {
        val baseRef = db.collection("tutoring_assignments").document(assignment.id)
        val recordRef = baseRef.collection("session_records").document()
        return try {
            requireUserId()
            val nowMs = System.currentTimeMillis()
            val today = plannedSession?.date ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
            val payload = mapOf(
                "plannedSessionId" to (plannedSession?.id ?: ""),
                "date" to today,
                "actualStartTimeMs" to nowMs,
                "actualEndTimeMs" to 0L,
                "punctualityFlag" to punctualityFlag,
                "lateMinutes" to lateMinutes.coerceIn(0, 300),
                "courseIds" to (plannedSession?.courseIds ?: emptyList()),
                "topicIds" to (plannedSession?.topicIds ?: emptyList()),
                "methodUsed" to "new_material",
                "detailState" to "in_progress",
                "studentFeedbackSubmitted" to false,
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid,
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            recordRef.set(payload).await()
            if (plannedSession != null) {
                baseRef.collection("planned_sessions").document(plannedSession.id).update(
                    mapOf(
                        "status" to "in_progress",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(recordRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, recordRef.path)
            Result.failure(e)
        }
    }

    // Step 1 of Stop: immediately record device stop time -> sets state to waiting_details for student visibility
    suspend fun markSessionStoppedWaitingDetails(
        assignmentId: String,
        recordId: String,
        plannedSessionId: String
    ): Result<Unit> {
        val baseRef = db.collection("tutoring_assignments").document(assignmentId)
        val recordRef = baseRef.collection("session_records").document(recordId)
        return try {
            requireUserId()
            val nowMs = System.currentTimeMillis()
            recordRef.update(
                mapOf(
                    "actualEndTimeMs" to nowMs,
                    "detailState" to "waiting_details",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            if (plannedSessionId.isNotBlank()) {
                baseRef.collection("planned_sessions").document(plannedSessionId).update(
                    mapOf("status" to "waiting_details", "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, recordRef.path)
            Result.failure(e)
        }
    }

    // Step 2 of Stop: Teacher fills <30s post-session screen (courses, topics, method, optional behavior note, optional incident if 15+ min late)
    suspend fun completeSessionDetails(
        assignment: TutoringAssignment,
        record: SessionRecord,
        courseIds: List<String>,
        topicIds: List<String>,
        methodUsed: String,
        noteCategory: String?,
        noteComment: String,
        createLateIncident: Boolean
    ): Result<Unit> {
        val baseRef = db.collection("tutoring_assignments").document(assignment.id)
        val recordRef = baseRef.collection("session_records").document(record.id)
        return try {
            requireUserId()
            val endMs = if (record.actualEndTimeMs > 0L) record.actualEndTimeMs else System.currentTimeMillis()
            recordRef.update(
                mapOf(
                    "actualEndTimeMs" to endMs,
                    "courseIds" to courseIds.take(10),
                    "topicIds" to topicIds.take(30),
                    "methodUsed" to methodUsed,
                    "detailState" to "completed",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (record.plannedSessionId.isNotBlank()) {
                baseRef.collection("planned_sessions").document(record.plannedSessionId).update(
                    mapOf("status" to "completed", "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }

            // Mark covered topics
            for (tid in topicIds) {
                baseRef.collection("topics").document(tid).update(
                    mapOf("covered" to true, "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }

            // Optional behavior note (Teacher + Student ONLY — NEVER Supervisor!)
            if (!noteCategory.isNullOrBlank()) {
                val catEnum = com.example.data.model.NoteCategory.fromKey(noteCategory)
                val tsMembers = listOf(assignment.teacherUid, assignment.studentUid)
                    .filter { it.isNotBlank() }.distinct()
                baseRef.collection("session_notes").document().set(
                    mapOf(
                        "sessionRecordId" to record.id,
                        "noteType" to catEnum.noteType,
                        "category" to catEnum.key,
                        "comment" to noteComment.trim().take(280),
                        "teacherUid" to assignment.teacherUid,
                        "studentUid" to assignment.studentUid,
                        "memberUids" to tsMembers,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Incident ONLY if lateness >= 15 min or teacher explicitly logged incident (tolerances rule!)
            if (createLateIncident) {
                val tsMembers = listOf(assignment.teacherUid, assignment.studentUid)
                    .filter { it.isNotBlank() }.distinct()
                baseRef.collection("incidents").document().set(
                    mapOf(
                        "sessionRecordId" to record.id,
                        "category" to "late_15_plus",
                        "studentReason" to "pending",
                        "voided" to false,
                        "occurredAtMs" to record.actualStartTimeMs,
                        "teacherUid" to assignment.teacherUid,
                        "studentUid" to assignment.studentUid,
                        "memberUids" to tsMembers,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, recordRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateSessionRecordTimestamps(
        assignmentId: String,
        recordId: String,
        startMs: Long,
        endMs: Long
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("session_records").document(recordId)
        return try {
            requireUserId()
            require(startMs > 0L && endMs >= startMs) { "End time must be after start time" }
            docRef.update(
                mapOf(
                    "actualStartTimeMs" to startMs,
                    "actualEndTimeMs" to endMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // Student submits dual post-session feedback (Comprehension signals -> Teacher; Teaching Evaluation -> Supervisor + Monthly aggregate)
    suspend fun submitStudentPostSessionFeedback(
        assignment: TutoringAssignment,
        record: SessionRecord,
        topicRatings: List<Triple<Topic, String, String>>, // (topic, understanding, flaggedIssue)
        paceRating: Int,
        clarityRating: Int,
        methodRating: Int,
        deliveryRating: Int,
        teachingComment: String,
        incidentToUpdate: Incident?,
        incidentReason: String?
    ): Result<Unit> {
        val baseRef = db.collection("tutoring_assignments").document(assignment.id)
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            // 1. Comprehension signals (Teacher + Student + Supervisor)
            for ((topic, understanding, issue) in topicRatings) {
                baseRef.collection("comprehension_entries").document().set(
                    mapOf(
                        "sessionRecordId" to record.id,
                        "courseId" to topic.courseId,
                        "topicId" to topic.id,
                        "topicTitle" to topic.title,
                        "understanding" to understanding,
                        "flaggedIssue" to issue,
                        "teacherUid" to assignment.teacherUid,
                        "studentUid" to uid,
                        "supervisorUid" to assignment.supervisorUid,
                        "memberUids" to assignment.memberUids,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()

                baseRef.collection("topics").document(topic.id).update(
                    mapOf(
                        "latestUnderstanding" to understanding,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // 2. Confidential teaching evaluation (Student + Supervisor ONLY, NEVER Teacher!)
            val monthKey = record.date.take(7).ifBlank {
                SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
            }
            val fbMembers = listOf(uid, assignment.supervisorUid).filter { it.isNotBlank() }.distinct()
            baseRef.collection("teaching_feedback").document().set(
                mapOf(
                    "sessionRecordId" to record.id,
                    "monthKey" to monthKey,
                    "paceRating" to paceRating.coerceIn(1, 5),
                    "clarityRating" to clarityRating.coerceIn(1, 5),
                    "methodRating" to methodRating.coerceIn(1, 5),
                    "deliveryRating" to deliveryRating.coerceIn(1, 5),
                    "comment" to teachingComment.trim().take(500),
                    "teacherUid" to assignment.teacherUid,
                    "studentUid" to uid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to fbMembers,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // 3. Monthly aggregated summary (no per-session attribution!)
            val monthlyRef = baseRef.collection("teaching_feedback_monthly").document(monthKey)
            val existingMonthly = monthlyRef.get().await()
            if (existingMonthly.exists()) {
                monthlyRef.update(
                    mapOf(
                        "responseCount" to FieldValue.increment(1),
                        "paceSum" to FieldValue.increment(paceRating.toLong()),
                        "claritySum" to FieldValue.increment(clarityRating.toLong()),
                        "methodSum" to FieldValue.increment(methodRating.toLong()),
                        "deliverySum" to FieldValue.increment(deliveryRating.toLong()),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                monthlyRef.set(
                    mapOf(
                        "monthKey" to monthKey,
                        "responseCount" to 1,
                        "paceSum" to paceRating.coerceIn(1, 5),
                        "claritySum" to clarityRating.coerceIn(1, 5),
                        "methodSum" to methodRating.coerceIn(1, 5),
                        "deliverySum" to deliveryRating.coerceIn(1, 5),
                        "teacherUid" to assignment.teacherUid,
                        "studentUid" to uid,
                        "supervisorUid" to assignment.supervisorUid,
                        "memberUids" to assignment.memberUids,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // 4. Student-stated incident reason (if an incident exists for this session)
            if (incidentToUpdate != null && !incidentReason.isNullOrBlank()) {
                baseRef.collection("incidents").document(incidentToUpdate.id).update(
                    mapOf(
                        "studentReason" to incidentReason,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // 5. Mark feedback submitted on session record
            baseRef.collection("session_records").document(record.id).update(
                mapOf(
                    "studentFeedbackSubmitted" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, baseRef.path)
            Result.failure(e)
        }
    }

    suspend fun createRescheduleRequest(
        assignment: TutoringAssignment,
        plannedSession: PlannedSession,
        requesterRole: String,
        proposedDate: String,
        proposedTime: String,
        reason: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("reschedule_requests").document()
        return try {
            require(reason.isNotBlank()) { "Reason is required" }
            val payload = mapOf(
                "plannedSessionId" to plannedSession.id,
                "requesterRole" to requesterRole,
                "requesterUid" to uid,
                "originalSlot" to "${plannedSession.date} ${plannedSession.startTime} (${plannedSession.durationMinutes}m)",
                "proposedDate" to proposedDate,
                "proposedTime" to proposedTime,
                "reason" to reason.trim().take(300),
                "state" to "requested",
                "counterDate" to "",
                "counterTime" to "",
                "responseNote" to "",
                "teacherUid" to assignment.teacherUid,
                "studentUid" to assignment.studentUid.ifBlank { uid },
                "supervisorUid" to assignment.supervisorUid,
                "memberUids" to assignment.memberUids,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun respondToRescheduleRequest(
        assignmentId: String,
        request: RescheduleRequest,
        newState: String,
        counterDate: String = "",
        counterTime: String = "",
        responseNote: String = ""
    ): Result<Unit> {
        val baseRef = db.collection("tutoring_assignments").document(assignmentId)
        val reqRef = baseRef.collection("reschedule_requests").document(request.id)
        return try {
            val uid = requireUserId()
            // Fix 9: record who answered, so the other person answers next (the
            // database rules require it). Only a counter-proposal sets new counter
            // fields; approving a counter-proposal keeps the date that was agreed.
            // Same in web/app.js.
            val answer = mutableMapOf<String, Any>(
                "state" to newState,
                "responseNote" to responseNote.trim().take(300),
                "lastActorUid" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (newState == "counter_proposed") {
                answer["counterDate"] = counterDate.take(20)
                answer["counterTime"] = counterTime.take(10)
            }
            // Fix 12: approving marks the request approved AND moves the session to
            // the agreed slot in one batch, so the two can never disagree. The rules
            // let the student move a session only in this same save. Same in web/app.js.
            val batch = db.batch()
            batch.update(reqRef, answer)
            if (newState == "approved") {
                val targetDate = request.counterDate.ifBlank { request.proposedDate }
                val targetTime = request.counterTime.ifBlank { request.proposedTime }
                batch.update(
                    baseRef.collection("planned_sessions").document(request.plannedSessionId),
                    mapOf(
                        "date" to targetDate,
                        "startTime" to targetTime,
                        "rescheduleRequestId" to request.id,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, reqRef.path)
            Result.failure(e)
        }
    }

    suspend fun logIncidentManually(
        assignment: TutoringAssignment,
        sessionRecordId: String,
        category: String
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("incidents").document()
        return try {
            requireUserId()
            val tsMembers = listOf(assignment.teacherUid, assignment.studentUid)
                .filter { it.isNotBlank() }.distinct()
            docRef.set(
                mapOf(
                    "sessionRecordId" to sessionRecordId,
                    "category" to category,
                    "studentReason" to "pending",
                    "voided" to false,
                    "occurredAtMs" to System.currentTimeMillis(),
                    "teacherUid" to assignment.teacherUid,
                    "studentUid" to assignment.studentUid,
                    "memberUids" to tsMembers,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun voidIncident(assignmentId: String, incidentId: String, voided: Boolean): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("incidents").document(incidentId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "voided" to voided,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun logCheckIn(
        assignment: TutoringAssignment,
        note: String,
        relatedIncidentIds: List<String>
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("check_ins").document()
        return try {
            requireUserId()
            require(note.isNotBlank()) { "Check-in note cannot be blank" }
            val supMembers = listOf(assignment.teacherUid, assignment.supervisorUid)
                .filter { it.isNotBlank() }.distinct()
            docRef.set(
                mapOf(
                    "note" to note.trim().take(400),
                    "relatedIncidentIds" to relatedIncidentIds.take(20),
                    "occurredAtMs" to System.currentTimeMillis(),
                    "teacherUid" to assignment.teacherUid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to supMembers,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createEscalation(
        assignment: TutoringAssignment,
        title: String,
        summary: String,
        evidenceItems: List<String>,
        checkInSummary: String
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("escalations").document()
        return try {
            requireUserId()
            require(title.isNotBlank() && summary.isNotBlank()) { "Title and summary are required" }
            val supMembers = listOf(assignment.teacherUid, assignment.supervisorUid)
                .filter { it.isNotBlank() }.distinct()
            docRef.set(
                mapOf(
                    "title" to title.trim().take(160),
                    "summary" to summary.trim().take(2000),
                    "evidenceItems" to evidenceItems.take(50),
                    "checkInSummary" to checkInSummary.trim().take(400),
                    "status" to "open",
                    "supervisorResponse" to "",
                    "teacherUid" to assignment.teacherUid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to supMembers,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateEscalationStatus(
        assignmentId: String,
        escalationId: String,
        status: String,
        supervisorResponse: String
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignmentId)
            .collection("escalations").document(escalationId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "status" to status,
                    "supervisorResponse" to supervisorResponse.trim().take(1000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addMaterial(
        assignment: TutoringAssignment,
        title: String,
        driveUrl: String,
        folderType: String,
        courseId: String,
        planId: String = ""
    ): Result<Unit> {
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("materials").document()
        return try {
            requireUserId()
            require(title.isNotBlank() && driveUrl.isNotBlank()) { "Title and Drive URL are required" }
            docRef.set(
                mapOf(
                    "title" to title.trim().take(160),
                    "driveUrl" to driveUrl.trim().take(600),
                    "folderType" to folderType,
                    "courseId" to courseId,
                    "topicId" to "",
                    "planId" to planId,
                    "plannedSessionId" to "",
                    "teacherUid" to assignment.teacherUid,
                    "studentUid" to assignment.studentUid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to assignment.memberUids,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun logSoloStudy(
        assignment: TutoringAssignment,
        course: Course,
        minutes: Int
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("tutoring_assignments").document(assignment.id)
            .collection("study_logs").document()
        return try {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            docRef.set(
                mapOf(
                    "date" to today,
                    "courseId" to course.id,
                    "courseTitle" to course.title.take(120),
                    "minutes" to minutes.coerceIn(5, 720),
                    "userId" to uid,
                    "teacherUid" to assignment.teacherUid,
                    "studentUid" to assignment.studentUid,
                    "supervisorUid" to assignment.supervisorUid,
                    "memberUids" to assignment.memberUids,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    companion object {
        private const val INVITE_VALID_DAYS = 7L
        private val secureRandom = SecureRandom()

        // Invite codes act as the password for joining an assignment, so they use
        // the secure random source (not kotlin.random.Random) and 10 characters
        // (32^10, about a million billion possibilities). Same rules in web/app.js.
        // In the companion object (not private) so TutorRepositoryTest can check it.
        internal fun generateInviteCode(prefix: String): String {
            val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val suffix = (1..10).map { chars[secureRandom.nextInt(chars.length)] }.joinToString("")
            return "$prefix$suffix"
        }

        fun createConfiguredFirestore(context: Context): FirebaseFirestore {
            val databaseId = context.getString(R.string.firestore_database_id)
            val instance = FirebaseFirestore.getInstance(databaseId)
            try {
                instance.firestoreSettings = firestoreSettings {
                    setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                }
            } catch (_: IllegalStateException) {
                // Settings already applied on existing instance
            }
            return instance
        }
    }
}
