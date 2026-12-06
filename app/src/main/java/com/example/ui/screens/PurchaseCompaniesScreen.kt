package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.model.CompanyDoc
import com.example.domain.model.PurchaseOrderDoc
import com.example.domain.model.SupplierDoc
import com.example.domain.model.formatMoney
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot

@Composable
fun PurchaseCompaniesScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveSupplier: (SupplierDoc) -> Unit,
    onRecordPayment: (supplierId: String, poId: String?, amount: Double, notes: String?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") } // ALL, PAYABLE, ACTIVE
    var editingSupplier by remember { mutableStateOf<SupplierDoc?>(null) }
    var selectedProfile by remember { mutableStateOf<SupplierDoc?>(null) }
    var paymentTarget by remember { mutableStateOf<SupplierDoc?>(null) }

    val filtered = remember(snapshot.suppliers, search, filterMode) {
        snapshot.suppliers.filter { s ->
            val matchesQuery = search.isBlank() ||
                s.companyName.contains(search, ignoreCase = true) ||
                s.supplierCode.contains(search, ignoreCase = true) ||
                (s.vatTrnNumber?.contains(search, ignoreCase = true) == true) ||
                (s.mobile?.contains(search, ignoreCase = true) == true)
            val matchesFilter = when (filterMode) {
                "PAYABLE" -> s.currentBalance > 0.01
                "ACTIVE" -> s.active
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    val totalPurchased = remember(snapshot.suppliers) { snapshot.suppliers.sumOf { it.totalPurchased } }
    val totalOutstanding = remember(snapshot.suppliers) { snapshot.suppliers.sumOf { it.currentBalance } }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Purchase Companies", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("purchase_companies_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (snapshot.canManagePurchasesAndSuppliers) {
                        IconButton(
                            onClick = { editingSupplier = SupplierDoc(companyId = company.id) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_supplier_button")
                        ) {
                            Icon(Icons.Default.AddBusiness, contentDescription = "Add supplier")
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            if (snapshot.isViewOnlyOwner) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraLavenderChipBg(),
                        border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Owner Monitoring Mode: View supplier balances & export statements (Company Admin manages creation/payments).",
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraLavenderTextColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiMetricCard(
                        title = "Suppliers",
                        value = "${snapshot.suppliers.size}",
                        subtitle = "${snapshot.suppliers.count { it.active }} active",
                        icon = Icons.Default.Business,
                        accentColor = ElectricLavender,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = "Payable",
                        value = formatMoney(totalOutstanding, company.currencyCode),
                        subtitle = "Purchased: ${formatMoney(totalPurchased, company.currencyCode)}",
                        icon = Icons.Default.AccountBalanceWallet,
                        accentColor = if (totalOutstanding > 0) stockoraWarningColor() else stockoraSuccessColor(),
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search supplier name, code, VAT/TRN, mobile") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("supplier_search_input")
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(
                        listOf(
                            "ALL" to "All (${snapshot.suppliers.size})",
                            "PAYABLE" to "With Balance",
                            "ACTIVE" to "Active Only"
                        )
                    ) { (key, label) ->
                        FilterChip(
                            selected = filterMode == key,
                            onClick = { filterMode = key },
                            label = { Text(label) }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateView(
                        title = "No Suppliers Found",
                        hint = "Register vendor purchase companies with VAT/TRN, payment terms, credit limits, and opening balances.",
                        actionLabel = if (snapshot.canManagePurchasesAndSuppliers) "Add Purchase Company" else null,
                        onAction = { editingSupplier = SupplierDoc(companyId = company.id) }
                    )
                }
            } else {
                items(filtered, key = { it.id }) { supplier ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedProfile = supplier }
                            .testTag("supplier_card_${supplier.supplierCode}"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!supplier.logoRef.isNullOrBlank()) {
                                AsyncImage(
                                    model = supplier.logoRef,
                                    contentDescription = "${supplier.companyName} logo",
                                    modifier = Modifier.size(46.dp).clip(MaterialTheme.shapes.small),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = stockoraLavenderChipBg(),
                                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            supplier.companyName.take(2).uppercase(),
                                            fontWeight = FontWeight.Bold,
                                            color = stockoraLavenderTextColor()
                                        )
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(supplier.companyName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${supplier.supplierCode} • Terms: ${supplier.paymentTermsDays}d${supplier.vatTrnNumber?.let { " • TRN: $it" } ?: ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                supplier.lastPurchaseEpochMs?.let { ts ->
                                    Text(
                                        "Last Purchase: ${AttendanceCalculator.formatDubaiDateYmd(ts)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    formatMoney(supplier.currentBalance, company.currencyCode),
                                    fontWeight = FontWeight.Bold,
                                    color = if (supplier.currentBalance > 0) stockoraWarningColor() else stockoraSuccessColor()
                                )
                                StatusPill(
                                    text = if (supplier.active) "Active" else "Inactive",
                                    containerColor = if (supplier.active) stockoraSuccessBg() else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (supplier.active) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selectedProfile?.let { sup ->
        val supPos = snapshot.purchaseOrders.filter { it.supplierId == sup.id }
        SupplierProfileDialog(
            company = company,
            supplier = sup,
            purchases = supPos,
            canManage = snapshot.canManagePurchasesAndSuppliers,
            onDismiss = { selectedProfile = null },
            onEdit = {
                selectedProfile = null
                editingSupplier = sup
            },
            onRecordPayment = {
                selectedProfile = null
                paymentTarget = sup
            },
            onExportStatement = { asExcel ->
                val table = buildSupplierStatementTable(company, sup, supPos)
                val res = if (asExcel) {
                    ReportExporter.exportCsv(context, company, table, asExcelCompatible = true)
                } else {
                    ReportExporter.exportBrandedPdf(context, company, table)
                }
                res.onSuccess { file ->
                    ReportExporter.shareFile(
                        context,
                        file,
                        if (asExcel) "application/vnd.ms-excel" else "application/pdf",
                        "${sup.companyName} Statement"
                    )
                }.onFailure { onShowMessage(it.localizedMessage ?: "Export failed.") }
            }
        )
    }

    editingSupplier?.let { sup ->
        SupplierEditorDialog(
            initial = sup,
            existing = snapshot.suppliers,
            onDismiss = { editingSupplier = null },
            onSave = { updated ->
                editingSupplier = null
                onSaveSupplier(updated)
            }
        )
    }

    paymentTarget?.let { sup ->
        SupplierPaymentDialog(
            company = company,
            supplier = sup,
            onDismiss = { paymentTarget = null },
            onConfirm = { amount, notes ->
                paymentTarget = null
                onRecordPayment(sup.id, null, amount, notes)
            }
        )
    }
}

private fun buildSupplierStatementTable(
    company: CompanyDoc,
    supplier: SupplierDoc,
    purchases: List<PurchaseOrderDoc>
): ReportTable {
    return ReportTable(
        title = "Supplier Statement: ${supplier.companyName}",
        subtitle = "Code: ${supplier.supplierCode} • TRN: ${supplier.vatTrnNumber ?: "N/A"}",
        headers = listOf("PO Number", "Invoice", "Status", "Total", "Paid", "Pay Status"),
        rows = purchases.map { po ->
            listOf(
                po.poNumber,
                po.supplierInvoiceNo ?: "-",
                po.status,
                formatMoney(po.grandTotal, company.currencyCode),
                formatMoney(po.paidAmount, company.currencyCode),
                po.paymentStatus
            )
        },
        summaryItems = listOf(
            "Purchased" to formatMoney(supplier.totalPurchased, company.currencyCode),
            "Paid" to formatMoney(supplier.totalPaid, company.currencyCode),
            "Balance Due" to formatMoney(supplier.currentBalance, company.currencyCode)
        )
    )
}

@Composable
private fun SupplierProfileDialog(
    company: CompanyDoc,
    supplier: SupplierDoc,
    purchases: List<PurchaseOrderDoc>,
    canManage: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onRecordPayment: () -> Unit,
    onExportStatement: (Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(supplier.companyName, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Code: ${supplier.supplierCode} | Contact: ${supplier.contactPerson ?: "-"}")
                Text("Mobile: ${supplier.mobile ?: "-"} | Email: ${supplier.email ?: "-"}")
                Text("Address: ${supplier.address ?: "-"}, ${supplier.country ?: ""}")
                Text("VAT/TRN: ${supplier.vatTrnNumber ?: "-"} | Terms: ${supplier.paymentTermsDays} days")
                HorizontalDivider()
                Text("Total Purchased: ${formatMoney(supplier.totalPurchased, company.currencyCode)}", fontWeight = FontWeight.SemiBold)
                Text("Total Paid: ${formatMoney(supplier.totalPaid, company.currencyCode)}", color = stockoraSuccessColor())
                Text("Outstanding Balance: ${formatMoney(supplier.currentBalance, company.currencyCode)}", fontWeight = FontWeight.Bold, color = if (supplier.currentBalance > 0) stockoraWarningColor() else stockoraSuccessColor())
                Text("Credit Limit: ${formatMoney(supplier.creditLimit, company.currencyCode)}", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Purchase History (${purchases.size})", fontWeight = FontWeight.Bold)
                if (purchases.isEmpty()) {
                    Text("No purchase orders recorded yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    purchases.take(6).forEach { po ->
                        Text(
                            "• ${po.poNumber} (${po.status}) • ${formatMoney(po.grandTotal, company.currencyCode)} [${po.paymentStatus}]",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onExportStatement(false) }, modifier = Modifier.weight(1f)) {
                        Text("PDF Statement")
                    }
                    OutlinedButton(onClick = { onExportStatement(true) }, modifier = Modifier.weight(1f)) {
                        Text("Excel")
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canManage) {
                    TextButton(onClick = onEdit) { Text("Edit") }
                    Button(onClick = onRecordPayment) { Text("Pay") }
                } else {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        },
        dismissButton = {
            if (canManage) TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun SupplierEditorDialog(
    initial: SupplierDoc,
    existing: List<SupplierDoc>,
    onDismiss: () -> Unit,
    onSave: (SupplierDoc) -> Unit
) {
    var name by remember { mutableStateOf(initial.companyName) }
    var code by remember { mutableStateOf(initial.supplierCode) }
    var contact by remember { mutableStateOf(initial.contactPerson ?: "") }
    var mobile by remember { mutableStateOf(initial.mobile ?: "") }
    var email by remember { mutableStateOf(initial.email ?: "") }
    var address by remember { mutableStateOf(initial.address ?: "") }
    var country by remember { mutableStateOf(initial.country ?: "UAE") }
    var trn by remember { mutableStateOf(initial.vatTrnNumber ?: "") }
    var terms by remember { mutableStateOf(initial.paymentTermsDays.toString()) }
    var creditLimit by remember { mutableStateOf(initial.creditLimit.toString()) }
    var openingBal by remember { mutableStateOf(initial.openingBalance.toString()) }
    var logoUri by remember { mutableStateOf(initial.logoRef ?: "") }
    var notes by remember { mutableStateOf(initial.notes ?: "") }
    var active by remember { mutableStateOf(initial.active) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { logoUri = it.toString() }
    }

    val isDup = remember(name, code, existing) {
        val n = name.trim().lowercase()
        val c = code.trim().uppercase()
        existing.any {
            it.id != initial.id && (
                (n.isNotBlank() && it.companyName.trim().lowercase() == n) ||
                    (c.isNotBlank() && it.supplierCode.trim().uppercase() == c)
                )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "New Purchase Company" else "Edit Supplier", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isDup) {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraDangerBg()) {
                        Text(
                            "Duplicate supplier company name or code detected.",
                            color = stockoraDangerColor(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Company Name *") }, singleLine = true)
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Supplier Code *") }, singleLine = true)
                OutlinedTextField(value = contact, onValueChange = { contact = it }, label = { Text("Contact Person") }, singleLine = true)
                OutlinedTextField(value = mobile, onValueChange = { mobile = it }, label = { Text("Phone / Mobile") }, singleLine = true)
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") })
                OutlinedTextField(value = country, onValueChange = { country = it }, label = { Text("Country") }, singleLine = true)
                OutlinedTextField(value = trn, onValueChange = { trn = it }, label = { Text("VAT / TRN / Tax No.") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = terms,
                        onValueChange = { terms = it },
                        label = { Text("Terms (days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = creditLimit,
                        onValueChange = { creditLimit = it },
                        label = { Text("Credit Limit") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (initial.id.isBlank()) {
                    OutlinedTextField(
                        value = openingBal,
                        onValueChange = { openingBal = it },
                        label = { Text("Opening Balance") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Image, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (logoUri.isBlank()) "Pick Supplier Logo (Photo Picker)" else "Logo Attached ✓")
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = active, onCheckedChange = { active = it })
                    Text("Supplier Active")
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().length >= 2 && !isDup,
                onClick = {
                    val ob = openingBal.toDoubleOrNull() ?: initial.openingBalance
                    onSave(
                        initial.copy(
                            companyName = name.trim(),
                            supplierCode = code.trim(),
                            contactPerson = contact.trim(),
                            mobile = mobile.trim(),
                            email = email.trim(),
                            address = address.trim(),
                            country = country.trim(),
                            vatTrnNumber = trn.trim(),
                            paymentTermsDays = terms.toIntOrNull() ?: 30,
                            creditLimit = creditLimit.toDoubleOrNull() ?: 0.0,
                            openingBalance = ob,
                            currentBalance = if (initial.id.isBlank()) ob else initial.currentBalance,
                            logoRef = logoUri.trim(),
                            notes = notes.trim(),
                            active = active
                        )
                    )
                }
            ) { Text("Save Supplier") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SupplierPaymentDialog(
    company: CompanyDoc,
    supplier: SupplierDoc,
    onDismiss: () -> Unit,
    onConfirm: (Double, String?) -> Unit
) {
    var amountStr by remember { mutableStateOf(supplier.currentBalance.coerceAtLeast(0.0).toString()) }
    var notes by remember { mutableStateOf("Supplier settlement") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pay ${supplier.companyName}", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Current Payable: ${formatMoney(supplier.currentBalance, company.currencyCode)}", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Payment Amount (${company.currencyCode})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Reference / Notes") })
            }
        },
        confirmButton = {
            val amt = amountStr.toDoubleOrNull() ?: 0.0
            Button(enabled = amt > 0.0, onClick = { onConfirm(amt, notes) }) { Text("Record Payment") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
