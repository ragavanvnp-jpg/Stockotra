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

test("Global SaaS Phase 3: International company metadata, onboarding flow, and Web Portal CRUD comply with security rules", async () => {
  const INTL_UID = "intl_founder_1";
  const OTHER_UID = "intl_intruder_2";
  const intlDb = testEnv.authenticatedContext(INTL_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const t = pastTime();

  // 1. User registers profile and rejects invalid countryCode length
  await assertSucceeds(
    intlDb.collection("userProfiles").doc(INTL_UID).set({
      userId: INTL_UID,
      displayName: "Aarav Mehta",
      email: "aarav@horizon.in",
      languageCode: "hi",
      themeMode: "DARK",
      dashboardWidgets: ["KPI_OVERVIEW", "STOCK_ALERTS"],
      freeTrialUsed: false,
      createdAt: t,
      updatedAt: t,
    })
  );

  await assertFails(
    intlDb.collection("companies").doc("cmp_bad_cc").set({
      name: "Bad Country Co",
      industryType: "RETAIL",
      ownerId: INTL_UID,
      memberUids: [INTL_UID],
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      countryCode: "X",
      currencyCode: "INR",
      taxRatePercent: 18.0,
      languageCode: "hi",
      enabledModules: ["PRODUCT_MASTER"],
      createdAt: t,
      updatedAt: t,
    })
  );

  // 2. Onboarding creates company + admin member + default locations + category + trial sub + invoice
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").set({
      name: "Horizon Exports Pvt Ltd",
      industryType: "GENERAL_TRADING",
      ownerId: INTL_UID,
      memberUids: [INTL_UID],
      status: "TRIAL",
      subscriptionPlan: "FREE_TRIAL",
      countryCode: "IN",
      regionCode: "Maharashtra",
      timeZoneId: "Asia/Kolkata",
      taxRuleCode: "INDIA_GST_18",
      currencyCode: "INR",
      taxRatePercent: 18.0,
      dateFormat: "dd/MM/yyyy",
      languageCode: "hi",
      primaryColorHex: "#5367D9",
      enabledModules: ["PRODUCT_MASTER", "INVENTORY", "WAREHOUSES", "SALES", "PURCHASES", "SUPPLIERS", "CUSTOMERS", "REPORTS"],
      billingCycle: "TRIAL_30D",
      lifetimeAccess: false,
      subscriptionExpiresAtEpochMs: Date.now() + 30 * 86400000,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("members").doc(INTL_UID).set({
      companyId: "cmp_intl_in",
      userId: INTL_UID,
      email: "aarav@horizon.in",
      displayName: "Aarav Mehta",
      role: "COMPANY_ADMIN",
      permissions: ["VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "EXPORT", "PRINT", "CONFIGURE", "MANAGE_USERS", "MANAGE_SETTINGS", "MANAGE_INVENTORY"],
      active: true,
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("locations").doc("loc_wh").set({
      companyId: "cmp_intl_in",
      code: "WH-01",
      name: "Main Warehouse",
      locationType: "WAREHOUSE",
      active: true,
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("categories").doc("cat_default").set({
      companyId: "cmp_intl_in",
      name: "General Merchandise",
      description: "Default product group",
      colorHex: "#5367D9",
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("subscriptions").doc("current").set({
      companyId: "cmp_intl_in",
      planCode: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      status: "TRIAL",
      startEpochMs: Date.now() - 1000,
      expiryEpochMs: Date.now() + 30 * 86400000,
      gracePeriodDays: 7,
      autoRenew: false,
      lifetimeAccess: false,
      oneTimePayment: true,
      priceAmount: 0,
      currencyCode: "AED",
      paymentProvider: "STOCKORA_TRIAL",
      verificationStatus: "TRIAL",
      maxUsers: 50,
      maxBranches: 15,
      maxDevices: 25,
      maxStorageMb: 10240,
      renewalReminderSent: false,
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("subscriptionInvoices").doc("inv_trial_30d").set({
      companyId: "cmp_intl_in",
      companyName: "Horizon Exports Pvt Ltd",
      invoiceNumber: "INV-TRIAL-IN001",
      planCode: "FREE_TRIAL",
      billingCycle: "TRIAL_30D",
      planTitle: "STOCKORA 30-Day Free Trial",
      subtotalAed: 0,
      vatRatePercent: 18,
      vatAmountAed: 0,
      totalAed: 0,
      currencyCode: "AED",
      paymentType: "TRIAL_30D",
      verificationStatus: "TRIAL",
      paymentProvider: "STOCKORA_TRIAL",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: Date.now() + 30 * 86400000,
      lifetimeAccess: false,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning"],
      memberUids: [INTL_UID],
      createdAt: t,
    })
  );

  // 3. Regional settings update & Web Portal inventory/purchase/sales CRUD succeed while cross-tenant user fails
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").update({
      countryCode: "GB",
      regionCode: "London",
      timeZoneId: "Europe/London",
      taxRuleCode: "UK_VAT_20",
      currencyCode: "GBP",
      taxRatePercent: 20,
      languageCode: "en",
      updatedAt: pastTime(500),
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("locations").doc("loc_web_1").set({
      companyId: "cmp_intl_in",
      code: "WH-02",
      name: "Manchester Hub",
      locationType: "WAREHOUSE",
      active: true,
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("products").doc("prd_web_1").set({
      companyId: "cmp_intl_in",
      sku: "UK-500",
      name: "Industrial Valve",
      categoryName: "General Merchandise",
      unitOfMeasure: "PCS",
      costPrice: 40,
      sellingPrice: 75,
      taxRatePercent: 20,
      stockQuantity: 100,
      reorderLevel: 10,
      warehouseId: "loc_wh",
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("stockMovements").doc("mov_web_1").set({
      companyId: "cmp_intl_in",
      movementType: "MANUAL_ADJUSTMENT",
      productId: "prd_web_1",
      productSku: "UK-500",
      productName: "Industrial Valve",
      qtyIn: 10,
      qtyOut: 0,
      previousStock: 100,
      newStock: 110,
      unitCost: 40,
      fromLocationId: "loc_wh",
      referenceType: "ADJUSTMENT",
      referenceId: "MOV-001",
      referenceNo: "MOV-001",
      idempotencyKey: "idem_web_1",
      createdByUid: INTL_UID,
      memberUids: [INTL_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("salesOrders").doc("so_web_1").set({
      companyId: "cmp_intl_in",
      docNumber: "INV-0001",
      docType: "SALES_INVOICE",
      customerName: "Walk-In Customer",
      paymentMethod: "CARD",
      paymentTermsDays: 0,
      issueEpochMs: Date.now() - 1000,
      dueEpochMs: Date.now() + 86400000,
      subtotal: 75,
      discountTotal: 0,
      taxableAmount: 75,
      vatPercent: 20,
      vatAmount: 15,
      grandTotal: 90,
      paidAmount: 90,
      paymentStatus: "PAID",
      stockDeducted: true,
      items: [{ productId: "prd_web_1", productSku: "UK-500", productName: "Industrial Valve", quantity: 1, unitPrice: 75, discountAmount: 0, vatPercent: 20, vatAmount: 15, lineTotal: 90 }],
      createdByUid: INTL_UID,
      createdByName: "Aarav Mehta",
      memberUids: [INTL_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    intlDb.collection("companies").doc("cmp_intl_in").collection("payments").doc("pay_web_1").set({
      companyId: "cmp_intl_in",
      receiptNumber: "RCP-0001",
      entryKind: "RECEIPT",
      method: "CARD",
      customerName: "Walk-In Customer",
      salesOrderId: "so_web_1",
      salesDocNumber: "INV-0001",
      amount: 90,
      paymentEpochMs: Date.now() - 500,
      createdByUid: INTL_UID,
      memberUids: [INTL_UID],
      createdAt: t,
    })
  );
  await assertFails(otherDb.collection("companies").doc("cmp_intl_in").get());
  await assertFails(otherDb.collection("companies").doc("cmp_intl_in").collection("products").doc("prd_web_1").get());
});

test("Phase 4 International SaaS Billing: multi-currency catalog/tax config, INR/GBP/USD checkout & GST/VAT invoices, credit notes, and paymentHistory immutability", async () => {
  const ADMIN_UID = "p4_in_admin";
  const OTHER_UID = "p4_outsider";
  const SA_UID = "p4_super_admin";
  const t = pastTime();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(SA_UID).set({ role: "SUPER_ADMIN", createdAt: t });
    await db.collection("companies").doc("cmp_p4_in").set({
      name: "Bharat Distributors Pvt Ltd",
      industryType: "WHOLESALE",
      ownerId: ADMIN_UID,
      memberUids: [ADMIN_UID],
      status: "EXPIRED",
      subscriptionPlan: "ENTERPRISE",
      countryCode: "IN",
      regionCode: "Maharashtra",
      timeZoneId: "Asia/Kolkata",
      taxRuleCode: "INDIA_GST_18",
      currencyCode: "INR",
      taxRatePercent: 18.0,
      languageCode: "en",
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_p4_in").collection("members").doc(ADMIN_UID).set({
      companyId: "cmp_p4_in",
      userId: ADMIN_UID,
      displayName: "Vikram",
      role: "COMPANY_ADMIN",
      permissions: ["VIEW", "CREATE", "EDIT", "CONFIGURE"],
      active: true,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const saDb = testEnv.authenticatedContext(SA_UID, { superAdmin: true }).firestore();

  // 1. Only Super Admin can configure platform billing catalog & tax rules; anyone signed-in or web visitor can read public catalog/tax/gateways
  await assertFails(
    adminDb.collection("platformConfig").doc("billingCatalog").set({
      defaultCountryCode: "AE",
      countries: { IN: { currencyCode: "INR", plans: { MONTHLY: 199 } } },
    })
  );
  await assertSucceeds(
    saDb.collection("platformConfig").doc("billingCatalog").set({
      defaultCountryCode: "AE",
      countries: {
        IN: {
          currencyCode: "INR",
          trialDays: 30,
          gracePeriodDays: 7,
          recurringEnabled: true,
          reminderDaysBefore: 7,
          plans: { MONTHLY: 199, YEARLY: 1799, FIVE_YEAR: 5499, SEVEN_YEAR: 7499, LIFETIME: 9999 },
          promos: [{ code: "FESTIVAL20", discountPercent: 20, active: true }],
        },
      },
      updatedAt: t,
    })
  );
  await assertSucceeds(
    saDb.collection("platformConfig").doc("taxRules").set({
      countries: {
        IN: {
          taxRuleCode: "INDIA_GST_18",
          taxLabel: "India GST (18% • CGST + SGST)",
          ratePercent: 18,
          taxInclusive: true,
          components: [{ name: "CGST", ratePercent: 9 }, { name: "SGST", ratePercent: 9 }],
        },
      },
      updatedAt: t,
    })
  );
  await assertSucceeds(otherDb.collection("platformConfig").doc("billingCatalog").get());
  await assertSucceeds(otherDb.collection("platformConfig").doc("taxRules").get());
  await assertFails(otherDb.collection("platformConfig").doc("secretInternalConfig").get());

  // 2. Multi-currency (INR) checkout session can be created by company admin, and price/currency cannot be tampered afterwards
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p4_in").collection("checkoutSessions").doc("chk_in_1").set({
      companyId: "cmp_p4_in",
      requestedByUid: ADMIN_UID,
      requestedByName: "Vikram",
      countryCode: "IN",
      billingCycle: "YEARLY",
      planCode: "ENTERPRISE",
      amountAed: 1799,
      vatAmountAed: 274.42,
      amount: 1799,
      taxAmount: 274.42,
      currencyCode: "INR",
      taxRuleCode: "INDIA_GST_18",
      taxLabel: "India GST (18% • CGST + SGST)",
      taxRatePercent: 18,
      isRecurring: true,
      verificationStatus: "PENDING_VERIFICATION",
      paymentProvider: "RAZORPAY",
      proposedExpiryEpochMs: Date.now() + 365 * 86400000,
      lifetimeAccess: false,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    adminDb.collection("companies").doc("cmp_p4_in").collection("checkoutSessions").doc("chk_in_1").update({
      currencyCode: "USD",
      amount: 1,
      updatedAt: pastTime(500),
    })
  );
  // Fake client verification must still fail
  await assertFails(
    adminDb.collection("companies").doc("cmp_p4_in").collection("checkoutSessions").doc("chk_in_1").update({
      verificationStatus: "VERIFIED",
      updatedAt: pastTime(500),
    })
  );

  // 3. Verified server/SuperAdmin INR Tax Invoice with CGST+SGST & Credit Note refund invoice; member cannot spoof paid invoice or mutate/delete
  await assertFails(
    adminDb.collection("companies").doc("cmp_p4_in").collection("subscriptionInvoices").doc("inv_fake").set({
      companyId: "cmp_p4_in",
      companyName: "Bharat Distributors Pvt Ltd",
      invoiceNumber: "INV-FAKE",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      planTitle: "Yearly",
      subtotalAmount: 1524.58,
      taxAmount: 274.42,
      totalAmount: 1799,
      vatRatePercent: 18,
      currencyCode: "INR",
      paymentType: "RECURRING",
      verificationStatus: "VERIFIED",
      paymentProvider: "RAZORPAY",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: Date.now() + 365 * 86400000,
      lifetimeAccess: false,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning"],
      memberUids: [ADMIN_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(
    saDb.collection("companies").doc("cmp_p4_in").collection("subscriptionInvoices").doc("inv_in_1").set({
      companyId: "cmp_p4_in",
      companyName: "Bharat Distributors Pvt Ltd",
      countryCode: "IN",
      invoiceNumber: "INV-IN-001",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      planTitle: "STOCKORA Yearly Plan",
      taxRuleCode: "INDIA_GST_18",
      taxLabel: "India GST (18% • CGST + SGST)",
      taxInclusive: true,
      taxComponents: [
        { name: "CGST", ratePercent: 9, amount: 137.21 },
        { name: "SGST", ratePercent: 9, amount: 137.21 },
      ],
      subtotalAed: 1524.58,
      vatRatePercent: 18,
      vatAmountAed: 274.42,
      totalAed: 1799,
      subtotalAmount: 1524.58,
      taxAmount: 274.42,
      totalAmount: 1799,
      currencyCode: "INR",
      paymentType: "RECURRING",
      verificationStatus: "VERIFIED",
      paymentProvider: "RAZORPAY",
      paymentReference: "rzp_pay_123456",
      issuedAtEpochMs: Date.now() - 500,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: Date.now() + 365 * 86400000,
      lifetimeAccess: false,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning"],
      memberUids: [ADMIN_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(
    saDb.collection("companies").doc("cmp_p4_in").collection("subscriptionInvoices").doc("cn_in_1").set({
      companyId: "cmp_p4_in",
      companyName: "Bharat Distributors Pvt Ltd",
      countryCode: "IN",
      invoiceNumber: "CN-IN-001",
      relatedInvoiceId: "inv_in_1",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      planTitle: "REFUND CREDIT NOTE - Yearly",
      taxRuleCode: "INDIA_GST_18",
      taxLabel: "India GST (18% • CGST + SGST)",
      vatRatePercent: 18,
      subtotalAmount: 1524.58,
      taxAmount: 274.42,
      totalAmount: 1799,
      currencyCode: "INR",
      paymentType: "CREDIT_NOTE",
      verificationStatus: "REFUNDED",
      paymentProvider: "RAZORPAY",
      paymentReference: "rfnd_123456",
      issuedAtEpochMs: Date.now() - 200,
      periodStartEpochMs: Date.now() - 500,
      periodExpiryEpochMs: Date.now() - 200,
      lifetimeAccess: false,
      includedFeatures: ["Manual Stock Entry", "QR Code Scanning"],
      memberUids: [ADMIN_UID],
      createdAt: t,
    })
  );
  await assertFails(
    saDb.collection("companies").doc("cmp_p4_in").collection("subscriptionInvoices").doc("inv_in_1").update({
      totalAmount: 1,
    })
  );
  await assertFails(
    saDb.collection("companies").doc("cmp_p4_in").collection("subscriptionInvoices").doc("inv_in_1").delete()
  );

  // 4. paymentHistory immutable ledger: member reads, client cannot forge/delete, outsider blocked
  await assertFails(
    adminDb.collection("companies").doc("cmp_p4_in").collection("paymentHistory").doc("ph_forged").set({
      companyId: "cmp_p4_in",
      eventType: "PAYMENT_VERIFIED",
      billingCycle: "YEARLY",
      paymentProvider: "RAZORPAY",
      status: "VERIFIED",
      currencyCode: "INR",
      amount: 1799,
      recordedAtEpochMs: Date.now() - 200,
      memberUids: [ADMIN_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(
    saDb.collection("companies").doc("cmp_p4_in").collection("paymentHistory").doc("ph_1").set({
      companyId: "cmp_p4_in",
      eventType: "PAYMENT_VERIFIED",
      billingCycle: "YEARLY",
      paymentProvider: "RAZORPAY",
      status: "VERIFIED",
      currencyCode: "INR",
      amount: 1799,
      invoiceNumber: "INV-IN-001",
      recordedAtEpochMs: Date.now() - 200,
      memberUids: [ADMIN_UID],
      createdAt: t,
    })
  );
  await assertSucceeds(adminDb.collection("companies").doc("cmp_p4_in").collection("paymentHistory").doc("ph_1").get());
  await assertFails(otherDb.collection("companies").doc("cmp_p4_in").collection("paymentHistory").doc("ph_1").get());
  await assertFails(saDb.collection("companies").doc("cmp_p4_in").collection("paymentHistory").doc("ph_1").delete());
});

test("Phase 5 Cloud & Security: rate limits locked, immutable audit logs, and custom domain self-verification blocked", async () => {
  const ADMIN_UID = "admin_p5";
  const OTHER_UID = "other_p5";
  const SA_UID = "sa_p5";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const t = pastTime(100);
    await db.collection("admins").doc(SA_UID).set({ role: "SUPER_ADMIN", createdAt: t });
    await db.collection("companies").doc("cmp_p5").set({
      name: "Secure Tenant LLC",
      industryType: "RETAIL",
      ownerId: ADMIN_UID,
      memberUids: [ADMIN_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5,
      languageCode: "ar",
      enabledModules: ["INVENTORY"],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_p5").collection("members").doc(ADMIN_UID).set({
      companyId: "cmp_p5",
      userId: ADMIN_UID,
      displayName: "Admin P5",
      role: "COMPANY_ADMIN",
      permissions: ["VIEW", "CREATE", "EDIT", "MANAGE_SETTINGS"],
      active: true,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("_securityRateLimits").doc("rl_1").set({ scope: "staffPinLogin", count: 5, windowStartMs: Date.now() });
    await db.collection("_securityAuditLogs").doc("secaud_1").set({
      companyId: "cmp_p5",
      action: "TEST_AUDIT",
      outcome: "DENIED",
      severity: "WARNING",
      recordedAtEpochMs: Date.now(),
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const saDb = testEnv.authenticatedContext(SA_UID, { superAdmin: true }).firestore();
  const t = pastTime(100);

  // Rate limits are strictly server-only (blocked even for Super Admin clients)
  await assertFails(adminDb.collection("_securityRateLimits").doc("rl_1").get());
  await assertFails(saDb.collection("_securityRateLimits").doc("rl_1").get());
  await assertFails(saDb.collection("_securityRateLimits").doc("rl_fake").set({ count: 0 }));

  // _securityAuditLogs readable by Super Admin only, completely immutable from clients
  await assertSucceeds(saDb.collection("_securityAuditLogs").doc("secaud_1").get());
  await assertFails(adminDb.collection("_securityAuditLogs").doc("secaud_1").get());
  await assertFails(otherDb.collection("_securityAuditLogs").doc("secaud_1").get());
  await assertFails(saDb.collection("_securityAuditLogs").doc("secaud_fake").set({ action: "FORGED" }));
  await assertFails(saDb.collection("_securityAuditLogs").doc("secaud_1").delete());

  // Admin CANNOT self-verify custom domain (VERIFIED / ACTIVE blocked from client SDK); PENDING_DNS allowed
  await assertFails(
    adminDb.collection("companies").doc("cmp_p5").collection("customDomains").doc("dom_forged").set({
      companyId: "cmp_p5",
      hostname: "erp.forged.example",
      verificationToken: "stockora-verify=abc12345",
      verificationStatus: "VERIFIED",
      tlsStatus: "ACTIVE",
      primaryDomain: true,
      redirectToPrimary: true,
      configuredByUid: ADMIN_UID,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p5").collection("customDomains").doc("dom_pending").set({
      companyId: "cmp_p5",
      hostname: "erp.riyadh-secure.example",
      verificationToken: "stockora-verify=abc12345",
      verificationStatus: "PENDING_DNS",
      tlsStatus: "PENDING_PROVISION",
      primaryDomain: true,
      redirectToPrimary: true,
      configuredByUid: ADMIN_UID,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  // Admin cannot update pending domain to VERIFIED either
  await assertFails(
    adminDb.collection("companies").doc("cmp_p5").collection("customDomains").doc("dom_pending").update({
      verificationStatus: "VERIFIED",
      tlsStatus: "ACTIVE",
      updatedAt: pastTime(50),
    })
  );
});

test("Phase 6 Super Admin Privacy: zero automatic ledger access, bounded Support Grant elevation, and immediate revoke lock", async () => {
  const ADMIN_UID = "admin_p6";
  const SA_UID = "sa_p6";
  const OTHER_UID = "other_p6";
  const t = pastTime(100);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(SA_UID).set({ role: "SUPER_ADMIN", createdAt: t });
    await db.collection("companies").doc("cmp_p6").set({
      name: "Emirates Alpha Logistics",
      industryType: "DISTRIBUTION",
      ownerId: ADMIN_UID,
      memberUids: [ADMIN_UID],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      billingCycle: "YEARLY",
      countryCode: "AE",
      currencyCode: "AED",
      taxRatePercent: 5,
      languageCode: "en",
      enabledModules: ["INVENTORY", "SALES", "PURCHASES"],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_p6").collection("members").doc(ADMIN_UID).set({
      companyId: "cmp_p6",
      userId: ADMIN_UID,
      displayName: "Admin P6",
      role: "COMPANY_ADMIN",
      permissions: ["VIEW", "CREATE", "EDIT", "MANAGE_SETTINGS"],
      active: true,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_p6").collection("products").doc("prod_p6").set({
      companyId: "cmp_p6",
      sku: "SKU-CONFIDENTIAL",
      name: "Private Ledger Product",
      unitOfMeasure: "PCS",
      stockQuantity: 40,
      reorderLevel: 5,
      costPrice: 50,
      sellingPrice: 80,
      vatPercent: 5,
      active: true,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_p6").collection("subscriptions").doc("current").set({
      companyId: "cmp_p6",
      planCode: "ENTERPRISE",
      billingCycle: "YEARLY",
      status: "ACTIVE",
      startEpochMs: Date.now() - 86400000,
      expiryEpochMs: Date.now() + 86400000 * 364,
      gracePeriodDays: 7,
      autoRenew: true,
      priceAmount: 79,
      currencyCode: "AED",
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const saDb = testEnv.authenticatedContext(SA_UID, { superAdmin: true }).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // Super Admin CAN read company registry & subscription metadata, CANNOT read private ledgers
  await assertSucceeds(saDb.collection("companies").doc("cmp_p6").get());
  await assertSucceeds(saDb.collection("companies").doc("cmp_p6").collection("subscriptions").doc("current").get());
  await assertFails(saDb.collection("companies").doc("cmp_p6").collection("products").doc("prod_p6").get());

  // Super Admin CANNOT self-issue a support grant or write platformTelemetry directly
  await assertFails(
    saDb.collection("companies").doc("cmp_p6").collection("supportGrants").doc("grant_forged").set({
      companyId: "cmp_p6",
      supportAgentUid: SA_UID,
      authorizedByUid: SA_UID,
      authorizedByName: "Forged Agent",
      reason: "Self elevation",
      status: "ACTIVE",
      grantedAtEpochMs: Date.now() - 1000,
      expiresAtEpochMs: Date.now() + 3600000,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(saDb.collection("platformTelemetry").doc("global").set({ totalCompanies: 999 }));

  // Customer Admin explicitly approves time-bounded SupportAccessGrant -> Super Admin CAN now read ledger
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p6").collection("supportGrants").doc("grant_p6").set({
      companyId: "cmp_p6",
      supportAgentUid: SA_UID,
      authorizedByUid: ADMIN_UID,
      authorizedByName: "Admin P6",
      reason: "Verify inventory discrepancy with support",
      status: "ACTIVE",
      grantedAtEpochMs: Date.now() - 1000,
      expiresAtEpochMs: Date.now() + 3600000,
      memberUids: [ADMIN_UID],
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p6").update({
      activeSupportGrantId: "grant_p6",
      updatedAt: pastTime(50),
    })
  );
  await assertSucceeds(saDb.collection("companies").doc("cmp_p6").collection("products").doc("prod_p6").get());
  await assertFails(otherDb.collection("companies").doc("cmp_p6").collection("products").doc("prod_p6").get());

  // Customer Admin revokes the grant -> Super Admin access is immediately revoked
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p6").collection("supportGrants").doc("grant_p6").update({
      status: "REVOKED",
      revokedAtEpochMs: Date.now(),
      updatedAt: pastTime(20),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_p6").update({
      activeSupportGrantId: "",
      updatedAt: pastTime(10),
    })
  );
  await assertFails(saDb.collection("companies").doc("cmp_p6").collection("products").doc("prod_p6").get());
});

test("Phase 6 Custom Domains: CNAME/TXT boolean spoofing blocked and cross-tenant isolation enforced", async () => {
  const ADMIN_A = "dom_admin_a";
  const ADMIN_B = "dom_admin_b";
  const t = pastTime(100);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    for (const [cid, uid] of [["cmp_dom_a", ADMIN_A], ["cmp_dom_b", ADMIN_B]]) {
      await db.collection("companies").doc(cid).set({
        name: `Company ${cid}`,
        industryType: "RETAIL",
        ownerId: uid,
        memberUids: [uid],
        status: "ACTIVE",
        subscriptionPlan: "ENTERPRISE",
        currencyCode: "USD",
        taxRatePercent: 8.25,
        languageCode: "en",
        enabledModules: ["INVENTORY"],
        createdAt: t,
        updatedAt: t,
      });
      await db.collection("companies").doc(cid).collection("members").doc(uid).set({
        companyId: cid,
        userId: uid,
        displayName: uid,
        role: "COMPANY_ADMIN",
        permissions: ["VIEW", "CREATE", "EDIT", "MANAGE_SETTINGS"],
        active: true,
        memberUids: [uid],
        createdAt: t,
        updatedAt: t,
      });
    }
  });

  const dbA = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbB = testEnv.authenticatedContext(ADMIN_B).firestore();

  // Client CANNOT set cnameVerified: true or txtVerified: true directly
  await assertFails(
    dbA.collection("companies").doc("cmp_dom_a").collection("customDomains").doc("dom_spoof").set({
      companyId: "cmp_dom_a",
      hostname: "erp.tenant-a.example",
      verificationToken: "stockora-verify=11223344",
      verificationStatus: "PENDING_DNS",
      tlsStatus: "PENDING_PROVISION",
      cnameVerified: true,
      txtVerified: true,
      primaryDomain: true,
      redirectToPrimary: true,
      configuredByUid: ADMIN_A,
      memberUids: [ADMIN_A],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Valid PENDING_DNS creation succeeds
  await assertSucceeds(
    dbA.collection("companies").doc("cmp_dom_a").collection("customDomains").doc("dom_ok").set({
      companyId: "cmp_dom_a",
      hostname: "erp.tenant-a.example",
      verificationToken: "stockora-verify=11223344",
      verificationStatus: "PENDING_DNS",
      tlsStatus: "PENDING_PROVISION",
      cnameVerified: false,
      txtVerified: false,
      primaryDomain: true,
      redirectToPrimary: true,
      configuredByUid: ADMIN_A,
      memberUids: [ADMIN_A],
      createdAt: t,
      updatedAt: t,
    })
  );

  // Tenant B cannot read or delete Tenant A's custom domain
  await assertFails(dbB.collection("companies").doc("cmp_dom_a").collection("customDomains").doc("dom_ok").get());
  await assertFails(dbB.collection("companies").doc("cmp_dom_a").collection("customDomains").doc("dom_ok").delete());

  // Tenant A admin CAN remove their own pending custom domain
  await assertSucceeds(dbA.collection("companies").doc("cmp_dom_a").collection("customDomains").doc("dom_ok").delete());
});

test("Unified PIN & 4-Role Security: Owner/Supervisor view-only, Staff blocked from Admin/self-unlock, Admin full control, and strict tenant isolation", async () => {
  const OWNER_UID = "pin_owner_1";
  const ADMIN_UID = "pin_admin_1";
  const SUP_UID = "pin_sup_1";
  const STAFF_UID = "pin_staff_1";
  const LOCKED_STAFF_UID = "pin_locked_staff_1";
  const OTHER_CO_ADMIN = "pin_other_admin";
  const membersA = [OWNER_UID, ADMIN_UID, SUP_UID, STAFF_UID, LOCKED_STAFF_UID];
  const t = pastTime(100);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_pin_a").set({
      name: "STOCKORA Alpha LLC",
      industryType: "RETAIL",
      ownerId: OWNER_UID,
      memberUids: membersA,
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "SALES", "USERS_ROLES", "STAFF_MASTER"],
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_pin_b").set({
      name: "STOCKORA Beta LLC",
      industryType: "RETAIL",
      ownerId: OTHER_CO_ADMIN,
      memberUids: [OTHER_CO_ADMIN],
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "USERS_ROLES"],
      createdAt: t,
      updatedAt: t,
    });

    const putMemberA = (uid, role, perms, empId, extra = {}) =>
      db.collection("companies").doc("cmp_pin_a").collection("members").doc(uid).set({
        companyId: "cmp_pin_a",
        userId: uid,
        displayName: role,
        role,
        permissions: perms,
        employeeId: empId,
        accountStatus: "ACTIVE",
        active: true,
        pinHash: "pbkdf2$12000$abcd",
        pinSalt: "salt1234",
        failedPinAttempts: 0,
        memberUids: membersA,
        createdAt: t,
        updatedAt: t,
        ...extra,
      });

    await putMemberA(OWNER_UID, "COMPANY_OWNER", ["VIEW", "EXPORT"], "STK-AAA-OWN1");
    await putMemberA(ADMIN_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "MANAGE_USERS", "MANAGE_SETTINGS"], "STK-AAA-ADM1");
    await putMemberA(SUP_UID, "SUPERVISOR", ["VIEW", "EXPORT", "PRINT"], "STK-AAA-SUP1");
    await putMemberA(STAFF_UID, "STAFF", ["VIEW", "CREATE", "PRINT"], "STK-AAA-STF1");
    await putMemberA(LOCKED_STAFF_UID, "STAFF", ["VIEW", "CREATE"], "STK-AAA-LCK1", {
      failedPinAttempts: 5,
      lockedUntilEpochMs: Date.now() + 600000,
    });
    await db.collection("companies").doc("cmp_pin_b").collection("members").doc(OTHER_CO_ADMIN).set({
      companyId: "cmp_pin_b",
      userId: OTHER_CO_ADMIN,
      displayName: "Beta Admin",
      role: "COMPANY_ADMIN",
      permissions: ["VIEW", "MANAGE_USERS", "MANAGE_SETTINGS"],
      employeeId: "STK-BBB-ADM1",
      accountStatus: "ACTIVE",
      active: true,
      memberUids: [OTHER_CO_ADMIN],
      createdAt: t,
      updatedAt: t,
    });
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUP_UID).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID).firestore();
  const lockedDb = testEnv.authenticatedContext(LOCKED_STAFF_UID).firestore();
  const betaAdminDb = testEnv.authenticatedContext(OTHER_CO_ADMIN).firestore();

  // 1. Owner and Supervisor are view-only: can read members, CANNOT create users or update products/members
  await assertSucceeds(ownerDb.collection("companies").doc("cmp_pin_a").collection("members").doc(STAFF_UID).get());
  await assertSucceeds(supDb.collection("companies").doc("cmp_pin_a").collection("members").doc(STAFF_UID).get());
  await assertFails(
    supDb.collection("companies").doc("cmp_pin_a").collection("members").doc("usr_sup_hack").set({
      companyId: "cmp_pin_a",
      userId: "usr_sup_hack",
      displayName: "Rogue User",
      role: "STAFF",
      permissions: ["VIEW"],
      active: true,
      memberUids: membersA,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertFails(
    ownerDb.collection("companies").doc("cmp_pin_a").collection("members").doc(STAFF_UID).update({
      pinHash: "pbkdf2$12000$ownerhack",
      updatedAt: pastTime(50),
    })
  );
  await assertFails(
    supDb.collection("companies").doc("cmp_pin_a").collection("products").doc("prd_sup_block").set({
      companyId: "cmp_pin_a",
      sku: "SUP-1",
      name: "Blocked Product",
      unitOfMeasure: "PCS",
      costPrice: 1,
      sellingPrice: 2,
      taxRatePercent: 5,
      stockQuantity: 10,
      reorderLevel: 1,
      trackBatch: false,
      trackSerial: false,
      active: true,
      memberUids: membersA,
      createdAt: t,
      updatedAt: t,
    })
  );

  // 2. Staff CANNOT reset another user's PIN, create users, or self-unlock when locked
  await assertFails(
    staffDb.collection("companies").doc("cmp_pin_a").collection("members").doc(SUP_UID).update({
      pinHash: "pbkdf2$12000$staffhack",
      updatedAt: pastTime(50),
    })
  );
  await assertFails(
    lockedDb.collection("companies").doc("cmp_pin_a").collection("members").doc(LOCKED_STAFF_UID).update({
      failedPinAttempts: 0,
      lockedUntilEpochMs: 0,
      updatedAt: pastTime(50),
    })
  );

  // 3. Company Admin CAN create new staff member with PIN + unique Employee ID, reset PIN, unlock, deactivate/reactivate, and log events
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_pin_a").collection("members").doc("usr_new_staff").set({
      companyId: "cmp_pin_a",
      userId: "usr_new_staff",
      displayName: "Nadia Cashier",
      role: "STAFF",
      permissions: ["VIEW", "CREATE", "PRINT"],
      employeeId: "STK-AAA-NEW9",
      pinHash: "pbkdf2$12000$abcd9999",
      pinSalt: "salt9999",
      accountStatus: "ACTIVE",
      active: true,
      failedPinAttempts: 0,
      memberUids: membersA,
      createdAt: t,
      updatedAt: t,
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_pin_a").collection("members").doc(LOCKED_STAFF_UID).update({
      failedPinAttempts: 0,
      lockedUntilEpochMs: 0,
      accountStatus: "ACTIVE",
      active: true,
      updatedAt: pastTime(40),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_pin_a").collection("members").doc("usr_new_staff").update({
      active: false,
      accountStatus: "INACTIVE",
      updatedAt: pastTime(30),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_pin_a").collection("staffSecurityEvents").doc("evt_unlock_1").set({
      companyId: "cmp_pin_a",
      memberUid: LOCKED_STAFF_UID,
      memberName: "STAFF",
      eventType: "PIN_UNLOCKED",
      detail: "Account unlocked by Admin",
      actorUid: ADMIN_UID,
      actorName: "COMPANY_ADMIN",
      memberUids: membersA,
      createdAt: t,
    })
  );
  // Owner can view security events, Staff can view ONLY own security event
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_pin_a").collection("staffSecurityEvents").doc("evt_unlock_1").get()
  );
  await assertFails(
    staffDb.collection("companies").doc("cmp_pin_a").collection("staffSecurityEvents").doc("evt_unlock_1").get()
  );
  await assertSucceeds(
    lockedDb.collection("companies").doc("cmp_pin_a").collection("staffSecurityEvents").doc("evt_unlock_1").get()
  );

  // 4. Cross-company isolation: Beta Admin cannot read Alpha's members, auditLogs, or staffSecurityEvents
  await assertFails(
    betaAdminDb.collection("companies").doc("cmp_pin_a").collection("members").doc(STAFF_UID).get()
  );
  await assertFails(
    betaAdminDb.collection("companies").doc("cmp_pin_a").collection("staffSecurityEvents").doc("evt_unlock_1").get()
  );
});

test("User Account, Password/PIN Hashing & Safe Soft-Delete: Admin lifecycle, self-password rules, Owner/self guards, and historical record preservation", async () => {
  const OWNER_UID = "acct_owner_1";
  const ADMIN_UID = "acct_admin_1";
  const ADMIN2_UID = "acct_admin_2";
  const SUP_UID = "acct_sup_1";
  const STAFF_UID = "acct_staff_1";
  const membersList = [OWNER_UID, ADMIN_UID, ADMIN2_UID, SUP_UID, STAFF_UID];
  const t = pastTime(100);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("companies").doc("cmp_acct").set({
      name: "STOCKORA Enterprise Trading",
      industryType: "WHOLESALE",
      ownerId: OWNER_UID,
      memberUids: membersList,
      status: "ACTIVE",
      subscriptionPlan: "ENTERPRISE",
      currencyCode: "AED",
      taxRatePercent: 5,
      languageCode: "en",
      enabledModules: ["DASHBOARD", "PRODUCT_MASTER", "SALES", "USERS_ROLES", "STAFF_MASTER"],
      createdAt: t,
      updatedAt: t,
    });
    const seedMember = (uid, role, perms, empId, extra = {}) =>
      db.collection("companies").doc("cmp_acct").collection("members").doc(uid).set({
        companyId: "cmp_acct",
        userId: uid,
        displayName: role,
        role,
        permissions: perms,
        employeeId: empId,
        accountStatus: "ACTIVE",
        active: true,
        pinHash: "pbkdf2$12000$abcd1234",
        pinSalt: "pinsalt1",
        passwordHash: "pbkdf2$100000$abcd5678",
        passwordSalt: "pwdsalt1",
        failedPinAttempts: 0,
        softDeleted: false,
        memberUids: membersList,
        createdAt: t,
        updatedAt: t,
        ...extra,
      });

    await seedMember(OWNER_UID, "COMPANY_OWNER", ["VIEW", "EXPORT"], "STK-ACT-OWN1");
    await seedMember(ADMIN_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "MANAGE_USERS", "MANAGE_SETTINGS"], "STK-ACT-ADM1");
    await seedMember(ADMIN2_UID, "COMPANY_ADMIN", ["VIEW", "CREATE", "EDIT", "DELETE", "MANAGE_USERS", "MANAGE_SETTINGS"], "STK-ACT-ADM2");
    await seedMember(SUP_UID, "SUPERVISOR", ["VIEW", "EXPORT"], "STK-ACT-SUP1");
    await seedMember(STAFF_UID, "STAFF", ["VIEW", "CREATE", "PRINT"], "STK-ACT-STF1");

    // Existing historical transaction and audit record authored by STAFF_UID
    await db.collection("companies").doc("cmp_acct").collection("transactions").doc("tx_hist_staff_1").set({
      companyId: "cmp_acct",
      docNumber: "SAL-2026-001",
      type: "SALE",
      status: "COMPLETED",
      productId: "prd_1",
      productName: "Steel Pipe",
      quantity: 5,
      unitPrice: 100,
      discountAmount: 0,
      taxRatePercent: 5,
      taxAmount: 25,
      netTotal: 525,
      paidAmount: 525,
      createdByUid: STAFF_UID,
      createdByName: "STAFF",
      memberUids: membersList,
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("companies").doc("cmp_acct").collection("auditLogs").doc("aud_hist_staff_1").set({
      companyId: "cmp_acct",
      action: "SALE_CREATED",
      entityType: "TRANSACTION",
      entityId: "tx_hist_staff_1",
      detail: "Historical sale by staff",
      actorUid: STAFF_UID,
      actorName: "STAFF",
      memberUids: membersList,
      createdAt: t,
    });
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUP_UID).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID).firestore();

  // 1. Admin creates a new employee with username, department, passwordHash, and pinHash
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_acct").collection("members").doc("usr_created_1").set({
      companyId: "cmp_acct",
      userId: "usr_created_1",
      displayName: "Mariam Sales",
      username: "mariam.sales",
      department: "Retail Counter",
      role: "STAFF",
      permissions: ["VIEW", "CREATE", "PRINT"],
      employeeId: "STK-ACT-NEW1",
      pinHash: "pbkdf2$12000$hashpin1",
      pinSalt: "saltpin1",
      passwordHash: "pbkdf2$100000$hashpwd1",
      passwordSalt: "saltpwd1",
      forcePasswordChange: true,
      accountStatus: "ACTIVE",
      active: true,
      failedPinAttempts: 0,
      softDeleted: false,
      memberUids: membersList,
      createdAt: t,
      updatedAt: t,
    })
  );

  // 2. Admin edits user details (Full Name, Username, Department, editable Employee ID)
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_acct").collection("members").doc("usr_created_1").update({
      displayName: "Mariam Al Mansoori",
      employeeId: "STK-ACT-M001",
      username: "mariam.mansoori",
      department: "Key Accounts",
      updatedAt: pastTime(60),
    })
  );

  // 3. Active user CAN change their own passwordHash/passwordSalt/forcePasswordChange
  await assertSucceeds(
    staffDb.collection("companies").doc("cmp_acct").collection("members").doc(STAFF_UID).update({
      passwordHash: "pbkdf2$100000$selfupdatedhash",
      passwordSalt: "selfnewsalt",
      forcePasswordChange: false,
      updatedAt: pastTime(50),
    })
  );

  // 4. Owner and Supervisor CANNOT modify any user's password or PIN, and Staff CANNOT touch others
  await assertFails(
    ownerDb.collection("companies").doc("cmp_acct").collection("members").doc(STAFF_UID).update({
      passwordHash: "pbkdf2$100000$owneroverride",
      updatedAt: pastTime(40),
    })
  );
  await assertFails(
    supDb.collection("companies").doc("cmp_acct").collection("members").doc(STAFF_UID).update({
      pinHash: "pbkdf2$12000$supoverride",
      updatedAt: pastTime(40),
    })
  );
  await assertFails(
    staffDb.collection("companies").doc("cmp_acct").collection("members").doc(SUP_UID).update({
      passwordHash: "pbkdf2$100000$staffhack",
      updatedAt: pastTime(40),
    })
  );

  // 5. Admin CANNOT soft-delete self or primary Company Owner
  await assertFails(
    adminDb.collection("companies").doc("cmp_acct").collection("members").doc(ADMIN_UID).update({
      active: false,
      accountStatus: "DELETED",
      softDeleted: true,
      deletedAtEpochMs: Date.now(),
      deletedByUid: ADMIN_UID,
      updatedAt: pastTime(30),
    })
  );
  await assertFails(
    adminDb.collection("companies").doc("cmp_acct").collection("members").doc(OWNER_UID).update({
      active: false,
      accountStatus: "DELETED",
      softDeleted: true,
      deletedAtEpochMs: Date.now(),
      deletedByUid: ADMIN_UID,
      updatedAt: pastTime(30),
    })
  );

  // 6. Admin CAN safely soft-delete STAFF_UID + revoke active session + log USER_DELETED audit event
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_acct").collection("members").doc(STAFF_UID).update({
      active: false,
      accountStatus: "DELETED",
      softDeleted: true,
      deletedAtEpochMs: Date.now(),
      deletedByUid: ADMIN_UID,
      activeSessionId: "revoked_1234",
      sessionExpiresAtEpochMs: 0,
      updatedAt: pastTime(20),
    })
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_acct").collection("auditLogs").doc("aud_del_staff_1").set({
      companyId: "cmp_acct",
      action: "USER_DELETED",
      entityType: "MEMBER",
      entityId: STAFF_UID,
      summary: "Soft-deleted staff account; historical records preserved",
      actorUid: ADMIN_UID,
      actorName: "COMPANY_ADMIN",
      memberUids: membersList,
      createdAt: t,
    })
  );

  // 7. Once soft-deleted, STAFF_UID CANNOT change own password or write transactions, while historical transactions & audit logs stay intact
  await assertFails(
    staffDb.collection("companies").doc("cmp_acct").collection("members").doc(STAFF_UID).update({
      passwordHash: "pbkdf2$100000$zombiechange",
      updatedAt: pastTime(10),
    })
  );
  await assertSucceeds(
    ownerDb.collection("companies").doc("cmp_acct").collection("transactions").doc("tx_hist_staff_1").get()
  );
  await assertSucceeds(
    adminDb.collection("companies").doc("cmp_acct").collection("auditLogs").doc("aud_hist_staff_1").get()
  );
});




