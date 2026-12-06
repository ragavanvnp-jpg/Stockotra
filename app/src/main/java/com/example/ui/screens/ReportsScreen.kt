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
import com.example.domain.logic.FinanceAccountingLogic
import com.example.domain.logic.ReportTimeframe
import com.example.domain.logic.SalesBillingCalculator
import com.example.domain.logic.StockInventoryLogic
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot

enum class ReportKind(val label: String) {
    STOCK_SUMMARY("Stock Summary"),
    INVENTORY_VALUATION("FIFO / Avg Valuation"),
    LOW_STOCK_REPORT("Low Stock & Reorder"),
    EXPIRY_ALERTS("Expiry Alerts"),
    STOCK_MOVEMENT("Stock Movement"),
    TRANSFER_REPORT("Transfer History"),
    VEHICLE_STOCK_REPORT("Vehicle Stock & Fleet"),
    SALES_REPORT("Sales Report"),
    TAX_VAT_REPORT("UAE VAT Report"),
    PURCHASE_REPORT("Purchase Report"),
    PURCHASE_ORDERS_DETAIL("PO & Receiving"),
    EXPENSE_REPORT("Expense Report"),
    PROFIT_AND_LOSS("Profit & Loss"),
    CUSTOMER_AGING_STATEMENT("Customer Aging & AR"),
    SUPPLIER_STATEMENTS("Supplier Ledger"),
    DELIVERY_REPORT("Delivery & PoD"),
    DAILY_CASH_CLOSING("Daily Cash Closing"),
    ATTENDANCE_REPORT("Staff Attendance"),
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
    var selectedTimeframe by remember { mutableStateOf(ReportTimeframe.ALL) }

