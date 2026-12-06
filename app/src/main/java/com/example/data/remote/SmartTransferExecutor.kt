package com.example.data.remote

import android.content.Context
import com.example.core.sync.DeviceIdentityHelper
import com.example.domain.logic.LocationTransferDirection
import com.example.domain.logic.MultiProductTransferLine
import com.example.domain.logic.TransferEndpointType
import com.example.domain.logic.VehicleDeliveryLogic
import com.example.domain.model.*
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class DecodedOfflineTransfer(
    val direction: LocationTransferDirection,
    val sourceId: String,
    val sourceName: String,
    val destinationId: String,
    val destinationName: String,
    val notes: String?,
    val lines: List<MultiProductTransferLine>
)

internal object SmartTransferExecutor {

    fun serializeTransferMetadata(
        direction: LocationTransferDirection,
        sourceId: String,
        sourceName: String,
        destinationId: String,
        destinationName: String,
        notes: String?,
        lines: List<MultiProductTransferLine>
    ): String {
        val root = JSONObject().apply {
            put("direction", direction.name)
            put("sourceId", sourceId)
            put("sourceName", sourceName)
            put("destinationId", destinationId)
            put("destinationName", destinationName)
            put("notes", notes ?: "")
            val arr = JSONArray()
            for (line in lines) {
                arr.put(
                    JSONObject().apply {
                        put("productId", line.productId)
                        put("productSku", line.productSku)
                        put("productName", line.productName)
                        put("quantity", line.quantity)
                        if (!line.trackedItemId.isNullOrBlank()) {
                            put("trackedItemId", line.trackedItemId)
                        }
                    }
                )
            }
            put("lines", arr)
        }
        return root.toString()
    }

    fun deserializeTransferMetadata(rawJson: String?): DecodedOfflineTransfer? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val dirName = obj.optString("direction", "")
            val direction = LocationTransferDirection.entries.firstOrNull { it.name == dirName }
                ?: return@runCatching null
            val sourceId = obj.optString("sourceId", "")
            val destinationId = obj.optString("destinationId", "")
            if (sourceId.isBlank() || destinationId.isBlank()) return@runCatching null
            val arr = obj.optJSONArray("lines") ?: return@runCatching null
            val lines = buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val pid = item.optString("productId", "")
                    val qty = item.optLong("quantity", 0L)
                    if (pid.isNotBlank() && qty > 0L) {
                        add(
                            MultiProductTransferLine(
                                productId = pid,
                                productSku = item.optString("productSku", pid),
                                productName = item.optString("productName", pid),
                                quantity = qty,
                                trackedItemId = item.optString("trackedItemId", "").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
            }
            if (lines.isEmpty()) return@runCatching null
            DecodedOfflineTransfer(
                direction = direction,
                sourceId = sourceId,
                sourceName = obj.optString("sourceName", sourceId),
                destinationId = destinationId,
                destinationName = obj.optString("destinationName", destinationId),
                notes = obj.optString("notes", "").takeIf { it.isNotBlank() },
                lines = lines
            )
        }.getOrNull()
    }

