/**
 * STOCKORA Enterprise Multi-Tenant SaaS Cloud Functions v2 (Node.js 20).
 *
 * Exports:
 *  - staffPinLogin: Individual Staff Employee ID + PIN authentication with PBKDF2/SHA-256 verification,
 *    5-attempt / 15-min lockout, security event logging, and Firebase Custom Token issuance.
 *  - healthStatus: Service health & database target verification endpoint.
 *  - deltaSyncBatch: Authenticated multi-device delta fetch & idempotent offline batch acknowledgement.
 *  - subscriptionWebhook: HMAC-SHA256 verified billing webhook (Stripe/PayPal) for non-destructive
 *    subscription lifecycle updates (ACTIVE, TRIAL, SUSPENDED, EXPIRED, CANCELLED).
 *  - verifyCustomDomainTxt: Authenticated DNS TXT lookup via Node dns.promises.resolveTxt for white-label web domains.
 *
 * Deploy to Firebase Project `gen-lang-client-0012111168`.
 */
const { onRequest } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");
const { getFirestore } = require("firebase-admin/firestore");
const crypto = require("crypto");
const dns = require("dns").promises;

if (!admin.apps.length) {
  admin.initializeApp();
}

const FIRESTORE_DB_ID = "ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500";
const MAX_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000;

function getStockoraDb() {
  try {
    return getFirestore(admin.app(), FIRESTORE_DB_ID);
  } catch (_) {
    return admin.firestore();
  }
}

function verifyPin(rawPin, salt, storedHash) {
  if (!rawPin || !salt || !storedHash) return false;
  if (storedHash.startsWith("pbkdf2$")) {
    const parts = storedHash.split("$");
    const iterations = parseInt(parts[1] || "12000", 10);
    const expectedHex = parts[2] || "";
    const derived = crypto.pbkdf2Sync(rawPin, Buffer.from(salt, "utf8"), iterations, 32, "sha256").toString("hex");
    if (derived.length !== expectedHex.length) return false;
    return crypto.timingSafeEqual(Buffer.from(derived, "hex"), Buffer.from(expectedHex, "hex"));
  }
  const shaHex = crypto.createHash("sha256").update(`${salt}:${rawPin}`, "utf8").digest("hex");
  return shaHex === storedHash;
}

async function authenticateBearer(req) {
  const authHeader = req.headers.authorization || "";
  if (!authHeader.startsWith("Bearer ")) {
    throw { status: 401, message: "Missing Bearer Firebase ID token." };
  }
  const idToken = authHeader.slice(7).trim();
  if (!idToken) {
    throw { status: 401, message: "Empty Bearer Firebase ID token." };
  }
  return admin.auth().verifyIdToken(idToken);
}

async function requireCompanyMembership(db, companyId, uid) {
  const companyRef = db.collection("companies").doc(companyId);
  const companySnap = await companyRef.get();
  if (!companySnap.exists) {
    throw { status: 404, message: "Company workspace not found." };
  }
  const company = companySnap.data();
  const isMember = company.ownerId === uid || (Array.isArray(company.memberUids) && company.memberUids.includes(uid));
  if (!isMember) {
    throw { status: 403, message: "Forbidden: user does not belong to this tenant." };
  }
  const memberSnap = await companyRef.collection("members").doc(uid).get();
  return {
    companyRef,
    company,
    member: memberSnap.exists ? memberSnap.data() : null,
  };
}

exports.healthStatus = onRequest({ cors: true }, async (_req, res) => {
  return res.status(200).json({
    service: "stockora-saas-api",
    version: "5.0.0",
    databaseId: FIRESTORE_DB_ID,
    status: "OK",
    timestampEpochMs: Date.now(),
  });
});

