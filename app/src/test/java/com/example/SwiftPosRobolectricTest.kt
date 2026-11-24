package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.SaleLineItem
import com.example.data.repository.PosRepository
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SwiftPosRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repository: PosRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepository(db.dao(), cloudSync = null)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun defaultsSeedAdmin1234AndCashier0000_withoutForbiddenDisplayName() = runTest {
        repository.initializeDefaults()
        val admin = repository.authenticatePin("1234")
        val cashier = repository.authenticatePin("0000")
        assertNotNull(admin)
        assertNotNull(cashier)
        assertEquals("Admin", admin?.name)
        assertEquals("ADMIN", admin?.role)
        assertEquals("Cashier", cashier?.name)
        assertEquals("CASHIER", cashier?.role)
    }

    @Test
    fun updateStaffPin_enforcesConfirmationAndDuplicatePinCheck() = runTest {
        repository.initializeDefaults()
        // Duplicate PIN with Cashier (0000) must fail
        val dupResult = repository.updateStaffPin("staff_admin", "0000", "0000")
        assertTrue(dupResult.isFailure)

        // Mismatched confirmation must fail
        val mismatchResult = repository.updateStaffPin("staff_admin", "5678", "5679")
        assertTrue(mismatchResult.isFailure)

        // Valid change succeeds and authenticates
        val okResult = repository.updateStaffPin("staff_admin", "5678", "5678")
        assertTrue(okResult.isSuccess)
        assertEquals("Admin", repository.authenticatePin("5678")?.name)
    }

    @Test
    fun creditSale_markPaid_andPartialRefund_restoresInventoryStock() = runTest {
        repository.initializeDefaults()
        val product = ProductEntity(
            id = "prod_test_1",
            name = "Cooking Oil",
            sku = "OIL-1",
            barcode = "1234567890",
            category = "Grocery",
            price = 20.0,
            cost = 14.0,
            stock = 10.0,
            minStock = 2.0,
            unit = "Liter"
        )
        repository.saveProduct(product, isCloudConnected = false)

        val sale = SaleEntity(
            id = "sale_credit_1",
            receiptNumber = "INV-CR-01",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("prod_test_1", "Cooking Oil", "Liter", 3.0, 20.0, 0.0))
            ),
            subtotal = 60.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 60.0,
            paymentMethod = "CREDIT",
            cashPaid = 0.0,
            cardPaid = 0.0,
            creditAmount = 60.0,
            creditStatus = "UNPAID",
            customerName = "Maria Santos",
            customerPhone = "+639171234567",
            cashierName = "Admin",
            status = "COMPLETED"
        )
        repository.saveSaleAndDeductStock(sale, isCloudConnected = false)

        // Stock deducted from 10 -> 7
        val afterSaleProd = db.dao().getProductById("prod_test_1")
        assertEquals(7.0, afterSaleProd!!.stock, 0.001)

        // Mark credit paid
        val paidRes = repository.markCreditPaid("sale_credit_1", paidViaCard = false, isCloudConnected = false)
        assertTrue(paidRes.isSuccess)
        assertEquals("PAID", db.dao().getSaleById("sale_credit_1")!!.creditStatus)

        // Partial refund of 1 Liter restores stock 7 -> 8
        val refundRes = repository.processRefund(
            saleId = "sale_credit_1",
            refundQuantities = mapOf("prod_test_1" to 1.0),
            refundAmount = 20.0,
            staffName = "Admin",
            isCloudConnected = false
        )
        assertTrue(refundRes.isSuccess)
        assertEquals(8.0, db.dao().getProductById("prod_test_1")!!.stock, 0.001)
        assertEquals("PARTIAL_REFUND", db.dao().getSaleById("sale_credit_1")!!.status)
        assertTrue(repository.stockLogs.first().any { it.reason.contains("Refund INV-CR-01") })
    }

    @Test
    fun exportHelper_generatesValidOpenXmlXlsxWorkbook() {
        val file = ExportHelper.writeXlsxFile(
            context = context,
            fileName = "test_inventory.xlsx",
            sheetName = "Inventory",
            headers = listOf("Name", "Unit", "Price"),
            rows = listOf(listOf("Mineral Water", "Bottle", "1.50"))
        )
        assertTrue(file.exists() && file.length() > 100)
        ZipFile(file).use { zip ->
            assertNotNull(zip.getEntry("[Content_Types].xml"))
            assertNotNull(zip.getEntry("xl/workbook.xml"))
            assertNotNull(zip.getEntry("xl/worksheets/sheet1.xml"))
        }
    }

    @Test
    fun escPosBuilder_includesStoreNameUnitsAndTotalsFor58mmAnd80mm() {
        val sale = SaleEntity(
            id = "sale_test",
            receiptNumber = "INV-1001",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("p1", "Mineral Water", "Bottle", 2.0, 1.5, 0.0))
            ),
            subtotal = 3.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 0.15,
            total = 3.15,
            paymentMethod = "CASH",
            cashPaid = 5.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Admin",
            status = "COMPLETED"
        )
        val bytes58 = EscPosPrinter.buildEscPosReceiptBytes(
            sale,
            StoreSettingsEntity(paperWidthMm = 58, storeName = "SwiftPOS Mart")
        )
        val text58 = String(bytes58, Charsets.UTF_8)
        assertTrue(text58.contains("SwiftPOS Mart"))
        assertTrue(text58.contains("INV-1001"))
        assertTrue(text58.contains("Bottle"))

        val bytes80 = EscPosPrinter.buildEscPosReceiptBytes(
            sale,
            StoreSettingsEntity(paperWidthMm = 80, storeName = "SwiftPOS Mart")
        )
        assertTrue(bytes80.size > bytes58.size)
    }
}
