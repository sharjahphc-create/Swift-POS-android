package com.example

import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.remote.OpenFoodFactsClient
import com.example.data.remote.OpenFoodFactsResult
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.QrImageCodec
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FasterProductSetupTest {

    @Test
    fun openFoodFacts_parsesValidProductNameBrandQuantityAndCategory() {
        val beverageJson = """
            {
              "status": 1,
              "product": {
                "product_name": "Original Cola",
                "brands": "Coca-Cola, The Coca-Cola Company",
                "quantity": "330 ml",
                "categories": "Beverages, Carbonated drinks, Sodas, Colas",
                "categories_tags": ["en:beverages", "en:sodas"]
              }
            }
        """.trimIndent()

        val result = OpenFoodFactsClient.parseProductJson("5449000000996", beverageJson)
        assertTrue(result is OpenFoodFactsResult.Found)
        val found = result as OpenFoodFactsResult.Found
        assertEquals("5449000000996", found.barcode)
        assertEquals("Coca-Cola Original Cola 330 ml", found.name)
        assertEquals("Beverages", found.category)
        assertEquals("Bottle", found.suggestedUnit)
        assertEquals("Coca-Cola", found.brand)

        // Brand already present in product name should not be duplicated
        val dairyJson = """
            {
              "status": 1,
              "product": {
                "product_name": "Bear Brand Sterilized Milk",
                "brands": "Bear Brand",
                "quantity": "1 L",
                "categories": "Dairies, Milks"
              }
            }
        """.trimIndent()
        val dairy = OpenFoodFactsClient.parseProductJson("4800361390814", dairyJson) as OpenFoodFactsResult.Found
        assertEquals("Bear Brand Sterilized Milk 1 L", dairy.name)
        assertEquals("Dairy", dairy.category)
        assertEquals("Liter", dairy.suggestedUnit)

        // Snacks and Grocery mapping + gram/kg unit inference
        val snackJson = """
            {
              "status": 1,
              "product": {
                "product_name_en": "Cheese Chips",
                "brands": "Oishi",
                "quantity": "60 g",
                "categories_tags": ["en:snacks", "en:salty-snacks"]
              }
            }
        """.trimIndent()
        val snack = OpenFoodFactsClient.parseProductJson("4800194114516", snackJson) as OpenFoodFactsResult.Found
        assertEquals("Oishi Cheese Chips 60 g", snack.name)
        assertEquals("Snacks", snack.category)
        assertEquals("Pack", snack.suggestedUnit)

        val riceJson = """
            {
              "status": 1,
              "product": {
                "product_name": "Jasmine White Rice",
                "quantity": "5 kg",
                "categories": "Plant-based foods, Cereals and grains, Rice"
              }
            }
        """.trimIndent()
        val rice = OpenFoodFactsClient.parseProductJson("8850000123456", riceJson) as OpenFoodFactsResult.Found
        assertEquals("Grocery", rice.category)
        assertEquals("Kg", rice.suggestedUnit)
    }

    @Test
    fun openFoodFacts_handlesNotFoundAndCorruptJsonGracefully() {
        val notFoundJson = """{"status": 0, "status_verbose": "product not found"}"""
        val nf = OpenFoodFactsClient.parseProductJson("0000000000000", notFoundJson)
        assertTrue(nf is OpenFoodFactsResult.NotFound)

        val emptyNameJson = """{"status": 1, "product": {"product_name": "", "brands": ""}}"""
        val emptyName = OpenFoodFactsClient.parseProductJson("1234567890", emptyNameJson)
        assertTrue(emptyName is OpenFoodFactsResult.NotFound)

        val corrupt = OpenFoodFactsClient.parseProductJson("1234567890", "{not-valid-json")
        assertTrue(corrupt is OpenFoodFactsResult.OfflineOrError)

        assertEquals("4800-1234", OpenFoodFactsClient.sanitizeBarcode("  4800-1234!@#  "))
    }

    @Test
    fun openFoodFacts_offlineLookupDegradesGracefully() = runBlocking {
        val shortResult = OpenFoodFactsClient.lookupBarcode("12")
        assertTrue(shortResult is OpenFoodFactsResult.NotFound)

        val offlineClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IOException("No internet connection") })
            .build()

        val result = OpenFoodFactsClient.lookupBarcode("4800361390814", httpClient = offlineClient)
        assertTrue(result is OpenFoodFactsResult.OfflineOrError)
        assertTrue((result as OpenFoodFactsResult.OfflineOrError).reason.isNotBlank())
    }

    @Test
    fun productPhotoCompression_downscalesTo256pxAndDecodesCleanly() {
        val largePhoto = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        largePhoto.eraseColor(Color.rgb(32, 128, 96))

        val compressed = QrImageCodec.compressBitmapToBase64(
            bitmap = largePhoto,
            maxDimPx = 256,
            jpegQuality = 75
        )
        assertTrue(compressed.isNotBlank())
        assertTrue("Compressed photo should be compact for Room/Drive sync", compressed.length < 40_000)

        val decoded = QrImageCodec.decodeBase64ToBitmap(compressed)
        assertNotNull(decoded)
        assertTrue(decoded!!.width <= 256)
        assertTrue(decoded.height <= 192)
        assertNull(QrImageCodec.decodeBase64ToBitmap("==="))
    }

    @Test
    fun allFiveLanguages_haveNonEmptyFasterProductSetupStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("lookupBarcodeOnline empty for ${lang.code}", s.lookupBarcodeOnline.isNotBlank())
            assertTrue("lookingUpBarcode empty for ${lang.code}", s.lookingUpBarcode.isNotBlank())
            assertTrue("barcodeFoundFilled empty for ${lang.code}", s.barcodeFoundFilled.isNotBlank())
            assertTrue("barcodeNotFoundManual empty for ${lang.code}", s.barcodeNotFoundManual.isNotBlank())
            assertTrue("barcodeLookupOffline empty for ${lang.code}", s.barcodeLookupOffline.isNotBlank())
            assertTrue("productPhoto empty for ${lang.code}", s.productPhoto.isNotBlank())
            assertTrue("pickPhotoGallery empty for ${lang.code}", s.pickPhotoGallery.isNotBlank())
            assertTrue("takePhotoCamera empty for ${lang.code}", s.takePhotoCamera.isNotBlank())
            assertTrue("removePhoto empty for ${lang.code}", s.removePhoto.isNotBlank())
            assertTrue("createProductWithBarcode empty for ${lang.code}", s.createProductWithBarcode.isNotBlank())
        }
    }
}
