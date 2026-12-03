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

/**
 * Pure-Kotlin deterministic Code-128B & 2D QR-style visual matrix encoder
 * for offline-safe SKU label printing and on-screen scanning display.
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
        val codes = mutableListOf(104) // Start Code B
        var checksum = 104
        sanitized.forEachIndexed { idx, ch ->
            val v = (ch.code - 32).coerceIn(0, 94)
            codes.add(v)
            checksum += v * (idx + 1)
        }
        codes.add(checksum % 103)
        codes.add(106) // Stop
        val bits = mutableListOf<Boolean>()
        codes.forEach { c ->
            CODE128_PATTERNS[c].forEach { bit -> bits.add(bit == '1') }
        }
        return bits
    }

    fun buildQrMatrix(payload: String, gridSize: Int = 21): Array<BooleanArray> {
        val matrix = Array(gridSize) { BooleanArray(gridSize) }
        fun drawFinder(top: Int, left: Int) {
            for (r in 0 until 7) {
                for (c in 0 until 7) {
                    val on = (r == 0 || r == 6 || c == 0 || c == 6) || (r in 2..4 && c in 2..4)
                    matrix[top + r][left + c] = on
                }
            }
        }
        drawFinder(0, 0)
        drawFinder(0, gridSize - 7)
        drawFinder(gridSize - 7, 0)
        val bytes = payload.ifBlank { "STOCKORA" }.encodeToByteArray()
        var seed = 0x5A3C
        bytes.forEach { seed = (seed * 31) xor (it.toInt() and 0xFF) }
        for (r in 0 until gridSize) {
            for (c in 0 until gridSize) {
                val inFinder = (r < 8 && c < 8) || (r < 8 && c >= gridSize - 8) || (r >= gridSize - 8 && c < 8)
                if (!inFinder) {
                    val b = bytes[(r * gridSize + c) % bytes.size].toInt()
                    matrix[r][c] = ((b xor (seed shr ((r + c) % 8))) and 1) == 1
                }
            }
        }
        return matrix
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
        Canvas(modifier = Modifier.size(116.dp)) {
            val cell = size.width / matrix.size
            for (r in matrix.indices) {
                for (c in matrix[r].indices) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color(0xFF0F2D6B),
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.4f, cell + 0.4f)
                        )
                    }
                }
            }
        }
    }
}
