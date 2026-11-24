const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const OWNER_UID = "owner_swiftpos_01";
const OTHER_UID = "other_merchant_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function validProductPayload(ts) {
  return {
    name: "Fresh Milk 1L",
    sku: "MLK-001",
    barcode: "6291000123456",
    category: "Dairy",
    price: 8.5,
    cost: 6.0,
    stock: 25,
    minStock: 5,
    unit: "Bottle",
    expiryDateEpochMs: Date.now() + 86400000 * 14,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validCreditSalePayload(ts) {
  return {
    receiptNumber: "INV-20261123-001",
    items: [
      {
        productId: "prod_1",
        name: "Fresh Milk 1L",
        unit: "Bottle",
        quantity: 2,
        unitPrice: 8.5,
        discountAmount: 0,
        refundedQty: 0,
      },
    ],
    subtotal: 17.0,
    itemDiscountsTotal: 0.0,
    orderDiscountAmount: 0.0,
    vatRate: 5.0,
    vatAmount: 0.85,
    total: 17.85,
    paymentMethod: "CREDIT",
    cashPaid: 0.0,
    cardPaid: 0.0,
    creditAmount: 17.85,
    creditStatus: "UNPAID",
    customerName: "Juan Dela Cruz",
    customerPhone: "+971501234567",
    cashierName: "Admin",
    status: "COMPLETED",
    refundedAmount: 0.0,
    saleTimestampMs: Date.now(),
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Unauthenticated user: denied all reads and writes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(OWNER_UID).collection("products").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(OWNER_UID)
      .collection("products")
      .doc("prod_1")
      .set(validProductPayload(ts))
  );
  await assertFails(
    unauthDb.collection("users").doc(OWNER_UID).collection("sales").get()
  );
});

test("Store settings: owner create/update succeeds, shadow field & cross-user fail", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const settingsRef = ownerDb
    .collection("users")
    .doc(OWNER_UID)
    .collection("store_settings")
    .doc("default");

  await assertSucceeds(
    settingsRef.set({
      storeName: "SwiftPOS Mart",
      storeAddress: "Sharjah, UAE",
      storePhone: "+971500000000",
      trnNumber: "100234567890003",
      currencyCode: "AED",
      vatPercent: 5.0,
      languageCode: "en",
      darkThemeMode: "SYSTEM",
      paperWidthMm: 58,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update succeeds while preserving createdAt
  await assertSucceeds(
    settingsRef.update({
      currencyCode: "PHP",
      paperWidthMm: 80,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Shadow update with ghost field must fail
  await assertFails(
    settingsRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read & write must fail
  await assertFails(
    otherDb
      .collection("users")
      .doc(OWNER_UID)
      .collection("store_settings")
      .doc("default")
      .get()
  );
});

test("Products: owner CRUD & list succeed; invalid payload, @DocumentId key, future ts, cross-user fail", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const productsCol = ownerDb
    .collection("users")
    .doc(OWNER_UID)
    .collection("products");

  await assertSucceeds(
    productsCol.doc("prod_1").set(validProductPayload(created))
  );
  await assertSucceeds(productsCol.get());

  // Partial update of stock & price succeeds
  await assertSucceeds(
    productsCol.doc("prod_1").update({
      stock: 19,
      price: 9.0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    productsCol.doc("prod_1").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject extra `id` field (conflicts with @DocumentId)
  await assertFails(
    productsCol.doc("prod_2").set({
      id: "prod_2",
      ...validProductPayload(created),
    })
  );

  // Reject future timestamp
  await assertFails(
    productsCol
      .doc("prod_future")
      .set(validProductPayload(new Date(Date.now() + 60000)))
  );

  // Reject negative stock
  await assertFails(
    productsCol.doc("prod_1").update({
      stock: -5,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read/list/delete denied
  await assertFails(
    otherDb.collection("users").doc(OWNER_UID).collection("products").get()
  );
  await assertFails(
    otherDb
      .collection("users")
      .doc(OWNER_UID)
      .collection("products")
      .doc("prod_1")
      .delete()
  );

  // Owner delete succeeds
  await assertSucceeds(productsCol.doc("prod_1").delete());
});

test("Sales: create, mark credit paid, partial/full refund, terminal lock & no delete", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const salesCol = ownerDb.collection("users").doc(OWNER_UID).collection("sales");

  await assertSucceeds(
    salesCol.doc("sale_1").set(validCreditSalePayload(created))
  );
  await assertSucceeds(salesCol.get());

  // Action 1: Mark unpaid credit as PAID
  await assertSucceeds(
    salesCol.doc("sale_1").update({
      creditStatus: "PAID",
      cashPaid: 17.85,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Action 2: Partial refund succeeds
  await assertSucceeds(
    salesCol.doc("sale_1").update({
      status: "PARTIAL_REFUND",
      refundedAmount: 8.5,
      updatedAt: new Date(Date.now() - 1500),
    })
  );

  // Action 2: Full refund succeeds
  await assertSucceeds(
    salesCol.doc("sale_1").update({
      status: "REFUNDED",
      refundedAmount: 17.85,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state locking: cannot modify sale once REFUNDED
  await assertFails(
    salesCol.doc("sale_1").update({
      status: "PARTIAL_REFUND",
      refundedAmount: 0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Deleting sales is forbidden for audit integrity
  await assertFails(salesCol.doc("sale_1").delete());
});

test("Stock logs: owner create & list succeed, updates denied (immutable audit log)", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const created = new Date(Date.now() - 3000);
  const logsCol = ownerDb
    .collection("users")
    .doc(OWNER_UID)
    .collection("stock_logs");

  await assertSucceeds(
    logsCol.doc("log_1").set({
      productId: "prod_1",
      productName: "Fresh Milk 1L",
      delta: 10,
      newStock: 35,
      reason: "Restock",
      staffName: "Admin",
      loggedAtMs: Date.now(),
      createdAt: created,
    })
  );
  await assertSucceeds(logsCol.get());

  // Audit logs cannot be modified
  await assertFails(logsCol.doc("log_1").update({ delta: 999 }));
});
