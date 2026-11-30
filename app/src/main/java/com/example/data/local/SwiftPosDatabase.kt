package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.PosCalculations
import com.example.util.PinSecurity

@Database(
    entities = [
        StaffEntity::class,
        ProductEntity::class,
        StockLogEntity::class,
        SaleEntity::class,
        HeldOrderEntity::class,
        StoreSettingsEntity::class,
        SyncQueueEntity::class,
        CreditPaymentEntity::class,
        CreditCustomerEntity::class,
        ShiftEntity::class,
        AuditLogEntity::class,
        LoyaltyMemberEntity::class,
        BatchEntity::class,
        ExpenseEntity::class,
        SupplierEntity::class,
        PurchaseEntity::class,
        SupplierPaymentEntity::class,
        CashMovementEntity::class
    ],
    version = 18,
    exportSchema = false
)
abstract class SwiftPosDatabase : RoomDatabase() {
    abstract fun dao(): SwiftPosDao

    companion object {
        @Volatile
        private var INSTANCE: SwiftPosDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sales ADD COLUMN totalCost REAL NOT NULL DEFAULT 0.0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sales ADD COLUMN creditDueDateEpochMs INTEGER")
                db.execSQL("ALTER TABLE sales ADD COLUMN creditPaidAmount REAL NOT NULL DEFAULT 0.0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `credit_payments` (
                        `id` TEXT NOT NULL,
                        `saleId` TEXT NOT NULL,
                        `customerKey` TEXT NOT NULL,
                        `customerName` TEXT NOT NULL,
                        `customerPhone` TEXT NOT NULL,
                        `amount` REAL NOT NULL,
                        `paymentMethod` TEXT NOT NULL,
                        `cashierName` TEXT NOT NULL,
                        `notes` TEXT,
                        `timestampMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `credit_customers` (
                        `customerKey` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `phone` TEXT NOT NULL,
                        `creditLimit` REAL,
                        `blockWhenExceeded` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`customerKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `shifts` (
                        `id` TEXT NOT NULL,
                        `openedBy` TEXT NOT NULL,
                        `closedBy` TEXT,
                        `openedAtMs` INTEGER NOT NULL,
                        `closedAtMs` INTEGER,
                        `openingCash` REAL NOT NULL,
                        `expectedCash` REAL,
                        `countedCash` REAL,
                        `variance` REAL,
                        `status` TEXT NOT NULL,
                        `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `audit_logs` (
                        `id` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `details` TEXT NOT NULL,
                        `amountDelta` REAL,
                        `cashierName` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE store_settings ADD COLUMN expiryMarkdownEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN expiryMarkdownRulesJson TEXT NOT NULL DEFAULT '[{\"days\":30,\"percent\":10},{\"days\":14,\"percent\":25},{\"days\":7,\"percent\":40}]'")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN expiryAutoCartDiscount INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE store_settings ADD COLUMN qrWalletsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE sales ADD COLUMN qrPaid REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sales ADD COLUMN qrWalletName TEXT")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN photoBase64 TEXT")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE store_settings ADD COLUMN dailyDigestEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN dailyDigestHour INTEGER NOT NULL DEFAULT 20")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN dailyDigestMinute INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE store_settings ADD COLUMN loyaltyEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN loyaltyMode TEXT NOT NULL DEFAULT 'POINTS'")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN loyaltySpendPerUnit REAL NOT NULL DEFAULT 10.0")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN loyaltyRewardThreshold REAL NOT NULL DEFAULT 10.0")
                db.execSQL("ALTER TABLE store_settings ADD COLUMN loyaltyRewardDiscount REAL NOT NULL DEFAULT 5.0")

                db.execSQL("ALTER TABLE sales ADD COLUMN loyaltyPhone TEXT")
                db.execSQL("ALTER TABLE sales ADD COLUMN loyaltyEarned REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sales ADD COLUMN loyaltyRedeemed REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sales ADD COLUMN loyaltyDiscountAmount REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sales ADD COLUMN loyaltyBalanceAfter REAL")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `loyalty_members` (
                        `phoneKey` TEXT NOT NULL,
                        `displayPhone` TEXT NOT NULL,
                        `customerName` TEXT NOT NULL,
                        `pointsBalance` REAL NOT NULL,
                        `lifetimeEarned` REAL NOT NULL,
                        `lifetimeRedeemed` REAL NOT NULL,
                        `visitsCount` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`phoneKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `staff_new` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL COLLATE NOCASE,
                        `role` TEXT NOT NULL,
                        `pinHash` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `mustChangePin` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                val usedNames = mutableSetOf<String>()
                db.query("SELECT id, name, role, pin, createdAtMs FROM staff ORDER BY createdAtMs ASC, id ASC").use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0)
                        val rawName = cursor.getString(1)?.trim().orEmpty().ifBlank { "Staff" }
                        val role = cursor.getString(2)
                        val rawPin = cursor.getString(3)?.trim().orEmpty()
                        val createdAtMs = cursor.getLong(4)

                        var uniqueName = rawName
                        var suffix = 2
                        while (!usedNames.add(uniqueName.lowercase())) {
                            uniqueName = "$rawName ($suffix)"
                            suffix++
                        }

                        val alreadyHashed = PinSecurity.isHashedPin(rawPin)
                        val pinHash = if (alreadyHashed) {
                            rawPin
                        } else {
                            PinSecurity.hashPin(rawPin.ifBlank { "0000" })
                        }
                        val mustChangePin = if (!alreadyHashed && PinSecurity.isDefaultPin(rawPin)) 1 else 0

                        db.execSQL(
                            "INSERT INTO `staff_new` (`id`, `name`, `role`, `pinHash`, `createdAtMs`, `mustChangePin`) VALUES (?, ?, ?, ?, ?, ?)",
                            arrayOf<Any>(id, uniqueName, role, pinHash, createdAtMs, mustChangePin)
                        )
                    }
                }

