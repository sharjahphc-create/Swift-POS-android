package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.PosCalculations

@Database(
    entities = [
        StaffEntity::class,
        ProductEntity::class,
        StockLogEntity::class,
        SaleEntity::class,
        HeldOrderEntity::class,
        StoreSettingsEntity::class,
        SyncQueueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SwiftPosDatabase : RoomDatabase() {
    abstract fun dao(): SwiftPosDao

    companion object {
        @Volatile
        private var INSTANCE: SwiftPosDatabase? = null

        fun getInstance(context: Context): SwiftPosDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SwiftPosDatabase::class.java,
                    "swiftpos_offline.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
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
                        pin = "1234"
                    )
                )
                dao.upsertStaff(
                    StaffEntity(
                        id = "staff_cashier",
                        name = "Cashier",
                        role = "CASHIER",
                        pin = "0000"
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
                dao.upsertProducts(starterProducts)
            }
        }
    }
}
