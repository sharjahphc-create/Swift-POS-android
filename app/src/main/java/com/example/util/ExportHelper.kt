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
import com.example.data.local.AuditLogEntity
import com.example.data.local.ExpenseEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CreditCustomerSummary
import com.example.data.model.CustomerLedgerEntry
import com.example.data.model.LedgerEntryType
import com.example.data.model.ZReportSummary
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
            val firstCols = splitCsvLine(lines.first()).map { it.trim().lowercase(Locale.US) }
            val hasHeader = firstCols.any { it == "name" || it == "product name" || it == "product" }
            val headerMap = if (hasHeader) {
                firstCols.withIndex().associate { (idx, col) -> col to idx }
            } else {
                emptyMap()
            }

            fun colIndex(vararg names: String, defaultIdx: Int): Int {
                for (n in names) {
                    headerMap[n]?.let { return it }
                }
                return if (hasHeader) -1 else defaultIdx
            }

            val nameIdx = colIndex("name", "product name", "product", defaultIdx = 0)
            val skuIdx = colIndex("sku", defaultIdx = 1)
            val barcodeIdx = colIndex("barcode", "ean", "upc", defaultIdx = 2)
            val categoryIdx = colIndex("category", defaultIdx = 3)
            val priceIdx = colIndex("price", "selling price", "unit price", defaultIdx = 4)
            val costIdx = colIndex("cost", "cost price", "unit cost", "puhunan", defaultIdx = 5)
            val stockIdx = colIndex("stock", "qty", "quantity", defaultIdx = 6)
            val minStockIdx = colIndex("minstock", "min stock", "min_stock", "min alert", defaultIdx = 7)
            val unitIdx = colIndex("unit", defaultIdx = 8)
            val expiryIdx = colIndex("expiry", "expiry date", "expiration", defaultIdx = 9)

            val startIdx = if (hasHeader) 1 else 0
            for (i in startIdx until lines.size) {
                val cols = splitCsvLine(lines[i])
                fun cell(idx: Int): String = if (idx in cols.indices) cols[idx].trim() else ""
                val name = cell(nameIdx)
                if (name.isBlank()) continue
                val sku = cell(skuIdx)
                val barcode = cell(barcodeIdx)
                val category = cell(categoryIdx).ifBlank { "General" }
                val price = cell(priceIdx).toDoubleOrNull() ?: 0.0
                val cost = cell(costIdx).toDoubleOrNull() ?: 0.0
                val stock = cell(stockIdx).toDoubleOrNull() ?: 0.0
                val minStock = cell(minStockIdx).toDoubleOrNull() ?: 5.0
                val unit = cell(unitIdx).ifBlank { "PCs" }
                val expiryRaw = cell(expiryIdx)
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
        val headers = listOf("Receipt #", "Date", "Cashier", "Customer", "Payment", "Status", "Credit", "Subtotal", "VAT", "Total", "Cost", "Gross Profit", "Refunded")
        val rows = sales.map { s ->
            val profitBreakdown = com.example.data.model.PosCalculations.calculateSaleProfit(
                items = s.parsedItems,
                orderDiscountAmount = s.orderDiscountAmount,
                saleTotalCostFallback = s.totalCost
            )
            val paymentLabel = if (s.paymentMethod == "QR_EWALLET") {
                "QR E-Wallet (${s.qrWalletName ?: "QR"})"
            } else {
                s.paymentMethod
            }
            listOf(
                s.receiptNumber,
                dateTimeFmt.format(Date(s.timestampMs)),
                s.cashierName,
                s.customerName.orEmpty(),
                paymentLabel,
                s.status,
                s.creditStatus,
                String.format(Locale.US, "%.2f", s.subtotal),
                String.format(Locale.US, "%.2f", s.vatAmount),
                String.format(Locale.US, "%.2f", s.total),
                String.format(Locale.US, "%.2f", profitBreakdown.netCost),
                String.format(Locale.US, "%.2f", profitBreakdown.grossProfit),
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

    fun customerLedgerTableData(
        entries: List<CustomerLedgerEntry>,
        currencyCode: String
    ): Pair<List<String>, List<List<String>>> {
        val headers = listOf("Date", "Type", "Ref", "Details", "Charge", "Payment", "Balance")
        val rows = entries.map { e ->
            val typeLabel = when (e.type) {
                LedgerEntryType.CREDIT_SALE -> if (e.isOverdue) "CREDIT (OVERDUE)" else "CREDIT"
                LedgerEntryType.PAYMENT -> "PAYMENT"
                LedgerEntryType.REFUND -> "REFUND"
            }
            val dueSuffix = e.dueDateEpochMs?.let { " | Due ${dateFmt.format(Date(it))}" }.orEmpty()
            listOf(
                dateTimeFmt.format(Date(e.timestampMs)),
                typeLabel,
                e.reference,
                "${e.description}$dueSuffix",
                if (e.debitAmount > 0.005) SupportedLocales.formatMoney(e.debitAmount, currencyCode) else "-",
                if (e.creditAmount > 0.005) SupportedLocales.formatMoney(e.creditAmount, currencyCode) else "-",
                SupportedLocales.formatMoney(e.runningBalance, currencyCode)
            )
        }
        return headers to rows
    }

    fun zReportTableData(
        summary: ZReportSummary,
        currencyCode: String
    ): Pair<List<String>, List<List<String>>> {
        fun money(v: Double) = SupportedLocales.formatMoney(v, currencyCode)
        val headers = listOf("Metric", "Value")
        val rows = buildList {
            add(listOf("Shift ID", summary.shiftId))
            add(listOf("Status", summary.status.name))
            add(listOf("Opened By", summary.openedBy))
            add(listOf("Opened At", dateTimeFmt.format(Date(summary.openedAtMs))))
            summary.closedBy?.let { add(listOf("Closed By", it)) }
            summary.closedAtMs?.let { add(listOf("Closed At", dateTimeFmt.format(Date(it)))) }
            add(listOf("Sales Count", summary.salesCount.toString()))
            add(listOf("Voids Count", summary.voidsCount.toString()))
            add(listOf("Refunds Count", summary.refundsCount.toString()))
            add(listOf("Gross Sales", money(summary.grossSales)))
            add(listOf("Discounts", money(summary.discountsTotal)))
            add(listOf("Refunds", money(summary.refundsTotal)))
            add(listOf("VAT Collected", money(summary.vatTotal)))
            add(listOf("Net Sales", money(summary.netSales)))
            add(listOf("Cash Sales", money(summary.cashSalesCollected)))
            add(listOf("Card Sales", money(summary.cardSalesCollected)))
            add(listOf("QR E-Wallet Sales", money(summary.qrSalesCollected)))
            add(listOf("Credit Issued", money(summary.creditSalesIssued)))
            add(listOf("Utang Cash Collected", money(summary.utangCashCollected)))
            add(listOf("Utang Card Collected", money(summary.utangCardCollected)))
            add(listOf("Cash Refunds", money(summary.cashRefunds)))
            add(listOf("Opening Cash", money(summary.openingCash)))
            add(listOf("Cash In", money(summary.cashInTotal)))
            add(listOf("Cash Out", money(summary.cashOutTotal)))
            add(listOf("Expected Cash", money(summary.expectedCash)))
            summary.countedCash?.let { add(listOf("Counted Cash", money(it))) }
            summary.variance?.let { v ->
                val label = when {
                    v > 0.005 -> "OVER (+${money(v)})"
                    v < -0.005 -> "SHORT (${money(v)})"
                    else -> "EXACT (${money(0.0)})"
                }
                add(listOf("Cash Variance", label))
            }
            summary.cashMovements.forEachIndexed { idx, mov ->
                val sign = if (mov.type == com.example.data.model.CashMovementType.CASH_IN.name) "+" else "-"
                val timeStr = dateTimeFmt.format(Date(mov.timestampMs))
                add(
                    listOf(
                        "Movement #${idx + 1} (${mov.type})",
                        "$sign${money(mov.amount)} | ${mov.reason} | ${mov.staffName} | $timeStr"
                    )
                )
            }
            if (!summary.notes.isNullOrBlank()) {
                add(listOf("Notes", summary.notes))
            }
        }
        return headers to rows
    }

    fun auditLogTableData(
        logs: List<AuditLogEntity>,
        currencyCode: String
    ): Pair<List<String>, List<List<String>>> {
        val headers = listOf("Timestamp", "Action", "Staff", "Approver", "Summary", "Details", "Delta")
        val rows = logs.map { log ->
            val deltaStr = log.amountDelta?.let {
                val sign = if (it > 0) "+" else ""
                "$sign${String.format(Locale.US, "%.2f", it)}"
            } ?: "-"
            listOf(
                dateTimeFmt.format(Date(log.timestampMs)),
                log.actionType,
                log.cashierName,
                log.approverName ?: "-",
                log.summary,
                log.details,
                deltaStr
            )
        }
        return headers to rows
    }

    // --- TAX INVOICE RECEIPT BITMAP / PDF / ANDROID PRINT ---

    fun renderReceiptBitmap(sale: SaleEntity, settings: StoreSettingsEntity): Bitmap {
        val width = 720
        val items = sale.parsedItems
        val extraSplitHeight = (if (sale.paymentMethod == "SPLIT") 70 else 0) +
            (if (sale.creditDueDateEpochMs != null) 34 else 0) +
            (if (sale.creditPaidAmount > 0.005) 34 else 0) +
            (if (sale.loyaltyDiscountAmount > 0.005) 34 else 0) +
            (if (!sale.loyaltyPhone.isNullOrBlank()) 136 else 0)
        val height = (620 + extraSplitHeight + items.size * 72).coerceAtLeast(720)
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
        val paymentTitle = if (sale.paymentMethod == "QR_EWALLET") {
            "QR (${sale.qrWalletName ?: "E-Wallet"})"
        } else {
            sale.paymentMethod
        }
        canvas.drawText(paymentTitle, right, y, monoRight)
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
        if (sale.loyaltyDiscountAmount > 0.005) {
            canvas.drawText("Loyalty Reward", left, y, mono)
            canvas.drawText("-${SupportedLocales.formatMoney(sale.loyaltyDiscountAmount, currency)}", right, y, monoRight)
            y += 30f
        }
        canvas.drawText("VAT (${sale.vatRate}%)", left, y, mono)
        canvas.drawText(SupportedLocales.formatMoney(sale.vatAmount, currency), right, y, monoRight)
        y += 38f
        canvas.drawText("TOTAL", left, y, monoBold)
        canvas.drawText(SupportedLocales.formatMoney(sale.total, currency), right, y, monoBoldRight)
        y += 36f
        if (sale.paymentMethod == "SPLIT") {
            if (sale.cashPaid > 0.0) {
                canvas.drawText("Cash Paid", left, y, mono)
                canvas.drawText(SupportedLocales.formatMoney(sale.cashPaid, currency), right, y, monoRight)
                y += 30f
            }
            if (sale.cardPaid > 0.0) {
                canvas.drawText("Card Paid", left, y, mono)
                canvas.drawText(SupportedLocales.formatMoney(sale.cardPaid, currency), right, y, monoRight)
                y += 30f
            }
        }
        if (sale.qrPaid > 0.0) {
            canvas.drawText("QR (${sale.qrWalletName ?: "E-Wallet"})", left, y, mono)
            canvas.drawText(SupportedLocales.formatMoney(sale.qrPaid, currency), right, y, monoRight)
            y += 30f
        }
        if (sale.creditAmount > 0.0) {
            canvas.drawText("Credit (${sale.creditStatus})", left, y, mono)
            canvas.drawText(SupportedLocales.formatMoney(sale.creditAmount, currency), right, y, monoRight)
            y += 30f
            if (sale.creditPaidAmount > 0.005) {
                canvas.drawText("Balance Due", left, y, mono)
                canvas.drawText(SupportedLocales.formatMoney(sale.remainingCreditBalance, currency), right, y, monoRight)
                y += 30f
            }
            sale.creditDueDateEpochMs?.let { dueMs ->
                canvas.drawText("Due Date", left, y, mono)
                canvas.drawText(dateFmt.format(Date(dueMs)), right, y, monoRight)
                y += 30f
            }
        }
        if (!sale.loyaltyPhone.isNullOrBlank()) {
            val unitLabel = if (settings.loyaltyMode == "STAMPS") "stamps" else "pts"
            canvas.drawLine(left, y, right, y, dashPaint)
            y += 32f
            canvas.drawText("Loyalty (${sale.loyaltyPhone})", left, y, mono)
            val earnedStr = "+${SmsHelper.formatQuantity(sale.loyaltyEarned)} $unitLabel"
            canvas.drawText(earnedStr, right, y, monoRight)
            y += 30f
            if (sale.loyaltyRedeemed > 0.005) {
                canvas.drawText("Redeemed", left, y, mono)
                canvas.drawText("-${SmsHelper.formatQuantity(sale.loyaltyRedeemed)} $unitLabel", right, y, monoRight)
                y += 30f
            }
            sale.loyaltyBalanceAfter?.let { bal ->
                canvas.drawText("Loyalty Balance", left, y, monoBold)
                canvas.drawText("${SmsHelper.formatQuantity(bal)} $unitLabel", right, y, monoBoldRight)
                y += 32f
            }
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

    // --- Z-REPORT BITMAP / PDF / ANDROID PRINT ---

    fun renderZReportBitmap(summary: ZReportSummary, settings: StoreSettingsEntity): Bitmap {
        val width = 720
        val currency = settings.currencyCode
        fun money(v: Double) = SupportedLocales.formatMoney(v, currency)

        val rows = buildList {
            add("Shift ID" to summary.shiftId.takeLast(12))
            add("Status" to summary.status.name)
            add("Opened By" to summary.openedBy)
            add("Opened At" to dateTimeFmt.format(Date(summary.openedAtMs)))
            summary.closedBy?.let { add("Closed By" to it) }
            summary.closedAtMs?.let { add("Closed At" to dateTimeFmt.format(Date(it))) }
            add("---" to "---")
            add("Orders / Voids / Refunds" to "${summary.salesCount} / ${summary.voidsCount} / ${summary.refundsCount}")
            add("Gross Sales" to money(summary.grossSales))
            add("Total Discounts" to "-${money(summary.discountsTotal)}")
            add("Total Refunds" to "-${money(summary.refundsTotal)}")
            add("VAT Collected" to money(summary.vatTotal))
            add("NET SALES" to money(summary.netSales))
            add("---" to "---")
            add("Cash Sales" to money(summary.cashSalesCollected))
            add("Card Sales" to money(summary.cardSalesCollected))
            add("QR E-Wallet Sales" to money(summary.qrSalesCollected))
            add("Credit Issued" to money(summary.creditSalesIssued))
            add("Utang Cash Collected" to money(summary.utangCashCollected))
            add("Utang Card Collected" to money(summary.utangCardCollected))
            add("Cash Refunds" to "-${money(summary.cashRefunds)}")
            add("---" to "---")
            add("Opening Cash" to money(summary.openingCash))
            add("Cash In" to "+${money(summary.cashInTotal)}")
            add("Cash Out" to "-${money(summary.cashOutTotal)}")
            add("Expected Cash" to money(summary.expectedCash))
            summary.countedCash?.let { add("Counted Cash" to money(it)) }
            summary.variance?.let { v ->
                val tag = when {
                    v > 0.005 -> "OVER +"
                    v < -0.005 -> "SHORT "
                    else -> "EXACT "
                }
                add("VARIANCE" to "$tag${money(v)}")
            }
            if (summary.cashMovements.isNotEmpty()) {
                val timeOnlyFmt = SimpleDateFormat("HH:mm", Locale.US)
                add("---" to "---")
                add("CASH MOVEMENTS" to "${summary.cashMovements.size} item(s)")
                summary.cashMovements.forEach { mov ->
                    val isIn = mov.type == com.example.data.model.CashMovementType.CASH_IN.name
                    val sign = if (isIn) "+" else "-"
                    val tag = if (isIn) "IN" else "OUT"
                    val desc = "${timeOnlyFmt.format(Date(mov.timestampMs))} $tag ${mov.reason.take(18)} (${mov.staffName.take(8)})"
                    add(desc to "$sign${money(mov.amount)}")
                }
            }
        }

        val extraNotesHeight = if (!summary.notes.isNullOrBlank()) 64 else 0
        val height = (340 + extraNotesHeight + rows.size * 34).coerceAtLeast(780)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val centerBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 31, 58)
            textSize = 32f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val centerSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 21f
            textAlign = Paint.Align.CENTER
        }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
        val monoBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 31, 58)
            textSize = 24f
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
        var y = 62f

        canvas.drawText(settings.storeName, cx, y, centerBold)
        y += 32f
        canvas.drawText("Z-REPORT • SHIFT SUMMARY", cx, y, centerBold.apply { textSize = 24f })
        y += 28f
        if (settings.storeAddress.isNotBlank()) {
            canvas.drawText(settings.storeAddress, cx, y, centerSub)
            y += 26f
        }
        canvas.drawLine(left, y, right, y, dashPaint)
        y += 34f

        rows.forEach { (k, v) ->
            if (k == "---") {
                canvas.drawLine(left, y - 10f, right, y - 10f, dashPaint)
                y += 18f
            } else {
                val isBold = k == "NET SALES" || k == "Expected Cash" || k == "VARIANCE"
                canvas.drawText(k, left, y, if (isBold) monoBold else mono)
                canvas.drawText(v, right, y, if (isBold) monoBoldRight else monoRight)
                y += 34f
            }
        }

        if (!summary.notes.isNullOrBlank()) {
            canvas.drawLine(left, y - 8f, right, y - 8f, dashPaint)
            y += 26f
            canvas.drawText("Notes: ${summary.notes.take(46)}", left, y, mono)
            y += 30f
        }

        canvas.drawLine(left, y, right, y, dashPaint)
        y += 36f
        canvas.drawText("Generated ${dateTimeFmt.format(Date())} • SwiftPOS", cx, y, centerSub)
        return bitmap
    }

    fun writeZReportPdfFile(
        context: Context,
        summary: ZReportSummary,
        settings: StoreSettingsEntity
    ): File {
        val safeId = summary.shiftId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(receiptsDir(context), "zreport_$safeId.pdf")
        val bmp = renderZReportBitmap(summary, settings)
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

    fun printZReportWithSystemPrintManager(
        context: Context,
        summary: ZReportSummary,
        settings: StoreSettingsEntity
    ) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val pdfFile = writeZReportPdfFile(context, summary, settings)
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
                val info = PrintDocumentInfo.Builder("SwiftPOS_ZReport_${summary.shiftId}.pdf")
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
        printManager.print("SwiftPOS Z-Report ${summary.shiftId}", adapter, PrintAttributes.Builder().build())
    }

    fun expensesTableData(
        expenses: List<ExpenseEntity>,
        currencyCode: String
    ): Pair<List<String>, List<List<String>>> {
        val headers = listOf(
            "Date",
            "Category",
            "Amount ($currencyCode)",
            "Paid By",
            "Recurring",
            "Note"
        )
        val rows = expenses.map { exp ->
            val recurringLabel = when {
                exp.isRecurringMonthly -> "Monthly Template"
                exp.recurringParentId != null -> "Auto Monthly"
                else -> "One-time"
            }
            listOf(
                dateFmt.format(Date(exp.dateEpochMs)),
                exp.category,
                String.format(Locale.US, "%.2f", exp.amount),
                exp.paidBy,
                recurringLabel,
                exp.note
            )
        }
        return headers to rows
    }
}
