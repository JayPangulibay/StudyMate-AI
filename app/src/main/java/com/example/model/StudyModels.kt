package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

enum class DifficultyLevel(val label: String, val weight: Int) {
    EASY("Easy", 1),
    MEDIUM("Medium", 2),
    HARD("Hard", 3);

    companion object {
        fun fromRaw(raw: String?): DifficultyLevel =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

enum class PlanSource(val label: String) {
    GEMINI_AI("Gemini AI"),
    DEMO_MODE("Demo Mode");

    companion object {
        fun fromRaw(raw: String?): PlanSource =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GEMINI_AI
    }
}

@Keep
@IgnoreExtraProperties
data class Subject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val examDate: String = "",
    val difficulty: String = DifficultyLevel.MEDIUM.name,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val difficultyEnum: DifficultyLevel
        get() = DifficultyLevel.fromRaw(difficulty)

    fun parsedExamDate(): LocalDate? = try {
        LocalDate.parse(examDate, DateTimeFormatter.ISO_LOCAL_DATE)
    } catch (_: Exception) {
        null
    }

    fun daysUntilExam(today: LocalDate = LocalDate.now()): Long {
        val date = parsedExamDate() ?: return 999L
        return ChronoUnit.DAYS.between(today, date)
    }
}

@Keep
@IgnoreExtraProperties
data class StudyPreferences(
    val userId: String = "",
    val dailyStudyHours: Double = 4.0,
    val preferredSessionMinutes: Long = 50L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StudySessionItem(
    val subjectName: String = "",
    val timeSlot: String = "",
    val durationMinutes: Long = 45L,
    val difficulty: String = DifficultyLevel.MEDIUM.name,
    val activity: String = "",
    val completed: Boolean = false
) {
    val difficultyEnum: DifficultyLevel
        get() = DifficultyLevel.fromRaw(difficulty)
}

@Keep
@IgnoreExtraProperties
data class StudyDayPlan(
    val dayLabel: String = "",
    val focusTip: String = "",
    val sessions: List<StudySessionItem> = emptyList()
)

@Keep
@IgnoreExtraProperties
data class StudyPlan(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val summary: String = "",
    val dailyStudyHours: Double = 4.0,
    val totalSessions: Long = 0L,
    val generatedBy: String = PlanSource.GEMINI_AI.name,
    val days: List<StudyDayPlan> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val sourceEnum: PlanSource
        get() = PlanSource.fromRaw(generatedBy)

    fun completedSessionCount(): Int =
        days.sumOf { day -> day.sessions.count { it.completed } }

    fun actualTotalSessions(): Int =
        days.sumOf { it.sessions.size }.coerceAtLeast(totalSessions.toInt())
}
