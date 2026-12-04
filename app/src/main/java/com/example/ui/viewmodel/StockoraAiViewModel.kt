package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.model.*
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "StockoraAiViewModel"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiReorderRecommendation(
    val item: String,
    val urgency: String,
    val recommendation: String
)

data class AiExecutiveInsights(
    val headline: String,
    val riskLevel: String,
    val cashflowSummary: String,
    val reorderActions: List<AiReorderRecommendation>,
    val nextActions: List<String>
)

sealed interface AiInsightsUiState {
    data object Idle : AiInsightsUiState
    data object Loading : AiInsightsUiState
    data class Success(val data: AiExecutiveInsights) : AiInsightsUiState
    data class Error(val message: String) : AiInsightsUiState
}

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false
)

sealed interface AiChatUiState {
    data object Idle : AiChatUiState
    data object Loading : AiChatUiState
    data class Streaming(val partialText: String) : AiChatUiState
    data class Success(val replyText: String) : AiChatUiState
    data class Error(val message: String) : AiChatUiState
}

class StockoraAiViewModel : ViewModel() {

    private var boundCompanyId: String? = null
    private val chatHistory = mutableListOf<Content>()

    private val _insightsState = MutableStateFlow<AiInsightsUiState>(AiInsightsUiState.Idle)
    val insightsState: StateFlow<AiInsightsUiState> = _insightsState.asStateFlow()

    private val _chatState = MutableStateFlow<AiChatUiState>(AiChatUiState.Idle)
    val chatState: StateFlow<AiChatUiState> = _chatState.asStateFlow()

    private val _messages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val messages: StateFlow<List<AiChatMessage>> = _messages.asStateFlow()

    private val advisorSystemInstruction = content {
        text(
            "You are STOCKORA AI, an inventory, supply-chain, branch operations, and working-capital advisor " +
                "embedded inside an enterprise multi-tenant ERP mobile app. " +
                "Base every number, SKU, supplier, customer, and action strictly on the workspace snapshot provided. " +
                "Never invent SKUs, balances, or transactions not present in the context. Keep guidance concise and actionable."
        )
    }

