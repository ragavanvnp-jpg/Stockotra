package com.example.domain.logic

import com.example.domain.model.*
import java.util.UUID

data class DailyCashClosingSummary(
    val dateYmd: String,
    val cashInTotal: Double,
    val cashOutTotal: Double,
    val cashExpensesTotal: Double,
    val cashRefundsTotal: Double,
    val expectedClosingDelta: Double
)

object FinanceAccountingLogic {
    fun signedDeltaForEntry(entryType: FinanceEntryType, amount: Double): Double {
        val absAmt = amount.coerceAtLeast(0.0)
        return PurchaseCalculator.round2(absAmt * entryType.defaultSign)
    }

    fun buildReversalEntry(
        original: FinancialEntryDoc,
        reason: String,
        actorUid: String,
        actorName: String,
        memberUids: List<String>
    ): FinancialEntryDoc {
        require(original.approvalStatus != FinanceApprovalStatus.REVERSED.name) {
            "This posted entry has already been reversed."
        }
        require(original.entryType != FinanceEntryType.REVERSAL.name) {
            "A reversal entry cannot itself be reversed."
        }
        require(reason.trim().length >= 3) {
            "Reversal requires an audit reason (min 3 characters)."
        }
        val revId = "fin_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        return FinancialEntryDoc(
            id = revId,
            companyId = original.companyId,
            voucherNo = "REV-${original.voucherNo}",
            entryType = FinanceEntryType.REVERSAL.name,
            accountId = original.accountId,
            accountName = original.accountName,
            expenseCategory = original.expenseCategory,
            amount = original.amount,
            signedDelta = PurchaseCalculator.round2(-original.signedDelta),
            paymentMethod = original.paymentMethod,
            linkedVehicleId = original.linkedVehicleId,
            linkedVehicleReg = original.linkedVehicleReg,
            linkedStaffUid = original.linkedStaffUid,
            linkedStaffName = original.linkedStaffName,
            linkedPartyId = original.linkedPartyId,
            linkedPartyName = original.linkedPartyName,
            approvalStatus = FinanceApprovalStatus.POSTED.name,
            reversedEntryId = original.id,
            reversalReason = reason.trim().take(240),
            entryEpochMs = System.currentTimeMillis(),
            notes = "Reversal of ${original.voucherNo}: ${reason.trim()}",
            createdByUid = actorUid,
            createdByName = actorName,
            memberUids = memberUids
        )
    }

    fun calculateDailyCashClosing(
        dateYmd: String,
        entries: List<FinancialEntryDoc>
    ): DailyCashClosingSummary {
        val dayCash = entries.filter {
            it.paymentMethod == PaymentMethodType.CASH.name &&
                AttendanceCalculator.formatDubaiDateYmd(it.entryEpochMs) == dateYmd &&
                it.approvalStatus != FinanceApprovalStatus.REJECTED.name &&
                it.approvalStatus != FinanceApprovalStatus.REVERSED.name
        }
        val cashIn = dayCash.filter {
            it.entryType == FinanceEntryType.PAYMENT_IN.name || it.entryType == FinanceEntryType.CASH_IN.name
        }.sumOf { it.amount }
        val cashOut = dayCash.filter {
            it.entryType == FinanceEntryType.CASH_OUT.name ||
                it.entryType == FinanceEntryType.PAYMENT_OUT.name ||
                it.entryType == FinanceEntryType.PURCHASE_PAYMENT.name
        }.sumOf { it.amount }
        val cashExp = dayCash.filter { it.entryType == FinanceEntryType.EXPENSE.name }.sumOf { it.amount }
        val cashRef = dayCash.filter { it.entryType == FinanceEntryType.REFUND.name }.sumOf { it.amount }
        val delta = PurchaseCalculator.round2(cashIn - cashOut - cashExp - cashRef)
        return DailyCashClosingSummary(
            dateYmd = dateYmd,
            cashInTotal = PurchaseCalculator.round2(cashIn),
            cashOutTotal = PurchaseCalculator.round2(cashOut),
            cashExpensesTotal = PurchaseCalculator.round2(cashExp),
            cashRefundsTotal = PurchaseCalculator.round2(cashRef),
            expectedClosingDelta = delta
        )
    }
}
