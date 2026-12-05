package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.ExpiryAlertState
import com.example.domain.logic.StockInventoryLogic
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.viewmodel.WorkspaceSnapshot

enum class ReportKind(val label: String) {
    STOCK_SUMMARY("Stock Summary"),
    INVENTORY_VALUATION("FIFO / Avg Valuation"),
    EXPIRY_ALERTS("Expiry Alerts"),
    STOCK_MOVEMENT("Stock Movement"),
    PURCHASE_ORDERS_DETAIL("PO & Receiving"),
    SUPPLIER_STATEMENTS("Supplier Ledger"),
    ATTENDANCE_REPORT("Staff Attendance"),
    PURCHASE_REPORT("Purchase Report"),
    SALES_REPORT("Sales Report"),
    PROFIT_AND_LOSS("Profit & Loss"),
    CUSTOMER_BALANCES("Customer Balances"),
    SUPPLIER_BALANCES("Supplier Balances"),
    WAREHOUSE_REPORT("Warehouse Report"),
    STAFF_ACTIVITY("Staff Activity"),
    AUDIT_HISTORY("Audit History")
}

@Composable
fun ReportsScreen(
    snapshot: WorkspaceSnapshot,
    onShowMessage: (String) -> Unit,
    onOpenAiAdvisor: () -> Unit = {}
) {
    val strings = LocalStockoraStrings.current
    val context = LocalContext.current
    val company = snapshot.activeCompany ?: return
    val canExport = snapshot.hasPermission(Permission.EXPORT)

    var selectedKind by remember { mutableStateOf(ReportKind.STOCK_SUMMARY) }
    var selectedCostingMethod by remember { mutableStateOf(CostingMethod.WEIGHTED_AVG) }

    val reportTable = remember(selectedKind, selectedCostingMethod, snapshot, company) {
        buildReportTable(selectedKind, selectedCostingMethod, company, snapshot)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = strings.navReports,
                subtitle = "Branded PDF, Excel (.xls) & CSV exports for ${company.name}",
                actionLabel = "AI Audit",
                onAction = onOpenAiAdvisor
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReportKind.entries.forEach { kind ->
                    FilterChip(
                        selected = selectedKind == kind,
                        onClick = { selectedKind = kind },
                        label = { Text(kind.label) },
                        modifier = Modifier.testTag("report_chip_${kind.name.lowercase()}")
                    )
                }
            }
        }

        if (selectedKind == ReportKind.INVENTORY_VALUATION || selectedKind == ReportKind.STOCK_SUMMARY) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CostingMethod.entries.forEach { method ->
                        FilterChip(
                            selected = selectedCostingMethod == method,
                            onClick = { selectedCostingMethod = method },
                            label = { Text(method.label) }
                        )
                    }
                }
            }
        }

        if (canExport) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            ReportExporter.exportBrandedPdf(context, company, reportTable)
                                .onSuccess { file ->
                                    ReportExporter.shareFile(context, file, "application/pdf", reportTable.title)
                                }
                                .onFailure { onShowMessage(it.localizedMessage ?: "PDF export failed") }
                        },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("export_pdf_button")
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PDF")
                    }
                    OutlinedButton(
                        onClick = {
                            ReportExporter.exportCsv(context, company, reportTable, asExcelCompatible = false)
                                .onSuccess { file ->
                                    ReportExporter.shareFile(context, file, "text/csv", reportTable.title)
                                }
                                .onFailure { onShowMessage(it.localizedMessage ?: "CSV export failed") }
                        },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("export_csv_button")
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("CSV")
                    }
                    OutlinedButton(
                        onClick = {
                            ReportExporter.exportCsv(context, company, reportTable, asExcelCompatible = true)
                                .onSuccess { file ->
                                    ReportExporter.shareFile(context, file, "application/vnd.ms-excel", reportTable.title)
                                }
                                .onFailure { onShowMessage(it.localizedMessage ?: "Excel export failed") }
                        },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("export_excel_button")
                    ) {
                        Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Excel")
                    }
                }
            }
        }

        if (reportTable.summaryItems.isNotEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(reportTable.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(reportTable.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider()
                        reportTable.summaryItems.forEach { (k, v) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(k, style = MaterialTheme.typography.bodyMedium)
                                Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                reportTable.headers.forEach { h ->
                    Text(
                        text = h,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        items(reportTable.rows) { row ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    row.forEach { cell ->
                        Text(
                            text = cell,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

private fun buildReportTable(
    kind: ReportKind,
    costingMethod: CostingMethod,
    company: CompanyDoc,
    snapshot: WorkspaceSnapshot
): ReportTable {
    val cur = company.currencyCode
    return when (kind) {
        ReportKind.STOCK_SUMMARY -> ReportTable(
            title = "Stock Summary Report (${costingMethod.label})",
            subtitle = "${company.name} • ${snapshot.products.size} SKUs",
            headers = listOf("SKU", "Product", "Qty", "Value"),
            rows = snapshot.products.map {
                val valAmt = StockInventoryLogic.calculateProductValuation(it, snapshot.stockMovements, costingMethod)
                listOf(it.sku, it.name, "${it.stockQuantity} ${it.unitOfMeasure}", formatMoney(valAmt, cur))
            },
            summaryItems = listOf(
                "Total Units" to "${snapshot.products.sumOf { it.stockQuantity }}",
                "Inventory Cost Value" to formatMoney(
                    snapshot.products.sumOf { StockInventoryLogic.calculateProductValuation(it, snapshot.stockMovements, costingMethod) },
                    cur
                ),
                "Retail Valuation" to formatMoney(snapshot.products.sumOf { it.stockQuantity * it.sellingPrice }, cur)
            )
        )

        ReportKind.INVENTORY_VALUATION -> ReportTable(
            title = "Inventory Valuation (${costingMethod.label})",
            subtitle = "${company.name} • ${snapshot.products.size} SKUs",
            headers = listOf("SKU", "Product", "Qty", "Valuation"),
            rows = snapshot.products.map { p ->
                val valAmt = StockInventoryLogic.calculateProductValuation(p, snapshot.stockMovements, costingMethod)
                listOf(p.sku, p.name, "${p.stockQuantity}", formatMoney(valAmt, cur))
            },
            summaryItems = listOf(
                "Method" to costingMethod.label,
                "Total Asset Value" to formatMoney(
                    snapshot.products.sumOf { StockInventoryLogic.calculateProductValuation(it, snapshot.stockMovements, costingMethod) },
                    cur
                )
            )
        )

        ReportKind.EXPIRY_ALERTS -> {
            val trackedExpiry = snapshot.products.filter { it.expiryDateEpochMs != null && it.expiryDateEpochMs > 0L }
            ReportTable(
                title = "Expiry Alerts Report",
                subtitle = "${trackedExpiry.size} SKUs with expiry tracking",
                headers = listOf("SKU", "Product", "Expiry", "Status"),
                rows = trackedExpiry.map { p ->
                    val state = StockInventoryLogic.classifyExpiry(p.expiryDateEpochMs)
                    listOf(
                        p.sku,
                        p.name,
                        p.expiryDateEpochMs?.let { AttendanceCalculator.formatDubaiDateYmd(it) } ?: "-",
                        state.label
                    )
                },
                summaryItems = listOf(
                    "Expired" to "${trackedExpiry.count { StockInventoryLogic.classifyExpiry(it.expiryDateEpochMs) == ExpiryAlertState.EXPIRED }}",
                    "Expiring Soon" to "${trackedExpiry.count { StockInventoryLogic.classifyExpiry(it.expiryDateEpochMs) == ExpiryAlertState.EXPIRING_SOON }}"
                )
            )
        }

        ReportKind.STOCK_MOVEMENT -> {
            val movRows = snapshot.stockMovements.map { m ->
                listOf(m.referenceNo, m.movementType, m.productName, "+${m.qtyIn}/-${m.qtyOut} -> ${m.newStock}")
            }
            val txRows = if (movRows.isEmpty()) {
                snapshot.transactions.map {
                    listOf(it.referenceNo, TransactionType.fromRaw(it.txType).label, it.productName ?: "-", "${it.quantity}")
                }
            } else movRows
            ReportTable(
                title = "Stock Movement Ledger",
                subtitle = "${txRows.size} recorded movements",
                headers = listOf("Ref", "Type", "Item", "Qty"),
                rows = txRows,
                summaryItems = listOf("Movements" to "${txRows.size}")
            )
        }

        ReportKind.PURCHASE_ORDERS_DETAIL -> ReportTable(
            title = "Smart Purchase Orders Report",
            subtitle = "${snapshot.purchaseOrders.size} Purchase Documents",
            headers = listOf("PO #", "Supplier", "Status", "Grand Total"),
            rows = snapshot.purchaseOrders.map { po ->
                listOf(po.poNumber, po.supplierName, po.status, formatMoney(po.grandTotal, cur))
            },
            summaryItems = listOf(
                "Total PO Value" to formatMoney(snapshot.purchaseOrders.sumOf { it.grandTotal }, cur),
                "Received Value" to formatMoney(snapshot.purchaseOrders.filter { it.status == PurchaseStatus.RECEIVED.name || it.status == PurchaseStatus.PARTIALLY_RECEIVED.name }.sumOf { it.grandTotal }, cur)
            )
        )

        ReportKind.SUPPLIER_STATEMENTS -> ReportTable(
            title = "Supplier Ledger & Balances",
            subtitle = "${snapshot.suppliers.size} purchase companies",
            headers = listOf("Code", "Supplier", "Purchased", "Balance Due"),
            rows = snapshot.suppliers.map { s ->
                listOf(s.supplierCode, s.companyName, formatMoney(s.totalPurchased, cur), formatMoney(s.currentBalance, cur))
            },
            summaryItems = listOf(
                "Total Purchased" to formatMoney(snapshot.suppliers.sumOf { it.totalPurchased }, cur),
                "Total Payable" to formatMoney(snapshot.suppliers.sumOf { it.currentBalance }, cur)
            )
        )

        ReportKind.ATTENDANCE_REPORT -> ReportTable(
            title = "Staff Duty Attendance Report (Asia/Dubai)",
            subtitle = "${snapshot.attendancePunches.size} logged punches",
            headers = listOf("Staff", "Date", "Punch", "GPS / OT"),
            rows = snapshot.attendancePunches.map { p ->
                listOf(
                    p.staffName,
                    "${p.localDateYmd} ${AttendanceCalculator.formatDubaiTimeHm(p.deviceCapturedEpochMs)}",
                    p.punchType,
                    "${p.gpsStatus}${p.overtimeMinutes.takeIf { it > 0 }?.let { " • OT ${it}m" } ?: ""}"
                )
            },
            summaryItems = listOf(
                "Total Punches" to "${snapshot.attendancePunches.size}",
                "Total Overtime Min" to "${snapshot.attendancePunches.sumOf { it.overtimeMinutes }}"
            )
        )

        ReportKind.PURCHASE_REPORT -> {
            val purchases = snapshot.transactions.filter { it.txType == TransactionType.PURCHASE.name }
            ReportTable(
                title = "Purchase Report",
                subtitle = "${purchases.size} purchase transactions",
                headers = listOf("Ref", "Supplier", "Qty", "Total"),
                rows = purchases.map { listOf(it.referenceNo, it.partyName ?: "-", "${it.quantity}", formatMoney(it.totalAmount, cur)) },
                summaryItems = listOf("Total Purchases" to formatMoney(purchases.sumOf { it.totalAmount }, cur))
            )
        }

        ReportKind.SALES_REPORT -> {
            val sales = snapshot.transactions.filter { it.txType == TransactionType.SALE.name }
            ReportTable(
                title = "Sales & VAT Report",
                subtitle = "${sales.size} sales invoices",
                headers = listOf("Ref", "Customer", "VAT", "Total"),
                rows = sales.map { listOf(it.referenceNo, it.partyName ?: "Walk-in", formatMoney(it.taxAmount, cur), formatMoney(it.totalAmount, cur)) },
                summaryItems = listOf(
                    "Gross Sales" to formatMoney(sales.sumOf { it.totalAmount }, cur),
                    "Collected VAT" to formatMoney(sales.sumOf { it.taxAmount }, cur)
                )
            )
        }

        ReportKind.PROFIT_AND_LOSS -> {
            val revenue = snapshot.transactions.filter { it.txType == TransactionType.SALE.name }.sumOf { it.totalAmount }
            val cogs = snapshot.transactions.filter { it.txType == TransactionType.PURCHASE.name }.sumOf { it.totalAmount }
            val expenses = snapshot.transactions.filter { it.txType == TransactionType.EXPENSE.name }.sumOf { it.totalAmount }
            val net = revenue - cogs - expenses
            ReportTable(
                title = "Profit & Loss Statement",
                subtitle = company.name,
                headers = listOf("Category", "Amount"),
                rows = listOf(
                    listOf("Sales Revenue", formatMoney(revenue, cur)),
                    listOf("Purchases / COGS", formatMoney(cogs, cur)),
                    listOf("Operating Expenses", formatMoney(expenses, cur)),
                    listOf("Net Operating Profit", formatMoney(net, cur))
                ),
                summaryItems = listOf("Net Profit" to formatMoney(net, cur))
            )
        }

        ReportKind.CUSTOMER_BALANCES -> {
            val customers = snapshot.parties.filter { it.partyType == PartyType.CUSTOMER.name }
            ReportTable(
                title = "Customer Receivables",
                subtitle = "${customers.size} customers",
                headers = listOf("Customer", "Phone", "Balance", "Limit"),
                rows = customers.map { listOf(it.name, it.phone ?: "-", formatMoney(it.balance, cur), formatMoney(it.creditLimit, cur)) },
                summaryItems = listOf("Total Receivables" to formatMoney(customers.sumOf { it.balance }, cur))
            )
        }

        ReportKind.SUPPLIER_BALANCES -> {
            val suppliers = snapshot.parties.filter { it.partyType == PartyType.SUPPLIER.name }
            ReportTable(
                title = "Supplier Payables",
                subtitle = "${suppliers.size} suppliers",
                headers = listOf("Supplier", "Phone", "Balance", "Limit"),
                rows = suppliers.map { listOf(it.name, it.phone ?: "-", formatMoney(it.balance, cur), formatMoney(it.creditLimit, cur)) },
                summaryItems = listOf("Total Payables" to formatMoney(suppliers.sumOf { it.balance }, cur))
            )
        }

        ReportKind.WAREHOUSE_REPORT -> ReportTable(
            title = "Branches & Warehouses",
            subtitle = "${snapshot.locations.size} sites",
            headers = listOf("Code", "Name", "Type", "Status"),
            rows = snapshot.locations.map { listOf(it.code, it.name, it.locationType, if (it.active) "Active" else "Inactive") },
            summaryItems = listOf("Active Locations" to "${snapshot.locations.count { it.active }}")
        )

        ReportKind.STAFF_ACTIVITY -> ReportTable(
            title = "Staff Activity Summary",
            subtitle = "${snapshot.members.size} workspace members",
            headers = listOf("Member", "Role", "Tx Count", "Status"),
            rows = snapshot.members.map { m ->
                val count = snapshot.transactions.count { it.createdByUid == m.userId }
                listOf(m.displayName, CompanyRole.fromRaw(m.role).label, "$count", if (m.active) "Active" else "Disabled")
            },
            summaryItems = listOf("Total Staff" to "${snapshot.members.size}")
        )

        ReportKind.AUDIT_HISTORY -> ReportTable(
            title = "Immutable Audit Trail",
            subtitle = "${snapshot.auditLogs.size} events",
            headers = listOf("Action", "Actor", "Entity", "Summary"),
            rows = snapshot.auditLogs.map { listOf(it.action, it.actorName ?: it.actorUid.take(8), it.entityType, it.summary) },
            summaryItems = listOf("Audited Events" to "${snapshot.auditLogs.size}")
        )
    }
}
