package com.example.domain.logic

import com.example.domain.model.CostingMethod
import com.example.domain.model.ProductDoc
import com.example.domain.model.StockMovementDoc

enum class ExpiryAlertState(val label: String) {
    NONE("No Expiry"),
    OK("Valid"),
    EXPIRING_SOON("Expiring Soon"),
    EXPIRED("Expired")
}

object StockInventoryLogic {
    private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L

    fun validateStockDelta(
        currentStock: Long,
        delta: Long,
        allowNegativeOverride: Boolean,
        overrideReason: String?
    ): Result<Long> {
        val next = currentStock + delta
        if (next < 0L) {
            if (!allowNegativeOverride) {
                return Result.failure(
                    IllegalStateException("Negative stock prevented: available=$currentStock, requestedChange=$delta")
                )
            }
            if (overrideReason.isNullOrBlank()) {
                return Result.failure(
                    IllegalArgumentException("Authorized negative-stock override requires an audit reason.")
                )
            }
        }
        return Result.success(next)
    }

    fun hasIdempotencyConflict(
        existingMovements: List<StockMovementDoc>,
        idempotencyKey: String
    ): Boolean {
        if (idempotencyKey.isBlank()) return false
        return existingMovements.any { it.idempotencyKey == idempotencyKey }
    }

    fun calculateProductValuation(
        product: ProductDoc,
        movements: List<StockMovementDoc>,
        method: CostingMethod
    ): Double {
        val qty = product.stockQuantity.coerceAtLeast(0L)
        if (qty == 0L) return 0.0
        val purchaseIns = movements.filter {
            it.productId == product.id && it.qtyIn > 0 && it.unitCost > 0.0
        }
        if (purchaseIns.isEmpty()) return qty * product.costPrice

        return when (method) {
            CostingMethod.LATEST -> {
                val latest = purchaseIns.maxByOrNull { it.createdAt?.seconds ?: 0L }?.unitCost ?: product.costPrice
                qty * latest
            }
            CostingMethod.WEIGHTED_AVG -> {
                val totalQty = purchaseIns.sumOf { it.qtyIn }.coerceAtLeast(1L)
                val totalVal = purchaseIns.sumOf { it.qtyIn * it.unitCost }
                qty * (totalVal / totalQty)
            }
            CostingMethod.FIFO -> {
                // Consume newest inbound layers backward to value remaining stock on hand
                var remaining = qty
                var value = 0.0
                val newestFirst = purchaseIns.sortedByDescending { it.createdAt?.seconds ?: 0L }
                for (layer in newestFirst) {
                    if (remaining <= 0L) break
                    val take = minOf(remaining, layer.qtyIn)
                    value += take * layer.unitCost
                    remaining -= take
                }
                if (remaining > 0L) {
                    value += remaining * product.costPrice
                }
                value
            }
        }
    }

    fun classifyExpiry(expiryDateEpochMs: Long?, nowEpochMs: Long = System.currentTimeMillis()): ExpiryAlertState {
        if (expiryDateEpochMs == null || expiryDateEpochMs <= 0L) return ExpiryAlertState.NONE
        return when {
            expiryDateEpochMs <= nowEpochMs -> ExpiryAlertState.EXPIRED
            expiryDateEpochMs - nowEpochMs <= THIRTY_DAYS_MS -> ExpiryAlertState.EXPIRING_SOON
            else -> ExpiryAlertState.OK
        }
    }

    fun cycleCountVariance(systemStock: Long, countedStock: Long): Long = countedStock - systemStock

    fun isEpochInTimeframe(
        epochMs: Long,
        timeframe: ReportTimeframe,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (timeframe == ReportTimeframe.ALL) return true
        if (epochMs <= 0L) return false
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = nowEpochMs
        val cutoffMs = when (timeframe) {
            ReportTimeframe.DAILY -> {
                cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
                cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0)
                cal.set(java.util.Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            ReportTimeframe.WEEKLY -> {
                cal.add(java.util.Calendar.DAY_OF_YEAR, -6)
                cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
                cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0)
                cal.set(java.util.Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            ReportTimeframe.MONTHLY -> {
                cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
                cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
                cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0)
                cal.set(java.util.Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            ReportTimeframe.ALL -> 0L
        }
        return epochMs >= cutoffMs
    }

    fun computeSoldGoodsCogs(
        salesOrders: List<com.example.domain.model.SalesOrderDoc>,
        products: List<ProductDoc>,
        movements: List<StockMovementDoc>,
        timeframe: ReportTimeframe = ReportTimeframe.ALL,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Double {
        val productCostMap = products.associateBy { it.id }
        val invoicedOrders = salesOrders.filter {
            it.stockDeducted &&
                (it.docType == com.example.domain.model.SalesDocType.SALES_INVOICE.name ||
                    it.docType == com.example.domain.model.SalesDocType.DELIVERY_ORDER.name) &&
                isEpochInTimeframe(it.issueEpochMs, timeframe, nowEpochMs)
        }
        if (invoicedOrders.isNotEmpty()) {
            return invoicedOrders.sumOf { order ->
                order.items.sumOf { line ->
                    val cost = productCostMap[line.productId]?.costPrice ?: 0.0
                    line.quantity.coerceAtLeast(0L) * cost
                }
            }
        }
        // Fallback to SALE_OUT stock movements when legacy sales were logged via quick Transaction ledger
        return movements.filter {
            it.movementType == com.example.domain.model.StockMovementType.SALE_OUT.name &&
                isEpochInTimeframe((it.createdAt?.seconds ?: 0L) * 1000L, timeframe, nowEpochMs)
        }.sumOf { mov ->
            val unitCost = if (mov.unitCost > 0.0) mov.unitCost else (productCostMap[mov.productId]?.costPrice ?: 0.0)
            mov.qtyOut.coerceAtLeast(0L) * unitCost
        }
    }
}

enum class ReportTimeframe(val label: String) {
    ALL("All Time"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly")
}
