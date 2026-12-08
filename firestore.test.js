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
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      currencyCode: "AED",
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
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      currencyCode: "AED",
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
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      currencyCode: "AED",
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

test("v2 RBAC: OWNER monitoring is view-only, COMPANY_ADMIN manages & corrects with audit, STAFF only sees/punches own attendance", async () => {
  const OWNER_UID = "owner_monitor_1";
  const ADMIN_UID = "company_admin_1";
  const STAFF1_UID = "staff_one_1";
  const STAFF2_UID = "staff_two_2";
  const members = [OWNER_UID, ADMIN_UID, STAFF1_UID, STAFF2_UID];
  const t = pastTime();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_v2").set({
      name: "STOCKORA Logistics",
      industryType: "WHOLESALE",
      ownerId: OWNER_UID,
      memberUids: members,
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "PURCHASES", "STAFF_ATTENDANCE"],
      createdAt: t,
      updatedAt: t,
    });
    const setMember = (uid, role, perms) =>
      db.collection("companies").doc("cmp_v2").collection("members").doc(uid).set({
        companyId: "cmp_v2",
        userId: uid,
        displayName: role,
        role,
        permissions: perms,
        active: true,
        memberUids: members,
        createdAt: t,
        updatedAt: t,
      });
    await setMember(OWNER_UID, "COMPANY_OWNER", ["VIEW"]);
    await setMember(ADMIN_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "MANAGE_INVENTORY"]);
    await setMember(STAFF1_UID, "STAFF", ["VIEW", "CREATE"]);
    await setMember(STAFF2_UID, "STAFF", ["VIEW", "CREATE"]);

    await db.collection("companies").doc("cmp_v2").collection("trackedItems").doc("itm_001").set({
      companyId: "cmp_v2",
      itemId: "ITM-001",
      activeQrCode: "QR-OLD-001",
      qrHistory: [],
      productId: "prd_1",
      status: "AVAILABLE",
      createdByUid: ADMIN_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    });
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const staff1Db = testEnv.authenticatedContext(STAFF1_UID).firestore();
  const staff2Db = testEnv.authenticatedContext(STAFF2_UID).firestore();

  // Admin can create supplier & purchase order
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v2").collection("suppliers").doc("sup_1").set({
      companyId: "cmp_v2",
      supplierCode: "SUP-01",
      companyName: "Gulf Gas LLC",
      paymentTermsDays: 30,
      creditLimit: 50000,
      openingBalance: 0,
      currentBalance: 0,
      totalPurchased: 0,
      totalPaid: 0,
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );

  // OWNER can monitor (read) supplier and trackedItem, but CANNOT edit/delete supplier or replace QR
  await assertSucceeds(ownerDb.collection("companies").doc("cmp_v2").collection("suppliers").doc("sup_1").get());
  await assertFails(ownerDb.collection("companies").doc("cmp_v2").collection("suppliers").doc("sup_1").delete());
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v2").collection("trackedItems").doc("itm_001").update({
      activeQrCode: "QR-OWNER-HACK",
      updatedAt: pastTime(500),
    })
  );

  // STAFF1 cannot replace Item QR (Admin-only)
  await assertFails(
    staff1Db.collection("companies").doc("cmp_v2").collection("trackedItems").doc("itm_001").update({
      activeQrCode: "QR-STAFF-HACK",
      updatedAt: pastTime(500),
    })
  );

  // ADMIN can replace Item QR while preserving immutable itemId
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v2").collection("trackedItems").doc("itm_001").update({
      activeQrCode: "QR-NEW-001",
      qrHistory: [{ oldQrCode: "QR-OLD-001", newQrCode: "QR-NEW-001", reason: "Damaged sticker", replacedByUid: ADMIN_UID, replacedByName: "Admin", replacedAtEpochMs: Date.now() }],
      updatedAt: pastTime(500),
    })
  );

  // STAFF1 can punch own Duty IN, cannot spoof STAFF2 punch
  const punchPayload = {
    companyId: "cmp_v2",
    staffUid: STAFF1_UID,
    staffName: "Staff One",
    punchType: "DUTY_IN",
    localDateYmd: "2026-12-04",
    deviceCapturedEpochMs: Date.now() - 10000,
    gpsStatus: "VERIFIED",
    verificationStatus: "SERVER_VERIFIED",
    memberUids: members,
    createdAt: t,
    updatedAt: t,
  };
  await assertSucceeds(staff1Db.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").set(punchPayload));
  await assertFails(
    staff1Db.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_spoof").set({
      ...punchPayload,
      staffUid: STAFF2_UID,
    })
  );

  // STAFF2 CANNOT read STAFF1's attendance punch (or selfie ref); STAFF1 & OWNER & ADMIN CAN
  await assertFails(staff2Db.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").get());
  await assertSucceeds(staff1Db.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").get());
  await assertSucceeds(ownerDb.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").get());
  await assertSucceeds(adminDb.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").get());

  // STAFF1 cannot edit or delete own attendance; OWNER cannot edit attendance; ADMIN can correct WITH reason + originalPunchEpochMs
  await assertFails(
    staff1Db.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").update({
      lateMinutes: 0,
      updatedAt: pastTime(500),
    })
  );
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").update({
      correctionReason: "Owner override",
      correctedByUid: OWNER_UID,
      originalPunchEpochMs: punchPayload.deviceCapturedEpochMs,
      updatedAt: pastTime(500),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v2").collection("attendancePunches").doc("pun_1").update({
      correctionReason: "Verified late clock sync",
      correctedByUid: ADMIN_UID,
      originalPunchEpochMs: punchPayload.deviceCapturedEpochMs,
      deviceCapturedEpochMs: punchPayload.deviceCapturedEpochMs - 60000,
      updatedAt: pastTime(500),
    })
  );
});

