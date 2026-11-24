package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.core.content.FileProvider
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CreditCustomerSummary
import com.example.i18n.SupportedLocales
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ExportHelper {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val dateTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun exportsDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    private fun receiptsDir(context: Context): File =
        File(context.cacheDir, "receipts").apply { mkdirs() }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    // --- CSV HELPERS ---

    fun escapeCsv(value: String): String {
        val needsQuotes = value.contains(",") || value.contains("\"") || value.contains("\n")
        return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    fun writeCsvFile(context: Context, fileName: String, headers: List<String>, rows: List<List<String>>): File {
        val file = File(exportsDir(context), fileName)
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(headers.joinToString(",") { escapeCsv(it) })
            writer.newLine()
            rows.forEach { row ->
                writer.write(row.joinToString(",") { escapeCsv(it) })
                writer.newLine()
            }
        }
        return file
    }

    fun parseProductsCsv(inputStream: InputStream): List<ProductEntity> {
        val products = mutableListOf<ProductEntity>()
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            val lines = reader.readLines().filter { it.isNotBlank() }
            if (lines.isEmpty()) return emptyList()
            val startIdx = if (lines.first().lowercase(Locale.US).contains("name")) 1 else 0
            for (i in startIdx until lines.size) {
                val cols = splitCsvLine(lines[i])
                if (cols.isEmpty() || cols[0].isBlank()) continue
                val name = cols.getOrNull(0)?.trim().orEmpty()
                val sku = cols.getOrNull(1)?.trim().orEmpty()
                val barcode = cols.getOrNull(2)?.trim().orEmpty()
                val category = cols.getOrNull(3)?.trim().orEmpty().ifBlank { "General" }
                val price = cols.getOrNull(4)?.trim()?.toDoubleOrNull() ?: 0.0
                val cost = cols.getOrNull(5)?.trim()?.toDoubleOrNull() ?: 0.0
                val stock = cols.getOrNull(6)?.trim()?.toDoubleOrNull() ?: 0.0
                val minStock = cols.getOrNull(7)?.trim()?.toDoubleOrNull() ?: 5.0
                val unit = cols.getOrNull(8)?.trim().orEmpty().ifBlank { "PCs" }
                val expiryRaw = cols.getOrNull(9)?.trim().orEmpty()
                val expiryMs = if (expiryRaw.isNotBlank()) {
                    try {
                        dateFmt.parse(expiryRaw)?.time
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                products.add(
                    ProductEntity(
                        id = "prod_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                        name = name,
                        sku = sku,
                        barcode = barcode,
                        category = category,
                        price = price.coerceAtLeast(0.0),
                        cost = cost.coerceAtLeast(0.0),
                        stock = stock.coerceAtLeast(0.0),
                        minStock = minStock.coerceAtLeast(0.0),
                        unit = unit,
                        expiryDateEpochMs = expiryMs
                    )
                )
            }
        }
        return products
    }

    private fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString())
        return result
    }

    // --- REAL EXCEL (.xlsx) OPENXML GENERATOR ---

    fun writeXlsxFile(
        context: Context,
        fileName: String,
        sheetName: String,
        headers: List<String>,
        rows: List<List<String>>
    ): File {
        val file = File(exportsDir(context), fileName)
        val safeSheet = sheetName.replace(Regex("[\\\\/*?:\\[\\]]"), "").take(31).ifBlank { "Sheet1" }
        val allRows = listOf(headers) + rows

        ZipOutputStream(FileOutputStream(file)).use { zip ->
            fun addEntry(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            addEntry(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""
            )

            addEntry(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""
            )

            addEntry(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="${xmlEscape(safeSheet)}" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>"""
            )

            addEntry(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""
            )

            addEntry(
                "xl/styles.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><name val="Calibri"/></font>
  </fonts>
  <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
  </cellXfs>
</styleSheet>"""
            )

            val sheetXml = buildString {
                append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
                append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
                allRows.forEachIndexed { rowIdx, row ->
                    val rNum = rowIdx + 1
                    val styleAttr = if (rowIdx == 0) """ s="1"""" else ""
                    append("""<row r="$rNum">""")
                    row.forEachIndexed { colIdx, cellVal ->
                        val colRef = columnLetters(colIdx) + rNum
                        val numeric = if (rowIdx > 0) cellVal.toDoubleOrNull() else null
                        if (numeric != null && !cellVal.startsWith("+") && !cellVal.startsWith("0")) {
                            append("""<c r="$colRef"$styleAttr><v>$numeric</v></c>""")
                        } else {
                            append("""<c r="$colRef" t="inlineStr"$styleAttr><is><t>${xmlEscape(cellVal)}</t></is></c>""")
                        }
                    }
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            }
            addEntry("xl/worksheets/sheet1.xml", sheetXml)
        }
        return file
    }

    private fun columnLetters(index: Int): String {
        var i = index
        val sb = StringBuilder()
        while (i >= 0) {
            sb.insert(0, ('A' + (i % 26)))
            i = (i / 26) - 1
        }
        return sb.toString()
    }

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    // --- PDF TABLE REPORT GENERATOR ---

    fun writeTablePdfFile(
        context: Context,
        fileName: String,
        title: String,
        subtitle: String,
        headers: List<String>,
        rows: List<List<String>>
    ): File {
        val file = File(exportsDir(context), fileName)
        val pdf = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 32f
        val colCount = headers.size.coerceAtLeast(1)
        val colWidth = (pageWidth - margin * 2) / colCount

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 31, 58)
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 10f
        }
        val headerBgPaint = Paint().apply { color = Color.rgb(11, 31, 58) }
        val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val rowTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 9f
        }
        val stripePaint = Paint().apply { color = Color.rgb(244, 246, 250) }
        val linePaint = Paint().apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 0.7f
        }

        var pageNum = 1
        var rowIndex = 0
        do {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
            val page = pdf.startPage(pageInfo)
            val canvas = page.canvas
            var y = 46f

            canvas.drawText(title, margin, y, titlePaint)
            y += 16f
            canvas.drawText("$subtitle  •  Page $pageNum", margin, y, subPaint)
            y += 18f

            // Header bar
            canvas.drawRect(margin, y, pageWidth - margin, y + 22f, headerBgPaint)
            headers.forEachIndexed { idx, h ->
                canvas.drawText(h.take(18), margin + idx * colWidth + 4f, y + 14f, headerTextPaint)
            }
            y += 22f

            while (rowIndex < rows.size && y < pageHeight - 44f) {
                val row = rows[rowIndex]
                if (rowIndex % 2 == 1) {
                    canvas.drawRect(margin, y, pageWidth - margin, y + 20f, stripePaint)
                }
                row.forEachIndexed { idx, cell ->
                    if (idx < colCount) {
                        canvas.drawText(cell.take(20), margin + idx * colWidth + 4f, y + 13f, rowTextPaint)
                    }
                }
                canvas.drawLine(margin, y + 20f, pageWidth - margin, y + 20f, linePaint)
                y += 20f
                rowIndex++
            }
            pdf.finishPage(page)
            pageNum++
        } while (rowIndex < rows.size)

        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }

    // --- DOMAIN EXPORT BUILDERS ---

    fun inventoryTableData(products: List<ProductEntity>): Pair<List<String>, List<List<String>>> {
        val headers = listOf("Name", "SKU", "Barcode", "Category", "Price", "Cost", "Stock", "MinStock", "Unit", "Expiry")
        val rows = products.map { p ->
            listOf(
                p.name,
                p.sku,
                p.barcode,
                p.category,
                String.format(Locale.US, "%.2f", p.price),
                String.format(Locale.US, "%.2f", p.cost),
                SmsHelper.formatQuantity(p.stock),
                SmsHelper.formatQuantity(p.minStock),
                p.unit,
                p.expiryDateEpochMs?.let { dateFmt.format(Date(it)) } ?: ""
            )
        }
        return headers to rows
    }

    fun salesTableData(sales: List<SaleEntity>): Pair<List<String>, List<List<String>>> {
        val headers = listOf("Receipt #", "Date", "Cashier", "Customer", "Payment", "Status", "Credit", "Subtotal", "VAT", "Total", "Refunded")
        val rows = sales.map { s ->
            listOf(
                s.receiptNumber,
                dateTimeFmt.format(Date(s.timestampMs)),
                s.cashierName,
                s.customerName.orEmpty(),
                s.paymentMethod,
                s.status,
                s.creditStatus,
                String.format(Locale.US, "%.2f", s.subtotal),
                String.format(Locale.US, "%.2f", s.vatAmount),
                String.format(Locale.US, "%.2f", s.total),
                String.format(Locale.US, "%.2f", s.refundedAmount)
            )
        }
        return headers to rows
    }

    fun creditSummaryTableData(customers: List<CreditCustomerSummary>, currencyCode: String): Pair<List<String>, List<List<String>>> {
        val headers = listOf("Customer", "Mobile", "Orders", "Unpaid Orders", "Total Credit", "Unpaid Balance", "Paid Amount")
        val rows = customers.map { c ->
            listOf(
                c.customerName,
                c.customerPhone,
                c.ordersCount.toString(),
                c.unpaidOrdersCount.toString(),
                SupportedLocales.formatMoney(c.totalCreditAmount, currencyCode),
                SupportedLocales.formatMoney(c.unpaidAmount, currencyCode),
                SupportedLocales.formatMoney(c.paidAmount, currencyCode)
            )
        }
        return headers to rows
    }

    // --- TAX INVOICE RECEIPT BITMAP / PDF / ANDROID PRINT ---

    fun renderReceiptBitmap(sale: SaleEntity, settings: StoreSettingsEntity): Bitmap {
        val width = 720
        val items = sale.parsedItems
        val height = (620 + items.size * 72).coerceAtLeast(720)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val centerBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 31, 58)
            textSize = 34f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val centerSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
        val monoBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 31, 58)
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val monoRight = Paint(mono).apply { textAlign = Paint.Align.RIGHT }
        val monoBoldRight = Paint(monoBold).apply { textAlign = Paint.Align.RIGHT }
        val dashPaint = Paint().apply {
            color = Color.rgb(148, 163, 184)
            strokeWidth = 2f
        }

        val cx = width / 2f
        val left = 42f
        val right = width - 42f
        var y = 64f
        val currency = settings.currencyCode

        canvas.drawText(settings.storeName, cx, y, centerBold)
        y += 30f
        if (settings.storeAddress.isNotBlank()) {
            canvas.drawText(settings.storeAddress, cx, y, centerSub)
            y += 28f
        }
        if (settings.storePhone.isNotBlank()) {
            canvas.drawText("Tel: ${settings.storePhone}", cx, y, centerSub)
            y += 28f
        }
        if (settings.trnNumber.isNotBlank()) {
            canvas.drawText("TRN: ${settings.trnNumber}", cx, y, centerSub)
            y += 30f
        }
        canvas.drawText("TAX INVOICE", cx, y, centerBold.apply { textSize = 26f })
        y += 24f
        canvas.drawLine(left, y, right, y, dashPaint)
        y += 34f

        canvas.drawText("Receipt: ${sale.receiptNumber}", left, y, mono)
        canvas.drawText(dateTimeFmt.format(Date(sale.timestampMs)), right, y, monoRight)
        y += 30f
        canvas.drawText("Cashier: ${sale.cashierName}", left, y, mono)
        canvas.drawText(sale.paymentMethod, right, y, monoRight)
        y += 30f
        if (!sale.customerName.isNullOrBlank()) {
            canvas.drawText("Customer: ${sale.customerName}", left, y, mono)
            canvas.drawText(sale.customerPhone.orEmpty(), right, y, monoRight)
            y += 30f
        }

        canvas.drawLine(left, y, right, y, dashPaint)
        y += 34f

        items.forEach { item ->
            canvas.drawText(item.name.take(34), left, y, mono)
            y += 28f
            val qtyStr = "${SmsHelper.formatQuantity(item.quantity)} ${item.unit} x ${SupportedLocales.formatMoney(item.unitPrice, currency)}"
            canvas.drawText("  $qtyStr", left, y, centerSub.apply { textAlign = Paint.Align.LEFT })
            canvas.drawText(SupportedLocales.formatMoney(item.lineNet, currency), right, y, monoRight)
            y += 34f
        }

        canvas.drawLine(left, y, right, y, dashPaint)
        y += 34f
        canvas.drawText("Subtotal", left, y, mono)
        canvas.drawText(SupportedLocales.formatMoney(sale.subtotal, currency), right, y, monoRight)
        y += 30f
        val disc = sale.itemDiscountsTotal + sale.orderDiscountAmount
        if (disc > 0.0) {
            canvas.drawText("Discount", left, y, mono)
            canvas.drawText("-${SupportedLocales.formatMoney(disc, currency)}", right, y, monoRight)
            y += 30f
        }
        canvas.drawText("VAT (${sale.vatRate}%)", left, y, mono)
        canvas.drawText(SupportedLocales.formatMoney(sale.vatAmount, currency), right, y, monoRight)
        y += 38f
        canvas.drawText("TOTAL", left, y, monoBold)
        canvas.drawText(SupportedLocales.formatMoney(sale.total, currency), right, y, monoBoldRight)
        y += 36f
        if (sale.creditAmount > 0.0) {
            canvas.drawText("Credit (${sale.creditStatus})", left, y, mono)
            canvas.drawText(SupportedLocales.formatMoney(sale.creditAmount, currency), right, y, monoRight)
            y += 30f
        }
        canvas.drawLine(left, y, right, y, dashPaint)
        y += 40f
        centerSub.textAlign = Paint.Align.CENTER
        canvas.drawText("Thank you for shopping with us!", cx, y, centerSub)
        return bitmap
    }

    fun writeReceiptPngFile(context: Context, sale: SaleEntity, settings: StoreSettingsEntity): File {
        val file = File(receiptsDir(context), "receipt_${sale.receiptNumber}.png")
        val bmp = renderReceiptBitmap(sale, settings)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    fun writeReceiptPdfFile(context: Context, sale: SaleEntity, settings: StoreSettingsEntity): File {
        val file = File(receiptsDir(context), "invoice_${sale.receiptNumber}.pdf")
        val bmp = renderReceiptBitmap(sale, settings)
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create()
        val page = pdf.startPage(pageInfo)
        page.canvas.drawBitmap(bmp, 0f, 0f, null)
        pdf.finishPage(page)
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        bmp.recycle()
        return file
    }

    fun printReceiptWithSystemPrintManager(
        context: Context,
        sale: SaleEntity,
        settings: StoreSettingsEntity
    ) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val pdfFile = writeReceiptPdfFile(context, sale, settings)
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder("SwiftPOS_${sale.receiptNumber}.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                try {
                    pdfFile.inputStream().use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }
        printManager.print("SwiftPOS Receipt ${sale.receiptNumber}", adapter, PrintAttributes.Builder().build())
    }
}
