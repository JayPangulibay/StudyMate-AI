package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ai.DemoStudyPlanGenerator
import com.example.ai.GeminiStudyPlanGenerator
import com.example.data.DemoSessionRepository
import com.example.model.DifficultyLevel
import com.example.model.PlanSource
import com.example.model.StudyDayPlan
import com.example.model.StudyPlan
import com.example.model.StudySessionItem
import com.example.ui.components.AddOrEditSubjectSheet
import com.example.ui.components.StudyPlanScheduleCards
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PlannerScreen
import com.example.ui.screens.SavedPlansScreen
import com.example.ui.theme.StudyMateTheme
import com.example.ui.viewmodel.StudyMateViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read app_name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("StudyMate AI", appName)
    }

    @Test
    fun `gemini json parser deserializes structured study plan accurately`() {
        val sampleJson = """
            {
              "title": "Finals Prep Sprint",
              "summary": "Prioritizes Calculus II and Algorithms before exam week.",
              "days": [
                {
                  "dayLabel": "Day 1 • Dec 12",
                  "focusTip": "Start with high-difficulty integration drills.",
                  "sessions": [
                    {
                      "subjectName": "Calculus II",
                      "timeSlot": "09:00 AM - 09:50 AM",
                      "durationMinutes": 50,
                      "difficulty": "HARD",
                      "activity": "Solve 10 Taylor series convergence problems"
                    },
                    {
                      "subjectName": "Algorithms",
                      "timeSlot": "10:05 AM - 10:55 AM",
                      "durationMinutes": 50,
                      "difficulty": "MEDIUM",
                      "activity": "Trace dynamic programming recurrence relations"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val generator = GeminiStudyPlanGenerator()
        val plan = generator.parseStudyPlanJson(sampleJson, dailyHours = 4.0)

        assertEquals("Finals Prep Sprint", plan.title)
        assertEquals(PlanSource.GEMINI_AI, plan.sourceEnum)
        assertEquals(1, plan.days.size)
        assertEquals(2L, plan.totalSessions)
        assertEquals("Calculus II", plan.days[0].sessions[0].subjectName)
        assertEquals(DifficultyLevel.HARD, plan.days[0].sessions[0].difficultyEnum)
        assertEquals(50L, plan.days[0].sessions[0].durationMinutes)
    }

    @Test
    fun `dashboard renders welcome header and upcoming exams`() {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { true },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = true
        )

        composeTestRule.setContent {
            StudyMateTheme {
                val subjectsState by viewModel.subjectsState.collectAsStateWithLifecycle()
                val prefsState by viewModel.preferencesState.collectAsStateWithLifecycle()
                DashboardScreen(
                    studentName = "Alex",
                    isCloudBacked = false,
                    subjectsState = subjectsState,
                    preferencesState = prefsState,
                    savedPlansCount = 1,
                    onAddSubjectClick = {},
                    onEditSubjectClick = {},
                    onDeleteSubject = {},
                    onSavePreferences = { _, _ -> },
                    onGeneratePlanClick = {},
                    onAuthActionClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Welcome back, Alex").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Calculus II"))
        composeTestRule.onNodeWithText("Calculus II").assertIsDisplayed()
    }

    @Test
    fun `planner generates demo schedule and shows save button`() {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { false },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = true
        )

        composeTestRule.setContent {
            StudyMateTheme {
                val subjectsState by viewModel.subjectsState.collectAsStateWithLifecycle()
                val prefsState by viewModel.preferencesState.collectAsStateWithLifecycle()
                val aiState by viewModel.aiState.collectAsStateWithLifecycle()
                val isDemo by viewModel.isDemoMode.collectAsStateWithLifecycle()

                PlannerScreen(
                    subjectsState = subjectsState,
                    preferencesState = prefsState,
                    aiState = aiState,
                    isDemoMode = isDemo,
                    isOnline = false,
                    onToggleDemoMode = viewModel::setDemoMode,
                    onGenerateClick = { viewModel.generateStudyPlan() },
                    onUseDemoModeClick = { viewModel.generateStudyPlan(forceDemoMode = true) },
                    onSavePlanClick = viewModel::saveCurrentPlan,
                    onAddSubjectClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("planner_list")
            .performScrollToNode(hasTestTag("generate_study_plan_button"))
        composeTestRule.onNodeWithTag("generate_study_plan_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("planner_list")
            .performScrollToNode(hasTestTag("save_generated_plan_button"))
        composeTestRule.onNodeWithTag("save_generated_plan_button").assertIsDisplayed()
    }

    @Test
    fun `saved plans screen opens saved plan detail view`() {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { true },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = true
        )

        composeTestRule.setContent {
            StudyMateTheme {
                val savedPlansState by viewModel.savedPlansState.collectAsStateWithLifecycle()
                SavedPlansScreen(
                    savedPlansState = savedPlansState,
                    onToggleSessionCompleted = viewModel::toggleSessionCompleted,
                    onDeletePlan = viewModel::deleteSavedPlan,
                    onGoToPlannerClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Sample Midterm Prep Plan").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saved_plan_card_demo_saved_1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("back_to_saved_list_button").assertIsDisplayed()
    }

    @Test
    fun `gemini json parser caps sessions so daily minutes never exceed user limit`() {
        val oversizedJson = """
            {
              "title": "Overbudget AI Response",
              "summary": "Tests daily cap enforcement.",
              "days": [
                {
                  "dayLabel": "Day 1",
                  "focusTip": "Stay focused.",
                  "sessions": [
                    {
                      "subjectName": "Physics",
                      "timeSlot": "09:00 AM - 10:30 AM",
                      "durationMinutes": 90,
                      "difficulty": "HARD",
                      "activity": "Electromagnetism problems"
                    },
                    {
                      "subjectName": "Calculus",
                      "timeSlot": "10:45 AM - 12:15 PM",
                      "durationMinutes": 90,
                      "difficulty": "HARD",
                      "activity": "Vector integration"
                    },
                    {
                      "subjectName": "Chemistry",
                      "timeSlot": "01:00 PM - 02:00 PM",
                      "durationMinutes": 60,
                      "difficulty": "MEDIUM",
                      "activity": "Thermodynamics review"
                    }
                  ]
                },
                {
                  "dayLabel": "Day 2",
                  "focusTip": "Practice.",
                  "sessions": [
                    {
                      "subjectName": "Physics",
                      "timeSlot": "09:00 AM - 11:00 AM",
                      "durationMinutes": 120,
                      "difficulty": "HARD",
                      "activity": "Mock exam"
                    },
                    {
                      "subjectName": "Calculus",
                      "timeSlot": "11:15 AM - 12:45 PM",
                      "durationMinutes": 90,
                      "difficulty": "MEDIUM",
                      "activity": "Differential equations"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val plan = GeminiStudyPlanGenerator().parseStudyPlanJson(oversizedJson, dailyHours = 3.0)
        // 3.0h = 180 min max per day
        assertEquals(180L, plan.days[0].sessions.sumOf { it.durationMinutes })
        assertEquals(2, plan.days[0].sessions.size)
        assertEquals(180L, plan.days[1].sessions.sumOf { it.durationMinutes })
        assertEquals(60L, plan.days[1].sessions[1].durationMinutes)
        assertEquals(4L, plan.totalSessions)
    }

    @Test
    fun `narrow screen add subject button meets 48dp and opens add subject sheet`() {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { true },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = true
        )

        composeTestRule.setContent {
            StudyMateTheme {
                val subjectsState by viewModel.subjectsState.collectAsStateWithLifecycle()
                val prefsState by viewModel.preferencesState.collectAsStateWithLifecycle()
                var showSheet by remember { mutableStateOf(false) }

                Box(modifier = Modifier.width(320.dp)) {
                    DashboardScreen(
                        studentName = "Alex",
                        isCloudBacked = false,
                        subjectsState = subjectsState,
                        preferencesState = prefsState,
                        savedPlansCount = 1,
                        onAddSubjectClick = { showSheet = true },
                        onEditSubjectClick = {},
                        onDeleteSubject = {},
                        onSavePreferences = { _, _ -> },
                        onGeneratePlanClick = {},
                        onAuthActionClick = {}
                    )
                }

                if (showSheet) {
                    AddOrEditSubjectSheet(
                        existingSubject = null,
                        onDismiss = { showSheet = false },
                        onSave = { name, date, diff, notes ->
                            viewModel.addSubject(name, date, diff, notes)
                            showSheet = false
                        }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auth_action_button")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("dashboard_list")
            .performScrollToNode(hasTestTag("dashboard_generate_plan_button"))
        composeTestRule.onNodeWithTag("dashboard_generate_plan_button")
            .assertHeightIsAtLeast(48.dp)

        composeTestRule.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Upcoming Exams"))
        composeTestRule.onNodeWithTag("add_subject_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("subject_name_input").performTextInput("Linear Algebra")
        composeTestRule.onNodeWithTag("difficulty_chip_hard")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithTag("save_subject_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Linear Algebra"))
        composeTestRule.onNodeWithText("Linear Algebra").assertIsDisplayed()
    }

    @Test
    fun `ai mode switch matches active mode and toggles cleanly`() {
        val repo = DemoSessionRepository()
        val viewModel = StudyMateViewModel(
            repository = repo,
            geminiGenerator = GeminiStudyPlanGenerator(),
            demoGenerator = DemoStudyPlanGenerator(),
            isNetworkAvailableNow = { true },
            currentUserId = DemoSessionRepository.DEMO_UID,
            initialDemoMode = false
        )

        composeTestRule.setContent {
            StudyMateTheme {
                val subjectsState by viewModel.subjectsState.collectAsStateWithLifecycle()
                val prefsState by viewModel.preferencesState.collectAsStateWithLifecycle()
                val aiState by viewModel.aiState.collectAsStateWithLifecycle()
                val isDemo by viewModel.isDemoMode.collectAsStateWithLifecycle()

                PlannerScreen(
                    subjectsState = subjectsState,
                    preferencesState = prefsState,
                    aiState = aiState,
                    isDemoMode = isDemo,
                    isOnline = true,
                    onToggleDemoMode = viewModel::setDemoMode,
                    onGenerateClick = { viewModel.generateStudyPlan() },
                    onUseDemoModeClick = { viewModel.generateStudyPlan(forceDemoMode = true) },
                    onSavePlanClick = viewModel::saveCurrentPlan,
                    onAddSubjectClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // When initialDemoMode = false, Gemini AI switch is ON
        composeTestRule.onNodeWithTag("ai_mode_switch")
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeTestRule.onNodeWithText("LIVE AI ON").assertIsDisplayed()
        composeTestRule.onNodeWithText("Generate with Gemini AI").assertIsDisplayed()

        // Toggle switch OFF -> Demo Mode active
        composeTestRule.onNodeWithTag("ai_mode_switch").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ai_mode_switch").assertIsOff()
        composeTestRule.onNodeWithText("DEMO MODE").assertIsDisplayed()
        composeTestRule.onNodeWithText("Generate Demo Schedule").assertIsDisplayed()
    }

    @Test
    fun `schedule cards clearly distinguish Gemini AI from Offline Demo results`() {
        val sampleDay = StudyDayPlan(
            dayLabel = "Day 1",
            focusTip = "Focus tip",
            sessions = listOf(
                StudySessionItem(
                    subjectName = "Biology",
                    timeSlot = "09:00 AM - 09:50 AM",
                    durationMinutes = 50L,
                    difficulty = DifficultyLevel.MEDIUM.name,
                    activity = "Flashcards"
                )
            )
        )
        val aiPlan = StudyPlan(
            id = "p1",
            title = "AI Biology Plan",
            summary = "Gemini AI output",
            dailyStudyHours = 3.0,
            totalSessions = 1L,
            generatedBy = PlanSource.GEMINI_AI.name,
            days = listOf(sampleDay)
        )
        val demoPlan = aiPlan.copy(
            id = "p2",
            title = "Demo Biology Plan",
            generatedBy = PlanSource.DEMO_MODE.name
        )

        var showAi by mutableStateOf(true)
        composeTestRule.setContent {
            StudyMateTheme {
                StudyPlanScheduleCards(plan = if (showAi) aiPlan else demoPlan)
            }
        }

        composeTestRule.onNodeWithTag("plan_source_banner_gemini").assertIsDisplayed()
        composeTestRule.onNodeWithText("Live Google Gemini AI Schedule").assertIsDisplayed()

        showAi = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("plan_source_banner_demo").assertIsDisplayed()
        composeTestRule.onNodeWithText("Offline Demo Preview Schedule").assertIsDisplayed()
    }

    @Test
    fun `auth screen exposes Google Sign-In and Offline Demo buttons with 48dp targets`() {
        var enteredDemo = false
        composeTestRule.setContent {
            StudyMateTheme {
                AuthScreen(
                    onAuthSuccess = {},
                    onEnterOfflineDemo = { enteredDemo = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("google_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("offline_demo_mode_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(enteredDemo)
    }
}
