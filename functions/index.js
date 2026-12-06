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

exports.subscriptionWebhook = onRequest({ cors: false }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  const secret = (process.env.BILLING_WEBHOOK_SECRET || "").trim();
  if (!secret) {
    return res.status(501).json({ error: "BILLING_WEBHOOK_SECRET is not configured on the server." });
  }
  const signature = String(req.headers["x-stockora-signature"] || "").trim();
  const payloadStr = JSON.stringify(req.body || {});
  const expected = crypto.createHmac("sha256", secret).update(payloadStr, "utf8").digest("hex");
  const sigBuf = Buffer.from(signature, "utf8");
  const expBuf = Buffer.from(expected, "utf8");
  if (sigBuf.length !== expBuf.length || !crypto.timingSafeEqual(sigBuf, expBuf)) {
    return res.status(401).json({ error: "Invalid webhook signature." });
  }

  try {
    const { companyId, planCode, billingCycle = "MONTHLY", status = "ACTIVE", expiryEpochMs, externalSubscriptionRef, paymentProvider = "STRIPE" } = req.body || {};
    if (!companyId || !planCode) {
      return res.status(400).json({ error: "companyId and planCode are required." });
    }
    const allowedStatuses = ["ACTIVE", "TRIAL", "SUSPENDED", "EXPIRED", "CANCELLED"];
    const safeStatus = allowedStatuses.includes(status) ? status : "ACTIVE";
    const db = getStockoraDb();
    const companyRef = db.collection("companies").doc(companyId);
    const snap = await companyRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: "Company not found." });
    }
    const company = snap.data();
    const safeExpiry = Number(expiryEpochMs) || (Date.now() + 30 * 86400000);

    // Non-destructive update: preserves all tenant business data even when EXPIRED or SUSPENDED
    await companyRef.update({
      subscriptionPlan: planCode,
      status: safeStatus,
      billingCycle: billingCycle === "YEARLY" ? "YEARLY" : "MONTHLY",
      subscriptionExpiresAtEpochMs: safeExpiry,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    await companyRef.collection("subscriptions").doc("current").set(
      {
        companyId,
        planCode,
        billingCycle: billingCycle === "YEARLY" ? "YEARLY" : "MONTHLY",
        status: safeStatus,
        startEpochMs: Date.now(),
        expiryEpochMs: safeExpiry,
        gracePeriodDays: 7,
        autoRenew: safeStatus === "ACTIVE",
        paymentProvider: String(paymentProvider).slice(0, 40),
        externalSubscriptionRef: externalSubscriptionRef ? String(externalSubscriptionRef).slice(0, 128) : null,
        memberUids: company.memberUids || [company.ownerId],
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
    return res.status(200).json({ ok: true, companyId, status: safeStatus, planCode });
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