    suspend fun executeOnline(
        db: FirebaseFirestore,
        appContext: Context,
        uid: String,
        company: CompanyDoc,
        direction: LocationTransferDirection,
        sourceId: String,
        sourceName: String,
        destinationId: String,
        destinationName: String,
        lines: List<MultiProductTransferLine>,
        notes: String?,
        actorName: String,
        transferId: String? = null,
        referenceNo: String? = null
    ): Result<String> {
        val trfId = transferId?.takeIf { it.isNotBlank() }
            ?: "trf_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val trfRefNo = referenceNo?.takeIf { it.isNotBlank() }
            ?: "TRF-${trfId.takeLast(6).uppercase()}"
        val memberUids = company.memberUids.ifEmpty { listOf(uid) }
        val compRef = db.collection("companies").document(company.id)
        val txDocRef = compRef.collection("transactions").document(trfId)

        return try {
            // Consolidate duplicate product IDs cleanly before starting transaction reads
            val consolidated = VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = direction,
                sourceId = sourceId,
                destinationId = destinationId,
                lines = lines,
                sourceAvailableByProduct = lines.associate { it.productId to Long.MAX_VALUE }
            ).getOrElse { return Result.failure(it) }

            val summaryChanges = mutableListOf<String>()

            db.runTransaction { tr ->
                // --- PHASE 1: ALL FIRESTORE READS FIRST ---
                if (tr.get(txDocRef).exists()) {
                    return@runTransaction
                }

                val srcLocSnap = if (direction.sourceType == TransferEndpointType.WAREHOUSE) {
                    tr.get(compRef.collection("locations").document(sourceId))
                } else null
                val dstLocSnap = if (direction.destinationType == TransferEndpointType.WAREHOUSE) {
                    tr.get(compRef.collection("locations").document(destinationId))
                } else null
                val srcVehSnap = if (direction.sourceType == TransferEndpointType.VEHICLE) {
                    tr.get(compRef.collection("vehicles").document(sourceId))
                } else null
                val dstVehSnap = if (direction.destinationType == TransferEndpointType.VEHICLE) {
                    tr.get(compRef.collection("vehicles").document(destinationId))
                } else null

                val prodSnaps = consolidated.associate { line ->
                    line.productId to tr.get(compRef.collection("products").document(line.productId))
                }
                val srcWhSnaps = if (direction.sourceType == TransferEndpointType.WAREHOUSE) {
                    consolidated.associate { line ->
                        line.productId to tr.get(compRef.collection("warehouseStock").document("${sourceId}_${line.productId}"))
                    }
                } else emptyMap()
                val dstWhSnaps = if (direction.destinationType == TransferEndpointType.WAREHOUSE) {
                    consolidated.associate { line ->
                        line.productId to tr.get(compRef.collection("warehouseStock").document("${destinationId}_${line.productId}"))
                    }
                } else emptyMap()
                val srcVehBalSnaps = if (direction.sourceType == TransferEndpointType.VEHICLE) {
                    consolidated.associate { line ->
                        line.productId to tr.get(compRef.collection("vehicleStock").document("${sourceId}_${line.productId}"))
                    }
                } else emptyMap()
                val dstVehBalSnaps = if (direction.destinationType == TransferEndpointType.VEHICLE) {
                    consolidated.associate { line ->
                        line.productId to tr.get(compRef.collection("vehicleStock").document("${destinationId}_${line.productId}"))
                    }
                } else emptyMap()

                val srcLoc = srcLocSnap?.toObject(LocationDoc::class.java)
                val dstLoc = dstLocSnap?.toObject(LocationDoc::class.java)
                val srcVeh = srcVehSnap?.toObject(VehicleDoc::class.java)
                val dstVeh = dstVehSnap?.toObject(VehicleDoc::class.java)

                // Compute authoritative live availability map
                val availableByProduct = mutableMapOf<String, Long>()
                val loadedProducts = mutableMapOf<String, ProductDoc>()
                for (line in consolidated) {
                    val prod = prodSnaps[line.productId]?.toObject(ProductDoc::class.java)
                        ?: throw IllegalStateException("Product ${line.productName} no longer exists.")
                    loadedProducts[line.productId] = prod
                    val avail = if (direction.sourceType == TransferEndpointType.WAREHOUSE) {
                        val whBal = srcWhSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                        whBal?.quantity ?: prod.stockQuantity
                    } else {
                        val vBal = srcVehBalSnaps[line.productId]?.toObject(VehicleStockBalanceDoc::class.java)
                        vBal?.loadedQty ?: 0L
                    }
                    availableByProduct[line.productId] = avail
                }

                VehicleDeliveryLogic.validateSmartLocationTransfer(
                    direction = direction,
                    sourceId = sourceId,
                    destinationId = destinationId,
                    lines = consolidated,
                    sourceAvailableByProduct = availableByProduct
                ).getOrElse { throw it }

                // --- PHASE 2: ATOMIC WRITES ---
                var totalQty = 0L
                var totalValue = 0.0
                for (line in consolidated) {
                    val prod = loadedProducts.getValue(line.productId)
                    val qty = line.quantity
                    totalQty += qty
                    totalValue += qty * prod.costPrice

                    val srcBefore = availableByProduct[line.productId] ?: 0L
                    val srcAfter = srcBefore - qty

                    when (direction) {
                        LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE -> {
                            val srcRef = compRef.collection("warehouseStock").document("${sourceId}_${prod.id}")
                            val dstRef = compRef.collection("warehouseStock").document("${destinationId}_${prod.id}")
                            val dstBal = dstWhSnaps[prod.id]?.toObject(WarehouseStockBalanceDoc::class.java)
                            val dstBefore = dstBal?.quantity ?: 0L
                            val dstAfter = dstBefore + qty

                            val srcCode = srcLoc?.code?.ifBlank { sourceId.take(12) } ?: sourceId.take(12)
                            val srcNm = srcLoc?.name?.ifBlank { sourceName } ?: sourceName.ifBlank { sourceId }
                            val dstCode = dstLoc?.code?.ifBlank { destinationId.take(12) } ?: destinationId.take(12)
                            val dstNm = dstLoc?.name?.ifBlank { destinationName } ?: destinationName.ifBlank { destinationId }

                            val srcDoc = WarehouseStockBalanceDoc(
                                id = "${sourceId}_${prod.id}",
                                companyId = company.id,
                                locationId = sourceId,
                                locationCode = srcCode,
                                locationName = srcNm,
                                productId = prod.id,
                                productSku = prod.sku,
                                productName = prod.name,
                                quantity = srcAfter,
                                memberUids = memberUids
                            )
                            val dstDoc = WarehouseStockBalanceDoc(
                                id = "${destinationId}_${prod.id}",
                                companyId = company.id,
                                locationId = destinationId,
                                locationCode = dstCode,
                                locationName = dstNm,
                                productId = prod.id,
                                productSku = prod.sku,
                                productName = prod.name,
                                quantity = dstAfter,
                                memberUids = memberUids
                            )
                            tr.set(srcRef, srcDoc.toCreateMap())
                            tr.set(dstRef, dstDoc.toCreateMap())

                            val movOutId = "mov_tout_${trfId}_${prod.id}".take(120)
                            val movInId = "mov_tin_${trfId}_${prod.id}".take(120)
                            tr.set(
                                compRef.collection("stockMovements").document(movOutId),
                                StockMovementDoc(
                                    companyId = company.id,
                                    movementType = StockMovementType.TRANSFER_OUT.name,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    itemId = line.trackedItemId,
                                    qtyIn = 0L,
                                    qtyOut = qty,
                                    previousStock = srcBefore,
                                    newStock = srcAfter,
                                    unitCost = prod.costPrice,
                                    fromLocationId = sourceId,
                                    toLocationId = destinationId,
                                    referenceType = "SmartTransfer",
                                    referenceId = trfId,
                                    referenceNo = trfRefNo,
                                    idempotencyKey = movOutId,
                                    notes = notes ?: "WH transfer $srcNm -> $dstNm",
                                    createdByUid = uid,
                                    createdByName = actorName,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            tr.set(
                                compRef.collection("stockMovements").document(movInId),
                                StockMovementDoc(
                                    companyId = company.id,
                                    movementType = StockMovementType.TRANSFER_IN.name,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    itemId = line.trackedItemId,
                                    qtyIn = qty,
                                    qtyOut = 0L,
                                    previousStock = dstBefore,
                                    newStock = dstAfter,
                                    unitCost = prod.costPrice,
                                    fromLocationId = sourceId,
                                    toLocationId = destinationId,
                                    referenceType = "SmartTransfer",
                                    referenceId = trfId,
                                    referenceNo = trfRefNo,
                                    idempotencyKey = movInId,
                                    notes = notes ?: "WH receive $srcNm -> $dstNm",
                                    createdByUid = uid,
                                    createdByName = actorName,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            summaryChanges.add("${prod.sku}: -$qty ($srcNm) / +$qty ($dstNm)")
                        }

                        LocationTransferDirection.WAREHOUSE_TO_VEHICLE -> {
                            val srcRef = compRef.collection("warehouseStock").document("${sourceId}_${prod.id}")
                            val dstRef = compRef.collection("vehicleStock").document("${destinationId}_${prod.id}")
                            val dstBal = dstVehBalSnaps[prod.id]?.toObject(VehicleStockBalanceDoc::class.java)
                            val prodRef = compRef.collection("products").document(prod.id)
                            val newStoreStock = (prod.stockQuantity - qty).coerceAtLeast(0L)

                            val srcCode = srcLoc?.code?.ifBlank { sourceId.take(12) } ?: sourceId.take(12)
                            val srcNm = srcLoc?.name?.ifBlank { sourceName } ?: sourceName.ifBlank { sourceId }
                            val dstReg = dstVeh?.registrationNumber?.ifBlank { destinationName }
                                ?: destinationName.ifBlank { destinationId.take(16) }

                            tr.update(prodRef, mapOf("stockQuantity" to newStoreStock, "updatedAt" to FieldValue.serverTimestamp()))
                            tr.set(
                                srcRef,
                                WarehouseStockBalanceDoc(
                                    id = "${sourceId}_${prod.id}",
                                    companyId = company.id,
                                    locationId = sourceId,
                                    locationCode = srcCode,
                                    locationName = srcNm,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = srcAfter,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            val nextVehQty = (dstBal?.loadedQty ?: 0L) + qty
                            tr.set(
                                dstRef,
                                (dstBal ?: VehicleStockBalanceDoc(
                                    companyId = company.id,
                                    vehicleId = destinationId,
                                    registrationNumber = dstReg,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    memberUids = memberUids
                                )).copy(loadedQty = nextVehQty, memberUids = memberUids).toCreateMap()
                            )
                            val movId = "mov_load_${trfId}_${prod.id}".take(120)
                            tr.set(
                                compRef.collection("stockMovements").document(movId),
                                StockMovementDoc(
                                    companyId = company.id,
                                    movementType = StockMovementType.VEHICLE_LOAD.name,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    itemId = line.trackedItemId,
                                    qtyIn = 0L,
                                    qtyOut = qty,
                                    previousStock = srcBefore,
                                    newStock = srcAfter,
                                    unitCost = prod.costPrice,
                                    fromLocationId = sourceId,
                                    toLocationId = destinationId,
                                    referenceType = "SmartTransfer",
                                    referenceId = trfId,
                                    referenceNo = trfRefNo,
                                    idempotencyKey = movId,
                                    notes = notes ?: "Loaded $srcNm -> $dstReg",
                                    createdByUid = uid,
                                    createdByName = actorName,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            summaryChanges.add("${prod.sku}: $qty $srcNm -> $dstReg")
                        }

                        LocationTransferDirection.VEHICLE_TO_WAREHOUSE -> {
                            val srcRef = compRef.collection("vehicleStock").document("${sourceId}_${prod.id}")
                            val dstRef = compRef.collection("warehouseStock").document("${destinationId}_${prod.id}")
                            val dstBal = dstWhSnaps[prod.id]?.toObject(WarehouseStockBalanceDoc::class.java)
                            val prodRef = compRef.collection("products").document(prod.id)
                            val newStoreStock = prod.stockQuantity + qty

                            val dstCode = dstLoc?.code?.ifBlank { destinationId.take(12) } ?: destinationId.take(12)
                            val dstNm = dstLoc?.name?.ifBlank { destinationName } ?: destinationName.ifBlank { destinationId }
                            val srcReg = srcVeh?.registrationNumber?.ifBlank { sourceName } ?: sourceName.ifBlank { sourceId.take(16) }

                            tr.update(prodRef, mapOf("stockQuantity" to newStoreStock, "updatedAt" to FieldValue.serverTimestamp()))
                            tr.update(srcRef, mapOf("loadedQty" to srcAfter, "updatedAt" to FieldValue.serverTimestamp()))
                            val dstAfter = (dstBal?.quantity ?: 0L) + qty
                            tr.set(
                                dstRef,
                                WarehouseStockBalanceDoc(
                                    id = "${destinationId}_${prod.id}",
                                    companyId = company.id,
                                    locationId = destinationId,
                                    locationCode = dstCode,
                                    locationName = dstNm,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = dstAfter,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            val movId = "mov_unld_${trfId}_${prod.id}".take(120)
                            tr.set(
                                compRef.collection("stockMovements").document(movId),
                                StockMovementDoc(
                                    companyId = company.id,
                                    movementType = StockMovementType.VEHICLE_UNLOAD.name,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    itemId = line.trackedItemId,
                                    qtyIn = qty,
                                    qtyOut = 0L,
                                    previousStock = dstBal?.quantity ?: 0L,
                                    newStock = dstAfter,
                                    unitCost = prod.costPrice,
                                    fromLocationId = sourceId,
                                    toLocationId = destinationId,
                                    referenceType = "SmartTransfer",
                                    referenceId = trfId,
                                    referenceNo = trfRefNo,
                                    idempotencyKey = movId,
                                    notes = notes ?: "Unloaded $srcReg -> $dstNm",
                                    createdByUid = uid,
                                    createdByName = actorName,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            summaryChanges.add("${prod.sku}: $qty $srcReg -> $dstNm")
                        }

                        LocationTransferDirection.VEHICLE_TO_VEHICLE -> {
                            val srcRef = compRef.collection("vehicleStock").document("${sourceId}_${prod.id}")
                            val dstRef = compRef.collection("vehicleStock").document("${destinationId}_${prod.id}")
                            val dstBal = dstVehBalSnaps[prod.id]?.toObject(VehicleStockBalanceDoc::class.java)
                            val srcReg = srcVeh?.registrationNumber?.ifBlank { sourceName } ?: sourceName.ifBlank { sourceId.take(16) }
                            val dstReg = dstVeh?.registrationNumber?.ifBlank { destinationName } ?: destinationName.ifBlank { destinationId.take(16) }

                            tr.update(srcRef, mapOf("loadedQty" to srcAfter, "updatedAt" to FieldValue.serverTimestamp()))
                            val nextDstQty = (dstBal?.loadedQty ?: 0L) + qty
                            tr.set(
                                dstRef,
                                (dstBal ?: VehicleStockBalanceDoc(
                                    companyId = company.id,
                                    vehicleId = destinationId,
                                    registrationNumber = dstReg,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    memberUids = memberUids
                                )).copy(loadedQty = nextDstQty, memberUids = memberUids).toCreateMap()
                            )
                            val movId = "mov_vtr_${trfId}_${prod.id}".take(120)
                            tr.set(
                                compRef.collection("stockMovements").document(movId),
                                StockMovementDoc(
                                    companyId = company.id,
                                    movementType = StockMovementType.VEHICLE_TRANSFER.name,
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    itemId = line.trackedItemId,
                                    qtyIn = qty,
                                    qtyOut = qty,
                                    previousStock = srcBefore,
                                    newStock = srcAfter,
                                    unitCost = prod.costPrice,
                                    fromLocationId = sourceId,
                                    toLocationId = destinationId,
                                    referenceType = "SmartTransfer",
                                    referenceId = trfId,
                                    referenceNo = trfRefNo,
                                    idempotencyKey = movId,
                                    notes = notes ?: "Vehicle transfer $srcReg -> $dstReg",
                                    createdByUid = uid,
                                    createdByName = actorName,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                            summaryChanges.add("${prod.sku}: $qty $srcReg -> $dstReg")
                        }
                    }
                }

                // Shared parent TransactionDoc tying all transferred lines under one transaction ID
                val productLabel = if (consolidated.size == 1) {
                    consolidated.first().productName
                } else {
                    "${consolidated.size} products (${consolidated.first().productSku} +${consolidated.size - 1})"
                }
                val transferTx = TransactionDoc(
                    id = trfId,
                    companyId = company.id,
                    referenceNo = trfRefNo,
                    txType = TransactionType.TRANSFER.name,
                    status = TransactionStatus.COMPLETED.name,
                    productId = consolidated.firstOrNull()?.productId,
                    productName = productLabel.take(120),
                    quantity = totalQty,
                    unitPrice = if (totalQty > 0L) totalValue / totalQty else 0.0,
                    totalAmount = totalValue,
                    sourceLocationId = sourceId,
                    targetLocationId = destinationId,
                    notes = listOfNotNull(
                        "${direction.label}: $sourceName -> $destinationName",
                        notes?.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").take(500),
                    createdByUid = uid,
                    createdByName = actorName,
                    clientOfflineId = trfId,
                    memberUids = memberUids
                )
                tr.set(txDocRef, transferTx.toCreateMap())
            }.await()

            // Enriched AuditLog + role-targeted Transfer Notification (non-blocking)
            val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
            val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(14)}"
            val changeSummary = summaryChanges.joinToString("; ").ifBlank {
                "${consolidated.size} item(s), ${consolidated.sumOf { it.quantity }} units"
            }
            val auditLog = AuditLogDoc(
                companyId = company.id,
                actorUid = uid,
                actorName = actorName,
                action = "SMART_TRANSFER_${direction.name}",
                entityType = "Transfer",
                entityId = trfId,
                summary = "$trfRefNo: $sourceName -> $destinationName (${consolidated.size} SKU(s))",
                previousValue = "From: $sourceName".take(200),
                newValue = changeSummary.take(200),
                deviceId = deviceMeta.deviceId,
                deviceModel = deviceMeta.deviceName,
                transactionRef = trfRefNo,
                memberUids = memberUids
            )
            runCatching {
                compRef.collection("auditLogs").document(logId).set(auditLog.toCreateMap()).await()
            }

            val notifId = "ntf_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val notif = NotificationDoc(
                companyId = company.id,
                title = "Transfer $trfRefNo Completed",
                message = "$actorName moved ${consolidated.sumOf { it.quantity }} unit(s) ($sourceName -> $destinationName).",
                severity = "INFO",
                markedRead = false,
                targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                category = "TRANSFER",
                memberUids = memberUids
            )
            runCatching {
                compRef.collection("notifications").document(notifId).set(notif.toCreateMap()).await()
            }

            Result.success(trfId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
