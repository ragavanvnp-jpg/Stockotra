package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.logic.LocationTransferDirection
import com.example.domain.logic.MultiProductTransferLine
import com.example.domain.logic.TransferEndpointType
import com.example.domain.logic.VehicleDeliveryLogic
import com.example.domain.model.*
import com.example.ui.theme.*

private data class TransferEndpoint(
    val id: String,
    val label: String,
    val type: TransferEndpointType
)

@Composable
fun SmartTransferDialog(
    company: CompanyDoc,
    products: List<ProductDoc>,
    locations: List<LocationDoc>,
    vehicles: List<VehicleDoc>,
    warehouseStock: List<WarehouseStockBalanceDoc>,
    vehicleStock: List<VehicleStockBalanceDoc>,
    trackedItems: List<TrackedItemDoc>,
    initialDirection: LocationTransferDirection = LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE,
    onDismiss: () -> Unit,
    onConfirmTransfer: (
        direction: LocationTransferDirection,
        sourceId: String,
        sourceName: String,
        destinationId: String,
        destinationName: String,
        lines: List<MultiProductTransferLine>,
        notes: String?
    ) -> Unit
) {
    val activeLocations = remember(locations) { locations.filter { it.active } }
    val activeVehicles = remember(vehicles) { vehicles.filter { it.active } }
    val activeProducts = remember(products) { products.filter { it.active } }

    val defaultDir = remember(initialDirection, activeLocations.size, activeVehicles.size) {
        when {
            activeLocations.size >= 2 && initialDirection == LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE ->
                LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE
            activeLocations.isNotEmpty() && activeVehicles.isNotEmpty() ->
                LocationTransferDirection.WAREHOUSE_TO_VEHICLE
            activeVehicles.size >= 2 -> LocationTransferDirection.VEHICLE_TO_VEHICLE
            else -> initialDirection
        }
    }

    var direction by remember { mutableStateOf(defaultDir) }

    val sourceOptions = remember(direction, activeLocations, activeVehicles) {
        when (direction.sourceType) {
            TransferEndpointType.WAREHOUSE -> activeLocations.map {
                TransferEndpoint(it.id, "${it.code} • ${it.name}", TransferEndpointType.WAREHOUSE)
            }
            TransferEndpointType.VEHICLE -> activeVehicles.map {
                TransferEndpoint(it.id, "${it.registrationNumber} • ${it.name}", TransferEndpointType.VEHICLE)
            }
        }
    }
    val destOptions = remember(direction, activeLocations, activeVehicles) {
        when (direction.destinationType) {
            TransferEndpointType.WAREHOUSE -> activeLocations.map {
                TransferEndpoint(it.id, "${it.code} • ${it.name}", TransferEndpointType.WAREHOUSE)
            }
            TransferEndpointType.VEHICLE -> activeVehicles.map {
                TransferEndpoint(it.id, "${it.registrationNumber} • ${it.name}", TransferEndpointType.VEHICLE)
            }
        }
    }

    var selectedSourceId by remember(direction, sourceOptions) {
        mutableStateOf(sourceOptions.firstOrNull()?.id.orEmpty())
    }
    var selectedDestId by remember(direction, destOptions, selectedSourceId) {
        mutableStateOf(
            if (direction.sourceType == direction.destinationType) {
                destOptions.firstOrNull { it.id != selectedSourceId }?.id ?: destOptions.firstOrNull()?.id.orEmpty()
            } else {
                destOptions.firstOrNull()?.id.orEmpty()
            }
        )
    }

    val lines = remember { mutableStateListOf<MultiProductTransferLine>() }
    var selectedPickerProduct by remember(activeProducts) { mutableStateOf(activeProducts.firstOrNull()) }
    var pickerQtyText by remember { mutableStateOf("1") }
    var notes by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }

    fun availableAtSource(product: ProductDoc): Long {
        if (selectedSourceId.isBlank()) return 0L
        return when (direction.sourceType) {
            TransferEndpointType.WAREHOUSE -> {
                warehouseStock.firstOrNull {
                    it.locationId == selectedSourceId && it.productId == product.id
                }?.quantity ?: product.stockQuantity
            }
            TransferEndpointType.VEHICLE -> {
                vehicleStock.firstOrNull {
                    it.vehicleId == selectedSourceId && it.productId == product.id
                }?.loadedQty ?: 0L
            }
        }
    }

    fun addOrIncrementProduct(product: ProductDoc, addQty: Long, trackedItemId: String? = null) {
        if (addQty <= 0L) return
        val idx = lines.indexOfFirst { it.productId == product.id }
        if (idx >= 0) {
            val cur = lines[idx]
            lines[idx] = cur.copy(
                quantity = cur.quantity + addQty,
                trackedItemId = cur.trackedItemId ?: trackedItemId
            )
        } else {
            lines.add(
                MultiProductTransferLine(
                    productId = product.id,
                    productSku = product.sku,
                    productName = product.name,
                    quantity = addQty,
                    trackedItemId = trackedItemId
                )
            )
        }
    }

    val availabilityMap = remember(activeProducts, selectedSourceId, direction, warehouseStock, vehicleStock) {
        activeProducts.associate { p -> p.id to availableAtSource(p) }
    }

    val validationResult = remember(direction, selectedSourceId, selectedDestId, lines.toList(), availabilityMap) {
        VehicleDeliveryLogic.validateSmartLocationTransfer(
            direction = direction,
            sourceId = selectedSourceId.ifBlank { null },
            destinationId = selectedDestId.ifBlank { null },
            lines = lines.toList(),
            sourceAvailableByProduct = availabilityMap
        )
    }

    if (showScanner) {
        Dialog(
            onDismissRequest = { showScanner = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            SmartScannerOverlay(
                companyId = company.id,
                products = activeProducts,
                trackedItems = trackedItems,
                initialMode = ScannerCaptureMode.BATCH,
                onSingleResult = { res ->
                    when (res) {
                        is ScanResolution.MatchedProduct -> addOrIncrementProduct(res.product, 1L)
                        is ScanResolution.MatchedTrackedItem -> {
                            activeProducts.firstOrNull { it.id == res.item.productId }?.let { prod ->
                                addOrIncrementProduct(prod, 1L, res.item.itemId)
                            }
                        }
                        is ScanResolution.UnknownCode -> Unit
                    }
                    showScanner = false
                },
                onBatchConfirm = { scannedList ->
                    scannedList.forEach { res ->
                        when (res) {
                            is ScanResolution.MatchedProduct -> addOrIncrementProduct(res.product, 1L)
                            is ScanResolution.MatchedTrackedItem -> {
                                activeProducts.firstOrNull { it.id == res.item.productId }?.let { prod ->
                                    addOrIncrementProduct(prod, 1L, res.item.itemId)
                                }
                            }
                            is ScanResolution.UnknownCode -> Unit
                        }
                    }
                    showScanner = false
                },
                onClose = { showScanner = false }
            )
        }
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.95f)
            .widthIn(max = 640.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = stockoraHighlightTextColor())
                Column {
                    Text("Smart 4-Way Stock Transfer", fontWeight = FontWeight.Bold)
                    Text(
                        "Atomic multi-SKU warehouse & fleet dispatch",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("1. Transfer Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LocationTransferDirection.entries.forEach { dir ->
                        FilterChip(
                            selected = direction == dir,
                            onClick = { direction = dir },
                            label = { Text(dir.label) },
                            modifier = Modifier.testTag("transfer_dir_${dir.name.lowercase()}")
                        )
                    }
                }

                Text("2. Source Location", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                if (sourceOptions.isEmpty()) {
                    Text(
                        "No active ${direction.sourceType.name.lowercase()}s configured.",
                        color = stockoraDangerColor(),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        sourceOptions.forEach { opt ->
                            FilterChip(
                                selected = selectedSourceId == opt.id,
                                onClick = {
                                    selectedSourceId = opt.id
                                    if (direction.sourceType == direction.destinationType && selectedDestId == opt.id) {
                                        selectedDestId = destOptions.firstOrNull { it.id != opt.id }?.id.orEmpty()
                                    }
                                },
                                label = { Text(opt.label) }
                            )
                        }
                    }
                }

                Text("3. Destination Location", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                if (destOptions.isEmpty()) {
                    Text(
                        "No active ${direction.destinationType.name.lowercase()}s configured.",
                        color = stockoraDangerColor(),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        destOptions.forEach { opt ->
                            val isSameAsSource = direction.sourceType == direction.destinationType && opt.id == selectedSourceId
                            FilterChip(
                                selected = selectedDestId == opt.id,
                                enabled = !isSameAsSource,
                                onClick = { selectedDestId = opt.id },
                                label = { Text(opt.label) }
                            )
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("4. Products & Quantities", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedButton(
                        onClick = { showScanner = true },
                        modifier = Modifier.testTag("smart_transfer_scan_button")
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Batch Scan QR")
                    }
                }

                if (activeProducts.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        activeProducts.forEach { prod ->
                            val avail = availableAtSource(prod)
                            FilterChip(
                                selected = selectedPickerProduct?.id == prod.id,
                                onClick = { selectedPickerProduct = prod },
                                label = { Text("${prod.name} (Avail: $avail)") }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pickerQtyText,
                            onValueChange = { pickerQtyText = it.filter(Char::isDigit) },
                            label = { Text("Qty") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = selectedPickerProduct != null && (pickerQtyText.toLongOrNull() ?: 0L) > 0L,
                            onClick = {
                                val p = selectedPickerProduct ?: return@Button
                                val q = pickerQtyText.toLongOrNull() ?: 1L
                                addOrIncrementProduct(p, q)
                                pickerQtyText = "1"
                            },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("smart_transfer_add_line_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add SKU")
                        }
                    }
                }

                if (lines.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "5. Review Summary (${lines.size} SKU(s) • ${lines.sumOf { it.quantity }} units)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraAccentSubtextColor()
                            )
                            lines.forEachIndexed { index, line ->
                                val avail = availabilityMap[line.productId] ?: 0L
                                val over = line.quantity > avail
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${line.productName} (${line.productSku})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            "Avail at source: $avail${line.trackedItemId?.let { " • Item $it" } ?: ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (over) stockoraDangerColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                if (line.quantity > 1L) lines[index] = line.copy(quantity = line.quantity - 1L)
                                                else lines.removeAt(index)
                                            }
                                        ) {
                                            Icon(Icons.Default.RemoveCircleOutline, contentDescription = "Decrease")
                                        }
                                        Text("${line.quantity}", fontWeight = FontWeight.Bold)
                                        IconButton(
                                            onClick = {
                                                lines[index] = line.copy(quantity = line.quantity + 1L)
                                            }
                                        ) {
                                            Icon(Icons.Default.AddCircleOutline, contentDescription = "Increase")
                                        }
                                        IconButton(onClick = { lines.removeAt(index) }) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Remove", tint = stockoraDangerColor())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Transfer Reference / Driver Notes") },
                    modifier = Modifier.fillMaxWidth()
                )

                val err = validationResult.exceptionOrNull()
                if (err != null && lines.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraDangerBg(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            err.message ?: "Check transfer details",
                            color = stockoraDangerColor(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = validationResult.isSuccess,
                modifier = Modifier.testTag("confirm_smart_transfer_button"),
                onClick = {
                    val src = sourceOptions.firstOrNull { it.id == selectedSourceId } ?: return@Button
                    val dst = destOptions.firstOrNull { it.id == selectedDestId } ?: return@Button
                    val consolidated = validationResult.getOrNull() ?: return@Button
                    onConfirmTransfer(
                        direction,
                        src.id,
                        src.label,
                        dst.id,
                        dst.label,
                        consolidated,
                        notes.trim().ifBlank { null }
                    )
                }
            ) {
                Text("Confirm Smart Transfer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
