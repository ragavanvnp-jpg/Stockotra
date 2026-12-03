package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.data.local.OfflineQueueEntity
import com.example.data.local.StockoraDatabase
import com.example.domain.model.CompanyDoc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app metadata and firestore database resource are configured for STOCKORA`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Stockora", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.firestore_database_id).contains("stockora"))
    }

    @Test
    fun `offline Room queue persists and deduplicates tenant transactions`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StockoraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.stockoraDao()
            val item = OfflineQueueEntity(
                clientOfflineId = "tx_offline_001",
                companyId = "cmp_alpha",
                referenceNo = "SAL-1001",
                txType = "SALE",
                status = "COMPLETED",
                productId = "prd_1",
                productName = "Industrial Sensor",
                quantity = 3,
                unitPrice = 40.0,
                taxAmount = 6.0,
                discountAmount = 0.0,
                totalAmount = 126.0,
                paidAmount = 126.0,
                partyId = null,
                partyName = "Walk-in",
                sourceLocationId = null,
                targetLocationId = null,
                notes = "Offline test",
                createdByUid = "user_1",
                createdByName = "Tester"
            )
            dao.upsertQueueItem(item)
            dao.upsertQueueItem(item) // Idempotent duplicate

            val alphaQueue = dao.observeQueueForCompany("cmp_alpha").first()
            val betaQueue = dao.observeQueueForCompany("cmp_beta").first()

            assertEquals(1, alphaQueue.size)
            assertEquals(0, betaQueue.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `report exporter generates branded PDF, CSV, and Excel files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(
            id = "cmp_test",
            name = "Acme Logistics Ltd",
            currencyCode = "USD",
            vatNumber = "VAT-9988"
        )
        val table = ReportTable(
            title = "Stock Summary",
            subtitle = "Unit Test Export",
            headers = listOf("SKU", "Name", "Qty"),
            rows = listOf(listOf("SKU-1", "Pallet Jack", "12")),
            summaryItems = listOf("Total SKUs" to "1")
        )

        val pdfFile = ReportExporter.exportBrandedPdf(context, company, table).getOrThrow()
        val csvFile = ReportExporter.exportCsv(context, company, table, asExcelCompatible = false).getOrThrow()
        val xlsFile = ReportExporter.exportCsv(context, company, table, asExcelCompatible = true).getOrThrow()

        assertTrue(pdfFile.exists() && pdfFile.length() > 100)
        assertTrue(csvFile.exists() && csvFile.readText().contains("Acme Logistics Ltd"))
        assertTrue(xlsFile.exists() && xlsFile.readText().contains("Workbook"))
    }
}
