package com.example.data.remote

import android.content.Context
import com.example.data.local.AuditLogEntity
import com.example.data.local.BatchEntity
import com.example.data.local.CashMovementEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ExpenseEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.model.CreditStatus
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.ShiftStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import com.example.util.BatchManager
import com.example.util.PinSecurity
import com.example.util.StockLedger
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class DriveSnapshot(
    val schemaVersion: Int = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val settingsUpdatedAtMs: Long = 0L,
    val storeSettings: StoreSettingsEntity? = null,
    val staff: List<StaffEntity> = emptyList(),
    val products: List<ProductEntity> = emptyList(),
    val sales: List<SaleEntity> = emptyList(),
    val stockLogs: List<StockLogEntity> = emptyList(),
    val heldOrders: List<HeldOrderEntity> = emptyList(),
    val deletedProductIds: Map<String, Long> = emptyMap(),
    val deletedStaffIds: Map<String, Long> = emptyMap(),
    val deletedHeldOrderIds: Map<String, Long> = emptyMap(),
    val creditPayments: List<CreditPaymentEntity> = emptyList(),
    val creditCustomers: List<CreditCustomerEntity> = emptyList(),
    val shifts: List<ShiftEntity> = emptyList(),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val loyaltyMembers: List<LoyaltyMemberEntity> = emptyList(),
    val batches: List<BatchEntity> = emptyList(),
    val deletedBatchIds: Map<String, Long> = emptyMap(),
    val expenses: List<ExpenseEntity> = emptyList(),
    val deletedExpenseIds: Map<String, Long> = emptyMap(),
    val suppliers: List<SupplierEntity> = emptyList(),
    val purchases: List<PurchaseEntity> = emptyList(),
    val supplierPayments: List<SupplierPaymentEntity> = emptyList(),
    val cashMovements: List<CashMovementEntity> = emptyList()
)

data class DriveSyncOutcome(
    val mergedSnapshot: DriveSnapshot,
    val remoteModifiedTime: String?,
    val fileId: String,
    val needsFollowUpSync: Boolean = false
)

class DriveAuthRequiredException(message: String) : IOException(message)

/**
 * Free, zero-subscription cloud sync backed directly by the owner's own Google Drive
 * (`SwiftPOS Sync/swiftpos_store_data.json` using the least-privilege `drive.file` scope).
 */
