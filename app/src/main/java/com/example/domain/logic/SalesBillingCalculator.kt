package com.example.domain.logic

import com.example.domain.model.CustomerDoc
import com.example.domain.model.SalesDocType
import com.example.domain.model.SalesLineItem
import com.example.domain.model.SalesOrderDoc
import java.util.Locale
import kotlin.math.roundToLong

data class SalesTotals(
    val subtotal: Double,
    val discountTotal: Double,
    val taxableAmount: Double,
    val vatAmount: Double,
    val grandTotal: Double,
    val balanceDue: Double,
    val paymentStatus: String
)

data class CustomerAgingSummary(
    val customerId: String,
    val customerName: String,
    val currentAmount: Double,
    val days1To30: Double,
    val days31To60: Double,
    val days61To90: Double,
    val days90Plus: Double,
    val totalOutstanding: Double
)

object SalesBillingCalculator {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun round2(value: Double): Double = (value * 100.0).roundToLong() / 100.0

    fun computeLineItem(
        productId: String,
        productSku: String,
        productName: String,
        quantity: Long,
        unitPrice: Double,
        discountAmount: Double,
        vatPercent: Double = 5.0,
        trackedItemId: String? = null
    ): SalesLineItem {
        val safeQty = quantity.coerceAtLeast(0L)
        val safePrice = unitPrice.coerceAtLeast(0.0)
        val safeDisc = discountAmount.coerceAtLeast(0.0)
        val safeVatPct = vatPercent.coerceIn(0.0, 100.0)
        val net = (safeQty * safePrice - safeDisc).coerceAtLeast(0.0)
        val vat = round2(net * safeVatPct / 100.0)
        val total = round2(net + vat)
        return SalesLineItem(
            productId = productId,
            productSku = productSku,
            productName = productName,
            quantity = safeQty,
            unitPrice = safePrice,
            discountAmount = safeDisc,
            vatPercent = safeVatPct,
            vatAmount = vat,
            lineTotal = total,
            trackedItemId = trackedItemId
        )
    }

    fun calculateOrderTotals(
        items: List<SalesLineItem>,
        orderDiscount: Double,
        vatPercent: Double,
        paidAmount: Double
    ): SalesTotals {
        val lineSubtotal = items.sumOf { (it.quantity * it.unitPrice - it.discountAmount).coerceAtLeast(0.0) }
        val disc = orderDiscount.coerceIn(0.0, lineSubtotal.coerceAtLeast(0.0))
        val taxable = (lineSubtotal - disc).coerceAtLeast(0.0)
        val lineVat = items.sumOf { it.vatAmount }
        val vat = if (disc <= 0.001 && lineVat > 0.0) {
            round2(lineVat)
        } else {
            round2(taxable * vatPercent.coerceIn(0.0, 100.0) / 100.0)
        }
        val grand = round2(taxable + vat)
        val safePaid = paidAmount.coerceIn(0.0, grand)
        val balance = round2((grand - safePaid).coerceAtLeast(0.0))
        val status = when {
            grand <= 0.0 || balance <= 0.009 -> "PAID"
            safePaid > 0.0 -> "PARTIAL"
            else -> "UNPAID"
        }
        return SalesTotals(
            subtotal = round2(lineSubtotal),
            discountTotal = round2(disc),
            taxableAmount = round2(taxable),
            vatAmount = vat,
            grandTotal = grand,
            balanceDue = balance,
            paymentStatus = status
        )
    }

    /**
     * Generates tenant-scoped sequential document numbers that avoid duplicate collisions across saved docs.
     */
    fun nextSequentialDocNumber(docType: SalesDocType, existingDocs: List<SalesOrderDoc>): String {
        val prefix = when (docType) {
            SalesDocType.QUOTATION -> "QUO"
            SalesDocType.SALES_ORDER -> "SO"
            SalesDocType.SALES_INVOICE -> "INV"
            SalesDocType.DELIVERY_ORDER -> "DO"
            SalesDocType.SALES_RETURN -> "SRET"
            SalesDocType.CREDIT_NOTE -> "CN"
            SalesDocType.CANCELLED -> "CAN"
        }
        val maxExisting = existingDocs
            .asSequence()
            .filter { it.docNumber.startsWith("$prefix-") }
            .mapNotNull { it.docNumber.removePrefix("$prefix-").toIntOrNull() }
            .maxOrNull() ?: 0
        return String.format(Locale.US, "%s-%05d", prefix, maxExisting + 1)
    }

    /**
     * Enforces single stock movement per finalized issue:
     * - Quotations & Sales Orders NEVER deduct stock.
     * - Finalized Invoices / Delivery Orders deduct ONCE (`!alreadyDeducted`).
     * - Sales Returns add stock back (`+qty`).
     */
    fun stockDeltaSignForSalesDoc(docType: SalesDocType, alreadyDeducted: Boolean): Int {
        return when (docType) {
            SalesDocType.QUOTATION, SalesDocType.SALES_ORDER, SalesDocType.CREDIT_NOTE, SalesDocType.CANCELLED -> 0
            SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER -> if (alreadyDeducted) 0 else -1
            SalesDocType.SALES_RETURN -> 1
        }
    }

    fun calculateCustomerAging(
        customer: CustomerDoc,
        orders: List<SalesOrderDoc>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CustomerAgingSummary {
        var current = 0.0
        var b1to30 = 0.0
        var b31to60 = 0.0
        var b61to90 = 0.0
        var b90Plus = 0.0

        val openInvoices = orders.filter {
            it.customerId == customer.id &&
                (it.docType == SalesDocType.SALES_INVOICE.name || it.docType == SalesDocType.DELIVERY_ORDER.name) &&
                it.grandTotal - it.paidAmount > 0.01
        }

        for (inv in openInvoices) {
            val dueAmt = round2((inv.grandTotal - inv.paidAmount).coerceAtLeast(0.0))
            val dueTs = if (inv.dueEpochMs > 0L) inv.dueEpochMs else inv.issueEpochMs
            val overdueDays = ((nowEpochMs - dueTs) / DAY_MS).toInt()
            when {
                overdueDays <= 0 -> current += dueAmt
                overdueDays in 1..30 -> b1to30 += dueAmt
                overdueDays in 31..60 -> b31to60 += dueAmt
                overdueDays in 61..90 -> b61to90 += dueAmt
                else -> b90Plus += dueAmt
            }
        }

        // Include any unattributed opening/manual balance on the customer account as Current
        val invoiceOpenSum = round2(current + b1to30 + b31to60 + b61to90 + b90Plus)
        val extraCustomerBal = round2((customer.currentBalance - invoiceOpenSum).coerceAtLeast(0.0))
        current = round2(current + extraCustomerBal)
        val total = round2(current + b1to30 + b31to60 + b61to90 + b90Plus)

        return CustomerAgingSummary(
            customerId = customer.id,
            customerName = customer.name,
            currentAmount = round2(current),
            days1To30 = round2(b1to30),
            days31To60 = round2(b31to60),
            days61To90 = round2(b61to90),
            days90Plus = round2(b90Plus),
            totalOutstanding = total
        )
    }
}