test("v3 Enterprise RBAC: Owner view-only on fleet/sales/deliveries/accounts, driver can update own delivery, ledgers & vehicles cannot be deleted", async () => {
  const OWNER_UID = "v3_owner";
  const ADMIN_UID = "v3_admin";
  const DRIVER_UID = "v3_driver";
  const members = [OWNER_UID, ADMIN_UID, DRIVER_UID];
  const t = pastTime();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_v3").set({
      name: "STOCKORA Fleet LLC",
      industryType: "GAS_DELIVERY",
      ownerId: OWNER_UID,
      memberUids: members,
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "STAFF_MASTER", "VEHICLES", "SALES", "DELIVERIES", "ACCOUNTS_EXPENSES"],
      createdAt: t,
      updatedAt: t,
    });
    const putMember = (uid, role, perms, empId) =>
      db.collection("companies").doc("cmp_v3").collection("members").doc(uid).set({
        companyId: "cmp_v3",
        userId: uid,
        displayName: role,
        role,
        permissions: perms,
        employeeId: empId,
        accountStatus: "ACTIVE",
        active: true,
        memberUids: members,
        createdAt: t,
        updatedAt: t,
      });
    await putMember(OWNER_UID, "COMPANY_OWNER", ["VIEW"], "EMP-001");
    await putMember(ADMIN_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "MANAGE_INVENTORY", "MANAGE_USERS"], "EMP-002");
    await putMember(DRIVER_UID, "STAFF", ["VIEW", "CREATE"], "EMP-003");
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const driverDb = testEnv.authenticatedContext(DRIVER_UID).firestore();

  // Admin creates Vehicle; Owner cannot create/delete vehicle; Admin cannot delete vehicle (deactivate only)
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v3").collection("vehicles").doc("veh_1").set({
      companyId: "cmp_v3",
      vehicleCode: "VEH-01",
      registrationNumber: "DXB-A-4821",
      name: "Isuzu Cylinder Truck",
      vehicleType: "TRUCK",
      status: "AVAILABLE",
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v3").collection("vehicles").doc("veh_2").set({
      companyId: "cmp_v3",
      vehicleCode: "VEH-02",
      registrationNumber: "DXB-B-1000",
      name: "Blocked Owner Vehicle",
      vehicleType: "VAN",
      status: "AVAILABLE",
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(adminDb.collection("companies").doc("cmp_v3").collection("vehicles").doc("veh_1").delete());

  // Admin creates Customer, Delivery assigned to DRIVER_UID, and Finance Account + Expense
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v3").collection("customers").doc("cus_1").set({
      companyId: "cmp_v3",
      customerCode: "CUS-01",
      name: "Emirates Hospitality",
      creditLimit: 25000,
      openingBalance: 0,
      currentBalance: 0,
      totalInvoiced: 0,
      totalPaid: 0,
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v3").collection("deliveries").doc("del_1").set({
      companyId: "cmp_v3",
      deliveryNumber: "DEL-0001",
      status: "ASSIGNED",
      customerName: "Emirates Hospitality",
      deliveryAddress: "Business Bay, Dubai",
      assignedStaffUid: DRIVER_UID,
      scheduledEpochMs: Date.now() - 1000,
      qrValidated: false,
      items: [],
      podConsentRecorded: false,
      emptyReturnRecorded: false,
      createdByUid: ADMIN_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );

  // Assigned Driver can progress their own delivery status & record PoD; Owner cannot
  await assertSucceeds(
    driverDb.collection("companies").doc("cmp_v3").collection("deliveries").doc("del_1").update({
      status: "DELIVERED",
      podConsentRecorded: true,
      updatedAt: pastTime(500),
    })
  );
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v3").collection("deliveries").doc("del_1").update({
      status: "CANCELLED",
      updatedAt: pastTime(400),
    })
  );

  // Financial entry: Admin/Driver with CREATE can post, cannot edit amount later, only Admin can approve/reverse status
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v3").collection("financeAccounts").doc("acc_cash").set({
      companyId: "cmp_v3",
      accountName: "Main Cash Drawer",
      accountType: "CASH",
      openingBalance: 1000,
      currentBalance: 1000,
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    driverDb.collection("companies").doc("cmp_v3").collection("financialEntries").doc("fin_1").set({
      companyId: "cmp_v3",
      voucherNo: "EXP-0001",
      entryType: "EXPENSE",
      accountId: "acc_cash",
      accountName: "Main Cash Drawer",
      expenseCategory: "FUEL",
      amount: 120.0,
      signedDelta: -120.0,
      paymentMethod: "CASH",
      approvalStatus: "PENDING",
      entryEpochMs: Date.now() - 1000,
      createdByUid: DRIVER_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    adminDb.collection("companies").doc("cmp_v3").collection("financialEntries").doc("fin_1").update({
      amount: 999.0,
      updatedAt: pastTime(200),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v3").collection("financialEntries").doc("fin_1").update({
      approvalStatus: "APPROVED",
      updatedAt: pastTime(200),
    })
  );
  await assertFails(adminDb.collection("companies").doc("cmp_v3").collection("financialEntries").doc("fin_1").delete());

  // Driver cannot escalate own role on member doc, but CAN update own activeSessionId
  await assertFails(
    driverDb.collection("companies").doc("cmp_v3").collection("members").doc(DRIVER_UID).update({
      role: "COMPANY_ADMIN",
      updatedAt: pastTime(100),
    })
  );
  await assertSucceeds(
    driverDb.collection("companies").doc("cmp_v3").collection("members").doc(DRIVER_UID).update({
      activeSessionId: "sess_driver_1",
      lastLoginEpochMs: Date.now() - 500,
      updatedAt: pastTime(100),
    })
  );
});

