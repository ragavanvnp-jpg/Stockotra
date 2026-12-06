package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.barcode.BarcodeGraphic
import com.example.core.barcode.DualQrCodeCodec
import com.example.core.barcode.QrMatrixGraphic
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.ExpiryAlertState
import com.example.domain.logic.StockInventoryLogic
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun InventoryScreen(
    snapshot: WorkspaceSnapshot,
    onSaveProduct: (ProductDoc) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onSaveCategory: (CategoryDoc) -> Unit,
    onSaveLocation: (LocationDoc) -> Unit,
    onOpenSmartScan: () -> Unit = {},
    onOpenSmartTransfer: () -> Unit = {}
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return

    var subTab by remember { mutableStateOf(0) } // 0: Products, 1: Categories, 2: Branches & Warehouses
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategoryFilter by remember { mutableStateOf<String?>(null) }

    var editingProduct by remember { mutableStateOf<ProductDoc?>(null) }
    var editingCategory by remember { mutableStateOf<CategoryDoc?>(null) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var barcodePreviewProduct by remember { mutableStateOf<ProductDoc?>(null) }
    var showScannerModal by remember { mutableStateOf(false) }

    val canManageInventory = snapshot.hasPermission(Permission.MANAGE_INVENTORY) || snapshot.hasPermission(Permission.CREATE)
    val canDelete = snapshot.hasPermission(Permission.DELETE)

    val filteredProducts = remember(snapshot.products, snapshot.categories, searchQuery, selectedCategoryFilter) {
        val selectedCatObj = snapshot.categories.firstOrNull { it.name == selectedCategoryFilter }
        val matchingCatNames = if (selectedCatObj == null) {
            emptySet()
        } else {
            val childNames = snapshot.categories.filter { it.parentCategoryId == selectedCatObj.id }.map { it.name }
            (listOf(selectedCatObj.name) + childNames).toSet()
        }
        snapshot.products.filter { p ->
            val matchesQuery = searchQuery.isBlank() ||
                p.name.contains(searchQuery, ignoreCase = true) ||
                p.sku.contains(searchQuery, ignoreCase = true) ||
                (p.barcode?.contains(searchQuery, ignoreCase = true) == true)
            val matchesCat = selectedCategoryFilter == null ||
                p.categoryName == selectedCategoryFilter ||
                (p.categoryName != null && p.categoryName in matchingCatNames)
            matchesQuery && matchesCat
        }
    }

    if (showScannerModal) {
        BarcodeScannerOverlay(
            products = snapshot.products,
            onCodeMatched = { code ->
                searchQuery = code
                showScannerModal = false
            },
            onClose = { showScannerModal = false }
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Products (${snapshot.products.size})") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Categories (${snapshot.categories.size})") })
            Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Locations (${snapshot.locations.size})") })
        }

        when (subTab) {
            0 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Search SKU, name, barcode...") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("inventory_search_input")
                            )
                            if (snapshot.isModuleEnabled(SaasModule.QR_BARCODE)) {
                                FilledTonalIconButton(
                                    onClick = { showScannerModal = true },
                                    modifier = Modifier
                                        .size(52.dp)
                                        .testTag("open_barcode_scanner_button")
                                ) {
                                    Icon(Icons.Default.QrCodeScanner, contentDescription = strings.scanBarcode)
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = selectedCategoryFilter == null,
                                onClick = { selectedCategoryFilter = null },
                                label = { Text("All") }
                            )
                            snapshot.categories.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategoryFilter == cat.name,
                                    onClick = { selectedCategoryFilter = cat.name },
                                    label = { Text(cat.name) }
                                )
                            }
                        }
                    }

                    if (snapshot.isModuleEnabled(SaasModule.QR_BARCODE)) {
                        item {
                            OutlinedButton(
                                onClick = onOpenSmartScan,
                                border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.7f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = stockoraLavenderTextColor()),
                                modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("inventory_open_smart_scan_button")
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("STOCKORA SMART SCAN (Dual QR / Cycle Count / Labels)")
                            }
                        }
                    }

                    if (!snapshot.isViewOnlyOwner && snapshot.isModuleEnabled(SaasModule.TRANSFERS) && snapshot.hasPermission(Permission.CREATE)) {
                        item {
                            FilledTonalButton(
                                onClick = onOpenSmartTransfer,
                                modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("inventory_smart_transfer_button")
                            ) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("4-Way Smart Transfer (Warehouse <-> Fleet)")
                            }
                        }
                    }

                    if (canManageInventory) {
                        item {
                            Button(
                                onClick = {
                                    editingProduct = ProductDoc(
                                        companyId = company.id,
                                        taxRatePercent = company.taxRatePercent,
                                        categoryName = snapshot.categories.firstOrNull()?.name,
                                        warehouseId = snapshot.locations.firstOrNull()?.id
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("add_product_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(strings.addProduct)
                            }
                        }
                    }

                    if (filteredProducts.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = strings.emptyInventoryTitle,
                                hint = strings.emptyInventoryHint,
                                actionLabel = if (canManageInventory) strings.addProduct else null,
                                onAction = if (canManageInventory) {
                                    { editingProduct = ProductDoc(companyId = company.id, taxRatePercent = company.taxRatePercent) }
                                } else null
                            )
                        }
                    } else {
                        items(filteredProducts, key = { it.id }) { prod ->
                            val lowThreshold = prod.minStock ?: prod.reorderLevel
                            val isLow = prod.stockQuantity <= lowThreshold
                            val whBalances = remember(snapshot.warehouseStock, prod.id) {
                                snapshot.warehouseStock.filter { it.productId == prod.id }
                            }
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, if (isLow) CrimsonDanger.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 3.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(prod.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            Text(
                                                "SKU: ${prod.sku}${prod.categoryName?.let { " • $it" } ?: ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            StatusPill(
                                                text = "${prod.stockQuantity} ${prod.unitOfMeasure}",
                                                containerColor = if (isLow) stockoraDangerBg() else stockoraSuccessBg(),
                                                contentColor = if (isLow) stockoraDangerColor() else stockoraSuccessColor()
                                            )
                                            if (isLow) {
                                                StatusPill(
                                                    text = "REORDER <= $lowThreshold",
                                                    containerColor = stockoraWarningBg(),
                                                    contentColor = stockoraWarningColor()
                                                )
                                            }
                                        }
                                    }

                                    if (whBalances.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            whBalances.forEach { bal ->
                                                StatusPill(
                                                    text = "${bal.locationCode}: ${bal.quantity}",
                                                    containerColor = stockoraLavenderChipBg(),
                                                    contentColor = stockoraLavenderTextColor()
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Sell: ${formatMoney(prod.sellingPrice, company.currencyCode)}  •  Cost: ${formatMoney(prod.costPrice, company.currencyCode)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = stockoraHighlightTextColor()
                                            )
                                            if (!prod.brand.isNullOrBlank()) {
                                                Text("Brand: ${prod.brand} • ${CostingMethod.fromRaw(prod.costingMethod).label}", style = MaterialTheme.typography.labelSmall, color = stockoraLavenderTextColor())
                                            }
                                            val expState = StockInventoryLogic.classifyExpiry(prod.expiryDateEpochMs)
                                            if (expState == ExpiryAlertState.EXPIRED || expState == ExpiryAlertState.EXPIRING_SOON) {
                                                Text(
                                                    "Expiry Alert: ${expState.label} (${prod.expiryDateEpochMs?.let { AttendanceCalculator.formatDubaiDateYmd(it) } ?: ""})",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = stockoraDangerColor(),
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            if (!prod.cylinderCapacity.isNullOrBlank()) {
                                                Text("Capacity: ${prod.cylinderCapacity}", style = MaterialTheme.typography.labelSmall, color = stockoraLavenderTextColor())
                                            }
                                            val extraStockBits = listOfNotNull(
                                                prod.minStock?.let { "Min: $it" },
                                                prod.maxStock?.let { "Max: $it" },
                                                prod.reservedStock.takeIf { it > 0L }?.let { "Reserved: $it" },
                                                prod.damagedStock.takeIf { it > 0L }?.let { "Damaged: $it" }
                                            )
                                            if (extraStockBits.isNotEmpty()) {
                                                Text(
                                                    extraStockBits.joinToString(" • "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (!prod.batchNumber.isNullOrBlank() || !prod.serialNumber.isNullOrBlank()) {
                                                Text(
                                                    listOfNotNull(
                                                        prod.batchNumber?.let { "Batch: $it" },
                                                        prod.serialNumber?.let { "S/N: $it" }
                                                    ).joinToString(" • "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Row {
                                            if (snapshot.isModuleEnabled(SaasModule.QR_BARCODE)) {
                                                IconButton(onClick = { barcodePreviewProduct = prod }) {
                                                    Icon(Icons.Default.QrCode2, contentDescription = "Show QR & Barcode")
                                                }
                                            }
                                            if (canManageInventory) {
                                                IconButton(onClick = { editingProduct = prod }) {
                                                    Icon(Icons.Default.Edit, contentDescription = "Edit product")
                                                }
                                            }
                                            if (canDelete) {
                                                IconButton(onClick = { onDeleteProduct(prod.id) }) {
                                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete product", tint = CrimsonDanger)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            title = "Categories & Subcategories",
                            subtitle = "Organize parent folders and nested subcategories for ${company.name}",
                            actionLabel = if (canManageInventory) "+ Add" else null,
                            onAction = if (canManageInventory) { { editingCategory = CategoryDoc(companyId = company.id) } } else null
                        )
                    }
                    val catById = snapshot.categories.associateBy { it.id }
                    val orderedCategories = snapshot.categories.sortedWith(
                        compareBy<CategoryDoc> { c ->
                            val parent = c.parentCategoryId?.let { catById[it] }
                            parent?.sortOrder ?: c.sortOrder
                        }.thenBy { c -> if (c.parentCategoryId == null) 0 else 1 }
                            .thenBy { it.sortOrder }
                    )
                    items(orderedCategories, key = { it.id }) { cat ->
                        val catIdx = orderedCategories.indexOfFirst { it.id == cat.id }
                        val parentName = cat.parentCategoryId?.let { catById[it]?.name }
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                            modifier = Modifier.padding(start = if (parentName != null) 20.dp else 0.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    if (parentName != null) Icons.Default.SubdirectoryArrowRight else Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = if (parentName != null) stockoraLavenderTextColor() else stockoraHighlightTextColor()
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(cat.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    parentName?.let {
                                        Text("Subcategory of $it", style = MaterialTheme.typography.labelSmall, color = stockoraLavenderTextColor())
                                    }
                                    cat.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                if (canManageInventory) {
                                    Row {
                                        IconButton(onClick = { editingCategory = cat }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit category")
                                        }
                                        IconButton(
                                            enabled = catIdx > 0,
                                            onClick = {
                                                onSaveCategory(cat.copy(sortOrder = (cat.sortOrder - 1).coerceAtLeast(0)))
                                            }
                                        ) {
                                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move category up")
                                        }
                                        IconButton(
                                            enabled = catIdx in 0 until (orderedCategories.size - 1),
                                            onClick = {
                                                onSaveCategory(cat.copy(sortOrder = cat.sortOrder + 1))
                                            }
                                        ) {
                                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move category down")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            title = strings.branchesWarehouses,
                            subtitle = "Multi-site stock control",
                            actionLabel = if (canManageInventory) "+ Add" else null,
                            onAction = if (canManageInventory) { { showLocationDialog = true } } else null
                        )
                    }
                    items(snapshot.locations, key = { it.id }) { loc ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        if (loc.locationType == LocationType.WAREHOUSE.name) Icons.Default.Warehouse else Icons.Default.Storefront,
                                        contentDescription = null,
                                        tint = ElectricLavender
                                    )
                                    Column {
                                        Text(loc.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text("${loc.code} • ${LocationType.fromRaw(loc.locationType).label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        loc.address?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                                StatusPill(
                                    text = if (loc.active) "ACTIVE" else "INACTIVE",
                                    containerColor = if (loc.active) stockoraSuccessBg() else stockoraDangerBg(),
                                    contentColor = if (loc.active) stockoraSuccessColor() else stockoraDangerColor()
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingProduct?.let { prod ->
        ProductEditorDialog(
            initial = prod,
            company = company,
            categories = snapshot.categories,
            locations = snapshot.locations,
            showGasFields = snapshot.isModuleEnabled(SaasModule.CYLINDER_EXCHANGE),
            showBatchFields = snapshot.isModuleEnabled(SaasModule.BATCH_TRACKING),
            showSerialFields = snapshot.isModuleEnabled(SaasModule.SERIAL_TRACKING),
            onDismiss = { editingProduct = null },
            onSave = { updated ->
                editingProduct = null
                onSaveProduct(updated)
            }
        )
    }

    editingCategory?.let { initialCat ->
        var catName by remember(initialCat.id) { mutableStateOf(initialCat.name) }
        var catDesc by remember(initialCat.id) { mutableStateOf(initialCat.description.orEmpty()) }
        var parentCatId by remember(initialCat.id) { mutableStateOf(initialCat.parentCategoryId) }
        val eligibleParents = snapshot.categories.filter { it.id != initialCat.id && it.parentCategoryId == null }
        AlertDialog(
            onDismissRequest = { editingCategory = null },
            title = { Text(if (initialCat.id.isBlank()) "New Category / Subcategory" else "Edit Category", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = catName, onValueChange = { catName = it }, label = { Text("Category Name *") }, singleLine = true)
                    OutlinedTextField(value = catDesc, onValueChange = { catDesc = it }, label = { Text("Description") })
                    if (eligibleParents.isNotEmpty()) {
                        Text("Parent Category (Optional Subcategory)", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = parentCatId == null, onClick = { parentCatId = null }, label = { Text("Top-Level") })
                            eligibleParents.forEach { p ->
                                FilterChip(selected = parentCatId == p.id, onClick = { parentCatId = p.id }, label = { Text(p.name) })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = catName.trim().isNotEmpty(),
                    onClick = {
                        editingCategory = null
                        onSaveCategory(
                            initialCat.copy(
                                name = catName.trim(),
                                parentCategoryId = parentCatId,
                                description = catDesc.trim().ifBlank { null }
                            )
                        )
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingCategory = null }) { Text("Cancel") } }
        )
    }

    if (showLocationDialog) {
        var locCode by remember { mutableStateOf("") }
        var locName by remember { mutableStateOf("") }
        var locType by remember { mutableStateOf(LocationType.WAREHOUSE) }
        var locAddress by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLocationDialog = false },
            title = { Text("New Branch / Warehouse", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LocationType.entries.forEach { t ->
                            FilterChip(selected = locType == t, onClick = { locType = t }, label = { Text(t.label) })
                        }
                    }
                    OutlinedTextField(value = locCode, onValueChange = { locCode = it }, label = { Text("Code (e.g. WH-02) *") }, singleLine = true)
                    OutlinedTextField(value = locName, onValueChange = { locName = it }, label = { Text("Name *") }, singleLine = true)
                    OutlinedTextField(value = locAddress, onValueChange = { locAddress = it }, label = { Text("Address") })
                }
            },
            confirmButton = {
                Button(
                    enabled = locName.trim().length >= 2 && locCode.trim().isNotEmpty(),
                    onClick = {
                        showLocationDialog = false
                        onSaveLocation(
                            LocationDoc(
                                companyId = company.id,
                                code = locCode.trim().uppercase(),
                                name = locName.trim(),
                                locationType = locType.name,
                                address = locAddress.trim().ifBlank { null }
                            )
                        )
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showLocationDialog = false }) { Text("Cancel") } }
        )
    }

    barcodePreviewProduct?.let { prod ->
        val codeValue = prod.barcode?.takeIf { it.isNotBlank() } ?: prod.sku
        AlertDialog(
            onDismissRequest = { barcodePreviewProduct = null },
            title = { Text("QR & Barcode Label", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(prod.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    QrMatrixGraphic(payload = DualQrCodeCodec.encodeProductQr(company.id, prod.id, prod.sku))
                    BarcodeGraphic(code = codeValue, modifier = Modifier.fillMaxWidth())
                    Text(
                        formatMoney(prod.sellingPrice, company.currencyCode),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = stockoraHighlightTextColor()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { barcodePreviewProduct = null }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun ProductEditorDialog(
    initial: ProductDoc,
    company: CompanyDoc,
    categories: List<CategoryDoc>,
    locations: List<LocationDoc>,
    showGasFields: Boolean,
    showBatchFields: Boolean,
    showSerialFields: Boolean,
    onDismiss: () -> Unit,
    onSave: (ProductDoc) -> Unit
) {
    var sku by remember { mutableStateOf(initial.sku) }
    var barcode by remember { mutableStateOf(initial.barcode.orEmpty()) }
    var name by remember { mutableStateOf(initial.name) }
    var categoryName by remember { mutableStateOf(initial.categoryName ?: categories.firstOrNull()?.name.orEmpty()) }
    var uom by remember { mutableStateOf(initial.unitOfMeasure) }
    var costText by remember { mutableStateOf(initial.costPrice.toString()) }
    var sellText by remember { mutableStateOf(initial.sellingPrice.toString()) }
    var qtyText by remember { mutableStateOf(initial.stockQuantity.toString()) }
    var reorderText by remember { mutableStateOf(initial.reorderLevel.toString()) }
    var minStockText by remember { mutableStateOf(initial.minStock?.toString().orEmpty()) }
    var maxStockText by remember { mutableStateOf(initial.maxStock?.toString().orEmpty()) }
    var reservedText by remember { mutableStateOf(initial.reservedStock.toString()) }
    var damagedText by remember { mutableStateOf(initial.damagedStock.toString()) }
    var brand by remember { mutableStateOf(initial.brand.orEmpty()) }
    var imageRef by remember { mutableStateOf(initial.imageRef.orEmpty()) }
    var costingMethod by remember { mutableStateOf(CostingMethod.fromRaw(initial.costingMethod)) }
    var expiryDateText by remember {
        mutableStateOf(
            initial.expiryDateEpochMs?.takeIf { it > 0L }?.let { AttendanceCalculator.formatDubaiDateYmd(it) }.orEmpty()
        )
    }
    var cylinderCapacity by remember { mutableStateOf(initial.cylinderCapacity.orEmpty()) }
    var batchNo by remember { mutableStateOf(initial.batchNumber.orEmpty()) }
    var serialNo by remember { mutableStateOf(initial.serialNumber.orEmpty()) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { imageRef = it.toString() }
    }

    val uoms = listOf("PCS", "KG", "LITER", "BOX", "METER", "SET", "CYLINDER")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Add Product" else "Edit Product", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Product Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("product_name_input"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sku, onValueChange = { sku = it }, label = { Text("SKU *") }, singleLine = true, modifier = Modifier.weight(1f).testTag("product_sku_input"))
                    OutlinedTextField(value = barcode, onValueChange = { barcode = it }, label = { Text("Barcode") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = brand, onValueChange = { brand = it }, label = { Text("Brand") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = expiryDateText, onValueChange = { expiryDateText = it }, label = { Text("Expiry (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("Costing Valuation Method", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CostingMethod.entries.forEach { m ->
                        FilterChip(selected = costingMethod == m, onClick = { costingMethod = m }, label = { Text(m.label) })
                    }
                }
                if (categories.isNotEmpty()) {
                    Text("Category", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { c ->
                            FilterChip(selected = categoryName == c.name, onClick = { categoryName = c.name }, label = { Text(c.name) })
                        }
                    }
                }
                Text("Unit of Measure", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    uoms.forEach { u ->
                        FilterChip(selected = uom == u, onClick = { uom = u }, label = { Text(u) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = costText, onValueChange = { costText = it }, label = { Text("Cost (${company.currencyCode})") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = sellText, onValueChange = { sellText = it }, label = { Text("Sell (${company.currencyCode})") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = qtyText, onValueChange = { qtyText = it }, label = { Text("Stock Qty") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = reorderText, onValueChange = { reorderText = it }, label = { Text("Reorder At") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = minStockText, onValueChange = { minStockText = it }, label = { Text("Min Stock") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = maxStockText, onValueChange = { maxStockText = it }, label = { Text("Max Stock") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = reservedText, onValueChange = { reservedText = it }, label = { Text("Reserved Qty") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = damagedText, onValueChange = { damagedText = it }, label = { Text("Damaged Qty") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (imageRef.isBlank()) "Pick Product Photo (Photo Picker)" else "Product Image Attached ✓")
                }
                if (showGasFields) {
                    OutlinedTextField(value = cylinderCapacity, onValueChange = { cylinderCapacity = it }, label = { Text("Cylinder Capacity (e.g. 12 KG)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (showBatchFields) {
                    OutlinedTextField(value = batchNo, onValueChange = { batchNo = it }, label = { Text("Batch / Lot Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (showSerialFields) {
                    OutlinedTextField(value = serialNo, onValueChange = { serialNo = it }, label = { Text("Serial Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty() && sku.trim().isNotEmpty(),
                modifier = Modifier.testTag("save_product_button"),
                onClick = {
                    val parsedExpiry = expiryDateText.trim().takeIf { it.length == 10 }?.let { raw ->
                        runCatching {
                            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                                timeZone = AttendanceCalculator.dubaiTimeZone
                            }.parse(raw)?.time
                        }.getOrNull()
                    }
                    onSave(
                        initial.copy(
                            sku = sku.trim().uppercase(),
                            barcode = barcode.trim().ifBlank { null },
                            name = name.trim(),
                            brand = brand.trim().ifBlank { null },
                            imageRef = imageRef.trim().ifBlank { null },
                            costingMethod = costingMethod.name,
                            expiryDateEpochMs = parsedExpiry,
                            categoryName = categoryName.ifBlank { null },
                            unitOfMeasure = uom,
                            costPrice = (costText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0),
                            sellingPrice = (sellText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0),
                            stockQuantity = (qtyText.toLongOrNull() ?: 0L).coerceAtLeast(0L),
                            reorderLevel = (reorderText.toLongOrNull() ?: 5L).coerceAtLeast(0L),
                            minStock = minStockText.trim().toLongOrNull()?.coerceAtLeast(0L),
                            maxStock = maxStockText.trim().toLongOrNull()?.coerceAtLeast(0L),
                            reservedStock = (reservedText.toLongOrNull() ?: 0L).coerceAtLeast(0L),
                            damagedStock = (damagedText.toLongOrNull() ?: 0L).coerceAtLeast(0L),
                            warehouseId = initial.warehouseId ?: locations.firstOrNull()?.id,
                            trackBatch = batchNo.isNotBlank(),
                            trackSerial = serialNo.isNotBlank(),
                            cylinderCapacity = cylinderCapacity.trim().ifBlank { null },
                            batchNumber = batchNo.trim().ifBlank { null },
                            serialNumber = serialNo.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Save Product") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun BarcodeScannerOverlay(
    products: List<ProductDoc>,
    onCodeMatched: (String) -> Unit,
    onClose: () -> Unit
) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var manualCode by remember { mutableStateOf("") }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("QR & Barcode Lookup", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close scanner")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (hasCameraPermission) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp),
                    border = BorderStroke(2.dp, LemonYellow)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                try {
                                    val provider = future.get()
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    provider.unbindAll()
                                    provider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview
                                    )
                                } catch (_: Exception) {
                                    // Emulators without back camera gracefully show blank preview
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(36.dp), tint = LemonYellow)
                        Text("Enable camera permission for live viewfinder scanning, or enter/scan via hardware barcode gun below.")
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Enable Camera Viewfinder")
                        }
                    }
                }
            }

            OutlinedTextField(
                value = manualCode,
                onValueChange = { manualCode = it },
                label = { Text("Enter or Scan SKU / Barcode") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                enabled = manualCode.isNotBlank(),
                onClick = { onCodeMatched(manualCode.trim()) },
                modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
            ) {
                Text("Find Matching Product")
            }

            if (products.isNotEmpty()) {
                Text("Quick Select Existing SKU", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(products.take(8), key = { it.id }) { p ->
                        ListItem(
                            headlineContent = { Text(p.name) },
                            supportingContent = { Text("SKU: ${p.sku}${p.barcode?.let { " | Barcode: $it" } ?: ""}") },
                            modifier = Modifier.clickable { onCodeMatched(p.sku) }
                        )
                    }
                }
            }
        }
    }
}