class GoogleDriveSyncRepository(
    private val appContext: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    @Volatile
    private var cachedFolderId: String? = null

    @Volatile
    private var cachedFileId: String? = null

    fun clearCachedIds() {
        cachedFolderId = null
        cachedFileId = null
    }

    /**
     * Performs a conflict-safe Pull -> Merge -> Push cycle against Google Drive.
     * Triggered immediately whenever a product/staff is registered or a purchase/credit/refund completes.
     */
    suspend fun syncSnapshot(localSnapshot: DriveSnapshot): Result<DriveSyncOutcome> = withContext(Dispatchers.IO) {
        executeWithTokenRetry { token ->
            val folderId = findOrCreateSyncFolder(token)
            val existingFile = findSyncFile(token, folderId)

            val remoteSnapshot = if (existingFile != null) {
                downloadSnapshot(token, existingFile.first)
            } else {
                null
            }

            val merged = if (remoteSnapshot != null) {
                mergeSnapshots(local = localSnapshot, remote = remoteSnapshot)
            } else {
                localSnapshot.copy(updatedAtMs = System.currentTimeMillis())
            }

            val jsonPayload = serializeSnapshot(merged)
            val (fileId, modifiedTime) = if (existingFile != null) {
                updateSyncFile(token, existingFile.first, jsonPayload)
            } else {
                createSyncFile(token, folderId, jsonPayload)
            }
            cachedFileId = fileId
            DriveSyncOutcome(
                mergedSnapshot = merged,
                remoteModifiedTime = modifiedTime,
                fileId = fileId
            )
        }
    }

    /**
     * Lightweight metadata check for remote owner monitoring so we only download when another device pushed changes.
     */
    suspend fun checkRemoteModifiedTime(): Result<String?> = withContext(Dispatchers.IO) {
        executeWithTokenRetry { token ->
            val fileId = cachedFileId ?: run {
                val folderId = findExistingFolder(token) ?: return@executeWithTokenRetry null
                val file = findSyncFile(token, folderId) ?: return@executeWithTokenRetry null
                cachedFileId = file.first
                return@executeWithTokenRetry file.second
            }
            val safeId = validateDriveId(fileId)
            val url = "$DRIVE_FILES_URL/$safeId".toHttpUrl().newBuilder()
                .addQueryParameter("fields", "id,modifiedTime,trashed")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw UnauthorizedDriveException()
                if (resp.code == 404) {
                    cachedFileId = null
                    return@executeWithTokenRetry null
                }
                if (!resp.isSuccessful) {
                    throw IOException("Drive check failed (HTTP ${resp.code})")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                if (json.optBoolean("trashed", false)) {
                    cachedFileId = null
                    return@executeWithTokenRetry null
                }
                json.optString("modifiedTime").takeIf { it.isNotBlank() }
            }
        }
    }

    /**
     * Pulls the latest Google Drive snapshot and merges it into local data (used during remote owner monitoring).
     */
    suspend fun pullAndMerge(localSnapshot: DriveSnapshot): Result<DriveSyncOutcome?> = withContext(Dispatchers.IO) {
        executeWithTokenRetry { token ->
            val folderId = findExistingFolder(token) ?: return@executeWithTokenRetry null
            val existingFile = findSyncFile(token, folderId) ?: return@executeWithTokenRetry null
            val remote = downloadSnapshot(token, existingFile.first) ?: return@executeWithTokenRetry null
            val merged = mergeSnapshots(local = localSnapshot, remote = remote)
            cachedFileId = existingFile.first
            DriveSyncOutcome(
                mergedSnapshot = merged,
                remoteModifiedTime = existingFile.second,
                fileId = existingFile.first
            )
        }
    }

    private suspend fun <T> executeWithTokenRetry(block: (token: String) -> T): Result<T> {
        return try {
            val firstToken = GoogleDriveAuthManager.getFreshAccessToken(appContext, forceRefresh = false)
                ?: throw DriveAuthRequiredException("Reconnect Google Drive in Settings to resume syncing")
            try {
                Result.success(block(firstToken))
            } catch (_: UnauthorizedDriveException) {
                val refreshed = GoogleDriveAuthManager.getFreshAccessToken(appContext, forceRefresh = true)
                    ?: throw DriveAuthRequiredException("Google Drive session expired. Please reconnect in Settings.")
                Result.success(block(refreshed))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun findExistingFolder(token: String): String? {
        cachedFolderId?.let { return it }
        val query = "name = '$SYNC_FOLDER_NAME' and mimeType = '$FOLDER_MIME' and trashed = false"
        val url = DRIVE_FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "5")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (!resp.isSuccessful) throw IOException("Drive folder lookup failed (HTTP ${resp.code})")
            val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
            val id = files?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
            if (id != null) {
                cachedFolderId = validateDriveId(id)
            }
            return cachedFolderId
        }
    }

    private fun findOrCreateSyncFolder(token: String): String {
        findExistingFolder(token)?.let { return it }
        val metadata = JSONObject().apply {
            put("name", SYNC_FOLDER_NAME)
            put("mimeType", FOLDER_MIME)
        }
        val req = Request.Builder()
            .url("$DRIVE_FILES_URL?fields=id")
            .header("Authorization", "Bearer $token")
            .post(metadata.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (!resp.isSuccessful) throw IOException("Could not create '$SYNC_FOLDER_NAME' folder (HTTP ${resp.code})")
            val id = JSONObject(resp.body?.string().orEmpty()).optString("id")
            val validId = validateDriveId(id)
            cachedFolderId = validId
            return validId
        }
    }

    private fun findSyncFile(token: String, folderId: String): Pair<String, String?>? {
        val safeFolder = validateDriveId(folderId)
        val query = "name = '$SYNC_FILE_NAME' and '$safeFolder' in parents and trashed = false"
        val url = DRIVE_FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id,modifiedTime)")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("pageSize", "5")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (!resp.isSuccessful) throw IOException("Drive file lookup failed (HTTP ${resp.code})")
            val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
            val first = files?.optJSONObject(0) ?: return null
            val id = first.optString("id").takeIf { it.isNotBlank() } ?: return null
            val modTime = first.optString("modifiedTime").takeIf { it.isNotBlank() }
            return validateDriveId(id) to modTime
        }
    }

    private fun downloadSnapshot(token: String, fileId: String): DriveSnapshot? {
        val safeId = validateDriveId(fileId)
        val url = "$DRIVE_FILES_URL/$safeId".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "media")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (resp.code == 404) {
                cachedFileId = null
                return null
            }
            if (!resp.isSuccessful) throw IOException("Drive download failed (HTTP ${resp.code})")
            val raw = resp.body?.string().orEmpty()
            if (raw.isBlank()) return null
            return parseSnapshot(raw)
        }
    }

    private fun createSyncFile(token: String, folderId: String, jsonPayload: String): Pair<String, String?> {
        val safeFolder = validateDriveId(folderId)
        val boundary = "swiftpos_${UUID.randomUUID().toString().replace("-", "")}"
        val metadata = JSONObject().apply {
            put("name", SYNC_FILE_NAME)
            put("parents", JSONArray().put(safeFolder))
            put("mimeType", "application/json")
        }
        val bodyStr = buildString {
            append("--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata.toString())
            append("\r\n--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(jsonPayload)
            append("\r\n--$boundary--")
        }
        val url = DRIVE_UPLOAD_URL.toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id,modifiedTime")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(bodyStr.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (!resp.isSuccessful) throw IOException("Drive upload failed (HTTP ${resp.code})")
            val obj = JSONObject(resp.body?.string().orEmpty())
            val id = validateDriveId(obj.optString("id"))
            val modTime = obj.optString("modifiedTime").takeIf { it.isNotBlank() }
            return id to modTime
        }
    }

    private fun updateSyncFile(token: String, fileId: String, jsonPayload: String): Pair<String, String?> {
        val safeId = validateDriveId(fileId)
        val url = "$DRIVE_UPLOAD_URL/$safeId".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "media")
            .addQueryParameter("fields", "id,modifiedTime")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .patch(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedDriveException()
            if (!resp.isSuccessful) throw IOException("Drive update failed (HTTP ${resp.code})")
            val obj = JSONObject(resp.body?.string().orEmpty())
            val id = validateDriveId(obj.optString("id").ifBlank { safeId })
            val modTime = obj.optString("modifiedTime").takeIf { it.isNotBlank() }
            return id to modTime
        }
    }

    private fun validateDriveId(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty() && DRIVE_ID_REGEX.matches(trimmed)) {
            "Invalid Google Drive resource identifier"
        }
        return trimmed
    }

    private class UnauthorizedDriveException : IOException("Drive token unauthorized (401)")

    companion object {
        const val CURRENT_SCHEMA_VERSION = 15
        private const val OPENING_STOCK_SCHEMA_VERSION = 10
        const val SYNC_FOLDER_NAME = "SwiftPOS Sync"
        const val SYNC_FILE_NAME = "swiftpos_store_data.json"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{4,200}$")
        private const val TOMBSTONE_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

        /**
         * Conflict-safe bi-directional merge between local POS data and Google Drive snapshot.
         * Product metadata (name, price, cost, barcode, etc.) merges separately from stock;
         * batches merge by id and reconcile with the append-only StockLogEntity ledger.
         */
        fun mergeSnapshots(
            local: DriveSnapshot,
            remote: DriveSnapshot,
            nowMs: Long = System.currentTimeMillis()
        ): DriveSnapshot {
            val cutoff = nowMs - TOMBSTONE_RETENTION_MS

            // 1. Merge product metadata separately from stock (respecting tombstones)
            val mergedDeletedProducts = mergeTombstones(local.deletedProductIds, remote.deletedProductIds, cutoff)
            val localProductsById = local.products.associateBy { it.id }
            val remoteProductsById = remote.products.associateBy { it.id }
            val allProductIds = (remoteProductsById.keys + localProductsById.keys).toSet()
            val productMap = linkedMapOf<String, ProductEntity>()

            allProductIds.forEach { prodId ->
                val localProd = localProductsById[prodId]
                val remoteProd = remoteProductsById[prodId]
                val deletedAt = mergedDeletedProducts[prodId]

                val aliveLocal = localProd?.takeIf { deletedAt == null || deletedAt < it.updatedAtMs }
                val aliveRemote = remoteProd?.takeIf { deletedAt == null || deletedAt < it.updatedAtMs }

                val mergedProd = when {
                    aliveLocal != null && aliveRemote != null -> {
                        val metadataWinner = if (aliveLocal.updatedAtMs >= aliveRemote.updatedAtMs) {
                            aliveLocal
                        } else {
                            aliveRemote
                        }
                        val resolvedOpeningStock = when {
                            local.schemaVersion >= OPENING_STOCK_SCHEMA_VERSION &&
                                remote.schemaVersion < OPENING_STOCK_SCHEMA_VERSION -> aliveLocal.openingStock
                            remote.schemaVersion >= OPENING_STOCK_SCHEMA_VERSION &&
                                local.schemaVersion < OPENING_STOCK_SCHEMA_VERSION -> aliveRemote.openingStock
                            else -> aliveLocal.openingStock
                        }
                        metadataWinner.copy(openingStock = resolvedOpeningStock)
                    }
                    aliveLocal != null -> aliveLocal
                    aliveRemote != null -> aliveRemote
                    else -> null
                }
                if (mergedProd != null) {
                    productMap[prodId] = mergedProd
                }
            }

            // 2. Merge sales (preserve more advanced credit settlement & refund state)
            val saleMap = linkedMapOf<String, SaleEntity>()
            remote.sales.forEach { saleMap[it.id] = it }
            local.sales.forEach { localSale ->
                val remoteSale = saleMap[localSale.id]
                saleMap[localSale.id] = if (remoteSale == null) {
                    localSale
                } else {
                    pickMostAdvancedSale(localSale, remoteSale)
                }
            }

            // 3. Merge append-only stock ledger (no 500-log limit; collapse 90d+ logs into one archived balance per product)
            val compactedLedger = StockLedger.mergeAndCompactLogs(
                localLogs = local.stockLogs,
                remoteLogs = remote.stockLogs,
                productsById = productMap,
                nowMs = nowMs
            )
            val mergedLogs = compactedLedger.logs
            val logsByProduct = mergedLogs.groupBy { it.productId }

            // 3b. Merge batches by id (latest updatedAtMs wins, respecting deletedBatchIds & deletedProductIds)
            val mergedDeletedBatches = mergeTombstones(local.deletedBatchIds, remote.deletedBatchIds, cutoff)
            val batchMap = linkedMapOf<String, BatchEntity>()
            (remote.batches + local.batches).forEach { batch ->
                if (batch.productId !in productMap) return@forEach
                val deletedAt = mergedDeletedBatches[batch.id]
                if (deletedAt != null && deletedAt >= batch.updatedAtMs) return@forEach
                val existing = batchMap[batch.id]
                if (existing == null || batch.updatedAtMs >= existing.updatedAtMs) {
                    batchMap[batch.id] = batch
                }
            }

            // Reconcile batches & product stocks per product:
            // - If stock logs exist for a product, ledger stock (openingStock + sum(logs)) resolves
            //   concurrent offline mutations on the same batch and reconciles batch quantities to match.
            // - If no stock logs exist and batches exist, product.stock = sum(batches).
            val batchesByProduct = batchMap.values.groupBy { it.productId }
            val reconciledBatches = mutableListOf<BatchEntity>()
            val recomputedProducts = productMap.values
                .map { prod ->
                    val prodLogs = logsByProduct[prod.id].orEmpty()
                    val prodBatches = batchesByProduct[prod.id].orEmpty()
                    if (prodLogs.isNotEmpty()) {
                        val ledgerStock = StockLedger.computeStockForProduct(prod, mergedLogs)
                        if (prodBatches.isNotEmpty()) {
                            val adjustedBatches = BatchManager.reconcileBatchesToTargetStock(
                                productId = prod.id,
                                batches = prodBatches,
                                targetStock = ledgerStock,
                                defaultCost = prod.cost,
                                nowMs = nowMs
                            )
                            reconciledBatches += adjustedBatches
                            prod.copy(
                                stock = BatchManager.totalStock(adjustedBatches),
                                expiryDateEpochMs = BatchManager.earliestActiveExpiryMs(adjustedBatches)
                            )
                        } else {
                            prod.copy(stock = ledgerStock)
                        }
                    } else if (prodBatches.isNotEmpty()) {
                        reconciledBatches += prodBatches
                        val batchSum = BatchManager.totalStock(prodBatches)
                        prod.copy(
                            stock = batchSum,
                            expiryDateEpochMs = BatchManager.earliestActiveExpiryMs(prodBatches)
                        )
                    } else {
                        prod.copy(stock = StockLedger.computeStockForProduct(prod, mergedLogs))
                    }
                }
                .sortedBy { it.name.lowercase() }

            // 4. Merge staff (respect tombstones, preserve at least 1 Admin)
            val mergedDeletedStaff = mergeTombstones(local.deletedStaffIds, remote.deletedStaffIds, cutoff)
            val staffMap = linkedMapOf<String, StaffEntity>()
            (remote.staff + local.staff).forEach { member ->
                val deletedAt = mergedDeletedStaff[member.id]
                if (deletedAt != null && deletedAt >= member.createdAtMs) return@forEach
                val existing = staffMap[member.id]
                if (existing == null || member.createdAtMs >= existing.createdAtMs) {
                    staffMap[member.id] = member
                }
            }
            val candidateStaff = if (staffMap.values.any { it.role == "ADMIN" }) {
                staffMap.values.toList()
            } else {
                local.staff.ifEmpty { remote.staff }
            }
            // Enforce case-insensitive unique staff names across devices
            val seenNames = mutableSetOf<String>()
            val mergedStaff = candidateStaff
                .sortedByDescending { it.createdAtMs }
                .map { member ->
                    val base = member.name.trim().ifBlank { "Staff" }
                    var unique = base
                    var suffix = 2
                    while (!seenNames.add(unique.lowercase())) {
                        unique = "$base ($suffix)"
                        suffix++
                    }
                    if (unique == member.name) member else member.copy(name = unique)
                }

            // 5. Merge store settings (latest updatedAtMs wins, always preserve local Bluetooth printer binding)
            val localSettings = local.storeSettings
            val remoteSettings = remote.storeSettings
            val winningSettings = when {
                localSettings == null -> remoteSettings
                remoteSettings == null -> localSettings
                remote.settingsUpdatedAtMs > local.settingsUpdatedAtMs -> remoteSettings.copy(
                    bluetoothPrinterAddress = localSettings.bluetoothPrinterAddress,
                    bluetoothPrinterName = localSettings.bluetoothPrinterName
                )
                else -> localSettings
            }
            val winningSettingsTs = maxOf(local.settingsUpdatedAtMs, remote.settingsUpdatedAtMs)

            // 6. Merge held orders (respect tombstones)
            val mergedDeletedHeld = mergeTombstones(local.deletedHeldOrderIds, remote.deletedHeldOrderIds, cutoff)
            val heldMap = linkedMapOf<String, HeldOrderEntity>()
            (remote.heldOrders + local.heldOrders).forEach { order ->
                val deletedAt = mergedDeletedHeld[order.id]
                if (deletedAt != null && deletedAt >= order.createdAtMs) return@forEach
                val existing = heldMap[order.id]
                if (existing == null || order.createdAtMs >= existing.createdAtMs) {
                    heldMap[order.id] = order
                }
            }

            // 7. Merge credit payments (append-only union by id, newest first)
            val creditPaymentMap = linkedMapOf<String, CreditPaymentEntity>()
            (remote.creditPayments + local.creditPayments).forEach { pay ->
                creditPaymentMap[pay.id] = pay
            }
            val mergedCreditPayments = creditPaymentMap.values.sortedByDescending { it.timestampMs }

            // 8. Merge credit customer profiles (latest updatedAtMs wins)
            val creditCustomerMap = linkedMapOf<String, CreditCustomerEntity>()
            (remote.creditCustomers + local.creditCustomers).forEach { cust ->
                val existing = creditCustomerMap[cust.customerKey]
                if (existing == null || cust.updatedAtMs >= existing.updatedAtMs) {
                    creditCustomerMap[cust.customerKey] = cust
                }
            }

            // 9. Merge shifts (prefer CLOSED over OPEN, then latest closedAtMs/openedAtMs)
            val shiftMap = linkedMapOf<String, ShiftEntity>()
            (remote.shifts + local.shifts).forEach { sh ->
                val existing = shiftMap[sh.id]
                if (existing == null) {
                    shiftMap[sh.id] = sh
                } else {
                    val shClosed = sh.status == ShiftStatus.CLOSED.name
                    val exClosed = existing.status == ShiftStatus.CLOSED.name
                    val replace = when {
                        shClosed && !exClosed -> true
                        !shClosed && exClosed -> false
                        else -> (sh.closedAtMs ?: sh.openedAtMs) >= (existing.closedAtMs ?: existing.openedAtMs)
                    }
                    if (replace) shiftMap[sh.id] = sh
                }
            }
            val mergedShifts = shiftMap.values.sortedByDescending { it.openedAtMs }

            // 10. Merge audit logs (append-only union by id, newest first, max 500)
            val auditMap = linkedMapOf<String, AuditLogEntity>()
            (remote.auditLogs + local.auditLogs).forEach { log ->
                auditMap[log.id] = log
            }
            val mergedAuditLogs = auditMap.values
                .sortedByDescending { it.timestampMs }
                .take(500)

            // 11. Merge loyalty members by normalized phoneKey (latest updatedAtMs wins, then higher visitsCount)
            val loyaltyMap = linkedMapOf<String, LoyaltyMemberEntity>()
            (remote.loyaltyMembers + local.loyaltyMembers).forEach { member ->
                val existing = loyaltyMap[member.phoneKey]
                if (existing == null ||
                    member.updatedAtMs > existing.updatedAtMs ||
                    (member.updatedAtMs == existing.updatedAtMs && member.visitsCount >= existing.visitsCount)
                ) {
                    loyaltyMap[member.phoneKey] = member
                }
            }
            val mergedLoyalty = loyaltyMap.values.sortedByDescending { it.updatedAtMs }

            // 12. Merge expenses by id (latest updatedAtMs wins, respecting deletedExpenseIds tombstones)
            val mergedDeletedExpenses = mergeTombstones(local.deletedExpenseIds, remote.deletedExpenseIds, cutoff)
            val expenseMap = linkedMapOf<String, ExpenseEntity>()
            (remote.expenses + local.expenses).forEach { exp ->
                val deletedAt = mergedDeletedExpenses[exp.id]
                if (deletedAt != null && deletedAt >= exp.updatedAtMs) return@forEach
                val existing = expenseMap[exp.id]
                if (existing == null || exp.updatedAtMs >= existing.updatedAtMs) {
                    expenseMap[exp.id] = exp
                }
            }
            val mergedExpenses = expenseMap.values
                .sortedWith(compareByDescending<ExpenseEntity> { it.dateEpochMs }.thenByDescending { it.updatedAtMs })
            val finalDeletedExpenses = mergedDeletedExpenses.filterKeys { it !in expenseMap }

            // 13. Merge suppliers (append-only union by id; latest updatedAtMs wins on metadata edits)
            val supplierMap = linkedMapOf<String, SupplierEntity>()
            (remote.suppliers + local.suppliers).forEach { sup ->
                val existing = supplierMap[sup.id]
                if (existing == null || sup.updatedAtMs >= existing.updatedAtMs) {
                    supplierMap[sup.id] = sup
                }
            }
            val mergedSuppliers = supplierMap.values.sortedBy { it.name.lowercase() }

            // 14. Merge purchases (append-only union by id)
            val purchaseMap = linkedMapOf<String, PurchaseEntity>()
            (remote.purchases + local.purchases).forEach { pur ->
                if (pur.id !in purchaseMap) {
                    purchaseMap[pur.id] = pur
                }
            }
            val mergedPurchases = purchaseMap.values
                .sortedWith(compareByDescending<PurchaseEntity> { it.dateEpochMs }.thenByDescending { it.createdAtMs })

            // 15. Merge supplier payments (append-only union by id)
            val supplierPaymentMap = linkedMapOf<String, SupplierPaymentEntity>()
            (remote.supplierPayments + local.supplierPayments).forEach { sp ->
                if (sp.id !in supplierPaymentMap) {
                    supplierPaymentMap[sp.id] = sp
                }
            }
            val mergedSupplierPayments = supplierPaymentMap.values.sortedByDescending { it.timestampMs }

            // 16. Merge shift cash movements (append-only union by id)
            val cashMovementMap = linkedMapOf<String, CashMovementEntity>()
            (remote.cashMovements + local.cashMovements).forEach { cm ->
                if (cm.id !in cashMovementMap) {
                    cashMovementMap[cm.id] = cm
                }
            }
            val mergedCashMovements = cashMovementMap.values.sortedByDescending { it.timestampMs }

            return DriveSnapshot(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                updatedAtMs = nowMs,
                settingsUpdatedAtMs = winningSettingsTs,
                storeSettings = winningSettings,
                staff = mergedStaff,
                products = recomputedProducts,
                sales = saleMap.values.sortedByDescending { it.timestampMs },
                stockLogs = mergedLogs,
                heldOrders = heldMap.values.sortedByDescending { it.createdAtMs },
                deletedProductIds = mergedDeletedProducts,
                deletedStaffIds = mergedDeletedStaff,
                deletedHeldOrderIds = mergedDeletedHeld,
                creditPayments = mergedCreditPayments,
                creditCustomers = creditCustomerMap.values.sortedBy { it.name.lowercase() },
                shifts = mergedShifts,
                auditLogs = mergedAuditLogs,
                loyaltyMembers = mergedLoyalty,
                batches = BatchManager.sortFefo(reconciledBatches),
                deletedBatchIds = mergedDeletedBatches,
                expenses = mergedExpenses,
                deletedExpenseIds = finalDeletedExpenses,
                suppliers = mergedSuppliers,
                purchases = mergedPurchases,
                supplierPayments = mergedSupplierPayments,
                cashMovements = mergedCashMovements
            )
        }

        private fun mergeTombstones(
            local: Map<String, Long>,
            remote: Map<String, Long>,
            cutoffMs: Long
        ): Map<String, Long> {
            val out = linkedMapOf<String, Long>()
            (remote.entries + local.entries).forEach { (id, ts) ->
                if (ts >= cutoffMs) {
                    val prev = out[id]
                    if (prev == null || ts > prev) out[id] = ts
                }
            }
            return out
        }

        fun pickMostAdvancedSale(a: SaleEntity, b: SaleEntity): SaleEntity {
            fun statusRank(s: String): Int = when (s) {
                SaleStatus.REFUNDED.name -> 3
                SaleStatus.PARTIAL_REFUND.name -> 2
                else -> 1
            }

            fun creditRank(c: String): Int = when (c) {
                CreditStatus.PAID.name -> 2
                CreditStatus.UNPAID.name -> 1
                else -> 0
            }

            fun withPreservedDueDate(winner: SaleEntity, loser: SaleEntity): SaleEntity =
                if (winner.creditDueDateEpochMs == null && loser.creditDueDateEpochMs != null) {
                    winner.copy(creditDueDateEpochMs = loser.creditDueDateEpochMs)
                } else {
                    winner
                }

            val aRank = statusRank(a.status)
            val bRank = statusRank(b.status)
            if (aRank != bRank) return if (aRank > bRank) withPreservedDueDate(a, b) else withPreservedDueDate(b, a)
            if (a.refundedAmount != b.refundedAmount) {
                return if (a.refundedAmount > b.refundedAmount) withPreservedDueDate(a, b) else withPreservedDueDate(b, a)
            }

            val aCred = creditRank(a.creditStatus)
            val bCred = creditRank(b.creditStatus)
            if (aCred != bCred) return if (aCred > bCred) withPreservedDueDate(a, b) else withPreservedDueDate(b, a)

            if (a.creditPaidAmount != b.creditPaidAmount) {
                return if (a.creditPaidAmount > b.creditPaidAmount) withPreservedDueDate(a, b) else withPreservedDueDate(b, a)
            }

            val aPaid = a.cashPaid + a.cardPaid
            val bPaid = b.cashPaid + b.cardPaid
            if (aPaid != bPaid) return if (aPaid > bPaid) withPreservedDueDate(a, b) else withPreservedDueDate(b, a)
            return withPreservedDueDate(a, b)
        }

        fun serializeSnapshot(snapshot: DriveSnapshot): String {
            val root = JSONObject().apply {
                put("schemaVersion", snapshot.schemaVersion)
                put("updatedAtMs", snapshot.updatedAtMs)
                put("settingsUpdatedAtMs", snapshot.settingsUpdatedAtMs)
                snapshot.storeSettings?.let { st ->
                    put(
                        "storeSettings",
                        JSONObject().apply {
                            put("storeName", st.storeName.take(120))
                            put("storeAddress", st.storeAddress.take(250))
                            put("storePhone", st.storePhone.take(40))
                            put("trnNumber", st.trnNumber.take(60))
                            put("currencyCode", st.currencyCode.take(10))
                            put("vatPercent", st.vatPercent.coerceIn(0.0, 100.0))
                            put("languageCode", st.languageCode.take(10))
                            put("darkThemeMode", st.darkThemeMode)
                            put("paperWidthMm", if (st.paperWidthMm == 80) 80 else 58)
                            put("smsTemplate", st.smsTemplate.take(500))
                            put("expiryMarkdownEnabled", st.expiryMarkdownEnabled)
                            put("expiryMarkdownRulesJson", st.expiryMarkdownRulesJson.take(1000))
                            put("expiryAutoCartDiscount", st.expiryAutoCartDiscount)
                            put("qrWalletsJson", st.qrWalletsJson.take(800_000))
                            put("dailyDigestEnabled", st.dailyDigestEnabled)
                            put("dailyDigestHour", st.dailyDigestHour.coerceIn(0, 23))
                            put("dailyDigestMinute", st.dailyDigestMinute.coerceIn(0, 59))
                            put("loyaltyEnabled", st.loyaltyEnabled)
                            put("loyaltyMode", if (st.loyaltyMode == "STAMPS") "STAMPS" else "POINTS")
                            put("loyaltySpendPerUnit", st.loyaltySpendPerUnit.coerceAtLeast(0.01))
                            put("loyaltyRewardThreshold", st.loyaltyRewardThreshold.coerceAtLeast(1.0))
                            put("loyaltyRewardDiscount", st.loyaltyRewardDiscount.coerceAtLeast(0.0))
                            put("requireApprovalRefund", st.requireApprovalRefund)
                            put("requireApprovalVoid", st.requireApprovalVoid)
                            put("requireApprovalDiscount", st.requireApprovalDiscount)
                            put("approvalDiscountThresholdPercent", st.approvalDiscountThresholdPercent.coerceIn(0.0, 100.0))
                            put("requireApprovalPriceOverride", st.requireApprovalPriceOverride)
                            put("requireApprovalProductDelete", st.requireApprovalProductDelete)
                            put("requireApprovalCashOut", st.requireApprovalCashOut)
                            put("approvalCashOutLimit", st.approvalCashOutLimit.coerceAtLeast(0.0))
                            put("requireApprovalStockAdjust", st.requireApprovalStockAdjust)
                            put("allowSellOutOfStock", st.allowSellOutOfStock)
                        }
                    )
                }
                put(
                    "staff",
                    JSONArray().apply {
                        snapshot.staff.forEach { s ->
                            put(
                                JSONObject().apply {
                                    put("id", s.id)
                                    put("name", s.name.take(80))
                                    put("role", s.role)
                                    put("pinHash", PinSecurity.hashOrKeep(s.pinHash))
                                    put("mustChangePin", s.mustChangePin)
                                    put("createdAtMs", s.createdAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "products",
                    JSONArray().apply {
                        snapshot.products.forEach { p ->
                            put(
                                JSONObject().apply {
                                    put("id", p.id)
                                    put("name", p.name.take(160))
                                    put("sku", p.sku.take(64))
                                    put("barcode", p.barcode.take(80))
                                    put("category", p.category.take(60))
                                    put("price", p.price.coerceAtLeast(0.0))
                                    put("cost", p.cost.coerceAtLeast(0.0))
                                    put("stock", p.stock.coerceAtLeast(0.0))
                                    put("openingStock", p.openingStock)
                                    put("minStock", p.minStock.coerceAtLeast(0.0))
                                    put("unit", p.unit.take(30))
                                    p.expiryDateEpochMs?.let { put("expiryDateEpochMs", it) }
                                    put("isPerishable", p.isPerishable)
                                    put("updatedAtMs", p.updatedAtMs)
                                    p.photoBase64?.takeIf { it.isNotBlank() }?.let { put("photoBase64", it.take(120_000)) }
                                }
                            )
                        }
                    }
                )
                put(
                    "sales",
                    JSONArray().apply {
                        snapshot.sales.forEach { s ->
                            put(
                                JSONObject().apply {
                                    put("id", s.id)
                                    put("receiptNumber", s.receiptNumber.take(60))
                                    put("itemsJson", s.itemsJson)
                                    put("subtotal", s.subtotal.coerceAtLeast(0.0))
                                    put("itemDiscountsTotal", s.itemDiscountsTotal.coerceAtLeast(0.0))
                                    put("orderDiscountType", s.orderDiscountType)
                                    put("orderDiscountValue", s.orderDiscountValue.coerceAtLeast(0.0))
                                    put("orderDiscountAmount", s.orderDiscountAmount.coerceAtLeast(0.0))
                                    put("vatRate", s.vatRate.coerceIn(0.0, 100.0))
                                    put("vatAmount", s.vatAmount.coerceAtLeast(0.0))
                                    put("total", s.total.coerceAtLeast(0.0))
                                    put("paymentMethod", s.paymentMethod)
                                    put("cashPaid", s.cashPaid.coerceAtLeast(0.0))
                                    put("cardPaid", s.cardPaid.coerceAtLeast(0.0))
                                    put("creditAmount", s.creditAmount.coerceAtLeast(0.0))
                                    put("creditStatus", s.creditStatus)
                                    s.customerName?.let { put("customerName", it.take(120)) }
                                    s.customerPhone?.let { put("customerPhone", it.take(40)) }
                                    put("cashierName", s.cashierName.take(80))
                                    put("status", s.status)
                                    put("refundedAmount", s.refundedAmount.coerceAtLeast(0.0))
                                    put("timestampMs", s.timestampMs)
                                    s.notes?.let { put("notes", it.take(300)) }
                                    put("totalCost", s.totalCost.coerceAtLeast(0.0))
                                    s.creditDueDateEpochMs?.let { put("creditDueDateEpochMs", it) }
                                    put("creditPaidAmount", s.creditPaidAmount.coerceAtLeast(0.0))
                                    put("qrPaid", s.qrPaid.coerceAtLeast(0.0))
                                    s.qrWalletName?.let { put("qrWalletName", it.take(60)) }
                                    s.loyaltyPhone?.let { put("loyaltyPhone", it.take(40)) }
                                    put("loyaltyEarned", s.loyaltyEarned.coerceAtLeast(0.0))
                                    put("loyaltyRedeemed", s.loyaltyRedeemed.coerceAtLeast(0.0))
                                    put("loyaltyDiscountAmount", s.loyaltyDiscountAmount.coerceAtLeast(0.0))
                                    s.loyaltyBalanceAfter?.let { put("loyaltyBalanceAfter", it.coerceAtLeast(0.0)) }
                                }
                            )
                        }
                    }
                )
                put(
                    "stockLogs",
                    JSONArray().apply {
                        snapshot.stockLogs.forEach { l ->
                            put(
                                JSONObject().apply {
                                    put("id", l.id)
                                    put("productId", l.productId)
                                    put("productName", l.productName.take(160))
                                    put("delta", l.delta)
                                    put("newStock", l.newStock.coerceAtLeast(0.0))
                                    put("reason", l.reason.take(120))
                                    put("staffName", l.staffName.take(80))
                                    put("timestampMs", l.timestampMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "heldOrders",
                    JSONArray().apply {
                        snapshot.heldOrders.forEach { h ->
                            put(
                                JSONObject().apply {
                                    put("id", h.id)
                                    put("label", h.label.take(100))
                                    put("itemsJson", h.itemsJson)
                                    put("orderDiscountType", h.orderDiscountType)
                                    put("orderDiscountValue", h.orderDiscountValue.coerceAtLeast(0.0))
                                    put("createdAtMs", h.createdAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "deletedProductIds",
                    JSONObject().apply {
                        snapshot.deletedProductIds.forEach { (k, v) -> put(k, v) }
                    }
                )
                put(
                    "deletedStaffIds",
                    JSONObject().apply {
                        snapshot.deletedStaffIds.forEach { (k, v) -> put(k, v) }
                    }
                )
                put(
                    "deletedHeldOrderIds",
                    JSONObject().apply {
                        snapshot.deletedHeldOrderIds.forEach { (k, v) -> put(k, v) }
                    }
                )
                put(
                    "creditPayments",
                    JSONArray().apply {
                        snapshot.creditPayments.forEach { p ->
                            put(
                                JSONObject().apply {
                                    put("id", p.id)
                                    put("saleId", p.saleId)
                                    put("customerKey", p.customerKey.take(160))
                                    put("customerName", p.customerName.take(120))
                                    put("customerPhone", p.customerPhone.take(40))
                                    put("amount", p.amount.coerceAtLeast(0.0))
                                    put("paymentMethod", p.paymentMethod)
                                    put("cashierName", p.cashierName.take(80))
                                    p.notes?.let { put("notes", it.take(300)) }
                                    put("timestampMs", p.timestampMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "creditCustomers",
                    JSONArray().apply {
                        snapshot.creditCustomers.forEach { c ->
                            put(
                                JSONObject().apply {
                                    put("customerKey", c.customerKey.take(160))
                                    put("name", c.name.take(120))
                                    put("phone", c.phone.take(40))
                                    c.creditLimit?.let { put("creditLimit", it.coerceAtLeast(0.0)) }
                                    put("blockWhenExceeded", c.blockWhenExceeded)
                                    put("updatedAtMs", c.updatedAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "shifts",
                    JSONArray().apply {
                        snapshot.shifts.forEach { sh ->
                            put(
                                JSONObject().apply {
                                    put("id", sh.id)
                                    put("openedBy", sh.openedBy.take(80))
                                    sh.closedBy?.let { put("closedBy", it.take(80)) }
                                    put("openedAtMs", sh.openedAtMs)
                                    sh.closedAtMs?.let { put("closedAtMs", it) }
                                    put("openingCash", sh.openingCash.coerceAtLeast(0.0))
                                    sh.expectedCash?.let { put("expectedCash", it.coerceAtLeast(0.0)) }
                                    sh.countedCash?.let { put("countedCash", it.coerceAtLeast(0.0)) }
                                    sh.variance?.let { put("variance", it) }
                                    put("status", sh.status)
                                    sh.notes?.let { put("notes", it.take(300)) }
                                }
                            )
                        }
                    }
                )
                put(
                    "auditLogs",
                    JSONArray().apply {
                        snapshot.auditLogs.take(500).forEach { log ->
                            put(
                                JSONObject().apply {
                                    put("id", log.id)
                                    put("actionType", log.actionType)
                                    put("entityId", log.entityId.take(128))
                                    put("summary", log.summary.take(160))
                                    put("details", log.details.take(300))
                                    log.amountDelta?.let { put("amountDelta", it) }
                                    put("cashierName", log.cashierName.take(80))
                                    put("timestampMs", log.timestampMs)
                                    log.approverName?.takeIf { it.isNotBlank() }?.let { put("approverName", it.take(80)) }
                                }
                            )
                        }
                    }
                )
                put(
                    "loyaltyMembers",
                    JSONArray().apply {
                        snapshot.loyaltyMembers.forEach { m ->
                            put(
                                JSONObject().apply {
                                    put("phoneKey", m.phoneKey.take(32))
                                    put("displayPhone", m.displayPhone.take(40))
                                    put("customerName", m.customerName.take(80))
                                    put("pointsBalance", m.pointsBalance.coerceAtLeast(0.0))
                                    put("lifetimeEarned", m.lifetimeEarned.coerceAtLeast(0.0))
                                    put("lifetimeRedeemed", m.lifetimeRedeemed.coerceAtLeast(0.0))
                                    put("visitsCount", m.visitsCount.coerceAtLeast(0))
                                    put("updatedAtMs", m.updatedAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "batches",
                    JSONArray().apply {
                        snapshot.batches.forEach { b ->
                            put(
                                JSONObject().apply {
                                    put("id", b.id)
                                    put("productId", b.productId)
                                    put("quantity", b.quantity.coerceAtLeast(0.0))
                                    b.expiryDateEpochMs?.let { put("expiryDateEpochMs", it) }
                                    put("costPerUnit", b.costPerUnit.coerceAtLeast(0.0))
                                    put("receivedAtMs", b.receivedAtMs)
                                    put("updatedAtMs", b.updatedAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "deletedBatchIds",
                    JSONObject().apply {
                        snapshot.deletedBatchIds.forEach { (k, v) -> put(k, v) }
                    }
                )
                put(
                    "expenses",
                    JSONArray().apply {
                        snapshot.expenses.forEach { e ->
                            put(
                                JSONObject().apply {
                                    put("id", e.id)
                                    put("category", e.category.take(60))
                                    put("amount", e.amount.coerceAtLeast(0.0))
                                    put("note", e.note.take(300))
                                    put("dateEpochMs", e.dateEpochMs)
                                    put("paidBy", e.paidBy.take(80))
                                    put("updatedAtMs", e.updatedAtMs)
                                    put("isRecurringMonthly", e.isRecurringMonthly)
                                    e.recurringParentId?.takeIf { it.isNotBlank() }?.let { put("recurringParentId", it.take(128)) }
                                    e.recurringMonthKey?.takeIf { it.isNotBlank() }?.let { put("recurringMonthKey", it.take(16)) }
                                }
                            )
                        }
                    }
                )
                put(
                    "deletedExpenseIds",
                    JSONObject().apply {
                        snapshot.deletedExpenseIds.forEach { (k, v) -> put(k, v) }
                    }
                )
                put(
                    "suppliers",
                    JSONArray().apply {
                        snapshot.suppliers.forEach { s ->
                            put(
                                JSONObject().apply {
                                    put("id", s.id)
                                    put("name", s.name.take(120))
                                    put("phone", s.phone.take(40))
                                    put("email", s.email.take(120))
                                    put("address", s.address.take(250))
                                    put("notes", s.notes.take(300))
                                    put("createdAtMs", s.createdAtMs)
                                    put("updatedAtMs", s.updatedAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "purchases",
                    JSONArray().apply {
                        snapshot.purchases.forEach { p ->
                            put(
                                JSONObject().apply {
                                    put("id", p.id)
                                    put("supplierId", p.supplierId)
                                    put("supplierName", p.supplierName.take(120))
                                    put("invoiceNumber", p.invoiceNumber.take(80))
                                    put("itemsJson", p.itemsJson)
                                    put("totalAmount", p.totalAmount.coerceAtLeast(0.0))
                                    put("paidAmount", p.paidAmount.coerceAtLeast(0.0))
                                    put("dateEpochMs", p.dateEpochMs)
                                    put("receivedBy", p.receivedBy.take(80))
                                    put("notes", p.notes.take(300))
                                    put("createdAtMs", p.createdAtMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "supplierPayments",
                    JSONArray().apply {
                        snapshot.supplierPayments.forEach { sp ->
                            put(
                                JSONObject().apply {
                                    put("id", sp.id)
                                    put("supplierId", sp.supplierId)
                                    put("supplierName", sp.supplierName.take(120))
                                    sp.purchaseId?.takeIf { it.isNotBlank() }?.let { put("purchaseId", it.take(128)) }
                                    put("amount", sp.amount.coerceAtLeast(0.0))
                                    put("paymentMethod", sp.paymentMethod.take(40))
                                    put("paidBy", sp.paidBy.take(80))
                                    put("notes", sp.notes.take(300))
                                    put("timestampMs", sp.timestampMs)
                                }
                            )
                        }
                    }
                )
                put(
                    "cashMovements",
                    JSONArray().apply {
                        snapshot.cashMovements.forEach { cm ->
                            put(
                                JSONObject().apply {
                                    put("id", cm.id)
                                    put("shiftId", cm.shiftId)
                                    put("type", if (cm.type == "CASH_OUT") "CASH_OUT" else "CASH_IN")
                                    put("amount", cm.amount.coerceAtLeast(0.0))
                                    put("reason", cm.reason.take(300))
                                    put("staffName", cm.staffName.take(80))
                                    put("timestampMs", cm.timestampMs)
                                    cm.approverName?.takeIf { it.isNotBlank() }?.let { put("approverName", it.take(80)) }
                                }
                            )
                        }
                    }
                )
            }
            return root.toString()
        }

        fun parseSnapshot(rawJson: String): DriveSnapshot? {
            return try {
                val root = JSONObject(rawJson)
                val settingsObj = root.optJSONObject("storeSettings")
                val settings = settingsObj?.let { s ->
                    StoreSettingsEntity(
                        id = "default",
                        storeName = s.optString("storeName", "SwiftPOS Store").ifBlank { "SwiftPOS Store" }.take(120),
                        storeAddress = s.optString("storeAddress", "").take(250),
                        storePhone = s.optString("storePhone", "").take(40),
                        trnNumber = s.optString("trnNumber", "").take(60),
                        currencyCode = s.optString("currencyCode", "AED").ifBlank { "AED" }.take(10),
                        vatPercent = s.optDouble("vatPercent", 5.0).coerceIn(0.0, 100.0),
                        languageCode = s.optString("languageCode", "en").ifBlank { "en" }.take(10),
                        darkThemeMode = s.optString("darkThemeMode", "SYSTEM")
                            .takeIf { it in listOf("SYSTEM", "LIGHT", "DARK") } ?: "SYSTEM",
                        paperWidthMm = if (s.optInt("paperWidthMm", 58) == 80) 80 else 58,
                        smsTemplate = s.optString("smsTemplate", StoreSettingsEntity().smsTemplate)
                            .ifBlank { StoreSettingsEntity().smsTemplate }.take(500),
                        expiryMarkdownEnabled = s.optBoolean("expiryMarkdownEnabled", true),
                        expiryMarkdownRulesJson = com.example.data.model.ExpiryMarkdownRule.toJsonString(
                            com.example.data.model.ExpiryMarkdownRule.parseRulesJson(
                                s.optString("expiryMarkdownRulesJson", com.example.data.model.ExpiryMarkdownRule.DEFAULT_RULES_JSON)
                            )
                        ),
                        expiryAutoCartDiscount = s.optBoolean("expiryAutoCartDiscount", true),
                        qrWalletsJson = com.example.data.model.QrWalletConfig.toJsonString(
                            com.example.data.model.QrWalletConfig.parseListJson(
                                s.optString("qrWalletsJson", "[]")
                            )
                        ),
                        dailyDigestEnabled = s.optBoolean("dailyDigestEnabled", false),
                        dailyDigestHour = s.optInt("dailyDigestHour", 20).coerceIn(0, 23),
                        dailyDigestMinute = s.optInt("dailyDigestMinute", 0).coerceIn(0, 59),
                        loyaltyEnabled = s.optBoolean("loyaltyEnabled", false),
                        loyaltyMode = if (s.optString("loyaltyMode", "POINTS") == "STAMPS") "STAMPS" else "POINTS",
                        loyaltySpendPerUnit = s.optDouble("loyaltySpendPerUnit", 10.0)
                            .takeIf { !it.isNaN() && it > 0.0 } ?: 10.0,
                        loyaltyRewardThreshold = s.optDouble("loyaltyRewardThreshold", 10.0)
                            .takeIf { !it.isNaN() && it >= 1.0 } ?: 10.0,
                        loyaltyRewardDiscount = s.optDouble("loyaltyRewardDiscount", 5.0)
                            .takeIf { !it.isNaN() && it >= 0.0 } ?: 5.0,
                        requireApprovalRefund = s.optBoolean("requireApprovalRefund", false),
                        requireApprovalVoid = s.optBoolean("requireApprovalVoid", false),
                        requireApprovalDiscount = s.optBoolean("requireApprovalDiscount", false),
                        approvalDiscountThresholdPercent = s.optDouble("approvalDiscountThresholdPercent", 10.0)
                            .takeIf { !it.isNaN() }?.coerceIn(0.0, 100.0) ?: 10.0,
                        requireApprovalPriceOverride = s.optBoolean("requireApprovalPriceOverride", false),
                        requireApprovalProductDelete = s.optBoolean("requireApprovalProductDelete", false),
                        requireApprovalCashOut = s.optBoolean("requireApprovalCashOut", true),
                        approvalCashOutLimit = s.optDouble("approvalCashOutLimit", 100.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 100.0,
                        requireApprovalStockAdjust = s.optBoolean("requireApprovalStockAdjust", false),
                        allowSellOutOfStock = s.optBoolean("allowSellOutOfStock", false)
                    )
                }

                val staffList = buildList {
                    val seenNames = mutableSetOf<String>()
                    val arr = root.optJSONArray("staff") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val rawName = o.optString("name").trim()
                        if (id.isBlank() || rawName.isBlank()) continue

                        val rawPinHash = o.optString("pinHash").trim()
                        val legacyPlainPin = o.optString("pin").trim()
                        val resolvedHash: String
                        val mustChange: Boolean
                        when {
                            PinSecurity.isHashedPin(rawPinHash) -> {
                                resolvedHash = rawPinHash
                                mustChange = o.optBoolean("mustChangePin", false)
                            }
                            PinSecurity.isHashedPin(legacyPlainPin) -> {
                                resolvedHash = legacyPlainPin
                                mustChange = o.optBoolean("mustChangePin", false)
                            }
                            PinSecurity.isValidPinFormat(legacyPlainPin) -> {
                                resolvedHash = PinSecurity.hashPin(legacyPlainPin)
                                mustChange = o.optBoolean("mustChangePin", false) || PinSecurity.isDefaultPin(legacyPlainPin)
                            }
                            else -> continue
                        }

                        var uniqueName = rawName.take(80)
                        var suffix = 2
                        while (!seenNames.add(uniqueName.lowercase())) {
                            uniqueName = "${rawName.take(72)} ($suffix)"
                            suffix++
                        }

                        add(
                            StaffEntity(
                                id = id.take(80),
                                name = uniqueName,
                                role = if (o.optString("role") == "ADMIN") "ADMIN" else "CASHIER",
                                pinHash = resolvedHash,
                                createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L),
                                mustChangePin = mustChange
                            )
                        )
                    }
                }

                val stockLogsList = buildList {
                    val arr = root.optJSONArray("stockLogs") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        add(
                            StockLogEntity(
                                id = id.take(128),
                                productId = o.optString("productId", "").take(128),
                                productName = o.optString("productName", "Product").take(160),
                                delta = o.optDouble("delta", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0,
                                newStock = o.optDouble("newStock", 0.0).coerceAtLeast(0.0),
                                reason = o.optString("reason", "Adjustment").take(120),
                                staffName = o.optString("staffName", "Staff").take(80),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }
                val stockDeltaSumByProduct = stockLogsList
                    .groupBy { it.productId }
                    .mapValues { (_, logs) -> logs.sumOf { it.delta } }

                val productsWithExplicitPerishable = mutableSetOf<String>()
                val rawProductList = buildList {
                    val arr = root.optJSONArray("products") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val name = o.optString("name").trim()
                        if (id.isBlank() || name.isBlank()) continue
                        val parsedStock = o.optDouble("stock", 0.0).coerceAtLeast(0.0)
                        val parsedOpeningStock = if (o.has("openingStock") && !o.isNull("openingStock")) {
                            o.optDouble("openingStock", parsedStock)
                                .takeIf { !it.isNaN() && !it.isInfinite() } ?: parsedStock
                        } else {
                            // Compatible with v9 and older snapshots that lack openingStock
                            StockLedger.roundStock(parsedStock - (stockDeltaSumByProduct[id] ?: 0.0))
                        }
                        val parsedExpiry = if (o.has("expiryDateEpochMs") && !o.isNull("expiryDateEpochMs")) {
                            o.optLong("expiryDateEpochMs")
                        } else null
                        val hasExplicitPerishable = o.has("isPerishable") && !o.isNull("isPerishable")
                        if (hasExplicitPerishable) {
                            productsWithExplicitPerishable.add(id.take(128))
                        }
                        val parsedPerishable = if (hasExplicitPerishable) {
                            o.optBoolean("isPerishable", false)
                        } else {
                            parsedExpiry != null
                        }
                        add(
                            ProductEntity(
                                id = id.take(128),
                                name = name.take(160),
                                sku = o.optString("sku", "").take(64),
                                barcode = o.optString("barcode", "").take(80),
                                category = o.optString("category", "General").ifBlank { "General" }.take(60),
                                price = o.optDouble("price", 0.0).coerceAtLeast(0.0),
                                cost = o.optDouble("cost", 0.0).coerceAtLeast(0.0),
                                stock = parsedStock,
                                minStock = o.optDouble("minStock", 5.0).coerceAtLeast(0.0),
                                unit = o.optString("unit", "PCs").ifBlank { "PCs" }.take(30),
                                expiryDateEpochMs = parsedExpiry,
                                isPerishable = parsedPerishable,
                                updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
                                photoBase64 = o.optString("photoBase64", "").takeIf { it.isNotBlank() }?.take(120_000),
                                openingStock = parsedOpeningStock
                            )
                        )
                    }
                }

                val salesList = buildList {
                    val arr = root.optJSONArray("sales") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        val itemsJson = o.optString("itemsJson", "[]")
                        // Validate line items JSON safely (preserves unitCost snapshots and handles v1 items without unitCost)
                        val parsedLineItems = SaleLineItem.listFromJsonString(itemsJson)
                        val validatedItems = SaleLineItem.listToJsonString(parsedLineItems)
                        val fallbackCost = parsedLineItems.sumOf { (it.unitCost ?: 0.0).coerceAtLeast(0.0) * it.quantity }
                        val parsedTotalCost = if (o.has("totalCost") && !o.isNull("totalCost")) {
                            o.optDouble("totalCost", fallbackCost).takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: fallbackCost
                        } else {
                            fallbackCost
                        }
                        add(
                            SaleEntity(
                                id = id.take(128),
                                receiptNumber = o.optString("receiptNumber", id).take(60),
                                itemsJson = validatedItems,
                                subtotal = o.optDouble("subtotal", 0.0).coerceAtLeast(0.0),
                                itemDiscountsTotal = o.optDouble("itemDiscountsTotal", 0.0).coerceAtLeast(0.0),
                                orderDiscountType = o.optString("orderDiscountType", "NONE"),
                                orderDiscountValue = o.optDouble("orderDiscountValue", 0.0).coerceAtLeast(0.0),
                                orderDiscountAmount = o.optDouble("orderDiscountAmount", 0.0).coerceAtLeast(0.0),
                                vatRate = o.optDouble("vatRate", 0.0).coerceIn(0.0, 100.0),
                                vatAmount = o.optDouble("vatAmount", 0.0).coerceAtLeast(0.0),
                                total = o.optDouble("total", 0.0).coerceAtLeast(0.0),
                                paymentMethod = o.optString("paymentMethod", "CASH"),
                                cashPaid = o.optDouble("cashPaid", 0.0).coerceAtLeast(0.0),
                                cardPaid = o.optDouble("cardPaid", 0.0).coerceAtLeast(0.0),
                                creditAmount = o.optDouble("creditAmount", 0.0).coerceAtLeast(0.0),
                                creditStatus = o.optString("creditStatus", "NONE"),
                                customerName = o.optString("customerName", "").takeIf { it.isNotBlank() }?.take(120),
                                customerPhone = o.optString("customerPhone", "").takeIf { it.isNotBlank() }?.take(40),
                                cashierName = o.optString("cashierName", "Staff").ifBlank { "Staff" }.take(80),
                                status = o.optString("status", "COMPLETED"),
                                refundedAmount = o.optDouble("refundedAmount", 0.0).coerceAtLeast(0.0),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L),
                                notes = o.optString("notes", "").takeIf { it.isNotBlank() }?.take(300),
                                totalCost = parsedTotalCost,
                                creditDueDateEpochMs = if (o.has("creditDueDateEpochMs") && !o.isNull("creditDueDateEpochMs")) {
                                    o.optLong("creditDueDateEpochMs")
                                } else null,
                                creditPaidAmount = o.optDouble("creditPaidAmount", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                qrPaid = o.optDouble("qrPaid", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                qrWalletName = o.optString("qrWalletName", "").takeIf { it.isNotBlank() }?.take(60),
                                loyaltyPhone = o.optString("loyaltyPhone", "").takeIf { it.isNotBlank() }?.take(40),
                                loyaltyEarned = o.optDouble("loyaltyEarned", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                loyaltyRedeemed = o.optDouble("loyaltyRedeemed", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                loyaltyDiscountAmount = o.optDouble("loyaltyDiscountAmount", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                loyaltyBalanceAfter = if (o.has("loyaltyBalanceAfter") && !o.isNull("loyaltyBalanceAfter")) {
                                    o.optDouble("loyaltyBalanceAfter", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0)
                                } else null
                            )
                        )
                    }
                }

                val heldOrdersList = buildList {
                    val arr = root.optJSONArray("heldOrders") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        add(
                            HeldOrderEntity(
                                id = id.take(80),
                                label = o.optString("label", "Held Order").take(100),
                                itemsJson = o.optString("itemsJson", "[]"),
                                orderDiscountType = o.optString("orderDiscountType", "NONE"),
                                orderDiscountValue = o.optDouble("orderDiscountValue", 0.0).coerceAtLeast(0.0),
                                createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                fun parseTombstones(obj: JSONObject?): Map<String, Long> {
                    if (obj == null) return emptyMap()
                    val map = linkedMapOf<String, Long>()
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = obj.optLong(k, 0L)
                    }
                    return map
                }

                val creditPaymentsList = buildList {
                    val arr = root.optJSONArray("creditPayments") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val saleId = o.optString("saleId").trim()
                        if (id.isBlank() || saleId.isBlank()) continue
                        add(
                            CreditPaymentEntity(
                                id = id.take(128),
                                saleId = saleId.take(128),
                                customerKey = o.optString("customerKey", "").take(160),
                                customerName = o.optString("customerName", "").take(120),
                                customerPhone = o.optString("customerPhone", "").take(40),
                                amount = o.optDouble("amount", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                paymentMethod = if (o.optString("paymentMethod") == "CARD") "CARD" else "CASH",
                                cashierName = o.optString("cashierName", "Staff").ifBlank { "Staff" }.take(80),
                                notes = o.optString("notes", "").takeIf { it.isNotBlank() }?.take(300),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val creditCustomersList = buildList {
                    val arr = root.optJSONArray("creditCustomers") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val key = o.optString("customerKey").trim()
                        if (key.isBlank()) continue
                        val limit = if (o.has("creditLimit") && !o.isNull("creditLimit")) {
                            o.optDouble("creditLimit", 0.0).takeIf { !it.isNaN() && it > 0.0 }
                        } else null
                        add(
                            CreditCustomerEntity(
                                customerKey = key.take(160),
                                name = o.optString("name", "").take(120),
                                phone = o.optString("phone", "").take(40),
                                creditLimit = limit,
                                blockWhenExceeded = o.optBoolean("blockWhenExceeded", false),
                                updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val shiftsList = buildList {
                    val arr = root.optJSONArray("shifts") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        add(
                            ShiftEntity(
                                id = id.take(128),
                                openedBy = o.optString("openedBy", "Staff").ifBlank { "Staff" }.take(80),
                                closedBy = o.optString("closedBy", "").takeIf { it.isNotBlank() }?.take(80),
                                openedAtMs = o.optLong("openedAtMs", 0L).coerceAtLeast(0L),
                                closedAtMs = if (o.has("closedAtMs") && !o.isNull("closedAtMs")) o.optLong("closedAtMs") else null,
                                openingCash = o.optDouble("openingCash", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                expectedCash = if (o.has("expectedCash") && !o.isNull("expectedCash")) {
                                    o.optDouble("expectedCash", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0)
                                } else null,
                                countedCash = if (o.has("countedCash") && !o.isNull("countedCash")) {
                                    o.optDouble("countedCash", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0)
                                } else null,
                                variance = if (o.has("variance") && !o.isNull("variance")) {
                                    o.optDouble("variance", 0.0).takeIf { !it.isNaN() }
                                } else null,
                                status = if (o.optString("status") == ShiftStatus.CLOSED.name) ShiftStatus.CLOSED.name else ShiftStatus.OPEN.name,
                                notes = o.optString("notes", "").takeIf { it.isNotBlank() }?.take(300)
                            )
                        )
                    }
                }

                val auditLogsList = buildList {
                    val arr = root.optJSONArray("auditLogs") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        add(
                            AuditLogEntity(
                                id = id.take(128),
                                actionType = o.optString("actionType", "VOID").take(40),
                                entityId = o.optString("entityId", "").take(128),
                                summary = o.optString("summary", "").take(160),
                                details = o.optString("details", "").take(300),
                                amountDelta = if (o.has("amountDelta") && !o.isNull("amountDelta")) {
                                    o.optDouble("amountDelta", 0.0).takeIf { !it.isNaN() }
                                } else null,
                                cashierName = o.optString("cashierName", "Staff").ifBlank { "Staff" }.take(80),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L),
                                approverName = o.optString("approverName", "").trim().takeIf { it.isNotBlank() }?.take(80)
                            )
                        )
                    }
                }

                val loyaltyMembersList = buildList {
                    val arr = root.optJSONArray("loyaltyMembers") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val phoneKey = o.optString("phoneKey").trim()
                        if (phoneKey.isBlank()) continue
                        add(
                            LoyaltyMemberEntity(
                                phoneKey = phoneKey.take(32),
                                displayPhone = o.optString("displayPhone", phoneKey).ifBlank { phoneKey }.take(40),
                                customerName = o.optString("customerName", "").take(80),
                                pointsBalance = o.optDouble("pointsBalance", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                lifetimeEarned = o.optDouble("lifetimeEarned", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                lifetimeRedeemed = o.optDouble("lifetimeRedeemed", 0.0)
                                    .takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0,
                                visitsCount = o.optInt("visitsCount", 0).coerceAtLeast(0),
                                updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val parsedBatches = if (root.has("batches") && !root.isNull("batches")) {
                    buildList {
                        val arr = root.optJSONArray("batches") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val id = o.optString("id").trim()
                            val prodId = o.optString("productId").trim()
                            if (id.isBlank() || prodId.isBlank()) continue
                            val expMs = if (o.has("expiryDateEpochMs") && !o.isNull("expiryDateEpochMs")) {
                                o.optLong("expiryDateEpochMs")
                            } else {
                                null
                            }
                            add(
                                BatchEntity(
                                    id = id.take(128),
                                    productId = prodId.take(128),
                                    quantity = o.optDouble("quantity", 0.0)
                                        .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0,
                                    expiryDateEpochMs = expMs,
                                    costPerUnit = o.optDouble("costPerUnit", 0.0)
                                        .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0,
                                    receivedAtMs = o.optLong("receivedAtMs", 0L).coerceAtLeast(0L),
                                    updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L)
                                )
                            )
                        }
                    }
                } else {
                    // Backward compatibility with v10 and older snapshots: synthesize one batch per product with stock > 0
                    rawProductList.filter { it.stock > BatchManager.EPSILON }.map { p ->
                        BatchEntity(
                            id = "batch_legacy_${p.id}",
                            productId = p.id,
                            quantity = BatchManager.roundQty(p.stock),
                            expiryDateEpochMs = p.expiryDateEpochMs,
                            costPerUnit = p.cost.coerceAtLeast(0.0),
                            receivedAtMs = p.updatedAtMs,
                            updatedAtMs = p.updatedAtMs
                        )
                    }
                }

                // Backward compatibility with v14 and older snapshots: products without an explicit
                // isPerishable flag become perishable if they have any expiry date or dated batch.
                val productIdsWithDatedBatches = parsedBatches
                    .filter { it.expiryDateEpochMs != null }
                    .map { it.productId }
                    .toSet()
                val productList = rawProductList.map { p ->
                    if (p.id in productsWithExplicitPerishable) {
                        p
                    } else {
                        p.copy(isPerishable = p.expiryDateEpochMs != null || p.id in productIdsWithDatedBatches)
                    }
                }

                val expensesList = buildList {
                    val arr = root.optJSONArray("expenses") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (id.isBlank()) continue
                        val cat = o.optString("category", "Other").trim().ifBlank { "Other" }.take(60)
                        val amt = o.optDouble("amount", 0.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0
                        add(
                            ExpenseEntity(
                                id = id.take(128),
                                category = cat,
                                amount = amt,
                                note = o.optString("note", "").trim().take(300),
                                dateEpochMs = o.optLong("dateEpochMs", 0L).coerceAtLeast(0L),
                                paidBy = o.optString("paidBy", "Cash").trim().ifBlank { "Cash" }.take(80),
                                updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
                                isRecurringMonthly = o.optBoolean("isRecurringMonthly", false),
                                recurringParentId = o.optString("recurringParentId", "").trim().takeIf { it.isNotBlank() }?.take(128),
                                recurringMonthKey = o.optString("recurringMonthKey", "").trim().takeIf { it.isNotBlank() }?.take(16)
                            )
                        )
                    }
                }

                val suppliersList = buildList {
                    val arr = root.optJSONArray("suppliers") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val name = o.optString("name").trim()
                        if (id.isBlank() || name.isBlank()) continue
                        add(
                            SupplierEntity(
                                id = id.take(128),
                                name = name.take(120),
                                phone = o.optString("phone", "").trim().take(40),
                                email = o.optString("email", "").trim().take(120),
                                address = o.optString("address", "").trim().take(250),
                                notes = o.optString("notes", "").trim().take(300),
                                createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L),
                                updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val purchasesList = buildList {
                    val arr = root.optJSONArray("purchases") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val supId = o.optString("supplierId").trim()
                        if (id.isBlank() || supId.isBlank()) continue
                        val totalAmt = o.optDouble("totalAmount", 0.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0
                        val paidAmt = o.optDouble("paidAmount", 0.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0
                        add(
                            PurchaseEntity(
                                id = id.take(128),
                                supplierId = supId.take(128),
                                supplierName = o.optString("supplierName", "Supplier").trim().ifBlank { "Supplier" }.take(120),
                                invoiceNumber = o.optString("invoiceNumber", "").trim().take(80),
                                itemsJson = o.optString("itemsJson", "[]"),
                                totalAmount = totalAmt,
                                paidAmount = paidAmt,
                                dateEpochMs = o.optLong("dateEpochMs", 0L).coerceAtLeast(0L),
                                receivedBy = o.optString("receivedBy", "Admin").trim().ifBlank { "Admin" }.take(80),
                                notes = o.optString("notes", "").trim().take(300),
                                createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val supplierPaymentsList = buildList {
                    val arr = root.optJSONArray("supplierPayments") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val supId = o.optString("supplierId").trim()
                        if (id.isBlank() || supId.isBlank()) continue
                        val amt = o.optDouble("amount", 0.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0
                        add(
                            SupplierPaymentEntity(
                                id = id.take(128),
                                supplierId = supId.take(128),
                                supplierName = o.optString("supplierName", "Supplier").trim().ifBlank { "Supplier" }.take(120),
                                purchaseId = o.optString("purchaseId", "").trim().takeIf { it.isNotBlank() }?.take(128),
                                amount = amt,
                                paymentMethod = o.optString("paymentMethod", "CASH").trim().ifBlank { "CASH" }.take(40),
                                paidBy = o.optString("paidBy", "Admin").trim().ifBlank { "Admin" }.take(80),
                                notes = o.optString("notes", "").trim().take(300),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }

                val cashMovementsList = buildList {
                    val arr = root.optJSONArray("cashMovements") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val shId = o.optString("shiftId").trim()
                        if (id.isBlank() || shId.isBlank()) continue
                        val rawType = o.optString("type", "CASH_IN").trim().uppercase()
                        val type = if (rawType == "CASH_OUT") "CASH_OUT" else "CASH_IN"
                        val amt = o.optDouble("amount", 0.0)
                            .takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0
                        add(
                            CashMovementEntity(
                                id = id.take(128),
                                shiftId = shId.take(128),
                                type = type,
                                amount = amt,
                                reason = o.optString("reason", "").trim().take(300),
                                staffName = o.optString("staffName", "Staff").trim().ifBlank { "Staff" }.take(80),
                                timestampMs = o.optLong("timestampMs", 0L).coerceAtLeast(0L),
                                approverName = o.optString("approverName", "").trim().takeIf { it.isNotBlank() }?.take(80)
                            )
                        )
                    }
                }

                DriveSnapshot(
                    schemaVersion = root.optInt("schemaVersion", 1),
                    updatedAtMs = root.optLong("updatedAtMs", 0L),
                    settingsUpdatedAtMs = root.optLong("settingsUpdatedAtMs", root.optLong("updatedAtMs", 0L)),
                    storeSettings = settings,
                    staff = staffList,
                    products = productList,
                    sales = salesList,
                    stockLogs = stockLogsList,
                    heldOrders = heldOrdersList,
                    deletedProductIds = parseTombstones(root.optJSONObject("deletedProductIds")),
                    deletedStaffIds = parseTombstones(root.optJSONObject("deletedStaffIds")),
                    deletedHeldOrderIds = parseTombstones(root.optJSONObject("deletedHeldOrderIds")),
                    creditPayments = creditPaymentsList,
                    creditCustomers = creditCustomersList,
                    shifts = shiftsList,
                    auditLogs = auditLogsList,
                    loyaltyMembers = loyaltyMembersList,
                    batches = parsedBatches,
                    deletedBatchIds = parseTombstones(root.optJSONObject("deletedBatchIds")),
                    expenses = expensesList,
                    deletedExpenseIds = parseTombstones(root.optJSONObject("deletedExpenseIds")),
                    suppliers = suppliersList,
                    purchases = purchasesList,
                    supplierPayments = supplierPaymentsList,
                    cashMovements = cashMovementsList
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
