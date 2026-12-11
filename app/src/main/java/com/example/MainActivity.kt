package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.core.i18n.LocalStockoraStrings
import com.example.core.i18n.StockoraLocalization
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import com.example.data.local.StockoraDatabase
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.data.remote.StockoraOperationsRepository
import com.example.data.remote.StockoraRepository
import com.example.data.remote.StockoraSaasAdminRepository
import com.example.data.sync.StockoraSyncScheduler
import com.example.domain.logic.LocationTransferDirection
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import com.example.domain.model.TransactionType
import com.example.ui.auth.PinSessionStore
import com.example.ui.auth.configureAppCheck
import com.example.ui.auth.signOut
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SmartTransferDialog
import com.example.ui.components.StockoraBrandBadge
import com.example.ui.screens.*
import com.example.ui.theme.IndigoBlue
import com.example.ui.theme.RoyalDarkBg
import com.example.ui.theme.RoyalLightBg
import com.example.ui.theme.RoyalLightTextPrimary
import com.example.ui.theme.RoyalNavy
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.StatusError
import com.example.ui.theme.StockoraTheme
import com.example.ui.theme.ThemePreferenceStore
import com.example.ui.theme.isStockoraLightTheme
import com.example.ui.theme.stockoraAccentSubtextColor
import com.example.ui.viewmodel.StockoraAiViewModel
import com.example.ui.viewmodel.StockoraSaasViewModel
import com.example.ui.viewmodel.StockoraViewModel
import com.example.ui.viewmodel.UiState
import com.example.ui.viewmodel.WorkspaceSnapshot
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay

enum class StockoraTab {
    DASHBOARD,
    INVENTORY,
    OPERATIONS,
    REPORTS,
    WORKSPACE
}

enum class StockoraSubRoute {
    PURCHASE_COMPANIES,
    SMART_PURCHASE,
    SMART_SCAN,
    DUTY_PUNCH,
    ATTENDANCE_DASHBOARD,
    STAFF_MASTER,
    VEHICLES,
    CUSTOMERS,
    SALES_BILLING,
    DELIVERIES,
    ACCOUNTS_EXPENSES,
    SYNC_MONITOR,
    DEVICES_SUBSCRIPTIONS,
    DRIVE_BACKUP
}

private sealed interface StartupDependenciesResult {
    data class Ready(
        val auth: FirebaseAuth,
        val db: FirebaseFirestore,
        val database: StockoraDatabase,
        val coreRepo: StockoraRepository,
        val opsRepo: StockoraOperationsRepository,
        val entRepo: StockoraEnterpriseRepository,
        val saasRepo: StockoraSaasAdminRepository
    ) : StartupDependenciesResult

    data class Failed(val message: String) : StartupDependenciesResult
}

private fun safeResolveFirebaseAuth(context: android.content.Context): FirebaseAuth? {
    return try {
        val app = if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) {
            com.google.firebase.FirebaseApp.initializeApp(context)
        } else {
            runCatching { com.google.firebase.FirebaseApp.getInstance() }.getOrNull()
        }
        if (app == null) null else Firebase.auth
    } catch (t: Throwable) {
        StockoraDiagnostics.recordError(
            "StartupAuth",
            "Firebase Auth initialization failed (${t::class.java.simpleName}): ${t.localizedMessage ?: "unknown"}",
            t
        )
        null
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { StockoraDiagnostics.init(this) }
        configureAppCheck(this, intent)
        val initialThemeMode = ThemePreferenceStore.getThemeMode(this)
        val initialDark = ThemePreferenceStore.resolveDarkTheme(this, initialThemeMode)
        val initialBarColor = if (initialDark) RoyalDarkBg.toArgb() else RoyalLightBg.toArgb()
        val lightScrim = RoyalNavy.toArgb()
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = if (initialDark) {
                    SystemBarStyle.dark(initialBarColor)
                } else {
                    SystemBarStyle.light(initialBarColor, lightScrim)
                },
                navigationBarStyle = if (initialDark) {
                    SystemBarStyle.dark(initialBarColor)
                } else {
                    SystemBarStyle.light(initialBarColor, lightScrim)
                }
            )
        }
        setContent {
            StockoraRootApp()
        }
    }
}

