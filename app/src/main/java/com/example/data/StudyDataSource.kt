package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.DifficultyLevel
import com.example.model.PlanSource
import com.example.model.StudyDayPlan
import com.example.model.StudyPlan
import com.example.model.StudyPreferences
import com.example.model.StudySessionItem
import com.example.model.Subject
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

interface StudyDataSource {
    val isCloudBacked: Boolean
    fun observeSubjects(userId: String): Flow<List<Subject>>
    fun observePreferences(userId: String): Flow<StudyPreferences>
    fun observeStudyPlans(userId: String): Flow<List<StudyPlan>>
    suspend fun addSubject(name: String, examDate: String, difficulty: DifficultyLevel, notes: String): Result<Unit>
    suspend fun updateSubject(subjectId: String, name: String, examDate: String, difficulty: DifficultyLevel, notes: String): Result<Unit>
    suspend fun deleteSubject(subjectId: String): Result<Unit>
    suspend fun savePreferences(dailyStudyHours: Double, preferredSessionMinutes: Int): Result<Unit>
    suspend fun saveStudyPlan(plan: StudyPlan): Result<String>
    suspend fun updatePlanDays(planId: String, days: List<StudyDayPlan>): Result<Unit>
    suspend fun deleteStudyPlan(planId: String): Result<Unit>
}

class FirestoreStudyRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : StudyDataSource {

