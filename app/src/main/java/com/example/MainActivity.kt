package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.DemoStudyPlanGenerator
import com.example.ai.GeminiStudyPlanGenerator
import com.example.ai.NetworkStatusHelper
import com.example.data.DemoSessionRepository
import com.example.data.FirestoreStudyRepository
import com.example.firebase.attemptAutoSignIn
import com.example.firebase.authStateFlow
import com.example.firebase.configureAppCheck
import com.example.firebase.signOutUser
import com.example.model.Subject
import com.example.ui.components.AddOrEditSubjectSheet
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PlannerScreen
import com.example.ui.screens.SavedPlansScreen
import com.example.ui.theme.StudyMateTheme
import com.example.ui.viewmodel.DataUiState
import com.example.ui.viewmodel.StudyMateViewModel
import com.example.ui.viewmodel.StudyTab
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Configure Firebase App Check with launch intent before any Compose UI or ViewModels.
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        setContent {
            StudyMateTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    StudyMateApp()
                }
            }
        }
    }
}

@Composable
fun StudyMateApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val currentUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    var isOfflineDemoActive by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (Firebase.auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { isOfflineDemoActive = false },
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val activeUser = currentUser
    when {
        activeUser != null -> {
            val uid = activeUser.uid
            val studentName = activeUser.displayName
                ?.substringBefore(" ")
                ?.takeIf { it.isNotBlank() }
                ?: "Scholar"
            key(uid) {
                val viewModel: StudyMateViewModel = viewModel(
                    key = uid,
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY]) {
                                "APPLICATION_KEY missing from CreationExtras"
                            }
                            val dbId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(dbId)
                            StudyMateViewModel(
                                repository = FirestoreStudyRepository(db),
                                geminiGenerator = GeminiStudyPlanGenerator(),
                                demoGenerator = DemoStudyPlanGenerator(),
                                connectivityFlow = NetworkStatusHelper.observeConnectivity(app),
                                isNetworkAvailableNow = { NetworkStatusHelper.isNetworkAvailable(app) },
                                currentUserId = uid,
                                initialDemoMode = false
                            )
                        }
                    }
                )
                StudyMateShell(
                    viewModel = viewModel,
                    studentName = studentName,
                    onAuthAction = {
                        signOutUser(credentialManager, scope) {
                            isOfflineDemoActive = false
                        }
                    }
                )
            }
        }

        isOfflineDemoActive -> {
            val demoKey = DemoSessionRepository.DEMO_UID
            key(demoKey) {
                val demoRepo = remember { DemoSessionRepository() }
                val viewModel: StudyMateViewModel = viewModel(
                    key = demoKey,
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY]) {
                                "APPLICATION_KEY missing from CreationExtras"
                            }
                            StudyMateViewModel(
                                repository = demoRepo,
                                geminiGenerator = GeminiStudyPlanGenerator(),
                                demoGenerator = DemoStudyPlanGenerator(),
                                connectivityFlow = NetworkStatusHelper.observeConnectivity(app),
                                isNetworkAvailableNow = { NetworkStatusHelper.isNetworkAvailable(app) },
                                currentUserId = demoKey,
                                initialDemoMode = true
                            )
                        }
                    }
                )
                StudyMateShell(
                    viewModel = viewModel,
                    studentName = "Demo Student",
                    onAuthAction = { isOfflineDemoActive = false }
                )
            }
        }

        else -> {
            AuthScreen(
                onAuthSuccess = { isOfflineDemoActive = false },
                onEnterOfflineDemo = { isOfflineDemoActive = true }
            )
        }
    }
}

@Composable
private fun StudyMateShell(
    viewModel: StudyMateViewModel,
    studentName: String,
    onAuthAction: () -> Unit
) {
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val subjectsState by viewModel.subjectsState.collectAsStateWithLifecycle()
    val preferencesState by viewModel.preferencesState.collectAsStateWithLifecycle()
    val savedPlansState by viewModel.savedPlansState.collectAsStateWithLifecycle()
    val aiState by viewModel.aiState.collectAsStateWithLifecycle()
    val isDemoMode by viewModel.isDemoMode.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showSubjectSheet by remember { mutableStateOf(false) }
    var editingSubject by remember { mutableStateOf<Subject?>(null) }

    LaunchedEffect(snackbarMessage) {
        val message = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearSnackbar()
    }

    val savedPlansCount = (savedPlansState as? DataUiState.Success)?.data?.size ?: 0

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        StudyTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("nav_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        StudyTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("rail_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (activeTab) {
                        StudyTab.HOME -> DashboardScreen(
                            studentName = studentName,
                            isCloudBacked = viewModel.isCloudBacked,
                            subjectsState = subjectsState,
                            preferencesState = preferencesState,
                            savedPlansCount = savedPlansCount,
                            onAddSubjectClick = {
                                editingSubject = null
                                showSubjectSheet = true
                            },
                            onEditSubjectClick = { subject ->
                                editingSubject = subject
                                showSubjectSheet = true
                            },
                            onDeleteSubject = viewModel::deleteSubject,
                            onSavePreferences = viewModel::savePreferences,
                            onGeneratePlanClick = {
                                viewModel.generateStudyPlan(navigateToPlanner = true)
                            },
                            onAuthActionClick = onAuthAction
                        )

                        StudyTab.PLANNER -> PlannerScreen(
                            subjectsState = subjectsState,
                            preferencesState = preferencesState,
                            aiState = aiState,
                            isDemoMode = isDemoMode,
                            isOnline = isOnline,
                            onToggleDemoMode = viewModel::setDemoMode,
                            onGenerateClick = { viewModel.generateStudyPlan() },
                            onUseDemoModeClick = {
                                viewModel.setDemoMode(true)
                                viewModel.generateStudyPlan(forceDemoMode = true)
                            },
                            onSavePlanClick = viewModel::saveCurrentPlan,
                            onAddSubjectClick = {
                                editingSubject = null
                                showSubjectSheet = true
                            }
                        )

                        StudyTab.SAVED -> SavedPlansScreen(
                            savedPlansState = savedPlansState,
                            onToggleSessionCompleted = viewModel::toggleSessionCompleted,
                            onDeletePlan = viewModel::deleteSavedPlan,
                            onGoToPlannerClick = { viewModel.selectTab(StudyTab.PLANNER) }
                        )
                    }
                }
            }
        }
    }

    if (showSubjectSheet) {
        AddOrEditSubjectSheet(
            existingSubject = editingSubject,
            onDismiss = { showSubjectSheet = false },
            onSave = { name, examDate, difficulty, notes ->
                val target = editingSubject
                if (target == null) {
                    viewModel.addSubject(name, examDate, difficulty, notes)
                } else {
                    viewModel.updateSubject(target.id, name, examDate, difficulty, notes)
                }
                showSubjectSheet = false
            }
        )
    }
}

private fun tabIcon(tab: StudyTab, selected: Boolean) = when (tab) {
    StudyTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    StudyTab.PLANNER -> if (selected) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome
    StudyTab.SAVED -> if (selected) Icons.Filled.Bookmarks else Icons.Outlined.Bookmarks
}
