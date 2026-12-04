package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.i18n.LocalStockoraStrings
import com.example.core.i18n.StockoraLocalization
import com.example.data.local.StockoraDatabase
import com.example.data.remote.StockoraRepository
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import com.example.domain.model.TransactionType
import com.example.ui.auth.configureAppCheck
import com.example.ui.auth.signOut
import com.example.ui.components.EmptyStateView
import com.example.ui.components.StockoraBrandBadge
import com.example.ui.screens.*
import com.example.ui.theme.StockoraTheme
import com.example.ui.viewmodel.StockoraAiViewModel
import com.example.ui.viewmodel.StockoraViewModel
import com.example.ui.viewmodel.UiState
import com.example.ui.viewmodel.WorkspaceSnapshot
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

enum class StockoraTab {
    DASHBOARD,
    INVENTORY,
    OPERATIONS,
    REPORTS,
    WORKSPACE
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        setContent {
            StockoraRootApp()
        }
    }
}

@Composable
fun StockoraRootApp() {
    val context = LocalContext.current
    val firebaseInitialized = remember(context) {
        com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
    }
    var showSplash by remember { mutableStateOf(true) }
    var currentUser by remember {
        mutableStateOf<FirebaseUser?>(if (firebaseInitialized) Firebase.auth.currentUser else null)
    }
    var preAuthLanguage by remember { mutableStateOf(AppLanguage.EN) }

    if (firebaseInitialized) {
        DisposableEffect(Unit) {
            val listener = FirebaseAuth.AuthStateListener { auth ->
                currentUser = auth.currentUser
            }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    if (showSplash) {
        StockoraTheme(darkTheme = false) {
            StockoraSplashScreen(onFinished = { showSplash = false })
        }
        return
    }

    val user = currentUser
    if (user == null) {
        val dir = if (preAuthLanguage.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        CompositionLocalProvider(
            LocalLayoutDirection provides dir,
            LocalStockoraStrings provides StockoraLocalization.stringsFor(preAuthLanguage)
        ) {
            StockoraTheme(darkTheme = false) {
                AuthScreen(
                    selectedLanguage = preAuthLanguage,
                    onLanguageSelected = { preAuthLanguage = it },
                    onAuthSuccess = {
                        if (firebaseInitialized) {
                            currentUser = Firebase.auth.currentUser
                        }
                    }
                )
            }
        }
    } else {
        key(user.uid) {
            AuthenticatedWorkspaceShell(
                currentUserId = user.uid,
                currentUserEmail = user.email,
                currentUserDisplayName = user.displayName ?: user.email?.substringBefore("@") ?: "Business User",
                fallbackLanguage = preAuthLanguage
            )
        }
    }
}

@Composable
private fun AuthenticatedWorkspaceShell(
    currentUserId: String,
    currentUserEmail: String?,
    currentUserDisplayName: String,
    fallbackLanguage: AppLanguage
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: StockoraViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val dao = StockoraDatabase.getInstance(app).stockoraDao()
                val repo = StockoraRepository(db = db, dao = dao, appContext = app)
                StockoraViewModel(
                    repository = repo,
                    currentUserId = currentUserId,
                    currentUserEmail = currentUserEmail,
                    currentUserDisplayName = currentUserDisplayName
                )
            }
        }
    )
    val aiViewModel: StockoraAiViewModel = viewModel(key = "ai_$currentUserId")

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isSuperAdmin by viewModel.isSuperAdmin.collectAsStateWithLifecycle()

    val snapshot = (uiState as? UiState.Success)?.data
    val activeCompany = snapshot?.activeCompany
    val profile = snapshot?.userProfile

    val activeLanguage = AppLanguage.fromCode(
        profile?.languageCode ?: activeCompany?.languageCode ?: fallbackLanguage.code
    )
    val themeMode = ThemeMode.fromRaw(profile?.themeMode)
    val useDarkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val layoutDir = if (activeLanguage.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val localizedStrings = remember(activeLanguage) { StockoraLocalization.stringsFor(activeLanguage) }

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDir,
        LocalStockoraStrings provides localizedStrings
    ) {
        StockoraTheme(
            darkTheme = useDarkTheme,
            companyAccentHex = activeCompany?.primaryColorHex
        ) {
            val snackbarHostState = remember { SnackbarHostState() }
            LaunchedEffect(bannerMessage) {
                bannerMessage?.let { msg ->
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearBanner()
                }
            }

            var activeTab by remember { mutableStateOf(StockoraTab.DASHBOARD) }
            var pendingTxType by remember { mutableStateOf<TransactionType?>(null) }
            var showCreateWorkspaceDialog by remember { mutableStateOf(false) }
            var showAiAdvisorSheet by remember { mutableStateOf(false) }

            if (activeTab != StockoraTab.DASHBOARD) {
                BackHandler { activeTab = StockoraTab.DASHBOARD }
            }

            when (val state = uiState) {
                is UiState.Loading -> {
                    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator()
                                Text("Loading STOCKORA workspace...", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }

                is UiState.Error -> {
                    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            EmptyStateView(
                                title = "Workspace Connection Issue",
                                hint = state.message,
                                actionLabel = localizedStrings.signOut,
                                onAction = { signOut(credentialManager, scope) }
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    val data = state.data
                    if (data.activeCompany == null) {
                        Scaffold(
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets.safeDrawing
                        ) { padding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    modifier = Modifier.widthIn(max = 520.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    StockoraBrandBadge()
                                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "Google Sign-In Verified • No Company Workspace Yet",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = "Signed in as ${currentUserEmail ?: currentUserDisplayName}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "User ID for admin invites: $currentUserId",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    EmptyStateView(
                                        title = "Launch Your First Company Workspace",
                                        hint = "Create an isolated multi-tenant workspace now, or share your User ID above with a Company Admin to join an existing workspace.",
                                        actionLabel = localizedStrings.createWorkspace,
                                        onAction = { showCreateWorkspaceDialog = true }
                                    )
                                    TextButton(
                                        onClick = { signOut(credentialManager, scope) }
                                    ) {
                                        Text(localizedStrings.signOut)
                                    }
                                }
                            }
                        }
                    } else if (data.activeMember != null && !data.activeMember!!.active && data.activeCompany.ownerId != currentUserId) {
                        Scaffold(
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets.safeDrawing
                        ) { padding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    modifier = Modifier.widthIn(max = 520.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    StockoraBrandBadge()
                                    EmptyStateView(
                                        title = "Workspace Access Pending or Inactive",
                                        hint = "Your membership in ${data.activeCompany.name} is currently inactive. Contact your Company Admin or launch a new workspace.",
                                        actionLabel = localizedStrings.createWorkspace,
                                        onAction = { showCreateWorkspaceDialog = true }
                                    )
                                    TextButton(onClick = { signOut(credentialManager, scope) }) {
                                        Text(localizedStrings.signOut)
                                    }
                                }
                            }
                        }
                    } else {
                        AdaptiveSaasScaffold(
                            activeTab = activeTab,
                            onTabSelected = { activeTab = it },
                            unreadAlerts = data.unreadNotificationsCount,
                            snackbarHostState = snackbarHostState
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Box(modifier = Modifier.widthIn(max = 1100.dp).fillMaxSize()) {
                                    when (activeTab) {
                                        StockoraTab.DASHBOARD -> DashboardScreen(
                                            snapshot = data,
                                            isNetworkOnline = viewModel.isNetworkOnline(),
                                            onSwitchCompany = { viewModel.switchCompany(it) },
                                            onOpenCreateCompany = { showCreateWorkspaceDialog = true },
                                            onNavigateToInventory = { activeTab = StockoraTab.INVENTORY },
                                            onNavigateToOperations = { txType ->
                                                pendingTxType = txType
                                                activeTab = StockoraTab.OPERATIONS
                                            },
                                            onNavigateToReports = { activeTab = StockoraTab.REPORTS },
                                            onSyncNow = { viewModel.syncOfflineQueue(data.activeCompany) },
                                            onDismissQueueItem = { viewModel.dismissOfflineQueueItem(it) },
                                            onMarkNotificationRead = { viewModel.markNotificationRead(data.activeCompany.id, it) },
                                            onSaveDashboardWidgets = { widgets ->
                                                viewModel.updatePersonalPreferences(dashboardWidgets = widgets)
                                            },
                                            onOpenAiAdvisor = { showAiAdvisorSheet = true }
                                        )

                                        StockoraTab.INVENTORY -> InventoryScreen(
                                            snapshot = data,
                                            onSaveProduct = { viewModel.saveProduct(data.activeCompany, it) },
                                            onDeleteProduct = { viewModel.deleteProduct(data.activeCompany, it) },
                                            onSaveCategory = { viewModel.saveCategory(data.activeCompany, it) },
                                            onSaveLocation = { viewModel.saveLocation(data.activeCompany, it) }
                                        )

                                        StockoraTab.OPERATIONS -> OperationsScreen(
                                            snapshot = data,
                                            initialTransactionType = pendingTxType,
                                            onClearInitialType = { pendingTxType = null },
                                            onSubmitTransaction = { viewModel.submitTransaction(data.activeCompany, it) },
                                            onApproveTransaction = { tx, status ->
                                                viewModel.approveTransaction(data.activeCompany, tx, status)
                                            },
                                            onSaveParty = { viewModel.saveParty(data.activeCompany, it) },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraTab.REPORTS -> ReportsScreen(
                                            snapshot = data,
                                            onShowMessage = { viewModel.showBanner(it) },
                                            onOpenAiAdvisor = { showAiAdvisorSheet = true }
                                        )

                                        StockoraTab.WORKSPACE -> WorkspaceSettingsScreen(
                                            snapshot = data,
                                            isSuperAdmin = isSuperAdmin,
                                            selectedLanguage = activeLanguage,
                                            selectedTheme = themeMode,
                                            onLanguageChange = { lang ->
                                                viewModel.updatePersonalPreferences(languageCode = lang.code)
                                            },
                                            onThemeChange = { mode ->
                                                viewModel.updatePersonalPreferences(themeMode = mode)
                                            },
                                            onSaveCompanyCustomization = { updated ->
                                                viewModel.updateCompanyCustomization(updated)
                                            },
                                            onSaveMember = { member ->
                                                viewModel.saveMember(data.activeCompany, member)
                                            },
                                            onUpdateTenantAdmin = { cid, st, pl ->
                                                viewModel.updateTenantAdminStatus(cid, st, pl)
                                            },
                                            onOpenCreateWorkspace = { showCreateWorkspaceDialog = true },
                                            onSignOut = { signOut(credentialManager, scope) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (showCreateWorkspaceDialog) {
                        CreateWorkspaceDialog(
                            isDismissible = data.activeCompany != null,
                            defaultLanguageCode = activeLanguage.code,
                            isBusy = isBusy,
                            onDismiss = { showCreateWorkspaceDialog = false },
                            onCreate = { name, industry, cur, tax, lang, tag, vat, color, mods ->
                                showCreateWorkspaceDialog = false
                                viewModel.createCompany(name, industry, cur, tax, lang, tag, vat, color, mods)
                            }
                        )
                    }

                    if (showAiAdvisorSheet && data.activeCompany != null) {
                        StockoraAiAdvisorSheet(
                            snapshot = data,
                            aiViewModel = aiViewModel,
                            onDismiss = { showAiAdvisorSheet = false }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdaptiveSaasScaffold(
    activeTab: StockoraTab,
    onTabSelected: (StockoraTab) -> Unit,
    unreadAlerts: Int,
    snackbarHostState: SnackbarHostState,
    content: @Composable (PaddingValues) -> Unit
) {
    val strings = LocalStockoraStrings.current
    val navItems = remember(strings) {
        listOf(
            Triple(StockoraTab.DASHBOARD, strings.navDashboard, Icons.Default.Dashboard),
            Triple(StockoraTab.INVENTORY, strings.navInventory, Icons.Default.Inventory2),
            Triple(StockoraTab.OPERATIONS, strings.navOperations, Icons.Default.PointOfSale),
            Triple(StockoraTab.REPORTS, strings.navReports, Icons.Default.Assessment),
            Triple(StockoraTab.WORKSPACE, strings.navWorkspace, Icons.Default.Tune)
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        if (useRail) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing
            ) { padding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    NavigationRail(
                        header = {
                            StockoraBrandBadge(compact = true, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    ) {
                        navItems.forEach { (tab, label, icon) ->
                            NavigationRailItem(
                                selected = activeTab == tab,
                                onClick = { onTabSelected(tab) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab == StockoraTab.DASHBOARD && unreadAlerts > 0) {
                                                Badge { Text("$unreadAlerts") }
                                            }
                                        }
                                    ) {
                                        Icon(icon, contentDescription = label)
                                    }
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                    VerticalDivider()
                    Box(modifier = Modifier.weight(1f)) {
                        content(PaddingValues(0.dp))
                    }
                }
            }
        } else {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        navItems.forEach { (tab, label, icon) ->
                            NavigationBarItem(
                                selected = activeTab == tab,
                                onClick = { onTabSelected(tab) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab == StockoraTab.DASHBOARD && unreadAlerts > 0) {
                                                Badge { Text("$unreadAlerts") }
                                            }
                                        }
                                    ) {
                                        Icon(icon, contentDescription = label)
                                    }
                                },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_bar_${tab.name.lowercase()}")
                            )
                        }
                    }
                },
                content = content
            )
        }
    }
}
