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
const PIN_SESSION_TTL_MS = 12 * 60 * 60 * 1000;
const VALID_MEMBER_ROLES = new Set(["COMPANY_OWNER", "COMPANY_ADMIN", "MANAGER", "SUPERVISOR", "STAFF", "CUSTOM"]);
const VALID_ACCOUNT_STATUSES = new Set(["ACTIVE", "INACTIVE", "SUSPENDED", "RESIGNED", "DELETED"]);
const PASSWORD_PBKDF2_ITERATIONS = 100000;

function getStockoraDb() {
  try {
    return getFirestore(admin.app(), FIRESTORE_DB_ID);
  } catch (_) {
    return admin.firestore();
  }
}

function hashPinPbkdf2(rawPin, salt) {
  const derived = crypto.pbkdf2Sync(String(rawPin), Buffer.from(String(salt), "utf8"), 12000, 32, "sha256").toString("hex");
  return `pbkdf2$12000$${derived}`;
}

function generatePinCredential(rawPin) {
  const salt = crypto.randomBytes(16).toString("hex");
  return { salt, hash: hashPinPbkdf2(rawPin, salt) };
}

function hashPasswordPbkdf2(rawPassword, salt) {
  const derived = crypto.pbkdf2Sync(String(rawPassword), Buffer.from(String(salt), "utf8"), PASSWORD_PBKDF2_ITERATIONS, 32, "sha256").toString("hex");
  return `pbkdf2$${PASSWORD_PBKDF2_ITERATIONS}$${derived}`;
}

function generatePasswordCredential(rawPassword) {
  const salt = crypto.randomBytes(16).toString("hex");
  return { salt, hash: hashPasswordPbkdf2(rawPassword, salt) };
}

function isValidPinFormat(rawPin) {
  return typeof rawPin === "string" && /^\d{4,8}$/.test(rawPin.trim());
}

function isValidPasswordFormat(rawPassword) {
  if (typeof rawPassword !== "string") return false;
  if (!rawPassword.trim()) return false;
  if (rawPassword.length < 6 || rawPassword.length > 64) return false;
  return !/[\x00-\x1F\x7F]/.test(rawPassword);
}

function normalizeEmployeeId(rawId) {
  return String(rawId || "").trim().toUpperCase().replace(/[^A-Z0-9_-]/g, "").slice(0, 32);
}

function normalizeUsername(rawUsername) {
  return String(rawUsername || "").trim().toLowerCase().replace(/[^a-z0-9._-]/g, "").slice(0, 40);
}

function isValidUsernameFormat(rawUsername) {
  const clean = String(rawUsername || "").trim();
  if (!clean) return true;
  return /^[a-z0-9._-]{3,40}$/.test(clean.toLowerCase());
}

async function generateGloballyUniqueEmployeeId(db, companyId) {
  const compPrefix = crypto.createHash("sha256").update(String(companyId || "cmp")).digest("hex").slice(0, 3).toUpperCase();
  const alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
  for (let attempt = 0; attempt < 12; attempt += 1) {
    const bytes = crypto.randomBytes(4);
    let suffix = "";
    for (let i = 0; i < 4; i += 1) {
      suffix += alphabet[bytes[i] % alphabet.length];
    }
    const candidate = `STK-${compPrefix}-${suffix}`;
    const existing = await db.collectionGroup("members").where("employeeId", "==", candidate).limit(1).get();
    if (existing.empty) return candidate;
  }
  return `STK-${compPrefix}-${crypto.randomBytes(3).toString("hex").toUpperCase()}`;
}

function roleDefaultPermissions(role) {
  switch (role) {
    case "COMPANY_OWNER":
      return ["VIEW", "EXPORT"];
    case "COMPANY_ADMIN":
      return ["VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "EXPORT", "PRINT", "CONFIGURE", "MANAGE_USERS", "MANAGE_SETTINGS", "MANAGE_INVENTORY"];
    case "MANAGER":
      return ["VIEW", "CREATE", "EDIT", "APPROVE", "EXPORT", "PRINT", "MANAGE_INVENTORY"];
    case "SUPERVISOR":
      return ["VIEW", "EXPORT", "PRINT"];
    default:
      return ["VIEW", "CREATE", "PRINT"];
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

function verifyPassword(rawPassword, salt, storedHash) {
  if (!rawPassword || !salt || !storedHash) return false;
  if (!isValidPasswordFormat(rawPassword)) return false;
  if (!storedHash.startsWith("pbkdf2$")) return false;
  const parts = storedHash.split("$");
  const iterations = parseInt(parts[1] || String(PASSWORD_PBKDF2_ITERATIONS), 10);
  const expectedHex = parts[2] || "";
  if (!Number.isFinite(iterations) || iterations < 1000 || !expectedHex) return false;
  const derived = crypto.pbkdf2Sync(rawPassword, Buffer.from(salt, "utf8"), iterations, 32, "sha256").toString("hex");
  if (derived.length !== expectedHex.length) return false;
  return crypto.timingSafeEqual(Buffer.from(derived, "hex"), Buffer.from(expectedHex, "hex"));
}

function isValidDocId(id) {
  return typeof id === "string" && /^[a-zA-Z0-9_-]{1,128}$/.test(id);
}

const DEFAULT_ALLOWED_ORIGINS = new Set([
  "https://gen-lang-client-0012111168.web.app",
  "https://gen-lang-client-0012111168.firebaseapp.com",
  "https://stockora-app.web.app",
  "https://stockora-app.firebaseapp.com",
]);
const VERIFIED_DOMAIN_CACHE = new Map();

function hashClientIp(req) {
  const rawFwd = String(req.headers["x-forwarded-for"] || req.ip || "unknown").split(",")[0].trim();
  return crypto.createHash("sha256").update(`stockora_ip:${rawFwd}`).digest("hex").slice(0, 24);
}

function getSafePortalBaseUrl() {
  const raw = String(process.env.STOCKORA_PORTAL_URL || "https://gen-lang-client-0012111168.web.app").trim();
  try {
    const parsed = new URL(raw);
    if (parsed.protocol === "https:") return parsed.origin;
  } catch (_) {}
  return "https://gen-lang-client-0012111168.web.app";
}

function setSecurityResponseHeaders(res) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
  res.setHeader("Vary", "Origin");
}

async function recordSecurityAudit(db, {
  companyId = null,
  actorUid = null,
  action,
  outcome = "ALLOWED",
  severity = "INFO",
  req = null,
  detail = "",
}) {
  try {
    const now = Date.now();
    const ipHash = req ? hashClientIp(req) : "server";
    const origin = req && req.headers && req.headers.origin ? String(req.headers.origin).slice(0, 120) : "native";
    const docId = `secaud_${crypto.randomBytes(8).toString("hex")}`;
    await db.collection("_securityAuditLogs").doc(docId).set({
      companyId: isValidDocId(companyId) ? companyId : null,
      actorUid: actorUid ? String(actorUid).slice(0, 128) : null,
      action: String(action || "SECURITY_EVENT").slice(0, 64),
      outcome: String(outcome).slice(0, 32),
      severity: String(severity).slice(0, 24),
      ipHash,
      origin,
      detail: String(detail || "").slice(0, 240),
      recordedAtEpochMs: now,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });
  } catch (err) {
    console.warn("recordSecurityAudit warning:", err?.message || err);
  }
}

async function isVerifiedCustomOrigin(db, originHeader) {
  if (!originHeader || typeof originHeader !== "string") return false;
  let parsed;
  try {
    parsed = new URL(originHeader);
  } catch (_) {
    return false;
  }
  const normalizedOrigin = parsed.origin.toLowerCase();
  if (DEFAULT_ALLOWED_ORIGINS.has(normalizedOrigin)) return true;

  const extra = String(process.env.ALLOWED_PORTAL_ORIGINS || "")
    .split(",")
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean);
  if (extra.includes(normalizedOrigin)) return true;

  if (
    parsed.protocol === "http:" &&
    ["localhost", "127.0.0.1"].includes(parsed.hostname.toLowerCase())
  ) {
    return true;
  }

  if (parsed.protocol !== "https:") return false;
  const host = parsed.hostname.toLowerCase();
  if (/^ais-(dev|pre)-[a-z0-9-]+\.asia-southeast1\.run\.app$/.test(host)) {
    return true;
  }
  if (/^(gen-lang-client-0012111168|stockora-app)\.(web\.app|firebaseapp\.com)$/.test(host)) {
    return true;
  }

  const cached = VERIFIED_DOMAIN_CACHE.get(host);
  const now = Date.now();
  if (cached && cached.expiresAt > now) {
    return cached.verified;
  }

  try {
    const snap = await db
      .collectionGroup("customDomains")
      .where("hostname", "==", host)
      .where("verificationStatus", "==", "VERIFIED")
      .where("tlsStatus", "==", "ACTIVE")
      .limit(1)
      .get();
    const ok = !snap.empty;
    VERIFIED_DOMAIN_CACHE.set(host, { verified: ok, expiresAt: now + 60_000 });
    return ok;
  } catch (_) {
    return false;
  }
}

async function applyStrictCors(db, req, res, endpointName) {
  setSecurityResponseHeaders(res);
  const origin = req.headers.origin;
  if (!origin) {
    if (req.method === "OPTIONS") {
      res.status(204).send("");
      return false;
    }
    return true;
  }
  const allowed = await isVerifiedCustomOrigin(db, origin);
  if (!allowed) {
    await recordSecurityAudit(db, {
      action: `${endpointName}_CORS_BLOCKED`,
      outcome: "DENIED",
      severity: "WARNING",
      req,
      detail: `Blocked untrusted or unverified origin: ${String(origin).slice(0, 120)}`,
    });
    res.status(403).json({ error: "Origin is not verified or allowed for STOCKORA SaaS API." });
    return false;
  }
  res.setHeader("Access-Control-Allow-Origin", origin);
  res.setHeader("Access-Control-Allow-Credentials", "true");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Requested-With, X-Stockora-Device-Id");
  if (req.method === "OPTIONS") {
    res.status(204).send("");
    return false;
  }
  return true;
}

async function enforceRateLimit(db, req, res, { scope, subjectKey, maxRequests, windowMs, actorUid = null }) {
  const rawBucket = `${scope}_${subjectKey || hashClientIp(req)}`.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 120);
  const ref = db.collection("_securityRateLimits").doc(rawBucket);
  const now = Date.now();
  try {
    const result = await db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      const data = snap.exists ? snap.data() : null;
      if (!data || !data.windowStartMs || now - data.windowStartMs >= windowMs) {
        tx.set(ref, {
          scope,
          windowStartMs: now,
          count: 1,
          updatedEpochMs: now,
        });
        return { allowed: true, retryAfterSec: 0 };
      }
      const nextCount = Number(data.count || 0) + 1;
      if (nextCount > maxRequests) {
        const retryAfterSec = Math.max(1, Math.ceil((data.windowStartMs + windowMs - now) / 1000));
        return { allowed: false, retryAfterSec };
      }
      tx.update(ref, { count: nextCount, updatedEpochMs: now });
      return { allowed: true, retryAfterSec: 0 };
    });
    if (!result.allowed) {
      res.setHeader("Retry-After", String(result.retryAfterSec));
      await recordSecurityAudit(db, {
        actorUid,
        action: `RATE_LIMIT_${scope}`,
        outcome: "RATE_LIMITED",
        severity: "WARNING",
        req,
        detail: `Exceeded ${maxRequests} req/${Math.round(windowMs / 1000)}s`,
      });
      res.status(429).json({
        error: "Rate limit exceeded. Please wait briefly before retrying.",
        retryAfterSeconds: result.retryAfterSec,
      });
      return false;
    }
    return true;
  } catch (err) {
    console.warn("enforceRateLimit fallback warning:", err?.message || err);
    return true;
  }
}

async function authenticateBearer(req, db = null) {
  const authHeader = req.headers.authorization || "";
  if (!authHeader.startsWith("Bearer ")) {
    throw { status: 401, message: "Missing Bearer Firebase ID token." };
  }
  const idToken = authHeader.slice(7).trim();
  if (!idToken) {
    throw { status: 401, message: "Empty Bearer Firebase ID token." };
  }
  const decoded = await admin.auth().verifyIdToken(idToken, true);
  if (db && decoded.sessionId && isValidDocId(decoded.companyId)) {
    if (decoded.sessionExpiresAtEpochMs && Date.now() > Number(decoded.sessionExpiresAtEpochMs)) {
      throw { status: 401, message: "PIN session expired. Please sign in again." };
    }
    const memberSnap = await db.collection("companies").doc(decoded.companyId).collection("members").doc(decoded.uid).get();
    if (!memberSnap.exists) {
      throw { status: 401, message: "Session member record no longer exists." };
    }
    const m = memberSnap.data() || {};
    if (!m.active || m.softDeleted === true || (m.accountStatus && m.accountStatus !== "ACTIVE")) {
      throw { status: 403, message: "Staff account has been deactivated or deleted." };
    }
    if (m.sessionExpiresAtEpochMs && Date.now() > Number(m.sessionExpiresAtEpochMs)) {
      throw { status: 401, message: "PIN session expired. Please sign in again." };
    }
    if (m.activeSessionId && m.activeSessionId !== decoded.sessionId) {
      throw { status: 401, message: "Session revoked or superseded by a newer login." };
    }
  }
  return decoded;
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
    await recordSecurityAudit(db, {
      companyId,
      actorUid: uid,
      action: "TENANT_ACCESS_DENIED",
      outcome: "DENIED",
      severity: "WARNING",
      detail: "Authenticated user attempted access to non-member company",
    });
    throw { status: 403, message: "Forbidden: user does not belong to this tenant." };
  }
  const memberSnap = await companyRef.collection("members").doc(uid).get();
  return {
    companyRef,
    company,
    member: memberSnap.exists ? memberSnap.data() : null,
  };
}

async function isSuperAdminUid(db, decoded) {
  if (!decoded || !decoded.uid) return false;
  if (decoded.superAdmin === true) return true;
  try {
    const snap = await db.collection("admins").doc(decoded.uid).get();
    return snap.exists;
  } catch (_) {
    return false;
  }
}

exports.healthStatus = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "healthStatus"))) return;
  const started = Date.now();
  let dbReachable = true;
  try {
    await db.collection("platformConfig").doc("billingCatalog").get();
  } catch (_) {
    dbReachable = false;
  }
  const latencyMs = Math.max(1, Date.now() - started);
  return res.status(dbReachable ? 200 : 503).json({
    service: "stockora-saas-api",
    version: "6.0.0-global-saas",
    databaseId: FIRESTORE_DB_ID,
    firestoreReachable: dbReachable,
    latencyMs,
    securityControls: ["STRICT_CORS", "RATE_LIMIT", "TOKEN_REVOCATION_CHECK", "CUSTOM_DOMAIN_LOCK", "ZERO_LEDGER_PRIVACY"],
    status: dbReachable ? "OK" : "DEGRADED",
    timestampEpochMs: Date.now(),
  });
});