exports.staffPinLogin = onRequest({ cors: false }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  const { companyId, employeeId, pin } = req.body || {};
  if (!companyId || !employeeId || !pin) {
    return res.status(400).json({ error: "companyId, employeeId, and pin are required." });
  }

  try {
    const db = getStockoraDb();
    const membersRef = db.collection(`companies/${companyId}/members`);
    const snap = await membersRef.where("employeeId", "==", String(employeeId).trim()).limit(1).get();
    if (snap.empty) {
      return res.status(401).json({ error: "Invalid credentials." });
    }

    const doc = snap.docs[0];
    const member = doc.data();
    const now = Date.now();

    if (!member.active || (member.accountStatus && member.accountStatus !== "ACTIVE")) {
      return res.status(403).json({ error: `Account is ${member.accountStatus || "INACTIVE"}. Contact Admin.` });
    }
    if (member.lockedUntilEpochMs && member.lockedUntilEpochMs > now) {
      return res.status(423).json({ error: "Account temporarily locked after failed PIN attempts.", lockedUntilEpochMs: member.lockedUntilEpochMs });
    }

    const ok = verifyPin(String(pin), member.pinSalt, member.pinHash);
    if (!ok) {
      const nextAttempts = (member.failedPinAttempts || 0) + 1;
      const lockedUntil = nextAttempts >= MAX_ATTEMPTS ? now + LOCKOUT_MS : null;
      await doc.ref.update({
        failedPinAttempts: nextAttempts,
        lockedUntilEpochMs: lockedUntil,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await db.collection(`companies/${companyId}/staffSecurityEvents`).add({
        companyId,
        memberUid: member.userId,
        employeeId: member.employeeId || employeeId,
        displayName: member.displayName || "Staff",
        eventType: lockedUntil ? "PIN_LOCKED" : "PIN_FAILED",
        success: false,
        detail: `Failed PIN attempt ${nextAttempts}/${MAX_ATTEMPTS}`,
        actorUid: member.userId,
        memberUids: member.memberUids || [member.userId],
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(401).json({
        error: lockedUntil ? "Too many failed PIN attempts. Locked for 15 minutes." : "Invalid PIN.",
        remainingAttempts: Math.max(0, MAX_ATTEMPTS - nextAttempts),
      });
    }

    const sessionId = `sess_${crypto.randomBytes(12).toString("hex")}`;
    await doc.ref.update({
      failedPinAttempts: 0,
      lockedUntilEpochMs: null,
      lastLoginEpochMs: now,
      activeSessionId: sessionId,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    await db.collection(`companies/${companyId}/staffSecurityEvents`).add({
      companyId,
      memberUid: member.userId,
      employeeId: member.employeeId || employeeId,
      displayName: member.displayName || "Staff",
      eventType: "LOGIN_SUCCESS",
      success: true,
      sessionId,
      detail: "Signed in via Individual Staff PIN",
      actorUid: member.userId,
      memberUids: member.memberUids || [member.userId],
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    const customToken = await admin.auth().createCustomToken(member.userId, {
      companyId,
      role: member.role,
      sessionId,
    });

    return res.status(200).json({
      customToken,
      companyId,
      memberUid: member.userId,
      sessionId,
      forcePinChange: Boolean(member.forcePinChange),
      databaseId: FIRESTORE_DB_ID,
    });
  } catch (err) {
    console.error("staffPinLogin error", err);
    return res.status(500).json({ error: "Authentication service error." });
  }
});

exports.deltaSyncBatch = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req);
    const { companyId, deviceId, sinceEpochMs = 0, operations = [] } = req.body || {};
    if (!companyId || typeof companyId !== "string") {
      return res.status(400).json({ error: "companyId is required." });
    }

    const db = getStockoraDb();
    const { companyRef, company } = await requireCompanyMembership(db, companyId, decoded.uid);
    const serverEpochMs = Date.now();

    if (deviceId) {
      const devSnap = await companyRef.collection("devices").doc(String(deviceId)).get();
      if (devSnap.exists && devSnap.data().approvalStatus === "REVOKED") {
        return res.status(403).json({ error: "Device access revoked by Company Admin." });
      }
    }

    const results = [];
    const readRestricted = ["EXPIRED", "SUSPENDED", "CANCELLED"].includes(company.status);

    for (const op of Array.isArray(operations) ? operations.slice(0, 50) : []) {
      const idempotencyKey = String(op.idempotencyKey || "").trim();
      if (!idempotencyKey) {
        results.push({ idempotencyKey: "", status: "REJECTED", reason: "Missing idempotencyKey" });
        continue;
      }
      if (readRestricted) {
        results.push({ idempotencyKey, status: "REQUIRES_REVIEW", reason: `Workspace is ${company.status} (read-only).` });
        continue;
      }
      const receiptRef = companyRef.collection("syncReceipts").doc(idempotencyKey);
      const existing = await receiptRef.get();
      if (existing.exists) {
        results.push({ idempotencyKey, status: "ALREADY_SYNCED", serverAckEpochMs: existing.data().serverAckEpochMs });
      } else {
        await receiptRef.set({
          companyId,
          idempotencyKey,
          deviceId: deviceId || null,
          actorUid: decoded.uid,
          operationType: String(op.operationType || "UNKNOWN").slice(0, 64),
          serverAckEpochMs: serverEpochMs,
          memberUids: company.memberUids || [decoded.uid],
        });
        results.push({ idempotencyKey, status: "SYNCED", serverAckEpochMs: serverEpochMs });
      }
    }

    const sinceDate = admin.firestore.Timestamp.fromMillis(Math.max(0, Number(sinceEpochMs) || 0));
    const [productsSnap, categoriesSnap, warehouseStockSnap, stockMovementsSnap] = await Promise.all([
      companyRef.collection("products").where("updatedAt", ">=", sinceDate).limit(200).get(),
      companyRef.collection("categories").where("updatedAt", ">=", sinceDate).limit(100).get(),
      companyRef.collection("warehouseStock").where("updatedAt", ">=", sinceDate).limit(200).get(),
      companyRef.collection("stockMovements").where("createdAt", ">=", sinceDate).limit(150).get(),
    ]);

    return res.status(200).json({
      companyId,
      serverEpochMs,
      results,
      deltas: {
        products: productsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
        categories: categoriesSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
        warehouseStock: warehouseStockSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
        stockMovements: stockMovementsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
      },
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("deltaSyncBatch error", err);
    return res.status(500).json({ error: "Sync service error." });
  }
});

const CORE_LAUNCH_FEATURES = [
  "Manual Stock Entry",
  "QR Code Scanning",
  "Inventory Management",
  "Sales and Purchase Management",
  "Customer Management",
  "Business Reports",
];

const CORE_LAUNCH_MODULES = [
  "PRODUCT_MASTER",
  "INVENTORY",
  "WAREHOUSES",
  "TRANSFERS",
  "STOCK_VERIFICATION",
  "QR_BARCODE",
  "SALES",
  "PURCHASES",
  "PURCHASE_COMPANIES",
  "SUPPLIERS",
  "CUSTOMERS",
  "CUSTOMER_ACCOUNTS",
  "REPORTS",
  "DOCUMENTS",
];

const UAE_LAUNCH_PLANS = {
  TRIAL_30D: {
    billingCycle: "TRIAL_30D",
    planCode: "FREE_TRIAL",
    displayName: "30-Day Free Trial",
    priceAed: 0,
    recurring: false,
    oneTime: true,
    lifetime: false,
    durationDays: 30,
    durationYears: 0,
  },
  MONTHLY: {
    billingCycle: "MONTHLY",
    planCode: "ENTERPRISE",
    displayName: "Monthly",
    priceAed: 9,
    recurring: true,
    oneTime: false,
    lifetime: false,
    durationDays: 30,
    durationYears: 0,
  },
  YEARLY: {
    billingCycle: "YEARLY",
    planCode: "ENTERPRISE",
    displayName: "Yearly",
    priceAed: 79,
    recurring: true,
    oneTime: false,
    lifetime: false,
    durationDays: 365,
    durationYears: 1,
  },
  FIVE_YEAR: {
    billingCycle: "FIVE_YEAR",
    planCode: "ENTERPRISE",
    displayName: "5 Years",
    priceAed: 249,
    recurring: false,
    oneTime: true,
    lifetime: false,
    durationDays: 1825,
    durationYears: 5,
  },
  SEVEN_YEAR: {
    billingCycle: "SEVEN_YEAR",
    planCode: "ENTERPRISE",
    displayName: "7 Years",
    priceAed: 349,
    recurring: false,
    oneTime: true,
    lifetime: false,
    durationDays: 2555,
    durationYears: 7,
  },
  LIFETIME: {
    billingCycle: "LIFETIME",
    planCode: "ENTERPRISE",
    displayName: "Lifetime",
    priceAed: 499,
    recurring: false,
    oneTime: true,
    lifetime: true,
    durationDays: 0,
    durationYears: 0,
  },
};

function resolveUaePlan(billingCycle, planCode) {
  const cleanCycle = String(billingCycle || "").trim().toUpperCase();
  if (UAE_LAUNCH_PLANS[cleanCycle]) return UAE_LAUNCH_PLANS[cleanCycle];
  if (String(planCode || "").trim().toUpperCase() === "FREE_TRIAL") {
    return UAE_LAUNCH_PLANS.TRIAL_30D;
  }
  return null;
}

function calculateUaeExpiryEpochMs(planDef, startMs) {
  if (!planDef || planDef.lifetime) return 0;
  // Use Asia/Dubai (+04:00) calendar calculation for clear fixed-duration UAE expiry dates
  const dubaiOffsetMs = 4 * 60 * 60 * 1000;
  const d = new Date(startMs + dubaiOffsetMs);
  if (planDef.durationYears > 0) {
    d.setUTCFullYear(d.getUTCFullYear() + planDef.durationYears);
  } else {
    d.setUTCDate(d.getUTCDate() + (planDef.durationDays || 30));
  }
  return d.getTime() - dubaiOffsetMs;
}

function computeUaeVatBreakdown(totalAed) {
  const safeTotal = Math.max(0, Number(totalAed) || 0);
  if (safeTotal === 0) {
    return { subtotalAed: 0, vatRatePercent: 5, vatAmountAed: 0, totalAed: 0 };
  }
  const subtotalAed = Math.round((safeTotal / 1.05) * 100) / 100;
  const vatAmountAed = Math.round((safeTotal - subtotalAed) * 100) / 100;
  return {
    subtotalAed,
    vatRatePercent: 5,
    vatAmountAed,
    totalAed: Math.round(safeTotal * 100) / 100,
  };
}

function verifyStripeSignatureHeader(rawPayload, sigHeader, endpointSecret) {
  if (!sigHeader || !endpointSecret || !rawPayload) return false;
  const parts = String(sigHeader).split(",").reduce((acc, part) => {
    const [k, v] = part.split("=");
    if (k && v) acc[k.trim()] = v.trim();
    return acc;
  }, {});
  if (!parts.t || !parts.v1) return false;
  const signedPayload = `${parts.t}.${rawPayload}`;
  const expected = crypto.createHmac("sha256", endpointSecret).update(signedPayload, "utf8").digest("hex");
  const sigBuf = Buffer.from(parts.v1, "utf8");
  const expBuf = Buffer.from(expected, "utf8");
  return sigBuf.length === expBuf.length && crypto.timingSafeEqual(sigBuf, expBuf);
}

async function applyVerifiedSubscriptionAndInvoice(db, {
  companyId,
  companyRef,
  company,
  planDef,
  status,
  startMs,
  expiryMs,
  paymentProvider,
  paymentReference,
  externalSubscriptionRef,
  verificationStatus,
  invoiceId,
}) {
  const safeStatus = ["ACTIVE", "TRIAL", "SUSPENDED", "EXPIRED", "CANCELLED"].includes(status)
    ? status
    : "ACTIVE";
  const isLifetime = Boolean(planDef.lifetime);
  const safeExpiry = isLifetime ? 0 : (Number(expiryMs) || calculateUaeExpiryEpochMs(planDef, startMs));
  const autoRenew = Boolean(planDef.recurring && !planDef.oneTime && safeStatus === "ACTIVE");
  const memberUids = Array.isArray(company.memberUids) && company.memberUids.length
    ? company.memberUids
    : [company.ownerId];
  const mergedModules = Array.from(new Set([...(company.enabledModules || []), ...CORE_LAUNCH_MODULES])).slice(0, 30);
  const vat = computeUaeVatBreakdown(planDef.priceAed);
  const cleanInvoiceId = invoiceId || `inv_${crypto.randomBytes(8).toString("hex")}`;
  const invoiceNumber = `INV-${cleanInvoiceId.slice(-6).toUpperCase()}`;

  const companyUpdate = {
    subscriptionPlan: planDef.planCode,
    status: safeStatus,
    billingCycle: planDef.billingCycle,
    lifetimeAccess: isLifetime,
    lastVerifiedPaymentId: paymentReference ? String(paymentReference).slice(0, 128) : cleanInvoiceId,
    enabledModules: mergedModules,
    updatedAt: admin.firestore.FieldValue.serverTimestamp(),
  };
  if (isLifetime) {
    companyUpdate.subscriptionExpiresAtEpochMs = admin.firestore.FieldValue.delete();
  } else {
    companyUpdate.subscriptionExpiresAtEpochMs = safeExpiry;
  }

  const batch = db.batch();
  batch.update(companyRef, companyUpdate);
  batch.set(
    companyRef.collection("subscriptions").doc("current"),
    {
      companyId,
      planCode: planDef.planCode,
      billingCycle: planDef.billingCycle,
      status: safeStatus,
      startEpochMs: startMs,
      expiryEpochMs: safeExpiry,
      gracePeriodDays: 7,
      autoRenew,
      lifetimeAccess: isLifetime,
      oneTimePayment: Boolean(planDef.oneTime),
      priceAmount: vat.totalAed,
      currencyCode: "AED",
      paymentProvider: String(paymentProvider || "STRIPE").slice(0, 40),
      externalSubscriptionRef: externalSubscriptionRef ? String(externalSubscriptionRef).slice(0, 128) : null,
      verificationStatus: verificationStatus || (planDef.priceAed === 0 ? "TRIAL" : "VERIFIED"),
      paymentReference: paymentReference ? String(paymentReference).slice(0, 128) : null,
      invoiceNumber,
      includedFeatures: CORE_LAUNCH_FEATURES,
      maxUsers: 9999,
      maxBranches: 999,
      maxDevices: 999,
      maxStorageMb: 102400,
      memberUids,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  batch.set(
    companyRef.collection("subscriptionInvoices").doc(cleanInvoiceId),
    {
      companyId,
      companyName: String(company.name || "Company").slice(0, 100),
      invoiceNumber,
      planCode: planDef.planCode,
      billingCycle: planDef.billingCycle,
      planTitle: `STOCKORA UAE ${planDef.displayName}`,
      subtotalAed: vat.subtotalAed,
      vatRatePercent: vat.vatRatePercent,
      vatAmountAed: vat.vatAmountAed,
      totalAed: vat.totalAed,
      currencyCode: "AED",
      paymentType: planDef.billingCycle === "TRIAL_30D"
        ? "TRIAL_30D"
        : (planDef.oneTime ? "ONE_TIME" : "RECURRING"),
      verificationStatus: verificationStatus || (planDef.priceAed === 0 ? "TRIAL" : "VERIFIED"),
      paymentProvider: String(paymentProvider || "STRIPE").slice(0, 40),
      paymentReference: paymentReference ? String(paymentReference).slice(0, 128) : null,
      issuedAtEpochMs: startMs,
      periodStartEpochMs: startMs,
      periodExpiryEpochMs: safeExpiry,
      lifetimeAccess: isLifetime,
      includedFeatures: CORE_LAUNCH_FEATURES,
      memberUids,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  await batch.commit();
  return { invoiceNumber, safeExpiry, autoRenew, isLifetime, vat };
}

exports.activateFreeTrial = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req);
    const { companyId } = req.body || {};
    if (!companyId || typeof companyId !== "string") {
      return res.status(400).json({ error: "companyId is required." });
    }
    const db = getStockoraDb();
    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      return res.status(403).json({ error: "Only Company Owner or Admin can activate a trial." });
    }

    const userRef = db.collection("userProfiles").doc(decoded.uid);
    const ownedSnap = await db.collection("companies").where("ownerId", "==", decoded.uid).get();
    const otherPaidOrTrialCompany = ownedSnap.docs.some((d) => {
      if (d.id === companyId) return false;
      const data = d.data() || {};
      return Boolean(data.billingCycle || data.lastVerifiedPaymentId || data.status === "TRIAL" || data.status === "ACTIVE");
    });
    if (otherPaidOrTrialCompany) {
      return res.status(403).json({ error: "30-day free trial is limited to eligible new customers." });
    }

    const now = Date.now();
    const planDef = UAE_LAUNCH_PLANS.TRIAL_30D;
    const expiryMs = calculateUaeExpiryEpochMs(planDef, now);

    const txResult = await db.runTransaction(async (tx) => {
      const userSnap = await tx.get(userRef);
      const userData = userSnap.exists ? userSnap.data() : {};
      if (userData.freeTrialUsed === true && userData.freeTrialCompanyId && userData.freeTrialCompanyId !== companyId) {
        throw { status: 403, message: "30-day free trial has already been used on this account." };
      }
      const subSnap = await tx.get(companyRef.collection("subscriptions").doc("current"));
      if (subSnap.exists && (subSnap.data().priceAmount > 0 || subSnap.data().billingCycle === "TRIAL_30D")) {
        throw { status: 409, message: "This workspace already has a trial or subscription history." };
      }
      tx.set(
        userRef,
        {
          userId: decoded.uid,
          freeTrialUsed: true,
          freeTrialCompanyId: companyId,
          freeTrialUsedAtEpochMs: now,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
      return true;
    });

    if (txResult) {
      const applied = await applyVerifiedSubscriptionAndInvoice(db, {
        companyId,
        companyRef,
        company,
        planDef,
        status: "TRIAL",
        startMs: now,
        expiryMs,
        paymentProvider: "STOCKORA_TRIAL",
        paymentReference: `TRIAL-${companyId.slice(-6).toUpperCase()}`,
        verificationStatus: "TRIAL",
        invoiceId: "inv_trial_30d",
      });
      return res.status(200).json({
        ok: true,
        companyId,
        billingCycle: planDef.billingCycle,
        expiryEpochMs: applied.safeExpiry,
        invoiceNumber: applied.invoiceNumber,
      });
    }
    return res.status(500).json({ error: "Unable to activate trial." });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("activateFreeTrial error", err);
    return res.status(500).json({ error: "Trial activation failed." });
  }
});

exports.createCheckoutSession = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req);
    const { companyId, billingCycle, sessionId } = req.body || {};
    if (!companyId || !billingCycle) {
      return res.status(400).json({ error: "companyId and billingCycle are required." });
    }
    const planDef = resolveUaePlan(billingCycle, null);
    if (!planDef || planDef.priceAed <= 0) {
      return res.status(400).json({ error: "Select a valid paid UAE plan (MONTHLY, YEARLY, FIVE_YEAR, SEVEN_YEAR, LIFETIME)." });
    }

    const stripeSecret = (process.env.STRIPE_SECRET_KEY || "").trim();
    if (!stripeSecret) {
      return res.status(501).json({
        error: "STRIPE_SECRET_KEY is not configured on the billing server. Cannot initialize unverified checkout.",
      });
    }

    const db = getStockoraDb();
    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      return res.status(403).json({ error: "Only Company Owner or Admin can initiate subscription checkout." });
    }

    const cleanSessionId = String(sessionId || `chk_${crypto.randomBytes(8).toString("hex")}`).slice(0, 64);
    const vat = computeUaeVatBreakdown(planDef.priceAed);
    const returnBaseUrl = (process.env.STOCKORA_PORTAL_URL || "https://stockora-app.web.app").replace(/\/+$/, "");

    const form = new URLSearchParams();
    form.set("mode", planDef.recurring ? "subscription" : "payment");
    form.set("success_url", `${returnBaseUrl}/?checkout=return&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`);
    form.set("cancel_url", `${returnBaseUrl}/?checkout=cancelled&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`);
    form.set("line_items[0][quantity]", "1");
    form.set("line_items[0][price_data][currency]", "aed");
    form.set("line_items[0][price_data][unit_amount]", String(Math.round(planDef.priceAed * 100)));
    form.set("line_items[0][price_data][product_data][name]", `STOCKORA UAE ${planDef.displayName}`);
    form.set(
      "line_items[0][price_data][product_data][description]",
      planDef.lifetime
        ? "One-time payment • Never expires • All 6 core modules included"
        : `${planDef.oneTime ? "One-time payment (No auto-renewal)" : "Recurring subscription"} • All 6 core modules included`
    );
    if (planDef.recurring) {
      form.set("line_items[0][price_data][recurring][interval]", planDef.billingCycle === "YEARLY" ? "year" : "month");
    }
    form.set("metadata[companyId]", companyId);
    form.set("metadata[sessionId]", cleanSessionId);
    form.set("metadata[billingCycle]", planDef.billingCycle);
    form.set("metadata[planCode]", planDef.planCode);
    form.set("metadata[requestedByUid]", decoded.uid);

    const stripeRes = await fetch("https://api.stripe.com/v1/checkout/sessions", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${stripeSecret}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: form.toString(),
    });
    const stripeJson = await stripeRes.json();
    if (!stripeRes.ok || !stripeJson.id || !stripeJson.url) {
      console.error("Stripe checkout error:", stripeJson);
      return res.status(502).json({
        error: (stripeJson && stripeJson.error && stripeJson.error.message) || "Stripe Checkout initialization failed.",
      });
    }

    const now = Date.now();
    const proposedExpiry = calculateUaeExpiryEpochMs(planDef, now);
    await companyRef.collection("checkoutSessions").doc(cleanSessionId).set(
      {
        companyId,
        requestedByUid: decoded.uid,
        requestedByName: decoded.name || decoded.email || "Admin",
        billingCycle: planDef.billingCycle,
        planCode: planDef.planCode,
        amountAed: vat.totalAed,
        vatAmountAed: vat.vatAmountAed,
        currencyCode: "AED",
        isRecurring: Boolean(planDef.recurring),
        verificationStatus: "PENDING_VERIFICATION",
        paymentProvider: "STRIPE",
        checkoutUrl: stripeJson.url,
        gatewaySessionId: stripeJson.id,
        proposedExpiryEpochMs: proposedExpiry,
        lifetimeAccess: Boolean(planDef.lifetime),
        memberUids: company.memberUids || [decoded.uid],
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      },
      { merge: true }
    );

    return res.status(200).json({
      sessionId: cleanSessionId,
      gatewaySessionId: stripeJson.id,
      checkoutUrl: stripeJson.url,
      billingCycle: planDef.billingCycle,
      amountAed: vat.totalAed,
      vatAmountAed: vat.vatAmountAed,
      verificationStatus: "PENDING_VERIFICATION",
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("createCheckoutSession error", err);
    return res.status(500).json({ error: "Checkout session creation failed." });
  }
});

exports.verifyCheckoutPayment = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req);
    const { companyId, sessionId } = req.body || {};
    if (!companyId || !sessionId) {
      return res.status(400).json({ error: "companyId and sessionId are required." });
    }
    const stripeSecret = (process.env.STRIPE_SECRET_KEY || "").trim();
    if (!stripeSecret) {
      return res.status(501).json({
        error: "STRIPE_SECRET_KEY is not configured on the billing server. Payment cannot be verified.",
      });
    }

    const db = getStockoraDb();
    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      return res.status(403).json({ error: "Only Company Owner or Admin can verify payments." });
    }

    const sessionRef = companyRef.collection("checkoutSessions").doc(sessionId);
    const sessionSnap = await sessionRef.get();
    if (!sessionSnap.exists) {
      return res.status(404).json({ error: "Checkout session not found." });
    }
    const sessionData = sessionSnap.data() || {};
    if (!sessionData.gatewaySessionId) {
      return res.status(400).json({ error: "Checkout session has no gateway reference." });
    }

    const planDef = resolveUaePlan(sessionData.billingCycle, sessionData.planCode);
    if (!planDef || planDef.priceAed <= 0) {
      return res.status(400).json({ error: "Invalid plan stored on checkout session." });
    }

    const stripeRes = await fetch(
      `https://api.stripe.com/v1/checkout/sessions/${encodeURIComponent(sessionData.gatewaySessionId)}`,
      {
        method: "GET",
        headers: { Authorization: `Bearer ${stripeSecret}` },
      }
    );
    const stripeSession = await stripeRes.json();
    if (!stripeRes.ok) {
      return res.status(502).json({
        verified: false,
        error: (stripeSession && stripeSession.error && stripeSession.error.message) || "Failed to query Stripe payment status.",
      });
    }

    const expectedMinorUnits = Math.round(planDef.priceAed * 100);
    const metaCompany = stripeSession.metadata && stripeSession.metadata.companyId;
    const paid =
      stripeSession.payment_status === "paid" &&
      String(stripeSession.currency || "").toLowerCase() === "aed" &&
      Number(stripeSession.amount_total) === expectedMinorUnits &&
      (!metaCompany || metaCompany === companyId);

    if (!paid) {
      await sessionRef.update({
        verificationStatus: "PENDING_VERIFICATION",
        failureReason: `Gateway status: ${stripeSession.payment_status || "unpaid"}`,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(402).json({
        verified: false,
        paymentStatus: stripeSession.payment_status || "unpaid",
        error: "Payment has not been completed or verified by the gateway yet.",
      });
    }

    const now = Date.now();
    const expiryMs = calculateUaeExpiryEpochMs(planDef, now);
    const paymentRef = String(stripeSession.payment_intent || stripeSession.subscription || stripeSession.id);
    const applied = await applyVerifiedSubscriptionAndInvoice(db, {
      companyId,
      companyRef,
      company,
      planDef,
      status: "ACTIVE",
      startMs: now,
      expiryMs,
      paymentProvider: "STRIPE",
      paymentReference: paymentRef,
      externalSubscriptionRef: stripeSession.subscription || stripeSession.id,
      verificationStatus: "VERIFIED",
      invoiceId: `inv_${sessionId.slice(-10)}`,
    });

    await sessionRef.update({
      verificationStatus: "VERIFIED",
      paymentReference: paymentRef,
      failureReason: admin.firestore.FieldValue.delete(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return res.status(200).json({
      verified: true,
      companyId,
      billingCycle: planDef.billingCycle,
      amountAed: applied.vat.totalAed,
      vatAmountAed: applied.vat.vatAmountAed,
      expiryEpochMs: applied.safeExpiry,
      lifetimeAccess: applied.isLifetime,
      autoRenew: applied.autoRenew,
      invoiceNumber: applied.invoiceNumber,
      paymentReference: paymentRef,
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("verifyCheckoutPayment error", err);
    return res.status(500).json({ error: "Payment verification service error." });
  }
});

exports.subscriptionWebhook = onRequest({ cors: false }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  const secret = (process.env.BILLING_WEBHOOK_SECRET || "").trim();
  const stripeWebhookSecret = (process.env.STRIPE_WEBHOOK_SECRET || "").trim();
  const stockoraSig = String(req.headers["x-stockora-signature"] || "").trim();
  const stripeSig = String(req.headers["stripe-signature"] || "").trim();
  const rawPayload = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body || {});

  let verifiedSource = null;
  if (stripeSig && stripeWebhookSecret && verifyStripeSignatureHeader(rawPayload, stripeSig, stripeWebhookSecret)) {
    verifiedSource = "STRIPE_WEBHOOK";
  } else if (secret && stockoraSig) {
    const expected = crypto.createHmac("sha256", secret).update(rawPayload, "utf8").digest("hex");
    const sigBuf = Buffer.from(stockoraSig, "utf8");
    const expBuf = Buffer.from(expected, "utf8");
    if (sigBuf.length === expBuf.length && crypto.timingSafeEqual(sigBuf, expBuf)) {
      verifiedSource = "HMAC_WEBHOOK";
    }
  }

  if (!verifiedSource) {
    if (!secret && !stripeWebhookSecret) {
      return res.status(501).json({ error: "Webhook secret is not configured on the server." });
    }
    return res.status(401).json({ error: "Invalid webhook signature." });
  }

  try {
    let companyId;
    let planCode;
    let billingCycle;
    let status = "ACTIVE";
    let expiryEpochMs;
    let externalSubscriptionRef;
    let paymentProvider = "STRIPE";
    let paymentReference;
    let sessionId;

    if (verifiedSource === "STRIPE_WEBHOOK" && req.body && req.body.data && req.body.data.object) {
      const eventType = req.body.type;
      const obj = req.body.data.object;
      const meta = obj.metadata || {};
      companyId = meta.companyId;
      billingCycle = meta.billingCycle;
      planCode = meta.planCode || "ENTERPRISE";
      sessionId = meta.sessionId;
      externalSubscriptionRef = obj.subscription || obj.id;
      paymentReference = obj.payment_intent || obj.id;
      if (eventType === "checkout.session.completed" && obj.payment_status === "paid") {
        status = "ACTIVE";
      } else if (eventType === "customer.subscription.deleted") {
        status = "CANCELLED";
      } else {
        return res.status(200).json({ ignored: true, eventType });
      }
    } else {
      ({
        companyId,
        planCode,
        billingCycle = "MONTHLY",
        status = "ACTIVE",
        expiryEpochMs,
        externalSubscriptionRef,
        paymentProvider = "STRIPE",
        paymentReference,
        sessionId,
      } = req.body || {});
    }

    const planDef = resolveUaePlan(billingCycle, planCode);
    if (!companyId || !planDef) {
      return res.status(400).json({ error: "Valid companyId and UAE billingCycle are required." });
    }

    const db = getStockoraDb();
    const companyRef = db.collection("companies").doc(companyId);
    const snap = await companyRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: "Company not found." });
    }
    const company = snap.data();
    const now = Date.now();
    const applied = await applyVerifiedSubscriptionAndInvoice(db, {
      companyId,
      companyRef,
      company,
      planDef,
      status,
      startMs: now,
      expiryMs: expiryEpochMs || calculateUaeExpiryEpochMs(planDef, now),
      paymentProvider,
      paymentReference: paymentReference || externalSubscriptionRef || `wh_${now}`,
      externalSubscriptionRef,
      verificationStatus: status === "ACTIVE" ? "VERIFIED" : status,
      invoiceId: sessionId ? `inv_${String(sessionId).slice(-10)}` : `inv_${now}`,
    });

    if (sessionId) {
      await companyRef.collection("checkoutSessions").doc(String(sessionId)).set(
        {
          verificationStatus: status === "ACTIVE" ? "VERIFIED" : status,
          paymentReference: paymentReference || externalSubscriptionRef || null,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    return res.status(200).json({
      ok: true,
      companyId,
      status,
      billingCycle: planDef.billingCycle,
      lifetimeAccess: applied.isLifetime,
      invoiceNumber: applied.invoiceNumber,
    });
  } catch (err) {
    console.error("subscriptionWebhook error", err);
    return res.status(500).json({ error: "Billing webhook error." });
  }
});

exports.verifyCustomDomainTxt = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req);
    const { companyId, domainId } = req.body || {};
    if (!companyId || !domainId) {
      return res.status(400).json({ error: "companyId and domainId are required." });
    }
    const db = getStockoraDb();
    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      return res.status(403).json({ error: "Only Company Owner or Admin can verify custom domains." });
    }

    const domRef = companyRef.collection("customDomains").doc(domainId);
    const domSnap = await domRef.get();
    if (!domSnap.exists) {
      return res.status(404).json({ error: "Custom domain configuration not found." });
    }
    const dom = domSnap.data();
    const txtRecords = await dns.resolveTxt(dom.hostname).catch(() => []);
    const flatValues = txtRecords.map((chunks) => chunks.join(""));
    const verified = flatValues.some((txt) => txt.includes(dom.verificationToken));

    await domRef.update({
      verificationStatus: verified ? "VERIFIED" : "PENDING_DNS",
      tlsStatus: verified ? "ACTIVE" : "PENDING_PROVISION",
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return res.status(200).json({
      hostname: dom.hostname,
      verified,
      expectedToken: dom.verificationToken,
      observedTxtCount: flatValues.length,
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("verifyCustomDomainTxt error", err);
    return res.status(500).json({ error: "DNS verification error." });
  }
});