                db.execSQL("DROP TABLE `staff`")
                db.execSQL("ALTER TABLE `staff_new` RENAME TO `staff`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_staff_name` ON `staff` (`name`)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `products` ADD COLUMN `openingStock` REAL NOT NULL DEFAULT 0.0")
                db.execSQL(
                    """
                    UPDATE `products`
                    SET `openingStock` = `stock` - COALESCE(
                        (SELECT SUM(`delta`) FROM `stock_logs` WHERE `stock_logs`.`productId` = `products`.`id`),
                        0.0
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_stock_logs_productId` ON `stock_logs` (`productId`)")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `batches` (
                        `id` TEXT NOT NULL,
                        `productId` TEXT NOT NULL,
                        `quantity` REAL NOT NULL,
                        `expiryDateEpochMs` INTEGER,
                        `costPerUnit` REAL NOT NULL,
                        `receivedAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_batches_productId` ON `batches` (`productId`)")
                db.execSQL(
                    """
                    INSERT INTO `batches` (`id`, `productId`, `quantity`, `expiryDateEpochMs`, `costPerUnit`, `receivedAtMs`, `updatedAtMs`)
                    SELECT 'batch_mig_' || `id`, `id`, `stock`, `expiryDateEpochMs`, `cost`, `updatedAtMs`, `updatedAtMs`
                    FROM `products`
                    WHERE `stock` > 0
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalRefund` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalVoid` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalDiscount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `approvalDiscountThresholdPercent` REAL NOT NULL DEFAULT 10.0")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalPriceOverride` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalProductDelete` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `audit_logs` ADD COLUMN `approverName` TEXT")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `expenses` (
                        `id` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `amount` REAL NOT NULL,
                        `note` TEXT NOT NULL,
                        `dateEpochMs` INTEGER NOT NULL,
                        `paidBy` TEXT NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        `isRecurringMonthly` INTEGER NOT NULL DEFAULT 0,
                        `recurringParentId` TEXT,
                        `recurringMonthKey` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expenses_dateEpochMs` ON `expenses` (`dateEpochMs`)")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `suppliers` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `phone` TEXT NOT NULL,
                        `email` TEXT NOT NULL,
                        `address` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `purchases` (
                        `id` TEXT NOT NULL,
                        `supplierId` TEXT NOT NULL,
                        `supplierName` TEXT NOT NULL,
                        `invoiceNumber` TEXT NOT NULL,
                        `itemsJson` TEXT NOT NULL,
                        `totalAmount` REAL NOT NULL,
                        `paidAmount` REAL NOT NULL,
                        `dateEpochMs` INTEGER NOT NULL,
                        `receivedBy` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_purchases_supplierId` ON `purchases` (`supplierId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_purchases_dateEpochMs` ON `purchases` (`dateEpochMs`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `supplier_payments` (
                        `id` TEXT NOT NULL,
                        `supplierId` TEXT NOT NULL,
                        `supplierName` TEXT NOT NULL,
                        `purchaseId` TEXT,
                        `amount` REAL NOT NULL,
                        `paymentMethod` TEXT NOT NULL,
                        `paidBy` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_supplier_payments_supplierId` ON `supplier_payments` (`supplierId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_supplier_payments_timestampMs` ON `supplier_payments` (`timestampMs`)")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cash_movements` (
                        `id` TEXT NOT NULL,
                        `shiftId` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `amount` REAL NOT NULL,
                        `reason` TEXT NOT NULL,
                        `staffName` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `approverName` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cash_movements_shiftId` ON `cash_movements` (`shiftId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cash_movements_timestampMs` ON `cash_movements` (`timestampMs`)")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalCashOut` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `approvalCashOutLimit` REAL NOT NULL DEFAULT 100.0")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `products` ADD COLUMN `isPerishable` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    UPDATE `products`
                    SET `isPerishable` = 1
                    WHERE `expiryDateEpochMs` IS NOT NULL
                       OR `id` IN (
                           SELECT DISTINCT `productId` FROM `batches`
                           WHERE `expiryDateEpochMs` IS NOT NULL
                       )
                    """.trimIndent()
                )
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `requireApprovalStockAdjust` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `store_settings` ADD COLUMN `allowSellOutOfStock` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): SwiftPosDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SwiftPosDatabase::class.java,
                    "swiftpos_offline.db"
                ).addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17,
                    MIGRATION_17_18
                )
                    .build()
                    .also { INSTANCE = it }
            }
        }

        suspend fun seedDefaultsIfEmpty(dao: SwiftPosDao) {
            val staff = dao.getAllStaffOnce()
            if (staff.isEmpty()) {
                dao.upsertStaff(
                    StaffEntity(
                        id = "staff_admin",
                        name = "Admin",
                        role = "ADMIN",
                        pinHash = PinSecurity.hashPin("1234"),
                        mustChangePin = true
                    )
                )
                dao.upsertStaff(
                    StaffEntity(
                        id = "staff_cashier",
                        name = "Cashier",
                        role = "CASHIER",
                        pinHash = PinSecurity.hashPin("0000"),
                        mustChangePin = true
                    )
                )
            }

            if (dao.getSettingsOnce() == null) {
                dao.upsertSettings(StoreSettingsEntity())
            }

            if (dao.getAllProductsOnce().isEmpty()) {
                val now = System.currentTimeMillis()
                val day = PosCalculations.MILLIS_PER_DAY
                val starterProducts = listOf(
                    ProductEntity(
                        id = "prod_water_500",
                        name = "Mineral Water 500ml",
                        sku = "BEV-001",
                        barcode = "6291001000011",
                        category = "Beverages",
                        price = 1.50,
                        cost = 0.75,
                        stock = 48.0,
                        minStock = 12.0,
                        unit = "Bottle",
                        expiryDateEpochMs = now + day * 180
                    ),
                    ProductEntity(
                        id = "prod_milk_1l",
                        name = "Fresh Whole Milk 1L",
                        sku = "DRY-001",
                        barcode = "6291001000028",
                        category = "Dairy",
                        price = 7.25,
                        cost = 5.10,
                        stock = 14.0,
                        minStock = 6.0,
                        unit = "Bottle",
                        expiryDateEpochMs = now + day * 11
                    ),
                    ProductEntity(
                        id = "prod_bread_loaf",
                        name = "Artisan Sliced Bread",
                        sku = "BKR-001",
                        barcode = "6291001000035",
                        category = "Bakery",
                        price = 5.50,
                        cost = 3.20,
                        stock = 4.0,
                        minStock = 6.0,
                        unit = "Pack",
                        expiryDateEpochMs = now + day * 5
                    ),
                    ProductEntity(
                        id = "prod_rice_5kg",
                        name = "Jasmine Rice",
                        sku = "GRC-001",
                        barcode = "6291001000042",
                        category = "Grocery",
                        price = 34.00,
                        cost = 26.00,
                        stock = 20.0,
                        minStock = 5.0,
                        unit = "Kg",
                        expiryDateEpochMs = now + day * 300
                    ),
                    ProductEntity(
                        id = "prod_eggs_tray",
                        name = "Farm Fresh Eggs (30s)",
                        sku = "DRY-002",
                        barcode = "6291001000059",
                        category = "Dairy",
                        price = 21.50,
                        cost = 16.00,
                        stock = 10.0,
                        minStock = 4.0,
                        unit = "Tray",
                        expiryDateEpochMs = now + day * 18
                    ),
                    ProductEntity(
                        id = "prod_coffee_3in1",
                        name = "Instant Coffee 3-in-1",
                        sku = "BEV-002",
                        barcode = "6291001000066",
                        category = "Beverages",
                        price = 2.00,
                        cost = 1.10,
                        stock = 65.0,
                        minStock = 15.0,
                        unit = "Sachet",
                        expiryDateEpochMs = now + day * 220
                    ),
                    ProductEntity(
                        id = "prod_cooking_oil",
                        name = "Sunflower Cooking Oil",
                        sku = "GRC-002",
                        barcode = "6291001000073",
                        category = "Grocery",
                        price = 14.75,
                        cost = 11.20,
                        stock = 18.0,
                        minStock = 5.0,
                        unit = "Liter",
                        expiryDateEpochMs = now + day * 240
                    ),
                    ProductEntity(
                        id = "prod_yogurt_cup",
                        name = "Greek Yogurt Berry Cup",
                        sku = "DRY-003",
                        barcode = "6291001000080",
                        category = "Dairy",
                        price = 4.50,
                        cost = 2.80,
                        stock = 3.0,
                        minStock = 5.0,
                        unit = "PCs",
                        expiryDateEpochMs = now - day * 2
                    ),
                    ProductEntity(
                        id = "prod_chips_bbq",
                        name = "Kettle Chips BBQ 150g",
                        sku = "SNK-001",
                        barcode = "6291001000097",
                        category = "Snacks",
                        price = 6.00,
                        cost = 3.50,
                        stock = 24.0,
                        minStock = 8.0,
                        unit = "Pack",
                        expiryDateEpochMs = now + day * 95
                    ),
                    ProductEntity(
                        id = "prod_sugar_500g",
                        name = "Fine Cane Sugar",
                        sku = "GRC-003",
                        barcode = "6291001000103",
                        category = "Grocery",
                        price = 4.25,
                        cost = 2.75,
                        stock = 32.0,
                        minStock = 10.0,
                        unit = "Gram",
                        expiryDateEpochMs = null
                    )
                )
                val starterProductsWithPerishable = starterProducts.map { p ->
                    p.copy(isPerishable = p.expiryDateEpochMs != null)
                }
                dao.upsertProducts(starterProductsWithPerishable)
                val starterBatches = starterProductsWithPerishable.filter { it.stock > 0.0 }.map { p ->
                    BatchEntity(
                        id = "batch_seed_${p.id}",
                        productId = p.id,
                        quantity = p.stock,
                        expiryDateEpochMs = p.expiryDateEpochMs,
                        costPerUnit = p.cost,
                        receivedAtMs = now,
                        updatedAtMs = now
                    )
                }
                dao.upsertBatches(starterBatches)
            }
        }
    }
}
