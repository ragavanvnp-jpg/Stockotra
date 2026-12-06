package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Locale

@Composable
fun OperationsScreen(
    snapshot: WorkspaceSnapshot,
    initialTransactionType: TransactionType? = null,
    onClearInitialType: () -> Unit = {},
    onSubmitTransaction: (TransactionDoc) -> Unit,
    onApproveTransaction: (TransactionDoc, TransactionStatus) -> Unit,
    onSaveParty: (PartyDoc) -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenPurchaseCompanies: () -> Unit = {},
    onOpenSmartPurchase: () -> Unit = {},
    onOpenDutyPunch: () -> Unit = {},
    onOpenAttendanceDashboard: () -> Unit = {},
    onOpenSalesBilling: () -> Unit = {},
    onOpenCustomers: () -> Unit = {},
    onOpenDeliveries: () -> Unit = {},
    onOpenVehicles: () -> Unit = {},
    onOpenAccountsExpenses: () -> Unit = {},
    onOpenStaffMaster: () -> Unit = {},
    onOpenSmartTransfer: () -> Unit = {}
) {
    val strings = LocalStockoraStrings.current
    val context = LocalContext.current
    val company = snapshot.activeCompany ?: return

    var subTab by remember { mutableStateOf(0) } // 0: All Ledger, 1: Approvals, 2: Customers & Suppliers
    var creatingTxType by remember { mutableStateOf<TransactionType?>(if (initialTransactionType == TransactionType.TRANSFER) null else initialTransactionType) }
    var editingParty by remember { mutableStateOf<PartyDoc?>(null) }

    LaunchedEffect(initialTransactionType) {
        if (initialTransactionType != null) {
            if (initialTransactionType == TransactionType.TRANSFER) {
                onOpenSmartTransfer()
            } else {
                creatingTxType = initialTransactionType
            }
            onClearInitialType()
        }
    }

    val canCreate = snapshot.hasPermission(Permission.CREATE)
    val canApprove = snapshot.hasPermission(Permission.APPROVE)
    val pendingApprovals = remember(snapshot.transactions) {
        snapshot.transactions.filter { it.status == TransactionStatus.PENDING_APPROVAL.name }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Ledger (${snapshot.transactions.size})") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Approvals (${pendingApprovals.size})") })
            Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Parties (${snapshot.parties.size})") })
        }

        when (subTab) {
            0 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (snapshot.isModuleEnabled(SaasModule.SALES)) {
                                FilledTonalButton(onClick = onOpenSalesBilling) { Text(strings.salesBilling) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.CUSTOMERS) || snapshot.isModuleEnabled(SaasModule.CUSTOMER_ACCOUNTS)) {
                                FilledTonalButton(onClick = onOpenCustomers) { Text(strings.customersBilling) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.DELIVERIES)) {
                                FilledTonalButton(onClick = onOpenDeliveries) { Text(strings.deliveriesDispatch) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.VEHICLES)) {
                                FilledTonalButton(onClick = onOpenVehicles) { Text(strings.vehiclesFleet) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.ACCOUNTS_EXPENSES) || snapshot.isModuleEnabled(SaasModule.EXPENSES)) {
                                FilledTonalButton(onClick = onOpenAccountsExpenses) { Text(strings.accountsExpenses) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.STAFF_MASTER)) {
                                FilledTonalButton(onClick = onOpenStaffMaster) { Text(strings.staffMaster) }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.PURCHASE_COMPANIES) || snapshot.isModuleEnabled(SaasModule.SUPPLIERS)) {
                                FilledTonalButton(onClick = onOpenPurchaseCompanies) { Text("Purchase Companies") }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.PURCHASES)) {
                                FilledTonalButton(onClick = onOpenSmartPurchase) { Text("Smart POs") }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.STAFF_ATTENDANCE)) {
                                FilledTonalButton(onClick = onOpenDutyPunch) { Text("Duty Punch") }
                                if (snapshot.canViewAllStaffSelfies) {
                                    FilledTonalButton(onClick = onOpenAttendanceDashboard) { Text("Attendance Center") }
                                }
                            }
                        }
                    }
                    if (canCreate) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val availableTypes = listOf(
                                    TransactionType.SALE to SaasModule.SALES,
                                    TransactionType.PURCHASE to SaasModule.PURCHASES,
                                    TransactionType.TRANSFER to SaasModule.TRANSFERS,
                                    TransactionType.RETURN to SaasModule.RETURNS,
                                    TransactionType.EXCHANGE to SaasModule.CYLINDER_EXCHANGE,
                                    TransactionType.EXPENSE to SaasModule.EXPENSES,
                                    TransactionType.PAYMENT_IN to SaasModule.PAYMENTS,
                                    TransactionType.PAYMENT_OUT to SaasModule.PAYMENTS
                                ).filter { (type, mod) ->
                                    if (type == TransactionType.EXCHANGE) snapshot.isModuleEnabled(SaasModule.CYLINDER_EXCHANGE) || snapshot.isModuleEnabled(SaasModule.RETURNS)
                                    else snapshot.isModuleEnabled(mod)
                                }
                                availableTypes.forEach { (type, _) ->
                                    Button(
                                        onClick = {
                                            if (type == TransactionType.TRANSFER) onOpenSmartTransfer()
                                            else creatingTxType = type
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("new_tx_${type.name.lowercase()}_button")
                                    ) {
                                        Text("+ ${type.label}")
                                    }
                                }
                            }
                        }
                    }

                    if (snapshot.transactions.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No business transactions yet",
                                hint = "Record sales invoices, purchases, stock transfers, expenses, or payments.",
                                actionLabel = if (canCreate) strings.newSale else null,
                                onAction = if (canCreate) { { creatingTxType = TransactionType.SALE } } else null
                            )
                        }
                    } else {
                        items(snapshot.transactions, key = { it.id }) { tx ->
                            TransactionCard(
                                tx = tx,
                                currencyCode = company.currencyCode,
                                canExport = snapshot.hasPermission(Permission.EXPORT),
                                canApprove = canApprove,
                                onApprove = { onApproveTransaction(tx, TransactionStatus.COMPLETED) },
                                onExportInvoice = {
                                    val report = ReportTable(
                                        title = "Document ${tx.referenceNo}",
                                        subtitle = "${TransactionType.fromRaw(tx.txType).label} • Status: ${tx.status}",
                                        headers = listOf("Reference", "Item", "Qty", "Tax", "Total"),
                                        rows = listOf(
                                            listOf(
                                                tx.referenceNo,
                                                tx.productName ?: TransactionType.fromRaw(tx.txType).label,
                                                "${tx.quantity}",
                                                formatMoney(tx.taxAmount, company.currencyCode),
                                                formatMoney(tx.totalAmount, company.currencyCode)
                                            )
                                        ),
                                        summaryItems = listOf(
                                            "Party" to (tx.partyName ?: "Walk-in / Internal"),
                                            "Paid" to formatMoney(tx.paidAmount, company.currencyCode),
                                            "Balance" to formatMoney((tx.totalAmount - tx.paidAmount).coerceAtLeast(0.0), company.currencyCode)
                                        )
                                    )
                                    val res = ReportExporter.exportBrandedPdf(context, company, report)
                                    res.onSuccess { file ->
                                        ReportExporter.shareFile(context, file, "application/pdf", "Invoice ${tx.referenceNo}")
                                    }.onFailure {
                                        onShowMessage(it.localizedMessage ?: "Failed to generate PDF invoice.")
                                    }
                                }
                            )
                        }
                    }
                }
            }

            1 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            title = "Pending Approvals",
                            subtitle = if (canApprove) "Approve or cancel pending staff requests" else "Requires Approve permission"
                        )
                    }
                    if (pendingApprovals.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No pending approvals",
                                hint = "Drafts or manager-approval orders will appear here."
                            )
                        }
                    } else {
                        items(pendingApprovals, key = { it.id }) { tx ->
                            TransactionCard(
                                tx = tx,
                                currencyCode = company.currencyCode,
                                canExport = false,
                                canApprove = canApprove,
                                onApprove = { onApproveTransaction(tx, TransactionStatus.COMPLETED) },
                                onExportInvoice = {}
                            )
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            title = strings.customersSuppliers,
                            subtitle = "Track balances, VAT IDs, and credit limits",
                            actionLabel = if (canCreate) "+ Add Contact" else null,
                            onAction = if (canCreate) { { editingParty = PartyDoc(companyId = company.id) } } else null
                        )
                    }
                    if (snapshot.parties.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No customers or suppliers yet",
                                hint = "Add customers and suppliers to track receivables, payables, and invoices.",
                                actionLabel = if (canCreate) "+ Add Contact" else null,
                                onAction = if (canCreate) { { editingParty = PartyDoc(companyId = company.id) } } else null
                            )
                        }
                    } else {
                        items(snapshot.parties, key = { it.id }) { party ->
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 2.dp
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(party.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${PartyType.fromRaw(party.partyType).label}${party.phone?.let { " • $it" } ?: ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        party.taxId?.let {
                                            Text("VAT/Tax ID: $it", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            formatMoney(party.balance, company.currencyCode),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (party.balance > 0) AmberWarning else EmeraldSuccess
                                        )
                                        Text(
                                            "Limit: ${formatMoney(party.creditLimit, company.currencyCode)}",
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
    }

    creatingTxType?.let { type ->
        NewTransactionDialog(
            txType = type,
            company = company,
            products = snapshot.products,
            parties = snapshot.parties,
            locations = snapshot.locations,
            canAutoComplete = canApprove || type == TransactionType.SALE || type == TransactionType.EXPENSE,
            onDismiss = { creatingTxType = null },
            onSubmit = { tx ->
                creatingTxType = null
                onSubmitTransaction(tx)
            }
        )
    }

    editingParty?.let { initial ->
        PartyEditorDialog(
            initial = initial,
            company = company,
            onDismiss = { editingParty = null },
            onSave = { p ->
                editingParty = null
                onSaveParty(p)
            }
        )
    }
}

@Composable
private fun TransactionCard(
    tx: TransactionDoc,
    currencyCode: String,
    canExport: Boolean,
    canApprove: Boolean,
    onApprove: () -> Unit,
    onExportInvoice: () -> Unit
) {
    val type = TransactionType.fromRaw(tx.txType)
    val status = TransactionStatus.fromRaw(tx.status)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        shadowElevation = 2.dp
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
                Column(Modifier.weight(1f)) {
                    Text("${tx.referenceNo} • ${type.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        listOfNotNull(tx.productName, tx.partyName, tx.createdByName).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = status.label,
                    containerColor = when (status) {
                        TransactionStatus.COMPLETED -> stockoraSuccessBg()
                        TransactionStatus.PENDING_APPROVAL -> stockoraWarningBg()
                        TransactionStatus.CANCELLED -> stockoraDangerBg()
                        TransactionStatus.DRAFT -> stockoraLavenderChipBg()
                    },
                    contentColor = when (status) {
                        TransactionStatus.COMPLETED -> stockoraSuccessColor()
                        TransactionStatus.PENDING_APPROVAL -> stockoraWarningColor()
                        TransactionStatus.CANCELLED -> stockoraDangerColor()
                        TransactionStatus.DRAFT -> stockoraLavenderTextColor()
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Qty: ${tx.quantity} • Total: ${formatMoney(tx.totalAmount, currencyCode)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (status == TransactionStatus.PENDING_APPROVAL && canApprove) {
                        FilledTonalButton(onClick = onApprove) {
                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Approve")
                        }
                    }
                    if (canExport) {
                        IconButton(onClick = onExportInvoice) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = "Export PDF Invoice")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewTransactionDialog(
    txType: TransactionType,
    company: CompanyDoc,
    products: List<ProductDoc>,
    parties: List<PartyDoc>,
    locations: List<LocationDoc>,
    canAutoComplete: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (TransactionDoc) -> Unit
) {
    var selectedProduct by remember { mutableStateOf(products.firstOrNull()) }
    var selectedParty by remember { mutableStateOf<PartyDoc?>(null) }
    var sourceLoc by remember { mutableStateOf(locations.firstOrNull()) }
    var targetLoc by remember { mutableStateOf(locations.getOrNull(1)) }
    var qtyText by remember { mutableStateOf("1") }
    var unitPriceText by remember {
        mutableStateOf(
            when (txType) {
                TransactionType.PURCHASE -> (selectedProduct?.costPrice ?: 0.0).toString()
                TransactionType.SALE -> (selectedProduct?.sellingPrice ?: 0.0).toString()
                else -> "0.0"
            }
        )
    }
    var discountText by remember { mutableStateOf("0.0") }
    var paidText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var requireApproval by remember { mutableStateOf(!canAutoComplete) }

    val qty = (qtyText.toLongOrNull() ?: 1L).coerceAtLeast(1L)
    val unitPrice = (unitPriceText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val discount = (discountText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val subtotal = (qty * unitPrice - discount).coerceAtLeast(0.0)
    val taxRate = if (txType == TransactionType.SALE || txType == TransactionType.PURCHASE) company.taxRatePercent else 0.0
    val taxAmount = subtotal * (taxRate / 100.0)
    val totalAmount = subtotal + taxAmount
    val paidAmount = paidText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: totalAmount

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New ${txType.label}", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (products.isNotEmpty() && txType != TransactionType.EXPENSE && txType != TransactionType.PAYMENT_IN && txType != TransactionType.PAYMENT_OUT) {
                    Text("Select Product", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        products.forEach { p ->
                            FilterChip(
                                selected = selectedProduct?.id == p.id,
                                onClick = {
                                    selectedProduct = p
                                    unitPriceText = if (txType == TransactionType.PURCHASE) p.costPrice.toString() else p.sellingPrice.toString()
                                },
                                label = { Text("${p.name} (${p.stockQuantity})") }
                            )
                        }
                    }
                }

                if (parties.isNotEmpty()) {
                    Text("Customer / Supplier (Optional)", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = selectedParty == null, onClick = { selectedParty = null }, label = { Text("Walk-in") })
                        parties.forEach { p ->
                            FilterChip(selected = selectedParty?.id == p.id, onClick = { selectedParty = p }, label = { Text(p.name) })
                        }
                    }
                }

                if (txType == TransactionType.TRANSFER && locations.size >= 2) {
                    Text("From -> To Location", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        locations.forEach { l ->
                            FilterChip(selected = sourceLoc?.id == l.id, onClick = { sourceLoc = l }, label = { Text("From: ${l.code}") })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        locations.forEach { l ->
                            FilterChip(selected = targetLoc?.id == l.id, onClick = { targetLoc = l }, label = { Text("To: ${l.code}") })
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = qtyText, onValueChange = { qtyText = it }, label = { Text("Qty") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = unitPriceText, onValueChange = { unitPriceText = it }, label = { Text("Amount / Unit") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = discountText, onValueChange = { discountText = it }, label = { Text("Discount") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = { paidText = it },
                        label = { Text("Paid (${String.format(Locale.US, "%.2f", totalAmount)})") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes / Reference") }, modifier = Modifier.fillMaxWidth())

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = requireApproval, onCheckedChange = { requireApproval = it })
                    Text("Submit for Manager Approval", style = MaterialTheme.typography.bodySmall)
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = stockoraLavenderChipBg(),
                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("VAT (${taxRate}%): ${formatMoney(taxAmount, company.currencyCode)}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Grand Total: ${formatMoney(totalAmount, company.currencyCode)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = stockoraHighlightTextColor()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("submit_transaction_button"),
                onClick = {
                    val ref = "${txType.name.take(3)}-${System.currentTimeMillis().toString().takeLast(6)}"
                    onSubmit(
                        TransactionDoc(
                            companyId = company.id,
                            referenceNo = ref,
                            txType = txType.name,
                            status = if (requireApproval) TransactionStatus.PENDING_APPROVAL.name else TransactionStatus.COMPLETED.name,
                            productId = selectedProduct?.id,
                            productName = selectedProduct?.name,
                            quantity = qty,
                            unitPrice = unitPrice,
                            taxAmount = taxAmount,
                            discountAmount = discount,
                            totalAmount = totalAmount,
                            paidAmount = paidAmount,
                            partyId = selectedParty?.id,
                            partyName = selectedParty?.name,
                            sourceLocationId = sourceLoc?.id,
                            targetLocationId = targetLoc?.id,
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Post ${txType.label}") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PartyEditorDialog(
    initial: PartyDoc,
    company: CompanyDoc,
    onDismiss: () -> Unit,
    onSave: (PartyDoc) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var partyType by remember { mutableStateOf(PartyType.fromRaw(initial.partyType)) }
    var phone by remember { mutableStateOf(initial.phone.orEmpty()) }
    var email by remember { mutableStateOf(initial.email.orEmpty()) }
    var taxId by remember { mutableStateOf(initial.taxId.orEmpty()) }
    var creditLimitText by remember { mutableStateOf(initial.creditLimit.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Customer / Supplier", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PartyType.entries.forEach { t ->
                        FilterChip(selected = partyType == t, onClick = { partyType = t }, label = { Text(t.label) })
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name *") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") }, singleLine = true)
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                OutlinedTextField(value = taxId, onValueChange = { taxId = it }, label = { Text("VAT / Tax ID") }, singleLine = true)
                OutlinedTextField(value = creditLimitText, onValueChange = { creditLimitText = it }, label = { Text("Credit Limit (${company.currencyCode})") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().length >= 2,
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            partyType = partyType.name,
                            phone = phone.trim().ifBlank { null },
                            email = email.trim().ifBlank { null },
                            taxId = taxId.trim().ifBlank { null },
                            creditLimit = (creditLimitText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
