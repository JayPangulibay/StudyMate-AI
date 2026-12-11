package com.example.ai

import android.util.Log
import com.example.model.DifficultyLevel
import com.example.model.PlanSource
import com.example.model.StudyDayPlan
import com.example.model.StudyPlan
import com.example.model.StudySessionItem
import com.example.model.Subject
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

interface StudyPlanGenerator {
    suspend fun generateStudyPlan(
        subjects: List<Subject>,
        dailyHours: Double,
        sessionMinutes: Int,
        today: LocalDate = LocalDate.now(),
        onStatusUpdate: (String) -> Unit = {}
    ): StudyPlan
}

class GeminiStudyPlanGenerator : StudyPlanGenerator {

    private val sessionSchema = Schema.obj(
        properties = mapOf(
            "subjectName" to Schema.string(description = "Name of the subject being studied"),
            "timeSlot" to Schema.string(description = "Realistic study time slot, e.g., 09:00 AM - 09:50 AM"),
            "durationMinutes" to Schema.integer(description = "Duration of the session in minutes"),
            "difficulty" to Schema.enumeration(
                values = listOf("EASY", "MEDIUM", "HARD"),
                description = "Difficulty level matching the subject"
            ),
            "activity" to Schema.string(description = "Specific, actionable recommended study activity")
        )
    )

    private val daySchema = Schema.obj(
        properties = mapOf(
            "dayLabel" to Schema.string(description = "Concise day label, e.g., Day 1 • Dec 12"),
            "focusTip" to Schema.string(description = "One-sentence strategic study tip for this day"),
            "sessions" to Schema.array(
                items = sessionSchema,
                description = "Chronological study sessions fitting within daily available hours"
            )
        )
    )

