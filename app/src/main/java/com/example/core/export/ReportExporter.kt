package com.example.core.export

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.domain.model.CompanyDoc
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReportTable(
    val title: String,
    val subtitle: String,
    val headers: List<String>,
    val rows: List<List<String>>,
    val summaryItems: List<Pair<String, String>>
)

object ReportExporter {
    fun exportCsv(
        context: Context,
        company: CompanyDoc,
        report: ReportTable,
        asExcelCompatible: Boolean = false
    ): Result<File> {
        return try {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val ext = if (asExcelCompatible) "xls" else "csv"
            val safeTitle = report.title.lowercase().replace(Regex("[^a-z0-9]+"), "_")
            val file = File(dir, "stockora_${safeTitle}_${System.currentTimeMillis()}.$ext")

            if (asExcelCompatible) {
                val sb = StringBuilder()
                sb.append("<?xml version=\"1.0\"?>\n")
                sb.append("<?mso-application progid=\"Excel.Sheet\"?>\n")
                sb.append("<Workbook xmlns=\"urn:schemas-microsoft-com:office:spreadsheet\" xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\">\n")
                sb.append("<Worksheet ss:Name=\"${escapeXml(report.title.take(28))}\"><Table>\n")
                sb.append("<Row><Cell><Data ss:Type=\"String\">${escapeXml(company.name)} - ${escapeXml(report.title)}</Data></Cell></Row>\n")
                sb.append("<Row><Cell><Data ss:Type=\"String\">${escapeXml(report.subtitle)}</Data></Cell></Row>\n")
                sb.append("<Row>${report.headers.joinToString("") { "<Cell><Data ss:Type=\"String\">${escapeXml(it)}</Data></Cell>" }}</Row>\n")
                report.rows.forEach { row ->
                    sb.append("<Row>${row.joinToString("") { "<Cell><Data ss:Type=\"String\">${escapeXml(it)}</Data></Cell>" }}</Row>\n")
                }
                sb.append("</Table></Worksheet></Workbook>")
                file.writeText(sb.toString(), Charsets.UTF_8)
            } else {
                val sb = StringBuilder()
                sb.append("# ${company.name} | ${report.title}\n")
                val contact = listOfNotNull(company.companyAddress?.takeIf { it.isNotBlank() }, company.companyPhone?.takeIf { it.isNotBlank() }).joinToString(" | ")
                if (contact.isNotBlank()) sb.append("# $contact\n")
                company.invoiceHeaderNote?.takeIf { it.isNotBlank() }?.let { sb.append("# $it\n") }
                sb.append("# ${report.subtitle}\n")
                sb.append(report.headers.joinToString(",") { csvCell(it) }).append("\n")
                report.rows.forEach { row ->
                    sb.append(row.joinToString(",") { csvCell(it) }).append("\n")
                }
                company.invoiceFooterNote?.takeIf { it.isNotBlank() }?.let { sb.append("# $it\n") }
                file.writeText(sb.toString(), Charsets.UTF_8)
            }
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun exportBrandedPdf(
        context: Context,
        company: CompanyDoc,
        report: ReportTable
    ): Result<File> {
        return try {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safeTitle = report.title.lowercase().replace(Regex("[^a-z0-9]+"), "_")
            val file = File(dir, "stockora_${safeTitle}_${System.currentTimeMillis()}.pdf")

            try {
                writeNativeAndroidPdf(file, company, report)
            } catch (_: IllegalStateException) {
                // Fallback for headless JVM / Robolectric runners lacking native libandroid_runtime PDF JNI
                writePureKotlinPdfFallback(file, company, report)
            }
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun writeNativeAndroidPdf(file: File, company: CompanyDoc, report: ReportTable) {
        val pdf = PdfDocument()
        try {
            val pageWidth = 595
            val pageHeight = 842
            var pageNumber = 1
            var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            var canvas = page.canvas

            val headerPaint = Paint().apply {
                color = Color.parseColor("#20264D")
                style = Paint.Style.FILL
            }
            val accentPaint = Paint().apply {
                color = Color.parseColor("#63C5DA")
                style = Paint.Style.FILL
            }
            val indigoPaint = Paint().apply {
                color = Color.parseColor("#5367D9")
                textSize = 10f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val titlePaint = Paint().apply {
                color = Color.WHITE
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subTitlePaint = Paint().apply {
                color = Color.parseColor("#D5D9EB")
                textSize = 9.5f
            }
            val bodyBold = Paint().apply {
                color = Color.parseColor("#20264D")
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyRegular = Paint().apply {
                color = Color.parseColor("#596174")
                textSize = 9.5f
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#E1E5F0")
                strokeWidth = 1f
            }

            fun drawHeader() {
                canvas.drawRect(0f, 0f, pageWidth.toFloat(), 96f, headerPaint)
                canvas.drawRect(0f, 92f, pageWidth.toFloat(), 96f, accentPaint)
                canvas.drawText(company.name.uppercase(), 28f, 32f, titlePaint)
                val meta = buildString {
                    append("STOCKORA")
                    company.vatNumber?.takeIf { it.isNotBlank() }?.let { append("  •  VAT/TRN: $it") }
                    append("  •  ${company.currencyCode}")
                }
                canvas.drawText(meta, 28f, 49f, subTitlePaint)
                val contact = listOfNotNull(
                    company.companyAddress?.takeIf { it.isNotBlank() },
                    company.companyPhone?.takeIf { it.isNotBlank() }
                ).joinToString("  •  ")
                if (contact.isNotBlank()) {
                    canvas.drawText(contact.take(86), 28f, 64f, subTitlePaint)
                }
                val dateStr = com.example.domain.model.formatCompanyDateTime(
                    epochMs = System.currentTimeMillis(),
                    pattern = company.dateFormat,
                    language = com.example.domain.model.AppLanguage.fromCode(company.languageCode),
                    timeZoneId = company.timeZoneId
                )
                canvas.drawText("Generated: $dateStr (${company.timeZoneId})", 28f, 80f, subTitlePaint)
            }

            drawHeader()
            var y = 120f
            canvas.drawText(report.title, 28f, y, bodyBold.apply { textSize = 14f })
            y += 16f
            canvas.drawText(report.subtitle, 28f, y, bodyRegular)
            y += 16f
            company.invoiceHeaderNote?.takeIf { it.isNotBlank() }?.let { headerNote ->
                canvas.drawText(headerNote.take(92), 28f, y, indigoPaint)
                y += 16f
            }
            y += 4f

            if (report.summaryItems.isNotEmpty()) {
                report.summaryItems.chunked(3).forEach { chunk ->
                    var x = 28f
                    chunk.forEach { (k, v) ->
                        canvas.drawText("$k: $v", x, y, bodyBold.apply { textSize = 10f })
                        x += 180f
                    }
                    y += 18f
                }
                y += 8f
            }

            val colCount = report.headers.size.coerceAtLeast(1)
            val colWidth = (pageWidth - 56f) / colCount
            report.headers.forEachIndexed { i, h ->
                canvas.drawText(h.take(16), 28f + i * colWidth, y, bodyBold.apply { textSize = 9.5f })
            }
            y += 6f
            canvas.drawLine(28f, y, pageWidth - 28f, y, linePaint)
            y += 16f

            report.rows.forEach { row ->
                if (y > pageHeight - 60) {
                    pdf.finishPage(page)
                    pageNumber++
                    page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                    canvas = page.canvas
                    drawHeader()
                    y = 120f
                }
                row.forEachIndexed { i, cell ->
                    canvas.drawText(cell.take(18), 28f + i * colWidth, y, bodyRegular)
                }
                y += 16f
            }

            company.invoiceFooterNote?.takeIf { it.isNotBlank() }?.let { footerNote ->
                val footerY = (y + 18f).coerceAtMost(pageHeight - 28f)
                canvas.drawLine(28f, footerY - 12f, pageWidth - 28f, footerY - 12f, linePaint)
                canvas.drawText(footerNote.take(96), 28f, footerY, bodyRegular)
            }

            pdf.finishPage(page)
            FileOutputStream(file).use { pdf.writeTo(it) }
        } finally {
            runCatching { pdf.close() }
        }
    }

    private fun writePureKotlinPdfFallback(file: File, company: CompanyDoc, report: ReportTable) {
        fun escPdf(s: String): String = s
            .replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
        val lines = buildList {
            add("${company.name.uppercase()} - ${report.title}")
            val contact = listOfNotNull(
                company.companyAddress?.takeIf { it.isNotBlank() },
                company.companyPhone?.takeIf { it.isNotBlank() }
            ).joinToString(" | ")
            if (contact.isNotBlank()) add(contact)
            company.invoiceHeaderNote?.takeIf { it.isNotBlank() }?.let { add(it) }
            add(report.subtitle)
            report.summaryItems.forEach { (k, v) -> add("$k: $v") }
            add(report.headers.joinToString(" | "))
            report.rows.forEach { row -> add(row.joinToString(" | ")) }
            company.invoiceFooterNote?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        val streamBody = buildString {
            append("BT\n/F1 11 Tf\n36 780 Td\n")
            lines.take(40).forEachIndexed { idx, line ->
                if (idx > 0) append("0 -16 Td\n")
                append("(${escPdf(line)}) Tj\n")
            }
            append("ET\n")
        }
        val objects = listOf(
            "1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n",
            "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n",
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >> endobj\n",
            "4 0 obj << /Length ${streamBody.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${streamBody}endstream\nendobj\n",
            "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n"
        )
        val out = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        objects.forEach { obj ->
            offsets += out.length
            out.append(obj)
        }
        val xrefOffset = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { off ->
            out.append(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        out.append("trailer << /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        file.writeText(out.toString(), Charsets.US_ASCII)
    }

    fun exportQrLabelsPdf(
        context: Context,
        company: CompanyDoc,
        labels: List<com.example.core.barcode.QrLabelSpec>
    ): Result<File> {
        return try {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(dir, "stockora_labels_${System.currentTimeMillis()}.pdf")
            try {
                writeNativeLabelsPdf(file, company, labels)
            } catch (_: IllegalStateException) {
                val fallbackTable = ReportTable(
                    title = "QR & Barcode Labels",
                    subtitle = "${company.name} • ${labels.size} labels",
                    headers = listOf("Title", "Code", "Payload", "Info"),
                    rows = labels.map { listOf(it.title, it.barcodeText, it.qrPayload, it.footer) },
                    summaryItems = listOf("Labels" to "${labels.size}")
                )
                writePureKotlinPdfFallback(file, company, fallbackTable)
            }
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun exportSalesDocumentPdf(
        context: Context,
        company: CompanyDoc,
        order: com.example.domain.model.SalesOrderDoc,
        customer: com.example.domain.model.CustomerDoc? = null,
        payments: List<com.example.domain.model.PaymentDoc> = emptyList(),
        simplified: Boolean = false
    ): Result<File> {
        val docEnum = com.example.domain.model.SalesDocType.fromRaw(order.docType)
        val docHeading = when {
            simplified && docEnum == com.example.domain.model.SalesDocType.SALES_INVOICE -> "SIMPLIFIED TAX INVOICE"
            docEnum == com.example.domain.model.SalesDocType.SALES_INVOICE -> "TAX INVOICE"
            docEnum == com.example.domain.model.SalesDocType.DELIVERY_ORDER -> "DELIVERY NOTE"
            else -> docEnum.label.uppercase(Locale.US)
        }
        val subtitleParts = buildList {
            add("Doc #: ${order.docNumber}")
            add("Status: ${order.paymentStatus}")
            add("Method: ${com.example.domain.model.PaymentMethodType.fromRaw(order.paymentMethod).label}")
            order.vehicleRegNo?.takeIf { it.isNotBlank() }?.let { add("Vehicle: $it") }
            if (!simplified) {
                add("Customer: ${order.customerName}")
                val trn = order.customerTrn ?: customer?.vatTrnNumber
                if (!trn.isNullOrBlank()) add("Cust TRN: $trn")
            }
        }
        val headers = listOf("SKU / Item", "Qty", "Unit", "VAT%", "VAT", "Total")
        val rows = buildList {
            order.items.forEach { item ->
                add(
                    listOf(
                        "${item.productSku} ${item.productName}".take(22),
                        "${item.quantity}",
                        com.example.domain.model.formatMoney(item.unitPrice, company.currencyCode),
                        String.format(Locale.US, "%.1f%%", item.vatPercent),
                        com.example.domain.model.formatMoney(item.vatAmount, company.currencyCode),
                        com.example.domain.model.formatMoney(item.lineTotal, company.currencyCode)
                    )
                )
            }
            payments.take(3).forEach { p ->
                add(
                    listOf(
                        "Pay ${p.receiptNumber}",
                        p.entryKind,
                        p.method,
                        "-",
                        p.externalRef.orEmpty(),
                        com.example.domain.model.formatMoney(p.amount, company.currencyCode)
                    )
                )
            }
        }
        val balanceDue = (order.grandTotal - order.paidAmount).coerceAtLeast(0.0)
        val table = ReportTable(
            title = "$docHeading • ${order.docNumber}",
            subtitle = subtitleParts.joinToString(" • "),
            headers = headers,
            rows = rows.ifEmpty { listOf(listOf("-", "0", "0.00", "0%", "0.00", "0.00")) },
            summaryItems = listOf(
                "Subtotal" to com.example.domain.model.formatMoney(order.subtotal, company.currencyCode),
                "Discount" to com.example.domain.model.formatMoney(order.discountTotal, company.currencyCode),
                "Taxable" to com.example.domain.model.formatMoney(order.taxableAmount, company.currencyCode),
                "VAT (${String.format(Locale.US, "%.1f", order.vatPercent)}%)" to com.example.domain.model.formatMoney(order.vatAmount, company.currencyCode),
                "Grand Total" to com.example.domain.model.formatMoney(order.grandTotal, company.currencyCode),
                "Balance Due" to com.example.domain.model.formatMoney(balanceDue, company.currencyCode)
            )
        )
        return exportBrandedPdf(context, company, table)
    }

    fun exportSubscriptionInvoicePdf(
        context: Context,
        company: CompanyDoc,
        invoice: com.example.domain.model.SubscriptionInvoiceDoc
    ): Result<File> {
        val uaePlan = com.example.domain.model.UaeSubscriptionPlan.fromBillingCycle(
            invoice.billingCycle,
            invoice.planCode
        )
        val currency = invoice.currencyCode.ifBlank { company.currencyCode }.ifBlank { "AED" }
        val country = invoice.countryCode.ifBlank { company.countryCode.orEmpty() }.ifBlank { "AE" }
        val effSubtotal = invoice.effectiveSubtotal()
        val effTax = invoice.effectiveTaxAmount()
        val effTotal = invoice.effectiveTotal()
        val isRefund = invoice.verificationStatus.equals("REFUNDED", ignoreCase = true) ||
            invoice.paymentType.equals("CREDIT_NOTE", ignoreCase = true)
        val invoiceTitlePrefix = when {
            isRefund -> "CREDIT NOTE / REFUND ($country)"
            country.equals("IN", ignoreCase = true) -> "INDIA GST TAX INVOICE"
            country.equals("AE", ignoreCase = true) -> "UAE VAT TAX INVOICE"
            country.equals("GB", ignoreCase = true) -> "UK VAT TAX INVOICE"
            else -> "TAX INVOICE ($country)"
        }
        val companyLang = com.example.domain.model.AppLanguage.fromCode(company.languageCode)
        val expiryDisplay = com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
            plan = uaePlan,
            expiryEpochMs = invoice.periodExpiryEpochMs.takeIf { it > 0L },
            lifetimeAccess = invoice.lifetimeAccess,
            dateFormat = company.dateFormat,
            language = companyLang,
            timeZoneId = company.timeZoneId
        )
        val renewalText = when {
            uaePlan.isTrial -> "Free Trial (No Recurring Charge)"
            uaePlan.isLifetime -> "One-Time Payment (Never Expires)"
            uaePlan.isOneTimePayment -> "One-Time Payment (No Auto-Renewal)"
            else -> "Recurring Auto-Renew"
        }
        val periodStart = if (invoice.periodStartEpochMs > 0L) {
            com.example.domain.model.formatCompanyDate(invoice.periodStartEpochMs, company.dateFormat, companyLang, company.timeZoneId)
        } else {
            com.example.domain.model.formatCompanyDate(invoice.issuedAtEpochMs.coerceAtLeast(System.currentTimeMillis()), company.dateFormat, companyLang, company.timeZoneId)
        }
        val features = invoice.includedFeatures.ifEmpty {
            com.example.domain.model.UaeSubscriptionPlan.coreIncludedFeatures
        }
        val taxCompRows = if (invoice.taxComponents.isNotEmpty()) {
            invoice.taxComponents.map { comp ->
                listOf(
                    "Tax: ${comp.name}",
                    "${String.format(Locale.US, "%.2f", comp.ratePercent)}%",
                    invoice.taxRuleCode,
                    if (invoice.taxInclusive) "Inclusive" else "Exclusive",
                    com.example.domain.model.formatMoney(comp.amount, currency)
                )
            }
        } else {
            emptyList()
        }
        val rows = listOf(
            listOf(
                invoice.planTitle.ifBlank { "STOCKORA ${uaePlan.displayName}" }.take(28),
                renewalText.take(24),
                periodStart,
                expiryDisplay.take(22),
                com.example.domain.model.formatMoney(effTotal, currency)
            )
        ) + taxCompRows + features.mapIndexed { idx, feat ->
            listOf("Included #${idx + 1}", feat.take(26), "Active", expiryDisplay.take(18), "Included")
        }

        val subtitleParts = buildList {
            add(invoice.billingName?.takeIf { it.isNotBlank() } ?: company.name)
            invoice.customerTaxId?.takeIf { it.isNotBlank() }?.let { add("Tax ID: $it") }
                ?: company.vatNumber?.takeIf { it.isNotBlank() }?.let { add("Tax ID: $it") }
            add("$country/$currency")
            add("Status: ${invoice.verificationStatus}")
            add("Gateway: ${invoice.paymentProvider}")
            invoice.paymentReference?.takeIf { it.isNotBlank() }?.let { add("Ref: $it") }
            invoice.billingAddress?.takeIf { it.isNotBlank() }?.let { add("Addr: ${it.take(36)}") }
        }
        val summaryItems = buildList {
            add("Subtotal ($currency)" to com.example.domain.model.formatMoney(effSubtotal, currency))
            if (invoice.taxComponents.isNotEmpty()) {
                invoice.taxComponents.forEach { comp ->
                    add("${comp.name} (${String.format(Locale.US, "%.1f", comp.ratePercent)}%)" to com.example.domain.model.formatMoney(comp.amount, currency))
                }
            } else {
                add(invoice.taxLabel.ifBlank { "Tax (${String.format(Locale.US, "%.1f", invoice.vatRatePercent)}%)" } to com.example.domain.model.formatMoney(effTax, currency))
            }
            if (invoice.discountAmount > 0.0) {
                add("Promo ${invoice.promoCode.orEmpty()}" to "-${com.example.domain.model.formatMoney(invoice.discountAmount, currency)}")
            }
            add((if (isRefund) "Total Refunded" else "Total Payable ($currency)") to com.example.domain.model.formatMoney(effTotal, currency))
            add("Expiry" to expiryDisplay)
            add("Verification" to invoice.verificationStatus)
        }

        val table = ReportTable(
            title = "$invoiceTitlePrefix • ${invoice.invoiceNumber}",
            subtitle = subtitleParts.joinToString(" • "),
            headers = listOf("Plan / Tax / Feature", "Detail", "Start Date", "Expiry Date", "Amount ($currency)"),
            rows = rows,
            summaryItems = summaryItems
        )
        return exportBrandedPdf(context, company, table)
    }

    private fun writeNativeLabelsPdf(
        file: File,
        company: CompanyDoc,
        labels: List<com.example.core.barcode.QrLabelSpec>
    ) {
        val pdf = PdfDocument()
        try {
            val pageWidth = 595
            val pageHeight = 842
            val margin = 24f
            val cardW = (pageWidth - margin * 3) / 2f
            val cardH = 165f
            val darkPaint = Paint().apply { color = Color.parseColor("#20264D"); style = Paint.Style.FILL }
            val borderPaint = Paint().apply {
                color = Color.parseColor("#E1E5F0")
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
            }
            val brandPaint = Paint().apply {
                color = Color.parseColor("#5367D9")
                textSize = 9.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val titlePaint = Paint().apply {
                color = Color.parseColor("#20264D")
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint().apply {
                color = Color.parseColor("#596174")
                textSize = 8.5f
            }

            labels.chunked(8).forEachIndexed { pageIdx, pageLabels ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIdx + 1).create())
                val canvas = page.canvas
                pageLabels.forEachIndexed { idx, spec ->
                    val col = idx % 2
                    val row = idx / 2
                    val left = margin + col * (cardW + margin)
                    val top = margin + row * (cardH + 16f)
                    canvas.drawRect(left, top, left + cardW, top + cardH, borderPaint)
                    canvas.drawText("STOCKORA • ${company.name.take(18)}", left + 10f, top + 16f, brandPaint)
                    canvas.drawText(spec.title.take(26), left + 10f, top + 31f, titlePaint)
                    canvas.drawText(spec.subtitle.take(30), left + 10f, top + 44f, subPaint)

                    val qr = com.example.core.barcode.BarcodeGenerator.buildQrMatrix(spec.qrPayload)
                    val qrSize = 72f
                    val cell = qrSize / qr.size.coerceAtLeast(1)
                    val qrLeft = left + 10f
                    val qrTop = top + 54f
                    for (r in qr.indices) {
                        for (c in qr[r].indices) {
                            if (qr[r][c]) {
                                canvas.drawRect(qrLeft + c * cell, qrTop + r * cell, qrLeft + (c + 1) * cell, qrTop + (r + 1) * cell, darkPaint)
                            }
                        }
                    }

                    val bits = com.example.core.barcode.BarcodeGenerator.encodeCode128B(spec.barcodeText)
                    val barAreaW = cardW - 102f
                    val barLeft = left + 92f
                    val barTop = top + 64f
                    val barMod = barAreaW / bits.size.coerceAtLeast(1)
                    bits.forEachIndexed { bIdx, on ->
                        if (on) {
                            canvas.drawRect(barLeft + bIdx * barMod, barTop, barLeft + (bIdx + 1) * barMod, barTop + 34f, darkPaint)
                        }
                    }
                    canvas.drawText(spec.barcodeText.take(24), barLeft, barTop + 48f, subPaint)
                    canvas.drawText(spec.footer.take(34), left + 10f, top + cardH - 12f, brandPaint)
                }
                pdf.finishPage(page)
            }
            FileOutputStream(file).use { pdf.writeTo(it) }
        } finally {
            runCatching { pdf.close() }
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun csvCell(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    private fun escapeXml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
