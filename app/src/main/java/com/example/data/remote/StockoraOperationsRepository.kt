package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.core.sync.DeviceIdentityHelper
import com.example.data.local.OfflineAttendancePunchEntity
import com.example.data.local.StockoraDao
import com.example.domain.logic.*
import com.example.domain.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.UUID

class StockoraOperationsRepository(
    private val db: FirebaseFirestore,
    private val dao: StockoraDao,
    private val appContext: Context,
    private val auth: FirebaseAuth
) {
    private fun requireUid(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Google Sign-In session required.")

    fun isNetworkConnected(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    private inline fun <reified T> observeSubcollection(
        companyId: String,
        subcollection: String,
        userId: String
    ): Flow<List<T>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        val path = "companies/$companyId/$subcollection"
        emitAll(
            db.collection("companies").document(companyId).collection(subcollection)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error -> logOrRethrow(error, OperationType.LIST, path, uid) }
        )
    }

    fun observeSuppliers(companyId: String, userId: String): Flow<List<SupplierDoc>> =
        observeSubcollection<SupplierDoc>(companyId, "suppliers", userId).map { list ->
            list.sortedBy { it.companyName.lowercase() }
        }

    fun observePurchaseOrders(companyId: String, userId: String): Flow<List<PurchaseOrderDoc>> =
        observeSubcollection<PurchaseOrderDoc>(companyId, "purchaseOrders", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeTrackedItems(companyId: String, userId: String): Flow<List<TrackedItemDoc>> =
        observeSubcollection<TrackedItemDoc>(companyId, "trackedItems", userId).map { list ->
            list.sortedByDescending { it.updatedAt?.seconds ?: 0L }
        }

    fun observeStockMovements(companyId: String, userId: String): Flow<List<StockMovementDoc>> =
        observeSubcollection<StockMovementDoc>(companyId, "stockMovements", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeShiftConfigs(companyId: String, userId: String): Flow<List<ShiftConfigDoc>> =
        observeSubcollection<ShiftConfigDoc>(companyId, "shiftConfigs", userId).map { list ->
            list.sortedBy { it.startMinuteOfDay }
        }

    fun observeAttendancePolicy(companyId: String, userId: String): Flow<AttendancePolicyDoc?> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        val docRef = db.collection("companies").document(companyId).collection("attendancePolicies").document("default")
        emitAll(
            docRef.snapshots()
                .map { it.toObject(AttendancePolicyDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error -> logOrRethrow(error, OperationType.GET, docRef.path, uid) }
        )
    }

    fun observeAttendancePunches(
        companyId: String,
        userId: String,
        canViewAllStaff: Boolean
    ): Flow<List<AttendancePunchDoc>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        val col = db.collection("companies").document(companyId).collection("attendancePunches")
        val query = if (canViewAllStaff) {
            col.whereArrayContains("memberUids", uid)
        } else {
            col.whereEqualTo("staffUid", uid).whereArrayContains("memberUids", uid)
        }
        emitAll(
            query.snapshots()
                .map { snap ->
                    snap.toObjects(AttendancePunchDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.deviceCapturedEpochMs }
                }
                .catch { error -> logOrRethrow(error, OperationType.LIST, col.path, uid) }
        )
    }

    fun observeStockVerifications(companyId: String, userId: String): Flow<List<StockVerificationDoc>> =
        observeSubcollection<StockVerificationDoc>(companyId, "stockVerifications", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeOfflineAttendance(companyId: String): Flow<List<OfflineAttendancePunchEntity>> =
        dao.observeOfflineAttendance(companyId)

    // --- SUPPLIERS ---

    suspend fun saveSupplier(
        company: CompanyDoc,
        supplier: SupplierDoc,
        existingSuppliers: List<SupplierDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val supId = supplier.id.ifBlank { "sup_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/suppliers/$supId"
        return try {
            require(supplier.companyName.trim().length >= 2) { "Supplier company name must be at least 2 characters." }
            val normName = supplier.companyName.trim().lowercase()
            val normCode = supplier.supplierCode.trim().uppercase().ifBlank { supId.takeLast(6).uppercase() }
            val duplicate = existingSuppliers.any {
                it.id != supplier.id && (it.companyName.trim().lowercase() == normName || it.supplierCode.trim().uppercase() == normCode)
            }
            if (duplicate) {
                return Result.failure(IllegalStateException("Duplicate supplier detected (matching name or code '$normCode')."))
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val ref = db.collection("companies").document(company.id).collection("suppliers").document(supId)
            if (supplier.id.isBlank()) {
                val initialBalance = if (supplier.currentBalance != 0.0) supplier.currentBalance else supplier.openingBalance
                val doc = supplier.copy(
                    id = supId,
                    companyId = company.id,
                    supplierCode = normCode,
                    currentBalance = initialBalance,
                    memberUids = memberUids
                )
                ref.set(doc.toCreateMap()).await()
                appendAudit(company.id, memberUids, actorName, "SUPPLIER_CREATED", "Supplier", supId, "Created supplier ${doc.companyName} ($normCode)")
            } else {
                val updates = mutableMapOf<String, Any>(
                    "supplierCode" to normCode.take(32),
                    "companyName" to supplier.companyName.trim().take(120),
                    "paymentTermsDays" to supplier.paymentTermsDays.coerceIn(0, 365),
                    "creditLimit" to supplier.creditLimit.coerceAtLeast(0.0),
                    "openingBalance" to supplier.openingBalance,
                    "currentBalance" to supplier.currentBalance,
                    "active" to supplier.active,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                supplier.contactPerson?.takeIf { it.isNotBlank() }?.let { updates["contactPerson"] = it.take(80) }
                supplier.mobile?.takeIf { it.isNotBlank() }?.let { updates["mobile"] = it.take(32) }
                supplier.email?.takeIf { it.isNotBlank() }?.let { updates["email"] = it.take(120) }
                supplier.address?.takeIf { it.isNotBlank() }?.let { updates["address"] = it.take(220) }
                supplier.country?.takeIf { it.isNotBlank() }?.let { updates["country"] = it.take(64) }
                supplier.vatTrnNumber?.takeIf { it.isNotBlank() }?.let { updates["vatTrnNumber"] = it.take(48) }
                supplier.logoRef?.takeIf { it.isNotBlank() }?.let { updates["logoRef"] = it.take(240) }
                supplier.notes?.takeIf { it.isNotBlank() }?.let { updates["notes"] = it.take(500) }
                ref.update(updates).await()
                appendAudit(company.id, memberUids, actorName, "SUPPLIER_UPDATED", "Supplier", supId, "Updated supplier ${supplier.companyName}")
            }
            Result.success(supId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun recordSupplierPayment(
        company: CompanyDoc,
        supplierId: String,
        purchaseOrderId: String?,
        amount: Double,
        notes: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        if (amount <= 0.0) return Result.failure(IllegalArgumentException("Payment amount must be greater than zero."))
        val path = "companies/${company.id}/suppliers/$supplierId"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(14)}"
            val supRef = db.collection("companies").document(company.id).collection("suppliers").document(supplierId)
            val poRef = purchaseOrderId?.takeIf { it.isNotBlank() }?.let {
                db.collection("companies").document(company.id).collection("purchaseOrders").document(it)
            }
            var supName = supplierId
            db.runTransaction { tr ->
                val supSnap = tr.get(supRef)
                val sup = supSnap.toObject(SupplierDoc::class.java)
                    ?: throw IllegalStateException("Supplier not found.")
                supName = sup.companyName
                val poSnap = poRef?.let { tr.get(it) }
                val po = poSnap?.toObject(PurchaseOrderDoc::class.java)

                val nextBal = PurchaseCalculator.round2((sup.currentBalance - amount).coerceAtLeast(0.0))
                val nextPaidTotal = PurchaseCalculator.round2(sup.totalPaid + amount)
                tr.update(
                    supRef,
                    mapOf(
                        "currentBalance" to nextBal,
                        "totalPaid" to nextPaidTotal,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )

                if (poRef != null && po != null) {
                    val newPoPaid = PurchaseCalculator.round2((po.paidAmount + amount).coerceAtMost(po.grandTotal))
                    val payStatus = when {
                        po.grandTotal - newPoPaid <= 0.01 -> "PAID"
                        newPoPaid > 0.0 -> "PARTIAL"
                        else -> "UNPAID"
                    }
                    tr.update(
                        poRef,
                        mapOf(
                            "paidAmount" to newPoPaid,
                            "paymentStatus" to payStatus,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()

            val txDoc = TransactionDoc(
                id = txId,
                companyId = company.id,
                referenceNo = "SPAY-${txId.takeLast(5).uppercase()}",
                txType = TransactionType.PAYMENT_OUT.name,
                status = TransactionStatus.COMPLETED.name,
                totalAmount = amount,
                paidAmount = amount,
                partyId = supplierId,
                partyName = supName,
                notes = notes ?: "Supplier payment",
                createdByUid = uid,
                createdByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id).collection("transactions").document(txId)
                .set(txDoc.toCreateMap()).await()
            appendAudit(company.id, memberUids, actorName, "SUPPLIER_PAYMENT", "Supplier", supplierId, "Paid ${formatMoney(amount, company.currencyCode)} to $supName")
            Result.success(txId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- SMART PURCHASE MANAGEMENT ---

    suspend fun saveOrReceivePurchaseOrder(
        company: CompanyDoc,
        po: PurchaseOrderDoc,
        existingPurchases: List<PurchaseOrderDoc>,
        allowNegativeOverride: Boolean,
        negativeOverrideReason: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val poId = po.id.ifBlank { "po_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/purchaseOrders/$poId"
        return try {
            require(po.supplierId.isNotBlank() && po.items.isNotEmpty()) {
                "Select a supplier and add at least one product line."
            }
            val targetStatus = PurchaseStatus.fromRaw(po.status)
            if (PurchaseCalculator.isDuplicateSupplierInvoice(existingPurchases, po.supplierId, po.supplierInvoiceNo, po.id) &&
                po.duplicateInvoiceOverrideReason.isNullOrBlank()
            ) {
                return Result.failure(
                    IllegalStateException("Duplicate supplier invoice '${po.supplierInvoiceNo}'. Admin override reason is required.")
                )
            }

            val computedItems = po.items.map { item ->
                val effReceived = when (targetStatus) {
                    PurchaseStatus.DRAFT, PurchaseStatus.PURCHASE_ORDER -> 0L
                    PurchaseStatus.RECEIVED -> item.orderedQty
                    PurchaseStatus.PARTIALLY_RECEIVED -> item.receivedQty.coerceIn(0L, item.orderedQty)
                    PurchaseStatus.RETURNED -> item.receivedQty.coerceIn(0L, item.orderedQty)
                    PurchaseStatus.CANCELLED -> item.receivedQty
                }
                PurchaseCalculator.computeLineItem(
                    productId = item.productId,
                    productSku = item.productSku,
                    productName = item.productName,
                    orderedQty = item.orderedQty,
                    receivedQty = effReceived,
                    unitCost = item.unitCost,
                    discountAmount = item.discountAmount,
                    taxPercent = item.taxPercent,
                    batchNumber = item.batchNumber,
                    expiryDateEpochMs = item.expiryDateEpochMs
                )
            }
            val totals = PurchaseCalculator.calculateTotals(
                items = computedItems,
                orderDiscount = po.discountTotal,
                vatPercent = po.vatPercent,
                paidAmount = po.paidAmount
            )
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val poRef = compRef.collection("purchaseOrders").document(poId)
            val supRef = compRef.collection("suppliers").document(po.supplierId)
            val isNew = po.id.isBlank()

            val whId = po.warehouseId?.takeIf { it.isNotBlank() }
            db.runTransaction { tr ->
                val prevPoSnap = if (!isNew) tr.get(poRef) else null
                val prevPo = prevPoSnap?.toObject(PurchaseOrderDoc::class.java)
                val prevStatus = PurchaseStatus.fromRaw(prevPo?.status)
                val supSnap = tr.get(supRef)
                val supplier = supSnap.toObject(SupplierDoc::class.java)
                    ?: throw IllegalStateException("Selected supplier no longer exists.")

                val whLocSnap = whId?.let { tr.get(compRef.collection("locations").document(it)) }
                val whLoc = whLocSnap?.toObject(LocationDoc::class.java)

                val productSnaps = computedItems.associate { line ->
                    line.productId to tr.get(compRef.collection("products").document(line.productId))
                }
                val whBalSnaps = if (whId != null) {
                    computedItems.associate { line ->
                        line.productId to tr.get(compRef.collection("warehouseStock").document("${whId}_${line.productId}"))
                    }
                } else emptyMap()

                // 1. Inventory adjustments ONLY when receiving or returning (never Draft / Purchase Order)
                if (targetStatus.increasesStock) {
                    for (line in computedItems) {
                        val prevRecv = prevPo?.items?.firstOrNull { it.productId == line.productId }?.receivedQty ?: 0L
                        val delta = PurchaseCalculator.stockDeltaForPurchaseReceiving(targetStatus, prevRecv, line.receivedQty)
                        if (delta > 0L) {
                            val prodRef = compRef.collection("products").document(line.productId)
                            val prod = productSnaps[line.productId]?.toObject(ProductDoc::class.java)
                                ?: throw IllegalStateException("Product ${line.productName} not found.")
                            val newStock = prod.stockQuantity + delta
                            val newAvgCost = if (prod.costingMethod == CostingMethod.LATEST.name || newStock <= 0L) {
                                line.unitCost
                            } else {
                                PurchaseCalculator.round2(((prod.stockQuantity * prod.costPrice) + (delta * line.unitCost)) / newStock.toDouble())
                            }
                            val prodUpdates = mutableMapOf<String, Any>(
                                "stockQuantity" to newStock,
                                "costPrice" to newAvgCost,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            line.batchNumber?.takeIf { it.isNotBlank() }?.let { prodUpdates["batchNumber"] = it }
                            line.expiryDateEpochMs?.takeIf { it > 0L }?.let { prodUpdates["expiryDateEpochMs"] = it }
                            tr.update(prodRef, prodUpdates)

                            if (whId != null) {
                                val existingWh = whBalSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                                val whQty = (existingWh?.quantity ?: 0L) + delta
                                val whDoc = WarehouseStockBalanceDoc(
                                    id = "${whId}_${line.productId}",
                                    companyId = company.id,
                                    locationId = whId,
                                    locationCode = whLoc?.code?.ifBlank { whId.take(12) } ?: whId.take(12),
                                    locationName = whLoc?.name?.ifBlank { po.warehouseName ?: whId } ?: (po.warehouseName ?: whId),
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = whQty,
                                    memberUids = memberUids
                                )
                                tr.set(compRef.collection("warehouseStock").document("${whId}_${line.productId}"), whDoc.toCreateMap())
                            }

                            val movId = "mov_${poId}_${line.productId}_${prevRecv}_${line.receivedQty}".take(120)
                            val movement = StockMovementDoc(
                                companyId = company.id,
                                movementType = StockMovementType.PURCHASE_IN.name,
                                productId = line.productId,
                                productSku = line.productSku,
                                productName = line.productName,
                                qtyIn = delta,
                                qtyOut = 0L,
                                previousStock = prod.stockQuantity,
                                newStock = newStock,
                                unitCost = line.unitCost,
                                toLocationId = whId,
                                referenceType = "PurchaseOrder",
                                referenceId = poId,
                                referenceNo = po.poNumber,
                                idempotencyKey = movId,
                                notes = "Purchase receive (${targetStatus.label})",
                                createdByUid = uid,
                                createdByName = actorName,
                                memberUids = memberUids
                            )
                            tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                        }
                    }

                    // Update supplier financial ledger proportionally on first transition into receiving state
                    if (!prevStatus.increasesStock) {
                        val addedPurchase = totals.grandTotal
                        val addedPaid = po.paidAmount.coerceIn(0.0, addedPurchase)
                        val addedBalance = (addedPurchase - addedPaid).coerceAtLeast(0.0)
                        tr.update(
                            supRef,
                            mapOf(
                                "totalPurchased" to PurchaseCalculator.round2(supplier.totalPurchased + addedPurchase),
                                "totalPaid" to PurchaseCalculator.round2(supplier.totalPaid + addedPaid),
                                "currentBalance" to PurchaseCalculator.round2(supplier.currentBalance + addedBalance),
                                "lastPurchaseEpochMs" to System.currentTimeMillis(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                } else if (targetStatus == PurchaseStatus.RETURNED && prevStatus != PurchaseStatus.RETURNED) {
                    for (line in computedItems) {
                        val retQty = line.receivedQty.takeIf { it > 0L } ?: line.orderedQty
                        if (retQty > 0L) {
                            val prodRef = compRef.collection("products").document(line.productId)
                            val prod = productSnaps[line.productId]?.toObject(ProductDoc::class.java)
                                ?: throw IllegalStateException("Product ${line.productName} not found.")
                            val nextStockRes = StockInventoryLogic.validateStockDelta(
                                currentStock = prod.stockQuantity,
                                delta = -retQty,
                                allowNegativeOverride = allowNegativeOverride,
                                overrideReason = negativeOverrideReason
                            )
                            val nextStock = nextStockRes.getOrElse { throw it }
                            tr.update(prodRef, mapOf("stockQuantity" to nextStock, "updatedAt" to FieldValue.serverTimestamp()))

                            if (whId != null) {
                                val existingWh = whBalSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                                if (existingWh != null) {
                                    val whQty = (existingWh.quantity - retQty).coerceAtLeast(0L)
                                    tr.set(
                                        compRef.collection("warehouseStock").document("${whId}_${line.productId}"),
                                        existingWh.copy(quantity = whQty, memberUids = memberUids).toCreateMap()
                                    )
                                }
                            }

                            val movId = "mov_ret_${poId}_${line.productId}".take(120)
                            val movement = StockMovementDoc(
                                companyId = company.id,
                                movementType = StockMovementType.PURCHASE_RETURN.name,
                                productId = line.productId,
                                productSku = line.productSku,
                                productName = line.productName,
                                qtyIn = 0L,
                                qtyOut = retQty,
                                previousStock = prod.stockQuantity,
                                newStock = nextStock,
                                unitCost = line.unitCost,
                                fromLocationId = whId,
                                referenceType = "PurchaseReturn",
                                referenceId = poId,
                                referenceNo = po.poNumber,
                                idempotencyKey = movId,
                                overrideNegativeReason = negativeOverrideReason,
                                notes = "Purchase return to ${supplier.companyName}",
                                createdByUid = uid,
                                createdByName = actorName,
                                memberUids = memberUids
                            )
                            tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                        }
                    }
                    tr.update(
                        supRef,
                        mapOf(
                            "currentBalance" to PurchaseCalculator.round2((supplier.currentBalance - totals.grandTotal).coerceAtLeast(0.0)),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }

                // 2. Write or update PurchaseOrderDoc (preserve createdAt on updates!)
                val cleanPo = po.copy(
                    id = poId,
                    companyId = company.id,
                    status = targetStatus.name,
                    subtotal = totals.subtotal,
                    discountTotal = totals.discountTotal,
                    vatAmount = totals.vatAmount,
                    grandTotal = totals.grandTotal,
                    paidAmount = po.paidAmount.coerceIn(0.0, totals.grandTotal),
                    paymentStatus = totals.paymentStatus,
                    overrideByUid = if (!po.duplicateInvoiceOverrideReason.isNullOrBlank()) uid else po.overrideByUid,
                    items = computedItems,
                    createdByUid = prevPo?.createdByUid ?: uid,
                    createdByName = prevPo?.createdByName ?: actorName,
                    memberUids = memberUids
                )
                if (prevPoSnap == null || !prevPoSnap.exists()) {
                    tr.set(poRef, cleanPo.toCreateMap())
                } else {
                    val createMap = cleanPo.toCreateMap().toMutableMap()
                    createMap.remove("createdAt")
                    createMap["updatedAt"] = FieldValue.serverTimestamp()
                    tr.update(poRef, createMap)
                }
            }.await()

            if (targetStatus.increasesStock) {
                emitNotification(
                    companyId = company.id,
                    memberUids = memberUids,
                    title = "Purchase Received: ${po.poNumber}",
                    message = "$actorName received ${po.poNumber} from ${po.supplierName} (${formatMoney(totals.grandTotal, company.currencyCode)}).",
                    severity = "INFO",
                    targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                    category = "PURCHASE"
                )
            }

            appendAudit(
                company.id,
                memberUids,
                actorName,
                "PURCHASE_${targetStatus.name}",
                "PurchaseOrder",
                poId,
                "PO ${po.poNumber} (${targetStatus.label}) • ${formatMoney(totals.grandTotal, company.currencyCode)}",
                transactionRef = po.poNumber
            )
            Result.success(poId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- DUAL QR & TRACKED ITEMS ---

    suspend fun registerTrackedItem(
        company: CompanyDoc,
        item: TrackedItemDoc,
        existingItems: List<TrackedItemDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val docId = item.id.ifBlank { "itm_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/trackedItems/$docId"
        return try {
            val qr = item.activeQrCode.trim()
            require(qr.isNotBlank() && item.productId.isNotBlank()) { "QR code and Product are required." }
            val conflict = existingItems.any { existing ->
                existing.id != docId && (existing.activeQrCode == qr || existing.qrHistory.any { it.oldQrCode == qr })
            }
            if (conflict) {
                return Result.failure(IllegalStateException("QR code '$qr' is already assigned or retired in this workspace."))
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val payload = item.copy(
                id = docId,
                companyId = company.id,
                itemId = item.itemId.ifBlank { "ITEM-${docId.takeLast(6).uppercase()}" },
                activeQrCode = qr,
                createdByUid = uid,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id).collection("trackedItems").document(docId)
                .set(payload.toCreateMap()).await()
            appendAudit(company.id, memberUids, actorName, "ITEM_QR_REGISTERED", "TrackedItem", docId, "Registered ${payload.itemId} -> $qr")
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun transitionTrackedItemStatus(
        company: CompanyDoc,
        item: TrackedItemDoc,
        newStatus: TrackedItemStatus,
        targetLocationId: String?,
        targetLocationName: String?,
        vehicleId: String?,
        notes: String?,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/trackedItems/${item.id}"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val updates = mutableMapOf<String, Any>(
                "status" to newStatus.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            targetLocationId?.takeIf { it.isNotBlank() }?.let { updates["currentLocationId"] = it.take(128) }
            targetLocationName?.takeIf { it.isNotBlank() }?.let { updates["currentLocationName"] = it.take(80) }
            vehicleId?.takeIf { it.isNotBlank() }?.let { updates["vehicleId"] = it.take(64) }
            db.collection("companies").document(company.id).collection("trackedItems").document(item.id)
                .update(updates).await()
            appendAudit(
                company.id,
                memberUids,
                actorName,
                "ITEM_STATUS_${newStatus.name}",
                "TrackedItem",
                item.id,
                "Item ${item.itemId} -> ${newStatus.label} ${notes ?: ""}".trim()
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun replaceTrackedItemQr(
        company: CompanyDoc,
        item: TrackedItemDoc,
        newQrCode: String,
        reason: String,
        existingItems: List<TrackedItemDoc>,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/trackedItems/${item.id}"
        return try {
            val cleanNew = newQrCode.trim()
            require(cleanNew.isNotBlank() && reason.trim().length >= 3) {
                "New unique QR code and replacement reason (min 3 chars) are required."
            }
            require(cleanNew != item.activeQrCode) { "New QR code must differ from current active QR." }
            val usedElsewhere = existingItems.any { other ->
                other.activeQrCode == cleanNew || other.qrHistory.any { it.oldQrCode == cleanNew }
            }
            if (usedElsewhere) {
                return Result.failure(IllegalStateException("QR code '$cleanNew' is already registered or retired."))
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val entry = QrReplacementEntry(
                oldQrCode = item.activeQrCode,
                newQrCode = cleanNew,
                reason = reason.trim().take(200),
                replacedByUid = uid,
                replacedByName = actorName,
                replacedAtEpochMs = System.currentTimeMillis()
            )
            val newHistory = (item.qrHistory + entry).takeLast(50).map { h ->
                mapOf(
                    "oldQrCode" to h.oldQrCode,
                    "newQrCode" to h.newQrCode,
                    "reason" to h.reason,
                    "replacedByUid" to h.replacedByUid,
                    "replacedByName" to h.replacedByName,
                    "replacedAtEpochMs" to h.replacedAtEpochMs
                )
            }
            db.collection("companies").document(company.id).collection("trackedItems").document(item.id)
                .update(
                    mapOf(
                        "activeQrCode" to cleanNew.take(128),
                        "qrHistory" to newHistory,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id,
                memberUids,
                actorName,
                "QR_REPLACED",
                "TrackedItem",
                item.id,
                "Replaced QR on ${item.itemId}: '${item.activeQrCode}' -> '$cleanNew' ($reason)"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- UNIFIED STOCK MOVEMENTS & CYCLE COUNTS ---

    suspend fun recordSmartStockScanMovement(
        company: CompanyDoc,
        product: ProductDoc,
        movementType: StockMovementType,
        qtyDelta: Long,
        fromLocationId: String?,
        toLocationId: String?,
        trackedItem: TrackedItemDoc?,
        allowNegativeOverride: Boolean,
        negativeOverrideReason: String?,
        idempotencyKey: String,
        notes: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val movId = "mov_${idempotencyKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(100)}"
        val path = "companies/${company.id}/stockMovements/$movId"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val movRef = compRef.collection("stockMovements").document(movId)
            val prodRef = compRef.collection("products").document(product.id)
            val targetWhId = if (qtyDelta > 0L) {
                toLocationId?.takeIf { it.isNotBlank() } ?: fromLocationId?.takeIf { it.isNotBlank() }
            } else {
                fromLocationId?.takeIf { it.isNotBlank() } ?: toLocationId?.takeIf { it.isNotBlank() }
            }
            val whLocRef = targetWhId?.let { compRef.collection("locations").document(it) }
            val whBalRef = targetWhId?.let { compRef.collection("warehouseStock").document("${it}_${product.id}") }
            var lowStockAlertProd: Pair<ProductDoc, Long>? = null

            db.runTransaction { tr ->
                if (tr.get(movRef).exists()) return@runTransaction
                val latestProd = tr.get(prodRef).toObject(ProductDoc::class.java)
                    ?: throw IllegalStateException("Product ${product.name} not found.")
                val whLoc = whLocRef?.let { tr.get(it).toObject(LocationDoc::class.java) }
                val whBal = whBalRef?.let { tr.get(it).toObject(WarehouseStockBalanceDoc::class.java) }

                val nextStock = StockInventoryLogic.validateStockDelta(
                    currentStock = latestProd.stockQuantity,
                    delta = qtyDelta,
                    allowNegativeOverride = allowNegativeOverride,
                    overrideReason = negativeOverrideReason
                ).getOrElse { throw it }

                tr.update(prodRef, mapOf("stockQuantity" to nextStock, "updatedAt" to FieldValue.serverTimestamp()))

                if (targetWhId != null && whLoc != null && whBalRef != null) {
                    val baseWh = whBal?.quantity ?: if (qtyDelta < 0L) latestProd.stockQuantity else 0L
                    val nextWhQty = (baseWh + qtyDelta).coerceAtLeast(0L)
                    tr.set(
                        whBalRef,
                        WarehouseStockBalanceDoc(
                            id = "${targetWhId}_${latestProd.id}",
                            companyId = company.id,
                            locationId = targetWhId,
                            locationCode = whLoc.code.ifBlank { targetWhId.take(12) },
                            locationName = whLoc.name.ifBlank { targetWhId },
                            productId = latestProd.id,
                            productSku = latestProd.sku,
                            productName = latestProd.name,
                            quantity = nextWhQty,
                            memberUids = memberUids
                        ).toCreateMap()
                    )
                }

                if (qtyDelta < 0L && nextStock <= latestProd.reorderLevel) {
                    lowStockAlertProd = latestProd to nextStock
                }

                val movement = StockMovementDoc(
                    companyId = company.id,
                    movementType = movementType.name,
                    productId = latestProd.id,
                    productSku = latestProd.sku,
                    productName = latestProd.name,
                    itemId = trackedItem?.itemId,
                    qtyIn = if (qtyDelta > 0L) qtyDelta else 0L,
                    qtyOut = if (qtyDelta < 0L) -qtyDelta else 0L,
                    previousStock = latestProd.stockQuantity,
                    newStock = nextStock,
                    unitCost = latestProd.costPrice,
                    fromLocationId = fromLocationId,
                    toLocationId = toLocationId,
                    referenceType = "SmartScan",
                    referenceId = trackedItem?.id ?: latestProd.id,
                    referenceNo = trackedItem?.itemId ?: latestProd.sku,
                    idempotencyKey = idempotencyKey,
                    overrideNegativeReason = negativeOverrideReason,
                    notes = notes,
                    createdByUid = uid,
                    createdByName = actorName,
                    memberUids = memberUids
                )
                tr.set(movRef, movement.toCreateMap())
            }.await()

            lowStockAlertProd?.let { (prod, nextQty) ->
                emitNotification(
                    companyId = company.id,
                    memberUids = memberUids,
                    title = "Low Stock Alert: ${prod.name}",
                    message = "SKU ${prod.sku} is at $nextQty ${prod.unitOfMeasure} (reorder: ${prod.reorderLevel}).",
                    severity = if (nextQty == 0L) "CRITICAL" else "WARNING",
                    targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                    category = "LOW_STOCK"
                )
            }

            appendAudit(company.id, memberUids, actorName, "STOCK_${movementType.name}", "Product", product.id, "Adjusted ${product.sku} by $qtyDelta")
            Result.success(movId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun submitStockVerification(
        company: CompanyDoc,
        product: ProductDoc,
        countedStock: Long,
        locationId: String?,
        locationName: String?,
        reason: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val verId = "ver_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val path = "companies/${company.id}/stockVerifications/$verId"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val variance = StockInventoryLogic.cycleCountVariance(product.stockQuantity, countedStock.coerceAtLeast(0L))
            val doc = StockVerificationDoc(
                id = verId,
                companyId = company.id,
                referenceNo = "CNT-${verId.takeLast(5).uppercase()}",
                locationId = locationId,
                locationName = locationName,
                productId = product.id,
                productSku = product.sku,
                productName = product.name,
                systemStock = product.stockQuantity,
                countedStock = countedStock.coerceAtLeast(0L),
                variance = variance,
                status = TransactionStatus.PENDING_APPROVAL.name,
                reason = reason,
                countedByUid = uid,
                countedByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id).collection("stockVerifications").document(verId)
                .set(doc.toCreateMap()).await()
            emitNotification(
                companyId = company.id,
                memberUids = memberUids,
                title = "Cycle Count Review: ${product.sku}",
                message = "$actorName counted $countedStock (system: ${product.stockQuantity}, variance: $variance).",
                severity = if (variance != 0L) "WARNING" else "INFO",
                targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                category = "AUDIT"
            )
            appendAudit(company.id, memberUids, actorName, "CYCLE_COUNT_SUBMITTED", "StockVerification", verId, "Counted ${product.sku}: $countedStock vs ${product.stockQuantity}")
            Result.success(verId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun approveOrRejectStockVerification(
        company: CompanyDoc,
        verification: StockVerificationDoc,
        approve: Boolean,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/stockVerifications/${verification.id}"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val verRef = compRef.collection("stockVerifications").document(verification.id)
            val prodRef = compRef.collection("products").document(verification.productId)
            val locId = verification.locationId?.takeIf { it.isNotBlank() }
            val whLocRef = locId?.let { compRef.collection("locations").document(it) }
            val whBalRef = locId?.let { compRef.collection("warehouseStock").document("${it}_${verification.productId}") }

            db.runTransaction { tr ->
                val prod = tr.get(prodRef).toObject(ProductDoc::class.java)
                    ?: throw IllegalStateException("Product not found for cycle count.")
                val whLoc = whLocRef?.let { tr.get(it).toObject(LocationDoc::class.java) }
                val whBal = whBalRef?.let { tr.get(it).toObject(WarehouseStockBalanceDoc::class.java) }

                val nextStatus = if (approve) TransactionStatus.COMPLETED else TransactionStatus.CANCELLED
                tr.update(
                    verRef,
                    mapOf(
                        "status" to nextStatus.name,
                        "approvedByUid" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                if (approve) {
                    val delta = verification.countedStock - prod.stockQuantity
                    tr.update(prodRef, mapOf("stockQuantity" to verification.countedStock, "updatedAt" to FieldValue.serverTimestamp()))
                    if (locId != null && whLoc != null && whBalRef != null) {
                        val nextWh = ((whBal?.quantity ?: prod.stockQuantity) + delta).coerceAtLeast(0L)
                        tr.set(
                            whBalRef,
                            WarehouseStockBalanceDoc(
                                id = "${locId}_${prod.id}",
                                companyId = company.id,
                                locationId = locId,
                                locationCode = whLoc.code.ifBlank { locId.take(12) },
                                locationName = whLoc.name.ifBlank { verification.locationName ?: locId },
                                productId = prod.id,
                                productSku = prod.sku,
                                productName = prod.name,
                                quantity = nextWh,
                                memberUids = memberUids
                            ).toCreateMap()
                        )
                    }
                    val movId = "mov_ver_${verification.id}".take(120)
                    val movement = StockMovementDoc(
                        companyId = company.id,
                        movementType = StockMovementType.CYCLE_ADJUSTMENT.name,
                        productId = prod.id,
                        productSku = prod.sku,
                        productName = prod.name,
                        qtyIn = if (delta > 0L) delta else 0L,
                        qtyOut = if (delta < 0L) -delta else 0L,
                        previousStock = prod.stockQuantity,
                        newStock = verification.countedStock,
                        unitCost = prod.costPrice,
                        toLocationId = verification.locationId,
                        referenceType = "StockVerification",
                        referenceId = verification.id,
                        referenceNo = verification.referenceNo,
                        idempotencyKey = movId,
                        notes = verification.reason ?: "Cycle count approval",
                        createdByUid = uid,
                        createdByName = actorName,
                        memberUids = memberUids
                    )
                    tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                }
            }.await()

            appendAudit(
                company.id,
                memberUids,
                actorName,
                if (approve) "CYCLE_COUNT_APPROVED" else "CYCLE_COUNT_REJECTED",
                "StockVerification",
                verification.id,
                "Cycle count ${verification.referenceNo}",
                previousValue = verification.systemStock.toString(),
                newValue = verification.countedStock.toString(),
                transactionRef = verification.referenceNo
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- STAFF DUTY PUNCH, PIN HASHING & SHIFT MANAGEMENT ---

    suspend fun setMemberPin(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        rawPin: String,
        assignedShiftId: String?,
        assignedModules: List<String>,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/members/${member.userId}"
        return try {
            val salt = PinSecurity.generateSalt()
            val hash = PinSecurity.hashPin(rawPin, salt)
            val updates = mutableMapOf<String, Any>(
                "pinHash" to hash,
                "pinSalt" to salt,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            assignedShiftId?.takeIf { it.isNotBlank() }?.let { updates["assignedShiftId"] = it.take(128) }
            if (assignedModules.isNotEmpty()) updates["assignedModules"] = assignedModules.distinct().take(30)

            db.collection("companies").document(company.id).collection("members").document(member.userId)
                .update(updates).await()
            appendAudit(company.id, company.memberUids.ifEmpty { listOf(uid) }, actorName, "MEMBER_PIN_UPDATED", "Member", member.userId, "Updated attendance PIN/shift for ${member.displayName}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveShiftConfig(company: CompanyDoc, shift: ShiftConfigDoc, actorName: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val shiftId = shift.id.ifBlank { "shf_${UUID.randomUUID().toString().replace("-", "").take(10)}" }
        val path = "companies/${company.id}/shiftConfigs/$shiftId"
        return try {
            require(shift.name.isNotBlank()) { "Shift name is required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val ref = db.collection("companies").document(company.id).collection("shiftConfigs").document(shiftId)
            val clean = shift.copy(id = shiftId, companyId = company.id, memberUids = memberUids)
            if (shift.id.isBlank()) {
                ref.set(clean.toCreateMap()).await()
            } else {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                ref.update(map).await()
            }
            appendAudit(company.id, memberUids, actorName, "SHIFT_SAVED", "ShiftConfig", shiftId, "Saved shift ${clean.name}")
            Result.success(shiftId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAttendancePolicy(company: CompanyDoc, policy: AttendancePolicyDoc, actorName: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/attendancePolicies/default"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val clean = policy.copy(id = "default", companyId = company.id, memberUids = memberUids)
            db.collection("companies").document(company.id).collection("attendancePolicies").document("default")
                .set(clean.toCreateMap()).await()
            appendAudit(company.id, memberUids, actorName, "ATTENDANCE_POLICY_SAVED", "AttendancePolicy", "default", "Updated geofence (${clean.geofenceEnabled}, ${clean.radiusMeters}m) & retention")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun submitDutyPunch(company: CompanyDoc, punch: AttendancePunchDoc, actorName: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val punchId = punch.clientOfflineId?.takeIf { it.isNotBlank() }
            ?: "pch_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val offlineDup = dao.getPendingOfflineAttendance(company.id).any {
            it.staffUid == uid && it.punchType == punch.punchType &&
                kotlin.math.abs(punch.deviceCapturedEpochMs - it.deviceCapturedEpochMs) < 60_000L
        }
        if (offlineDup) {
            return Result.failure(IllegalStateException("Duplicate ${punch.punchType} punch within 60 seconds blocked."))
        }
        if (!isNetworkConnected()) {
            dao.upsertOfflineAttendance(
                OfflineAttendancePunchEntity(
                    clientOfflineId = punchId,
                    companyId = company.id,
                    staffUid = uid,
                    staffName = punch.staffName.ifBlank { actorName },
                    staffRole = punch.staffRole,
                    shiftId = punch.shiftId,
                    shiftName = punch.shiftName,
                    punchType = punch.punchType,
                    localDateYmd = punch.localDateYmd,
                    deviceCapturedEpochMs = punch.deviceCapturedEpochMs,
                    latitude = punch.latitude,
                    longitude = punch.longitude,
                    accuracyMeters = punch.accuracyMeters,
                    gpsStatus = punch.gpsStatus,
                    gpsDistanceMeters = punch.gpsDistanceMeters,
                    geofenceOverrideReason = punch.geofenceOverrideReason,
                    selfieLocalRef = punch.selfieLocalRef,
                    selfieSha256 = punch.selfieSha256,
                    syncState = PunchVerificationStatus.PENDING_VERIFICATION.name
                )
            )
            com.example.data.sync.StockoraSyncScheduler.enqueueImmediateSync(appContext)
            return Result.success("QUEUED_OFFLINE:$punchId")
        }
        // Online duplicate punch guard (60-second cooldown on identical punchType)
        val recentDup = runCatching {
            db.collection("companies").document(company.id).collection("attendancePunches")
                .whereEqualTo("staffUid", uid)
                .whereArrayContains("memberUids", uid)
                .get()
                .await()
                .toObjects(AttendancePunchDoc::class.java)
                .any { existing ->
                    existing.punchType == punch.punchType &&
                        kotlin.math.abs(punch.deviceCapturedEpochMs - existing.deviceCapturedEpochMs) < 60_000L
                }
        }.getOrDefault(false)
        if (recentDup) {
            return Result.failure(IllegalStateException("Duplicate ${punch.punchType} punch within 60 seconds blocked."))
        }
        return uploadPunchToFirestore(
            company,
            punch.copy(
                id = punchId,
                clientOfflineId = punchId,
                staffUid = uid,
                verificationStatus = PunchVerificationStatus.SERVER_VERIFIED.name,
                deviceId = deviceMeta.deviceId,
                deviceModel = deviceMeta.deviceName
            )
        )
    }

    suspend fun syncOfflineAttendancePunches(company: CompanyDoc): Result<Int> {
        if (!isNetworkConnected()) return Result.failure(IllegalStateException("No internet connectivity"))
        return com.example.core.sync.StockoraSyncCoordinator.syncMutex.withLock {
            dao.recoverStuckSyncingAttendance(company.id)
            val pending = dao.getPendingOfflineAttendance(company.id)
            val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
            var count = 0
            for (item in pending) {
                dao.updateOfflineAttendanceState(item.clientOfflineId, "SYNCING", null)
                val punch = AttendancePunchDoc(
                    id = item.clientOfflineId,
                    companyId = item.companyId,
                    staffUid = item.staffUid,
                    staffName = item.staffName,
                    staffRole = item.staffRole,
                    shiftId = item.shiftId,
                    shiftName = item.shiftName,
                    punchType = item.punchType,
                    localDateYmd = item.localDateYmd,
                    deviceCapturedEpochMs = item.deviceCapturedEpochMs,
                    latitude = item.latitude,
                    longitude = item.longitude,
                    accuracyMeters = item.accuracyMeters,
                    gpsStatus = item.gpsStatus,
                    gpsDistanceMeters = item.gpsDistanceMeters,
                    geofenceOverrideReason = item.geofenceOverrideReason,
                    selfieLocalRef = item.selfieLocalRef,
                    selfieSha256 = item.selfieSha256,
                    verificationStatus = PunchVerificationStatus.SERVER_VERIFIED.name,
                    offlineCaptured = true,
                    clientOfflineId = item.clientOfflineId,
                    deviceId = deviceMeta.deviceId,
                    deviceModel = deviceMeta.deviceName,
                    memberUids = company.memberUids
                )
                val res = uploadPunchToFirestore(company, punch)
                if (res.isSuccess) {
                    dao.deleteOfflineAttendance(item.clientOfflineId)
                    count++
                } else {
                    dao.updateOfflineAttendanceState(item.clientOfflineId, "FAILED", res.exceptionOrNull()?.localizedMessage)
                }
            }
            Result.success(count)
        }
    }

    private suspend fun uploadPunchToFirestore(company: CompanyDoc, punch: AttendancePunchDoc): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val punchId = punch.id.ifBlank { "pch_${UUID.randomUUID().toString().replace("-", "").take(14)}" }
        val path = "companies/${company.id}/attendancePunches/$punchId"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val ref = db.collection("companies").document(company.id).collection("attendancePunches").document(punchId)
            if (ref.get().await().exists()) return Result.success(punchId)
            val payload = punch.copy(id = punchId, companyId = company.id, memberUids = memberUids)
            ref.set(payload.toCreateMap()).await()
            if (payload.gpsStatus != GpsVerificationStatus.VERIFIED.name ||
                payload.punchType in setOf(PunchType.DUTY_IN.name, PunchType.DUTY_OUT.name)
            ) {
                emitNotification(
                    companyId = company.id,
                    memberUids = memberUids,
                    title = "Attendance: ${payload.staffName} (${PunchType.fromRaw(payload.punchType).label})",
                    message = "Status: ${payload.gpsStatus}${payload.deviceModel?.let { " • $it" }.orEmpty()}",
                    severity = if (payload.gpsStatus == GpsVerificationStatus.OUTSIDE_GEOFENCE.name) "WARNING" else "INFO",
                    targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                    category = "ATTENDANCE"
                )
            }
            appendAudit(company.id, memberUids, payload.staffName, "ATTENDANCE_${payload.punchType}", "AttendancePunch", punchId, "${payload.staffName} ${payload.punchType} (${payload.gpsStatus})")
            Result.success(punchId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun correctAttendancePunch(
        company: CompanyDoc,
        punch: AttendancePunchDoc,
        newEpochMs: Long,
        newPunchType: PunchType,
        reason: String,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/attendancePunches/${punch.id}"
        return try {
            require(reason.trim().length >= 3) { "Admin correction requires a clear audit reason (min 3 chars)." }
            val original = punch.originalPunchEpochMs ?: punch.deviceCapturedEpochMs
            db.collection("companies").document(company.id).collection("attendancePunches").document(punch.id)
                .update(
                    mapOf(
                        "punchType" to newPunchType.name,
                        "deviceCapturedEpochMs" to newEpochMs,
                        "localDateYmd" to AttendanceCalculator.formatDubaiDateYmd(newEpochMs),
                        "originalPunchEpochMs" to original,
                        "correctedByUid" to uid,
                        "correctedByName" to actorName.take(80),
                        "correctionReason" to reason.trim().take(240),
                        "verificationStatus" to PunchVerificationStatus.SERVER_VERIFIED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id,
                company.memberUids.ifEmpty { listOf(uid) },
                actorName,
                "ATTENDANCE_CORRECTED",
                "AttendancePunch",
                punch.id,
                "Corrected ${punch.staffName} punch: $reason",
                previousValue = "${punch.punchType} @ ${punch.deviceCapturedEpochMs}",
                newValue = "${newPunchType.name} @ $newEpochMs"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private suspend fun emitNotification(
        companyId: String,
        memberUids: List<String>,
        title: String,
        message: String,
        severity: String,
        targetRoles: List<String> = emptyList(),
        category: String = "SYSTEM"
    ) {
        val notifId = "ntf_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val notif = NotificationDoc(
            companyId = companyId,
            title = title,
            message = message,
            severity = severity,
            markedRead = false,
            targetRoles = targetRoles,
            category = category,
            memberUids = memberUids
        )
        runCatching {
            db.collection("companies").document(companyId).collection("notifications").document(notifId)
                .set(notif.toCreateMap()).await()
        }
    }

    private suspend fun appendAudit(
        companyId: String,
        memberUids: List<String>,
        actorName: String,
        action: String,
        entityType: String,
        entityId: String,
        summary: String,
        previousValue: String? = null,
        newValue: String? = null,
        transactionRef: String? = null
    ) {
        val uid = auth.currentUser?.uid ?: return
        val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val log = AuditLogDoc(
            companyId = companyId,
            actorUid = uid,
            actorName = actorName,
            action = action,
            entityType = entityType,
            entityId = entityId,
            summary = summary,
            previousValue = previousValue,
            newValue = newValue,
            deviceId = deviceMeta.deviceId,
            deviceModel = deviceMeta.deviceName,
            transactionRef = transactionRef,
            memberUids = memberUids
        )
        try {
            db.collection("companies").document(companyId).collection("auditLogs").document(logId)
                .set(log.toCreateMap()).await()
        } catch (_: Exception) {
        }
    }

    private fun logOrRethrow(error: Throwable, op: OperationType, path: String, expectedUid: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val ex = firestoreError ?: (error as? Exception)
        if (ex != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(ex, op, path)
        }
        throw error
    }
}
