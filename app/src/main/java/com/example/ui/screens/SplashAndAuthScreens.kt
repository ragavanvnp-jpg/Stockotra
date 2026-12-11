package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.IndustryType
import com.example.domain.model.SaasModule
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.components.StockoraBrandBadge
import com.example.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun StockoraSplashScreen(onFinished: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        visible = true
        delay(280)
        onFinished()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RoyalNavy)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        IndigoBlue.copy(alpha = 0.42f),
                        SkyCyan.copy(alpha = 0.14f),
                        RoyalNavy
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220)),
            exit = fadeOut(animationSpec = tween(180))
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(32.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(100.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .border(
                            width = 2.dp,
                            brush = Brush.linearGradient(listOf(SkyCyan, IndigoBlue)),
                            shape = RoundedCornerShape(26.dp)
                        )
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_stockora_icon),
                        contentDescription = "STOCKORA logo",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "STOCKORA",
                        style = MaterialTheme.typography.displaySmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(SkyCyan)
                    )
                }
                Text(
                    text = "One Platform. Every Business. Complete Control.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = RoyalDarkTextSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun AuthScreen(
    selectedLanguage: AppLanguage,
    onLanguageSelected: (AppLanguage) -> Unit,
    sessionNotice: String? = null,
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strings = LocalStockoraStrings.current
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }

    val diagnosticsReport by StockoraDiagnostics.report.collectAsStateWithLifecycle()
    var isLoading by remember { mutableStateOf(false) }
    var authFailure by remember { mutableStateOf<com.example.ui.auth.AuthFailureDetails?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showStaffPinLogin by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = onAuthSuccess,
            onUnauthenticated = {},
            scope = scope
        )
    }

    LaunchedEffect(isLoading) {
        if (isLoading) {
            delay(20_000L)
            if (isLoading) {
                isLoading = false
                authFailure = com.example.ui.auth.AuthFailureDetails(
                    stage = com.example.ui.auth.AuthStage.D_FIREBASE_SIGNIN_STARTED,
                    errorCode = "AUTH_WATCHDOG_TIMEOUT",
                    title = "Sign-In Request Timed Out",
                    message = "Sign-in took too long to respond. Please check your internet connection and tap Sign in with Google to retry.",
                    trace = com.example.ui.auth.AuthDiagnosticLogger.events.value
                )
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StockoraBrandBadge(compact = false)
                var langMenuExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(
                        onClick = { langMenuExpanded = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("auth_language_button")
                    ) {
                        Icon(Icons.Default.Language, contentDescription = strings.languageLabel, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(selectedLanguage.nativeName)
                    }
                    DropdownMenu(
                        expanded = langMenuExpanded,
                        onDismissRequest = { langMenuExpanded = false }
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text("${lang.nativeName} (${lang.code.uppercase()})") },
                                onClick = {
                                    langMenuExpanded = false
                                    onLanguageSelected(lang)
                                },
                                trailingIcon = {
                                    if (lang == selectedLanguage) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                shadowElevation = 4.dp
            ) {
                Column {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_banner),
                        contentDescription = "STOCKORA enterprise SaaS platform illustration",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp),
                        contentScale = ContentScale.Crop
                    )
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.tagline,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Multi-company inventory, fleet, UAE VAT billing, deliveries, staff PIN security, offline sync, and role-based control in one global platform.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FeatureHighlightChip(Icons.Default.Business, "Multi-Tenant Isolation", "Independent company workspaces")
                FeatureHighlightChip(Icons.Default.Security, "Staff PIN & RBAC", "Role scopes + 5-try lockout")
                FeatureHighlightChip(Icons.Default.Sync, "Offline Queue Sync", "Zero lost stock & deliveries")
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_onboarding_saas),
                        contentDescription = "Multi-branch architecture",
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Multi-Industry Workspace Templates",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Retail, Wholesale, Distribution, Manufacturing, Construction, Automotive, FMCG & Warehousing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            diagnosticsReport.lastFatalCrash?.let { previousCrash ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("previous_crash_diagnostics_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Previous Session Crash Log",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraWarningColor()
                            )
                            TextButton(
                                onClick = { StockoraDiagnostics.clearLastFatalCrash() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("Dismiss", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Text(
                            text = previousCrash,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            sessionNotice?.takeIf { it.isNotBlank() }?.let { notice ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth().testTag("auth_session_notice_card")
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = stockoraWarningColor(),
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            authFailure?.let { err ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraDangerBg(),
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("auth_error_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraDangerColor(),
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                            ) {
                                Text(
                                    text = "${err.stage.code} • ${err.errorCode}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = stockoraDangerColor(),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = err.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (err.trace.isNotEmpty()) {
                            TextButton(
                                onClick = { showDiagnostics = !showDiagnostics },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    text = if (showDiagnostics) "Hide Auth Diagnostics" else "Show Auth Diagnostics (${err.trace.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = stockoraAccentSubtextColor()
                                )
                            }
                            if (showDiagnostics) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        err.trace.forEach { line ->
                                            Text(
                                                text = line,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val isRetry = authFailure != null
                    isLoading = true
                    authFailure = null
                    showDiagnostics = false
                    onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = {
                            isLoading = false
                            onAuthSuccess()
                        },
                        onAuthError = { details ->
                            isLoading = false
                            authFailure = details
                        },
                        scope = scope,
                        onAuthCancelled = { details ->
                            isLoading = false
                            authFailure = details
                        },
                        clearPreviousCredentialState = isRetry
                    )
                },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("google_sign_in_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = IndigoBlue,
                    contentColor = Color.White
                ),
                shape = MaterialTheme.shapes.medium
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(strings.signingIn, fontWeight = FontWeight.Bold)
                } else {
                    Text(
                        text = strings.signInWithGoogle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                }
            }

            OutlinedButton(
                onClick = { showStaffPinLogin = true },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("staff_pin_login_button"),
                border = BorderStroke(1.5.dp, stockoraAccentSubtextColor()),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = stockoraAccentSubtextColor()),
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("STOCKORA Secure Login (PIN / Password)", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showStaffPinLogin) {
        StaffPinLoginDialog(
            onDismiss = { showStaffPinLogin = false },
            onAuthSuccess = {
                showStaffPinLogin = false
                onAuthSuccess()
            }
        )
    }
}

@Composable
private fun FeatureHighlightChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        modifier = Modifier.width(196.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = title, tint = stockoraAccentSubtextColor(), modifier = Modifier.size(20.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun CreateWorkspaceDialog(
    isDismissible: Boolean,
    defaultLanguageCode: String,
    isBusy: Boolean,
    isEligibleForFreeTrial: Boolean = true,
    onDismiss: () -> Unit,
    onCreate: (
        name: String,
        industry: IndustryType,
        currency: String,
        taxRate: Double,
        languageCode: String,
        tagline: String?,
        vatNumber: String?,
        primaryColorHex: String,
        enabledModules: List<String>
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var tagline by remember { mutableStateOf("") }
    var vatNumber by remember { mutableStateOf("") }
    var selectedIndustry by remember { mutableStateOf(IndustryType.GENERAL_TRADING) }
    var selectedCurrency by remember { mutableStateOf("AED") }
    var taxRateText by remember { mutableStateOf("5.0") }
    var selectedColor by remember { mutableStateOf("#5367D9") }
    var validationError by remember { mutableStateOf<String?>(null) }

    val currencies = listOf("AED", "USD", "SAR", "INR", "EUR", "GBP", "AFN")
    val colorChoices = listOf("#5367D9", "#20264D", "#63C5DA", "#229B72", "#3988D8")

    AlertDialog(
        onDismissRequest = { if (isDismissible && !isBusy) onDismiss() },
        title = {
            Text(
                text = "Create Company Workspace",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (isEligibleForFreeTrial) stockoraSuccessBg() else stockoraWarningBg(),
                    border = BorderStroke(
                        1.dp,
                        if (isEligibleForFreeTrial) StatusSuccess.copy(alpha = 0.45f) else StatusWarning.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_workspace_trial_notice")
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isEligibleForFreeTrial) {
                                "30-Day Free Trial Included (AED 0)"
                            } else {
                                "Free Trial Already Used • Paid UAE Plan Required"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isEligibleForFreeTrial) stockoraSuccessColor() else stockoraWarningColor()
                        )
                        Text(
                            text = if (isEligibleForFreeTrial) {
                                "Includes Manual Stock Entry, QR Code Scanning, Inventory, Sales & Purchases, Customer Management, and Business Reports."
                            } else {
                                "Additional workspaces start in read-only mode until activated via Monthly (AED 9), Yearly (AED 79), 5 Years (AED 249), 7 Years (AED 349), or Lifetime (AED 499)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; validationError = null },
                    label = { Text("Company Name *") },
                    placeholder = { Text("e.g. Apex Global Distribution") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workspace_name_input")
                )
                OutlinedTextField(
                    value = tagline,
                    onValueChange = { tagline = it },
                    label = { Text("Tagline (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Industry Template", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustryType.entries.forEach { ind ->
                        FilterChip(
                            selected = selectedIndustry == ind,
                            onClick = { selectedIndustry = ind },
                            label = { Text(ind.label) }
                        )
                    }
                }

                Text("Currency", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    currencies.forEach { cur ->
                        FilterChip(
                            selected = selectedCurrency == cur,
                            onClick = { selectedCurrency = cur },
                            label = { Text(cur) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = taxRateText,
                        onValueChange = { taxRateText = it },
                        label = { Text("VAT / Tax %") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = vatNumber,
                        onValueChange = { vatNumber = it },
                        label = { Text("Tax / VAT ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("Workspace Accent", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    colorChoices.forEach { hex ->
                        val color = parseBrandAccentOrDefault(hex)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { selectedColor = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            if (selectedColor == hex) {
                                val checkTint = if (color.luminance() > 0.55f) RoyalNavy else Color.White
                                Icon(Icons.Default.Check, contentDescription = hex, tint = checkTint, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                validationError?.let {
                    Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isBusy,
                modifier = Modifier.testTag("create_workspace_submit_button"),
                onClick = {
                    val clean = name.trim()
                    if (clean.length < 2) {
                        validationError = "Enter a company name (at least 2 characters)."
                        return@Button
                    }
                    val tax = taxRateText.toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 5.0
                    onCreate(
                        clean,
                        selectedIndustry,
                        selectedCurrency,
                        tax,
                        defaultLanguageCode,
                        tagline.trim().ifBlank { null },
                        vatNumber.trim().ifBlank { null },
                        selectedColor,
                        com.example.domain.logic.SubscriptionPricingCalculator.ensureCoreModulesEnabled(
                            SaasModule.defaultFor(selectedIndustry)
                        )
                    )
                }
            ) {
                if (isBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Launch Workspace")
            }
        },
        dismissButton = if (isDismissible) {
            { TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") } }
        } else null
    )
}