    private val insightsSchema = Schema.obj(
        properties = mapOf(
            "headline" to Schema.string(description = "One-sentence executive health summary for the business workspace"),
            "riskLevel" to Schema.enumeration(
                values = listOf("LOW", "MODERATE", "HIGH"),
                description = "Overall operational and stockout risk level"
            ),
            "cashflowSummary" to Schema.string(description = "Short analysis of sales, purchases, expenses, receivables, and payables"),
            "reorderActions" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "item" to Schema.string(description = "SKU or product name"),
                        "urgency" to Schema.enumeration(values = listOf("LOW", "MEDIUM", "CRITICAL")),
                        "recommendation" to Schema.string(description = "Specific restocking or stock-balancing action")
                    )
                ),
                description = "Up to 5 priority inventory replenishment or optimization items"
            ),
            "nextActions" to Schema.array(
                items = Schema.string(),
                description = "3 to 5 concrete operational steps for today"
            )
        ),
        optionalProperties = listOf("reorderActions")
    )

    private fun insightsGenerationConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = insightsSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun chatGenerationConfig(level: ThinkingLevel) = generationConfig {
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryInsightsModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = insightsGenerationConfig(ThinkingLevel.LOW),
            systemInstruction = advisorSystemInstruction
        )
    }

    private val fallbackInsightsModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = insightsGenerationConfig(ThinkingLevel.MINIMAL),
            systemInstruction = advisorSystemInstruction
        )
    }

    private val primaryChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = chatGenerationConfig(ThinkingLevel.LOW),
            systemInstruction = advisorSystemInstruction
        )
    }

    private val fallbackChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = chatGenerationConfig(ThinkingLevel.MINIMAL),
            systemInstruction = advisorSystemInstruction
        )
    }

    fun bindCompany(companyId: String?) {
        if (companyId != boundCompanyId) {
            boundCompanyId = companyId
            chatHistory.clear()
            _messages.value = emptyList()
            _insightsState.value = AiInsightsUiState.Idle
            _chatState.value = AiChatUiState.Idle
        }
    }

    fun clearChat() {
        chatHistory.clear()
        _messages.value = emptyList()
        _chatState.value = AiChatUiState.Idle
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.ROOT)
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ($PRIMARY_MODEL) timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FALLBACK_MODEL", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model ($PRIMARY_MODEL) hit transient error; falling back to $FALLBACK_MODEL", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    fun generateWorkspaceInsights(snapshot: WorkspaceSnapshot) {
        val company = snapshot.activeCompany ?: return
        bindCompany(company.id)
        val contextSummary = buildWorkspacePromptContext(snapshot)

        viewModelScope.launch {
            _insightsState.value = AiInsightsUiState.Loading
            try {
                val jsonString = runWithFallback(
                    primary = primaryInsightsModel,
                    fallback = fallbackInsightsModel
                ) { model ->
                    val buffer = StringBuilder()
                    val prompt = """
                        Analyze this STOCKORA workspace snapshot and return structured executive insights.
                        
                        $contextSummary
                    """.trimIndent()
                    model.generateContentStream(prompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                        }
                    }
                    buffer.toString()
                }

                if (jsonString.isBlank()) {
                    _insightsState.value = AiInsightsUiState.Error("Gemini returned an empty insights payload.")
                    return@launch
                }

                val parsed = parseExecutiveInsights(jsonString)
                _insightsState.value = AiInsightsUiState.Success(parsed)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Executive insights generation timed out after fallback", e)
                _insightsState.value = AiInsightsUiState.Error("AI analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate executive insights", e)
                _insightsState.value = AiInsightsUiState.Error(
                    e.localizedMessage ?: "Failed to generate AI insights."
                )
            }
        }
    }

    fun askQuestion(snapshot: WorkspaceSnapshot, rawQuestion: String) {
        val question = rawQuestion.trim()
        if (question.isEmpty()) return
        val company = snapshot.activeCompany ?: return
        bindCompany(company.id)

        val userMsgId = "u_${System.currentTimeMillis()}"
        val modelMsgId = "m_${System.currentTimeMillis() + 1}"
        _messages.value = _messages.value + AiChatMessage(id = userMsgId, isUser = true, text = question)
        _chatState.value = AiChatUiState.Loading

        val promptForTurn = if (chatHistory.isEmpty()) {
            """
            Workspace Context:
            ${buildWorkspacePromptContext(snapshot)}
            
            Question: $question
            """.trimIndent()
        } else {
            """
            Latest Snapshot Summary: ${buildCompactMetricsLine(snapshot)}
            
            Question: $question
            """.trimIndent()
        }

        viewModelScope.launch {
            try {
                val replyText = runWithFallback(
                    primary = primaryChatModel,
                    fallback = fallbackChatModel
                ) { model ->
                    val chat = model.startChat(history = chatHistory.toList())
                    val accumulatedText = StringBuilder()
                    chat.sendMessageStream(promptForTurn).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            accumulatedText.append(delta)
                            val partial = accumulatedText.toString()
                            _chatState.value = AiChatUiState.Streaming(partial)
                            upsertModelMessage(modelMsgId, partial, isStreaming = true)
                        }
                    }
                    accumulatedText.toString()
                }

                if (replyText.isNotBlank()) {
                    chatHistory.add(content("user") { text(promptForTurn) })
                    chatHistory.add(content("model") { text(replyText) })
                    upsertModelMessage(modelMsgId, replyText, isStreaming = false)
                    _chatState.value = AiChatUiState.Success(replyText)
                } else {
                    removeMessage(modelMsgId)
                    _chatState.value = AiChatUiState.Error("Gemini returned an empty response.")
                }
            } catch (e: TimeoutCancellationException) {
                removeMessage(modelMsgId)
                Log.e(TAG, "Chat streaming timed out after fallback", e)
                _chatState.value = AiChatUiState.Error("Request timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                removeMessage(modelMsgId)
                Log.e(TAG, "Gemini chat failed", e)
                _chatState.value = AiChatUiState.Error(
                    e.localizedMessage ?: "Unable to reach Gemini AI service."
                )
            }
        }
    }

    private fun upsertModelMessage(id: String, text: String, isStreaming: Boolean) {
        val current = _messages.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        val updated = AiChatMessage(id = id, isUser = false, text = text, isStreaming = isStreaming)
        if (idx >= 0) {
            current[idx] = updated
        } else {
            current.add(updated)
        }
        _messages.value = current
    }

    private fun removeMessage(id: String) {
        _messages.value = _messages.value.filterNot { it.id == id }
    }

    private fun parseExecutiveInsights(jsonString: String): AiExecutiveInsights {
        val obj = JSONObject(jsonString)
        val headline = obj.getString("headline")
        val riskLevel = obj.optString("riskLevel", "MODERATE")
        val cashflowSummary = obj.getString("cashflowSummary")

        val reorderList = mutableListOf<AiReorderRecommendation>()
        val reorderArr = obj.optJSONArray("reorderActions")
        if (reorderArr != null) {
            for (i in 0 until reorderArr.length()) {
                val itemObj = reorderArr.getJSONObject(i)
                reorderList.add(
                    AiReorderRecommendation(
                        item = itemObj.optString("item", "-"),
                        urgency = itemObj.optString("urgency", "MEDIUM"),
                        recommendation = itemObj.optString("recommendation", "")
                    )
                )
            }
        }

        val actionsList = mutableListOf<String>()
        val actionsArr = obj.optJSONArray("nextActions")
        if (actionsArr != null) {
            for (i in 0 until actionsArr.length()) {
                val action = actionsArr.optString(i).trim()
                if (action.isNotEmpty()) actionsList.add(action)
            }
        }

        return AiExecutiveInsights(
            headline = headline,
            riskLevel = riskLevel,
            cashflowSummary = cashflowSummary,
            reorderActions = reorderList,
            nextActions = actionsList
        )
    }

    private fun buildCompactMetricsLine(snapshot: WorkspaceSnapshot): String {
        val company = snapshot.activeCompany ?: return "No active company"
        val cur = company.currencyCode
        val sales = snapshot.transactions
            .filter { it.txType == TransactionType.SALE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val lowStock = snapshot.products.count { it.active && it.stockQuantity <= it.reorderLevel }
        val pending = snapshot.transactions.count { it.status == TransactionStatus.PENDING_APPROVAL.name }
        return "${company.name} ($cur): ${snapshot.products.size} SKUs, $lowStock low-stock, sales=${String.format(Locale.US, "%.2f", sales)}, pendingApprovals=$pending"
    }

    private fun buildWorkspacePromptContext(snapshot: WorkspaceSnapshot): String {
        val company = snapshot.activeCompany ?: return "No company selected"
        val cur = company.currencyCode
        val salesTotal = snapshot.transactions
            .filter { it.txType == TransactionType.SALE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val purchasesTotal = snapshot.transactions
            .filter { it.txType == TransactionType.PURCHASE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val expensesTotal = snapshot.transactions
            .filter { it.txType == TransactionType.EXPENSE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val stockCostValue = snapshot.products.sumOf { it.stockQuantity * it.costPrice }
        val stockRetailValue = snapshot.products.sumOf { it.stockQuantity * it.sellingPrice }
        val lowStockItems = snapshot.products
            .filter { it.active && it.stockQuantity <= it.reorderLevel }
            .sortedBy { it.stockQuantity }
            .take(15)
        val pendingApprovals = snapshot.transactions
            .filter { it.status == TransactionStatus.PENDING_APPROVAL.name }
            .take(10)
        val receivables = snapshot.parties
            .filter { it.partyType == PartyType.CUSTOMER.name && it.balance > 0.0 }
            .sumOf { it.balance }
        val payables = snapshot.parties
            .filter { it.partyType == PartyType.SUPPLIER.name && it.balance > 0.0 }
            .sumOf { it.balance }

        val sb = StringBuilder()
        sb.appendLine("Company: ${company.name} | Industry: ${company.industryType} | Role: ${snapshot.activeRole.label} | Currency: $cur | TaxRate: ${company.taxRatePercent}%")
        sb.appendLine("Branches/Warehouses: ${snapshot.locations.size} | Active SKUs: ${snapshot.products.size} | Total Units: ${snapshot.products.sumOf { it.stockQuantity }}")
        sb.appendLine(
            "Financials ($cur): Sales=${fmt(salesTotal)}, Purchases=${fmt(purchasesTotal)}, Expenses=${fmt(expensesTotal)}, " +
                "StockCostValue=${fmt(stockCostValue)}, StockRetailValue=${fmt(stockRetailValue)}, Receivables=${fmt(receivables)}, Payables=${fmt(payables)}"
        )
        sb.appendLine("Offline Queued Items: ${snapshot.pendingOfflineCount} | Unread Notifications: ${snapshot.unreadNotificationsCount}")
        if (lowStockItems.isNotEmpty()) {
            sb.appendLine("Low/Out-of-Stock SKUs:")
            lowStockItems.forEach { p ->
                sb.appendLine("- ${p.sku} | ${p.name}: qty=${p.stockQuantity} ${p.unitOfMeasure} (reorder=${p.reorderLevel}, cost=${fmt(p.costPrice)}, sell=${fmt(p.sellingPrice)})")
            }
        } else {
            sb.appendLine("Low/Out-of-Stock SKUs: None")
        }
        if (pendingApprovals.isNotEmpty()) {
            sb.appendLine("Pending Approval Transactions:")
            pendingApprovals.forEach { tx ->
                sb.appendLine("- ${tx.referenceNo} (${tx.txType}): ${tx.productName ?: "-"} qty=${tx.quantity} total=${fmt(tx.totalAmount)} $cur")
            }
        }
        val topProducts = snapshot.products.sortedByDescending { it.stockQuantity * it.costPrice }.take(10)
        if (topProducts.isNotEmpty()) {
            sb.appendLine("Top Stocked Items by Valuation:")
            topProducts.forEach { p ->
                sb.appendLine("- ${p.sku} (${p.name}): qty=${p.stockQuantity}, value=${fmt(p.stockQuantity * p.costPrice)} $cur")
            }
        }
        return sb.toString().trim()
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}