@Composable
fun StockoraRootApp() {
    val context = LocalContext.current
    val firebaseAuth = remember(context) { safeResolveFirebaseAuth(context) }
    val savedThemeMode by ThemePreferenceStore.observeThemeMode(context).collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val useDarkTheme = when (savedThemeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }

    LaunchedEffect(useDarkTheme) {
        val activity = context as? ComponentActivity ?: return@LaunchedEffect
        val barColor = if (useDarkTheme) RoyalDarkBg.toArgb() else RoyalLightBg.toArgb()
        val lightScrim = RoyalLightTextPrimary.toArgb()
        runCatching {
            activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(barColor))
            activity.enableEdgeToEdge(
                statusBarStyle = if (useDarkTheme) {
                    SystemBarStyle.dark(barColor)
                } else {
                    SystemBarStyle.light(barColor, lightScrim)
                },
                navigationBarStyle = if (useDarkTheme) {
                    SystemBarStyle.dark(barColor)
                } else {
                    SystemBarStyle.light(barColor, lightScrim)
                }
            )
        }
    }

    val rootScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showSplash by remember { mutableStateOf(true) }
    var sessionNotice by remember { mutableStateOf<String?>(null) }
    var currentUser by remember(firebaseAuth) {
        mutableStateOf<FirebaseUser?>(runCatching { firebaseAuth?.currentUser }.getOrNull())
    }
    var preAuthLanguage by remember { mutableStateOf(AppLanguage.EN) }

    if (firebaseAuth != null) {
        DisposableEffect(firebaseAuth) {
            val listener = FirebaseAuth.AuthStateListener { auth ->
                currentUser = runCatching { auth.currentUser }.getOrNull()
            }
            runCatching { firebaseAuth.addAuthStateListener(listener) }
            onDispose { runCatching { firebaseAuth.removeAuthStateListener(listener) } }
        }
    }

    LaunchedEffect(currentUser?.uid) {
        val uid = currentUser?.uid ?: return@LaunchedEffect
        while (currentUser?.uid == uid) {
            if (PinSessionStore.isExpired(context, uid)) {
                sessionNotice = "Your PIN session expired. Please sign in again."
                signOut(null, rootScope, context = context)
                break
            }
            delay(60_000L)
        }
    }

    DisposableEffect(lifecycleOwner, currentUser?.uid) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val uid = currentUser?.uid
                if (uid != null && PinSessionStore.isExpired(context, uid)) {
                    sessionNotice = "Your PIN session expired. Please sign in again."
                    signOut(null, rootScope, context = context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showSplash) {
        StockoraTheme(darkTheme = useDarkTheme) {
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
            StockoraTheme(darkTheme = useDarkTheme) {
                AuthScreen(
                    selectedLanguage = preAuthLanguage,
                    onLanguageSelected = { preAuthLanguage = it },
                    sessionNotice = sessionNotice,
                    onAuthSuccess = {
                        sessionNotice = null
                        currentUser = runCatching {
                            (firebaseAuth ?: safeResolveFirebaseAuth(context))?.currentUser
                        }.getOrNull()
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
                fallbackLanguage = preAuthLanguage,
                themeMode = savedThemeMode,
                useDarkTheme = useDarkTheme,
                onPinSessionExpired = { reason -> sessionNotice = reason }
            )
        }
    }
}

@Composable
private fun AuthenticatedWorkspaceShell(
    currentUserId: String,
    currentUserEmail: String?,
    currentUserDisplayName: String,
    fallbackLanguage: AppLanguage,
    themeMode: ThemeMode,
    useDarkTheme: Boolean,
    onPinSessionExpired: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }
    var dependencyRetryNonce by remember { mutableIntStateOf(0) }
    val diagnosticsReport by StockoraDiagnostics.report.collectAsStateWithLifecycle()

    val dependenciesResult = remember(context, currentUserId, dependencyRetryNonce) {
        try {
            val appCtx = context.applicationContext
            val auth = safeResolveFirebaseAuth(context)
                ?: error("Firebase Authentication service is not ready.")
            val databaseId = context.getString(R.string.firestore_database_id)
            val db = FirebaseFirestore.getInstance(databaseId).also {
                StockoraDatabase.configureFirestorePersistence(it)
            }
            val database = StockoraDatabase.getInstance(appCtx)
            val dao = database.stockoraDao()
            StartupDependenciesResult.Ready(
                auth = auth,
                db = db,
                database = database,
                coreRepo = StockoraRepository(db = db, dao = dao, appContext = appCtx, auth = auth),
                opsRepo = StockoraOperationsRepository(db = db, dao = dao, appContext = appCtx, auth = auth),
                entRepo = StockoraEnterpriseRepository(db = db, dao = dao, appContext = appCtx, auth = auth),
                saasRepo = StockoraSaasAdminRepository(db = db, appContext = appCtx, auth = auth)
            )
        } catch (t: Throwable) {
            val msg = "Startup dependency initialization failed (${t::class.java.simpleName}): ${t.localizedMessage ?: "unknown"}"
            StockoraDiagnostics.recordError("StartupInit", msg, t)
            StartupDependenciesResult.Failed(msg)
        }
    }

    if (dependenciesResult is StartupDependenciesResult.Failed) {
        StockoraTheme(darkTheme = useDarkTheme) {
            Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 540.dp)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        StockoraBrandBadge()
                        EmptyStateView(
                            title = "Workspace Startup Recovery",
                            hint = dependenciesResult.message,
                            actionLabel = "Retry Startup",
                            onAction = { dependencyRetryNonce += 1 }
                        )
                        TextButton(onClick = { signOut(credentialManager, scope, context = context) }) {
                            Text("Sign Out")
                        }
                        StartupDiagnosticsLogCard(diagnosticsReport)
                    }
                }
            }
        }
        return
    }

    val readyDeps = dependenciesResult as StartupDependenciesResult.Ready
    val viewModel: StockoraViewModel = viewModel(
        key = "${currentUserId}_$dependencyRetryNonce",
        factory = viewModelFactory {
            initializer {
                StockoraViewModel(
                    repository = readyDeps.coreRepo,
                    currentUserId = currentUserId,
                    currentUserEmail = currentUserEmail,
                    currentUserDisplayName = currentUserDisplayName,
                    opsRepository = readyDeps.opsRepo,
                    enterpriseRepository = readyDeps.entRepo
                )
            }
        }
    )
    val aiViewModel: StockoraAiViewModel = viewModel(key = "ai_$currentUserId")
    val saasViewModel: StockoraSaasViewModel = viewModel(
        key = "saas_${currentUserId}_$dependencyRetryNonce",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                StockoraSaasViewModel(
                    appContext = app,
                    coreRepo = readyDeps.coreRepo,
                    opsRepo = readyDeps.opsRepo,
                    entRepo = readyDeps.entRepo,
                    saasRepo = readyDeps.saasRepo,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isSuperAdmin by viewModel.isSuperAdmin.collectAsStateWithLifecycle()
    val verifiedOperatorMember by viewModel.verifiedOperatorMember.collectAsStateWithLifecycle()

    val saasSnapshot by saasViewModel.saasSnapshot.collectAsStateWithLifecycle()
    val saasBanner by saasViewModel.saasBanner.collectAsStateWithLifecycle()
    val saasBusy by saasViewModel.isBusy.collectAsStateWithLifecycle()
    val appReleaseMetadata by saasViewModel.appReleaseMetadata.collectAsStateWithLifecycle()
    val localBackupFiles by saasViewModel.localBackupFiles.collectAsStateWithLifecycle()
    val driveBackupFiles by saasViewModel.driveBackupFiles.collectAsStateWithLifecycle()
    val pendingRestorePreview by saasViewModel.pendingRestorePreview.collectAsStateWithLifecycle()
    val activeCheckoutSession by saasViewModel.activeCheckoutSession.collectAsStateWithLifecycle()
    val superAdminMetrics by saasViewModel.superAdminMetrics.collectAsStateWithLifecycle()

    val snapshot = (uiState as? UiState.Success)?.data
    val activeCompany = snapshot?.activeCompany
    val profile = snapshot?.userProfile

    LaunchedEffect(currentUserId) {
        StockoraSyncScheduler.schedulePeriodicSync(context)
    }
    LaunchedEffect(activeCompany?.id) {
        saasViewModel.setActiveCompany(activeCompany, currentUserDisplayName)
    }

    val activeLanguage = AppLanguage.fromCode(
        profile?.languageCode ?: activeCompany?.languageCode ?: fallbackLanguage.code
    )
    LaunchedEffect(profile?.themeMode) {
        ThemePreferenceStore.syncFromRemoteProfileIfUnset(context, profile?.themeMode)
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
            LaunchedEffect(saasBanner) {
                saasBanner?.let { msg ->
                    snackbarHostState.showSnackbar(msg)
                    saasViewModel.clearBanner()
                }
            }

            var activeTab by remember { mutableStateOf(StockoraTab.DASHBOARD) }
            var activeSubRoute by remember { mutableStateOf<StockoraSubRoute?>(null) }
            var pendingSaasTab by remember { mutableIntStateOf(1) }
            var pendingTxType by remember { mutableStateOf<TransactionType?>(null) }
            var showCreateWorkspaceDialog by remember { mutableStateOf(false) }
            var showAiAdvisorSheet by remember { mutableStateOf(false) }
            var showStaffPinSwitcherDialog by remember { mutableStateOf(false) }
            var smartTransferInitialDir by remember { mutableStateOf<LocationTransferDirection?>(null) }

            if (activeSubRoute != null) {
                BackHandler { activeSubRoute = null }
            } else if (activeTab != StockoraTab.DASHBOARD) {
                BackHandler { activeTab = StockoraTab.DASHBOARD }
            }

            when (val state = uiState) {
                is UiState.Loading -> {
                    var elapsedSeconds by remember { mutableIntStateOf(0) }
                    var showStartupLogs by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            delay(1000L)
                            elapsedSeconds += 1
                        }
                    }
                    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 520.dp)
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                StockoraBrandBadge()
                                CircularProgressIndicator(color = IndigoBlue)
                                Text(
                                    text = diagnosticsReport.stage.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = diagnosticsReport.stageDetail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (elapsedSeconds >= 2) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Button(
                                            onClick = { viewModel.retryWorkspaceSync() },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = IndigoBlue,
                                                contentColor = androidx.compose.ui.graphics.Color.White
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .testTag("loading_retry_button")
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Retry", fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.continueOffline() },
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .testTag("loading_continue_offline_button")
                                        ) {
                                            Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Open Offline")
                                        }
                                    }
                                    TextButton(onClick = { showStartupLogs = !showStartupLogs }) {
                                        Text(if (showStartupLogs) "Hide Startup Diagnostics" else "Show Startup Diagnostics (${diagnosticsReport.logs.size})")
                                    }
                                    if (showStartupLogs) {
                                        StartupDiagnosticsLogCard(diagnosticsReport)
                                    }
                                }
                            }
                        }
                    }
                }

                is UiState.Error -> {
                    var showDiagnostics by remember { mutableStateOf(diagnosticsReport.lastFatalCrash != null) }
                    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 540.dp)
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                StockoraBrandBadge()
                                EmptyStateView(
                                    title = if (isOnline) "Workspace Connection Issue" else "Offline Mode — Local Recovery",
                                    hint = state.message,
                                    actionLabel = "Retry Connection",
                                    onAction = { viewModel.retryWorkspaceSync() }
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = { viewModel.continueOffline() },
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("error_continue_offline_button")
                                    ) {
                                        Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Continue Offline")
                                    }
                                    TextButton(
                                        onClick = { signOut(credentialManager, scope, context = context) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("error_sign_out_button")
                                    ) {
                                        Text(localizedStrings.signOut)
                                    }
                                }
                                TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                                    Text(
                                        text = if (showDiagnostics) "Hide Startup Diagnostics" else "View Startup Diagnostics (${diagnosticsReport.logs.size})",
                                        color = stockoraAccentSubtextColor()
                                    )
                                }
                                if (showDiagnostics) {
                                    StartupDiagnosticsLogCard(diagnosticsReport)
                                }
                            }
                        }
                    }
                }

                is UiState.Success -> {
                    val data = state.data
                    val activeMember = data.activeMember
                    LaunchedEffect(
                        activeMember?.active,
                        activeMember?.accountStatus,
                        activeMember?.softDeleted,
                        activeMember?.activeSessionId,
                        activeMember?.sessionExpiresAtEpochMs
                    ) {
                        if (PinSessionStore.hasPinSession(context, currentUserId) && activeMember != null) {
                            val sid = activeMember.activeSessionId.orEmpty()
                            val revoked = sid == "" || sid.startsWith("revoked_")
                            val expired = activeMember.sessionExpiresAtEpochMs?.let {
                                System.currentTimeMillis() > it
                            } == true
                            val deleted = activeMember.softDeleted ||
                                com.example.domain.model.StaffAccountStatus.fromRaw(activeMember.accountStatus) == com.example.domain.model.StaffAccountStatus.DELETED
                            val deactivated = !activeMember.active ||
                                com.example.domain.model.StaffAccountStatus.fromRaw(activeMember.accountStatus) != com.example.domain.model.StaffAccountStatus.ACTIVE
                            if (deleted || deactivated) {
                                onPinSessionExpired("Your account has been deactivated or removed. Contact your Company Admin.")
                                signOut(credentialManager, scope, context = context)
                            } else if (revoked || expired) {
                                onPinSessionExpired("Your session expired or was revoked by an Administrator.")
                                signOut(credentialManager, scope, context = context)
                            }
                        }
                    }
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
                                        onClick = { signOut(credentialManager, scope, context = context) }
                                    ) {
                                        Text(localizedStrings.signOut)
                                    }
                                }
                            }
                        }
                    } else if (activeMember != null && !activeMember.isCurrentlyActive() && data.activeCompany.ownerId != currentUserId) {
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
                                    TextButton(onClick = { signOut(credentialManager, scope, context = context) }) {
                                        Text(localizedStrings.signOut)
                                    }
                                }
                            }
                        }
                    } else {
                        AdaptiveSaasScaffold(
                            activeTab = activeTab,
                            onTabSelected = {
                                activeSubRoute = null
                                activeTab = it
                            },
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
                                    AnimatedContent(
                                        targetState = activeSubRoute to activeTab,
                                        transitionSpec = {
                                            fadeIn(animationSpec = tween(190)) togetherWith
                                                fadeOut(animationSpec = tween(140))
                                        },
                                        label = "stockora_route_transition"
                                    ) { (subRoute, currentTab) ->
                                        when (subRoute) {
                                        StockoraSubRoute.PURCHASE_COMPANIES -> PurchaseCompaniesScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveSupplier = {
                                                viewModel.saveSupplier(data.activeCompany, it, data.suppliers)
                                            },
                                            onRecordPayment = { supId, poId, amt, notes ->
                                                viewModel.recordSupplierPayment(data.activeCompany, supId, poId, amt, notes)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.SMART_PURCHASE -> SmartPurchaseScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveOrReceivePo = { po, allowNeg, reason ->
                                                viewModel.saveOrReceivePurchaseOrder(
                                                    data.activeCompany,
                                                    po,
                                                    data.purchaseOrders,
                                                    allowNeg,
                                                    reason
                                                )
                                            },
                                            onRecordSupplierPayment = { supId, poId, amt, notes ->
                                                viewModel.recordSupplierPayment(data.activeCompany, supId, poId, amt, notes)
                                            },
                                            onOpenPurchaseCompanies = {
                                                activeSubRoute = StockoraSubRoute.PURCHASE_COMPANIES
                                            }
                                        )

                                        StockoraSubRoute.SMART_SCAN -> SmartScanScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onRecordStockMovement = { product, mvType, qtyDelta, fromLoc, toLoc, item, allowNeg, negReason, notes ->
                                                viewModel.recordSmartScanStockMovement(
                                                    company = data.activeCompany,
                                                    product = product,
                                                    movementType = mvType,
                                                    qtyDelta = qtyDelta,
                                                    fromLocationId = fromLoc,
                                                    toLocationId = toLoc,
                                                    trackedItem = item,
                                                    allowNegativeOverride = allowNeg,
                                                    negativeOverrideReason = negReason,
                                                    notes = notes
                                                )
                                            },
                                            onRegisterTrackedItem = { item ->
                                                viewModel.registerTrackedItem(data.activeCompany, item, data.trackedItems)
                                            },
                                            onTransitionItemStatus = { item, status, locId, locName, vehicleId, notes ->
                                                viewModel.transitionTrackedItemStatus(
                                                    data.activeCompany, item, status, locId, locName, vehicleId, notes
                                                )
                                            },
                                            onReplaceItemQr = { item, newQr, reason ->
                                                viewModel.replaceTrackedItemQr(
                                                    data.activeCompany, item, newQr, reason, data.trackedItems
                                                )
                                            },
                                            onSubmitCycleCount = { product, counted, locId, locName, reason ->
                                                viewModel.submitStockVerification(
                                                    data.activeCompany, product, counted, locId, locName, reason
                                                )
                                            },
                                            onApproveCycleCount = { ver, approve ->
                                                viewModel.approveOrRejectStockVerification(data.activeCompany, ver, approve)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.DUTY_PUNCH -> DutyPunchScreen(
                                            snapshot = data,
                                            currentUserId = currentUserId,
                                            currentUserDisplayName = currentUserDisplayName,
                                            onBack = { activeSubRoute = null },
                                            onSubmitPunch = { viewModel.submitDutyPunch(data.activeCompany, it) },
                                            onOpenAttendanceDashboard = {
                                                activeSubRoute = StockoraSubRoute.ATTENDANCE_DASHBOARD
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.ATTENDANCE_DASHBOARD -> if (!data.canAccessAdminSettings && !data.isViewOnlyUser) {
                                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                                EmptyStateView(
                                                    title = "Admin / Supervisor Access Required",
                                                    hint = "Staff accounts can use Duty Punch for attendance, while Attendance Admin Analytics is restricted.",
                                                    actionLabel = "Back",
                                                    onAction = { activeSubRoute = null }
                                                )
                                            }
                                        } else {
                                            AttendanceDashboardScreen(
                                                snapshot = data,
                                                onBack = { activeSubRoute = null },
                                                onSaveShift = { viewModel.saveShiftConfig(data.activeCompany, it) },
                                                onSavePolicy = { viewModel.saveAttendancePolicy(data.activeCompany, it) },
                                                onCorrectPunch = { punch, epoch, type, reason ->
                                                    viewModel.correctAttendancePunch(
                                                        data.activeCompany, punch, epoch, type, reason
                                                    )
                                                },
                                                onShowMessage = { viewModel.showBanner(it) }
                                            )
                                        }

                                        StockoraSubRoute.STAFF_MASTER -> StaffMasterScreen(
                                            snapshot = data,
                                            verifiedOperatorMember = verifiedOperatorMember,
                                            onBack = { activeSubRoute = null },
                                            onSaveStaff = { member, rawPin, forcePinChange, rawPassword, forcePasswordChange ->
                                                viewModel.saveStaffMember(
                                                    data.activeCompany,
                                                    member,
                                                    data.members,
                                                    rawPin,
                                                    forcePinChange,
                                                    rawPassword,
                                                    forcePasswordChange
                                                )
                                            },
                                            onUnlockOrRevokeSession = { member, unlockPin, revokeSession ->
                                                viewModel.unlockOrRevokeStaffSession(
                                                    data.activeCompany,
                                                    member,
                                                    unlockPin,
                                                    revokeSession
                                                )
                                            },
                                            onToggleMemberStatus = { member, makeActive ->
                                                viewModel.toggleMemberActiveStatus(data.activeCompany, member, makeActive, data.members)
                                            },
                                            onMigrateLegacyIds = {
                                                viewModel.migrateLegacyEmployeeIds(data.activeCompany, data.members)
                                            },
                                            onVerifyPinSession = { member, pin, cb ->
                                                viewModel.verifyStaffPinSession(data.activeCompany, member, pin, cb)
                                            },
                                            onClearVerifiedOperator = { viewModel.clearVerifiedOperator() },
                                            onChangeOwnPin = { member, curPin, newPin ->
                                                viewModel.changeOwnPin(data.activeCompany, member, curPin, newPin)
                                            },
                                            onSetOrResetPassword = { member, rawPassword, forceChange ->
                                                viewModel.setOrResetMemberPassword(data.activeCompany, member, rawPassword, forceChange)
                                            },
                                            onChangeOwnPassword = { member, curPassword, newPassword ->
                                                viewModel.changeOwnPassword(data.activeCompany, member, curPassword, newPassword)
                                            },
                                            onDeleteMember = { member ->
                                                viewModel.softDeleteMember(data.activeCompany, member, data.members)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.VEHICLES -> VehiclesScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveVehicle = { v ->
                                                viewModel.saveVehicle(data.activeCompany, v, data.vehicles)
                                            },
                                            onAssignDriver = { v, staff, role, shift, notes, replace ->
                                                viewModel.assignStaffToVehicle(
                                                    data.activeCompany,
                                                    v,
                                                    staff,
                                                    role,
                                                    shift,
                                                    notes,
                                                    data.vehicleAssignments,
                                                    replace
                                                )
                                            },
                                            onTransferStock = { dir, prod, qty, srcV, dstV, locId, notes ->
                                                viewModel.transferVehicleStock(
                                                    data.activeCompany, dir, prod, qty, srcV, dstV, locId, notes
                                                )
                                            },
                                            onRecordMaintenance = { v, maint, alsoExp, acc ->
                                                viewModel.recordVehicleMaintenance(
                                                    data.activeCompany, v, maint, alsoExp, acc
                                                )
                                            },
                                            onOpenSmartTransfer = {
                                                smartTransferInitialDir = LocationTransferDirection.WAREHOUSE_TO_VEHICLE
                                            }
                                        )

                                        StockoraSubRoute.CUSTOMERS -> CustomersScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveCustomer = { c ->
                                                viewModel.saveCustomer(data.activeCompany, c, data.customers)
                                            },
                                            onOpenSalesBilling = { activeSubRoute = StockoraSubRoute.SALES_BILLING },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.SALES_BILLING -> SalesBillingScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveOrFinalizeOrder = { order ->
                                                viewModel.saveOrFinalizeSalesOrder(
                                                    data.activeCompany, order, data.salesOrders
                                                )
                                            },
                                            onRecordPayment = { payment ->
                                                viewModel.recordCustomerPayment(data.activeCompany, payment)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.DELIVERIES -> DeliveriesScreen(
                                            snapshot = data,
                                            currentUserId = currentUserId,
                                            onBack = { activeSubRoute = null },
                                            onSaveDelivery = { d ->
                                                viewModel.saveDelivery(data.activeCompany, d, data.deliveries)
                                            },
                                            onUpdateProgressAndPod = { del, status, items, qr, reason, sig, photo, lat, lng, consent, notes ->
                                                viewModel.updateDeliveryProgressAndPod(
                                                    data.activeCompany, del, status, items, qr, reason, sig, photo, lat, lng, consent, notes
                                                )
                                            },
                                            onRecordEmptyReturn = { del, emptyMap ->
                                                viewModel.recordDeliveryEmptyReturn(data.activeCompany, del, emptyMap)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.ACCOUNTS_EXPENSES -> AccountsExpensesScreen(
                                            snapshot = data,
                                            onBack = { activeSubRoute = null },
                                            onSaveAccount = { acc ->
                                                viewModel.saveFinanceAccount(data.activeCompany, acc)
                                            },
                                            onRecordEntry = { entry ->
                                                viewModel.recordFinancialEntry(data.activeCompany, entry)
                                            },
                                            onApproveOrRejectEntry = { entry, approve ->
                                                viewModel.approveOrRejectFinancialEntry(data.activeCompany, entry, approve)
                                            },
                                            onReverseEntry = { orig, reason ->
                                                viewModel.reverseFinancialEntry(data.activeCompany, orig, reason)
                                            },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )

                                        StockoraSubRoute.SYNC_MONITOR -> SyncMonitorScreen(
                                            snapshot = data,
                                            saasSnapshot = saasSnapshot,
                                            isNetworkOnline = isOnline,
                                            isBusy = isBusy || saasBusy,
                                            onBack = { activeSubRoute = null },
                                            onSyncNow = { viewModel.syncOfflineQueue(data.activeCompany, data.deliveries) },
                                            onRetryFailed = { saasViewModel.retryFailedSync(data.activeCompany, currentUserDisplayName) },
                                            onDismissQueueItem = { viewModel.dismissOfflineQueueItem(it) },
                                            onRetryWorkspaceConnection = { viewModel.retryWorkspaceSync() }
                                        )

                                        StockoraSubRoute.DEVICES_SUBSCRIPTIONS -> if (!data.canAccessAdminSettings && !data.isViewOnlyOwner) {
                                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                                EmptyStateView(
                                                    title = "Admin Access Required",
                                                    hint = "Billing, subscriptions, and device approvals are restricted to Company Administrators.",
                                                    actionLabel = "Back",
                                                    onAction = { activeSubRoute = null }
                                                )
                                            }
                                        } else {
                                            DeviceSubscriptionAdminScreen(
                                            snapshot = data,
                                            saasSnapshot = saasSnapshot,
                                            activeCheckoutSession = activeCheckoutSession,
                                            appReleaseMetadata = appReleaseMetadata,
                                            isBusy = saasBusy,
                                            initialSubTab = pendingSaasTab,
                                            onBack = { activeSubRoute = null },
                                            onUpdateDeviceStatus = { dev, st ->
                                                saasViewModel.updateDeviceStatus(data.activeCompany, dev, st, currentUserDisplayName)
                                            },
                                            onActivateFreeTrial = {
                                                saasViewModel.activateFreeTrial(data.activeCompany, currentUserDisplayName)
                                            },
                                            onStartCheckout = { req ->
                                                saasViewModel.startSecureCheckout(
                                                    company = data.activeCompany,
                                                    plan = req.plan,
                                                    actorName = currentUserDisplayName,
                                                    paymentProvider = req.paymentProvider,
                                                    promoCode = req.promoCode,
                                                    billingName = req.billingName,
                                                    billingAddress = req.billingAddress,
                                                    customerTaxId = req.customerTaxId
                                                ) { checkoutUrl ->
                                                    runCatching {
                                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(checkoutUrl)).apply {
                                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        }
                                                        context.startActivity(intent)
                                                    }.onFailure {
                                                        viewModel.showBanner("Complete payment in browser: $checkoutUrl")
                                                    }
                                                }
                                            },
                                            onVerifyPayment = { sessionId ->
                                                saasViewModel.verifyCheckoutPayment(data.activeCompany, sessionId, currentUserDisplayName)
                                            },
                                            onCancelCheckout = { sessionId ->
                                                saasViewModel.cancelPendingCheckoutSession(data.activeCompany, sessionId)
                                            },
                                            onCancelAutoRenew = { sub ->
                                                saasViewModel.cancelRecurringAutoRenew(data.activeCompany, sub, currentUserDisplayName)
                                            },
                                            onCheckRenewalReminders = {
                                                saasViewModel.checkRenewalReminders(data.activeCompany)
                                            },
                                            onGrantSupportAccess = { uid, email, reason, hours ->
                                                saasViewModel.grantSupportAccess(data.activeCompany, uid, email, reason, hours, currentUserDisplayName)
                                            },
                                            onRevokeSupportAccess = { grant ->
                                                saasViewModel.revokeSupportAccess(data.activeCompany, grant, currentUserDisplayName)
                                            },
                                            onSaveCustomDomain = { host ->
                                                saasViewModel.saveCustomDomain(data.activeCompany, host, currentUserDisplayName)
                                            },
                                            onVerifyCustomDomain = { domId ->
                                                saasViewModel.verifyCustomDomain(data.activeCompany, domId, currentUserDisplayName)
                                            },
                                            onRemoveCustomDomain = { dom ->
                                                saasViewModel.removeCustomDomain(data.activeCompany, dom, currentUserDisplayName)
                                            },
                                            onPostAnnouncement = { title, body, cat, prio ->
                                                saasViewModel.postAnnouncement(data.activeCompany, title, body, cat, prio, currentUserDisplayName)
                                            },
                                            onCheckAppUpdates = { saasViewModel.checkAppUpdates() },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )
                                        }

                                        StockoraSubRoute.DRIVE_BACKUP -> if (!data.canAccessAdminSettings && !data.isViewOnlyOwner) {
                                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                                EmptyStateView(
                                                    title = "Admin Access Required",
                                                    hint = "Encrypted Drive backups are restricted to Company Administrators.",
                                                    actionLabel = "Back",
                                                    onAction = { activeSubRoute = null }
                                                )
                                            }
                                        } else {
                                            DriveBackupScreen(
                                            snapshot = data,
                                            saasSnapshot = saasSnapshot,
                                            localBackupFiles = localBackupFiles,
                                            driveBackupFiles = driveBackupFiles,
                                            pendingRestorePreview = pendingRestorePreview,
                                            isBusy = saasBusy,
                                            onBack = { activeSubRoute = null },
                                            onCreateLocalBackup = { pass, sched ->
                                                saasViewModel.createEncryptedLocalBackup(data, pass, sched, currentUserDisplayName)
                                            },
                                            onUploadDriveBackup = { pass, token, sched ->
                                                saasViewModel.uploadEncryptedBackupToDrive(data, pass, token, sched, currentUserDisplayName)
                                            },
                                            onRefreshDriveList = { token -> saasViewModel.refreshDriveBackups(token) },
                                            onInspectDriveBackup = { token, fileId, pass ->
                                                saasViewModel.inspectDriveBackup(token, fileId, pass)
                                            },
                                            onInspectBytesForRestore = { bytes, pass ->
                                                saasViewModel.inspectBackupBytes(bytes, pass)
                                            },
                                            onConfirmRestore = { summary ->
                                                saasViewModel.executeNonDestructiveRestore(
                                                    company = data.activeCompany,
                                                    summary = summary,
                                                    existingSuppliers = data.suppliers,
                                                    existingCustomers = data.customers,
                                                    existingVehicles = data.vehicles,
                                                    actorName = currentUserDisplayName
                                                )
                                            },
                                            onDismissRestorePreview = { saasViewModel.clearRestorePreview() },
                                            onShowMessage = { viewModel.showBanner(it) }
                                        )
                                        }

                                        null -> when (currentTab) {
                                            StockoraTab.DASHBOARD -> DashboardScreen(
                                                snapshot = data,
                                                isNetworkOnline = isOnline,
                                                onSwitchCompany = { viewModel.switchCompany(it) },
                                                onOpenCreateCompany = { showCreateWorkspaceDialog = true },
                                                onNavigateToInventory = { activeTab = StockoraTab.INVENTORY },
                                                onNavigateToOperations = { txType ->
                                                    pendingTxType = txType
                                                    activeTab = StockoraTab.OPERATIONS
                                                },
                                                onNavigateToReports = { activeTab = StockoraTab.REPORTS },
                                                onSyncNow = { viewModel.syncOfflineQueue(data.activeCompany, data.deliveries) },
                                                onRetrySync = { viewModel.retryWorkspaceSync() },
                                                onDismissQueueItem = { viewModel.dismissOfflineQueueItem(it) },
                                                onMarkNotificationRead = { viewModel.markNotificationRead(data.activeCompany.id, it) },
                                                onSaveDashboardWidgets = { widgets ->
                                                    viewModel.updatePersonalPreferences(dashboardWidgets = widgets)
                                                },
                                                onOpenAiAdvisor = { showAiAdvisorSheet = true },
                                                onOpenPurchaseCompanies = { activeSubRoute = StockoraSubRoute.PURCHASE_COMPANIES },
                                                onOpenSmartPurchase = { activeSubRoute = StockoraSubRoute.SMART_PURCHASE },
                                                onOpenSmartScan = { activeSubRoute = StockoraSubRoute.SMART_SCAN },
                                                onOpenDutyPunch = { activeSubRoute = StockoraSubRoute.DUTY_PUNCH },
                                                onOpenAttendanceDashboard = { activeSubRoute = StockoraSubRoute.ATTENDANCE_DASHBOARD },
                                                onOpenStaffMaster = { activeSubRoute = StockoraSubRoute.STAFF_MASTER },
                                                onOpenVehicles = { activeSubRoute = StockoraSubRoute.VEHICLES },
                                                onOpenCustomers = { activeSubRoute = StockoraSubRoute.CUSTOMERS },
                                                onOpenSalesBilling = { activeSubRoute = StockoraSubRoute.SALES_BILLING },
                                                onOpenDeliveries = { activeSubRoute = StockoraSubRoute.DELIVERIES },
                                                onOpenAccountsExpenses = { activeSubRoute = StockoraSubRoute.ACCOUNTS_EXPENSES },
                                                onOpenStaffPinSwitcher = { showStaffPinSwitcherDialog = true },
                                                onOpenSyncMonitor = { activeSubRoute = StockoraSubRoute.SYNC_MONITOR },
                                                onOpenDevicesSubscriptions = {
                                                    pendingSaasTab = 0
                                                    activeSubRoute = StockoraSubRoute.DEVICES_SUBSCRIPTIONS
                                                },
                                                onOpenSubscriptionPlans = {
                                                    pendingSaasTab = 1
                                                    activeSubRoute = StockoraSubRoute.DEVICES_SUBSCRIPTIONS
                                                },
                                                onOpenDriveBackup = { activeSubRoute = StockoraSubRoute.DRIVE_BACKUP },
                                                onOpenSmartTransfer = {
                                                    smartTransferInitialDir = LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE
                                                },
                                                verifiedOperatorMember = verifiedOperatorMember
                                            )

                                            StockoraTab.INVENTORY -> InventoryScreen(
                                                snapshot = data,
                                                onSaveProduct = { viewModel.saveProduct(data.activeCompany, it) },
                                                onDeleteProduct = { viewModel.deleteProduct(data.activeCompany, it) },
                                                onSaveCategory = { viewModel.saveCategory(data.activeCompany, it) },
                                                onSaveLocation = { viewModel.saveLocation(data.activeCompany, it) },
                                                onOpenSmartScan = { activeSubRoute = StockoraSubRoute.SMART_SCAN },
                                                onOpenSmartTransfer = {
                                                    smartTransferInitialDir = LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE
                                                }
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
                                                onShowMessage = { viewModel.showBanner(it) },
                                                onOpenPurchaseCompanies = { activeSubRoute = StockoraSubRoute.PURCHASE_COMPANIES },
                                                onOpenSmartPurchase = { activeSubRoute = StockoraSubRoute.SMART_PURCHASE },
                                                onOpenDutyPunch = { activeSubRoute = StockoraSubRoute.DUTY_PUNCH },
                                                onOpenAttendanceDashboard = { activeSubRoute = StockoraSubRoute.ATTENDANCE_DASHBOARD },
                                                onOpenSalesBilling = { activeSubRoute = StockoraSubRoute.SALES_BILLING },
                                                onOpenCustomers = { activeSubRoute = StockoraSubRoute.CUSTOMERS },
                                                onOpenDeliveries = { activeSubRoute = StockoraSubRoute.DELIVERIES },
                                                onOpenVehicles = { activeSubRoute = StockoraSubRoute.VEHICLES },
                                                onOpenAccountsExpenses = { activeSubRoute = StockoraSubRoute.ACCOUNTS_EXPENSES },
                                                onOpenStaffMaster = { activeSubRoute = StockoraSubRoute.STAFF_MASTER },
                                                onOpenSmartTransfer = {
                                                    smartTransferInitialDir = LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE
                                                }
                                            )

                                            StockoraTab.REPORTS -> ReportsScreen(
                                                snapshot = data,
                                                onShowMessage = { viewModel.showBanner(it) },
                                                onOpenAiAdvisor = { showAiAdvisorSheet = true }
                                            )

                                            StockoraTab.WORKSPACE -> WorkspaceSettingsScreen(
                                                snapshot = data,
                                                isSuperAdmin = isSuperAdmin,
                                                superAdminMetrics = superAdminMetrics,
                                                selectedLanguage = activeLanguage,
                                                selectedTheme = themeMode,
                                                onLanguageChange = { lang ->
                                                    viewModel.updatePersonalPreferences(languageCode = lang.code)
                                                },
                                                onThemeChange = { mode ->
                                                    ThemePreferenceStore.setThemeMode(context, mode, explicit = true)
                                                    if (isOnline) {
                                                        viewModel.updatePersonalPreferences(themeMode = mode)
                                                    }
                                                },
                                                onSaveCompanyCustomization = { updated ->
                                                    viewModel.updateCompanyCustomization(updated)
                                                },
                                                onSaveMember = { member ->
                                                    viewModel.saveMember(data.activeCompany, member)
                                                },
                                                onSaveStaffSecurity = { member, rawPin, forcePinChange, rawPassword, forcePasswordChange ->
                                                    viewModel.saveStaffMember(
                                                        data.activeCompany,
                                                        member,
                                                        data.members,
                                                        rawPin,
                                                        forcePinChange,
                                                        rawPassword,
                                                        forcePasswordChange
                                                    )
                                                },
                                                onUnlockOrRevokeSession = { member, unlockPin, revokeSession ->
                                                    viewModel.unlockOrRevokeStaffSession(
                                                        data.activeCompany,
                                                        member,
                                                        unlockPin,
                                                        revokeSession
                                                    )
                                                },
                                                onToggleMemberStatus = { member, makeActive ->
                                                    viewModel.toggleMemberActiveStatus(data.activeCompany, member, makeActive, data.members)
                                                },
                                                onMigrateLegacyIds = {
                                                    viewModel.migrateLegacyEmployeeIds(data.activeCompany, data.members)
                                                },
                                                onChangeOwnPin = { member, curPin, newPin ->
                                                    viewModel.changeOwnPin(data.activeCompany, member, curPin, newPin)
                                                },
                                                onSetOrResetPassword = { member, rawPassword, forceChange ->
                                                    viewModel.setOrResetMemberPassword(data.activeCompany, member, rawPassword, forceChange)
                                                },
                                                onChangeOwnPassword = { member, curPassword, newPassword ->
                                                    viewModel.changeOwnPassword(data.activeCompany, member, curPassword, newPassword)
                                                },
                                                onDeleteMember = { member ->
                                                    viewModel.softDeleteMember(data.activeCompany, member, data.members)
                                                },
                                                onSetMemberPin = { member, rawPin, shiftId, mods ->
                                                    viewModel.setMemberPin(data.activeCompany, member, rawPin, shiftId, mods)
                                                },
                                                onShowMessage = { viewModel.showBanner(it) },
                                                onOpenAttendanceDashboard = {
                                                    activeSubRoute = StockoraSubRoute.ATTENDANCE_DASHBOARD
                                                },
                                                onOpenStaffMaster = {
                                                    activeSubRoute = StockoraSubRoute.STAFF_MASTER
                                                },
                                                onOpenSyncMonitor = {
                                                    activeSubRoute = StockoraSubRoute.SYNC_MONITOR
                                                },
                                                onOpenDevicesSubscriptions = {
                                                    pendingSaasTab = 0
                                                    activeSubRoute = StockoraSubRoute.DEVICES_SUBSCRIPTIONS
                                                },
                                                onOpenSubscriptionPlans = {
                                                    pendingSaasTab = 1
                                                    activeSubRoute = StockoraSubRoute.DEVICES_SUBSCRIPTIONS
                                                },
                                                onOpenDriveBackup = {
                                                    activeSubRoute = StockoraSubRoute.DRIVE_BACKUP
                                                },
                                                onRefreshSuperAdminMetrics = {
                                                    saasViewModel.refreshSuperAdminMetrics(data.superAdminCompanies)
                                                },
                                                onUpdateTenantAdmin = { cid, st, pl ->
                                                    viewModel.updateTenantAdminStatus(cid, st, pl)
                                                },
                                                onOpenCreateWorkspace = { showCreateWorkspaceDialog = true },
                                                onSignOut = { signOut(credentialManager, scope, context = context) }
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }

                    if (showCreateWorkspaceDialog) {
                        val trialEligible = com.example.domain.logic.SubscriptionPricingCalculator.isEligibleForFreeTrial(
                            userProfile = data.userProfile,
                            existingOwnedCompanies = data.companies
                        )
                        CreateWorkspaceDialog(
                            isDismissible = data.activeCompany != null,
                            defaultLanguageCode = activeLanguage.code,
                            isBusy = isBusy,
                            isEligibleForFreeTrial = trialEligible,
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

                    if (showStaffPinSwitcherDialog && data.activeCompany != null) {
                        StaffPinSwitcherDialog(
                            snapshot = data,
                            currentVerifiedMember = verifiedOperatorMember,
                            onDismiss = { showStaffPinSwitcherDialog = false },
                            onVerifyPin = { member, pin, cb ->
                                viewModel.verifyStaffPinSession(data.activeCompany, member, pin, cb)
                            },
                            onClearVerified = { viewModel.clearVerifiedOperator() }
                        )
                    }

                    val meForcePin = data.activeMember?.takeIf { it.forcePinChange && data.activeCompany != null }
                    if (meForcePin != null && data.activeCompany != null) {
                        ForcePinChangeDialog(
                            member = meForcePin,
                            isForced = true,
                            onDismiss = {},
                            onChangePin = { curPin, nextPin ->
                                viewModel.changeOwnPin(data.activeCompany, meForcePin, curPin, nextPin)
                            }
                        )
                    }

                    val meForcePwd = data.activeMember?.takeIf {
                        it.forcePasswordChange && !it.forcePinChange && data.activeCompany != null
                    }
                    if (meForcePwd != null && data.activeCompany != null) {
                        ForcePasswordChangeDialog(
                            member = meForcePwd,
                            isForced = true,
                            onDismiss = {},
                            onChangePassword = { curPwd, nextPwd ->
                                viewModel.changeOwnPassword(data.activeCompany, meForcePwd, curPwd, nextPwd)
                            }
                        )
                    }

                    smartTransferInitialDir?.let { initialDir ->
                        if (data.activeCompany != null) {
                            SmartTransferDialog(
                                company = data.activeCompany,
                                products = data.products,
                                locations = data.locations,
                                vehicles = data.vehicles,
                                warehouseStock = data.warehouseStock,
                                vehicleStock = data.vehicleStock,
                                trackedItems = data.trackedItems,
                                initialDirection = initialDir,
                                onDismiss = { smartTransferInitialDir = null },
                                onConfirmTransfer = { dir, srcId, srcName, dstId, dstName, lines, notes ->
                                    viewModel.executeSmartLocationTransfer(
                                        company = data.activeCompany,
                                        direction = dir,
                                        sourceId = srcId,
                                        sourceName = srcName,
                                        destinationId = dstId,
                                        destinationName = dstName,
                                        lines = lines,
                                        productsById = data.products.associateBy { it.id },
                                        warehouseStock = data.warehouseStock,
                                        vehicleStock = data.vehicleStock,
                                        notes = notes,
                                        onDone = { smartTransferInitialDir = null }
                                    )
                                }
                            )
                        }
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
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing
            ) { padding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        header = {
                            StockoraBrandBadge(compact = true, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    ) {
                        navItems.forEach { (tab, label, icon) ->
                            NavigationRailItem(
                                selected = activeTab == tab,
                                onClick = { onTabSelected(tab) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = androidx.compose.ui.graphics.Color.White,
                                    selectedTextColor = if (isStockoraLightTheme()) IndigoBlue else SkyCyan,
                                    indicatorColor = IndigoBlue,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab == StockoraTab.DASHBOARD && unreadAlerts > 0) {
                                                Badge(
                                                    containerColor = StatusError,
                                                    contentColor = androidx.compose.ui.graphics.Color.White
                                                ) { Text("$unreadAlerts") }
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
                    VerticalDivider(color = MaterialTheme.colorScheme.outline)
                    Box(modifier = Modifier.weight(1f)) {
                        content(PaddingValues(0.dp))
                    }
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.8.dp)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            navItems.forEach { (tab, label, icon) ->
                                NavigationBarItem(
                                    selected = activeTab == tab,
                                    onClick = { onTabSelected(tab) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = androidx.compose.ui.graphics.Color.White,
                                        selectedTextColor = if (isStockoraLightTheme()) IndigoBlue else SkyCyan,
                                        indicatorColor = IndigoBlue,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (tab == StockoraTab.DASHBOARD && unreadAlerts > 0) {
                                                    Badge(
                                                        containerColor = StatusError,
                                                        contentColor = androidx.compose.ui.graphics.Color.White
                                                    ) { Text("$unreadAlerts") }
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
                    }
                },
                content = content
            )
        }
    }
}

@Composable
private fun StartupDiagnosticsLogCard(report: com.example.core.diagnostics.DiagnosticsReport) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Startup & Crash Diagnostics (${report.stage.name})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            report.lastFatalCrash?.let { crash ->
                Text(
                    text = "Last Crash: $crash",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            report.lastSyncError?.let { err ->
                Text(
                    text = "Last Error: $err",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            report.logs.takeLast(10).forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