    override val isCloudBacked: Boolean = true

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    override fun observeSubjects(userId: String): Flow<List<Subject>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/subjects"
        emitAll(
            db.collection("users").document(uid).collection("subjects")
                .orderBy("examDate", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Subject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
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

    override fun observePreferences(userId: String): Flow<StudyPreferences> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/settings/preferences"
        emitAll(
            db.collection("users").document(uid).collection("settings").document("preferences")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        StudyPreferences::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ) ?: StudyPreferences(userId = uid)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    override fun observeStudyPlans(userId: String): Flow<List<StudyPlan>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/studyPlans"
        emitAll(
            db.collection("users").document(uid).collection("studyPlans")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StudyPlan::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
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

    override suspend fun addSubject(
        name: String,
        examDate: String,
        difficulty: DifficultyLevel,
        notes: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/subjects"
        return try {
            val uid = requireUserId()
            val trimmedName = name.trim()
            require(trimmedName.length in 1..80) { "Subject name must be between 1 and 80 characters." }
            require(DATE_REGEX.matches(examDate)) { "Exam date must be in YYYY-MM-DD format." }
            val trimmedNotes = notes.trim()
            require(trimmedNotes.length <= 300) { "Notes must be 300 characters or less." }

            val docRef = db.collection("users").document(uid).collection("subjects").document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "name" to trimmedName,
                "examDate" to examDate,
                "difficulty" to difficulty.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (trimmedNotes.isNotEmpty()) {
                payload["notes"] = trimmedNotes
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateSubject(
        subjectId: String,
        name: String,
        examDate: String,
        difficulty: DifficultyLevel,
        notes: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/subjects/$subjectId"
        return try {
            val uid = requireUserId()
            require(subjectId.isNotBlank()) { "Subject ID is required." }
            val trimmedName = name.trim()
            require(trimmedName.length in 1..80) { "Subject name must be between 1 and 80 characters." }
            require(DATE_REGEX.matches(examDate)) { "Exam date must be in YYYY-MM-DD format." }
            val trimmedNotes = notes.trim()
            require(trimmedNotes.length <= 300) { "Notes must be 300 characters or less." }

            val docRef = db.collection("users").document(uid).collection("subjects").document(subjectId)
            docPath = docRef.path
            val updates = mapOf<String, Any>(
                "name" to trimmedName,
                "examDate" to examDate,
                "difficulty" to difficulty.name,
                "notes" to trimmedNotes,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteSubject(subjectId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/subjects/$subjectId"
        return try {
            val uid = requireUserId()
            require(subjectId.isNotBlank()) { "Subject ID is required." }
            val docRef = db.collection("users").document(uid).collection("subjects").document(subjectId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun savePreferences(
        dailyStudyHours: Double,
        preferredSessionMinutes: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/settings/preferences"
        return try {
            val uid = requireUserId()
            val boundedHours = dailyStudyHours.coerceIn(0.5, 16.0)
            val boundedMinutes = preferredSessionMinutes.coerceIn(15, 180)
            val docRef = db.collection("users").document(uid).collection("settings").document("preferences")
            docPath = docRef.path
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "dailyStudyHours" to boundedHours,
                        "preferredSessionMinutes" to boundedMinutes,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "dailyStudyHours" to boundedHours,
                        "preferredSessionMinutes" to boundedMinutes,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun saveStudyPlan(plan: StudyPlan): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/studyPlans"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("studyPlans").document()
            docPath = docRef.path

            val boundedTitle = plan.title.trim().take(120).ifBlank { "Study Plan" }
            val boundedSummary = plan.summary.trim().take(600).ifBlank { "Personalized study schedule." }
            val boundedDays = plan.days.take(30)
            require(boundedDays.isNotEmpty()) { "Study plan must contain at least one day." }
            val totalSessions = boundedDays.sumOf { it.sessions.size }.coerceIn(1, 150)

            val payload = mapOf(
                "userId" to uid,
                "title" to boundedTitle,
                "summary" to boundedSummary,
                "dailyStudyHours" to plan.dailyStudyHours.coerceIn(0.5, 16.0),
                "totalSessions" to totalSessions,
                "generatedBy" to PlanSource.fromRaw(plan.generatedBy).name,
                "days" to serializeDays(boundedDays),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updatePlanDays(planId: String, days: List<StudyDayPlan>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/studyPlans/$planId"
        return try {
            val uid = requireUserId()
            require(planId.isNotBlank()) { "Plan ID is required." }
            require(days.isNotEmpty()) { "Plan must contain at least one day." }
            val docRef = db.collection("users").document(uid).collection("studyPlans").document(planId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "days" to serializeDays(days.take(30)),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteStudyPlan(planId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/studyPlans/$planId"
        return try {
            val uid = requireUserId()
            require(planId.isNotBlank()) { "Plan ID is required." }
            val docRef = db.collection("users").document(uid).collection("studyPlans").document(planId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun serializeDays(days: List<StudyDayPlan>): List<Map<String, Any>> {
        return days.map { day ->
            mapOf(
                "dayLabel" to day.dayLabel.take(60),
                "focusTip" to day.focusTip.take(240),
                "sessions" to day.sessions.take(20).map { session ->
                    mapOf(
                        "subjectName" to session.subjectName.take(80),
                        "timeSlot" to session.timeSlot.take(40),
                        "durationMinutes" to session.durationMinutes.coerceIn(10L, 240L),
                        "difficulty" to session.difficultyEnum.name,
                        "activity" to session.activity.take(200),
                        "completed" to session.completed
                    )
                }
            )
        }
    }

    private companion object {
        val DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}

/**
 * Purely in-memory session repository used only when the user enters Offline Demo Mode
 * before signing in with Google (executes zero Firestore calls).
 */
class DemoSessionRepository : StudyDataSource {

    override val isCloudBacked: Boolean = false

    private val formatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val today = LocalDate.now()

    private val subjectsFlow = MutableStateFlow(
        listOf(
            Subject(
                id = "demo_calc",
                userId = DEMO_UID,
                name = "Calculus II",
                examDate = today.plusDays(4).format(formatter),
                difficulty = DifficultyLevel.HARD.name,
                notes = "Integration techniques, Taylor series & convergence tests",
                createdAt = Timestamp.now(),
                updatedAt = Timestamp.now()
            ),
            Subject(
                id = "demo_cs",
                userId = DEMO_UID,
                name = "Data Structures & Algorithms",
                examDate = today.plusDays(7).format(formatter),
                difficulty = DifficultyLevel.MEDIUM.name,
                notes = "Trees, graphs, Dijkstra, and dynamic programming",
                createdAt = Timestamp.now(),
                updatedAt = Timestamp.now()
            ),
            Subject(
                id = "demo_psych",
                userId = DEMO_UID,
                name = "Cognitive Psychology",
                examDate = today.plusDays(11).format(formatter),
                difficulty = DifficultyLevel.EASY.name,
                notes = "Memory models, attention, and perception experiments",
                createdAt = Timestamp.now(),
                updatedAt = Timestamp.now()
            )
        )
    )

    private val preferencesFlow = MutableStateFlow(
        StudyPreferences(
            userId = DEMO_UID,
            dailyStudyHours = 4.0,
            preferredSessionMinutes = 50L,
            createdAt = Timestamp.now(),
            updatedAt = Timestamp.now()
        )
    )

    private val plansFlow = MutableStateFlow(
        listOf(
            StudyPlan(
                id = "demo_saved_1",
                userId = DEMO_UID,
                title = "Sample Midterm Prep Plan",
                summary = "Preloaded Demo Mode sample schedule balancing Calculus II and Data Structures.",
                dailyStudyHours = 4.0,
                totalSessions = 2L,
                generatedBy = PlanSource.DEMO_MODE.name,
                days = listOf(
                    StudyDayPlan(
                        dayLabel = "Sample Day 1",
                        focusTip = "Tackle hard derivation practice before moving to lighter flashcards.",
                        sessions = listOf(
                            StudySessionItem(
                                subjectName = "Calculus II",
                                timeSlot = "09:00 AM - 09:50 AM",
                                durationMinutes = 50L,
                                difficulty = DifficultyLevel.HARD.name,
                                activity = "Solve 8 timed integration by parts & series problems",
                                completed = true
                            ),
                            StudySessionItem(
                                subjectName = "Data Structures & Algorithms",
                                timeSlot = "10:05 AM - 10:55 AM",
                                durationMinutes = 50L,
                                difficulty = DifficultyLevel.MEDIUM.name,
                                activity = "Trace BFS/DFS and Dijkstra shortest-path examples on paper",
                                completed = false
                            )
                        )
                    )
                ),
                createdAt = Timestamp.now(),
                updatedAt = Timestamp.now()
            )
        )
    )

    override fun observeSubjects(userId: String): Flow<List<Subject>> = subjectsFlow

    override fun observePreferences(userId: String): Flow<StudyPreferences> = preferencesFlow

    override fun observeStudyPlans(userId: String): Flow<List<StudyPlan>> = plansFlow

    override suspend fun addSubject(
        name: String,
        examDate: String,
        difficulty: DifficultyLevel,
        notes: String
    ): Result<Unit> {
        val newSubject = Subject(
            id = "demo_${UUID.randomUUID().toString().take(8)}",
            userId = DEMO_UID,
            name = name.trim(),
            examDate = examDate,
            difficulty = difficulty.name,
            notes = notes.trim(),
            createdAt = Timestamp.now(),
            updatedAt = Timestamp.now()
        )
        subjectsFlow.update { current -> (current + newSubject).sortedBy { it.examDate } }
        return Result.success(Unit)
    }

    override suspend fun updateSubject(
        subjectId: String,
        name: String,
        examDate: String,
        difficulty: DifficultyLevel,
        notes: String
    ): Result<Unit> {
        subjectsFlow.update { current ->
            current.map { subj ->
                if (subj.id == subjectId) {
                    subj.copy(
                        name = name.trim(),
                        examDate = examDate,
                        difficulty = difficulty.name,
                        notes = notes.trim(),
                        updatedAt = Timestamp.now()
                    )
                } else subj
            }.sortedBy { it.examDate }
        }
        return Result.success(Unit)
    }

    override suspend fun deleteSubject(subjectId: String): Result<Unit> {
        subjectsFlow.update { current -> current.filterNot { it.id == subjectId } }
        return Result.success(Unit)
    }

    override suspend fun savePreferences(
        dailyStudyHours: Double,
        preferredSessionMinutes: Int
    ): Result<Unit> {
        preferencesFlow.update {
            it.copy(
                dailyStudyHours = dailyStudyHours.coerceIn(0.5, 16.0),
                preferredSessionMinutes = preferredSessionMinutes.coerceIn(15, 180).toLong(),
                updatedAt = Timestamp.now()
            )
        }
        return Result.success(Unit)
    }

    override suspend fun saveStudyPlan(plan: StudyPlan): Result<String> {
        val id = "demo_plan_${UUID.randomUUID().toString().take(8)}"
        val saved = plan.copy(
            id = id,
            userId = DEMO_UID,
            createdAt = Timestamp.now(),
            updatedAt = Timestamp.now()
        )
        plansFlow.update { current -> listOf(saved) + current }
        return Result.success(id)
    }

    override suspend fun updatePlanDays(planId: String, days: List<StudyDayPlan>): Result<Unit> {
        plansFlow.update { current ->
            current.map { plan ->
                if (plan.id == planId) {
                    plan.copy(days = days, updatedAt = Timestamp.now())
                } else plan
            }
        }
        return Result.success(Unit)
    }

    override suspend fun deleteStudyPlan(planId: String): Result<Unit> {
        plansFlow.update { current -> current.filterNot { it.id == planId } }
        return Result.success(Unit)
    }

    companion object {
        const val DEMO_UID = "offline_demo_student"
    }
}
