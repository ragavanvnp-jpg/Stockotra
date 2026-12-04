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
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.viewmodel.WorkspaceSnapshot

enum class ReportKind(val label: String) {
    STOCK_SUMMARY("Stock Summary"),
    STOCK_MOVEMENT("Stock Movement"),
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

    val reportTable = remember(selectedKind, snapshot, company) {
        buildReportTable(selectedKind, company, snapshot)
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
    company: CompanyDoc,
    snapshot: WorkspaceSnapshot
): ReportTable {
    val cur = company.currencyCode
    return when (kind) {
        ReportKind.STOCK_SUMMARY -> ReportTable(
            title = "Stock Summary Report",
            subtitle = "${company.name} • ${snapshot.products.size} SKUs",
            headers = listOf("SKU", "Product", "Qty", "Value"),
            rows = snapshot.products.map {
                listOf(it.sku, it.name, "${it.stockQuantity} ${it.unitOfMeasure}", formatMoney(it.stockQuantity * it.costPrice, cur))
            },
            summaryItems = listOf(
                "Total Units" to "${snapshot.products.sumOf { it.stockQuantity }}",
                "Inventory Cost Value" to formatMoney(snapshot.products.sumOf { it.stockQuantity * it.costPrice }, cur),
                "Retail Valuation" to formatMoney(snapshot.products.sumOf { it.stockQuantity * it.sellingPrice }, cur)
            )
        )

        ReportKind.STOCK_MOVEMENT -> ReportTable(
            title = "Stock Movement Ledger",
            subtitle = "${snapshot.transactions.size} recorded movements",
            headers = listOf("Ref", "Type", "Item", "Qty"),
            rows = snapshot.transactions.map {
                listOf(it.referenceNo, TransactionType.fromRaw(it.txType).label, it.productName ?: "-", "${it.quantity}")
            },
            summaryItems = listOf("Movements" to "${snapshot.transactions.size}")
        )

        ReportKind.PURCHASE_REPORT -> {
            val purchases = snapshot.transactions.filter { it.txType == TransactionType.PURCHASE.name }
            ReportTable(
                title = "Purchase Report",
                subtitle = "${purchases.size} purchase orders",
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