    val reportTable = remember(selectedKind, selectedCostingMethod, selectedTimeframe, snapshot, company) {
        buildReportTable(selectedKind, selectedCostingMethod, selectedTimeframe, company, snapshot)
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

        if (selectedKind in setOf(ReportKind.SALES_REPORT, ReportKind.PURCHASE_REPORT, ReportKind.EXPENSE_REPORT, ReportKind.PROFIT_AND_LOSS)) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReportTimeframe.entries.forEach { tf ->
                        FilterChip(
                            selected = selectedTimeframe == tf,
                            onClick = { selectedTimeframe = tf },
                            label = { Text(tf.label) },
                            modifier = Modifier.testTag("report_timeframe_${tf.name.lowercase()}")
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
                        border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = stockoraLavenderTextColor()),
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
                        border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = stockoraLavenderTextColor()),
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
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    shadowElevation = 4.dp
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(reportTable.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
                        Text(reportTable.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        reportTable.summaryItems.forEach { (k, v) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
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
                        color = stockoraLavenderTextColor(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        items(reportTable.rows) { row ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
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
    timeframe: ReportTimeframe,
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

        ReportKind.LOW_STOCK_REPORT -> {
            val lowProducts = snapshot.products.filter { it.active && it.stockQuantity <= (it.minStock ?: it.reorderLevel) }
            ReportTable(
                title = "Low Stock & Reorder Alerts",
                subtitle = "${lowProducts.size} SKU(s) at or below minimum reorder threshold",
                headers = listOf("SKU", "Product", "On Hand", "Reorder At"),
                rows = lowProducts.map { p ->
                    listOf(p.sku, p.name, "${p.stockQuantity} ${p.unitOfMeasure}", "${p.minStock ?: p.reorderLevel}")
                },
                summaryItems = listOf(
                    "Low Stock SKUs" to "${lowProducts.size}",
                    "Out of Stock SKUs" to "${lowProducts.count { it.stockQuantity == 0L }}"
                )
            )
        }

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

        ReportKind.TRANSFER_REPORT -> {
            val locNames = snapshot.locations.associate { it.id to "${it.code} (${it.name})" } +
                snapshot.vehicles.associate { it.id to it.registrationNumber }
            val transferMoves = snapshot.stockMovements.filter {
                it.movementType == StockMovementType.TRANSFER_OUT.name || it.movementType == StockMovementType.TRANSFER_IN.name
            }
            val transferTxs = snapshot.transactions.filter { it.txType == TransactionType.TRANSFER.name }
            val rows = if (transferMoves.isNotEmpty()) {
                transferMoves.map { m ->
                    val route = "${m.fromLocationId?.let { locNames[it] ?: it } ?: "-"} -> ${m.toLocationId?.let { locNames[it] ?: it } ?: "-"}"
                    listOf(m.referenceNo, m.productName, route, if (m.qtyIn > 0L) "+${m.qtyIn}" else "-${m.qtyOut}")
                }
            } else {
                transferTxs.map { t ->
                    val route = "${t.sourceLocationId?.let { locNames[it] ?: it } ?: "-"} -> ${t.targetLocationId?.let { locNames[it] ?: it } ?: "-"}"
                    listOf(t.referenceNo, t.productName ?: "-", route, "${t.quantity}")
                }
            }
            ReportTable(
                title = "Smart Location & Fleet Transfer History",
                subtitle = "${rows.size} atomic transfer records",
                headers = listOf("Ref", "Product", "Route", "Qty"),
                rows = rows,
                summaryItems = listOf("Transfer Entries" to "${rows.size}")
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
            val purchases = snapshot.transactions.filter {
                it.txType == TransactionType.PURCHASE.name &&
                    StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }
            val pos = snapshot.purchaseOrders.filter {
                StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }
            ReportTable(
                title = "Purchase Report (${timeframe.label})",
                subtitle = "${purchases.size} purchase transactions + ${pos.size} POs",
                headers = listOf("Ref", "Supplier", "Qty", "Total"),
                rows = purchases.map { listOf(it.referenceNo, it.partyName ?: "-", "${it.quantity}", formatMoney(it.totalAmount, cur)) } +
                    pos.map { listOf(it.poNumber, it.supplierName, "${it.items.sumOf { i -> i.receivedQty }}", formatMoney(it.grandTotal, cur)) },
                summaryItems = listOf("Total Purchases" to formatMoney(purchases.sumOf { it.totalAmount } + pos.filter { it.status == PurchaseStatus.RECEIVED.name || it.status == PurchaseStatus.PARTIALLY_RECEIVED.name }.sumOf { it.grandTotal }, cur))
            )
        }

        ReportKind.VEHICLE_STOCK_REPORT -> ReportTable(
            title = "Vehicle Stock & Fleet Report",
            subtitle = "${snapshot.vehicles.size} vehicles • ${snapshot.vehicleStock.size} SKU balances",
            headers = listOf("Vehicle", "SKU / Product", "Loaded", "Empty / Damaged"),
            rows = if (snapshot.vehicleStock.isNotEmpty()) {
                snapshot.vehicleStock.map { b ->
                    listOf(b.registrationNumber, "${b.productSku} ${b.productName}", "${b.loadedQty}", "${b.emptyReturnQty} / ${b.damagedQty}")
                }
            } else {
                snapshot.vehicles.map { v ->
                    listOf(v.registrationNumber, v.name, VehicleStatus.fromRaw(v.status).label, v.primaryDriverName ?: "Unassigned")
                }
            },
            summaryItems = listOf(
                "Active Vehicles" to "${snapshot.vehicles.count { it.active }}",
                "Loaded Units" to "${snapshot.vehicleStock.sumOf { it.loadedQty }}",
                "Empty Returns" to "${snapshot.vehicleStock.sumOf { it.emptyReturnQty }}"
            )
        )

        ReportKind.SALES_REPORT -> {
            val legacySales = snapshot.transactions.filter {
                it.txType == TransactionType.SALE.name &&
                    StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }
            val v3Sales = snapshot.salesOrders.filter {
                SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER) &&
                    StockInventoryLogic.isEpochInTimeframe(it.issueEpochMs, timeframe)
            }
            val rows = v3Sales.map { o ->
                listOf(o.docNumber, o.customerName, formatMoney(o.vatAmount, cur), formatMoney(o.grandTotal, cur))
            } + legacySales.map { t ->
                listOf(t.referenceNo, t.partyName ?: "Walk-in", formatMoney(t.taxAmount, cur), formatMoney(t.totalAmount, cur))
            }
            ReportTable(
                title = "Sales & Billing Report (${timeframe.label})",
                subtitle = "${rows.size} sales documents",
                headers = listOf("Ref", "Customer", "VAT", "Total"),
                rows = rows,
                summaryItems = listOf(
                    "Gross Sales" to formatMoney(v3Sales.sumOf { it.grandTotal } + legacySales.sumOf { it.totalAmount }, cur),
                    "Collected VAT" to formatMoney(v3Sales.sumOf { it.vatAmount } + legacySales.sumOf { it.taxAmount }, cur)
                )
            )
        }

        ReportKind.TAX_VAT_REPORT -> {
            val outputSales = snapshot.salesOrders.filter {
                SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER)
            }
            val outputVat = outputSales.sumOf { it.vatAmount } + snapshot.transactions.filter { it.txType == TransactionType.SALE.name }.sumOf { it.taxAmount }
            val inputVat = snapshot.purchaseOrders.filter { it.status == PurchaseStatus.RECEIVED.name || it.status == PurchaseStatus.PARTIALLY_RECEIVED.name }.sumOf { it.vatAmount } +
                snapshot.transactions.filter { it.txType == TransactionType.PURCHASE.name }.sumOf { it.taxAmount }
            val netVat = outputVat - inputVat
            ReportTable(
                title = "UAE VAT Operational Summary (${company.taxRatePercent}%)",
                subtitle = "Company TRN: ${company.vatNumber ?: "Not configured"} • Confirm statutory FTA filings independently",
                headers = listOf("Doc #", "Party / TRN", "Taxable", "VAT Amount"),
                rows = outputSales.map { o ->
                    listOf(o.docNumber, "${o.customerName}${o.customerTrn?.let { " ($it)" } ?: ""}", formatMoney(o.taxableAmount, cur), formatMoney(o.vatAmount, cur))
                } + snapshot.purchaseOrders.map { po ->
                    listOf(po.poNumber, "${po.supplierName} (Input)", formatMoney(po.subtotal, cur), formatMoney(po.vatAmount, cur))
                },
                summaryItems = listOf(
                    "Output VAT (Sales)" to formatMoney(outputVat, cur),
                    "Input VAT (Purchases)" to formatMoney(inputVat, cur),
                    "Net VAT Position" to formatMoney(netVat, cur)
                )
            )
        }

        ReportKind.EXPENSE_REPORT -> {
            val entries = snapshot.financialEntries.filter {
                it.entryType == FinanceEntryType.EXPENSE.name &&
                    it.approvalStatus != FinanceApprovalStatus.REJECTED.name &&
                    it.approvalStatus != FinanceApprovalStatus.REVERSED.name &&
                    StockInventoryLogic.isEpochInTimeframe(it.entryEpochMs, timeframe)
            }
            val legacyExp = snapshot.transactions.filter {
                it.txType == TransactionType.EXPENSE.name &&
                    StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }
            ReportTable(
                title = "Expense Breakdown Report (${timeframe.label})",
                subtitle = "${entries.size + legacyExp.size} posted expenses",
                headers = listOf("Voucher", "Category", "Vehicle / Staff", "Amount"),
                rows = entries.map { e ->
                    listOf(e.voucherNo, e.expenseCategory ?: "OTHER", listOfNotNull(e.linkedVehicleReg, e.linkedStaffName).joinToString(" / ").ifBlank { "-" }, formatMoney(e.amount, cur))
                } + legacyExp.map { t ->
                    listOf(t.referenceNo, "GENERAL", t.partyName ?: "-", formatMoney(t.totalAmount, cur))
                },
                summaryItems = listOf(
                    "Total Expenses" to formatMoney(entries.sumOf { it.amount } + legacyExp.sumOf { it.totalAmount }, cur)
                )
            )
        }

        ReportKind.PROFIT_AND_LOSS -> {
            val revenue = snapshot.salesOrders.filter {
                SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER) &&
                    StockInventoryLogic.isEpochInTimeframe(it.issueEpochMs, timeframe)
            }.sumOf { it.grandTotal } + snapshot.transactions.filter {
                it.txType == TransactionType.SALE.name &&
                    StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }.sumOf { it.totalAmount }
            val cogs = StockInventoryLogic.computeSoldGoodsCogs(
                salesOrders = snapshot.salesOrders,
                products = snapshot.products,
                movements = snapshot.stockMovements,
                timeframe = timeframe
            )
            val grossProfit = revenue - cogs
            val expenses = snapshot.financialEntries.filter {
                it.entryType == FinanceEntryType.EXPENSE.name &&
                    it.approvalStatus != FinanceApprovalStatus.REJECTED.name &&
                    it.approvalStatus != FinanceApprovalStatus.REVERSED.name &&
                    StockInventoryLogic.isEpochInTimeframe(it.entryEpochMs, timeframe)
            }.sumOf { it.amount } + snapshot.transactions.filter {
                it.txType == TransactionType.EXPENSE.name &&
                    StockInventoryLogic.isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe)
            }.sumOf { it.totalAmount }
            val net = grossProfit - expenses
            ReportTable(
                title = "Profit & Loss Statement (${timeframe.label})",
                subtitle = "${company.name} • Operational P&L (Sold-Goods COGS)",
                headers = listOf("Category", "Amount"),
                rows = listOf(
                    listOf("Sales Revenue", formatMoney(revenue, cur)),
                    listOf("Cost of Goods Sold (COGS)", formatMoney(cogs, cur)),
                    listOf("Gross Profit", formatMoney(grossProfit, cur)),
                    listOf("Operating Expenses", formatMoney(expenses, cur)),
                    listOf("Net Operating Profit", formatMoney(net, cur))
                ),
                summaryItems = listOf(
                    "Gross Margin" to formatMoney(grossProfit, cur),
                    "Net Profit" to formatMoney(net, cur)
                )
            )
        }

        ReportKind.CUSTOMER_AGING_STATEMENT -> {
            val agings = snapshot.customers.map { c -> SalesBillingCalculator.calculateCustomerAging(c, snapshot.salesOrders) }
            ReportTable(
                title = "Customer Aging & AR Statement",
                subtitle = "${snapshot.customers.size} customer accounts",
                headers = listOf("Customer", "Current", "1-60d", "61-90+d"),
                rows = agings.map { a ->
                    listOf(
                        a.customerName,
                        formatMoney(a.currentAmount, cur),
                        formatMoney(a.days1To30 + a.days31To60, cur),
                        formatMoney(a.days61To90 + a.days90Plus, cur)
                    )
                },
                summaryItems = listOf(
                    "Total AR Outstanding" to formatMoney(agings.sumOf { it.totalOutstanding }, cur),
                    "Overdue Invoices" to "${snapshot.countOverdueInvoices()}"
                )
            )
        }

        ReportKind.DELIVERY_REPORT -> ReportTable(
            title = "Delivery & Proof of Delivery Report",
            subtitle = "${snapshot.deliveries.size} dispatches",
            headers = listOf("Delivery #", "Customer", "Driver / Veh", "Status"),
            rows = snapshot.deliveries.map { d ->
                listOf(
                    d.deliveryNumber,
                    d.customerName,
                    listOfNotNull(d.assignedStaffName, d.vehicleRegNo).joinToString(" • ").ifBlank { "-" },
                    "${DeliveryStatus.fromRaw(d.status).label}${if (d.podConsentRecorded) " (PoD✓)" else ""}"
                )
            },
            summaryItems = listOf(
                "Delivered" to "${snapshot.deliveries.count { it.status == DeliveryStatus.DELIVERED.name }}",
                "Active" to "${snapshot.activeDeliveriesCount}",
                "Failed / Returned" to "${snapshot.deliveries.count { it.status == DeliveryStatus.FAILED.name || it.status == DeliveryStatus.RETURNED.name }}"
            )
        )

        ReportKind.DAILY_CASH_CLOSING -> {
            val todayYmd = AttendanceCalculator.formatDubaiDateYmd(System.currentTimeMillis())
            val summary = FinanceAccountingLogic.calculateDailyCashClosing(todayYmd, snapshot.financialEntries)
            ReportTable(
                title = "Daily Cash Closing ($todayYmd UAE)",
                subtitle = "Operational cash drawer & voucher register",
                headers = listOf("Voucher", "Account", "Notes", "Amount"),
                rows = snapshot.financialEntries.filter {
                    it.entryType == FinanceEntryType.DAILY_CLOSING.name || it.paymentMethod == PaymentMethodType.CASH.name
                }.take(40).map { e ->
                    listOf(e.voucherNo, e.accountName, e.notes?.take(24) ?: e.entryType, formatMoney(e.signedDelta, cur))
                },
                summaryItems = listOf(
                    "Cash In Today" to formatMoney(summary.cashInTotal, cur),
                    "Cash Expenses Today" to formatMoney(summary.cashExpensesTotal, cur),
                    "Expected Net Delta" to formatMoney(summary.expectedClosingDelta, cur)
                )
            )
        }

        ReportKind.WAREHOUSE_REPORT -> ReportTable(
            title = "Warehouse-Wise Stock & Sites",
            subtitle = "${snapshot.locations.size} sites • ${snapshot.warehouseStock.sumOf { it.quantity }} tracked location units",
            headers = listOf("Code", "Name", "SKUs", "Units"),
            rows = snapshot.locations.map { loc ->
                val locBalances = snapshot.warehouseStock.filter { it.locationId == loc.id }
                val totalUnits = locBalances.sumOf { it.quantity }
                listOf(loc.code, loc.name, "${locBalances.size} SKUs", "$totalUnits")
            },
            summaryItems = listOf(
                "Active Locations" to "${snapshot.locations.count { it.active }}",
                "Tracked Warehouse Units" to "${snapshot.warehouseStock.sumOf { it.quantity }}"
            )
        )

        ReportKind.STAFF_ACTIVITY -> ReportTable(
            title = "Staff Activity Summary",
            subtitle = "${snapshot.members.size} workspace members",
            headers = listOf("Emp ID / Name", "Role", "Deliveries / Tx", "Status"),
            rows = snapshot.members.map { m ->
                val txCount = snapshot.transactions.count { it.createdByUid == m.userId }
                val delCount = snapshot.deliveries.count { it.assignedStaffUid == m.userId }
                listOf("${m.employeeId ?: "-"} ${m.displayName}", CompanyRole.fromRaw(m.role).label, "$delCount del / $txCount tx", StaffAccountStatus.fromRaw(m.accountStatus).label)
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
