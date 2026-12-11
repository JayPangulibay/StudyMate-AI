package com.example

import com.example.ai.DemoStudyPlanGenerator
import com.example.ai.GeminiStudyPlanGenerator
import com.example.data.DemoSessionRepository
import com.example.model.DifficultyLevel
import com.example.model.PlanSource
import com.example.model.Subject
import com.example.ui.viewmodel.AiGenerationState
import com.example.ui.viewmodel.StudyMateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ExampleUnitTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `demo study plan generator prioritizes urgent and hard subjects`() = runTest(testDispatcher) {
        val today = LocalDate.of(2026, 12, 11)
        val subjects = listOf(
            Subject(
                id = "s1",
                name = "History 101",
                examDate = "2026-12-25",
                difficulty = DifficultyLevel.EASY.name
            ),
            Subject(
                id = "s2",
                name = "Quantum Mechanics",
                examDate = "2026-12-13",
                difficulty = DifficultyLevel.HARD.name
            )
        )

        val plan = DemoStudyPlanGenerator().generateStudyPlan(
            subjects = subjects,
            dailyHours = 3.0,
            sessionMinutes = 60,
            today = today
        )

        assertEquals(PlanSource.DEMO_MODE, plan.sourceEnum)
        assertEquals(4, plan.days.size)
        assertEquals("Quantum Mechanics", plan.days.first().sessions.first().subjectName)
        assertTrue(plan.actualTotalSessions() >= 8)
        plan.days.forEach { day ->
            assertTrue(day.sessions.sumOf { it.durationMinutes } <= 180L)
        }
    }

    @Test
    fun `demo study plan generator never exceeds daily study hours across varied inputs`() =
        runTest(testDispatcher) {
            val today = LocalDate.of(2026, 12, 11)
            val subjects = listOf(
                Subject(id = "s1", name = "Linear Algebra", examDate = "2026-12-14", difficulty = DifficultyLevel.HARD.name),
                Subject(id = "s2", name = "Databases", examDate = "2026-12-18", difficulty = DifficultyLevel.MEDIUM.name)
            )
            val generator = DemoStudyPlanGenerator()
            val cases = listOf(
                0.5 to 60,
                1.0 to 45,
                2.5 to 50,
                4.5 to 60,
                8.0 to 90
            )
            cases.forEach { (hours, sessionMins) ->
                val maxMinutes = kotlin.math.round(hours * 60.0).toLong()
                val plan = generator.generateStudyPlan(
                    subjects = subjects,
                    dailyHours = hours,
                    sessionMinutes = sessionMins,
                    today = today
                )
                plan.days.forEach { day ->
                    val dayTotal = day.sessions.sumOf { it.durationMinutes }
                    assertTrue(
                        "Day ${day.dayLabel} total $dayTotal exceeded cap $maxMinutes for $hours hrs",
                        dayTotal in 1L..maxMinutes
                    )
                }
            }
        }

    @Test
    fun `subject crud and saved plan progress tracking work end to end`() = runTest(testDispatcher) {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { true },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = true
        )

        val job1 = launch { viewModel.subjectsState.collect() }
        val job2 = launch { viewModel.preferencesState.collect() }
        val job3 = launch { viewModel.savedPlansState.collect() }
        advanceUntilIdle()

        // Add subject
        viewModel.addSubject("Organic Chemistry", "2026-12-15", DifficultyLevel.HARD, "Mechanisms")
        advanceUntilIdle()
        val added = (viewModel.subjectsState.value as com.example.ui.viewmodel.DataUiState.Success)
            .data.firstOrNull { it.name == "Organic Chemistry" }
        assertTrue(added != null)

        // Update subject
        viewModel.updateSubject(
            subjectId = added!!.id,
            name = "Organic Chemistry II",
            examDate = "2026-12-16",
            difficulty = DifficultyLevel.MEDIUM,
            notes = "Stereochemistry"
        )
        advanceUntilIdle()
        val updated = (viewModel.subjectsState.value as com.example.ui.viewmodel.DataUiState.Success)
            .data.first { it.id == added.id }
        assertEquals("Organic Chemistry II", updated.name)
        assertEquals(DifficultyLevel.MEDIUM, updated.difficultyEnum)

        // Save preferences and generate + save plan
        viewModel.savePreferences(3.5, 45)
        advanceUntilIdle()
        viewModel.generateStudyPlan()
        advanceUntilIdle()
        viewModel.saveCurrentPlan()
        advanceUntilIdle()

        val plans = (viewModel.savedPlansState.value as com.example.ui.viewmodel.DataUiState.Success).data
        val savedPlan = plans.first()
        val initiallyCompleted = savedPlan.completedSessionCount()
        viewModel.toggleSessionCompleted(savedPlan, 0, 0)
        advanceUntilIdle()
        val updatedPlan = (viewModel.savedPlansState.value as com.example.ui.viewmodel.DataUiState.Success)
            .data.first { it.id == savedPlan.id }
        assertEquals(initiallyCompleted + 1, updatedPlan.completedSessionCount())

        // Delete subject & saved plan
        viewModel.deleteSubject(updated)
        viewModel.deleteSavedPlan(updatedPlan)
        advanceUntilIdle()
        assertTrue(
            (viewModel.subjectsState.value as com.example.ui.viewmodel.DataUiState.Success)
                .data.none { it.id == added.id }
        )
        assertTrue(
            (viewModel.savedPlansState.value as com.example.ui.viewmodel.DataUiState.Success)
                .data.none { it.id == savedPlan.id }
        )

        job1.cancel()
        job2.cancel()
        job3.cancel()
    }

    @Test
    fun `viewmodel surfaces offline error when AI mode has no internet and succeeds in demo mode`() =
        runTest(testDispatcher) {
            val repo = DemoSessionRepository()
            val viewModel = StudyMateViewModel(
                repository = repo,
                geminiGenerator = GeminiStudyPlanGenerator(),
                demoGenerator = DemoStudyPlanGenerator(),
                isNetworkAvailableNow = { false },
                currentUserId = DemoSessionRepository.DEMO_UID,
                initialDemoMode = false
            )

            val job1 = launch { viewModel.subjectsState.collect() }
            val job2 = launch { viewModel.preferencesState.collect() }
            val job3 = launch { viewModel.savedPlansState.collect() }
            advanceUntilIdle()

            // Offline in normal AI mode -> surfaces actionable error
            viewModel.generateStudyPlan(forceDemoMode = false)
            advanceUntilIdle()
            assertTrue(viewModel.aiState.value is AiGenerationState.Error)

            // Switch to Demo Mode -> generates valid schedule and allows saving
            viewModel.setDemoMode(true)
            viewModel.generateStudyPlan()
            advanceUntilIdle()
            val successState = viewModel.aiState.value
            assertTrue(successState is AiGenerationState.Success)

            viewModel.saveCurrentPlan()
            advanceUntilIdle()
            val afterSave = viewModel.aiState.value as AiGenerationState.Success
            assertTrue(afterSave.isSaved)

            job1.cancel()
            job2.cancel()
            job3.cancel()
        }
}
