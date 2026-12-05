package com.example.domain.logic

import com.example.domain.model.PurchaseLineItem
import com.example.domain.model.PurchaseOrderDoc
import com.example.domain.model.PurchaseStatus
import kotlin.math.roundToLong

data class PurchaseTotals(
    val subtotal: Double,
    val discountTotal: Double,
    val vatAmount: Double,
    val grandTotal: Double,
    val unpaidBalance: Double,
    val paymentStatus: String
)

object PurchaseCalculator {
    fun round2(value: Double): Double = (value * 100.0).roundToLong() / 100.0

    fun computeLineItem(
        productId: String,
        productSku: String,
        productName: String,
        orderedQty: Long,
        receivedQty: Long,
        unitCost: Double,
        discountAmount: Double,
        taxPercent: Double,
        batchNumber: String? = null,
        expiryDateEpochMs: Long? = null
    ): PurchaseLineItem {
        val safeQty = orderedQty.coerceAtLeast(0L)
        val safeCost = unitCost.coerceAtLeast(0.0)
        val safeDiscount = discountAmount.coerceAtLeast(0.0)
        val safeTaxPct = taxPercent.coerceIn(0.0, 100.0)
        val net = (safeQty * safeCost - safeDiscount).coerceAtLeast(0.0)
        val tax = round2(net * safeTaxPct / 100.0)
        val total = round2(net + tax)
        return PurchaseLineItem(
            productId = productId,
            productSku = productSku,
            productName = productName,
            orderedQty = safeQty,
            receivedQty = receivedQty.coerceIn(0L, safeQty),
            unitCost = safeCost,
            discountAmount = safeDiscount,
            taxPercent = safeTaxPct,
            taxAmount = tax,
            lineTotal = total,
            batchNumber = batchNumber,
            expiryDateEpochMs = expiryDateEpochMs
        )
    }

    fun calculateTotals(
        items: List<PurchaseLineItem>,
        orderDiscount: Double,
        vatPercent: Double,
        paidAmount: Double
    ): PurchaseTotals {
        val gross = items.sumOf { (it.orderedQty * it.unitCost - it.discountAmount).coerceAtLeast(0.0) }
        val disc = orderDiscount.coerceAtLeast(0.0)
        val netSubtotal = (gross - disc).coerceAtLeast(0.0)
        val lineTaxes = items.sumOf { it.taxAmount }
        val vat = if (lineTaxes > 0.0) round2(lineTaxes) else round2(netSubtotal * vatPercent.coerceIn(0.0, 100.0) / 100.0)
        val grand = round2(netSubtotal + vat)
        val safePaid = paidAmount.coerceIn(0.0, grand)
        val unpaid = round2((grand - safePaid).coerceAtLeast(0.0))
        val payStatus = when {
            grand <= 0.0 || unpaid <= 0.009 -> "PAID"
            safePaid > 0.0 -> "PARTIAL"
            else -> "UNPAID"
        }
        return PurchaseTotals(
            subtotal = round2(netSubtotal),
            discountTotal = round2(disc),
            vatAmount = vat,
            grandTotal = grand,
            unpaidBalance = unpaid,
            paymentStatus = payStatus
        )
    }

    fun isDuplicateSupplierInvoice(
        existingPurchases: List<PurchaseOrderDoc>,
        supplierId: String,
        invoiceNo: String?,
        excludePurchaseId: String = ""
    ): Boolean {
        val normalized = invoiceNo?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
        return existingPurchases.any { po ->
            po.id != excludePurchaseId &&
                po.supplierId == supplierId &&
                po.status != PurchaseStatus.CANCELLED.name &&
                po.supplierInvoiceNo?.trim()?.lowercase() == normalized
        }
    }

    /**
     * Critical business invariant: Purchase Orders (DRAFT, PURCHASE_ORDER) MUST NOT change stock!
     * Stock changes only upon confirmed receiving (positive delta) or purchase return (negative delta).
     */
    fun stockDeltaForPurchaseReceiving(
        status: PurchaseStatus,
        alreadyReceivedQty: Long,
        newReceivedQty: Long
    ): Long {
        if (!status.increasesStock) return 0L
        return (newReceivedQty - alreadyReceivedQty).coerceAtLeast(0L)
    }
}