exports.staffPinLogin = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "staffPinLogin"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  if (!(await enforceRateLimit(db, req, res, { scope: "staffPinLogin", maxRequests: 20, windowMs: 300_000 }))) {
    return;
  }
  const body = req.body || {};
  const { companyId: optionalCompanyId, employeeId, identifier, username, email, pin, password, authMode } = body;
  const rawIdentifier = String(identifier || employeeId || username || email || "").trim();
  const isPasswordMode = String(authMode || "").toUpperCase() === "PASSWORD" ||
    (typeof password === "string" && password.length > 0 && !String(pin || "").trim());

  const rawPin = String(pin || "").trim();
  const rawPassword = typeof password === "string" ? password : "";

  if (!rawIdentifier) {
    return res.status(400).json({ error: "Employee ID, username, or email is required." });
  }
  if (isPasswordMode) {
    if (!isValidPasswordFormat(rawPassword)) {
      return res.status(400).json({ error: "Valid password (6–64 characters) is required." });
    }
  } else if (!isValidPinFormat(rawPin)) {
    return res.status(400).json({ error: "Valid Employee ID and 4–8 digit PIN are required." });
  }

  const normEmployeeId = normalizeEmployeeId(rawIdentifier);
  const normUsername = normalizeUsername(rawIdentifier);
  const normEmail = rawIdentifier.includes("@") ? rawIdentifier.toLowerCase() : "";

  try {
    let memberDoc = null;
    const findMemberInScope = async (scopeRef, isGroup) => {
      if (normEmployeeId && !rawIdentifier.includes("@")) {
        const empSnap = await scopeRef.where("employeeId", "==", normEmployeeId).limit(5).get();
        if (empSnap.size > 1) return { conflict: "employeeId" };
        if (empSnap.size === 1) return { doc: empSnap.docs[0] };
      }
      if (normUsername && !rawIdentifier.includes("@")) {
        const usrSnap = await scopeRef.where("username", "==", normUsername).limit(5).get();
        if (usrSnap.size > 1) return { conflict: isGroup ? "username" : null, doc: usrSnap.docs[0] };
        if (usrSnap.size === 1) return { doc: usrSnap.docs[0] };
      }
      if (normEmail) {
        const emlSnap = await scopeRef.where("email", "==", normEmail).limit(5).get();
        if (emlSnap.size > 1) return { conflict: "email" };
        if (emlSnap.size === 1) return { doc: emlSnap.docs[0] };
      }
      return { doc: null };
    };

    if (optionalCompanyId && isValidDocId(String(optionalCompanyId).trim())) {
      const explicitCompanyId = String(optionalCompanyId).trim();
      const found = await findMemberInScope(
        db.collection("companies").doc(explicitCompanyId).collection("members"),
        false
      );
      memberDoc = found.doc || null;
    } else {
      const found = await findMemberInScope(db.collectionGroup("members"), true);
      if (found.conflict === "employeeId") {
        await recordSecurityAudit(db, {
          action: "PIN_LOGIN_DUPLICATE_EMPLOYEE_ID",
          outcome: "CONFLICT",
          severity: "WARNING",
          req,
          detail: `Multiple legacy member records share Employee ID ${normEmployeeId}`,
        });
        return res.status(409).json({
          error: "Duplicate legacy Employee ID detected across workspaces. Contact your Company Admin to upgrade your Employee ID.",
        });
      }
      if (found.conflict === "username" || found.conflict === "email") {
        return res.status(409).json({
          error: "Multiple accounts share this login identifier. Sign in using your globally unique Employee ID instead.",
        });
      }
      memberDoc = found.doc || null;
    }

    if (!memberDoc) {
      await recordSecurityAudit(db, {
        action: isPasswordMode ? "PASSWORD_LOGIN_UNKNOWN_USER" : "PIN_LOGIN_UNKNOWN_EMPLOYEE",
        outcome: "DENIED",
        severity: "INFO",
        req,
        detail: `No account matched identifier ${rawIdentifier.slice(0, 64)}`,
      });
      return res.status(401).json({
        error: isPasswordMode ? "Invalid login credentials." : "Invalid Employee ID or PIN.",
      });
    }

    const member = memberDoc.data() || {};
    const resolvedCompanyId = String(member.companyId || memberDoc.ref.parent.parent?.id || "").trim();
    if (!isValidDocId(resolvedCompanyId)) {
      return res.status(401).json({ error: "Account company association is invalid. Contact your Company Admin." });
    }

    const companySnap = await db.collection("companies").doc(resolvedCompanyId).get();
    if (!companySnap.exists) {
      return res.status(401).json({ error: "Associated company workspace not found." });
    }
    const company = companySnap.data() || {};
    const now = Date.now();

    if (member.softDeleted === true || member.accountStatus === "DELETED") {
      return res.status(403).json({
        error: "This user account has been removed/revoked. Contact your Company Admin.",
      });
    }
    if (!member.active || (member.accountStatus && member.accountStatus !== "ACTIVE")) {
      return res.status(403).json({
        error: `Account is ${member.accountStatus || "INACTIVE"}. Contact your Company Admin.`,
      });
    }
    if (member.lockedUntilEpochMs && member.lockedUntilEpochMs > now) {
      const minsLeft = Math.max(1, Math.ceil((member.lockedUntilEpochMs - now) / 60000));
      return res.status(423).json({
        error: `Account temporarily locked after repeated incorrect attempts. Try again in ${minsLeft} minute(s) or contact your Company Admin to unlock.`,
        lockedUntilEpochMs: member.lockedUntilEpochMs,
      });
    }

    if (isPasswordMode) {
      if (!member.passwordHash || !member.passwordSalt) {
        return res.status(401).json({
          error: "Individual password has not been set for this account yet. Use PIN login or contact your Company Admin.",
        });
      }
    } else if (!member.pinHash || !member.pinSalt) {
      return res.status(401).json({
        error: "Individual PIN has not been set for this account yet. Use Password login or contact your Company Admin.",
      });
    }

    const ok = isPasswordMode
      ? verifyPassword(rawPassword, member.passwordSalt, member.passwordHash)
      : verifyPin(rawPin, member.pinSalt, member.pinHash);
    const memberUid = String(member.userId || memberDoc.id);
    const effectiveEmpId = member.employeeId || normEmployeeId || memberUid;
    const memberUids = Array.isArray(member.memberUids) && member.memberUids.length
      ? member.memberUids
      : (Array.isArray(company.memberUids) ? company.memberUids : [memberUid]);

    if (!ok) {
      const nextAttempts = Number(member.failedPinAttempts || 0) + 1;
      const lockedUntil = nextAttempts >= MAX_ATTEMPTS ? now + LOCKOUT_MS : null;
      await memberDoc.ref.update({
        failedPinAttempts: nextAttempts,
        lockedUntilEpochMs: lockedUntil,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await db.collection(`companies/${resolvedCompanyId}/staffSecurityEvents`).add({
        companyId: resolvedCompanyId,
        memberUid,
        employeeId: effectiveEmpId,
        displayName: member.displayName || "Employee",
        eventType: lockedUntil
          ? (isPasswordMode ? "PASSWORD_LOCKED" : "PIN_LOCKED")
          : (isPasswordMode ? "PASSWORD_FAILED" : "PIN_FAILED"),
        success: false,
        detail: lockedUntil
          ? `Account locked for 15m after ${nextAttempts}/${MAX_ATTEMPTS} invalid ${isPasswordMode ? "password" : "PIN"} attempts`
          : `Failed ${isPasswordMode ? "password" : "PIN"} attempt ${nextAttempts}/${MAX_ATTEMPTS}`,
        actorUid: memberUid,
        memberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      if (lockedUntil) {
        await db.collection(`companies/${resolvedCompanyId}/auditLogs`).add({
          companyId: resolvedCompanyId,
          actorUid: memberUid,
          actorName: member.displayName || effectiveEmpId,
          action: "ACCOUNT_LOCKED",
          entityType: "CompanyMember",
          entityId: memberUid,
          summary: `Account ${member.displayName || effectiveEmpId} (${effectiveEmpId}) locked after ${MAX_ATTEMPTS} failed ${isPasswordMode ? "password" : "PIN"} attempts`,
          memberUids,
          createdAt: admin.firestore.FieldValue.serverTimestamp(),
        });
      }
      return res.status(lockedUntil ? 423 : 401).json({
        error: lockedUntil
          ? `Too many incorrect ${isPasswordMode ? "password" : "PIN"} attempts. Account locked for 15 minutes.`
          : `Invalid credentials (${Math.max(0, MAX_ATTEMPTS - nextAttempts)} attempt(s) left).`,
        remainingAttempts: Math.max(0, MAX_ATTEMPTS - nextAttempts),
        lockedUntilEpochMs: lockedUntil,
      });
    }

    const sessionId = `sess_${crypto.randomBytes(12).toString("hex")}`;
    const sessionExpiresAtEpochMs = now + PIN_SESSION_TTL_MS;
    const memberUpdates = {
      failedPinAttempts: 0,
      lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
      lastLoginEpochMs: now,
      activeSessionId: sessionId,
      sessionExpiresAtEpochMs,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    };
    if (!isPasswordMode && !String(member.pinHash).startsWith("pbkdf2$")) {
      const upgraded = generatePinCredential(rawPin);
      memberUpdates.pinSalt = upgraded.salt;
      memberUpdates.pinHash = upgraded.hash;
    }
    await memberDoc.ref.update(memberUpdates);

    if (!Array.isArray(company.memberUids) || !company.memberUids.includes(memberUid)) {
      await companySnap.ref.update({
        memberUids: admin.firestore.FieldValue.arrayUnion(memberUid),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    }
    const profileRef = db.collection("userProfiles").doc(memberUid);
    const profileSnap = await profileRef.get();
    if (profileSnap.exists) {
      const existingProfile = profileSnap.data() || {};
      const profileUpdate = {
        activeCompanyId: resolvedCompanyId,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (!existingProfile.displayName) {
        profileUpdate.displayName = member.displayName || effectiveEmpId;
      }
      if (!existingProfile.email && member.email) {
        profileUpdate.email = member.email;
      }
      await profileRef.set(profileUpdate, { merge: true });
    } else {
      await profileRef.set({
        userId: memberUid,
        displayName: member.displayName || effectiveEmpId,
        email: member.email || null,
        activeCompanyId: resolvedCompanyId,
        languageCode: company.languageCode || "en",
        themeMode: "LIGHT",
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      }, { merge: true });
    }

    await db.collection(`companies/${resolvedCompanyId}/staffSecurityEvents`).add({
      companyId: resolvedCompanyId,
      memberUid,
      employeeId: effectiveEmpId,
      displayName: member.displayName || "Employee",
      eventType: "LOGIN_SUCCESS",
      success: true,
      sessionId,
      detail: `Signed in with ${isPasswordMode ? "Individual Password" : "Individual PIN"} (${member.role || "STAFF"})`,
      actorUid: memberUid,
      memberUids,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    await db.collection(`companies/${resolvedCompanyId}/auditLogs`).add({
      companyId: resolvedCompanyId,
      actorUid: memberUid,
      actorName: member.displayName || effectiveEmpId,
      action: isPasswordMode ? "PASSWORD_LOGIN_SUCCESS" : "PIN_LOGIN_SUCCESS",
      entityType: "CompanyMember",
      entityId: memberUid,
      summary: `${member.displayName || effectiveEmpId} (${effectiveEmpId}, ${member.role || "STAFF"}) signed in via ${isPasswordMode ? "Password" : "PIN"}`,
      memberUids,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    const customToken = await admin.auth().createCustomToken(memberUid, {
      companyId: resolvedCompanyId,
      role: member.role || "STAFF",
      employeeId: effectiveEmpId,
      sessionId,
      sessionExpiresAtEpochMs,
    });

    return res.status(200).json({
      customToken,
      companyId: resolvedCompanyId,
      companyName: company.name || resolvedCompanyId,
      role: member.role || "STAFF",
      employeeId: effectiveEmpId,
      username: member.username || null,
      displayName: member.displayName || effectiveEmpId,
      memberUid,
      sessionId,
      sessionExpiresAtEpochMs,
      authMethod: isPasswordMode ? "PASSWORD" : "PIN",
      forcePinChange: Boolean(member.forcePinChange),
      forcePasswordChange: Boolean(member.forcePasswordChange),
      databaseId: FIRESTORE_DB_ID,
    });
  } catch (err) {
    console.error("staffPinLogin error", err);
    return res.status(500).json({ error: "Authentication service error." });
  }
});

exports.logoutPinSession = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "logoutPinSession"))) return;
  if (req.method !== "POST") return res.status(405).json({ error: "Method not allowed" });
  try {
    const decoded = await authenticateBearer(req, db);
    const { companyId } = req.body || {};
    const targetCompanyId = isValidDocId(companyId) ? companyId : decoded.companyId;
    if (isValidDocId(targetCompanyId)) {
      const mRef = db.collection("companies").doc(targetCompanyId).collection("members").doc(decoded.uid);
      const mSnap = await mRef.get();
      if (mSnap.exists) {
        const m = mSnap.data() || {};
        await mRef.update({
          activeSessionId: null,
          sessionExpiresAtEpochMs: null,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        });
        await db.collection(`companies/${targetCompanyId}/staffSecurityEvents`).add({
          companyId: targetCompanyId,
          memberUid: decoded.uid,
          employeeId: m.employeeId || "",
          displayName: m.displayName || "Employee",
          eventType: "SESSION_LOGOUT",
          success: true,
          detail: "User signed out & cleared active PIN session",
          actorUid: decoded.uid,
          memberUids: m.memberUids || [decoded.uid],
          createdAt: admin.firestore.FieldValue.serverTimestamp(),
        });
      }
    }
    return res.status(200).json({ signedOut: true });
  } catch (err) {
    if (err && err.status) return res.status(err.status).json({ error: err.message });
    return res.status(500).json({ error: "Unable to clear session." });
  }
});

exports.manageMemberSecurity = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "manageMemberSecurity"))) return;
  if (req.method !== "POST") return res.status(405).json({ error: "Method not allowed" });
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "manageMemberSecurity", subjectKey: decoded.uid, maxRequests: 40, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId, action, payload = {} } = req.body || {};
    if (!isValidDocId(companyId) || !action) {
      return res.status(400).json({ error: "Valid companyId and action are required." });
    }
    const { companyRef, company, member: actorMember } = await requireCompanyMembership(db, companyId, decoded.uid);
    const actorRole = actorMember ? actorMember.role : (company.ownerId === decoded.uid ? "COMPANY_ADMIN" : "STAFF");
    const actorIsAdmin = actorMember
      ? (actorMember.active !== false && actorRole === "COMPANY_ADMIN")
      : company.ownerId === decoded.uid;

    if (action === "CHANGE_OWN_PIN") {
      if (!actorMember || actorMember.softDeleted === true || actorMember.accountStatus === "DELETED" || actorMember.active === false) {
        return res.status(403).json({ error: "Active member profile not found in workspace." });
      }
      const now = Date.now();
      if (actorMember.lockedUntilEpochMs && actorMember.lockedUntilEpochMs > now) {
        return res.status(423).json({ error: "Locked accounts cannot change PIN. Contact your Company Admin to unlock first." });
      }
      const currentPin = String(payload.currentPin || "").trim();
      const newPin = String(payload.newPin || "").trim();
      const confirmPin = payload.confirmPin !== undefined ? String(payload.confirmPin).trim() : newPin;
      if (!isValidPinFormat(newPin)) {
        return res.status(400).json({ error: "PIN must be 4–8 numeric digits." });
      }
      if (newPin !== confirmPin) {
        return res.status(400).json({ error: "New PIN and Confirm PIN do not match." });
      }
      if (actorMember.pinHash && actorMember.pinSalt && !verifyPin(currentPin, actorMember.pinSalt, actorMember.pinHash)) {
        return res.status(401).json({ error: "Current PIN verification failed." });
      }
      const cred = generatePinCredential(newPin);
      const memberUids = Array.isArray(company.memberUids) ? company.memberUids : [decoded.uid];
      await companyRef.collection("members").doc(decoded.uid).update({
        pinSalt: cred.salt,
        pinHash: cred.hash,
        forcePinChange: false,
        failedPinAttempts: 0,
        lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: decoded.uid,
        employeeId: actorMember.employeeId || "",
        displayName: actorMember.displayName || "Employee",
        eventType: "PIN_CHANGED",
        success: true,
        detail: "User updated own individual PIN",
        actorUid: decoded.uid,
        memberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember.displayName || decoded.uid,
        action: "PIN_CHANGED",
        entityType: "CompanyMember",
        entityId: decoded.uid,
        summary: `Updated individual PIN for ${actorMember.displayName || decoded.uid}`,
        memberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, memberUid: decoded.uid });
    }

    if (action === "CHANGE_OWN_PASSWORD") {
      if (!actorMember || actorMember.softDeleted === true || actorMember.accountStatus === "DELETED" || actorMember.active === false) {
        return res.status(403).json({ error: "Active member profile not found in workspace." });
      }
      const now = Date.now();
      if (actorMember.lockedUntilEpochMs && actorMember.lockedUntilEpochMs > now) {
        return res.status(423).json({ error: "Locked accounts cannot change password. Contact your Company Admin to unlock first." });
      }
      const currentPassword = typeof payload.currentPassword === "string" ? payload.currentPassword : "";
      const newPassword = typeof payload.newPassword === "string" ? payload.newPassword : "";
      const confirmPassword = payload.confirmPassword !== undefined ? String(payload.confirmPassword) : newPassword;
      if (!isValidPasswordFormat(newPassword)) {
        return res.status(400).json({ error: "New password must be 6–64 characters." });
      }
      if (newPassword !== confirmPassword) {
        return res.status(400).json({ error: "New password and Confirm password do not match." });
      }
      if (actorMember.passwordHash && actorMember.passwordSalt && !verifyPassword(currentPassword, actorMember.passwordSalt, actorMember.passwordHash)) {
        return res.status(401).json({ error: "Current password verification failed." });
      }
      const cred = generatePasswordCredential(newPassword);
      const memberUids = Array.isArray(company.memberUids) ? company.memberUids : [decoded.uid];
      await companyRef.collection("members").doc(decoded.uid).update({
        passwordSalt: cred.salt,
        passwordHash: cred.hash,
        forcePasswordChange: false,
        failedPinAttempts: 0,
        lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: decoded.uid,
        employeeId: actorMember.employeeId || "",
        displayName: actorMember.displayName || "Employee",
        eventType: "PASSWORD_CHANGED",
        success: true,
        detail: "User updated own individual password",
        actorUid: decoded.uid,
        memberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember.displayName || decoded.uid,
        action: "PASSWORD_CHANGED",
        entityType: "CompanyMember",
        entityId: decoded.uid,
        summary: `Updated individual password for ${actorMember.displayName || decoded.uid}`,
        memberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, memberUid: decoded.uid });
    }

    if (!actorIsAdmin) {
      await recordSecurityAudit(db, {
        companyId,
        actorUid: decoded.uid,
        action: `UNAUTHORIZED_${String(action).slice(0, 32)}`,
        outcome: "DENIED",
        severity: "WARNING",
        req,
        detail: `Role ${actorRole} attempted Admin security action ${action}`,
      });
      return res.status(403).json({ error: `Role '${actorRole}' is not authorized to perform Admin user/credential security operations.` });
    }

    const baseMembers = Array.from(new Set([...(Array.isArray(company.memberUids) ? company.memberUids : []), decoded.uid]));

    if (action === "CREATE_USER") {
      const displayName = String(payload.displayName || "").trim().slice(0, 80);
      const role = VALID_MEMBER_ROLES.has(payload.role) ? payload.role : "STAFF";
      const rawPin = String(payload.pin || "").trim();
      const confirmPin = payload.confirmPin !== undefined ? String(payload.confirmPin).trim() : rawPin;
      const rawPassword = typeof payload.password === "string" ? payload.password : "";
      const confirmPassword = payload.confirmPassword !== undefined ? String(payload.confirmPassword) : rawPassword;
      const rawUsername = String(payload.username || "").trim();

      if (displayName.length < 2) {
        return res.status(400).json({ error: "Full Name is required (min 2 chars)." });
      }
      if (!isValidUsernameFormat(rawUsername)) {
        return res.status(400).json({ error: "Username must be 3–40 characters (letters, digits, dot, underscore, dash)." });
      }
      if (!rawPin && !rawPassword) {
        return res.status(400).json({ error: "Provide an Individual PIN (4–8 digits) or Password (6–64 chars)." });
      }
      if (rawPin) {
        if (!isValidPinFormat(rawPin)) {
          return res.status(400).json({ error: "Individual PIN must be 4–8 numeric digits." });
        }
        if (rawPin !== confirmPin) {
          return res.status(400).json({ error: "PIN and Confirm PIN do not match." });
        }
      }
      if (rawPassword) {
        if (!isValidPasswordFormat(rawPassword)) {
          return res.status(400).json({ error: "Password must be 6–64 characters." });
        }
        if (rawPassword !== confirmPassword) {
          return res.status(400).json({ error: "Password and Confirm Password do not match." });
        }
      }

      const targetUid = isValidDocId(String(payload.userId || "").trim())
        ? String(payload.userId).trim()
        : `usr_${crypto.randomBytes(6).toString("hex")}`;
      let employeeId = normalizeEmployeeId(payload.employeeId);
      if (!employeeId) {
        employeeId = await generateGloballyUniqueEmployeeId(db, companyId);
      } else {
        const dupSnap = await db.collectionGroup("members").where("employeeId", "==", employeeId).limit(1).get();
        if (!dupSnap.empty) {
          return res.status(409).json({ error: `Employee ID ${employeeId} already exists. Generate a unique Employee ID.` });
        }
      }
      const normUsername = normalizeUsername(rawUsername);
      if (normUsername) {
        const dupUserSnap = await companyRef.collection("members").where("username", "==", normUsername).limit(5).get();
        const activeDup = dupUserSnap.docs.some((d) => !(d.data() || {}).softDeleted);
        if (activeDup) {
          return res.status(409).json({ error: `Username '${normUsername}' is already taken in this company.` });
        }
      }

      const pinCred = rawPin ? generatePinCredential(rawPin) : null;
      const pwdCred = rawPassword ? generatePasswordCredential(rawPassword) : null;
      const requestedStatus = VALID_ACCOUNT_STATUSES.has(payload.accountStatus) && payload.accountStatus !== "DELETED"
        ? payload.accountStatus
        : "ACTIVE";
      const isActive = requestedStatus === "ACTIVE";
      const nextMemberUids = Array.from(new Set([...baseMembers, targetUid])).slice(0, 50);
      const permissions = Array.isArray(payload.permissions) && payload.permissions.length
        ? payload.permissions
        : roleDefaultPermissions(role);
      const memberDocData = {
        companyId,
        userId: targetUid,
        email: String(payload.email || "").trim().toLowerCase().slice(0, 120) || null,
        username: normUsername || null,
        displayName,
        role,
        permissions,
        employeeId,
        mobile: String(payload.mobile || "").trim().slice(0, 32) || null,
        designation: String(payload.designation || "").trim().slice(0, 80) || null,
        department: String(payload.department || "").trim().slice(0, 80) || null,
        accountStatus: requestedStatus,
        active: isActive,
        pinSalt: pinCred ? pinCred.salt : null,
        pinHash: pinCred ? pinCred.hash : null,
        passwordSalt: pwdCred ? pwdCred.salt : null,
        passwordHash: pwdCred ? pwdCred.hash : null,
        failedPinAttempts: 0,
        lockedUntilEpochMs: null,
        forcePinChange: Boolean(payload.forcePinChange),
        forcePasswordChange: Boolean(payload.forcePasswordChange),
        softDeleted: false,
        assignedModules: Array.isArray(payload.assignedModules) ? payload.assignedModules.slice(0, 30) : [],
        memberUids: nextMemberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      Object.keys(memberDocData).forEach((k) => memberDocData[k] === null && delete memberDocData[k]);
      await companyRef.collection("members").doc(targetUid).set(memberDocData);
      await companyRef.update({
        memberUids: nextMemberUids,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      const credLabel = [pinCred ? "PIN" : null, pwdCred ? "Password" : null].filter(Boolean).join(" & ");
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId,
        displayName,
        eventType: "USER_CREATED",
        success: true,
        detail: `Created ${role} user ${displayName} (${employeeId}) with salted ${credLabel}`,
        actorUid: decoded.uid,
        memberUids: nextMemberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: "USER_CREATED",
        entityType: "CompanyMember",
        entityId: targetUid,
        summary: `Created user ${displayName} (${employeeId}, ${role}) with ${credLabel}`,
        memberUids: nextMemberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ created: true, memberUid: targetUid, employeeId });
    }

    const targetUid = String(payload.memberUid || "").trim();
    if (!isValidDocId(targetUid) && action !== "MIGRATE_EMPLOYEE_IDS") {
      return res.status(400).json({ error: "Valid memberUid is required." });
    }

    if (action === "MIGRATE_EMPLOYEE_IDS") {
      const membersSnap = await companyRef.collection("members").get();
      const seenIds = new Set();
      let migratedCount = 0;
      for (const mDoc of membersSnap.docs) {
        const m = mDoc.data() || {};
        const curEmpId = normalizeEmployeeId(m.employeeId);
        let duplicateElsewhere = false;
        if (curEmpId) {
          if (seenIds.has(curEmpId)) duplicateElsewhere = true;
          else {
            const globalMatches = await db.collectionGroup("members").where("employeeId", "==", curEmpId).limit(2).get();
            if (globalMatches.size > 1) duplicateElsewhere = true;
          }
        }
        if (!curEmpId || duplicateElsewhere) {
          const freshId = await generateGloballyUniqueEmployeeId(db, companyId);
          seenIds.add(freshId);
          await mDoc.ref.update({
            employeeId: freshId,
            updatedAt: admin.firestore.FieldValue.serverTimestamp(),
          });
          migratedCount += 1;
        } else {
          seenIds.add(curEmpId);
        }
      }
      return res.status(200).json({ migratedCount });
    }

    const targetRef = companyRef.collection("members").doc(targetUid);
    const targetSnap = await targetRef.get();
    if (!targetSnap.exists) {
      return res.status(404).json({ error: "Target user not found in this company." });
    }
    const target = targetSnap.data() || {};

    const countOtherActiveAdmins = async () => {
      const snap = await companyRef.collection("members").get();
      return snap.docs.filter((d) => {
        if (d.id === targetUid) return false;
        const m = d.data() || {};
        return !m.softDeleted && m.active !== false && m.accountStatus === "ACTIVE" && m.role === "COMPANY_ADMIN";
      }).length;
    };

    if (action === "UPDATE_USER") {
      const nextRole = VALID_MEMBER_ROLES.has(payload.role) ? payload.role : target.role;
      const roleChanged = nextRole !== target.role;
      const nextStatus = VALID_ACCOUNT_STATUSES.has(payload.accountStatus) && payload.accountStatus !== "DELETED"
        ? payload.accountStatus
        : (target.accountStatus || "ACTIVE");
      const nextActive = nextStatus === "ACTIVE";
      const nextName = String(payload.displayName || target.displayName || "").trim().slice(0, 80);
      if (nextName.length < 2) {
        return res.status(400).json({ error: "Full Name is required (min 2 chars)." });
      }

      if (target.role === "COMPANY_ADMIN" && target.active !== false && !target.softDeleted) {
        if (nextRole !== "COMPANY_ADMIN" || !nextActive) {
          const otherAdmins = await countOtherActiveAdmins();
          if (otherAdmins === 0) {
            return res.status(409).json({ error: "Cannot downgrade or deactivate the last active Company Admin." });
          }
        }
      }
      if (targetUid === company.ownerId && !nextActive) {
        return res.status(403).json({ error: "Primary Company Owner account cannot be deactivated." });
      }

      let nextEmpId = target.employeeId || "";
      if (payload.employeeId !== undefined) {
        const candidateEmpId = normalizeEmployeeId(payload.employeeId);
        if (!candidateEmpId) {
          return res.status(400).json({ error: "Employee ID cannot be empty." });
        }
        if (candidateEmpId !== normalizeEmployeeId(target.employeeId)) {
          const dupSnap = await db.collectionGroup("members").where("employeeId", "==", candidateEmpId).limit(2).get();
          const hasOther = dupSnap.docs.some((d) => d.ref.path !== targetRef.path);
          if (hasOther) {
            return res.status(409).json({ error: `Employee ID ${candidateEmpId} is already assigned.` });
          }
        }
        nextEmpId = candidateEmpId;
      }

      let nextUsername = target.username || null;
      if (payload.username !== undefined) {
        const rawUn = String(payload.username || "").trim();
        if (!isValidUsernameFormat(rawUn)) {
          return res.status(400).json({ error: "Username must be 3–40 characters (letters, digits, dot, underscore, dash)." });
        }
        const normUn = normalizeUsername(rawUn);
        if (normUn && normUn !== normalizeUsername(target.username)) {
          const dupUserSnap = await companyRef.collection("members").where("username", "==", normUn).limit(5).get();
          const hasOther = dupUserSnap.docs.some((d) => d.id !== targetUid && !(d.data() || {}).softDeleted);
          if (hasOther) {
            return res.status(409).json({ error: `Username '${normUn}' is already used in this company.` });
          }
        }
        nextUsername = normUn || null;
      }

      const nextPerms = Array.isArray(payload.permissions) && payload.permissions.length
        ? payload.permissions.slice(0, 20)
        : (roleChanged ? roleDefaultPermissions(nextRole) : (target.permissions || roleDefaultPermissions(nextRole)));

      const updateFields = {
        displayName: nextName,
        employeeId: nextEmpId || target.employeeId || null,
        username: nextUsername || admin.firestore.FieldValue.delete(),
        email: payload.email !== undefined ? (String(payload.email || "").trim().toLowerCase().slice(0, 120) || admin.firestore.FieldValue.delete()) : (target.email || admin.firestore.FieldValue.delete()),
        mobile: payload.mobile !== undefined ? (String(payload.mobile || "").trim().slice(0, 32) || admin.firestore.FieldValue.delete()) : (target.mobile || admin.firestore.FieldValue.delete()),
        designation: payload.designation !== undefined ? (String(payload.designation || "").trim().slice(0, 80) || admin.firestore.FieldValue.delete()) : (target.designation || admin.firestore.FieldValue.delete()),
        department: payload.department !== undefined ? (String(payload.department || "").trim().slice(0, 80) || admin.firestore.FieldValue.delete()) : (target.department || admin.firestore.FieldValue.delete()),
        role: nextRole,
        accountStatus: nextStatus,
        active: nextActive,
        permissions: nextPerms,
        assignedModules: Array.isArray(payload.assignedModules) ? payload.assignedModules.slice(0, 30) : (target.assignedModules || []),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (!nextActive && targetUid !== decoded.uid) {
        updateFields.activeSessionId = `revoked_${crypto.randomBytes(6).toString("hex")}`;
        updateFields.sessionExpiresAtEpochMs = 0;
      }
      await targetRef.update(updateFields);
      const actType = roleChanged ? "ROLE_CHANGED" : "USER_EDITED";
      const summary = `${roleChanged ? `Role changed ${target.role} -> ${nextRole} for` : "Updated user details for"} ${nextName} (${nextEmpId || targetUid})`;
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: nextEmpId || "",
        displayName: nextName,
        eventType: actType,
        success: true,
        detail: summary,
        actorUid: decoded.uid,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: actType,
        entityType: "CompanyMember",
        entityId: targetUid,
        previousValue: target.role,
        newValue: nextRole,
        summary,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, employeeId: nextEmpId, role: nextRole });
    }

    if (action === "SET_PIN" || action === "RESET_PIN") {
      const rawPin = String(payload.pin || "").trim();
      const confirmPin = String(payload.confirmPin || "").trim();
      if (!isValidPinFormat(rawPin)) return res.status(400).json({ error: "PIN must be 4–8 digits." });
      if (rawPin !== confirmPin) return res.status(400).json({ error: "PIN confirmation does not match." });
      const cred = generatePinCredential(rawPin);
      const hadPin = Boolean(target.pinHash);
      const eventType = hadPin ? "PIN_RESET" : "PIN_CREATED";
      const pinResetUpdates = {
        pinSalt: cred.salt,
        pinHash: cred.hash,
        failedPinAttempts: 0,
        lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
        forcePinChange: Boolean(payload.forcePinChange),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (hadPin && targetUid !== decoded.uid && target.activeSessionId) {
        pinResetUpdates.activeSessionId = `revoked_${crypto.randomBytes(6).toString("hex")}`;
        pinResetUpdates.sessionExpiresAtEpochMs = 0;
      }
      await targetRef.update(pinResetUpdates);
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: target.employeeId || "",
        displayName: target.displayName || "Employee",
        eventType,
        success: true,
        detail: `Admin ${hadPin ? "reset" : "created"} individual PIN for ${target.displayName || targetUid}`,
        actorUid: decoded.uid,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: eventType,
        entityType: "CompanyMember",
        entityId: targetUid,
        summary: `Admin ${hadPin ? "reset" : "created"} individual PIN for ${target.displayName || targetUid} (${target.employeeId || targetUid})`,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, eventType });
    }

    if (action === "SET_PASSWORD" || action === "RESET_PASSWORD") {
      const rawPassword = typeof payload.password === "string" ? payload.password : "";
      const confirmPassword = typeof payload.confirmPassword === "string" ? payload.confirmPassword : "";
      if (!isValidPasswordFormat(rawPassword)) {
        return res.status(400).json({ error: "Password must be 6–64 characters." });
      }
      if (rawPassword !== confirmPassword) {
        return res.status(400).json({ error: "Password and Confirm Password do not match." });
      }
      const cred = generatePasswordCredential(rawPassword);
      const hadPwd = Boolean(target.passwordHash);
      const eventType = hadPwd ? "PASSWORD_RESET" : "PASSWORD_SET";
      const pwdUpdates = {
        passwordSalt: cred.salt,
        passwordHash: cred.hash,
        failedPinAttempts: 0,
        lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
        forcePasswordChange: Boolean(payload.forcePasswordChange),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (hadPwd && targetUid !== decoded.uid && target.activeSessionId) {
        pwdUpdates.activeSessionId = `revoked_${crypto.randomBytes(6).toString("hex")}`;
        pwdUpdates.sessionExpiresAtEpochMs = 0;
      }
      await targetRef.update(pwdUpdates);
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: target.employeeId || "",
        displayName: target.displayName || "Employee",
        eventType,
        success: true,
        detail: `Admin ${hadPwd ? "reset" : "set"} individual password for ${target.displayName || targetUid}`,
        actorUid: decoded.uid,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: eventType,
        entityType: "CompanyMember",
        entityId: targetUid,
        summary: `Admin ${hadPwd ? "reset" : "set"} individual password for ${target.displayName || targetUid} (${target.employeeId || targetUid})`,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, eventType });
    }

    if (action === "UNLOCK_ACCOUNT") {
      await targetRef.update({
        failedPinAttempts: 0,
        lockedUntilEpochMs: admin.firestore.FieldValue.delete(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: target.employeeId || "",
        displayName: target.displayName || "Employee",
        eventType: "PIN_UNLOCKED",
        success: true,
        detail: `Admin unlocked lockout for ${target.displayName || targetUid}`,
        actorUid: decoded.uid,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: "ACCOUNT_UNLOCKED",
        entityType: "CompanyMember",
        entityId: targetUid,
        summary: `Unlocked account lockout for ${target.displayName || targetUid} (${target.employeeId || targetUid})`,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ unlocked: true });
    }

    if (action === "SET_ACCOUNT_STATUS") {
      const nextStatus = VALID_ACCOUNT_STATUSES.has(payload.accountStatus) && payload.accountStatus !== "DELETED"
        ? payload.accountStatus
        : "ACTIVE";
      const nextActive = nextStatus === "ACTIVE";
      if (!nextActive && targetUid === company.ownerId) {
        return res.status(403).json({ error: "Primary Company Owner account cannot be deactivated." });
      }
      if (!nextActive && target.role === "COMPANY_ADMIN" && target.active !== false && !target.softDeleted) {
        const otherAdmins = await countOtherActiveAdmins();
        if (otherAdmins === 0) {
          return res.status(409).json({ error: "Cannot deactivate the last active Company Admin." });
        }
      }
      await targetRef.update({
        accountStatus: nextStatus,
        active: nextActive,
        activeSessionId: nextActive ? target.activeSessionId || null : `revoked_${crypto.randomBytes(6).toString("hex")}`,
        sessionExpiresAtEpochMs: nextActive ? target.sessionExpiresAtEpochMs || null : 0,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      const actName = nextActive ? "USER_ACTIVATED" : "USER_DEACTIVATED";
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: target.employeeId || "",
        displayName: target.displayName || "Employee",
        eventType: actName,
        success: true,
        detail: `Account status updated to ${nextStatus}`,
        actorUid: decoded.uid,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: actName,
        entityType: "CompanyMember",
        entityId: targetUid,
        summary: `${nextActive ? "Activated" : "Deactivated"} ${target.displayName || targetUid} (${target.employeeId || targetUid})`,
        memberUids: baseMembers,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ updated: true, accountStatus: nextStatus });
    }

    if (action === "DELETE_USER") {
      if (targetUid === decoded.uid) {
        return res.status(400).json({ error: "You cannot delete your own account." });
      }
      if (targetUid === company.ownerId) {
        return res.status(403).json({ error: "Primary Company Owner account cannot be deleted." });
      }
      if (target.role === "COMPANY_ADMIN" && target.active !== false && !target.softDeleted) {
        const otherAdmins = await countOtherActiveAdmins();
        if (otherAdmins === 0) {
          return res.status(409).json({ error: "Cannot delete the last active Company Admin." });
        }
      }
      const deletedAt = Date.now();
      const remainingMemberUids = baseMembers.filter((id) => id !== targetUid);
      await targetRef.update({
        active: false,
        accountStatus: "DELETED",
        softDeleted: true,
        deletedAtEpochMs: deletedAt,
        deletedByUid: decoded.uid,
        activeSessionId: `revoked_${crypto.randomBytes(6).toString("hex")}`,
        sessionExpiresAtEpochMs: 0,
        memberUids: remainingMemberUids,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.update({
        memberUids: admin.firestore.FieldValue.arrayRemove(targetUid),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      const summary = `Soft-deleted user ${target.displayName || targetUid} (${target.employeeId || targetUid}, ${target.role}); active sessions revoked and historical business records preserved`;
      await companyRef.collection("staffSecurityEvents").add({
        companyId,
        memberUid: targetUid,
        employeeId: target.employeeId || "",
        displayName: target.displayName || "Employee",
        eventType: "USER_DELETED",
        success: true,
        detail: summary,
        actorUid: decoded.uid,
        memberUids: remainingMemberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      await companyRef.collection("auditLogs").add({
        companyId,
        actorUid: decoded.uid,
        actorName: actorMember?.displayName || decoded.uid,
        action: "USER_DELETED",
        entityType: "CompanyMember",
        entityId: targetUid,
        summary,
        memberUids: remainingMemberUids,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.status(200).json({ deleted: true, softDeleted: true, memberUid: targetUid });
    }

    return res.status(400).json({ error: `Unsupported action: ${action}` });
  } catch (err) {
    if (err && err.status) return res.status(err.status).json({ error: err.message });
    console.error("manageMemberSecurity error", err);
    return res.status(500).json({ error: "Unable to process member security request." });
  }
});

exports.deltaSyncBatch = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "deltaSyncBatch"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "deltaSync", subjectKey: decoded.uid, maxRequests: 60, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId, deviceId, sinceEpochMs = 0, operations = [] } = req.body || {};
    if (!isValidDocId(companyId)) {
      return res.status(400).json({ error: "Valid companyId is required." });
    }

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

const BASE_PLAN_DEFINITIONS = {
  TRIAL_30D: {
    billingCycle: "TRIAL_30D",
    planCode: "FREE_TRIAL",
    displayName: "30-Day Free Trial",
    defaultPriceAed: 0,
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
    defaultPriceAed: 9,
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
    defaultPriceAed: 79,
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
    defaultPriceAed: 249,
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
    defaultPriceAed: 349,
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
    defaultPriceAed: 499,
    recurring: false,
    oneTime: true,
    lifetime: true,
    durationDays: 0,
    durationYears: 0,
  },
};

const DEFAULT_TAX_RULES = {
  AE: {
    taxRuleCode: "UAE_VAT_5",
    taxLabel: "UAE VAT (5%)",
    ratePercent: 5,
    taxInclusive: true,
    components: [{ name: "UAE VAT", ratePercent: 5 }],
  },
  SA: {
    taxRuleCode: "KSA_VAT_15",
    taxLabel: "KSA VAT (15%)",
    ratePercent: 15,
    taxInclusive: true,
    components: [{ name: "VAT", ratePercent: 15 }],
  },
  IN: {
    taxRuleCode: "INDIA_GST_18",
    taxLabel: "India GST (18% • CGST + SGST)",
    ratePercent: 18,
    taxInclusive: true,
    components: [
      { name: "CGST", ratePercent: 9 },
      { name: "SGST", ratePercent: 9 },
    ],
  },
  GB: {
    taxRuleCode: "UK_VAT_20",
    taxLabel: "UK VAT (20%)",
    ratePercent: 20,
    taxInclusive: true,
    components: [{ name: "UK VAT", ratePercent: 20 }],
  },
  DE: {
    taxRuleCode: "EU_VAT_DE_19",
    taxLabel: "Germany MwSt / EU VAT (19%)",
    ratePercent: 19,
    taxInclusive: true,
    components: [{ name: "EU VAT (DE)", ratePercent: 19 }],
  },
  FR: {
    taxRuleCode: "EU_VAT_FR_20",
    taxLabel: "France TVA / EU VAT (20%)",
    ratePercent: 20,
    taxInclusive: true,
    components: [{ name: "EU VAT (FR)", ratePercent: 20 }],
  },
  SG: {
    taxRuleCode: "SG_GST_9",
    taxLabel: "Singapore GST (9%)",
    ratePercent: 9,
    taxInclusive: true,
    components: [{ name: "GST", ratePercent: 9 }],
  },
  AU: {
    taxRuleCode: "AU_GST_10",
    taxLabel: "Australia GST (10%)",
    ratePercent: 10,
    taxInclusive: true,
    components: [{ name: "GST", ratePercent: 10 }],
  },
  US: {
    taxRuleCode: "US_SALES_TAX",
    taxLabel: "Sales Tax",
    ratePercent: 0,
    taxInclusive: false,
    components: [{ name: "Sales Tax", ratePercent: 0 }],
  },
};

const ZERO_DECIMAL_CURRENCIES = new Set(["JPY", "KRW", "VND", "CLP", "ISK", "UGX"]);

function round2(n) {
  return Math.round((Number(n) || 0) * 100) / 100;
}

function toMinorUnits(amount, currencyCode) {
  const mult = ZERO_DECIMAL_CURRENCIES.has(String(currencyCode || "").toUpperCase()) ? 1 : 100;
  return Math.round((Number(amount) || 0) * mult);
}

function resolveBasePlan(billingCycle, planCode) {
  const cleanCycle = String(billingCycle || "").trim().toUpperCase();
  if (BASE_PLAN_DEFINITIONS[cleanCycle]) return BASE_PLAN_DEFINITIONS[cleanCycle];
  if (String(planCode || "").trim().toUpperCase() === "FREE_TRIAL") {
    return BASE_PLAN_DEFINITIONS.TRIAL_30D;
  }
  return null;
}

function calculatePlanExpiryEpochMs(planDef, startMs, customDurationDays) {
  if (!planDef || planDef.lifetime) return 0;
  const daysOverride = Number(customDurationDays || 0);
  if (planDef.billingCycle === "TRIAL_30D") {
    const days = daysOverride > 0 ? daysOverride : 30;
    return startMs + days * 86_400_000;
  }
  const d = new Date(startMs);
  if (planDef.durationYears > 0) {
    d.setUTCFullYear(d.getUTCFullYear() + planDef.durationYears);
  } else {
    d.setUTCDate(d.getUTCDate() + (planDef.durationDays || 30));
  }
  return d.getTime();
}

async function loadPlatformBillingConfig(db) {
  const [catSnap, taxSnap, gwSnap] = await Promise.all([
    db.collection("platformConfig").doc("billingCatalog").get().catch(() => null),
    db.collection("platformConfig").doc("taxRules").get().catch(() => null),
    db.collection("platformConfig").doc("paymentGateways").get().catch(() => null),
  ]);
  return {
    catalog: catSnap && catSnap.exists ? (catSnap.data() || {}) : {},
    taxRules: taxSnap && taxSnap.exists ? (taxSnap.data() || {}) : {},
    gateways: gwSnap && gwSnap.exists ? (gwSnap.data() || {}) : {},
  };
}

function resolveCountryTaxRule(countryCode, company, taxRulesDoc) {
  const cc = String(countryCode || company?.countryCode || "AE").trim().toUpperCase();
  const configuredMap = (taxRulesDoc && taxRulesDoc.countries) || {};
  const fromConfig = configuredMap[cc] || configuredMap[company?.taxRuleCode];
  if (fromConfig && typeof fromConfig.ratePercent === "number") {
    return {
      countryCode: cc,
      taxRuleCode: String(fromConfig.taxRuleCode || company?.taxRuleCode || `${cc}_TAX`).slice(0, 40),
      taxLabel: String(fromConfig.taxLabel || `${cc} Tax (${fromConfig.ratePercent}%)`).slice(0, 64),
      ratePercent: Math.max(0, Math.min(100, Number(fromConfig.ratePercent) || 0)),
      taxInclusive: fromConfig.taxInclusive !== false,
      components: Array.isArray(fromConfig.components) && fromConfig.components.length
        ? fromConfig.components
        : [{ name: String(fromConfig.taxLabel || "Tax").slice(0, 32), ratePercent: Number(fromConfig.ratePercent) || 0 }],
    };
  }
  const preset = DEFAULT_TAX_RULES[cc];
  if (preset) {
    return { countryCode: cc, ...preset };
  }
  const rate = Math.max(0, Math.min(100, Number(company?.taxRatePercent ?? 0) || 0));
  const code = String(company?.taxRuleCode || `${cc}_TAX`).slice(0, 40);
  return {
    countryCode: cc,
    taxRuleCode: code,
    taxLabel: `${code} (${rate}%)`.slice(0, 64),
    ratePercent: rate,
    taxInclusive: true,
    components: [{ name: code, ratePercent: rate }],
  };
}

function computeTaxBreakdown(amount, taxRule, currencyCode) {
  const safeBase = Math.max(0, Number(amount) || 0);
  const rate = Math.max(0, Math.min(100, Number(taxRule?.ratePercent) || 0));
  const inclusive = taxRule?.taxInclusive !== false;
  if (safeBase === 0 || rate === 0) {
    const rounded = round2(safeBase);
    return {
      currencyCode,
      taxRuleCode: taxRule.taxRuleCode,
      taxLabel: taxRule.taxLabel,
      taxRatePercent: rate,
      taxInclusive: inclusive,
      subtotalAmount: rounded,
      taxAmount: 0,
      totalAmount: rounded,
      components: (taxRule.components || []).map((c) => ({
        name: String(c.name || "Tax").slice(0, 32),
        ratePercent: Number(c.ratePercent || 0),
        amount: 0,
      })),
    };
  }
  let subtotalAmount;
  let taxAmount;
  let totalAmount;
  if (inclusive) {
    totalAmount = round2(safeBase);
    subtotalAmount = round2(totalAmount / (1 + rate / 100));
    taxAmount = round2(totalAmount - subtotalAmount);
  } else {
    subtotalAmount = round2(safeBase);
    taxAmount = round2(subtotalAmount * (rate / 100));
    totalAmount = round2(subtotalAmount + taxAmount);
  }
  const compSum = (taxRule.components || []).reduce((s, c) => s + (Number(c.ratePercent) || 0), 0) || rate;
  const components = (taxRule.components || [{ name: taxRule.taxLabel, ratePercent: rate }]).map((c) => {
    const share = compSum > 0 ? (Number(c.ratePercent) || 0) / compSum : 1;
    return {
      name: String(c.name || "Tax").slice(0, 32),
      ratePercent: Number(c.ratePercent || 0),
      amount: round2(taxAmount * share),
    };
  });
  return {
    currencyCode,
    taxRuleCode: taxRule.taxRuleCode,
    taxLabel: taxRule.taxLabel,
    taxRatePercent: rate,
    taxInclusive: inclusive,
    subtotalAmount,
    taxAmount,
    totalAmount,
    components,
  };
}

function resolveCountryPricingAndPromo({ planDef, countryCode, currencyCode, promoCode, company, catalogDoc }) {
  const countries = (catalogDoc && catalogDoc.countries) || {};
  const cc = String(countryCode || company?.countryCode || "AE").trim().toUpperCase();
  const countryCfg = countries[cc] || (cc === "AE" ? {
    currencyCode: "AED",
    trialDays: 30,
    gracePeriodDays: 7,
    recurringEnabled: true,
    reminderDaysBefore: 7,
    plans: { MONTHLY: 9, YEARLY: 79, FIVE_YEAR: 249, SEVEN_YEAR: 349, LIFETIME: 499 },
  } : null);

  if (!countryCfg) {
    return {
      error: `Pricing catalog is not configured yet for country ${cc}. Super Admin must configure dynamic country pricing without hardcoded exchange rates.`,
    };
  }

  const targetCurrency = String(countryCfg.currencyCode || currencyCode || company?.currencyCode || "AED").trim().toUpperCase();
  if (currencyCode && targetCurrency !== String(currencyCode).trim().toUpperCase()) {
    return {
      error: `Configured billing currency for ${cc} is ${targetCurrency}; requested ${currencyCode}.`,
    };
  }

  const trialDays = Math.max(1, Math.min(90, Number(countryCfg.trialDays || catalogDoc?.defaultTrialDays || 30)));
  const gracePeriodDays = Math.max(0, Math.min(60, Number(countryCfg.gracePeriodDays ?? catalogDoc?.defaultGracePeriodDays ?? 7)));
  const reminderDaysBefore = Math.max(1, Math.min(30, Number(countryCfg.reminderDaysBefore ?? catalogDoc?.defaultReminderDaysBefore ?? 7)));
  const recurringEnabled = countryCfg.recurringEnabled !== false && catalogDoc?.globalRecurringEnabled !== false;

  if (planDef.billingCycle === "TRIAL_30D") {
    return {
      countryCode: cc,
      currencyCode: targetCurrency,
      listPrice: 0,
      discountAmount: 0,
      finalPrice: 0,
      appliedPromoCode: null,
      trialDays,
      gracePeriodDays,
      reminderDaysBefore,
      recurringAllowed: false,
    };
  }

  const plansMap = countryCfg.plans || {};
  const listPrice = Number(plansMap[planDef.billingCycle]);
  if (!Number.isFinite(listPrice) || listPrice <= 0) {
    return {
      error: `Plan ${planDef.displayName} is not priced for ${cc} (${targetCurrency}) in platformConfig/billingCatalog.`,
    };
  }

  let finalPrice = listPrice;
  let appliedPromoCode = null;
  const cleanPromo = String(promoCode || "").trim().toUpperCase();
  const promos = [
    ...(Array.isArray(countryCfg.promos) ? countryCfg.promos : []),
    ...(Array.isArray(catalogDoc?.promos) ? catalogDoc.promos : []),
  ];
  const matchedPromo = cleanPromo
    ? promos.find((p) => p && p.active !== false && String(p.code || "").trim().toUpperCase() === cleanPromo)
    : promos.find((p) => p && p.active === true && p.autoApply === true);

  if (cleanPromo && !matchedPromo) {
    return { error: `Promo code '${cleanPromo}' is invalid or expired for ${cc}.` };
  }
  if (matchedPromo) {
    const now = Date.now();
    if (matchedPromo.expiresAtEpochMs && Number(matchedPromo.expiresAtEpochMs) < now) {
      return { error: `Promo code '${matchedPromo.code}' has expired.` };
    }
    const overrideMap = matchedPromo.overridePrices || {};
    if (Number.isFinite(Number(overrideMap[planDef.billingCycle])) && Number(overrideMap[planDef.billingCycle]) > 0) {
      finalPrice = round2(Number(overrideMap[planDef.billingCycle]));
    } else if (Number(matchedPromo.discountPercent) > 0) {
      const pct = Math.min(90, Math.max(0, Number(matchedPromo.discountPercent)));
      finalPrice = round2(listPrice * (1 - pct / 100));
    }
    appliedPromoCode = String(matchedPromo.code || cleanPromo).slice(0, 40);
  }

  return {
    countryCode: cc,
    currencyCode: targetCurrency,
    listPrice: round2(listPrice),
    discountAmount: round2(Math.max(0, listPrice - finalPrice)),
    finalPrice: round2(finalPrice),
    appliedPromoCode,
    trialDays,
    gracePeriodDays,
    reminderDaysBefore,
    recurringAllowed: Boolean(planDef.recurring && recurringEnabled && !planDef.oneTime),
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

function verifyHmacHex(rawPayload, actualSig, secret) {
  if (!rawPayload || !actualSig || !secret) return false;
  const expected = crypto.createHmac("sha256", secret).update(rawPayload, "utf8").digest("hex");
  const sigBuf = Buffer.from(String(actualSig).trim(), "utf8");
  const expBuf = Buffer.from(expected, "utf8");
  return sigBuf.length === expBuf.length && crypto.timingSafeEqual(sigBuf, expBuf);
}

async function getPayPalAccessToken(clientId, clientSecret, sandbox = false) {
  const baseUrl = sandbox ? "https://api-m.sandbox.paypal.com" : "https://api-m.paypal.com";
  const auth = Buffer.from(`${clientId}:${clientSecret}`).toString("base64");
  const res = await fetch(`${baseUrl}/v1/oauth2/token`, {
    method: "POST",
    headers: {
      Authorization: `Basic ${auth}`,
      "Content-Type": "application/x-www-form-urlencoded",
    },
    body: "grant_type=client_credentials",
  });
  const json = await res.json();
  if (!res.ok || !json.access_token) {
    throw { status: 502, message: json.error_description || "PayPal authentication failed." };
  }
  return { accessToken: json.access_token, baseUrl };
}

async function recordPaymentHistoryAndNotification(db, {
  companyId,
  memberUids,
  eventType,
  billingCycle,
  currencyCode,
  amount,
  paymentProvider,
  status,
  sessionId,
  invoiceNumber,
  paymentReference,
  reason,
  notifyTitle,
  notifyMessage,
  notifySeverity = "INFO",
}) {
  const now = Date.now();
  const safeMembers = Array.isArray(memberUids) && memberUids.length ? memberUids.slice(0, 50) : [companyId];
  const histId = `payh_${crypto.randomBytes(8).toString("hex")}`;
  const batch = db.batch();
  const histDoc = {
    companyId,
    eventType,
    billingCycle: billingCycle || "MONTHLY",
    currencyCode: String(currencyCode || "AED").slice(0, 6),
    amount: round2(Math.max(0, Number(amount) || 0)),
    paymentProvider: String(paymentProvider || "STRIPE").slice(0, 40),
    status,
    recordedAtEpochMs: now,
    memberUids: safeMembers,
    createdAt: admin.firestore.FieldValue.serverTimestamp(),
  };
  if (sessionId) histDoc.sessionId = String(sessionId).slice(0, 128);
  if (invoiceNumber) histDoc.invoiceNumber = String(invoiceNumber).slice(0, 48);
  if (paymentReference) histDoc.paymentReference = String(paymentReference).slice(0, 128);
  if (reason) histDoc.reason = String(reason).slice(0, 240);
  batch.set(db.collection("companies").doc(companyId).collection("paymentHistory").doc(histId), histDoc);

  if (notifyTitle && notifyMessage) {
    const notifId = `ntf_${crypto.randomBytes(8).toString("hex")}`;
    batch.set(db.collection("companies").doc(companyId).collection("notifications").doc(notifId), {
      companyId,
      title: String(notifyTitle).slice(0, 100),
      message: String(notifyMessage).slice(0, 400),
      severity: notifySeverity,
      markedRead: false,
      targetRoles: ["COMPANY_OWNER", "COMPANY_ADMIN"],
      category: "BILLING",
      memberUids: safeMembers,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
  }
  await batch.commit();
}

async function applyVerifiedSubscriptionAndInvoice(db, {
  companyId,
  companyRef,
  company,
  planDef,
  status,
  startMs,
  expiryMs,
  gracePeriodDays = 7,
  recurringAllowed,
  paymentProvider,
  paymentReference,
  externalSubscriptionRef,
  verificationStatus,
  invoiceId,
  countryCode,
  currencyCode,
  taxBreakdown,
  discountAmount = 0,
  promoCode = null,
  billingDetails = null,
  relatedInvoiceId = null,
}) {
  const safeStatus = ["ACTIVE", "TRIAL", "SUSPENDED", "EXPIRED", "CANCELLED"].includes(status)
    ? status
    : "ACTIVE";
  const isLifetime = Boolean(planDef.lifetime);
  const safeExpiry = isLifetime ? 0 : (Number(expiryMs) || calculatePlanExpiryEpochMs(planDef, startMs));
  const autoRenew = recurringAllowed !== undefined
    ? Boolean(recurringAllowed && safeStatus === "ACTIVE")
    : Boolean(planDef.recurring && !planDef.oneTime && safeStatus === "ACTIVE");
  const memberUids = Array.isArray(company.memberUids) && company.memberUids.length
    ? company.memberUids
    : [company.ownerId];
  const mergedModules = Array.from(new Set([...(company.enabledModules || []), ...CORE_LAUNCH_MODULES])).slice(0, 30);
  const safeCurrency = String(currencyCode || company.currencyCode || "AED").trim().toUpperCase().slice(0, 6);
  const safeCountry = String(countryCode || company.countryCode || "AE").trim().toUpperCase().slice(0, 10);
  const cleanInvoiceId = invoiceId || `inv_${crypto.randomBytes(8).toString("hex")}`;
  const isRefund = verificationStatus === "REFUNDED";
  const invoiceNumber = isRefund
    ? `CRN-${cleanInvoiceId.slice(-6).toUpperCase()}`
    : `INV-${cleanInvoiceId.slice(-6).toUpperCase()}`;

  const tax = taxBreakdown || {
    subtotalAmount: 0,
    taxRatePercent: Number(company.taxRatePercent ?? 5),
    taxAmount: 0,
    totalAmount: 0,
    taxRuleCode: company.taxRuleCode || `${safeCountry}_TAX`,
    taxLabel: "Tax",
    taxInclusive: true,
    components: [],
  };

  const companyUpdate = {
    subscriptionPlan: planDef.planCode,
    status: safeStatus,
    billingCycle: planDef.billingCycle,
    lifetimeAccess: isLifetime && safeStatus !== "CANCELLED",
    lastVerifiedPaymentId: paymentReference ? String(paymentReference).slice(0, 128) : cleanInvoiceId,
    enabledModules: mergedModules,
    updatedAt: admin.firestore.FieldValue.serverTimestamp(),
  };
  if (isLifetime && safeStatus !== "CANCELLED") {
    companyUpdate.subscriptionExpiresAtEpochMs = admin.firestore.FieldValue.delete();
  } else {
    companyUpdate.subscriptionExpiresAtEpochMs = safeExpiry;
  }

  const invoicePayload = {
    companyId,
    companyName: String(company.name || "Company").slice(0, 100),
    invoiceNumber,
    planCode: planDef.planCode,
    billingCycle: planDef.billingCycle,
    planTitle: `STOCKORA ${safeCountry} ${planDef.displayName}`.slice(0, 80),
    countryCode: safeCountry,
    taxRuleCode: String(tax.taxRuleCode || `${safeCountry}_TAX`).slice(0, 40),
    taxLabel: String(tax.taxLabel || "Tax").slice(0, 64),
    taxInclusive: Boolean(tax.taxInclusive),
    taxComponents: Array.isArray(tax.components) ? tax.components.slice(0, 6) : [],
    subtotalAmount: round2(tax.subtotalAmount),
    taxAmount: round2(tax.taxAmount),
    totalAmount: round2(tax.totalAmount),
    discountAmount: round2(Math.max(0, Number(discountAmount) || 0)),
    subtotalAed: round2(tax.subtotalAmount),
    vatRatePercent: Number(tax.taxRatePercent ?? 0),
    vatAmountAed: round2(tax.taxAmount),
    totalAed: round2(tax.totalAmount),
    currencyCode: safeCurrency,
    paymentType: isRefund
      ? "CREDIT_NOTE"
      : (planDef.billingCycle === "TRIAL_30D" ? "TRIAL_30D" : (planDef.oneTime ? "ONE_TIME" : "RECURRING")),
    verificationStatus: verificationStatus || (tax.totalAmount === 0 ? "TRIAL" : "VERIFIED"),
    paymentProvider: String(paymentProvider || "STRIPE").slice(0, 40),
    paymentReference: paymentReference ? String(paymentReference).slice(0, 128) : null,
    issuedAtEpochMs: startMs,
    periodStartEpochMs: startMs,
    periodExpiryEpochMs: safeExpiry,
    lifetimeAccess: isLifetime,
    includedFeatures: CORE_LAUNCH_FEATURES,
    memberUids,
    createdAt: admin.firestore.FieldValue.serverTimestamp(),
  };
  if (promoCode) invoicePayload.promoCode = String(promoCode).slice(0, 40);
  if (relatedInvoiceId) invoicePayload.relatedInvoiceId = String(relatedInvoiceId).slice(0, 64);
  if (billingDetails?.billingName) invoicePayload.billingName = String(billingDetails.billingName).slice(0, 100);
  if (billingDetails?.billingAddress) invoicePayload.billingAddress = String(billingDetails.billingAddress).slice(0, 240);
  if (billingDetails?.customerTaxId) invoicePayload.customerTaxId = String(billingDetails.customerTaxId).slice(0, 48);
  Object.keys(invoicePayload).forEach((k) => invoicePayload[k] === null && delete invoicePayload[k]);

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
      gracePeriodDays: Math.max(0, Math.min(60, Number(gracePeriodDays) || 7)),
      autoRenew,
      lifetimeAccess: isLifetime,
      oneTimePayment: Boolean(planDef.oneTime),
      priceAmount: round2(tax.totalAmount),
      currencyCode: safeCurrency,
      paymentProvider: String(paymentProvider || "STRIPE").slice(0, 40),
      externalSubscriptionRef: externalSubscriptionRef ? String(externalSubscriptionRef).slice(0, 128) : null,
      verificationStatus: verificationStatus || (tax.totalAmount === 0 ? "TRIAL" : "VERIFIED"),
      paymentReference: paymentReference ? String(paymentReference).slice(0, 128) : null,
      invoiceNumber,
      includedFeatures: CORE_LAUNCH_FEATURES,
      maxUsers: 9999,
      maxBranches: 999,
      maxDevices: 999,
      maxStorageMb: 102400,
      renewalReminderSent: false,
      memberUids,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  batch.set(
    companyRef.collection("subscriptionInvoices").doc(cleanInvoiceId),
    invoicePayload,
    { merge: true }
  );
  await batch.commit();
  return { invoiceNumber, invoiceId: cleanInvoiceId, safeExpiry, autoRenew, isLifetime, tax };
}

exports.activateFreeTrial = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "activateFreeTrial"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "billingWrite", subjectKey: decoded.uid, maxRequests: 20, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId } = req.body || {};
    if (!isValidDocId(companyId)) {
      return res.status(400).json({ error: "Valid companyId is required." });
    }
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
      return res.status(403).json({ error: "Free trial is limited to eligible new customers." });
    }

    const cfg = await loadPlatformBillingConfig(db);
    const countryCode = String(company.countryCode || "AE").toUpperCase();
    const countryCatalog = (cfg.catalog && cfg.catalog.countries && cfg.catalog.countries[countryCode]) || {};
    const trialDays = Math.max(1, Math.min(90, Number(countryCatalog.trialDays || cfg.catalog?.defaultTrialDays || 30)));
    const taxRule = resolveCountryTaxRule(countryCode, company, cfg.taxRules);
    const currencyCode = String(countryCatalog.currencyCode || company.currencyCode || "AED").toUpperCase();

    const now = Date.now();
    const planDef = BASE_PLAN_DEFINITIONS.TRIAL_30D;
    const expiryMs = calculatePlanExpiryEpochMs(planDef, now, trialDays);
    const taxBreakdown = computeTaxBreakdown(0, taxRule, currencyCode);

    const txResult = await db.runTransaction(async (tx) => {
      const userSnap = await tx.get(userRef);
      const userData = userSnap.exists ? userSnap.data() : {};
      if (userData.freeTrialUsed === true && userData.freeTrialCompanyId && userData.freeTrialCompanyId !== companyId) {
        throw { status: 403, message: "Free trial has already been used on this account." };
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
      const refId = `TRIAL-${companyId.slice(-6).toUpperCase()}`;
      const applied = await applyVerifiedSubscriptionAndInvoice(db, {
        companyId,
        companyRef,
        company,
        planDef,
        status: "TRIAL",
        startMs: now,
        expiryMs,
        gracePeriodDays: Number(countryCatalog.gracePeriodDays ?? 7),
        recurringAllowed: false,
        paymentProvider: "STOCKORA_TRIAL",
        paymentReference: refId,
        verificationStatus: "TRIAL",
        invoiceId: "inv_trial_30d",
        countryCode,
        currencyCode,
        taxBreakdown,
      });
      await recordPaymentHistoryAndNotification(db, {
        companyId,
        memberUids: company.memberUids,
        eventType: "TRIAL_ACTIVATED",
        billingCycle: planDef.billingCycle,
        currencyCode,
        amount: 0,
        paymentProvider: "STOCKORA_TRIAL",
        status: "TRIAL",
        invoiceNumber: applied.invoiceNumber,
        paymentReference: refId,
        notifyTitle: `${trialDays}-Day Free Trial Activated`,
        notifyMessage: `All 6 STOCKORA core modules are active until ${new Date(applied.safeExpiry).toISOString().slice(0, 10)}.`,
        notifySeverity: "INFO",
      });
      return res.status(200).json({
        ok: true,
        companyId,
        billingCycle: planDef.billingCycle,
        trialDays,
        currencyCode,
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

exports.createCheckoutSession = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "createCheckoutSession"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "checkoutCreate", subjectKey: decoded.uid, maxRequests: 20, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const {
      companyId,
      billingCycle,
      sessionId,
      countryCode: reqCountryCode,
      currencyCode: reqCurrencyCode,
      paymentProvider: reqProvider,
      promoCode,
      billingName,
      billingAddress,
      customerTaxId,
    } = req.body || {};

    if (!isValidDocId(companyId) || !billingCycle) {
      return res.status(400).json({ error: "Valid companyId and billingCycle are required." });
    }
    const planDef = resolveBasePlan(billingCycle, null);
    if (!planDef || planDef.billingCycle === "TRIAL_30D") {
      return res.status(400).json({ error: "Select a valid paid plan (MONTHLY, YEARLY, FIVE_YEAR, SEVEN_YEAR, LIFETIME)." });
    }

    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      await recordSecurityAudit(db, {
        companyId,
        actorUid: decoded.uid,
        action: "UNAUTHORIZED_CHECKOUT_INIT",
        outcome: "DENIED",
        severity: "WARNING",
        req,
        detail: "Non-admin user attempted to create checkout session",
      });
      return res.status(403).json({ error: "Only Company Owner or Admin can initiate subscription checkout." });
    }

    const cfg = await loadPlatformBillingConfig(db);
    const pricing = resolveCountryPricingAndPromo({
      planDef,
      countryCode: reqCountryCode || company.countryCode,
      currencyCode: reqCurrencyCode,
      promoCode,
      company,
      catalogDoc: cfg.catalog,
    });
    if (pricing.error) {
      return res.status(400).json({ error: pricing.error });
    }

    const taxRule = resolveCountryTaxRule(pricing.countryCode, company, cfg.taxRules);
    const tax = computeTaxBreakdown(pricing.finalPrice, taxRule, pricing.currencyCode);
    const provider = String(reqProvider || (pricing.countryCode === "IN" ? "RAZORPAY" : "STRIPE")).trim().toUpperCase();
    const rawSessionId = String(sessionId || `chk_${crypto.randomBytes(8).toString("hex")}`).slice(0, 64);
    const cleanSessionId = isValidDocId(rawSessionId) ? rawSessionId : `chk_${crypto.randomBytes(8).toString("hex")}`;
    const returnBaseUrl = getSafePortalBaseUrl();

    let checkoutUrl = null;
    let gatewaySessionId = null;
    let gatewayOrderId = null;

    if (provider === "STRIPE") {
      const stripeSecret = (process.env.STRIPE_SECRET_KEY || "").trim();
      if (!stripeSecret) {
        return res.status(501).json({
          error: "STRIPE_SECRET_KEY is not configured on the billing server. Cannot initialize unverified checkout.",
        });
      }
      const form = new URLSearchParams();
      form.set("mode", pricing.recurringAllowed ? "subscription" : "payment");
      form.set("success_url", `${returnBaseUrl}/?checkout=return&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`);
      form.set("cancel_url", `${returnBaseUrl}/?checkout=cancelled&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`);
      form.set("line_items[0][quantity]", "1");
      form.set("line_items[0][price_data][currency]", pricing.currencyCode.toLowerCase());
      form.set("line_items[0][price_data][unit_amount]", String(toMinorUnits(tax.totalAmount, pricing.currencyCode)));
      form.set("line_items[0][price_data][product_data][name]", `STOCKORA ${pricing.countryCode} ${planDef.displayName}`);
      form.set(
        "line_items[0][price_data][product_data][description]",
        planDef.lifetime
          ? "One-time payment • Never expires • All 6 core modules included"
          : `${pricing.recurringAllowed ? "Recurring subscription" : "One-time payment (No auto-renewal)"} • All 6 core modules included`
      );
      if (pricing.recurringAllowed) {
        form.set("line_items[0][price_data][recurring][interval]", planDef.billingCycle === "YEARLY" ? "year" : "month");
      }
      form.set("metadata[companyId]", companyId);
      form.set("metadata[sessionId]", cleanSessionId);
      form.set("metadata[billingCycle]", planDef.billingCycle);
      form.set("metadata[planCode]", planDef.planCode);
      form.set("metadata[countryCode]", pricing.countryCode);
      form.set("metadata[currencyCode]", pricing.currencyCode);
      form.set("metadata[requestedByUid]", decoded.uid);
      if (pricing.appliedPromoCode) form.set("metadata[promoCode]", pricing.appliedPromoCode);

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
      gatewaySessionId = stripeJson.id;
      checkoutUrl = stripeJson.url;
    } else if (provider === "RAZORPAY") {
      const rzpId = (process.env.RAZORPAY_KEY_ID || "").trim();
      const rzpSecret = (process.env.RAZORPAY_KEY_SECRET || "").trim();
      if (!rzpId || !rzpSecret) {
        return res.status(501).json({
          error: "RAZORPAY_KEY_ID / RAZORPAY_KEY_SECRET are not configured on the billing server.",
        });
      }
      const rzpAuth = Buffer.from(`${rzpId}:${rzpSecret}`).toString("base64");
      const rzpRes = await fetch("https://api.razorpay.com/v1/payment_links", {
        method: "POST",
        headers: {
          Authorization: `Basic ${rzpAuth}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          amount: toMinorUnits(tax.totalAmount, pricing.currencyCode),
          currency: pricing.currencyCode,
          reference_id: cleanSessionId,
          description: `STOCKORA ${pricing.countryCode} ${planDef.displayName}`,
          callback_url: `${returnBaseUrl}/?checkout=return&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`,
          callback_method: "get",
          notes: {
            companyId,
            sessionId: cleanSessionId,
            billingCycle: planDef.billingCycle,
            planCode: planDef.planCode,
            countryCode: pricing.countryCode,
            currencyCode: pricing.currencyCode,
          },
        }),
      });
      const rzpJson = await rzpRes.json();
      if (!rzpRes.ok || !rzpJson.id || !rzpJson.short_url) {
        console.error("Razorpay payment link error:", rzpJson);
        return res.status(502).json({
          error: (rzpJson && rzpJson.error && rzpJson.error.description) || "Razorpay initialization failed.",
        });
      }
      gatewaySessionId = rzpJson.id;
      gatewayOrderId = rzpJson.reference_id || cleanSessionId;
      checkoutUrl = rzpJson.short_url;
    } else if (provider === "PAYPAL") {
      const ppClientId = (process.env.PAYPAL_CLIENT_ID || "").trim();
      const ppSecret = (process.env.PAYPAL_CLIENT_SECRET || "").trim();
      if (!ppClientId || !ppSecret) {
        return res.status(501).json({
          error: "PAYPAL_CLIENT_ID / PAYPAL_CLIENT_SECRET are not configured on the billing server.",
        });
      }
      const ppSandbox = String(process.env.PAYPAL_SANDBOX || "").toLowerCase() === "true";
      const { accessToken, baseUrl } = await getPayPalAccessToken(ppClientId, ppSecret, ppSandbox);
      const ppRes = await fetch(`${baseUrl}/v2/checkout/orders`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${accessToken}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          intent: "CAPTURE",
          purchase_units: [
            {
              reference_id: cleanSessionId,
              custom_id: `${companyId}|${planDef.billingCycle}|${pricing.countryCode}`,
              description: `STOCKORA ${pricing.countryCode} ${planDef.displayName}`,
              amount: {
                currency_code: pricing.currencyCode,
                value: tax.totalAmount.toFixed(2),
              },
            },
          ],
          application_context: {
            return_url: `${returnBaseUrl}/?checkout=return&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`,
            cancel_url: `${returnBaseUrl}/?checkout=cancelled&companyId=${encodeURIComponent(companyId)}&sessionId=${encodeURIComponent(cleanSessionId)}`,
          },
        }),
      });
      const ppJson = await ppRes.json();
      const approveLink = Array.isArray(ppJson.links) ? ppJson.links.find((l) => l.rel === "approve")?.href : null;
      if (!ppRes.ok || !ppJson.id || !approveLink) {
        console.error("PayPal order error:", ppJson);
        return res.status(502).json({ error: ppJson.message || "PayPal checkout initialization failed." });
      }
      gatewaySessionId = ppJson.id;
      checkoutUrl = approveLink;
    } else {
      return res.status(400).json({ error: `Unsupported payment provider '${provider}'. Supported: STRIPE, RAZORPAY, PAYPAL.` });
    }

    const now = Date.now();
    const proposedExpiry = calculatePlanExpiryEpochMs(planDef, now);
    const sessionDoc = {
      companyId,
      requestedByUid: decoded.uid,
      requestedByName: (decoded.name || decoded.email || "Admin").slice(0, 80),
      billingCycle: planDef.billingCycle,
      planCode: planDef.planCode,
      countryCode: pricing.countryCode,
      currencyCode: pricing.currencyCode,
      amount: tax.totalAmount,
      taxAmount: tax.taxAmount,
      amountAed: tax.totalAmount,
      vatAmountAed: tax.taxAmount,
      taxRuleCode: tax.taxRuleCode,
      taxLabel: tax.taxLabel,
      taxRatePercent: tax.taxRatePercent,
      discountAmount: pricing.discountAmount,
      isRecurring: pricing.recurringAllowed,
      verificationStatus: "PENDING_VERIFICATION",
      paymentProvider: provider,
      checkoutUrl,
      gatewaySessionId,
      proposedExpiryEpochMs: proposedExpiry,
      lifetimeAccess: Boolean(planDef.lifetime),
      memberUids: company.memberUids || [decoded.uid],
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    };
    if (gatewayOrderId) sessionDoc.gatewayOrderId = gatewayOrderId;
    if (pricing.appliedPromoCode) sessionDoc.promoCode = pricing.appliedPromoCode;
    if (billingName) sessionDoc.billingName = String(billingName).slice(0, 100);
    if (billingAddress) sessionDoc.billingAddress = String(billingAddress).slice(0, 240);
    if (customerTaxId) sessionDoc.customerTaxId = String(customerTaxId).slice(0, 48);

    await companyRef.collection("checkoutSessions").doc(cleanSessionId).set(sessionDoc, { merge: true });
    await recordPaymentHistoryAndNotification(db, {
      companyId,
      memberUids: company.memberUids,
      eventType: "CHECKOUT_INITIATED",
      billingCycle: planDef.billingCycle,
      currencyCode: pricing.currencyCode,
      amount: tax.totalAmount,
      paymentProvider: provider,
      status: "PENDING_VERIFICATION",
      sessionId: cleanSessionId,
    });

    return res.status(200).json({
      sessionId: cleanSessionId,
      gatewaySessionId,
      checkoutUrl,
      billingCycle: planDef.billingCycle,
      countryCode: pricing.countryCode,
      currencyCode: pricing.currencyCode,
      subtotalAmount: tax.subtotalAmount,
      taxAmount: tax.taxAmount,
      totalAmount: tax.totalAmount,
      amountAed: tax.totalAmount,
      vatAmountAed: tax.taxAmount,
      taxLabel: tax.taxLabel,
      discountAmount: pricing.discountAmount,
      promoCode: pricing.appliedPromoCode,
      paymentProvider: provider,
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

exports.verifyCheckoutPayment = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "verifyCheckoutPayment"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "checkoutVerify", subjectKey: decoded.uid, maxRequests: 25, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId, sessionId } = req.body || {};
    if (!isValidDocId(companyId) || !isValidDocId(sessionId)) {
      return res.status(400).json({ error: "Valid companyId and sessionId are required." });
    }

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

    const planDef = resolveBasePlan(sessionData.billingCycle, sessionData.planCode);
    if (!planDef || planDef.billingCycle === "TRIAL_30D") {
      return res.status(400).json({ error: "Invalid plan stored on checkout session." });
    }

    const provider = String(sessionData.paymentProvider || "STRIPE").toUpperCase();
    const expectedCurrency = String(sessionData.currencyCode || company.currencyCode || "AED").toUpperCase();
    const expectedTotal = round2(sessionData.amount ?? sessionData.amountAed ?? 0);
    const expectedMinorUnits = toMinorUnits(expectedTotal, expectedCurrency);

    let paid = false;
    let failed = false;
    let paymentStatusText = "unpaid";
    let paymentRef = null;
    let externalSubRef = sessionData.gatewaySessionId;

    if (provider === "STRIPE") {
      const stripeSecret = (process.env.STRIPE_SECRET_KEY || "").trim();
      if (!stripeSecret) {
        return res.status(501).json({ error: "STRIPE_SECRET_KEY is not configured. Payment cannot be verified." });
      }
      const stripeRes = await fetch(
        `https://api.stripe.com/v1/checkout/sessions/${encodeURIComponent(sessionData.gatewaySessionId)}`,
        { method: "GET", headers: { Authorization: `Bearer ${stripeSecret}` } }
      );
      const stripeSession = await stripeRes.json();
      if (!stripeRes.ok) {
        return res.status(502).json({
          verified: false,
          error: (stripeSession && stripeSession.error && stripeSession.error.message) || "Failed to query Stripe.",
        });
      }
      const metaCompany = stripeSession.metadata && stripeSession.metadata.companyId;
      paymentStatusText = stripeSession.payment_status || "unpaid";
      paid =
        stripeSession.payment_status === "paid" &&
        String(stripeSession.currency || "").toUpperCase() === expectedCurrency &&
        Number(stripeSession.amount_total) === expectedMinorUnits &&
        (!metaCompany || metaCompany === companyId);
      failed = stripeSession.status === "expired";
      paymentRef = String(stripeSession.payment_intent || stripeSession.subscription || stripeSession.id);
      externalSubRef = stripeSession.subscription || stripeSession.id;
    } else if (provider === "RAZORPAY") {
      const rzpId = (process.env.RAZORPAY_KEY_ID || "").trim();
      const rzpSecret = (process.env.RAZORPAY_KEY_SECRET || "").trim();
      if (!rzpId || !rzpSecret) {
        return res.status(501).json({ error: "Razorpay keys are not configured. Payment cannot be verified." });
      }
      const rzpAuth = Buffer.from(`${rzpId}:${rzpSecret}`).toString("base64");
      const rzpRes = await fetch(
        `https://api.razorpay.com/v1/payment_links/${encodeURIComponent(sessionData.gatewaySessionId)}`,
        { method: "GET", headers: { Authorization: `Basic ${rzpAuth}` } }
      );
      const rzpLink = await rzpRes.json();
      if (!rzpRes.ok) {
        return res.status(502).json({ verified: false, error: "Failed to query Razorpay status." });
      }
      paymentStatusText = rzpLink.status || "created";
      paid =
        rzpLink.status === "paid" &&
        String(rzpLink.currency || "").toUpperCase() === expectedCurrency &&
        Number(rzpLink.amount_paid) === expectedMinorUnits;
      failed = ["cancelled", "expired"].includes(rzpLink.status);
      paymentRef = String((Array.isArray(rzpLink.payments) && rzpLink.payments[0]?.payment_id) || rzpLink.id);
    } else if (provider === "PAYPAL") {
      const ppClientId = (process.env.PAYPAL_CLIENT_ID || "").trim();
      const ppSecret = (process.env.PAYPAL_CLIENT_SECRET || "").trim();
      if (!ppClientId || !ppSecret) {
        return res.status(501).json({ error: "PayPal credentials are not configured. Payment cannot be verified." });
      }
      const ppSandbox = String(process.env.PAYPAL_SANDBOX || "").toLowerCase() === "true";
      const { accessToken, baseUrl } = await getPayPalAccessToken(ppClientId, ppSecret, ppSandbox);
      const orderRes = await fetch(`${baseUrl}/v2/checkout/orders/${encodeURIComponent(sessionData.gatewaySessionId)}`, {
        method: "GET",
        headers: { Authorization: `Bearer ${accessToken}` },
      });
      let orderJson = await orderRes.json();
      if (orderRes.ok && orderJson.status === "APPROVED") {
        const capRes = await fetch(`${baseUrl}/v2/checkout/orders/${encodeURIComponent(sessionData.gatewaySessionId)}/capture`, {
          method: "POST",
          headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
        });
        if (capRes.ok) orderJson = await capRes.json();
      }
      paymentStatusText = orderJson.status || "CREATED";
      const pu = Array.isArray(orderJson.purchase_units) ? orderJson.purchase_units[0] : null;
      const cap = pu && pu.payments && Array.isArray(pu.payments.captures) ? pu.payments.captures[0] : null;
      const capAmt = Number(cap?.amount?.value ?? pu?.amount?.value ?? 0);
      const capCur = String(cap?.amount?.currency_code ?? pu?.amount?.currency_code ?? "").toUpperCase();
      paid = orderJson.status === "COMPLETED" && capCur === expectedCurrency && round2(capAmt) === expectedTotal;
      failed = orderJson.status === "VOIDED";
      paymentRef = String(cap?.id || orderJson.id);
    } else {
      return res.status(400).json({ error: `Unsupported provider '${provider}'.` });
    }

    if (!paid) {
      const nextSt = failed ? "FAILED" : "PENDING_VERIFICATION";
      await sessionRef.update({
        verificationStatus: nextSt,
        failureReason: `Gateway status: ${paymentStatusText}`,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      if (failed) {
        await recordPaymentHistoryAndNotification(db, {
          companyId,
          memberUids: company.memberUids,
          eventType: "PAYMENT_FAILED",
          billingCycle: planDef.billingCycle,
          currencyCode: expectedCurrency,
          amount: expectedTotal,
          paymentProvider: provider,
          status: "FAILED",
          sessionId,
          reason: `Gateway reported status: ${paymentStatusText}`,
          notifyTitle: "Subscription Payment Failed",
          notifyMessage: `Payment for ${planDef.displayName} (${expectedCurrency} ${expectedTotal.toFixed(2)}) via ${provider} returned '${paymentStatusText}'.`,
          notifySeverity: "ERROR",
        });
      }
      return res.status(402).json({
        verified: false,
        paymentStatus: paymentStatusText,
        error: "Payment has not been completed or verified by the gateway yet.",
      });
    }

    const cfg = await loadPlatformBillingConfig(db);
    const countryCode = String(sessionData.countryCode || company.countryCode || "AE").toUpperCase();
    const taxRule = resolveCountryTaxRule(countryCode, company, cfg.taxRules);
    const taxBreakdown = computeTaxBreakdown(expectedTotal, { ...taxRule, taxInclusive: true }, expectedCurrency);
    const now = Date.now();
    const expiryMs = calculatePlanExpiryEpochMs(planDef, now);

    const applied = await applyVerifiedSubscriptionAndInvoice(db, {
      companyId,
      companyRef,
      company,
      planDef,
      status: "ACTIVE",
      startMs: now,
      expiryMs,
      recurringAllowed: Boolean(sessionData.isRecurring),
      paymentProvider: provider,
      paymentReference: paymentRef,
      externalSubscriptionRef: externalSubRef,
      verificationStatus: "VERIFIED",
      invoiceId: `inv_${sessionId.slice(-10)}`,
      countryCode,
      currencyCode: expectedCurrency,
      taxBreakdown,
      discountAmount: Number(sessionData.discountAmount || 0),
      promoCode: sessionData.promoCode || null,
      billingDetails: {
        billingName: sessionData.billingName,
        billingAddress: sessionData.billingAddress,
        customerTaxId: sessionData.customerTaxId,
      },
    });

    await sessionRef.update({
      verificationStatus: "VERIFIED",
      paymentReference: paymentRef,
      failureReason: admin.firestore.FieldValue.delete(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    await recordPaymentHistoryAndNotification(db, {
      companyId,
      memberUids: company.memberUids,
      eventType: "PAYMENT_VERIFIED",
      billingCycle: planDef.billingCycle,
      currencyCode: expectedCurrency,
      amount: taxBreakdown.totalAmount,
      paymentProvider: provider,
      status: "VERIFIED",
      sessionId,
      invoiceNumber: applied.invoiceNumber,
      paymentReference: paymentRef,
      notifyTitle: `Subscription Activated (${planDef.displayName})`,
      notifyMessage: `Payment verified via ${provider}. Invoice ${applied.invoiceNumber} (${expectedCurrency} ${taxBreakdown.totalAmount.toFixed(2)}) is available.`,
      notifySeverity: "INFO",
    });

    return res.status(200).json({
      verified: true,
      companyId,
      billingCycle: planDef.billingCycle,
      currencyCode: expectedCurrency,
      totalAmount: taxBreakdown.totalAmount,
      taxAmount: taxBreakdown.taxAmount,
      amountAed: taxBreakdown.totalAmount,
      vatAmountAed: taxBreakdown.taxAmount,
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
  const razorpayWebhookSecret = (process.env.RAZORPAY_WEBHOOK_SECRET || "").trim();

  const stockoraSig = String(req.headers["x-stockora-signature"] || "").trim();
  const stripeSig = String(req.headers["stripe-signature"] || "").trim();
  const rzpSig = String(req.headers["x-razorpay-signature"] || "").trim();
  const rawPayload = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body || {});

  let verifiedSource = null;
  if (stripeSig && stripeWebhookSecret && verifyStripeSignatureHeader(rawPayload, stripeSig, stripeWebhookSecret)) {
    verifiedSource = "STRIPE_WEBHOOK";
  } else if (rzpSig && razorpayWebhookSecret && verifyHmacHex(rawPayload, rzpSig, razorpayWebhookSecret)) {
    verifiedSource = "RAZORPAY_WEBHOOK";
  } else if (secret && stockoraSig && verifyHmacHex(rawPayload, stockoraSig, secret)) {
    verifiedSource = "HMAC_WEBHOOK";
  }

  if (!verifiedSource) {
    if (!secret && !stripeWebhookSecret && !razorpayWebhookSecret) {
      return res.status(501).json({ error: "Webhook secret is not configured on the server." });
    }
    const dbAudit = getStockoraDb();
    await recordSecurityAudit(dbAudit, {
      eventType: "WEBHOOK_INVALID_SIGNATURE",
      severity: "WARNING",
      summary: "Rejected payment webhook request due to invalid cryptographic signature.",
      ipHash: hashClientIp(req),
    });
    return res.status(401).json({ error: "Invalid webhook signature." });
  }

  try {
    let companyId;
    let planCode;
    let billingCycle;
    let status = "ACTIVE";
    let eventKind = "ACTIVATION";
    let expiryEpochMs;
    let externalSubscriptionRef;
    let paymentProvider = "STRIPE";
    let paymentReference;
    let sessionId;
    let countryCode;
    let currencyCode;
    let failureReason;

    if (verifiedSource === "STRIPE_WEBHOOK" && req.body && req.body.data && req.body.data.object) {
      const eventType = req.body.type;
      const obj = req.body.data.object;
      const meta = obj.metadata || {};
      companyId = meta.companyId;
      billingCycle = meta.billingCycle;
      planCode = meta.planCode || "ENTERPRISE";
      countryCode = meta.countryCode;
      currencyCode = meta.currencyCode || (obj.currency ? String(obj.currency).toUpperCase() : undefined);
      sessionId = meta.sessionId;
      externalSubscriptionRef = obj.subscription || obj.id;
      paymentReference = obj.payment_intent || obj.id;
      if (eventType === "checkout.session.completed" && obj.payment_status === "paid") {
        status = "ACTIVE";
        eventKind = "ACTIVATION";
      } else if (eventType === "checkout.session.async_payment_failed" || eventType === "payment_intent.payment_failed") {
        status = "EXPIRED";
        eventKind = "FAILED";
        failureReason = obj.last_payment_error?.message || "Payment failed at gateway.";
      } else if (eventType === "charge.refunded" || eventType === "refund.created") {
        status = "CANCELLED";
        eventKind = "REFUND";
        failureReason = "Payment refunded via Stripe.";
      } else if (eventType === "customer.subscription.deleted") {
        status = "CANCELLED";
        eventKind = "CANCELLED";
      } else {
        return res.status(200).json({ ignored: true, eventType });
      }
    } else if (verifiedSource === "RAZORPAY_WEBHOOK" && req.body) {
      const eventType = req.body.event;
      const entity = req.body.payload?.payment_link?.entity || req.body.payload?.payment?.entity || {};
      const notes = entity.notes || {};
      companyId = notes.companyId;
      billingCycle = notes.billingCycle || "MONTHLY";
      planCode = notes.planCode || "ENTERPRISE";
      countryCode = notes.countryCode || "IN";
      currencyCode = notes.currencyCode || entity.currency || "INR";
      sessionId = notes.sessionId || entity.reference_id;
      paymentProvider = "RAZORPAY";
      paymentReference = entity.id;
      externalSubscriptionRef = entity.id;
      if (eventType === "payment_link.paid" || eventType === "payment.captured") {
        status = "ACTIVE";
        eventKind = "ACTIVATION";
      } else if (eventType === "payment.failed") {
        status = "EXPIRED";
        eventKind = "FAILED";
        failureReason = entity.error_description || "Razorpay payment failed.";
      } else if (eventType === "refund.processed") {
        status = "CANCELLED";
        eventKind = "REFUND";
        failureReason = "Refund processed by Razorpay.";
      } else {
        return res.status(200).json({ ignored: true, eventType });
      }
    } else {
      ({
        companyId,
        planCode,
        billingCycle = "MONTHLY",
        status = "ACTIVE",
        eventKind = "ACTIVATION",
        expiryEpochMs,
        externalSubscriptionRef,
        paymentProvider = "STRIPE",
        paymentReference,
        sessionId,
        countryCode,
        currencyCode,
        failureReason,
      } = req.body || {});
    }

    const planDef = resolveBasePlan(billingCycle, planCode);
    if (!companyId || !planDef) {
      return res.status(400).json({ error: "Valid companyId and billingCycle are required." });
    }

    const db = getStockoraDb();
    const companyRef = db.collection("companies").doc(companyId);
    const snap = await companyRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: "Company not found." });
    }
    const company = snap.data();
    const now = Date.now();
    const cfg = await loadPlatformBillingConfig(db);
    const safeCountry = String(countryCode || company.countryCode || "AE").toUpperCase();
    const safeCurrency = String(currencyCode || company.currencyCode || "AED").toUpperCase();
    const pricing = resolveCountryPricingAndPromo({
      planDef,
      countryCode: safeCountry,
      currencyCode: safeCurrency,
      company,
      catalogDoc: cfg.catalog,
    });
    const listAmount = !pricing.error ? pricing.finalPrice : (planDef.defaultPriceAed || 0);
    const taxRule = resolveCountryTaxRule(safeCountry, company, cfg.taxRules);
    const taxBreakdown = computeTaxBreakdown(listAmount, { ...taxRule, taxInclusive: true }, safeCurrency);

    if (eventKind === "FAILED") {
      if (sessionId) {
        await companyRef.collection("checkoutSessions").doc(String(sessionId)).set({
          verificationStatus: "FAILED",
          failureReason: failureReason || "Payment failed.",
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        }, { merge: true });
      }
      await recordPaymentHistoryAndNotification(db, {
        companyId,
        memberUids: company.memberUids,
        eventType: "PAYMENT_FAILED",
        billingCycle: planDef.billingCycle,
        currencyCode: safeCurrency,
        amount: taxBreakdown.totalAmount,
        paymentProvider,
        status: "FAILED",
        sessionId,
        paymentReference,
        reason: failureReason || "Gateway reported payment failure",
        notifyTitle: "Subscription Payment Failed",
        notifyMessage: failureReason || "Your recent subscription payment failed. Please retry checkout to maintain uninterrupted access.",
        notifySeverity: "ERROR",
      });
      return res.status(200).json({ ok: true, companyId, eventKind: "FAILED" });
    }

    const verificationStatus = eventKind === "REFUND" ? "REFUNDED" : (status === "ACTIVE" ? "VERIFIED" : status);
    const applied = await applyVerifiedSubscriptionAndInvoice(db, {
      companyId,
      companyRef,
      company,
      planDef,
      status: eventKind === "REFUND" ? "CANCELLED" : status,
      startMs: now,
      expiryMs: expiryEpochMs || calculatePlanExpiryEpochMs(planDef, now),
      paymentProvider,
      paymentReference: paymentReference || externalSubscriptionRef || `wh_${now}`,
      externalSubscriptionRef,
      verificationStatus,
      invoiceId: eventKind === "REFUND"
        ? `crn_${now}`
        : (sessionId ? `inv_${String(sessionId).slice(-10)}` : `inv_${now}`),
      countryCode: safeCountry,
      currencyCode: safeCurrency,
      taxBreakdown,
      relatedInvoiceId: sessionId ? `inv_${String(sessionId).slice(-10)}` : null,
    });

    if (sessionId) {
      await companyRef.collection("checkoutSessions").doc(String(sessionId)).set(
        {
          verificationStatus: eventKind === "REFUND" ? "REFUNDED" : verificationStatus,
          paymentReference: paymentReference || externalSubscriptionRef || null,
          failureReason: eventKind === "REFUND" ? (failureReason || "Refunded") : admin.firestore.FieldValue.delete(),
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    await recordPaymentHistoryAndNotification(db, {
      companyId,
      memberUids: company.memberUids,
      eventType: eventKind === "REFUND" ? "PAYMENT_REFUNDED" : "PAYMENT_VERIFIED",
      billingCycle: planDef.billingCycle,
      currencyCode: safeCurrency,
      amount: taxBreakdown.totalAmount,
      paymentProvider,
      status: verificationStatus,
      sessionId,
      invoiceNumber: applied.invoiceNumber,
      paymentReference: paymentReference || externalSubscriptionRef,
      reason: failureReason || null,
      notifyTitle: eventKind === "REFUND" ? `Refund Processed (${applied.invoiceNumber})` : `Payment Verified (${applied.invoiceNumber})`,
      notifyMessage: eventKind === "REFUND"
        ? `A refund credit note (${applied.invoiceNumber}) has been issued and workspace access is now in read-only mode.`
        : `Subscription for ${planDef.displayName} is now ACTIVE.`,
      notifySeverity: eventKind === "REFUND" ? "WARNING" : "INFO",
    });

    return res.status(200).json({
      ok: true,
      companyId,
      status: eventKind === "REFUND" ? "CANCELLED" : status,
      billingCycle: planDef.billingCycle,
      lifetimeAccess: applied.isLifetime,
      invoiceNumber: applied.invoiceNumber,
    });
  } catch (err) {
    console.error("subscriptionWebhook error", err);
    return res.status(500).json({ error: "Billing webhook error." });
  }
});

exports.checkSubscriptionRenewals = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "checkSubscriptionRenewals"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "renewalCheck", subjectKey: decoded.uid, maxRequests: 20, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId } = req.body || {};
    if (!isValidDocId(companyId)) {
      return res.status(400).json({ error: "Valid companyId is required." });
    }
    const { companyRef, company, member } = await requireCompanyMembership(db, companyId, decoded.uid);
    const isAdmin =
      company.ownerId === decoded.uid ||
      (member && ["COMPANY_OWNER", "COMPANY_ADMIN"].includes(member.role));
    if (!isAdmin) {
      return res.status(403).json({ error: "Only Company Owner or Admin can check subscription renewals." });
    }

    const subRef = companyRef.collection("subscriptions").doc("current");
    const subSnap = await subRef.get();
    if (!subSnap.exists) {
      return res.status(200).json({ reminderSent: false, reason: "No active subscription doc." });
    }
    const sub = subSnap.data() || {};
    if (sub.lifetimeAccess || sub.billingCycle === "LIFETIME" || !sub.expiryEpochMs || sub.expiryEpochMs <= 0) {
      return res.status(200).json({ reminderSent: false, reason: "Lifetime / non-expiring subscription." });
    }
    if (sub.renewalReminderSent === true) {
      return res.status(200).json({ reminderSent: false, alreadyNotified: true });
    }

    const cfg = await loadPlatformBillingConfig(db);
    const cc = String(company.countryCode || "AE").toUpperCase();
    const reminderDays = Number(cfg.catalog?.countries?.[cc]?.reminderDaysBefore || cfg.catalog?.defaultReminderDaysBefore || 7);
    const now = Date.now();
    const msUntilExpiry = sub.expiryEpochMs - now;
    const daysLeft = Math.ceil(msUntilExpiry / 86_400_000);

    if (msUntilExpiry > reminderDays * 86_400_000) {
      return res.status(200).json({ reminderSent: false, daysLeft, reminderWindowDays: reminderDays });
    }

    const expiryIso = new Date(sub.expiryEpochMs).toISOString().slice(0, 10);
    await subRef.update({
      renewalReminderSent: true,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    await recordPaymentHistoryAndNotification(db, {
      companyId,
      memberUids: company.memberUids,
      eventType: "RENEWAL_REMINDER",
      billingCycle: sub.billingCycle,
      currencyCode: sub.currencyCode || company.currencyCode || "AED",
      amount: Number(sub.priceAmount || 0),
      paymentProvider: sub.paymentProvider || "STOCKORA",
      status: "TRIAL",
      reason: `Subscription expires on ${expiryIso} (${Math.max(0, daysLeft)} days left).`,
      notifyTitle: msUntilExpiry <= 0 ? "Subscription Expired — Action Needed" : `Subscription Renewal Due in ${Math.max(0, daysLeft)} Day(s)`,
      notifyMessage: `Your ${sub.billingCycle} plan expires on ${expiryIso}. Review billing & complete checkout if needed to keep writes enabled.`,
      notifySeverity: msUntilExpiry <= 0 ? "ERROR" : "WARNING",
    });

    return res.status(200).json({
      reminderSent: true,
      reminded: true,
      daysRemaining: Math.max(0, daysLeft),
      daysLeft: Math.max(0, daysLeft),
      expiryDate: expiryIso,
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("checkSubscriptionRenewals error", err);
    return res.status(500).json({ error: "Renewal check failed." });
  }
});

exports.verifyCustomDomainTxt = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "verifyCustomDomainTxt"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    if (!(await enforceRateLimit(db, req, res, { scope: "dnsVerify", subjectKey: decoded.uid, maxRequests: 10, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }
    const { companyId, domainId } = req.body || {};
    if (!isValidDocId(companyId) || !isValidDocId(domainId)) {
      return res.status(400).json({ error: "Valid companyId and domainId are required." });
    }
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
    const cleanHost = String(dom.hostname || "").trim().toLowerCase();

    // Prevent cross-tenant domain hijacking: reject if another tenant already holds a VERIFIED claim
    const conflictSnap = await db
      .collectionGroup("customDomains")
      .where("hostname", "==", cleanHost)
      .where("verificationStatus", "==", "VERIFIED")
      .limit(5)
      .get();
    const conflict = conflictSnap.docs.find((d) => (d.data()?.companyId || "") !== companyId);
    if (conflict) {
      await recordSecurityAudit(db, {
        companyId,
        actorUid: decoded.uid,
        action: "CUSTOM_DOMAIN_OWNERSHIP_CONFLICT",
        outcome: "DENIED",
        severity: "WARNING",
        req,
        detail: `Hostname ${cleanHost} already verified by tenant ${conflict.data()?.companyId}`,
      });
      return res.status(409).json({
        error: `Domain '${cleanHost}' is already verified by another workspace.`,
      });
    }

    const txtRecords = await dns.resolveTxt(cleanHost).catch(() => []);
    const cnameRecords = await dns.resolveCname(cleanHost).catch(() => []);
    const flatValues = txtRecords.map((chunks) => chunks.join(""));
    const txtVerified = flatValues.some((txt) => txt.includes(dom.verificationToken));
    const expectedCnameTarget = String(process.env.STOCKORA_CNAME_TARGET || "gen-lang-client-0012111168.web.app").toLowerCase();
    const cnameVerified = cnameRecords.some((c) => {
      const normalized = String(c || "").toLowerCase().replace(/\.$/, "");
      return (
        normalized === expectedCnameTarget ||
        normalized === "web.stockora.app" ||
        normalized.endsWith(".web.app") ||
        normalized.endsWith(".firebaseapp.com")
      );
    });
    // Strict security rule: unverified or half-configured domains MUST NOT activate
    const verified = Boolean(txtVerified && cnameVerified);
    const now = Date.now();

    await domRef.update({
      verificationStatus: verified ? "VERIFIED" : "PENDING_DNS",
      tlsStatus: verified ? "ACTIVE" : "PENDING_PROVISION",
      cnameVerified,
      txtVerified,
      lastCheckedEpochMs: now,
      verifiedAtEpochMs: verified ? now : null,
      sslProvider: verified ? "FIREBASE_MANAGED_TLS" : "PENDING_DNS",
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    VERIFIED_DOMAIN_CACHE.delete(cleanHost);
    if (verified) {
      await companyRef.update({
        customDomainHost: cleanHost,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    }
    await recordSecurityAudit(db, {
      companyId,
      actorUid: decoded.uid,
      action: verified ? "CUSTOM_DOMAIN_VERIFIED" : "CUSTOM_DOMAIN_CHECK_PENDING",
      outcome: verified ? "ALLOWED" : "PENDING",
      severity: "INFO",
      req,
      detail: `Host=${cleanHost} TXT=${txtVerified} CNAME=${cnameVerified}`,
    });

    const missingParts = [];
    if (!txtVerified) missingParts.push("TXT verification record");
    if (!cnameVerified) missingParts.push(`CNAME -> ${expectedCnameTarget}`);

    return res.status(200).json({
      hostname: cleanHost,
      verified,
      txtVerified,
      cnameVerified,
      verificationStatus: verified ? "VERIFIED" : "PENDING_DNS",
      tlsStatus: verified ? "ACTIVE" : "PENDING_PROVISION",
      expectedToken: dom.verificationToken,
      expectedCnameTarget,
      observedTxtCount: flatValues.length,
      observedCnameCount: cnameRecords.length,
      message: verified
        ? `Domain ${cleanHost} verified (TXT + CNAME) and HTTPS/SSL activated.`
        : `Domain locked pending: ${missingParts.join(" & ")}.`,
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("verifyCustomDomainTxt error", err);
    return res.status(500).json({ error: "DNS verification error." });
  }
});

exports.resolveTenantByDomain = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "resolveTenantByDomain"))) return;
  if (!["GET", "POST"].includes(req.method)) {
    return res.status(405).json({ error: "Method not allowed" });
  }
  if (!(await enforceRateLimit(db, req, res, { scope: "domainResolve", maxRequests: 60, windowMs: 60_000 }))) {
    return;
  }
  try {
    const rawHost = String((req.body && req.body.hostname) || req.query.hostname || req.headers["x-forwarded-host"] || req.headers.host || "")
      .split(":")[0]
      .trim()
      .toLowerCase();
    if (!rawHost || !/^[a-z0-9.-]{3,120}$/.test(rawHost)) {
      return res.status(400).json({ resolved: false, error: "Valid hostname is required." });
    }

    const domSnap = await db
      .collectionGroup("customDomains")
      .where("hostname", "==", rawHost)
      .where("verificationStatus", "==", "VERIFIED")
      .limit(1)
      .get();
    if (domSnap.empty) {
      const pendingSnap = await db
        .collectionGroup("customDomains")
        .where("hostname", "==", rawHost)
        .limit(1)
        .get();
      if (!pendingSnap.empty) {
        const pendingDom = pendingSnap.docs[0].data() || {};
        await recordSecurityAudit(db, {
          companyId: pendingDom.companyId,
          action: "UNVERIFIED_DOMAIN_BLOCKED",
          outcome: "DENIED",
          severity: "WARNING",
          req,
          detail: `Blocked unverified custom domain ${rawHost} (status=${pendingDom.verificationStatus}, tls=${pendingDom.tlsStatus})`,
        });
        return res.status(403).json({
          resolved: false,
          verificationStatus: pendingDom.verificationStatus || "PENDING_DNS",
          tlsStatus: pendingDom.tlsStatus || "PENDING_PROVISION",
          error: "Unverified custom domain is locked until DNS (TXT & CNAME) & SSL verification completes.",
        });
      }
      return res.status(404).json({ resolved: false, error: "Custom domain is not registered." });
    }
    const dom = domSnap.docs[0].data() || {};
    if (dom.verificationStatus !== "VERIFIED" || dom.tlsStatus !== "ACTIVE" || dom.txtVerified === false || dom.cnameVerified === false) {
      await recordSecurityAudit(db, {
        companyId: dom.companyId,
        action: "UNVERIFIED_DOMAIN_BLOCKED",
        outcome: "DENIED",
        severity: "WARNING",
        req,
        detail: `Blocked custom domain ${rawHost} (status=${dom.verificationStatus}, tls=${dom.tlsStatus})`,
      });
      return res.status(403).json({
        resolved: false,
        verificationStatus: dom.verificationStatus || "PENDING_DNS",
        tlsStatus: dom.tlsStatus || "PENDING_PROVISION",
        error: "Unverified custom domain is locked until DNS & SSL verification completes.",
      });
    }
    const cmpSnap = await db.collection("companies").doc(dom.companyId).get();
    if (!cmpSnap.exists) {
      return res.status(404).json({ resolved: false, error: "Workspace not found." });
    }
    const cmp = cmpSnap.data() || {};
    return res.status(200).json({
      resolved: true,
      hostname: rawHost,
      companyId: dom.companyId,
      companyName: cmp.name,
      tagline: cmp.tagline || "",
      countryCode: cmp.countryCode || "AE",
      currencyCode: cmp.currencyCode || "AED",
      timeZoneId: cmp.timeZoneId || "UTC",
      languageCode: cmp.languageCode || "en",
      primaryColorHex: cmp.primaryColorHex || "#5367D9",
      redirectToPrimary: Boolean(dom.redirectToPrimary),
      verificationStatus: dom.verificationStatus,
      tlsStatus: dom.tlsStatus,
    });
  } catch (err) {
    console.error("resolveTenantByDomain error", err);
    return res.status(500).json({ resolved: false, error: "Domain resolution failed." });
  }
});

/**
 * Global Super Admin Platform Telemetry (Phase 6)
 * Aggregates ONLY SaaS metadata (companies registry, billing subscriptions/invoices, payment statuses,
 * device app versions, custom domains, support grants & security audit logs).
 * NEVER accesses private customer business ledgers (products, salesOrders, purchaseOrders, financialEntries).
 */
exports.getSuperAdminDashboardMetrics = onRequest({ cors: false }, async (req, res) => {
  const db = getStockoraDb();
  if (!(await applyStrictCors(db, req, res, "getSuperAdminDashboardMetrics"))) return;
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    const decoded = await authenticateBearer(req, db);
    const isSuper = await isSuperAdminUid(db, decoded);
    if (!isSuper) {
      await recordSecurityAudit(db, {
        actorUid: decoded.uid,
        action: "SUPER_ADMIN_METRICS_DENIED",
        outcome: "DENIED",
        severity: "WARNING",
        req,
        detail: "Non-SuperAdmin attempted to query platform metrics",
      });
      return res.status(403).json({ error: "Platform Super Admin privileges required." });
    }
    if (!(await enforceRateLimit(db, req, res, { scope: "superAdminMetrics", subjectKey: decoded.uid, maxRequests: 30, windowMs: 60_000, actorUid: decoded.uid }))) {
      return;
    }

    const pingStart = Date.now();
    const [
      companiesSnap,
      subsSnap,
      invoicesSnap,
      payHistorySnap,
      checkoutsSnap,
      devicesSnap,
      domainsSnap,
      grantsSnap,
      releaseSnap,
      auditSnap,
    ] = await Promise.all([
      db.collection("companies").get(),
      db.collectionGroup("subscriptions").get(),
      db.collectionGroup("subscriptionInvoices").get(),
      db.collectionGroup("paymentHistory").get(),
      db.collectionGroup("checkoutSessions").get(),
      db.collectionGroup("devices").get(),
      db.collectionGroup("customDomains").get(),
      db.collectionGroup("supportGrants").get(),
      db.collection("platformConfig").doc("androidRelease").get(),
      db.collection("_securityAuditLogs").orderBy("recordedAtEpochMs", "desc").limit(20).get().catch(() => ({ docs: [] })),
    ]);
    const queryLatencyMs = Math.max(1, Date.now() - pingStart);
    const now = Date.now();

    const countryMap = new Map();
    const statusMap = { ACTIVE: 0, TRIAL: 0, EXPIRED: 0, SUSPENDED: 0, CANCELLED: 0 };
    const companies = [];
    companiesSnap.docs.forEach((docSnap) => {
      const c = docSnap.data() || {};
      const cc = String(c.countryCode || "AE").toUpperCase();
      const st = String(c.status || "TRIAL").toUpperCase();
      if (Object.prototype.hasOwnProperty.call(statusMap, st)) {
        statusMap[st] += 1;
      }
      if (!countryMap.has(cc)) {
        countryMap.set(cc, { countryCode: cc, total: 0, active: 0, trial: 0, expired: 0 });
      }
      const bucket = countryMap.get(cc);
      bucket.total += 1;
      if (st === "ACTIVE") bucket.active += 1;
      else if (st === "TRIAL") bucket.trial += 1;
      else if (st === "EXPIRED" || st === "SUSPENDED" || st === "CANCELLED") bucket.expired += 1;

      companies.push({
        id: docSnap.id,
        name: c.name || docSnap.id,
        countryCode: cc,
        currencyCode: c.currencyCode || "AED",
        industryType: c.industryType || "GENERAL_TRADING",
        status: st,
        billingCycle: c.billingCycle || c.subscriptionPlan || "FREE_TRIAL",
        lifetimeAccess: Boolean(c.lifetimeAccess),
        memberCount: Array.isArray(c.memberUids) ? c.memberUids.length : 0,
        customDomainHost: c.customDomainHost || null,
      });
    });

    let activeSubscriptions = 0;
    let trialAccounts = 0;
    let expiredAccounts = 0;
    let lifetimeSubscriptions = 0;
    subsSnap.docs.forEach((sDoc) => {
      const s = sDoc.data() || {};
      const st = String(s.status || "").toUpperCase();
      if (st === "ACTIVE") activeSubscriptions += 1;
      else if (st === "TRIAL") trialAccounts += 1;
      else if (["EXPIRED", "SUSPENDED", "CANCELLED"].includes(st)) expiredAccounts += 1;
      if (s.lifetimeAccess || s.billingCycle === "LIFETIME") lifetimeSubscriptions += 1;
    });

    const revMap = new Map();
    invoicesSnap.docs.forEach((iDoc) => {
      const inv = iDoc.data() || {};
      const cur = String(inv.currencyCode || "AED").toUpperCase();
      if (!revMap.has(cur)) {
        revMap.set(cur, { currencyCode: cur, grossRevenue: 0, taxCollected: 0, paidInvoices: 0, refundedCount: 0 });
      }
      const rb = revMap.get(cur);
      const vst = String(inv.verificationStatus || "").toUpperCase();
      const totalAmt = Number(inv.totalAmount ?? inv.totalAed ?? 0);
      const taxAmt = Number(inv.taxAmount ?? inv.vatAmountAed ?? 0);
      if (vst === "VERIFIED") {
        rb.grossRevenue = Math.round((rb.grossRevenue + totalAmt) * 100) / 100;
        rb.taxCollected = Math.round((rb.taxCollected + taxAmt) * 100) / 100;
        rb.paidInvoices += 1;
      } else if (vst === "REFUNDED") {
        rb.refundedCount += 1;
      }
    });

    const payStatus = { VERIFIED: 0, PENDING_VERIFICATION: 0, FAILED: 0, REFUNDED: 0 };
    checkoutsSnap.docs.forEach((cDoc) => {
      const cs = cDoc.data() || {};
      const vst = String(cs.verificationStatus || "").toUpperCase();
      if (vst === "PENDING_VERIFICATION") payStatus.PENDING_VERIFICATION += 1;
      else if (vst === "VERIFIED") payStatus.VERIFIED += 1;
      else if (vst === "FAILED" || vst === "CANCELLED") payStatus.FAILED += 1;
    });
    payHistorySnap.docs.forEach((pDoc) => {
      const ph = pDoc.data() || {};
      const ev = String(ph.eventType || ph.status || "").toUpperCase();
      if (ev.includes("REFUND")) payStatus.REFUNDED += 1;
      else if (ev.includes("FAILED")) payStatus.FAILED += 1;
    });

    const versionMap = new Map();
    devicesSnap.docs.forEach((dDoc) => {
      const d = dDoc.data() || {};
      const ver = String(d.appVersion || "unknown").trim();
      if (!versionMap.has(ver)) {
        versionMap.set(ver, { appVersion: ver, deviceCount: 0, activeDevices: 0 });
      }
      const vb = versionMap.get(ver);
      vb.deviceCount += 1;
      if (String(d.approvalStatus || "ACTIVE").toUpperCase() === "ACTIVE") vb.activeDevices += 1;
    });

    let verifiedDomains = 0;
    let pendingDomains = 0;
    let activeTlsDomains = 0;
    domainsSnap.docs.forEach((domDoc) => {
      const dm = domDoc.data() || {};
      if (dm.verificationStatus === "VERIFIED") verifiedDomains += 1;
      else pendingDomains += 1;
      if (dm.tlsStatus === "ACTIVE") activeTlsDomains += 1;
    });

    let activeGrantsCount = 0;
    const recentSupportGrants = [];
    grantsSnap.docs.forEach((gDoc) => {
      const g = gDoc.data() || {};
      const isAct = g.status === "ACTIVE" && Number(g.expiresAtEpochMs || 0) > now && !g.revokedAtEpochMs;
      if (isAct) activeGrantsCount += 1;
      recentSupportGrants.push({
        id: gDoc.id,
        companyId: g.companyId || "",
        supportAgentUid: g.supportAgentUid || "",
        reason: g.reason || "",
        status: isAct ? "ACTIVE" : (g.status || "EXPIRED"),
        expiresAtEpochMs: Number(g.expiresAtEpochMs || 0),
        grantedAtEpochMs: Number(g.grantedAtEpochMs || 0),
      });
    });
    recentSupportGrants.sort((a, b) => b.grantedAtEpochMs - a.grantedAtEpochMs);

    const recentAuditLogs = (auditSnap.docs || []).map((aDoc) => {
      const a = aDoc.data() || {};
      return {
        id: aDoc.id,
        companyId: a.companyId || null,
        action: a.action || "",
        outcome: a.outcome || "",
        severity: a.severity || "INFO",
        detail: a.detail || "",
        recordedAtEpochMs: Number(a.recordedAtEpochMs || 0),
      };
    });

    await recordSecurityAudit(db, {
      actorUid: decoded.uid,
      action: "SUPER_ADMIN_METRICS_VIEWED",
      outcome: "ALLOWED",
      severity: "INFO",
      req,
      detail: `Aggregated metadata for ${companies.length} companies (zero private ledger reads)`,
    });

    return res.status(200).json({
      generatedAtEpochMs: now,
      zeroLedgerAccessEnforced: true,
      totalCompanies: companies.length,
      companiesByCountry: Array.from(countryMap.values()).sort((a, b) => b.total - a.total),
      accountStatusBreakdown: statusMap,
      subscriptionsSummary: {
        activeSubscriptions,
        trialAccounts: Math.max(trialAccounts, statusMap.TRIAL),
        expiredAccounts: Math.max(expiredAccounts, statusMap.EXPIRED + statusMap.SUSPENDED + statusMap.CANCELLED),
        lifetimeSubscriptions,
      },
      revenueByCurrency: Array.from(revMap.values()).sort((a, b) => b.grossRevenue - a.grossRevenue),
      paymentStatus: payStatus,
      portalHealth: {
        status: "ONLINE",
        version: "6.0.0-global-saas",
        databaseId: FIRESTORE_DB_ID,
        queryLatencyMs,
        verifiedDomains,
        pendingDomains,
        activeTlsDomains,
      },
      appVersions: Array.from(versionMap.values()).sort((a, b) => b.deviceCount - a.deviceCount),
      totalRegisteredDevices: devicesSnap.size,
      androidRelease: releaseSnap.exists ? releaseSnap.data() : null,
      supportGrants: {
        activeCount: activeGrantsCount,
        totalCount: recentSupportGrants.length,
        recent: recentSupportGrants.slice(0, 15),
      },
      recentAuditLogs,
      companies,
    });
  } catch (err) {
    if (err && err.status) {
      return res.status(err.status).json({ error: err.message });
    }
    console.error("getSuperAdminDashboardMetrics error", err);
    return res.status(500).json({ error: "Unable to load Super Admin platform metrics." });
  }
});
