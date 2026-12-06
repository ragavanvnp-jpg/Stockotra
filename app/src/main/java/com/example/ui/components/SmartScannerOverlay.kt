package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.example.core.barcode.DualQrCodeCodec
import com.example.core.barcode.ParsedScanCode
import com.example.domain.model.ProductDoc
import com.example.domain.model.TrackedItemDoc
import com.example.domain.model.TrackedItemStatus
import com.example.ui.theme.*
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

enum class ScannerCaptureMode(val label: String) {
    SINGLE("Single Scan"),
    CONTINUOUS("Continuous"),
    BATCH("Batch List")
}

sealed class ScanResolution {
    data class MatchedProduct(val product: ProductDoc, val rawCode: String) : ScanResolution()
    data class MatchedTrackedItem(val item: TrackedItemDoc, val rawCode: String) : ScanResolution()
    data class UnknownCode(val rawCode: String, val reason: String) : ScanResolution()
}

fun resolveScannedCode(
    rawCode: String,
    activeCompanyId: String,
    products: List<ProductDoc>,
    trackedItems: List<TrackedItemDoc>
): ScanResolution {
    val clean = rawCode.trim()
    if (clean.isBlank()) return ScanResolution.UnknownCode("", "Empty scan")

    when (val parsed = DualQrCodeCodec.parse(clean)) {
        is ParsedScanCode.ProductQr -> {
            if (parsed.companyId != activeCompanyId) {
                return ScanResolution.UnknownCode(clean, "Cross-tenant code blocked (belongs to ${parsed.companyId})")
            }
            val prod = products.firstOrNull { it.id == parsed.productId || it.sku.equals(parsed.sku, ignoreCase = true) }
            return if (prod != null) ScanResolution.MatchedProduct(prod, clean)
            else ScanResolution.UnknownCode(clean, "Product QR not found in active catalog")
        }
        is ParsedScanCode.ItemQr -> {
            if (parsed.companyId != activeCompanyId) {
                return ScanResolution.UnknownCode(clean, "Cross-tenant physical item QR blocked")
            }
            val item = trackedItems.firstOrNull { it.itemId == parsed.itemId || it.activeQrCode == parsed.qrCode }
            return if (item != null) {
                if (item.activeQrCode != parsed.qrCode && item.qrHistory.any { it.oldQrCode == parsed.qrCode }) {
                    ScanResolution.UnknownCode(clean, "Retired QR sticker! Use active QR: ${item.activeQrCode}")
                } else {
                    ScanResolution.MatchedTrackedItem(item, clean)
                }
            } else {
                ScanResolution.UnknownCode(clean, "Physical item not registered in tenant")
            }
        }
        is ParsedScanCode.PlainCode -> {
            val retired = trackedItems.firstOrNull { item -> item.qrHistory.any { it.oldQrCode.equals(clean, ignoreCase = true) } }
            if (retired != null && !retired.activeQrCode.equals(clean, ignoreCase = true)) {
                return ScanResolution.UnknownCode(clean, "Retired QR sticker for ${retired.itemId}. Scan new active QR: ${retired.activeQrCode}")
            }
            val item = trackedItems.firstOrNull {
                it.activeQrCode.equals(clean, ignoreCase = true) ||
                    it.itemId.equals(clean, ignoreCase = true) ||
                    it.serialNumber.equals(clean, ignoreCase = true)
            }
            if (item != null) return ScanResolution.MatchedTrackedItem(item, clean)

            val product = products.firstOrNull {
                it.sku.equals(clean, ignoreCase = true) ||
                    it.barcode.equals(clean, ignoreCase = true)
            }
            if (product != null) return ScanResolution.MatchedProduct(product, clean)
            return ScanResolution.UnknownCode(clean, "No product SKU/barcode or tracked item matches '$clean'")
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartScannerOverlay(
    companyId: String,
    products: List<ProductDoc>,
    trackedItems: List<TrackedItemDoc>,
    initialMode: ScannerCaptureMode = ScannerCaptureMode.SINGLE,
    onSingleResult: (ScanResolution) -> Unit,
    onBatchConfirm: (List<ScanResolution>) -> Unit,
    onClose: () -> Unit
) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var mode by remember { mutableStateOf(initialMode) }
    var torchOn by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var manualCode by remember { mutableStateOf("") }
    var lastResolution by remember { mutableStateOf<ScanResolution?>(null) }
    val batchItems = remember { mutableStateListOf<ScanResolution>() }
    var lastScanTimeMs by remember { mutableLongStateOf(0L) }
    var lastScannedRaw by remember { mutableStateOf("") }
    var duplicateWarning by remember { mutableStateOf<String?>(null) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(torchOn, boundCamera) {
        runCatching { boundCamera?.cameraControl?.enableTorch(torchOn) }
    }

    fun handleRawDetected(raw: String, bypassCooldown: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!bypassCooldown && raw == lastScannedRaw && (now - lastScanTimeMs) < 1800L) return
        lastScanTimeMs = now
        lastScannedRaw = raw

        val res = resolveScannedCode(raw, companyId, products, trackedItems)
        lastResolution = res
        when (mode) {
            ScannerCaptureMode.SINGLE -> {
                duplicateWarning = null
                if (res !is ScanResolution.UnknownCode || bypassCooldown) {
                    onSingleResult(res)
                }
            }
            ScannerCaptureMode.CONTINUOUS -> {
                duplicateWarning = null
                if (res !is ScanResolution.UnknownCode) {
                    batchItems.add(0, res)
                    onSingleResult(res)
                }
            }
            ScannerCaptureMode.BATCH -> {
                val dup = batchItems.any {
                    when {
                        it is ScanResolution.MatchedTrackedItem && res is ScanResolution.MatchedTrackedItem ->
                            it.item.itemId == res.item.itemId
                        it is ScanResolution.MatchedProduct && res is ScanResolution.MatchedProduct ->
                            it.product.id == res.product.id && it.rawCode == res.rawCode
                        else -> false
                    }
                }
                if (dup) {
                    duplicateWarning = "Duplicate scan blocked: '$raw' is already queued in this batch."
                } else if (res !is ScanResolution.UnknownCode) {
                    duplicateWarning = null
                    batchItems.add(0, res)
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("STOCKORA SMART SCAN", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onClose, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.Default.Close, contentDescription = "Close scanner")
                    }
                },
                actions = {
                    if (hasCameraPermission) {
                        IconButton(
                            onClick = { torchOn = !torchOn },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("scanner_torch_button")
                        ) {
                            Icon(
                                if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = if (torchOn) "Turn flashlight off" else "Turn flashlight on"
                            )
                        }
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScannerCaptureMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = {
                            mode = m
                            duplicateWarning = null
                        },
                        label = { Text(m.label) }
                    )
                }
            }

            if (hasCameraPermission) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    border = BorderStroke(2.dp, LemonYellow)
                ) {
                    val executor = remember { Executors.newSingleThreadExecutor() }
                    DisposableEffect(Unit) {
                        onDispose { executor.shutdown() }
                    }
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val scanner = BarcodeScanning.getClient(
                                BarcodeScannerOptions.Builder()
                                    .setBarcodeFormats(
                                        Barcode.FORMAT_QR_CODE,
                                        Barcode.FORMAT_CODE_128,
                                        Barcode.FORMAT_CODE_39,
                                        Barcode.FORMAT_EAN_13,
                                        Barcode.FORMAT_EAN_8,
                                        Barcode.FORMAT_UPC_A,
                                        Barcode.FORMAT_UPC_E,
                                        Barcode.FORMAT_DATA_MATRIX
                                    )
                                    .build()
                            )
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                try {
                                    val provider = future.get()
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    val analysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                    analysis.setAnalyzer(executor) { imageProxy ->
                                        @OptIn(ExperimentalGetImage::class)
                                        val mediaImg = imageProxy.image
                                        if (mediaImg != null) {
                                            val input = InputImage.fromMediaImage(
                                                mediaImg,
                                                imageProxy.imageInfo.rotationDegrees
                                            )
                                            scanner.process(input)
                                                .addOnSuccessListener { barcodes ->
                                                    barcodes.firstOrNull()?.rawValue?.let { raw ->
                                                        ContextCompat.getMainExecutor(ctx).execute {
                                                            handleRawDetected(raw)
                                                        }
                                                    }
                                                }
                                                .addOnCompleteListener { imageProxy.close() }
                                        } else {
                                            imageProxy.close()
                                        }
                                    }
                                    provider.unbindAll()
                                    boundCamera = provider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analysis
                                    )
                                } catch (_: Exception) {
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
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(32.dp), tint = stockoraHighlightTextColor())
                        Text("Allow camera permission for live ML Kit QR/Barcode scanning, or enter code manually below.")
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Enable Camera Scanner")
                        }
                    }
                }
            }

            duplicateWarning?.let { dupMsg ->
                Surface(shape = MaterialTheme.shapes.small, color = stockoraWarningBg(), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = stockoraWarningColor(), modifier = Modifier.size(18.dp))
                        Text(dupMsg, color = stockoraWarningColor(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            lastResolution?.let { res ->
                val (msg, container, fg) = when (res) {
                    is ScanResolution.MatchedProduct ->
                        Triple("Product: ${res.product.name} (${res.product.sku}) • Stock: ${res.product.stockQuantity}", stockoraSuccessBg(), stockoraSuccessColor())
                    is ScanResolution.MatchedTrackedItem ->
                        Triple("Item ${res.item.itemId} (${res.item.productName}) • Status: ${TrackedItemStatus.fromRaw(res.item.status).label}", stockoraLavenderChipBg(), stockoraLavenderTextColor())
                    is ScanResolution.UnknownCode ->
                        Triple(res.reason, stockoraDangerBg(), stockoraDangerColor())
                }
                Surface(shape = MaterialTheme.shapes.small, color = container, modifier = Modifier.fillMaxWidth()) {
                    Text(msg, color = fg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(10.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = manualCode,
                    onValueChange = { manualCode = it },
                    label = { Text("Manual SKU / Barcode / Item QR") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("manual_scan_input")
                )
                Button(
                    enabled = manualCode.isNotBlank(),
                    onClick = { handleRawDetected(manualCode.trim(), bypassCooldown = true) },
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("manual_scan_submit")
                ) {
                    Text("Scan")
                }
            }

            if (mode != ScannerCaptureMode.SINGLE && batchItems.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Scanned Queue (${batchItems.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Button(onClick = { onBatchConfirm(batchItems.toList()) }) {
                        Text("Apply Batch (${batchItems.size})")
                    }
                }
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f, fill = false)) {
                if (batchItems.isNotEmpty()) {
                    items(batchItems) { item ->
                        val title = when (item) {
                            is ScanResolution.MatchedProduct -> "${item.product.name} (${item.product.sku})"
                            is ScanResolution.MatchedTrackedItem -> "Item ${item.item.itemId} (${item.item.activeQrCode})"
                            is ScanResolution.UnknownCode -> item.rawCode
                        }
                        ListItem(
                            headlineContent = { Text(title, fontWeight = FontWeight.SemiBold) },
                            leadingContent = { Icon(Icons.Default.QrCode2, contentDescription = null, tint = stockoraLavenderTextColor()) }
                        )
                    }
                } else if (products.isNotEmpty()) {
                    items(products.take(6), key = { it.id }) { p ->
                        ListItem(
                            headlineContent = { Text(p.name) },
                            supportingContent = { Text("SKU: ${p.sku}${p.barcode?.let { " | Barcode: $it" } ?: ""}") },
                            modifier = Modifier.clickable { handleRawDetected(p.sku, bypassCooldown = true) }
                        )
                    }
                }
            }
        }
    }
}