test("v4 SaaS: 21 languages, 6 subscription tiers, v4 Product/Category fields, and Super Admin privacy gated by Support Grant", async () => {
  const OWNER_UID = "v4_owner";
  const SUPER_UID = "v4_super_admin";
  const t = pastTime();

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const superDb = testEnv.authenticatedContext(SUPER_UID, { superAdmin: true }).firestore();

  // Create company with v4 language ('ja'), 30-day free trial, and v4 fields
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").set({
      name: "Tokyo Global Trading KK",
      industryType: "WHOLESALE",
      ownerId: OWNER_UID,
      memberUids: [OWNER_UID],
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      currencyCode: "JPY",
      taxRatePercent: 10.0,
      languageCode: "ja",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "SALES", "PURCHASES"],
      billingCycle: "TRIAL_30D",
      subscriptionExpiresAtEpochMs: Date.now() + 86400000 * 30,
      driveBackupSchedule: "DAILY",
      createdAt: t,
      updatedAt: t,
    })
  );

  // Category with sortOrder and Product with minStock/maxStock/reservedStock/damagedStock
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").collection("categories").doc("cat_1").set({
      companyId: "cmp_v4",
      name: "Industrial Cylinders",
      sortOrder: 10,
      memberUids: [OWNER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").collection("products").doc("prd_v4").set({
      companyId: "cmp_v4",
      sku: "TYO-101",
      name: "Propane 20kg Tank",
      unitOfMeasure: "CYL",
      costPrice: 3000.0,
      sellingPrice: 4800.0,
      taxRatePercent: 10.0,
      stockQuantity: 100,
      reorderLevel: 20,
      minStock: 10,
      maxStock: 500,
      reservedStock: 5,
      damagedStock: 1,
      trackBatch: false,
      trackSerial: true,
      active: true,
      memberUids: [OWNER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Super Admin CAN read top-level company registry, but is STRICTLY DENIED reading private products without support grant
  await assertSucceeds(superDb.collection("companies").doc("cmp_v4").get());
  await assertFails(superDb.collection("companies").doc("cmp_v4").collection("products").doc("prd_v4").get());
  await assertFails(superDb.collection("companies").doc("cmp_v4").collection("products").get());

  // Company Owner creates time-bounded support grant and links activeSupportGrantId on company
  const futureExpiry = Date.now() + 3600 * 1000;
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").collection("supportGrants").doc("supg_1").set({
      companyId: "cmp_v4",
      supportAgentUid: SUPER_UID,
      authorizedByUid: OWNER_UID,
      authorizedByName: "V4 Owner",
      reason: "Troubleshoot barcode sync issue",
      status: "ACTIVE",
      grantedAtEpochMs: Date.now() - 1000,
      expiresAtEpochMs: futureExpiry,
      memberUids: [OWNER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").update({
      activeSupportGrantId: "supg_1",
      updatedAt: pastTime(500),
    })
  );

  // Now Super Admin CAN read private products via active time-bounded support grant
  await assertSucceeds(superDb.collection("companies").doc("cmp_v4").collection("products").doc("prd_v4").get());
  await assertSucceeds(superDb.collection("companies").doc("cmp_v4").collection("products").get());

  // Super Admin CANNOT mutate private products even with support grant
  await assertFails(superDb.collection("companies").doc("cmp_v4").collection("products").doc("prd_v4").delete());

  // Owner revokes support grant -> Super Admin access is immediately denied again
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4").collection("supportGrants").doc("supg_1").update({
      status: "REVOKED",
      revokedAtEpochMs: Date.now() - 100,
      updatedAt: pastTime(200),
    })
  );
  await assertFails(superDb.collection("companies").doc("cmp_v4").collection("products").doc("prd_v4").get());
});

