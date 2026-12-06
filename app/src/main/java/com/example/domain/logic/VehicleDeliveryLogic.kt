package com.example.domain.logic

import com.example.domain.model.DeliveryDoc
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.VehicleAssignmentDoc
import com.example.domain.model.VehicleDoc
import com.example.domain.model.VehicleStockBalanceDoc

enum class VehicleTransferDirection(val label: String) {
    STORE_TO_VEHICLE("Store -> Vehicle Load"),
    VEHICLE_TO_STORE("Vehicle -> Store Unload"),
    VEHICLE_TO_VEHICLE("Vehicle -> Vehicle Transfer")
}

enum class LocationTransferDirection(
    val label: String,
    val sourceType: TransferEndpointType,
    val destinationType: TransferEndpointType
) {
    WAREHOUSE_TO_WAREHOUSE("Warehouse -> Warehouse", TransferEndpointType.WAREHOUSE, TransferEndpointType.WAREHOUSE),
    WAREHOUSE_TO_VEHICLE("Warehouse -> Vehicle", TransferEndpointType.WAREHOUSE, TransferEndpointType.VEHICLE),
    VEHICLE_TO_WAREHOUSE("Vehicle -> Warehouse", TransferEndpointType.VEHICLE, TransferEndpointType.WAREHOUSE),
    VEHICLE_TO_VEHICLE("Vehicle -> Vehicle", TransferEndpointType.VEHICLE, TransferEndpointType.VEHICLE)
}

enum class TransferEndpointType {
    WAREHOUSE,
    VEHICLE
}

data class MultiProductTransferLine(
    val productId: String,
    val productSku: String,
    val productName: String,
    val quantity: Long,
    val trackedItemId: String? = null
)

object VehicleDeliveryLogic {
    fun normalizeRegistration(reg: String): String =
        reg.trim().uppercase().replace(Regex("\\s+"), " ")

    fun isDuplicateRegistration(
        existingVehicles: List<VehicleDoc>,
        registrationNumber: String,
        excludeVehicleId: String = ""
    ): Boolean {
        val norm = normalizeRegistration(registrationNumber).replace(" ", "")
        if (norm.isBlank()) return false
        return existingVehicles.any { v ->
            v.id != excludeVehicleId &&
                normalizeRegistration(v.registrationNumber).replace(" ", "") == norm
        }
    }

    /**
     * Prevents conflicting active primary driver assignments:
     * 1. One vehicle cannot have two simultaneous active PRIMARY_DRIVER assignments.
     * 2. One staff member cannot be active PRIMARY_DRIVER of two different vehicles simultaneously.
     */
    fun validatePrimaryDriverAssignment(
        existingAssignments: List<VehicleAssignmentDoc>,
        vehicleId: String,
        staffUid: String,
        assignmentRole: String
    ): Result<Unit> {
        if (assignmentRole != "PRIMARY_DRIVER") return Result.success(Unit)
        val activeVehiclePrimary = existingAssignments.firstOrNull {
            it.active && it.vehicleId == vehicleId && it.assignmentRole == "PRIMARY_DRIVER" && it.staffUid != staffUid
        }
        if (activeVehiclePrimary != null) {
            return Result.failure(
                IllegalStateException("Vehicle already has active primary driver '${activeVehiclePrimary.staffName}'. End or deactivate the current assignment first.")
            )
        }
        val activeStaffOtherVehicle = existingAssignments.firstOrNull {
            it.active && it.staffUid == staffUid && it.assignmentRole == "PRIMARY_DRIVER" && it.vehicleId != vehicleId
        }
        if (activeStaffOtherVehicle != null) {
            return Result.failure(
                IllegalStateException("Staff member is already primary driver on vehicle ${activeStaffOtherVehicle.registrationNumber}.")
            )
        }
        return Result.success(Unit)
    }

    fun validateVehicleStockTransfer(
        direction: VehicleTransferDirection,
        requestedQty: Long,
        storeAvailableQty: Long,
        sourceVehicleBalance: VehicleStockBalanceDoc?
    ): Result<Unit> {
        if (requestedQty <= 0L) {
            return Result.failure(IllegalArgumentException("Transfer quantity must be greater than zero."))
        }
        return when (direction) {
            VehicleTransferDirection.STORE_TO_VEHICLE -> {
                if (requestedQty > storeAvailableQty) {
                    Result.failure(IllegalStateException("Insufficient store stock (available: $storeAvailableQty, requested: $requestedQty)."))
                } else Result.success(Unit)
            }
            VehicleTransferDirection.VEHICLE_TO_STORE, VehicleTransferDirection.VEHICLE_TO_VEHICLE -> {
                val vehAvail = sourceVehicleBalance?.loadedQty ?: 0L
                if (requestedQty > vehAvail) {
                    Result.failure(IllegalStateException("Insufficient stock on vehicle (available: $vehAvail, requested: $requestedQty)."))
                } else Result.success(Unit)
            }
        }
    }

    fun validateDeliveryTransition(
        currentStatus: DeliveryStatus,
        targetStatus: DeliveryStatus,
        failedReason: String?,
        podConfirmed: Boolean
    ): Result<Unit> {
        if (currentStatus == DeliveryStatus.CANCELLED && targetStatus != DeliveryStatus.CANCELLED) {
            return Result.failure(IllegalStateException("Cancelled deliveries cannot be reopened."))
        }
        if (targetStatus == DeliveryStatus.FAILED && failedReason.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Provide a mandatory failure reason before marking Failed."))
        }
        if ((targetStatus == DeliveryStatus.DELIVERED || targetStatus == DeliveryStatus.PARTIALLY_DELIVERED) && !podConfirmed) {
            return Result.failure(IllegalStateException("Proof of Delivery confirmation (signature/photo or PoD consent notes) is required."))
        }
        return Result.success(Unit)
    }

    fun hasUnrecordedEmptyReturn(delivery: DeliveryDoc): Boolean {
        val emptyTotal = delivery.items.sumOf { it.emptyReturnedQty }
        return emptyTotal > 0L && !delivery.emptyReturnRecorded
    }

    fun validateSmartLocationTransfer(
        direction: LocationTransferDirection,
        sourceId: String?,
        destinationId: String?,
        lines: List<MultiProductTransferLine>,
        sourceAvailableByProduct: Map<String, Long>
    ): Result<List<MultiProductTransferLine>> {
        if (sourceId.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Select a valid source location."))
        }
        if (destinationId.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Select a valid destination location."))
        }
        if (sourceId == destinationId && direction.sourceType == direction.destinationType) {
            return Result.failure(IllegalArgumentException("Source and destination must be different."))
        }
        if (lines.isEmpty()) {
            return Result.failure(IllegalArgumentException("Add at least one product to transfer."))
        }
        val consolidated = linkedMapOf<String, MultiProductTransferLine>()
        for (line in lines) {
            if (line.productId.isBlank() || line.quantity <= 0L) {
                return Result.failure(IllegalArgumentException("All transfer lines must have a valid product and positive quantity."))
            }
            val existing = consolidated[line.productId]
            consolidated[line.productId] = if (existing == null) line else existing.copy(quantity = existing.quantity + line.quantity)
        }
        for (line in consolidated.values) {
            val available = sourceAvailableByProduct[line.productId] ?: 0L
            if (line.quantity > available) {
                return Result.failure(
                    IllegalStateException("Insufficient stock for ${line.productName} at source (available: $available, requested: ${line.quantity}).")
                )
            }
        }
        return Result.success(consolidated.values.toList())
    }
}
