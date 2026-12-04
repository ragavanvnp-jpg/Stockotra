const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_1";
const BOB_UID = "bob_other_tenant";
const STAFF_UID = "staff_member_1";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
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

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

test("Unauthenticated requests are denied on all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("companies").get());
  await assertFails(unauthDb.collection("userProfiles").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("companies").doc("cmp_1").set({
      name: "Rogue Corp",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD"],
      createdAt: pastTime(),
      updatedAt: pastTime(),
    })
  );
});

test("UserProfile strict per-user isolation and partial update", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t = pastTime();

  await assertSucceeds(
    aliceDb.collection("userProfiles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      languageCode: "en",
      themeMode: "LIGHT",
      dashboardWidgets: ["KPI_OVERVIEW"],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("userProfiles").doc(ALICE_UID).update({
      languageCode: "ar",
      updatedAt: pastTime(1000),
    })
  );

  // Bob cannot read or write Alice's profile
  await assertFails(bobDb.collection("userProfiles").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("userProfiles").doc(ALICE_UID).update({
      languageCode: "en",
      updatedAt: pastTime(500),
    })
  );
});

test("Multi-tenant isolation: cross-tenant read, list, and write are strictly denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t = pastTime();

  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_alice").set({
      name: "Alice Trading Co",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "SALES"],
      createdAt: t,
      updatedAt: t,
    })
  );

  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_alice").collection("products").doc("prd_1").set({
      companyId: "cmp_alice",
      sku: "SKU-100",
      name: "Enterprise Router",
      unitOfMeasure: "PCS",
      costPrice: 50.0,
      sellingPrice: 89.0,
      taxRatePercent: 5.0,
      stockQuantity: 25,
      reorderLevel: 5,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: [ALICE_UID],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Filtered Kotlin query succeeds for Alice
  await assertSucceeds(
    aliceDb.collection("companies").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_alice").collection("products")
      .where("memberUids", "array-contains", ALICE_UID).get()
  );

  // Unfiltered query on top-level companies fails
  await assertFails(aliceDb.collection("companies").get());

  // Bob cannot get, list, or create inside Alice's company
  await assertFails(bobDb.collection("companies").doc("cmp_alice").get());
  await assertFails(bobDb.collection("companies").doc("cmp_alice").collection("products").doc("prd_1").get());
  await assertFails(
    bobDb.collection("companies").doc("cmp_alice").collection("products")
      .where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertFails(
    bobDb.collection("companies").doc("cmp_alice").collection("products").doc("prd_2").set({
      companyId: "cmp_alice",
      sku: "HACK-1",
      name: "Injected",
      unitOfMeasure: "PCS",
      costPrice: 1.0,
      sellingPrice: 2.0,
      taxRatePercent: 0.0,
      stockQuantity: 1,
      reorderLevel: 1,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: [BOB_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
});

test("RBAC enforcement: STAFF can create transactions but cannot delete products or escalate roles", async () => {
  const t = pastTime();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_rbac").set({
      name: "RBAC Corp",
      industryType: "WHOLESALE",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID, STAFF_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "SALES"],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_rbac").collection("members").doc(STAFF_UID).set({
      companyId: "cmp_rbac",
      userId: STAFF_UID,
      displayName: "Staff User",
      role: "STAFF",
      permissions: ["VIEW", "CREATE"],
      active: true,
      memberUids: [ALICE_UID, STAFF_UID],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_rbac").collection("products").doc("prd_rbac").set({
      companyId: "cmp_rbac",
      sku: "SKU-999",
      name: "Protected SKU",
      unitOfMeasure: "PCS",
      costPrice: 10.0,
      sellingPrice: 20.0,
      taxRatePercent: 5.0,
      stockQuantity: 10,
      reorderLevel: 2,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: [ALICE_UID, STAFF_UID],
      createdAt: t,
      updatedAt: t,
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Staff can create a sale transaction
  await assertSucceeds(
    staffDb.collection("companies").doc("cmp_rbac").collection("transactions").doc("tx_staff_1").set({
      companyId: "cmp_rbac",
      referenceNo: "SAL-001",
      txType: "SALE",
      status: "COMPLETED",
      productId: "prd_rbac",
      productName: "Protected SKU",
      quantity: 2,
      unitPrice: 20.0,
      taxAmount: 2.0,
      discountAmount: 0.0,
      totalAmount: 42.0,
      paidAmount: 42.0,
      createdByUid: STAFF_UID,
      memberUids: [ALICE_UID, STAFF_UID],
      createdAt: pastTime(2000),
      updatedAt: pastTime(2000),
    })
  );

  // Staff CANNOT delete product or escalate own role
  await assertFails(staffDb.collection("companies").doc("cmp_rbac").collection("products").doc("prd_rbac").delete());
  await assertFails(
    staffDb.collection("companies").doc("cmp_rbac").collection("members").doc(STAFF_UID).update({
      role: "COMPANY_ADMIN",
      updatedAt: pastTime(1000),
    })
  );

  // Owner CAN delete product
  await assertSucceeds(aliceDb.collection("companies").doc("cmp_rbac").collection("products").doc("prd_rbac").delete());
});

test("Audit logs are strictly immutable; ghost fields, @DocumentId id key, and future timestamps are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const t = pastTime();

  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_audit").set({
      name: "Audit Corp",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD"],
      createdAt: t,
      updatedAt: t,
    })
  );

  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_audit").collection("auditLogs").doc("aud_1").set({
      companyId: "cmp_audit",
      actorUid: ALICE_UID,
      action: "CREATE",
      entityType: "Company",
      entityId: "cmp_audit",
      summary: "Created workspace",
      memberUids: [ALICE_UID],
      createdAt: t,
    })
  );

  // Audit logs cannot be updated or deleted
  await assertFails(
    aliceDb.collection("companies").doc("cmp_audit").collection("auditLogs").doc("aud_1").update({
      summary: "Tampered",
    })
  );
  await assertFails(
    aliceDb.collection("companies").doc("cmp_audit").collection("auditLogs").doc("aud_1").delete()
  );

  // Reject ghost field & @DocumentId `id` field & future timestamp
  await assertFails(
    aliceDb.collection("companies").doc("cmp_ghost").set({
      id: "cmp_ghost",
      name: "Ghost Corp",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD"],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    aliceDb.collection("companies").doc("cmp_future").set({
      name: "Future Corp",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD"],
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Email address alone never grants Super Admin or cross-tenant access", async () => {
  const emailSpoofDb = testEnv.authenticatedContext("uid_email_only", {
    email: "ragavanvnp@gmail.com",
    email_verified: true,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const t = pastTime();

  await assertSucceeds(
    aliceDb.collection("companies").doc("cmp_isolated").set({
      name: "Isolated Co",
      industryType: "RETAIL",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "USD",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD"],
      createdAt: t,
      updatedAt: t,
    })
  );

  // User with email but no /admins/{uid} or superAdmin claim cannot access or self-promote
  await assertFails(emailSpoofDb.collection("companies").doc("cmp_isolated").get());
  await assertFails(emailSpoofDb.collection("admins").doc("uid_email_only").set({ active: true }));

  // Verified superAdmin claim works for admin operations
  const trueSuperAdminDb = testEnv.authenticatedContext("uid_true_admin", {
    superAdmin: true,
  }).firestore();
  await assertSucceeds(trueSuperAdminDb.collection("companies").doc("cmp_isolated").get());
});