test("v4 SaaS: Devices, Subscriptions, Encrypted Backups, Custom Domains, and Non-Destructive Read-Only Expired Mode", async () => {
  const OWNER_UID = "v4b_owner";
  const STAFF_UID = "v4b_staff";
  const members = [OWNER_UID, STAFF_UID];
  const t = pastTime();
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_v4b").set({
      name: "Riyadh Supply Ltd",
      industryType: "DISTRIBUTION",
      ownerId: OWNER_UID,
      memberUids: members,
      status: "ACTIVE",
      subscriptionPlan: "BUSINESS",
      currencyCode: "SAR",
      taxRatePercent: 15.0,
      languageCode: "fa",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER"],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_v4b").collection("members").doc(STAFF_UID).set({
      companyId: "cmp_v4b",
      userId: STAFF_UID,
      displayName: "Warehouse Staff",
      role: "STAFF",
      permissions: ["VIEW", "CREATE", "PRINT"],
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_v4b").collection("products").doc("prd_read").set({
      companyId: "cmp_v4b",
      sku: "RUH-01",
      name: "Preserved Archive Item",
      unitOfMeasure: "BOX",
      costPrice: 10.0,
      sellingPrice: 15.0,
      taxRatePercent: 15.0,
      stockQuantity: 42,
      reorderLevel: 5,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    });
  });

  // Staff registers own device; cannot self-revoke or un-revoke
  await assertSucceeds(
    staffDb.collection("companies").doc("cmp_v4b").collection("devices").doc("dev_staff_1").set({
      companyId: "cmp_v4b",
      deviceId: "dev_staff_1",
      deviceName: "Samsung Galaxy Tab",
      osVersion: "Android 15",
      appVersion: "4.0.0",
      assignedUserUid: STAFF_UID,
      assignedUserName: "Warehouse Staff",
      approvalStatus: "ACTIVE",
      lastSyncEpochMs: Date.now() - 1000,
      pendingQueueCount: 0,
      failedQueueCount: 0,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    staffDb.collection("companies").doc("cmp_v4b").collection("devices").doc("dev_staff_1").update({
      approvalStatus: "REVOKED",
      updatedAt: pastTime(500),
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4b").collection("devices").doc("dev_staff_1").update({
      approvalStatus: "REVOKED",
      updatedAt: pastTime(400),
    })
  );

  // Owner logs AES-256-GCM encrypted backup metadata & custom domain
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4b").collection("backups").doc("bkp_1").set({
      companyId: "cmp_v4b",
      backupLabel: "Nightly Encrypted Vault",
      destination: "GOOGLE_DRIVE_APPDATA",
      scheduleMode: "DAILY",
      sha256Checksum: "a".repeat(64),
      encryptionAlg: "AES-256-GCM",
      sizeBytes: 4096,
      totalRecords: 120,
      status: "UPLOADED",
      createdByUid: OWNER_UID,
      createdByName: "Owner",
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4b").collection("customDomains").doc("dom_1").set({
      companyId: "cmp_v4b",
      hostname: "erp.riyadhsupply.example",
      verificationToken: "stockora-verify=1234567890",
      verificationStatus: "PENDING_DNS",
      tlsStatus: "PENDING_PROVISION",
      primaryDomain: true,
      redirectToPrimary: true,
      configuredByUid: OWNER_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );

  // Mark tenant EXPIRED -> reads & subscription renewal STILL succeed, operational writes are DENIED (non-destructive read-only)
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4b").update({
      status: "EXPIRED",
      updatedAt: pastTime(200),
    })
  );
  await assertSucceeds(staffDb.collection("companies").doc("cmp_v4b").collection("products").doc("prd_read").get());
  await assertFails(
    staffDb.collection("companies").doc("cmp_v4b").collection("products").doc("prd_new").set({
      companyId: "cmp_v4b",
      sku: "RUH-02",
      name: "Blocked Write",
      unitOfMeasure: "PCS",
      costPrice: 5.0,
      sellingPrice: 8.0,
      taxRatePercent: 15.0,
      stockQuantity: 10,
      reorderLevel: 2,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  // Owner CANNOT self-confirm a paid ACTIVE subscription directly from client SDK (anti-tamper protection),
  // but CAN create a pending checkout session and backend/SuperAdmin CAN activate verified plans.
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v4b").collection("subscriptions").doc("current").set({
      companyId: "cmp_v4b",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      status: "ACTIVE",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 86400000 * 365,
      gracePeriodDays: 7,
      autoRenew: true,
      priceAmount: 79.0,
      currencyCode: "AED",
      maxUsers: 500,
      maxBranches: 100,
      maxDevices: 250,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_v4b").collection("checkoutSessions").doc("chk_v4b_1").set({
      companyId: "cmp_v4b",
      requestedByUid: OWNER_UID,
      requestedByName: "Owner",
      billingCycle: "YEARLY",
      planCode: "ENTERPRISE",
      amountAed: 79.0,
      vatAmountAed: 3.76,
      currencyCode: "AED",
      isRecurring: true,
      verificationStatus: "PENDING_VERIFICATION",
      paymentProvider: "STRIPE",
      proposedExpiryEpochMs: Date.now() + 86400000 * 365,
      lifetimeAccess: false,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  const superAdminDb = testEnv.authenticatedContext("v4b_super", { superAdmin: true }).firestore();
  await assertSucceeds(
    superAdminDb.collection("companies").doc("cmp_v4b").collection("subscriptions").doc("current").set({
      companyId: "cmp_v4b",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      status: "ACTIVE",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 86400000 * 365,
      gracePeriodDays: 7,
      autoRenew: true,
      priceAmount: 79.0,
      currencyCode: "AED",
      maxUsers: 500,
      maxBranches: 100,
      maxDevices: 250,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
});

test("v5 Update 3: Admin-only QR creation/retirement, warehouseStock balances, immutable transactions, and Owner view-only across v1/v5", async () => {
  const OWNER_UID = "v5_owner";
  const ADMIN_UID = "v5_admin";
  const STAFF_UID = "v5_staff";
  const members = [OWNER_UID, ADMIN_UID, STAFF_UID];
  const t = pastTime();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_v5").set({
      name: "STOCKORA Global Supply",
      industryType: "WAREHOUSING",
      ownerId: OWNER_UID,
      memberUids: members,
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      companyAddress: "Plot 12, Jebel Ali",
      companyPhone: "+97140001111",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "TRANSFERS", "QR_BARCODE"],
      createdAt: t,
      updatedAt: t,
    });
    const putMember = (uid, role, perms) =>
      db.collection("companies").doc("cmp_v5").collection("members").doc(uid).set({
        companyId: "cmp_v5",
        userId: uid,
        displayName: role,
        role,
        permissions: perms,
        active: true,
        memberUids: members,
        createdAt: t,
        updatedAt: t,
      });
    await putMember(OWNER_UID, "COMPANY_OWNER", ["VIEW"]);
    await putMember(ADMIN_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "MANAGE_INVENTORY", "MANAGE_SETTINGS"]);
    await putMember(STAFF_UID, "STAFF", ["VIEW", "CREATE"]);
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID).firestore();

  // Staff CANNOT create new QR tracked items; Admin CAN
  await assertFails(
    staffDb.collection("companies").doc("cmp_v5").collection("trackedItems").doc("itm_staff_bad").set({
      companyId: "cmp_v5",
      itemId: "ITM-BAD",
      activeQrCode: "QR-BAD",
      qrHistory: [],
      productId: "prd_1",
      status: "AVAILABLE",
      createdByUid: STAFF_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v5").collection("trackedItems").doc("itm_v5").set({
      companyId: "cmp_v5",
      itemId: "ITM-V5",
      activeQrCode: "QR-V5-001",
      qrHistory: [],
      productId: "prd_1",
      status: "AVAILABLE",
      createdByUid: ADMIN_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );

  // Staff CANNOT retire QR item; Admin CAN
  await assertFails(
    staffDb.collection("companies").doc("cmp_v5").collection("trackedItems").doc("itm_v5").update({
      status: "RETIRED",
      updatedAt: pastTime(500),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v5").collection("trackedItems").doc("itm_v5").update({
      status: "RETIRED",
      updatedAt: pastTime(400),
    })
  );

  // Warehouse stock balance update works for Staff with CREATE (transfer) and Admin, denied for view-only Owner
  await assertFails(
    ownerDb.collection("companies").doc("cmp_v5").collection("warehouseStock").doc("wh1_prd1").set({
      companyId: "cmp_v5",
      locationId: "wh1",
      locationCode: "WH-1",
      locationName: "Main Hub",
      productId: "prd1",
      productSku: "SKU-1",
      productName: "Valve",
      quantity: 50,
      memberUids: members,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    staffDb.collection("companies").doc("cmp_v5").collection("warehouseStock").doc("wh1_prd1").set({
      companyId: "cmp_v5",
      locationId: "wh1",
      locationCode: "WH-1",
      locationName: "Main Hub",
      productId: "prd1",
      productSku: "SKU-1",
      productName: "Valve",
      quantity: 50,
      memberUids: members,
      updatedAt: t,
    })
  );

  // Transactions cannot be deleted once recorded
  await assertSucceeds(
    staffDb.collection("companies").doc("cmp_v5").collection("transactions").doc("tx_v5").set({
      companyId: "cmp_v5",
      referenceNo: "TRF-0001",
      txType: "TRANSFER",
      status: "COMPLETED",
      quantity: 5,
      unitPrice: 0,
      taxAmount: 0,
      discountAmount: 0,
      totalAmount: 0,
      paidAmount: 0,
      createdByUid: STAFF_UID,
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(adminDb.collection("companies").doc("cmp_v5").collection("transactions").doc("tx_v5").delete());

  // Enriched AuditLog & Notification creation with targetRoles/category/device fields
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v5").collection("auditLogs").doc("aud_v5").set({
      companyId: "cmp_v5",
      actorUid: ADMIN_UID,
      action: "SMART_TRANSFER",
      entityType: "WarehouseStock",
      entityId: "wh1_prd1",
      summary: "Transferred 5 units",
      previousValue: "55",
      newValue: "50",
      deviceId: "dev_1",
      deviceModel: "Pixel 8",
      transactionRef: "TRF-0001",
      memberUids: members,
      createdAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_v5").collection("notifications").doc("not_v5").set({
      companyId: "cmp_v5",
      title: "Low Stock Alert",
      message: "Valve reached reorder threshold",
      severity: "WARNING",
      markedRead: false,
      targetRoles: ["COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"],
      category: "LOW_STOCK",
      memberUids: members,
      createdAt: t,
      updatedAt: t,
    })
  );
});

test("UAE Launch Pricing: single-use 30-day trial, server-verified billing, 5Y/7Y/Lifetime no-auto-renew, and immutable invoices", async () => {
  const NEW_USER_UID = "uae_new_user_1";
  const SUPER_UID = "uae_super_admin";
  const t = pastTime();
  const userDb = testEnv.authenticatedContext(NEW_USER_UID).firestore();
  const superDb = testEnv.authenticatedContext(SUPER_UID, { superAdmin: true }).firestore();

  // 1. New customer creates profile and first workspace on 30-day free trial
  await assertSucceeds(
    userDb.collection("userProfiles").doc(NEW_USER_UID).set({
      userId: NEW_USER_UID,
      displayName: "Emirates Merchant",
      languageCode: "en",
      themeMode: "LIGHT",
      freeTrialUsed: false,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    userDb.collection("companies").doc("cmp_uae_1").set({
      name: "Dubai Oasis Trading LLC",
      industryType: "RETAIL",
      ownerId: NEW_USER_UID,
      memberUids: [NEW_USER_UID],
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      subscriptionExpiresAtEpochMs: Date.now() + 86400000 * 30,
      lifetimeAccess: false,
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["PRODUCT_MASTER", "QR_BARCODE", "INVENTORY", "SALES", "PURCHASES", "CUSTOMERS", "REPORTS"],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    userDb.collection("companies").doc("cmp_uae_1").collection("subscriptions").doc("current").set({
      companyId: "cmp_uae_1",
      planCode: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      status: "TRIAL",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 86400000 * 30,
      gracePeriodDays: 7,
      autoRenew: false,
      lifetimeAccess: false,
      oneTimePayment: true,
      priceAmount: 0.0,
      currencyCode: "AED",
      verificationStatus: "TRIAL",
      maxUsers: 50,
      maxBranches: 15,
      maxDevices: 25,
      maxStorageMb: 10240,
      renewalReminderSent: false,
      memberUids: [NEW_USER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    userDb.collection("companies").doc("cmp_uae_1").collection("subscriptionInvoices").doc("inv_trial_30d").set({
      companyId: "cmp_uae_1",
      companyName: "Dubai Oasis Trading LLC",
      invoiceNumber: "INV-TRIAL-UAE001",
      planCode: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      planTitle: "STOCKORA UAE 30-Day Free Trial",
      subtotalAed: 0.0,
      vatRatePercent: 5.0,
      vatAmountAed: 0.0,
      totalAed: 0.0,
      currencyCode: "AED",
      paymentType: "TRIAL_30D",
      verificationStatus: "TRIAL",
      paymentProvider: "STOCKORA_TRIAL",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: Date.now() + 86400000 * 30,
      lifetimeAccess: false,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning", "Inventory Management", "Sales and Purchase Management", "Customer Management", "Business Reports"],
      memberUids: [NEW_USER_UID],
      createdAt: t,
    })
  );
  // Lock trial as used on user profile
  await assertSucceeds(
    userDb.collection("userProfiles").doc(NEW_USER_UID).update({
      freeTrialUsed: true,
      freeTrialCompanyId: "cmp_uae_1",
      freeTrialUsedAtEpochMs: Date.now() - 500,
      updatedAt: pastTime(400),
    })
  );

  // 2. User CANNOT reset freeTrialUsed back to false or claim a second TRIAL workspace
  await assertFails(
    userDb.collection("userProfiles").doc(NEW_USER_UID).update({
      freeTrialUsed: false,
      updatedAt: pastTime(300),
    })
  );
  await assertFails(
    userDb.collection("companies").doc("cmp_uae_2").set({
      name: "Second Store Trial Cheat",
      industryType: "RETAIL",
      ownerId: NEW_USER_UID,
      memberUids: [NEW_USER_UID],
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["PRODUCT_MASTER"],
      createdAt: t,
      updatedAt: t,
    })
  );
  // Creating 2nd workspace as EXPIRED (requiring verified payment) succeeds
  await assertSucceeds(
    userDb.collection("companies").doc("cmp_uae_2").set({
      name: "Second Store Pending Activation",
      industryType: "RETAIL",
      ownerId: NEW_USER_UID,
      memberUids: [NEW_USER_UID],
      status: "EXPIRED",
      subscriptionPlan: "ENTERPRISE",
      billingCycle: "MONTHLY",
      lifetimeAccess: false,
      currencyCode: "AED",
      taxRatePercent: 5.0,
      languageCode: "en",
      enabledModules: ["PRODUCT_MASTER"],
      createdAt: t,
      updatedAt: t,
    })
  );

  // 3. Client CANNOT spoof payment verification on checkoutSessions or write paid ACTIVE status
  await assertSucceeds(
    userDb.collection("companies").doc("cmp_uae_1").collection("checkoutSessions").doc("chk_life_1").set({
      companyId: "cmp_uae_1",
      requestedByUid: NEW_USER_UID,
      requestedByName: "Emirates Merchant",
      billingCycle: "LIFETIME",
      planCode: "ENTERPRISE",
      amountAed: 499.0,
      vatAmountAed: 23.76,
      currencyCode: "AED",
      isRecurring: false,
      verificationStatus: "PENDING_VERIFICATION",
      paymentProvider: "STRIPE",
      proposedExpiryEpochMs: 0,
      lifetimeAccess: true,
      memberUids: [NEW_USER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    userDb.collection("companies").doc("cmp_uae_1").collection("checkoutSessions").doc("chk_life_1").update({
      verificationStatus: "VERIFIED",
      paymentReference: "fake_client_tx",
      updatedAt: pastTime(200),
    })
  );
  await assertFails(
    userDb.collection("companies").doc("cmp_uae_1").update({
      status: "ACTIVE",
      billingCycle: "LIFETIME",
      lifetimeAccess: true,
      updatedAt: pastTime(200),
    })
  );
  await assertFails(
    userDb.collection("companies").doc("cmp_uae_1").collection("subscriptionInvoices").doc("inv_fake_paid").set({
      companyId: "cmp_uae_1",
      companyName: "Dubai Oasis Trading LLC",
      invoiceNumber: "INV-FAKE",
      planCode: "ENTERPRISE",
      billingCycle: "LIFETIME",
      planTitle: "Fake Lifetime",
      subtotalAed: 475.24,
      vatRatePercent: 5.0,
      vatAmountAed: 23.76,
      totalAed: 499.0,
      currencyCode: "AED",
      paymentType: "ONE_TIME",
      verificationStatus: "VERIFIED",
      paymentProvider: "STRIPE",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: 0,
      lifetimeAccess: true,
      includedFeatures: ["Manual Stock Entry"],
      memberUids: [NEW_USER_UID],
      createdAt: t,
    })
  );

  // 4. Verified backend/SuperAdmin rejects invalid autoRenew on 5Y/7Y or non-zero expiry on Lifetime
  await assertFails(
    superDb.collection("companies").doc("cmp_uae_1").collection("subscriptions").doc("current").set({
      companyId: "cmp_uae_1",
      planCode: "ENTERPRISE",
      billingCycle: "FIVE_YEAR",
      status: "ACTIVE",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 86400000 * 1825,
      gracePeriodDays: 7,
      autoRenew: true, // invalid: 5Y must not auto-renew
      lifetimeAccess: false,
      oneTimePayment: true,
      priceAmount: 249.0,
      currencyCode: "AED",
      maxUsers: 9999,
      maxBranches: 999,
      maxDevices: 999,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids: [NEW_USER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    superDb.collection("companies").doc("cmp_uae_1").collection("subscriptions").doc("current").set({
      companyId: "cmp_uae_1",
      planCode: "ENTERPRISE",
      billingCycle: "LIFETIME",
      status: "ACTIVE",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 86400000 * 365, // invalid: Lifetime must NOT expire
      gracePeriodDays: 7,
      autoRenew: false,
      lifetimeAccess: true,
      oneTimePayment: true,
      priceAmount: 499.0,
      currencyCode: "AED",
      maxUsers: 9999,
      maxBranches: 999,
      maxDevices: 999,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids: [NEW_USER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );

  // 5. Verified backend/SuperAdmin CAN activate non-expiring Lifetime (AED 499) + immutable invoice
  await assertSucceeds(
    superDb.collection("companies").doc("cmp_uae_1").collection("subscriptions").doc("current").set({
      companyId: "cmp_uae_1",
      planCode: "ENTERPRISE",
      billingCycle: "LIFETIME",
      status: "ACTIVE",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: 0,
      gracePeriodDays: 7,
      autoRenew: false,
      lifetimeAccess: true,
      oneTimePayment: true,
      priceAmount: 499.0,
      currencyCode: "AED",
      verificationStatus: "VERIFIED",
      paymentReference: "pi_verified_lifetime_001",
      invoiceNumber: "INV-LIFE-001",
      maxUsers: 9999,
      maxBranches: 999,
      maxDevices: 999,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids: [NEW_USER_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    superDb.collection("companies").doc("cmp_uae_1").collection("subscriptionInvoices").doc("inv_life_001").set({
      companyId: "cmp_uae_1",
      companyName: "Dubai Oasis Trading LLC",
      invoiceNumber: "INV-LIFE-001",
      planCode: "ENTERPRISE",
      billingCycle: "LIFETIME",
      planTitle: "STOCKORA UAE Lifetime",
      subtotalAed: 475.24,
      vatRatePercent: 5.0,
      vatAmountAed: 23.76,
      totalAed: 499.0,
      currencyCode: "AED",
      paymentType: "ONE_TIME",
      verificationStatus: "VERIFIED",
      paymentProvider: "STRIPE",
      paymentReference: "pi_verified_lifetime_001",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: 0,
      lifetimeAccess: true,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning", "Inventory Management", "Sales and Purchase Management", "Customer Management", "Business Reports"],
      memberUids: [NEW_USER_UID],
      createdAt: t,
    })
  );
  // Invoices are immutable
  await assertFails(
    userDb.collection("companies").doc("cmp_uae_1").collection("subscriptionInvoices").doc("inv_life_001").delete()
  );
  await assertFails(
    superDb.collection("companies").doc("cmp_uae_1").collection("subscriptionInvoices").doc("inv_life_001").update({ totalAed: 1.0 })
  );
});




