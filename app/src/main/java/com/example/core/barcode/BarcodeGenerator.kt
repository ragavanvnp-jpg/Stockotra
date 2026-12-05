package com.example.core.barcode

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

data class QrLabelSpec(
    val title: String,
    val subtitle: String,
    val qrPayload: String,
    val barcodeText: String,
    val footer: String
)

sealed interface ParsedScanCode {
    data class ProductQr(val companyId: String, val productId: String, val sku: String) : ParsedScanCode
    data class ItemQr(val companyId: String, val itemId: String, val qrCode: String) : ParsedScanCode
    data class PlainCode(val raw: String) : ParsedScanCode
}

object DualQrCodeCodec {
    fun encodeProductQr(companyId: String, productId: String, sku: String): String =
        "STOCKORA:PRD:$companyId:$productId:$sku"

    fun encodeItemQr(companyId: String, itemId: String, qrCode: String): String =
        "STOCKORA:ITM:$companyId:$itemId:$qrCode"

    fun parse(raw: String): ParsedScanCode {
        val trimmed = raw.trim()
        if (trimmed.startsWith("STOCKORA:PRD:")) {
            val parts = trimmed.split(":", limit = 5)
            if (parts.size == 5) {
                return ParsedScanCode.ProductQr(parts[2], parts[3], parts[4])
            }
        }
        if (trimmed.startsWith("STOCKORA:ITM:")) {
            val parts = trimmed.split(":", limit = 5)
            if (parts.size == 5) {
                return ParsedScanCode.ItemQr(parts[2], parts[3], parts[4])
            }
        }
        return ParsedScanCode.PlainCode(trimmed)
    }
}

/**
 * Real ISO 18004 QR Code (via ZXing) + Code-128B linear barcode encoder
 * for offline-safe SKU and physical item label printing.
 */
object BarcodeGenerator {
    private val CODE128_PATTERNS = arrayOf(
        "11011001100", "11001101100", "11001100110", "10010011000", "10010001100",
        "10001001100", "10011001000", "10011000100", "10001100100", "11001001000",
        "11001000100", "11000100100", "10110011100", "10011011100", "10011001110",
        "10111001100", "10011101100", "10011100110", "11001110010", "11001011100",
        "11001001110", "11011100100", "11001110100", "11101101110", "11101001100",
        "11100101100", "11100100110", "11101100100", "11100110100", "11100110010",
        "11011011000", "11011000110", "11000110110", "10100011000", "10001011000",
        "10001000110", "10110001000", "10001101000", "10001100010", "11010001000",
        "11000101000", "11000100010", "10110111000", "10110001110", "10001101110",
        "10111011000", "10111000110", "10001110110", "11101110110", "11010001110",
        "11000101110", "11011101000", "11011100010", "11011101110", "11101011000",
        "11101000110", "11100010110", "11101101000", "11101100010", "11100011010",
        "11101111010", "11001000010", "11110001010", "10100110000", "10100001100",
        "10010110000", "10010000110", "10000101100", "10000100110", "10110010000",
        "10110000100", "10011010000", "10011000010", "10000110100", "10000110010",
        "11000010010", "11001010000", "11110111010", "11000010100", "10001111010",
        "10100111100", "10010111100", "10010011110", "10111100100", "10011110100",
        "10011110010", "11110100100", "11110010100", "11110010010", "11011011110",
        "11011110110", "11110110110", "10101111000", "10100011110", "10001011110",
        "10111101000", "10111100010", "11110101000", "11110100010", "10111011110",
        "10111101110", "11101011110", "11110101110", "11010000100", "11010010000",
        "11010011100", "1100011101011"
    )

    fun encodeCode128B(input: String): List<Boolean> {
        val sanitized = input.ifBlank { "STOCKORA" }.take(32)
        val codes = mutableListOf(104)
        var checksum = 104
        sanitized.forEachIndexed { idx, ch ->
            val v = (ch.code - 32).coerceIn(0, 94)
            codes.add(v)
            checksum += v * (idx + 1)
        }
        codes.add(checksum % 103)
        codes.add(106)
        val bits = mutableListOf<Boolean>()
        codes.forEach { c ->
            CODE128_PATTERNS[c].forEach { bit -> bits.add(bit == '1') }
        }
        return bits
    }

    /**
     * Generates a genuine scannable ISO/IEC 18004 QR Code bit matrix via ZXing.
     */
    fun buildQrMatrix(payload: String): Array<BooleanArray> {
        val safePayload = payload.ifBlank { "STOCKORA" }
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 0,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val bitMatrix = QRCodeWriter().encode(safePayload, BarcodeFormat.QR_CODE, 0, 0, hints)
        val size = bitMatrix.width
        return Array(size) { r ->
            BooleanArray(bitMatrix.width) { c -> bitMatrix.get(c, r) }
        }
    }
}

@Composable
fun BarcodeGraphic(
    code: String,
    modifier: Modifier = Modifier
) {
    val bits = remember(code) { BarcodeGenerator.encodeCode128B(code) }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            val moduleWidth = size.width / bits.size.coerceAtLeast(1)
            bits.forEachIndexed { index, isBlack ->
                if (isBlack) {
                    drawRect(
                        color = Color(0xFF0F172A),
                        topLeft = Offset(index * moduleWidth, 0f),
                        size = Size(moduleWidth + 0.5f, size.height)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = code,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF0F172A)
        )
    }
}

@Composable
fun QrMatrixGraphic(
    payload: String,
    modifier: Modifier = Modifier
) {
    val matrix = remember(payload) { BarcodeGenerator.buildQrMatrix(payload) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(124.dp)) {
            val cell = size.width / matrix.size.coerceAtLeast(1)
            for (r in matrix.indices) {
                for (c in matrix[r].indices) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color(0xFF0F172A),
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.4f, cell + 0.4f)
                        )
                    }
                }
            }
        }
    }
}
