package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.DemoStudyPlanGenerator
import com.example.ai.GeminiStudyPlanGenerator
import com.example.data.StudyDataSource
import com.example.model.DifficultyLevel
import com.example.model.StudyDayPlan
import com.example.model.StudyPlan
import com.example.model.StudyPreferences
import com.example.model.Subject
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class StudyTab(val label: String) {
    HOME("Home"),
    PLANNER("AI Planner"),
    SAVED("Saved")
}

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

sealed interface AiGenerationState {
    data object Idle : AiGenerationState
    data class Loading(val statusMessage: String) : AiGenerationState
    data class Success(
        val plan: StudyPlan,
        val isSaved: Boolean = false,
        val isSaving: Boolean = false
    ) : AiGenerationState
    data class Error(val message: String, val isOffline: Boolean) : AiGenerationState
}

class StudyMateViewModel(
    private val repository: StudyDataSource,
    private val geminiGenerator: GeminiStudyPlanGenerator,
    private val demoGenerator: DemoStudyPlanGenerator,
    private val connectivityFlow: Flow<Boolean> = flowOf(true),
    private val isNetworkAvailableNow: () -> Boolean = { true },
    private val currentUserId: String,
    initialDemoMode: Boolean = !repository.isCloudBacked
) : ViewModel() {

    val isCloudBacked: Boolean = repository.isCloudBacked

    private val _activeTab = MutableStateFlow(StudyTab.HOME)
    val activeTab: StateFlow<StudyTab> = _activeTab.asStateFlow()

    private val _isDemoMode = MutableStateFlow(initialDemoMode)
    val isDemoMode: StateFlow<Boolean> = _isDemoMode.asStateFlow()

    val isOnline: StateFlow<Boolean> = connectivityFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = isNetworkAvailableNow()
        )

    val subjectsState: StateFlow<DataUiState<List<Subject>>> = repository.observeSubjects(currentUserId)
        .map<List<Subject>, DataUiState<List<Subject>>> { DataUiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreException(error)
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing subjects", rootError)
            emit(DataUiState.Error(rootError.localizedMessage ?: "Failed to load subjects."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = DataUiState.Loading
        )

    val preferencesState: StateFlow<DataUiState<StudyPreferences>> = repository.observePreferences(currentUserId)
        .map<StudyPreferences, DataUiState<StudyPreferences>> { DataUiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreException(error)
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing study preferences", rootError)
            emit(DataUiState.Error(rootError.localizedMessage ?: "Failed to load study hours."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = DataUiState.Loading
        )

    val savedPlansState: StateFlow<DataUiState<List<StudyPlan>>> = repository.observeStudyPlans(currentUserId)
        .map<List<StudyPlan>, DataUiState<List<StudyPlan>>> { DataUiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreException(error)
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing saved plans", rootError)
            emit(DataUiState.Error(rootError.localizedMessage ?: "Failed to load saved study plans."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = DataUiState.Loading
        )

    private val _aiState = MutableStateFlow<AiGenerationState>(AiGenerationState.Idle)
    val aiState: StateFlow<AiGenerationState> = _aiState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    fun selectTab(tab: StudyTab) {
        _activeTab.value = tab
    }

    fun setDemoMode(enabled: Boolean) {
        _isDemoMode.value = enabled
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun addSubject(name: String, examDate: String, difficulty: DifficultyLevel, notes: String) {
        viewModelScope.launch {
            val result = repository.addSubject(name, examDate, difficulty, notes)
            result.onSuccess {
                _snackbarMessage.value = "Added $name"
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not add subject."
            }
        }
    }

    fun updateSubject(
        subjectId: String,
        name: String,
        examDate: String,
        difficulty: DifficultyLevel,
        notes: String
    ) {
        viewModelScope.launch {
            val result = repository.updateSubject(subjectId, name, examDate, difficulty, notes)
            result.onSuccess {
                _snackbarMessage.value = "Updated $name"
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not update subject."
            }
        }
    }

    fun deleteSubject(subject: Subject) {
        viewModelScope.launch {
            val result = repository.deleteSubject(subject.id)
            result.onSuccess {
                _snackbarMessage.value = "Removed ${subject.name}"
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not delete subject."
            }
        }
    }

    fun savePreferences(dailyStudyHours: Double, preferredSessionMinutes: Int) {
        viewModelScope.launch {
            val result = repository.savePreferences(dailyStudyHours, preferredSessionMinutes)
            result.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not save study hours."
            }
        }
    }

    fun generateStudyPlan(forceDemoMode: Boolean = false, navigateToPlanner: Boolean = false) {
        if (navigateToPlanner) {
            _activeTab.value = StudyTab.PLANNER
        }
        when (val currentSubjectsState = subjectsState.value) {
            is DataUiState.Loading -> {
                _aiState.value = AiGenerationState.Error(
                    message = "Still loading your subjects. Please wait a moment and tap Retry.",
                    isOffline = !isNetworkAvailableNow()
                )
                return
            }
            is DataUiState.Error -> {
                _aiState.value = AiGenerationState.Error(
                    message = currentSubjectsState.message,
                    isOffline = !isNetworkAvailableNow()
                )
                return
            }
            is DataUiState.Success -> {
                if (currentSubjectsState.data.isEmpty()) {
                    _aiState.value = AiGenerationState.Error(
                        message = "Please add at least one subject with an exam date before generating a study plan.",
                        isOffline = !isNetworkAvailableNow()
                    )
                    return
                }
            }
        }
        val subjects = (subjectsState.value as DataUiState.Success).data

        val prefs = (preferencesState.value as? DataUiState.Success)?.data ?: StudyPreferences()
        val useDemo = forceDemoMode || _isDemoMode.value
        val networkAvailable = isNetworkAvailableNow()

        if (!useDemo && !networkAvailable) {
            _aiState.value = AiGenerationState.Error(
                message = "No internet connection detected. Reconnect to use Gemini AI or switch to Demo Mode for an offline schedule.",
                isOffline = true
            )
            return
        }

        viewModelScope.launch {
            _aiState.value = AiGenerationState.Loading(
                if (useDemo) "Building offline Demo Mode schedule..." else "Connecting to Gemini AI..."
            )
            try {
                val generator = if (useDemo) demoGenerator else geminiGenerator
                val plan = generator.generateStudyPlan(
                    subjects = subjects,
                    dailyHours = prefs.dailyStudyHours,
                    sessionMinutes = prefs.preferredSessionMinutes.toInt(),
                    today = LocalDate.now(),
                    onStatusUpdate = { status ->
                        _aiState.value = AiGenerationState.Loading(status)
                    }
                )
                _aiState.value = AiGenerationState.Success(plan = plan, isSaved = false)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Study plan generation timed out", e)
                _aiState.value = AiGenerationState.Error(
                    message = "Gemini AI request timed out. Tap Retry or try Demo Mode.",
                    isOffline = !isNetworkAvailableNow()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Study plan generation failed", e)
                _aiState.value = AiGenerationState.Error(
                    message = e.localizedMessage ?: "Failed to generate study plan. Please retry or use Demo Mode.",
                    isOffline = !isNetworkAvailableNow()
                )
            }
        }
    }

    fun saveCurrentPlan() {
        val current = _aiState.value as? AiGenerationState.Success ?: return
        if (current.isSaved || current.isSaving) return
        _aiState.value = current.copy(isSaving = true)
        viewModelScope.launch {
            val result = repository.saveStudyPlan(current.plan)
            result.onSuccess { savedId ->
                _aiState.value = current.copy(
                    plan = current.plan.copy(id = savedId),
                    isSaved = true,
                    isSaving = false
                )
                _snackbarMessage.value = "Study plan saved!"
            }.onFailure { err ->
                _aiState.value = current.copy(isSaving = false)
                _snackbarMessage.value = err.localizedMessage ?: "Could not save study plan."
            }
        }
    }

    fun toggleSessionCompleted(plan: StudyPlan, dayIndex: Int, sessionIndex: Int) {
        val updatedDays: List<StudyDayPlan> = plan.days.mapIndexed { dIdx, day ->
            if (dIdx != dayIndex) day
            else {
                val updatedSessions = day.sessions.mapIndexed { sIdx, session ->
                    if (sIdx == sessionIndex) session.copy(completed = !session.completed)
                    else session
                }
                day.copy(sessions = updatedSessions)
            }
        }
        viewModelScope.launch {
            val result = repository.updatePlanDays(plan.id, updatedDays)
            result.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not update session progress."
            }
        }
    }

    fun deleteSavedPlan(plan: StudyPlan) {
        viewModelScope.launch {
            val result = repository.deleteStudyPlan(plan.id)
            result.onSuccess {
                _snackbarMessage.value = "Deleted \"${plan.title}\""
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not delete study plan."
            }
        }
    }

    private fun unwrapFirestoreException(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private companion object {
        const val TAG = "StudyMateVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
