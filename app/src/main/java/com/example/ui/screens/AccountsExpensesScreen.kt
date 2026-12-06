package com.example.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.media.PodMediaManager
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.FinanceAccountingLogic
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Date

@Composable
fun AccountsExpensesScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveAccount: (FinanceAccountDoc) -> Unit,
    onRecordEntry: (FinancialEntryDoc) -> Unit,
    onApproveOrRejectEntry: (FinancialEntryDoc, Boolean) -> Unit,
    onReverseEntry: (FinancialEntryDoc, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val canCreate = !snapshot.isViewOnlyOwner && (snapshot.isCompanyAdmin || snapshot.hasPermission(Permission.CREATE))
    val canApprove = snapshot.isCompanyAdmin || (!snapshot.isViewOnlyOwner && snapshot.hasPermission(Permission.APPROVE))

    var subTab by remember { mutableIntStateOf(0) } // 0=Accounts, 1=Expenses & Ledger, 2=Daily Cash Closing
    var statusFilter by remember { mutableStateOf<FinanceApprovalStatus?>(null) }
    var editingAccount by remember { mutableStateOf<FinanceAccountDoc?>(null) }
    var showNewEntryDialog by remember { mutableStateOf(false) }
    var reverseTarget by remember { mutableStateOf<FinancialEntryDoc?>(null) }

    val cashBalance = remember(snapshot.financeAccounts) {
        snapshot.financeAccounts.filter { FinanceAccountType.fromRaw(it.accountType) == FinanceAccountType.CASH }.sumOf { it.currentBalance }
    }
    val bankBalance = remember(snapshot.financeAccounts) {
        snapshot.financeAccounts.filter { FinanceAccountType.fromRaw(it.accountType) == FinanceAccountType.BANK }.sumOf { it.currentBalance }
    }
    val totalAr = remember(snapshot.customers) { snapshot.customers.sumOf { it.currentBalance.coerceAtLeast(0.0) } }
    val totalAp = remember(snapshot.suppliers) { snapshot.suppliers.sumOf { it.currentBalance.coerceAtLeast(0.0) } }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Business Accounts & Expenses", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("accounts_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canCreate && snapshot.financeAccounts.isNotEmpty()) {
                        IconButton(
                            onClick = { showNewEntryDialog = true },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_finance_entry_button")
                        ) {
                            Icon(Icons.Default.AddCard, contentDescription = "Record expense or cash entry")
                        }
                    }
                    if (snapshot.isCompanyAdmin) {
                        IconButton(
                            onClick = { editingAccount = FinanceAccountDoc(companyId = company.id) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_finance_account_button")
                        ) {
                            Icon(Icons.Default.AccountBalance, contentDescription = "Add cash or bank account")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = subTab) {
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Accounts (${snapshot.financeAccounts.size})") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Ledger (${snapshot.financialEntries.size})") })
                Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Cash Closing") })
            }

            when (subTab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = stockoraLavenderChipBg(),
                                border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "Operational Cash, Bank & Expense Tracking (Not certified statutory tax or accounting software).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = stockoraLavenderTextColor(),
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                KpiMetricCard("Cash Drawer", formatMoney(cashBalance, company.currencyCode), "Bank: ${formatMoney(bankBalance, company.currencyCode)}", Icons.Default.Payments, stockoraSuccessColor(), Modifier.weight(1f), highlightValue = true)
                                KpiMetricCard("AR / AP", formatMoney(totalAr, company.currencyCode), "Payable: ${formatMoney(totalAp, company.currencyCode)}", Icons.Default.AccountBalanceWallet, ElectricLavender, Modifier.weight(1f), highlightValue = true)
                            }
                        }
                        if (snapshot.financeAccounts.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No Cash or Bank accounts yet",
                                    hint = "Create your Cash Drawer or Bank Accounts to track receipts, expenses, and daily cash closings.",
                                    actionLabel = if (snapshot.isCompanyAdmin) "Create Cash / Bank Account" else null,
                                    onAction = if (snapshot.isCompanyAdmin) { { editingAccount = FinanceAccountDoc(companyId = company.id) } } else null
                                )
                            }
                        } else {
                            items(snapshot.financeAccounts, key = { it.id }) { acc ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                    shadowElevation = 2.dp
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(acc.accountName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text(
                                                "${FinanceAccountType.fromRaw(acc.accountType).label}${acc.bankName?.let { " • $it" } ?: ""}${acc.accountNumberMasked?.let { " • $it" } ?: ""}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(formatMoney(acc.currentBalance, company.currencyCode), fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
                                            if (snapshot.isCompanyAdmin) {
                                                TextButton(onClick = { editingAccount = acc }) { Text("Edit") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    val entries = remember(snapshot.financialEntries, statusFilter) {
                        snapshot.financialEntries.filter {
                            statusFilter == null || FinanceApprovalStatus.fromRaw(it.approvalStatus) == statusFilter
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (canCreate && snapshot.financeAccounts.isNotEmpty()) {
                            item {
                                Button(onClick = { showNewEntryDialog = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("+ Record Expense / Cash In / Out")
                                }
                            }
                        }
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All") }) }
                                items(FinanceApprovalStatus.entries) { st ->
                                    FilterChip(selected = statusFilter == st, onClick = { statusFilter = st }, label = { Text(st.label) })
                                }
                            }
                        }
                        if (entries.isEmpty()) {
                            item { EmptyStateView(title = "No financial vouchers", hint = "Posted receipts, vendor payouts, expenses, cash closings, and reversals appear here.") }
                        } else {
                            items(entries, key = { it.id }) { entry ->
                                val st = FinanceApprovalStatus.fromRaw(entry.approvalStatus)
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                    shadowElevation = 2.dp
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${entry.voucherNo} • ${FinanceEntryType.fromRaw(entry.entryType).label}", fontWeight = FontWeight.Bold)
                                                Text(
                                                    "${entry.accountName}${entry.expenseCategory?.let { " • $it" } ?: ""} • ${DateFormat.format("yyyy-MM-dd HH:mm", Date(entry.entryEpochMs))}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            StatusPill(
                                                text = st.label,
                                                containerColor = when (st) {
                                                    FinanceApprovalStatus.APPROVED, FinanceApprovalStatus.POSTED -> stockoraSuccessBg()
                                                    FinanceApprovalStatus.PENDING -> stockoraWarningBg()
                                                    FinanceApprovalStatus.REJECTED, FinanceApprovalStatus.REVERSED -> stockoraDangerBg()
                                                },
                                                contentColor = when (st) {
                                                    FinanceApprovalStatus.APPROVED, FinanceApprovalStatus.POSTED -> stockoraSuccessColor()
                                                    FinanceApprovalStatus.PENDING -> stockoraWarningColor()
                                                    FinanceApprovalStatus.REJECTED, FinanceApprovalStatus.REVERSED -> stockoraDangerColor()
                                                }
                                            )
                                        }
                                        Text(
                                            formatMoney(entry.signedDelta, company.currencyCode),
                                            fontWeight = FontWeight.Bold,
                                            color = if (entry.signedDelta >= 0.0) stockoraSuccessColor() else stockoraDangerColor()
                                        )
                                        entry.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        entry.reversalReason?.let { Text("Reversal Reason: $it", style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor()) }
                                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (canApprove && st == FinanceApprovalStatus.PENDING) {
                                                Button(onClick = { onApproveOrRejectEntry(entry, true) }) { Text("Approve") }
                                                OutlinedButton(onClick = { onApproveOrRejectEntry(entry, false) }) { Text("Reject") }
                                            }
                                            if (canApprove && st in setOf(FinanceApprovalStatus.POSTED, FinanceApprovalStatus.APPROVED) && entry.entryType != FinanceEntryType.REVERSAL.name) {
                                                TextButton(onClick = { reverseTarget = entry }) { Text("Reverse Entry", color = stockoraDangerColor()) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    val todayYmd = AttendanceCalculator.formatDubaiDateYmd(System.currentTimeMillis())
                    val closingSummary = remember(snapshot.financialEntries, todayYmd) {
                        FinanceAccountingLogic.calculateDailyCashClosing(todayYmd, snapshot.financialEntries)
                    }
                    val cashAccounts = remember(snapshot.financeAccounts) {
                        snapshot.financeAccounts.filter { FinanceAccountType.fromRaw(it.accountType) == FinanceAccountType.CASH }
                    }
                    var selectedCashAcc by remember { mutableStateOf(cashAccounts.firstOrNull()) }
                    var countedCashText by remember { mutableStateOf("") }
                    var closingNote by remember { mutableStateOf("") }

                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Daily Cash Closing ($todayYmd UAE)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                AgingRow("Cash In / Receipts", formatMoney(closingSummary.cashInTotal, company.currencyCode))
                                AgingRow("Cash Out / Vendor Payouts", formatMoney(closingSummary.cashOutTotal, company.currencyCode))
                                AgingRow("Cash Expenses", formatMoney(closingSummary.cashExpensesTotal, company.currencyCode))
                                AgingRow("Cash Refunds", formatMoney(closingSummary.cashRefundsTotal, company.currencyCode))
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                AgingRow("Expected Net Cash Delta", formatMoney(closingSummary.expectedClosingDelta, company.currencyCode), bold = true)
                            }
                        }

                        if (cashAccounts.isNotEmpty() && canCreate) {
                            Text("Cash Drawer Account", style = MaterialTheme.typography.labelLarge)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                cashAccounts.forEach { acc ->
                                    FilterChip(selected = selectedCashAcc?.id == acc.id, onClick = { selectedCashAcc = acc }, label = { Text("${acc.accountName} (${formatMoney(acc.currentBalance, company.currencyCode)})") })
                                }
                            }
                            OutlinedTextField(
                                value = countedCashText,
                                onValueChange = { countedCashText = it },
                                label = { Text("Actual Physical Counted Cash") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(value = closingNote, onValueChange = { closingNote = it }, label = { Text("Closing Remarks") }, modifier = Modifier.fillMaxWidth())
                            Button(
                                enabled = selectedCashAcc != null && countedCashText.toDoubleOrNull() != null,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val acc = selectedCashAcc ?: return@Button
                                    val counted = countedCashText.toDoubleOrNull() ?: return@Button
                                    val variance = counted - acc.currentBalance
                                    onRecordEntry(
                                        FinancialEntryDoc(
                                            companyId = company.id,
                                            entryType = FinanceEntryType.DAILY_CLOSING.name,
                                            accountId = acc.id,
                                            accountName = acc.accountName,
                                            amount = counted,
                                            paymentMethod = PaymentMethodType.CASH.name,
                                            entryEpochMs = System.currentTimeMillis(),
                                            notes = "Daily Closing $todayYmd • Counted: ${formatMoney(counted, company.currencyCode)} • Book: ${formatMoney(acc.currentBalance, company.currencyCode)} • Variance: ${formatMoney(variance, company.currencyCode)} ${closingNote.ifBlank { "" }}"
                                        )
                                    )
                                    countedCashText = ""
                                    closingNote = ""
                                }
                            ) { Text("Record Daily Cash Closing") }
                        }
                    }
                }
            }
        }
    }

    editingAccount?.let { init ->
        var accName by remember { mutableStateOf(init.accountName) }
        var accType by remember { mutableStateOf(FinanceAccountType.fromRaw(init.accountType)) }
        var bankName by remember { mutableStateOf(init.bankName.orEmpty()) }
        var maskedNo by remember { mutableStateOf(init.accountNumberMasked.orEmpty()) }
        var openBalText by remember { mutableStateOf(init.openingBalance.toString()) }

        AlertDialog(
            onDismissRequest = { editingAccount = null },
            title = { Text(if (init.id.isBlank()) "Create Finance Account" else "Edit ${init.accountName}", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = accName, onValueChange = { accName = it }, label = { Text("Account Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("account_name_input"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FinanceAccountType.entries.forEach { t ->
                            FilterChip(selected = accType == t, onClick = { accType = t }, label = { Text(t.label) })
                        }
                    }
                    if (accType == FinanceAccountType.BANK) {
                        OutlinedTextField(value = bankName, onValueChange = { bankName = it }, label = { Text("Bank Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = maskedNo, onValueChange = { maskedNo = it }, label = { Text("Masked Account # (e.g. ****1234)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (init.id.isBlank()) {
                        OutlinedTextField(value = openBalText, onValueChange = { openBalText = it }, label = { Text("Opening Balance") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = accName.trim().isNotBlank(),
                    modifier = Modifier.testTag("account_save_submit"),
                    onClick = {
                        val open = openBalText.toDoubleOrNull() ?: init.openingBalance
                        onSaveAccount(
                            init.copy(
                                companyId = company.id,
                                accountName = accName.trim(),
                                accountType = accType.name,
                                bankName = bankName.trim().ifBlank { null },
                                accountNumberMasked = maskedNo.trim().ifBlank { null },
                                openingBalance = open,
                                currentBalance = if (init.id.isBlank()) open else init.currentBalance
                            )
                        )
                        editingAccount = null
                    }
                ) { Text("Save Account") }
            },
            dismissButton = { TextButton(onClick = { editingAccount = null }) { Text("Cancel") } }
        )
    }

    if (showNewEntryDialog) {
        NewFinancialEntryDialog(
            company = company,
            accounts = snapshot.financeAccounts.filter { it.active },
            vehicles = snapshot.vehicles.filter { it.active },
            members = snapshot.members.filter { it.isCurrentlyActive() },
            onDismiss = { showNewEntryDialog = false },
            onSubmit = { entry -> onRecordEntry(entry); showNewEntryDialog = false },
            onShowMessage = onShowMessage
        )
    }

    reverseTarget?.let { orig ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reverseTarget = null },
            title = { Text("Reverse ${orig.voucherNo}?", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ledger entries are immutable. This posts an offsetting REVERSAL voucher and restores account balance.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Mandatory Reversal Reason *") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = reason.trim().length >= 3, onClick = {
                    onReverseEntry(orig, reason.trim())
                    reverseTarget = null
                }) { Text("Post Reversal") }
            },
            dismissButton = { TextButton(onClick = { reverseTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun NewFinancialEntryDialog(
    company: CompanyDoc,
    accounts: List<FinanceAccountDoc>,
    vehicles: List<VehicleDoc>,
    members: List<CompanyMemberDoc>,
    onDismiss: () -> Unit,
    onSubmit: (FinancialEntryDoc) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var entryType by remember { mutableStateOf(FinanceEntryType.EXPENSE) }
    var category by remember { mutableStateOf(ExpenseCategory.FUEL) }
    var selectedAccount by remember { mutableStateOf(accounts.firstOrNull()) }
    var selectedVehicle by remember { mutableStateOf<VehicleDoc?>(null) }
    var selectedStaff by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var amountText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var receiptRef by remember { mutableStateOf<String?>(null) }
    var requireApproval by remember { mutableStateOf(false) }

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            PodMediaManager.saveExpenseReceiptFromUri(context, company.id, "rec_${System.currentTimeMillis()}", uri)
                .onSuccess { res ->
                    receiptRef = res.relativeRef
                    onShowMessage("Receipt attached privately inside app storage.")
                }
                .onFailure { onShowMessage(it.localizedMessage ?: "Failed to attach receipt.") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Financial Entry", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Entry Type", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        FinanceEntryType.EXPENSE, FinanceEntryType.CASH_IN, FinanceEntryType.CASH_OUT, FinanceEntryType.PAYMENT_OUT
                    ).forEach { et ->
                        FilterChip(selected = entryType == et, onClick = { entryType = et }, label = { Text(et.label) })
                    }
                }

                if (entryType == FinanceEntryType.EXPENSE) {
                    Text("Expense Category", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExpenseCategory.entries.forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.label) })
                        }
                    }
                }

                Text("Account", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { acc ->
                        FilterChip(selected = selectedAccount?.id == acc.id, onClick = { selectedAccount = acc }, label = { Text(acc.accountName) })
                    }
                }

                if (vehicles.isNotEmpty()) {
                    Text("Link Vehicle (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = selectedVehicle == null, onClick = { selectedVehicle = null }, label = { Text("None") })
                        vehicles.forEach { v ->
                            FilterChip(selected = selectedVehicle?.id == v.id, onClick = { selectedVehicle = v }, label = { Text(v.registrationNumber) })
                        }
                    }
                }

                if (members.isNotEmpty()) {
                    Text("Link Staff (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = selectedStaff == null, onClick = { selectedStaff = null }, label = { Text("None") })
                        members.forEach { m ->
                            FilterChip(selected = selectedStaff?.userId == m.userId, onClick = { selectedStaff = m }, label = { Text(m.displayName) })
                        }
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("finance_amount_input")
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (receiptRef == null) "No receipt attached" else "Receipt stored privately", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { receiptPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text("Attach Receipt")
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = requireApproval, onCheckedChange = { requireApproval = it })
                    Text("Submit for Admin Approval (Pending)", style = MaterialTheme.typography.bodySmall)
                }

                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Description / Payee Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            val amt = amountText.toDoubleOrNull() ?: 0.0
            Button(
                enabled = amt > 0.0 && selectedAccount != null,
                modifier = Modifier.testTag("finance_save_submit"),
                onClick = {
                    val acc = selectedAccount ?: return@Button
                    val pm = if (FinanceAccountType.fromRaw(acc.accountType) == FinanceAccountType.BANK) {
                        PaymentMethodType.BANK_TRANSFER.name
                    } else PaymentMethodType.CASH.name
                    onSubmit(
                        FinancialEntryDoc(
                            companyId = company.id,
                            entryType = entryType.name,
                            accountId = acc.id,
                            accountName = acc.accountName,
                            expenseCategory = if (entryType == FinanceEntryType.EXPENSE) category.name else null,
                            amount = amt,
                            paymentMethod = pm,
                            linkedVehicleId = selectedVehicle?.id,
                            linkedVehicleReg = selectedVehicle?.registrationNumber,
                            linkedStaffUid = selectedStaff?.userId,
                            linkedStaffName = selectedStaff?.displayName,
                            receiptAttachmentRef = receiptRef,
                            approvalStatus = if (requireApproval) FinanceApprovalStatus.PENDING.name else FinanceApprovalStatus.POSTED.name,
                            entryEpochMs = System.currentTimeMillis(),
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Post Entry") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AgingRow(label: String, value: String, bold: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold)
    }
}
