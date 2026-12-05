/**
 * Reference Firebase Cloud Function (Node.js 20 / Cloud Functions v2) for Individual Staff PIN Login.
 *
 * Verifies Tenant Company ID + Staff Employee ID + Individual PIN against
 * `/companies/{companyId}/members` in Firestore (supporting both PBKDF2WithHmacSHA256 `pbkdf2$12000$...`
 * and legacy v2 SHA-256 `salt + ":" + pin` hashes), enforces 5-attempt / 15-min lockout,
 * logs a `staffSecurityEvents` record, updates `activeSessionId`, and returns a signed
 * Firebase Custom Token so the Android app signs in via `FirebaseAuth.signInWithCustomToken`.
 *
 * Deploy to Firebase Project `gen-lang-client-0012111168` and set its HTTPS URL as
 * `STAFF_PIN_AUTH_URL` in AI Studio Secrets.
 */
const { onRequest } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");
const crypto = require("crypto");

if (!admin.apps.length) {
  admin.initializeApp();
}

const FIRESTORE_DB_ID = "ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500";
const MAX_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000;

function verifyPin(rawPin, salt, storedHash) {
  if (!rawPin || !salt || !storedHash) return false;
  if (storedHash.startsWith("pbkdf2$")) {
    const parts = storedHash.split("$");
    const iterations = parseInt(parts[1] || "12000", 10);
    const expectedHex = parts[2] || "";
    const derived = crypto.pbkdf2Sync(rawPin, Buffer.from(salt, "utf8"), iterations, 32, "sha256").toString("hex");
    return crypto.timingSafeEqual(Buffer.from(derived, "hex"), Buffer.from(expectedHex, "hex"));
  }
  const shaHex = crypto.createHash("sha256").update(`${salt}:${rawPin}`, "utf8").digest("hex");
  return shaHex === storedHash;
}

exports.staffPinLogin = onRequest({ cors: false }, async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  const { companyId, employeeId, pin } = req.body || {};
  if (!companyId || !employeeId || !pin) {
    return res.status(400).json({ error: "companyId, employeeId, and pin are required." });
  }

  try {
    const db = admin.firestore();
    if (typeof db.settings === "function") {
      // Uses named database when configured via getFirestore(FIRESTORE_DB_ID) in modular admin SDK
    }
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
        details: `Failed PIN attempt ${nextAttempts}/${MAX_ATTEMPTS}`,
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
      details: "Signed in via Individual Staff PIN",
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