    private val studyPlanSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Concise descriptive title for this study plan (max 80 chars)"),
            "summary" to Schema.string(description = "2-3 sentence strategy explaining how exam urgency, difficulty, and hours were balanced"),
            "days" to Schema.array(
                items = daySchema,
                description = "3 to 5 days of personalized study schedules"
            )
        )
    )

    private val systemPrompt = content {
        text(
            """
            You are StudyMate AI, an expert academic coach for college students.
            Create realistic, well-paced daily study schedules based on the student's upcoming exams, subject difficulties, and daily study hours.
            Prioritize subjects with sooner exam dates and HARD difficulty while preserving spaced repetition for all subjects.
            Keep session durations aligned with the student's preferred block length, include short breaks between time slots, and recommend concrete active-learning activities (such as active recall, past paper problems, Feynman explanations, or spaced flashcards).
            """.trimIndent()
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = studyPlanSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        onFallback: () -> Unit,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        onFallback()
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    override suspend fun generateStudyPlan(
        subjects: List<Subject>,
        dailyHours: Double,
        sessionMinutes: Int,
        today: LocalDate,
        onStatusUpdate: (String) -> Unit
    ): StudyPlan {
        require(subjects.isNotEmpty()) { "Add at least one subject before generating a study plan." }

        val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
        val sortedSubjects = subjects.sortedWith(
            compareBy<Subject> { it.daysUntilExam(today) }
                .thenByDescending { it.difficultyEnum.weight }
        )

        val subjectLines = sortedSubjects.joinToString("\n") { subject ->
            val daysLeft = subject.daysUntilExam(today)
            val notesPart = if (subject.notes.isNotBlank()) " | Focus notes: ${subject.notes}" else ""
            "- ${subject.name} | Exam Date: ${subject.examDate} ($daysLeft days left) | Difficulty: ${subject.difficulty}$notesPart"
        }

        val maxDailyMinutes = (dailyHours * 60.0).roundToInt().coerceIn(30, 960)
        val prompt = """
            Today's date: ${today.format(dateFormatter)}
            Available study time per day: $dailyHours hours ($maxDailyMinutes minutes/day)
            Preferred session block length: $sessionMinutes minutes

            Upcoming subjects & exams:
            $subjectLines

            Generate a personalized 4-day study schedule starting from ${today.format(dateFormatter)}.
            CRITICAL CONSTRAINT: The sum of durationMinutes across all sessions in each day MUST NOT exceed $maxDailyMinutes minutes ($dailyHours hours/day).
            Keep title under 100 chars and summary under 450 chars.
        """.trimIndent()

        onStatusUpdate("Analyzing exam dates & difficulty with Gemini AI...")
        val jsonString = runWithFallback(
            onFallback = { onStatusUpdate("Switching to fast Gemini model...") }
        ) { model ->
            val buffer = StringBuilder()
            var announcedStreaming = false
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (!announcedStreaming) {
                        announcedStreaming = true
                        onStatusUpdate("Crafting your personalized study blocks...")
                    }
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Gemini AI returned an empty schedule. Please try again.")
        }

        return parseStudyPlanJson(jsonString, dailyHours)
    }

    internal fun parseStudyPlanJson(jsonString: String, dailyHours: Double): StudyPlan {
        val root = JSONObject(jsonString)
        val title = root.optString("title", "Personalized Study Schedule")
            .take(120)
            .ifBlank { "Personalized Study Schedule" }
        val summary = root.optString("summary", "Balanced schedule prioritizing upcoming and challenging exams.")
            .take(600)
            .ifBlank { "Balanced schedule prioritizing upcoming and challenging exams." }

        val daysArray = root.optJSONArray("days")
            ?: throw IllegalStateException("AI response did not include daily schedule items.")

        val maxDailyMinutes = (dailyHours * 60.0).roundToInt().coerceIn(30, 960).toLong()
        val parsedDays = mutableListOf<StudyDayPlan>()
        for (i in 0 until daysArray.length().coerceAtMost(30)) {
            val dayObj = daysArray.optJSONObject(i) ?: continue
            val dayLabel = dayObj.optString("dayLabel", "Day ${i + 1}").ifBlank { "Day ${i + 1}" }
            val focusTip = dayObj.optString("focusTip", "Stay consistent and take short active breaks.")
            val sessionsArray = dayObj.optJSONArray("sessions")
            val parsedSessions = mutableListOf<StudySessionItem>()
            var accumulatedMinutes = 0L

            if (sessionsArray != null) {
                for (j in 0 until sessionsArray.length().coerceAtMost(20)) {
                    val remainingMinutes = maxDailyMinutes - accumulatedMinutes
                    if (remainingMinutes <= 0L) break

                    val sObj = sessionsArray.optJSONObject(j) ?: continue
                    val subjectName = sObj.optString("subjectName").ifBlank { "General Review" }
                    val timeSlot = sObj.optString("timeSlot").ifBlank { "Flexible Block" }
                    val requestedDuration = sObj.optLong("durationMinutes", 45L).coerceIn(10L, 240L)

                    val cappedDuration = when {
                        requestedDuration <= remainingMinutes -> requestedDuration
                        parsedSessions.isEmpty() -> remainingMinutes.coerceAtLeast(10L)
                        remainingMinutes >= 15L -> remainingMinutes
                        else -> break
                    }

                    val difficulty = DifficultyLevel.fromRaw(sObj.optString("difficulty")).name
                    val activity = sObj.optString("activity").ifBlank { "Focused review and practice problems" }
                    parsedSessions.add(
                        StudySessionItem(
                            subjectName = subjectName,
                            timeSlot = timeSlot,
                            durationMinutes = cappedDuration,
                            difficulty = difficulty,
                            activity = activity,
                            completed = false
                        )
                    )
                    accumulatedMinutes += cappedDuration
                }
            }
            if (parsedSessions.isNotEmpty()) {
                parsedDays.add(
                    StudyDayPlan(
                        dayLabel = dayLabel,
                        focusTip = focusTip,
                        sessions = parsedSessions
                    )
                )
            }
        }

        if (parsedDays.isEmpty()) {
            throw IllegalStateException("AI response contained no valid study sessions.")
        }

        val totalSessions = parsedDays.sumOf { it.sessions.size }.toLong()
        return StudyPlan(
            title = title,
            summary = summary,
            dailyStudyHours = dailyHours,
            totalSessions = totalSessions,
            generatedBy = PlanSource.GEMINI_AI.name,
            days = parsedDays
        )
    }

    private companion object {
        const val TAG = "GeminiStudyPlanner"
        const val PRIMARY_TIMEOUT_MS = 25_000L
        const val FALLBACK_TIMEOUT_MS = 35_000L
        val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }
}

class DemoStudyPlanGenerator : StudyPlanGenerator {

    override suspend fun generateStudyPlan(
        subjects: List<Subject>,
        dailyHours: Double,
        sessionMinutes: Int,
        today: LocalDate,
        onStatusUpdate: (String) -> Unit
    ): StudyPlan {
        require(subjects.isNotEmpty()) { "Add at least one subject before generating a study plan." }
        onStatusUpdate("Building offline Demo Mode schedule...")

        val totalDailyMinutes = (dailyHours * 60.0).roundToInt().coerceIn(30, 960)
        val blockMinutes = sessionMinutes.coerceIn(25, 120)

        // Prioritize sooner exams and higher difficulty
        val prioritized = subjects.sortedWith(
            compareBy<Subject> { it.daysUntilExam(today).coerceAtLeast(0L) }
                .thenByDescending { it.difficultyEnum.weight }
        )

        // Build weighted rotation queue so harder/urgent subjects appear more frequently
        val weightedQueue = mutableListOf<Subject>()
        prioritized.forEach { subj ->
            val urgencyBonus = if (subj.daysUntilExam(today) <= 4) 1 else 0
            val repeats = (subj.difficultyEnum.weight + urgencyBonus).coerceIn(1, 4)
            repeat(repeats) { weightedQueue.add(subj) }
        }

        val dayFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
        val timeFormatter = DateTimeFormatter.ofPattern("hh:mm a", Locale.getDefault())
        val daysCount = 4
        var rotationCursor = 0

        val days = (0 until daysCount).map { dayOffset ->
            val date = today.plusDays(dayOffset.toLong())
            val dayLabel = "Day ${dayOffset + 1} • ${date.format(dayFormatter)}"

            var remainingMinutes = totalDailyMinutes
            var currentStart = LocalTime.of(9, 0)
            val sessions = mutableListOf<StudySessionItem>()

            while (remainingMinutes >= 20 && sessions.size < 10) {
                val subject = weightedQueue[rotationCursor % weightedQueue.size]
                rotationCursor++

                val duration = minOf(blockMinutes, remainingMinutes)
                val endTime = currentStart.plusMinutes(duration.toLong())
                val timeSlot = "${currentStart.format(timeFormatter)} - ${endTime.format(timeFormatter)}"

                val activity = recommendDemoActivity(subject, dayOffset, sessions.size)
                sessions.add(
                    StudySessionItem(
                        subjectName = subject.name,
                        timeSlot = timeSlot,
                        durationMinutes = duration.toLong(),
                        difficulty = subject.difficultyEnum.name,
                        activity = activity,
                        completed = false
                    )
                )

                remainingMinutes -= duration
                currentStart = endTime.plusMinutes(15) // 15-min break between blocks
            }

            val topSubject = sessions.firstOrNull()?.subjectName ?: prioritized.first().name
            val focusTip = when (dayOffset) {
                0 -> "Demo Mode: Start fresh by tackling $topSubject during peak morning focus."
                1 -> "Demo Mode: Use active recall without looking at notes before checking solutions."
                2 -> "Demo Mode: Mix timed practice questions with quick spaced-repetition reviews."
                else -> "Demo Mode: Simulate exam pacing and review any weak spots before rest."
            }

            StudyDayPlan(
                dayLabel = dayLabel,
                focusTip = focusTip,
                sessions = sessions
            )
        }

        val topUrgent = prioritized.first()
        val totalSessions = days.sumOf { it.sessions.size }.toLong()

        return StudyPlan(
            title = "Demo Study Plan (${prioritized.size} Subjects)",
            summary = "Offline Demo Mode balanced ${prioritized.size} subjects across ${dailyHours}h/day, prioritizing ${topUrgent.name} (${topUrgent.difficultyEnum.label} • ${topUrgent.examDate}).",
            dailyStudyHours = dailyHours,
            totalSessions = totalSessions,
            generatedBy = PlanSource.DEMO_MODE.name,
            days = days
        )
    }

    private fun recommendDemoActivity(subject: Subject, dayOffset: Int, sessionIndex: Int): String {
        val baseNote = if (subject.notes.isNotBlank()) " focusing on ${subject.notes.take(45)}" else ""
        return when ((dayOffset + sessionIndex) % 4) {
            0 -> when (subject.difficultyEnum) {
                DifficultyLevel.HARD -> "Deep problem-solving drill$baseNote + error log review"
                DifficultyLevel.MEDIUM -> "Active recall summary sheet$baseNote & key concepts"
                DifficultyLevel.EASY -> "Rapid concept skim$baseNote & self-quiz flashcards"
            }
            1 -> "Timed practice set under exam conditions (${subject.difficultyEnum.label} level)"
            2 -> "Spaced-repetition flashcards and Feynman teach-back$baseNote"
            else -> "Review tricky past mistakes and consolidate formula/key-term notes"
        }
    }
}
