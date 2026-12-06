package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.*

private enum class AiAdvisorTab(val label: String) {
    INSIGHTS("Executive Audit"),
    CHAT("Ask Advisor")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockoraAiAdvisorSheet(
    snapshot: WorkspaceSnapshot,
    aiViewModel: StockoraAiViewModel,
    onDismiss: () -> Unit
) {
    val company = snapshot.activeCompany ?: return
    LaunchedEffect(company.id) {
        aiViewModel.bindCompany(company.id)
    }

    val insightsState by aiViewModel.insightsState.collectAsStateWithLifecycle()
    val chatState by aiViewModel.chatState.collectAsStateWithLifecycle()
    val messages by aiViewModel.messages.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableStateOf(AiAdvisorTab.INSIGHTS) }
    var promptInput by remember { mutableStateOf("") }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Branded Header
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    ElectricLavender.copy(alpha = 0.22f),
                                    LemonYellow.copy(alpha = 0.08f)
                                )
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ElectricLavender),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = "STOCKORA AI Advisor",
                                tint = CharcoalBlack,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "STOCKORA AI Advisor",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${company.name} • ${snapshot.products.size} SKUs • ${snapshot.transactions.size} tx",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("ai_advisor_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close AI Advisor")
                    }
                }
            }

            // Tab Selector
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                AiAdvisorTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = AiAdvisorTab.entries.size),
                        modifier = Modifier.testTag("ai_advisor_tab_${tab.name.lowercase()}")
                    ) {
                        Text(tab.label)
                    }
                }
            }

            when (selectedTab) {
                AiAdvisorTab.INSIGHTS -> {
                    ExecutiveInsightsTabContent(
                        snapshot = snapshot,
                        insightsState = insightsState,
                        onGenerateInsights = { aiViewModel.generateWorkspaceInsights(snapshot) }
                    )
                }

                AiAdvisorTab.CHAT -> {
                    AdvisorChatTabContent(
                        snapshot = snapshot,
                        messages = messages,
                        chatState = chatState,
                        promptInput = promptInput,
                        onPromptChange = { promptInput = it },
                        onSend = { text ->
                            promptInput = ""
                            aiViewModel.askQuestion(snapshot, text)
                        },
                        onClear = { aiViewModel.clearChat() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExecutiveInsightsTabContent(
    snapshot: WorkspaceSnapshot,
    insightsState: AiInsightsUiState,
    onGenerateInsights: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onGenerateInsights,
            enabled = insightsState !is AiInsightsUiState.Loading,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("ai_advisor_generate_insights_button")
        ) {
            if (insightsState is AiInsightsUiState.Loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(8.dp))
                Text("Analyzing Workspace...")
            } else {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (insightsState is AiInsightsUiState.Success) "Refresh Executive Audit" else "Run Executive Audit")
            }
        }

        when (insightsState) {
            is AiInsightsUiState.Idle -> {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.TrendingUp,
                            contentDescription = null,
                            tint = ElectricLavender,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Real-Time Stock & Margin Intelligence",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tap Run Executive Audit to inspect low-stock risks, pending approvals, cashflow balance, and prioritized restocking steps for ${snapshot.activeCompany?.name ?: "your company"}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is AiInsightsUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Evaluating SKUs, cashflow, and operations...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is AiInsightsUiState.Error -> {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraDangerBg(),
                    border = BorderStroke(1.dp, stockoraDangerColor().copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_advisor_insights_error")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = stockoraDangerColor())
                            Text(
                                text = "AI Analysis Failed",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraDangerColor()
                            )
                        }
                        Text(
                            text = insightsState.message,
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            onClick = onGenerateInsights,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry")
                        }
                    }
                }
            }

            is AiInsightsUiState.Success -> {
                val report = insightsState.data
                val (riskBg, riskFg) = when (report.riskLevel.uppercase()) {
                    "HIGH" -> stockoraDangerBg() to stockoraDangerColor()
                    "LOW" -> stockoraSuccessBg() to stockoraSuccessColor()
                    else -> stockoraWarningBg() to stockoraWarningColor()
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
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
                                        text = "Executive Summary",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    StatusPill(
                                        text = "Risk: ${report.riskLevel}",
                                        containerColor = riskBg,
                                        contentColor = riskFg
                                    )
                                }
                                Text(
                                    text = report.headline,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                HorizontalDivider()
                                Text(
                                    text = report.cashflowSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (report.reorderActions.isNotEmpty()) {
                        item {
                            Text(
                                text = "Priority Reorder & Stock Actions",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(report.reorderActions) { rec ->
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        Icons.Default.Inventory2,
                                        contentDescription = null,
                                        tint = stockoraHighlightTextColor(),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = rec.item,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            StatusPill(
                                                text = rec.urgency,
                                                containerColor = if (rec.urgency.equals("CRITICAL", ignoreCase = true)) {
                                                    stockoraDangerBg()
                                                } else {
                                                    stockoraLavenderChipBg()
                                                },
                                                contentColor = if (rec.urgency.equals("CRITICAL", ignoreCase = true)) {
                                                    stockoraDangerColor()
                                                } else {
                                                    stockoraLavenderTextColor()
                                                }
                                            )
                                        }
                                        Text(
                                            text = rec.recommendation,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (report.nextActions.isNotEmpty()) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Recommended Next Steps",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    report.nextActions.forEachIndexed { idx, step ->
                                        Text(
                                            text = "${idx + 1}. $step",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdvisorChatTabContent(
    snapshot: WorkspaceSnapshot,
    messages: List<AiChatMessage>,
    chatState: AiChatUiState,
    promptInput: String,
    onPromptChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onClear: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val starterPrompts = remember(snapshot.activeCompany?.industryType) {
        listOf(
            "Which SKUs need urgent restocking?",
            "Summarize our sales, purchases, and net position",
            "What approvals or receivables need attention today?",
            "Draft a concise supplier restock message"
        )
    }

    val isBusy = chatState is AiChatUiState.Loading || chatState is AiChatUiState.Streaming

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            starterPrompts.forEach { sample ->
                AssistChip(
                    onClick = { if (!isBusy) onSend(sample) },
                    label = { Text(sample) },
                    enabled = !isBusy
                )
            }
            if (messages.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    enabled = !isBusy,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear conversation")
                }
            }
        }

        if (chatState is AiChatUiState.Error) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = stockoraDangerBg(),
                border = BorderStroke(1.dp, stockoraDangerColor().copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_advisor_chat_error")
            ) {
                Text(
                    text = chatState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = stockoraDangerColor(),
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Ask anything about your live inventory, stock valuation, low-stock SKUs, approvals, or financial balances for ${snapshot.activeCompany?.name ?: "this workspace"}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (msg.isUser) ElectricLavender else MaterialTheme.colorScheme.surfaceContainer,
                            border = if (msg.isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                            modifier = Modifier.widthIn(max = 520.dp)
                        ) {
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (msg.isUser) CharcoalBlack else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }

            if (chatState is AiChatUiState.Loading) {
                item {
                    Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Thinking...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = promptInput,
                onValueChange = onPromptChange,
                placeholder = { Text("Ask about stock, sales, or restocking...") },
                singleLine = false,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (!isBusy && promptInput.isNotBlank()) onSend(promptInput)
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_advisor_chat_input")
            )
            FilledIconButton(
                onClick = { onSend(promptInput) },
                enabled = !isBusy && promptInput.isNotBlank(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("ai_advisor_send_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
            }
        }
    }
}
