import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signInWithEmailAndPassword,
  createUserWithEmailAndPassword,
  updateProfile,
  sendPasswordResetEmail,
  signInWithCustomToken,
  signOut,
  onAuthStateChanged,
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import {
  getFirestore,
  collection,
  doc,
  getDoc,
  getDocs,
  setDoc,
  addDoc,
  updateDoc,
  deleteDoc,
  query,
  where,
  writeBatch,
  onSnapshot,
  serverTimestamp,
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";
import {
  INTERNATIONAL_COUNTRIES,
  INDUSTRY_TYPES,
  LANGUAGES,
  DEFAULT_AE_CATALOG,
  COUNTRY_TAX_PRESETS,
  I18N,
} from "./countries.js";
import { downloadSubscriptionInvoicePdf } from "./invoicePdf.js";

const PROJECT_ID = "gen-lang-client-0012111168";
const DATABASE_ID = "ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500";
const STORAGE_KEY = "stockora_web_firebase_cfg";
const PIN_SESSION_KEY = "stockora_pin_session";
const THEME_KEY = "stockora_web_theme";
const LANG_KEY = "stockora_web_lang";
const SESSION_IDLE_MS = 30 * 60 * 1000;
let activeLangCode = "en";
let idleSessionTimer = null;
let pinExpiryCheckInterval = null;

const CORE_LAUNCH_FEATURES = [
  "Manual Stock Entry",
  "QR Code Scanning",
  "Inventory Management",
  "Sales and Purchase Management",
  "Customer Management",
  "Business Reports",
];

const CORE_LAUNCH_MODULES = [
  "PRODUCT_MASTER", "INVENTORY", "WAREHOUSES", "TRANSFERS",
  "STOCK_VERIFICATION", "QR_BARCODE", "SALES", "PURCHASES",
  "PURCHASE_COMPANIES", "SUPPLIERS", "CUSTOMERS", "CUSTOMER_ACCOUNTS",
  "REPORTS", "DOCUMENTS",
];

const FULL_ADMIN_PERMS = [
  "VIEW", "CREATE", "EDIT", "DELETE", "APPROVE", "EXPORT",
  "PRINT", "CONFIGURE", "MANAGE_USERS", "MANAGE_SETTINGS", "MANAGE_INVENTORY",
];

let firebaseApp = null;
let auth = null;
let db = null;
let currentUser = null;
let isSuperAdminUser = false;
let companies = [];
let activeCompany = null;
let currentMember = null;
let companyUnsubs = [];
let companiesListUnsub = null;
let resolvedCustomDomainTenant = null;

let platformConfig = {
  billingCatalog: {
    defaultCountryCode: "AE",
    countries: { AE: DEFAULT_AE_CATALOG },
  },
  taxRules: {
    countries: { ...COUNTRY_TAX_PRESETS },
  },
  paymentGateways: {
    enabledProviders: ["STRIPE", "RAZORPAY", "PAYPAL"],
    billingApiBaseUrl: "",
  },
};

let state = {
  products: [],
  categories: [],
  locations: [],
  warehouseStock: [],
  stockMovements: [],
  customers: [],
  suppliers: [],
  purchaseOrders: [],
  salesOrders: [],
  deliveries: [],
  devices: [],
  supportGrants: [],
  customDomains: [],
  announcements: [],
  subscriptions: [],
  subscriptionInvoices: [],
  checkoutSessions: [],
  paymentHistory: [],
  members: [],
  staffSecurityEvents: [],
  auditLogs: [],
};

const el = (id) => document.getElementById(id);

function escapeHtml(val) {
  return String(val ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function showToast(msg, isError = false) {
  const box = el("toastBanner");
  box.textContent = msg;
  box.style.borderColor = isError ? "#D9534F" : "#63C5DA";
  box.classList.remove("hidden");
  clearTimeout(box._timer);
  box._timer = setTimeout(() => box.classList.add("hidden"), 4200);
}

function genId(prefix) {
  const bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  return `${prefix}_${Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("")}`;
}

function omitNulls(obj) {
  const out = {};
  for (const [k, v] of Object.entries(obj || {})) {
    if (v !== null && v !== undefined) out[k] = v;
  }
  return out;
}

function getMemberUids() {
  const list = Array.isArray(activeCompany?.memberUids) ? [...activeCompany.memberUids] : [];
  if (currentUser?.uid && !list.includes(currentUser.uid)) list.push(currentUser.uid);
  return Array.from(new Set(list)).slice(0, 50);
}

function isWriteRestricted() {
  if (!activeCompany) return true;
  if (["EXPIRED", "SUSPENDED", "CANCELLED"].includes(activeCompany.status)) return true;
  if (currentMember && ["COMPANY_OWNER", "SUPERVISOR"].includes(currentMember.role)) return true;
  if (!currentMember && activeCompany.ownerId === currentUser?.uid) return false;
  return false;
}

function isViewOnlyOwner() {
  return Boolean(currentMember && currentMember.role === "COMPANY_OWNER");
}

function isViewOnlySupervisor() {
  return Boolean(currentMember && currentMember.role === "SUPERVISOR");
}

function isStaffRole() {
  return Boolean(currentMember && currentMember.role === "STAFF");
}

function canViewAuditLogs() {
  return isAdminUser() || isViewOnlyOwner();
}

function isAdminUser() {
  if (!activeCompany || !currentUser) return false;
  if (currentMember) {
    return currentMember.role === "COMPANY_ADMIN" &&
      currentMember.active !== false &&
      currentMember.softDeleted !== true &&
      (!currentMember.accountStatus || currentMember.accountStatus === "ACTIVE");
  }
  return activeCompany.ownerId === currentUser.uid;
}

function saveWebPinSession({ uid, companyId, employeeId, role, expiresAtEpochMs }) {
  try {
    localStorage.setItem(PIN_SESSION_KEY, JSON.stringify({
      uid, companyId, employeeId, role, expiresAtEpochMs: Number(expiresAtEpochMs || 0),
    }));
  } catch (_) {}
}

function getWebPinSession(uid = null) {
  try {
    const raw = localStorage.getItem(PIN_SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (uid && parsed.uid !== uid) return null;
    return parsed;
  } catch (_) {
    return null;
  }
}

function clearWebPinSession() {
  try {
    localStorage.removeItem(PIN_SESSION_KEY);
  } catch (_) {}
}

function isWebPinSessionExpired(uid) {
  const sess = getWebPinSession(uid);
  if (!sess || !sess.expiresAtEpochMs) return false;
  return Date.now() > Number(sess.expiresAtEpochMs);
}

async function performWebLogout(noticeMsg = null) {
  if (!auth) return;
  try {
    const sess = getWebPinSession(currentUser?.uid);
    if (currentUser && sess?.companyId) {
      await callBillingFunction("logoutPinSession", { companyId: sess.companyId }).catch(() => {});
    }
  } catch (_) {}
  clearWebPinSession();
  await signOut(auth);
  if (noticeMsg) {
    el("authStatus").textContent = noticeMsg;
    showToast(noticeMsg, true);
  }
}

function computePinStatus(member, nowMs = Date.now()) {
  if (member?.lockedUntilEpochMs && Number(member.lockedUntilEpochMs) > nowMs) return "LOCKED";
  if (member?.pinHash) return "PIN SET";
  return "NO PIN";
}

function computePasswordStatus(member, nowMs = Date.now()) {
  if (member?.lockedUntilEpochMs && Number(member.lockedUntilEpochMs) > nowMs) return "LOCKED";
  if (member?.passwordHash) return "PASSWORD SET";
  return "NO PASSWORD";
}

function isDeletedMember(member) {
  return Boolean(member?.softDeleted || member?.accountStatus === "DELETED");
}

function isMemberActiveNow(member) {
  return Boolean(
    member &&
    !isDeletedMember(member) &&
    member.active !== false &&
    (!member.accountStatus || member.accountStatus === "ACTIVE")
  );
}

function canDeactivateOrDeleteWebMember(targetMember, isDeletion) {
  if (!activeCompany || !targetMember) return { allowed: false, reason: "Missing member context." };
  const targetUid = targetMember.userId || targetMember.id;
  if (isDeletedMember(targetMember)) return { allowed: false, reason: "User is already deleted." };
  if (isDeletion && currentUser?.uid && targetUid === currentUser.uid) {
    return { allowed: false, reason: "You cannot delete your own account." };
  }
  if (activeCompany.ownerId && targetUid === activeCompany.ownerId) {
    return { allowed: false, reason: "Primary Company Owner cannot be deleted or deactivated." };
  }
  if (targetMember.role === "COMPANY_ADMIN" && isMemberActiveNow(targetMember)) {
    const otherActiveAdmins = (state.members || []).filter((m) =>
      (m.userId || m.id) !== targetUid && m.role === "COMPANY_ADMIN" && isMemberActiveNow(m)
    ).length;
    if (otherActiveAdmins === 0) {
      return { allowed: false, reason: "Cannot delete or deactivate the last active Company Admin." };
    }
  }
  return { allowed: true, reason: "" };
}

function generateGlobalEmployeeIdCandidate() {
  const alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
  const bytes = new Uint8Array(6);
  crypto.getRandomValues(bytes);
  let suffix = "";
  for (let i = 0; i < 6; i += 1) suffix += alphabet[bytes[i] % alphabet.length];
  return `STK-${suffix}`;
}

function initThemeToggle() {
  const saved = localStorage.getItem(THEME_KEY);
  const prefersDark = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
  applyTheme(saved ? saved === "dark" : prefersDark);
  el("themeToggleBtn").addEventListener("click", () => {
    const nextDark = !document.body.classList.contains("dark-theme");
    localStorage.setItem(THEME_KEY, nextDark ? "dark" : "light");
    applyTheme(nextDark);
    if (currentUser && db) {
      updateDoc(doc(db, "userProfiles", currentUser.uid), {
        themeMode: nextDark ? "DARK" : "LIGHT",
        updatedAt: serverTimestamp(),
      }).catch(() => {});
    }
  });
}

function applyTheme(dark) {
  document.body.classList.toggle("dark-theme", dark);
  document.documentElement.style.backgroundColor = dark ? "#171B2E" : "#F3F4FA";
  const dict = { ...I18N.en, ...(I18N[activeLangCode] || {}) };
  el("themeToggleBtn").textContent = dark ? (dict.theme_light || "Light Mode") : (dict.theme_dark || "Dark Mode");
}

function initSelectors() {
  const langSel = el("languageSelect");
  const setLangSel = el("setLanguage");
  LANGUAGES.forEach((l) => {
    const o1 = document.createElement("option");
    o1.value = l.code;
    o1.textContent = l.label;
    langSel.appendChild(o1);
    const o2 = o1.cloneNode(true);
    setLangSel.appendChild(o2);
  });
  const savedLang = localStorage.getItem(LANG_KEY) || "en";
  langSel.value = LANGUAGES.some((l) => l.code === savedLang) ? savedLang : "en";
  applyLanguage(langSel.value, false);

  langSel.addEventListener("change", () => applyLanguage(langSel.value, true));

  const setInd = el("setIndustry");
  INDUSTRY_TYPES.forEach((i) => {
    const opt = document.createElement("option");
    opt.value = i.code;
    opt.textContent = i.label;
    setInd.appendChild(opt);
  });

  const setCountry = el("setCountry");
  const saPricingCountry = el("saPricingCountry");
  const saTaxCountry = el("saTaxCountry");
  INTERNATIONAL_COUNTRIES.forEach((c) => {
    const opt = document.createElement("option");
    opt.value = c.code;
    opt.textContent = `${c.name} (${c.currency})`;
    setCountry.appendChild(opt);
    if (saPricingCountry) saPricingCountry.appendChild(opt.cloneNode(true));
    if (saTaxCountry) saTaxCountry.appendChild(opt.cloneNode(true));
  });
  if (saPricingCountry) {
    saPricingCountry.addEventListener("change", populateSuperAdminPricingForm);
  }
  if (saTaxCountry) {
    saTaxCountry.addEventListener("change", populateSuperAdminTaxForm);
  }
}

function applyLanguage(code, persistToProfile = false) {
  const lang = LANGUAGES.find((l) => l.code === code) || LANGUAGES[0];
  activeLangCode = lang.code;
  localStorage.setItem(LANG_KEY, lang.code);
  if (el("languageSelect") && el("languageSelect").value !== lang.code) {
    el("languageSelect").value = lang.code;
  }
  document.documentElement.lang = lang.code;
  document.documentElement.dir = lang.rtl ? "rtl" : "ltr";
  const dict = { ...I18N.en, ...(I18N[lang.code] || {}) };
  document.querySelectorAll("[data-i18n]").forEach((node) => {
    const key = node.getAttribute("data-i18n");
    if (dict[key]) node.textContent = dict[key];
  });
  applyTheme(document.body.classList.contains("dark-theme"));
  if (persistToProfile && currentUser && db) {
    updateDoc(doc(db, "userProfiles", currentUser.uid), {
      languageCode: lang.code,
      updatedAt: serverTimestamp(),
    }).catch(() => {});
  }
  if (activeCompany) {
    renderOverview();
    renderBillingTab();
  }
}

function bindTabsAndAuthPanes() {
  document.querySelectorAll(".auth-tab").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".auth-tab").forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      const target = btn.getAttribute("data-auth-tab");
      ["google", "email", "pin", "config"].forEach((pane) => {
        el(`authPane-${pane}`).classList.toggle("hidden", pane !== target);
      });
    });
  });

  document.querySelectorAll("#portalSidebar .nav-item").forEach((btn) => {
    btn.addEventListener("click", () => {
      switchWorkspaceTab(btn.getAttribute("data-tab"));
      el("portalSidebar").classList.add("mobile-closed");
    });
  });

  el("mobileMenuBtn").addEventListener("click", () => {
    el("portalSidebar").classList.toggle("mobile-closed");
  });
  el("closeModalBtn").addEventListener("click", closeModal);
  el("actionModalBackdrop").addEventListener("click", (e) => {
    if (e.target === el("actionModalBackdrop")) closeModal();
  });
}

function switchWorkspaceTab(tabName) {
  document.querySelectorAll("#portalSidebar .nav-item").forEach((b) => {
    b.classList.toggle("active", b.getAttribute("data-tab") === tabName);
  });
  document.querySelectorAll(".tab-panel").forEach((p) => {
    p.classList.toggle("hidden", p.id !== `tab-${tabName}`);
  });
}

function openModal(title, html, onReady) {
  el("actionModalTitle").textContent = title;
  el("actionModalBody").innerHTML = html;
  el("actionModalBackdrop").classList.remove("hidden");
  if (onReady) onReady();
}

function closeModal() {
  el("actionModalBackdrop").classList.add("hidden");
  el("actionModalBody").innerHTML = "";
}

function clearCompanyListeners() {
  companyUnsubs.forEach((u) => {
    try { u(); } catch (_) {}
  });
  companyUnsubs = [];
}

async function ensureUserProfile(user, preferredDisplayName) {
  const ref = doc(db, "userProfiles", user.uid);
  const snap = await getDoc(ref).catch(() => null);
  if (snap && snap.exists()) {
    return snap.data();
  }
  const profile = {
    userId: user.uid,
    displayName: (preferredDisplayName || user.displayName || user.email?.split("@")[0] || "Business User").slice(0, 80),
    email: (user.email || "").slice(0, 120) || null,
    languageCode: el("languageSelect").value || "en",
    themeMode: document.body.classList.contains("dark-theme") ? "DARK" : "LIGHT",
    dashboardWidgets: ["KPI_OVERVIEW", "STOCK_ALERTS", "RECENT_SALES", "SUBSCRIPTION"],
    freeTrialUsed: false,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  };
  Object.keys(profile).forEach((k) => profile[k] == null && delete profile[k]);
  await setDoc(ref, profile);
  return profile;
}

async function tryInitFirebase(cfg) {
  if (!cfg || !cfg.apiKey || !cfg.appId) return false;
  firebaseApp = initializeApp({
    apiKey: cfg.apiKey,
    authDomain: cfg.authDomain || `${PROJECT_ID}.firebaseapp.com`,
    projectId: PROJECT_ID,
    appId: cfg.appId,
  });
  auth = getAuth(firebaseApp);
  db = getFirestore(firebaseApp, DATABASE_ID);
  el("firebaseConnPill").textContent = "Cloud Ready";
  el("firebaseConnPill").className = "pill pill-success";
  el("authStatus").textContent = "Connected to STOCKORA Firebase Auth & Enterprise Firestore.";

  onAuthStateChanged(auth, async (user) => {
    currentUser = user;
    clearCompanyListeners();
    if (pinExpiryCheckInterval) {
      clearInterval(pinExpiryCheckInterval);
      pinExpiryCheckInterval = null;
    }
    if (companiesListUnsub) {
      companiesListUnsub();
      companiesListUnsub = null;
    }

    if (!user) {
      el("authPortalMain").classList.remove("hidden");
      el("appPortalShell").classList.add("hidden");
      el("signOutBtn").classList.add("hidden");
      el("tenantSwitcherWrap").classList.add("hidden");
      el("mobileMenuBtn").classList.add("hidden");
      el("readonlyBanner").classList.add("hidden");
      activeCompany = null;
      companies = [];
      return;
    }

    if (isWebPinSessionExpired(user.uid)) {
      await performWebLogout("Your PIN session expired after 12 hours. Please sign in again.");
      return;
    }

    pinExpiryCheckInterval = setInterval(() => {
      if (currentUser && isWebPinSessionExpired(currentUser.uid)) {
        performWebLogout("Your PIN session expired. Please sign in again.");
      }
    }, 60_000);

    el("authPortalMain").classList.add("hidden");
    el("appPortalShell").classList.remove("hidden");
    el("signOutBtn").classList.remove("hidden");
    el("mobileMenuBtn").classList.remove("hidden");

    await ensureUserProfile(user).catch(() => null);
    await loadPlatformBillingConfig().catch(() => null);
    const tokenRes = await user.getIdTokenResult();
    const adminDoc = await getDoc(doc(db, "admins", user.uid)).catch(() => null);
    isSuperAdminUser = Boolean(tokenRes.claims.superAdmin || (adminDoc && adminDoc.exists()));
    el("superAdminTabBtn").classList.toggle("hidden", !isSuperAdminUser);

    subscribeTenantWorkspaces();
  });
  return true;
}

async function loadPlatformBillingConfig() {
  if (!db) return;
  const [catSnap, taxSnap, gwSnap] = await Promise.all([
    getDoc(doc(db, "platformConfig", "billingCatalog")).catch(() => null),
    getDoc(doc(db, "platformConfig", "taxRules")).catch(() => null),
    getDoc(doc(db, "platformConfig", "paymentGateways")).catch(() => null),
  ]);
  if (catSnap && catSnap.exists()) {
    const data = catSnap.data() || {};
    platformConfig.billingCatalog = {
      defaultCountryCode: data.defaultCountryCode || "AE",
      countries: { AE: DEFAULT_AE_CATALOG, ...(data.countries || {}) },
    };
  }
  if (taxSnap && taxSnap.exists()) {
    const data = taxSnap.data() || {};
    platformConfig.taxRules = {
      countries: { ...COUNTRY_TAX_PRESETS, ...(data.countries || {}) },
    };
  }
  if (gwSnap && gwSnap.exists()) {
    const data = gwSnap.data() || {};
    platformConfig.paymentGateways = {
      enabledProviders: Array.isArray(data.enabledProviders) && data.enabledProviders.length
        ? data.enabledProviders
        : ["STRIPE", "RAZORPAY", "PAYPAL"],
      billingApiBaseUrl: String(data.billingApiBaseUrl || "").trim(),
    };
  }
  populateSuperAdminPricingForm();
  populateSuperAdminTaxForm();
  populateSuperAdminGatewaysForm();
  if (activeCompany) renderBillingTab();
}

function subscribeTenantWorkspaces() {
  if (!currentUser || !db) return;
  const q = query(collection(db, "companies"), where("memberUids", "array-contains", currentUser.uid));
  companiesListUnsub = onSnapshot(q, async (snap) => {
    companies = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    const sel = el("companySelect");
    const prevId = activeCompany?.id;
    sel.innerHTML = "";
    companies.forEach((c) => {
      const opt = document.createElement("option");
      opt.value = c.id;
      opt.textContent = `${c.name} (${c.countryCode || "AE"} • ${c.currencyCode || "AED"})`;
      sel.appendChild(opt);
    });

    if (companies.length === 0) {
      el("tenantSwitcherWrap").classList.remove("hidden");
      el("noCompanyCard").classList.remove("hidden");
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.add("hidden"));
      activeCompany = null;
      return;
    }

    el("noCompanyCard").classList.add("hidden");
    el("tenantSwitcherWrap").classList.remove("hidden");
    const chosen =
      companies.find((c) => c.id === prevId) ||
      (resolvedCustomDomainTenant && companies.find((c) => c.id === resolvedCustomDomainTenant.companyId)) ||
      companies[0];
    sel.value = chosen.id;
    if (!activeCompany || activeCompany.id !== chosen.id) {
      await attachCompanyRealtime(chosen);
    } else {
      activeCompany = chosen;
      renderCompanyHeader();
    }
    if (isSuperAdminUser) {
      loadSuperAdminDirectory();
    }
  });
}

async function attachCompanyRealtime(company) {
  if (!company || !db || !currentUser) return;
  clearCompanyListeners();
  activeCompany = company;
  state = {
    products: [], categories: [], locations: [], warehouseStock: [], stockMovements: [],
    customers: [], suppliers: [], purchaseOrders: [], salesOrders: [], deliveries: [],
    devices: [], supportGrants: [], customDomains: [], announcements: [], subscriptions: [],
    subscriptionInvoices: [], checkoutSessions: [], paymentHistory: [],
    members: [], staffSecurityEvents: [], auditLogs: [],
  };

  const memberSnap = await getDoc(doc(db, `companies/${company.id}/members`, currentUser.uid)).catch(() => null);
  currentMember = memberSnap && memberSnap.exists() ? memberSnap.data() : null;
  renderCompanyHeader();
  renderBillingTab();
  renderUsersAndRoleSecurity();
  switchWorkspaceTab("overview");

  // Live watch own member doc for immediate deactivation / PIN session revocation / expiry enforcement
  const selfMemberUnsub = onSnapshot(doc(db, `companies/${company.id}/members`, currentUser.uid), (snap) => {
    if (!snap.exists()) return;
    currentMember = snap.data();
    renderCompanyHeader();
    renderUsersAndRoleSecurity();
    const pinSess = getWebPinSession(currentUser?.uid);
    if (pinSess) {
      const sid = String(currentMember.activeSessionId || "");
      const deleted = isDeletedMember(currentMember);
      const deactivated = currentMember.active === false || (currentMember.accountStatus && currentMember.accountStatus !== "ACTIVE");
      const expired = currentMember.sessionExpiresAtEpochMs && Date.now() > Number(currentMember.sessionExpiresAtEpochMs);
      const revoked = (sid === "" || sid.startsWith("revoked_")) && Boolean(currentMember.lastLoginEpochMs);
      if (deleted || deactivated) {
        performWebLogout("Your account access has been revoked or deactivated by an Administrator.");
      } else if (expired || revoked) {
        performWebLogout("Your session expired or was revoked. Please sign in again.");
      }
    }
  }, () => {});
  companyUnsubs.push(selfMemberUnsub);

  const subWatch = (sub, key, postRender) => {
    const q = query(collection(db, `companies/${company.id}/${sub}`), where("memberUids", "array-contains", currentUser.uid));
    const unsub = onSnapshot(q, (snap) => {
      state[key] = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
      postRender();
    }, () => {});
    companyUnsubs.push(unsub);
  };

  subWatch("products", "products", () => { renderOverview(); renderInventory(); renderReports(); });
  subWatch("categories", "categories", () => {});
  subWatch("locations", "locations", () => { renderInventory(); });
  subWatch("warehouseStock", "warehouseStock", () => { renderOverview(); renderInventory(); });
  subWatch("stockMovements", "stockMovements", () => { renderInventory(); renderReports(); });
  subWatch("customers", "customers", () => { renderOverview(); renderSalesAndCustomers(); });
  subWatch("suppliers", "suppliers", () => { renderPurchases(); });
  subWatch("purchaseOrders", "purchaseOrders", () => { renderOverview(); renderPurchases(); renderReports(); });
  subWatch("salesOrders", "salesOrders", () => { renderOverview(); renderSalesAndCustomers(); renderReports(); });
  subWatch("deliveries", "deliveries", () => { renderOverview(); });
  subWatch("devices", "devices", () => { renderDevicesAndSecurity(); });
  subWatch("supportGrants", "supportGrants", () => { renderDevicesAndSecurity(); });
  subWatch("customDomains", "customDomains", () => { renderDevicesAndSecurity(); });
  subWatch("announcements", "announcements", () => { renderOverview(); });
  subWatch("subscriptions", "subscriptions", () => { renderOverview(); renderBillingTab(); });
  subWatch("subscriptionInvoices", "subscriptionInvoices", () => { renderOverview(); renderBillingTab(); });
  subWatch("checkoutSessions", "checkoutSessions", () => { renderBillingTab(); });
  subWatch("paymentHistory", "paymentHistory", () => { renderBillingTab(); });
  subWatch("members", "members", () => { renderUsersAndRoleSecurity(); });
  subWatch("staffSecurityEvents", "staffSecurityEvents", () => { renderUsersAndRoleSecurity(); });
  subWatch("auditLogs", "auditLogs", () => { renderUsersAndRoleSecurity(); });
}

function renderCompanyHeader() {
  if (!activeCompany) return;
  const c = activeCompany;
  el("companyTitle").textContent = c.name;
  el("companyMeta").textContent = `${c.industryType} • ${c.currencyCode || "AED"} • ${c.taxRuleCode || "TAX"} ${c.taxRatePercent ?? 5}%`;
  el("countryBadge").textContent = `${c.countryCode || "AE"}${c.regionCode ? ` (${c.regionCode})` : ""} • ${c.timeZoneId || "Asia/Dubai"}`;
  el("statusBadge").textContent = c.status || "ACTIVE";
  el("statusBadge").className = `pill ${["ACTIVE", "TRIAL"].includes(c.status) ? "pill-success" : "pill-warning"}`;

  const role = currentMember ? currentMember.role : (c.ownerId === currentUser?.uid ? "COMPANY_OWNER" : "MEMBER");
  el("roleBadge").textContent = role;

  const restricted = isWriteRestricted();
  el("readonlyBanner").classList.toggle("hidden", !restricted);
  if (restricted) {
    if (isViewOnlyOwner()) {
      el("readonlyBannerMsg").textContent = "Signed in as Company Owner (View-Only). You can inspect dashboards, reports, users, and audit history without Admin mutations.";
    } else if (isViewOnlySupervisor()) {
      el("readonlyBannerMsg").textContent = "Signed in as Supervisor (View-Only). You cannot modify records, create users, or change other users' PINs.";
    } else {
      el("readonlyBannerMsg").textContent = `Workspace status is ${c.status}. Existing data is safely preserved in read-only mode.`;
    }
  }
  document.querySelectorAll(".write-gated").forEach((btn) => {
    btn.disabled = restricted;
  });
  document.querySelectorAll(".admin-only-gated").forEach((btn) => {
    btn.disabled = !isAdminUser();
  });

  // Hide Admin configuration sections from STAFF while keeping their personal PIN & security profile accessible
  const staffOnly = isStaffRole();
  const settingsForm = el("companySettingsForm");
  if (settingsForm) settingsForm.classList.toggle("hidden", staffOnly);
  const createBtn = el("createAnotherCompanyBtn");
  if (createBtn) createBtn.classList.toggle("hidden", !isAdminUser() && !isViewOnlyOwner());
  const devicesTabBtn = document.querySelector('#portalSidebar .nav-item[data-tab="devices"]');
  if (devicesTabBtn) devicesTabBtn.classList.toggle("hidden", staffOnly);
  const billingTabBtn = document.querySelector('#portalSidebar .nav-item[data-tab="billing"]');
  if (billingTabBtn) billingTabBtn.classList.toggle("hidden", staffOnly);
  renderUsersAndRoleSecurity();

  // Populate settings form
  el("setCompanyName").value = c.name || "";
  el("setIndustry").value = c.industryType || "GENERAL_TRADING";
  el("setCountry").value = c.countryCode || "AE";
  el("setRegion").value = c.regionCode || "";
  el("setTimeZone").value = c.timeZoneId || "Asia/Dubai";
  el("setCurrency").value = c.currencyCode || "AED";
  el("setTaxRule").value = c.taxRuleCode || "";
  el("setTaxRate").value = c.taxRatePercent ?? 5;
  el("setVatNumber").value = c.vatNumber || "";
  el("setDateFormat").value = c.dateFormat || "dd/MM/yyyy";
  el("setLanguage").value = c.languageCode || "en";
  el("setPhone").value = c.companyPhone || "";
  el("setAddress").value = c.companyAddress || "";
  el("setInvoiceHeader").value = c.invoiceHeaderNote || "";
  el("setInvoiceFooter").value = c.invoiceFooterNote || "";
}

function isSafeHttpsUrl(rawUrl) {
  try {
    const u = new URL(String(rawUrl || ""));
    return u.protocol === "https:";
  } catch (_) {
    return false;
  }
}

function formatCompanyCurrency(amount, currencyCode = "AED", langCode = activeLangCode) {
  const val = Number(amount || 0);
  const cur = String(currencyCode || activeCompany?.currencyCode || "AED").toUpperCase();
  try {
    return new Intl.NumberFormat(langCode || "en", {
      style: "currency",
      currency: cur,
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }).format(val);
  } catch (_) {
    return `${cur} ${val.toFixed(2)}`;
  }
}

function formatCompanyDate(epochMs, pattern = activeCompany?.dateFormat || "yyyy-MM-dd", timeZoneId = activeCompany?.timeZoneId || "UTC", langCode = activeLangCode) {
  const ts = Number(epochMs || 0);
  if (!ts) return "-";
  try {
    const parts = new Intl.DateTimeFormat("en-CA", {
      timeZone: timeZoneId || "UTC",
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
    }).formatToParts(new Date(ts));
    const map = Object.fromEntries(parts.map((p) => [p.type, p.value]));
    const yyyy = map.year || "2026";
    const mm = map.month || "01";
    const dd = map.day || "01";
    const p = String(pattern || "yyyy-MM-dd");
    if (p === "dd/MM/yyyy") return `${dd}/${mm}/${yyyy}`;
    if (p === "MM/dd/yyyy") return `${mm}/${dd}/${yyyy}`;
    if (p === "dd.MM.yyyy") return `${dd}.${mm}.${yyyy}`;
    if (p === "yyyy-MM-dd") return `${yyyy}-${mm}-${dd}`;
    return new Intl.DateTimeFormat(langCode || "en", {
      timeZone: timeZoneId || "UTC",
      year: "numeric",
      month: "short",
      day: "numeric",
    }).format(new Date(ts));
  } catch (_) {
    return new Date(ts).toISOString().slice(0, 10);
  }
}

function formatCompanyDateTime(epochMs, timeZoneId = activeCompany?.timeZoneId || "UTC", langCode = activeLangCode) {
  const ts = Number(epochMs || 0);
  if (!ts) return "-";
  try {
    return new Intl.DateTimeFormat(langCode || "en", {
      timeZone: timeZoneId || "UTC",
      year: "numeric",
      month: "short",
      day: "numeric",
      hour: "2-digit",
      minute: "2-digit",
    }).format(new Date(ts));
  } catch (_) {
    return new Date(ts).toLocaleString();
  }
}

function formatExpiryLabel(planCode, expiryEpochMs, lifetimeAccess) {
  const dict = { ...I18N.en, ...(I18N[activeLangCode] || {}) };
  if (lifetimeAccess || planCode === "LIFETIME") return dict.never_expires || "Never Expires (Lifetime)";
  if (!expiryEpochMs || Number(expiryEpochMs) <= 0) return "-";
  return formatCompanyDate(expiryEpochMs, activeCompany?.dateFormat, activeCompany?.timeZoneId, activeLangCode);
}

function renderOverview() {
  if (!activeCompany) return;
  const cur = activeCompany.currencyCode || "AED";
  const products = state.products;
  const valuation = products.reduce((s, p) => s + Number(p.stockQuantity || 0) * Number(p.costPrice || 0), 0);
  const lowCount = products.filter((p) => Number(p.stockQuantity || 0) <= Math.max(Number(p.reorderLevel || 0), Number(p.minStock || 0))).length;

  el("kpiProducts").textContent = String(products.length);
  el("kpiValuation").textContent = formatCompanyCurrency(valuation, cur);
  el("kpiLowStock").textContent = String(lowCount);
  el("kpiWarehouseBalances").textContent = String(state.warehouseStock.length);
  el("kpiSales").textContent = String(state.salesOrders.length);
  el("kpiPurchases").textContent = String(state.purchaseOrders.length);
  el("kpiCustomers").textContent = String(state.customers.length);
  el("kpiDeliveries").textContent = String(state.deliveries.filter((d) => !["DELIVERED", "CANCELLED"].includes(d.status)).length);

  const sub = state.subscriptions[0] || null;
  const cycle = (sub?.billingCycle || activeCompany.billingCycle || (activeCompany.subscriptionPlan === "FREE_TRIAL" ? "TRIAL_30D" : "MONTHLY")).toUpperCase();
  const isLifetime = Boolean(activeCompany.lifetimeAccess || sub?.lifetimeAccess || cycle === "LIFETIME");
  const expiryMs = Number(sub?.expiryEpochMs || activeCompany.subscriptionExpiresAtEpochMs || 0);
  el("planBadge").textContent = cycle;
  el("subscriptionSummary").innerHTML = `
    <div><strong>Billing Cycle:</strong> ${escapeHtml(cycle)} (${escapeHtml(sub?.currencyCode || cur)})</div>
    <div><strong>Expiry:</strong> ${escapeHtml(formatExpiryLabel(cycle, expiryMs, isLifetime))}</div>`;

  const featWrap = el("coreFeaturesList");
  featWrap.innerHTML = "";
  CORE_LAUNCH_FEATURES.forEach((f) => {
    const s = document.createElement("span");
    s.className = "chip";
    s.textContent = `✓ ${f}`;
    featWrap.appendChild(s);
  });

  const modsWrap = el("modulesList");
  modsWrap.innerHTML = "";
  (activeCompany.enabledModules || []).forEach((m) => {
    const chip = document.createElement("span");
    chip.className = "chip";
    chip.textContent = m;
    modsWrap.appendChild(chip);
  });

  const invBody = el("subscriptionInvoicesTbody");
  invBody.innerHTML = state.subscriptionInvoices.length === 0
    ? `<tr><td colspan="6" class="muted">No invoices recorded yet.</td></tr>`
    : state.subscriptionInvoices.map((inv) => {
      const invLife = Boolean(inv.lifetimeAccess || inv.billingCycle === "LIFETIME");
      const amt = inv.totalAmount ?? inv.totalAed ?? 0;
      return `<tr>
        <td><code>${escapeHtml(inv.invoiceNumber || inv.id)}</code></td>
        <td>${escapeHtml(inv.planTitle || inv.billingCycle)}</td>
        <td>${escapeHtml(formatCompanyCurrency(amt, inv.currencyCode || cur))}</td>
        <td>${escapeHtml(formatExpiryLabel(inv.billingCycle, inv.periodExpiryEpochMs, invLife))}</td>
        <td><span class="pill pill-indigo">${escapeHtml(inv.verificationStatus || "VERIFIED")}</span></td>
        <td><button type="button" class="btn btn-ghost btn-sm inv-pdf-btn" data-id="${escapeHtml(inv.id)}">PDF</button></td>
      </tr>`;
    }).join("");
  invBody.querySelectorAll(".inv-pdf-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const inv = state.subscriptionInvoices.find((x) => x.id === btn.getAttribute("data-id"));
      if (inv) downloadSubscriptionInvoicePdf(inv, activeCompany);
    });
  });

  const aList = el("announcementsList");
  aList.innerHTML = state.announcements.length === 0
    ? `<li class="muted">No workspace announcements yet. Live mobile &amp; web Firestore sync is active.</li>`
    : state.announcements.slice(0, 8).map((a) => `<li><strong>[${escapeHtml(a.priority)}] ${escapeHtml(a.title)}</strong><div>${escapeHtml(a.body)}</div></li>`).join("");
}

function renderInventory() {
  const q = (el("productSearch").value || "").trim().toLowerCase();
  const filtered = state.products.filter((p) =>
    !q || (p.name || "").toLowerCase().includes(q) || (p.sku || "").toLowerCase().includes(q) || (p.barcode || "").toLowerCase().includes(q)
  );
  const tbody = el("productsTbody");
  tbody.innerHTML = filtered.length === 0
    ? `<tr><td colspan="8" class="muted">No products match your filter.</td></tr>`
    : filtered.slice(0, 150).map((p) => {
      const low = Number(p.stockQuantity || 0) <= Number(p.reorderLevel || 0);
      return `<tr>
        <td><code>${escapeHtml(p.sku)}</code>${p.barcode ? `<br/><small class="muted">${escapeHtml(p.barcode)}</small>` : ""}</td>
        <td>${escapeHtml(p.name)}</td>
        <td>${escapeHtml(p.categoryName || "General")}</td>
        <td><strong class="${low ? "pill pill-warning" : ""}">${Number(p.stockQuantity || 0)}</strong> ${escapeHtml(p.unitOfMeasure || "PCS")}</td>
        <td>${Number(p.reorderLevel || 0)}</td>
        <td>${Number(p.costPrice || 0).toFixed(2)}</td>
        <td>${Number(p.sellingPrice || 0).toFixed(2)}</td>
        <td><button type="button" class="btn btn-ghost btn-sm edit-product-btn write-gated" data-id="${escapeHtml(p.id)}" ${isWriteRestricted() ? "disabled" : ""}>Edit</button></td>
      </tr>`;
    }).join("");

  tbody.querySelectorAll(".edit-product-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const prod = state.products.find((x) => x.id === btn.getAttribute("data-id"));
      if (prod) openProductModal(prod);
    });
  });

  el("warehouseStockTbody").innerHTML = state.warehouseStock.length === 0
    ? `<tr><td colspan="4" class="muted">No warehouse-level balances yet.</td></tr>`
    : state.warehouseStock.slice(0, 120).map((w) => `<tr>
      <td>${escapeHtml(w.locationName || w.locationCode)}</td>
      <td><code>${escapeHtml(w.productSku)}</code></td>
      <td>${escapeHtml(w.productName)}</td>
      <td><strong>${Number(w.quantity || 0)}</strong></td>
    </tr>`).join("");

  el("movementsTbody").innerHTML = state.stockMovements.length === 0
    ? `<tr><td colspan="4" class="muted">No stock movements recorded yet.</td></tr>`
    : state.stockMovements.slice(0, 60).map((m) => `<tr>
      <td><code>${escapeHtml(m.referenceNo || "-")}</code></td>
      <td>${escapeHtml(m.movementType)}</td>
      <td>${escapeHtml(m.productName || m.productSku)}</td>
      <td>+${Number(m.qtyIn || 0)} / -${Number(m.qtyOut || 0)}</td>
    </tr>`).join("");
}

function renderPurchases() {
  const cur = activeCompany?.currencyCode || "AED";
  const pBody = el("poTbody");
  pBody.innerHTML = state.purchaseOrders.length === 0
    ? `<tr><td colspan="5" class="muted">No purchase orders yet.</td></tr>`
    : state.purchaseOrders.slice(0, 60).map((p) => {
      const canReceive = !isWriteRestricted() && ["DRAFT", "PURCHASE_ORDER"].includes(p.status);
      return `<tr>
        <td><code>${escapeHtml(p.poNumber)}</code></td>
        <td>${escapeHtml(p.supplierName)}</td>
        <td><span class="pill pill-indigo">${escapeHtml(p.status)}</span></td>
        <td>${escapeHtml(cur)} ${Number(p.grandTotal || 0).toFixed(2)}</td>
        <td>${canReceive ? `<button type="button" class="btn btn-cyan btn-sm receive-po-btn" data-id="${escapeHtml(p.id)}">Receive Stock</button>` : "-"}</td>
      </tr>`;
    }).join("");

  pBody.querySelectorAll(".receive-po-btn").forEach((btn) => {
    btn.addEventListener("click", () => receivePurchaseOrder(btn.getAttribute("data-id")));
  });

  el("suppliersTbody").innerHTML = state.suppliers.length === 0
    ? `<tr><td colspan="4" class="muted">No suppliers yet.</td></tr>`
    : state.suppliers.slice(0, 80).map((s) => `<tr>
      <td><code>${escapeHtml(s.supplierCode)}</code></td>
      <td>${escapeHtml(s.companyName)}</td>
      <td>${Number(s.paymentTermsDays || 0)}d</td>
      <td>${escapeHtml(cur)} ${Number(s.currentBalance || 0).toFixed(2)}</td>
    </tr>`).join("");
}

function renderSalesAndCustomers() {
  const cur = activeCompany?.currencyCode || "AED";
  el("salesTbody").innerHTML = state.salesOrders.length === 0
    ? `<tr><td colspan="5" class="muted">No sales documents yet.</td></tr>`
    : state.salesOrders.slice(0, 60).map((s) => `<tr>
      <td><code>${escapeHtml(s.docNumber)}</code></td>
      <td>${escapeHtml(s.customerName)}</td>
      <td>${escapeHtml(s.docType)}</td>
      <td>${escapeHtml(cur)} ${Number(s.grandTotal || 0).toFixed(2)}</td>
      <td><span class="pill pill-indigo">${escapeHtml(s.paymentStatus || "PAID")}</span></td>
    </tr>`).join("");

  el("customersTbody").innerHTML = state.customers.length === 0
    ? `<tr><td colspan="4" class="muted">No customers yet.</td></tr>`
    : state.customers.slice(0, 80).map((c) => `<tr>
      <td><code>${escapeHtml(c.customerCode)}</code></td>
      <td>${escapeHtml(c.name)}</td>
      <td>${escapeHtml(c.mobile || "-")}</td>
      <td>${escapeHtml(cur)} ${Number(c.currentBalance || 0).toFixed(2)}</td>
    </tr>`).join("");
}

function renderReports() {
  if (!activeCompany) return;
  const cur = activeCompany.currencyCode || "AED";
  const totalSales = state.salesOrders.filter((s) => s.docType !== "CANCELLED").reduce((a, b) => a + Number(b.grandTotal || 0), 0);
  const totalTaxOut = state.salesOrders.filter((s) => s.docType !== "CANCELLED").reduce((a, b) => a + Number(b.vatAmount || 0), 0);
  const totalPurchases = state.purchaseOrders.filter((p) => p.status !== "CANCELLED").reduce((a, b) => a + Number(b.grandTotal || 0), 0);
  const stockCostVal = state.products.reduce((a, b) => a + Number(b.stockQuantity || 0) * Number(b.costPrice || 0), 0);
  const stockRetailVal = state.products.reduce((a, b) => a + Number(b.stockQuantity || 0) * Number(b.sellingPrice || 0), 0);

  el("reportsSummaryGrid").innerHTML = `
    <div class="kpi-card"><div class="kpi-label">Total Sales Billed</div><div class="kpi-val">${escapeHtml(cur)} ${totalSales.toFixed(2)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Tax Collected</div><div class="kpi-val">${escapeHtml(cur)} ${totalTaxOut.toFixed(2)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Total Purchases</div><div class="kpi-val">${escapeHtml(cur)} ${totalPurchases.toFixed(2)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Inventory Cost Value</div><div class="kpi-val highlight">${escapeHtml(cur)} ${stockCostVal.toFixed(2)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Potential Retail Value</div><div class="kpi-val">${escapeHtml(cur)} ${stockRetailVal.toFixed(2)}</div></div>`;

  const lows = state.products.filter((p) => Number(p.stockQuantity || 0) <= Number(p.reorderLevel || 0));
  el("lowStockReportTbody").innerHTML = lows.length === 0
    ? `<tr><td colspan="5" class="muted">All SKUs are above reorder levels.</td></tr>`
    : lows.map((p) => {
      const gap = Math.max(0, Number(p.reorderLevel || 0) - Number(p.stockQuantity || 0));
      return `<tr>
        <td><code>${escapeHtml(p.sku)}</code></td>
        <td>${escapeHtml(p.name)}</td>
        <td>${Number(p.stockQuantity || 0)}</td>
        <td>${Number(p.reorderLevel || 0)}</td>
        <td><span class="pill pill-warning">${gap}</span></td>
      </tr>`;
    }).join("");
}

function renderDevicesAndSecurity() {
  el("devicesTbody").innerHTML = state.devices.length === 0
    ? `<tr><td colspan="6" class="muted">No devices registered yet.</td></tr>`
    : state.devices.map((d) => `<tr>
      <td>${escapeHtml(d.deviceName)}</td>
      <td>${escapeHtml(d.assignedUserName)}</td>
      <td>${escapeHtml(d.osVersion)} / v${escapeHtml(d.appVersion)}</td>
      <td><span class="pill ${d.approvalStatus === "REVOKED" ? "pill-error" : "pill-success"}">${escapeHtml(d.approvalStatus)}</span></td>
      <td>${Number(d.pendingQueueCount || 0)} pending / ${Number(d.failedQueueCount || 0)} err</td>
      <td>${d.lastSyncEpochMs ? escapeHtml(formatCompanyDateTime(d.lastSyncEpochMs)) : "-"}</td>
    </tr>`).join("");

  const gList = el("grantsList");
  gList.innerHTML = state.supportGrants.length === 0
    ? `<li class="muted">No support access grants issued.</li>`
    : state.supportGrants.map((g) => `<li>
      <strong>${escapeHtml(g.status)}</strong> • Agent: <code>${escapeHtml(g.supportAgentUid)}</code><br/>
      Reason: ${escapeHtml(g.reason)} • Expires: ${escapeHtml(formatCompanyDateTime(g.expiresAtEpochMs))}
      ${g.status === "ACTIVE" && isAdminUser() ? `<div style="margin-top:6px;"><button type="button" class="btn btn-danger btn-sm revoke-grant-btn" data-id="${escapeHtml(g.id)}">Revoke</button></div>` : ""}
    </li>`).join("");

  gList.querySelectorAll(".revoke-grant-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const grantId = btn.getAttribute("data-id");
      await updateDoc(doc(db, `companies/${activeCompany.id}/supportGrants`, grantId), {
        status: "REVOKED",
        revokedAtEpochMs: Date.now(),
        updatedAt: serverTimestamp(),
      });
      await updateDoc(doc(db, "companies", activeCompany.id), {
        activeSupportGrantId: "",
        updatedAt: serverTimestamp(),
      });
      showToast("Support grant revoked immediately.");
    });
  });

  const dList = el("domainsList");
  dList.innerHTML = state.customDomains.length === 0
    ? `<li class="muted">No custom domains configured yet.</li>`
    : state.customDomains.map((d) => {
      const isVerified = d.verificationStatus === "VERIFIED";
      const isTlsActive = d.tlsStatus === "ACTIVE";
      const txtOk = d.txtVerified === true;
      const cnameOk = d.cnameVerified === true;
      const lastChk = d.lastCheckedEpochMs ? formatCompanyDateTime(d.lastCheckedEpochMs) : "Not checked yet";
      return `<li>
        <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;">
          <strong>${escapeHtml(d.hostname)}</strong>
          <div>
            <span class="pill ${isVerified ? "pill-success" : "pill-indigo"}">${escapeHtml(d.verificationStatus)}</span>
            <span class="pill ${isTlsActive ? "pill-success" : "pill-cyan"}">SSL: ${escapeHtml(d.tlsStatus || "PENDING_PROVISION")}</span>
          </div>
        </div>
        <div class="muted" style="font-size:12px;margin-top:4px;">
          TXT: <strong>${txtOk ? "Verified" : "Pending"}</strong> &nbsp;|&nbsp;
          CNAME: <strong>${cnameOk ? "Verified" : "Pending"}</strong> &nbsp;|&nbsp;
          Primary Route: <strong>${d.redirectToPrimary ? "Yes" : "No"}</strong> &nbsp;|&nbsp;
          Last Checked: ${escapeHtml(lastChk)}
        </div>
        <div style="margin-top:4px;"><code>TXT: ${escapeHtml(d.verificationToken)}</code></div>
        ${isAdminUser() ? `<div style="margin-top:8px;display:flex;gap:8px;flex-wrap:wrap;">
          <button type="button" class="btn btn-cyan btn-sm verify-domain-btn" data-id="${escapeHtml(d.id)}">Verify DNS (TXT &amp; CNAME)</button>
          <button type="button" class="btn btn-ghost btn-sm remove-domain-btn" data-id="${escapeHtml(d.id)}" data-host="${escapeHtml(d.hostname)}">Remove</button>
        </div>` : ""}
      </li>`;
    }).join("");

  dList.querySelectorAll(".verify-domain-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      try {
        const res = await callBillingFunction("verifyCustomDomainTxt", {
          companyId: activeCompany.id,
          domainId: btn.getAttribute("data-id"),
        });
        showToast(res.message || (res.verified ? `Domain ${res.hostname} verified & SSL activated!` : `DNS TXT/CNAME pending for ${res.hostname}.`), !res.verified);
      } catch (err) {
        showToast(err.message || "Domain verification check failed.", true);
      }
    });
  });

  dList.querySelectorAll(".remove-domain-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      if (!activeCompany || !isAdminUser()) return;
      try {
        const domainId = btn.getAttribute("data-id");
        const host = btn.getAttribute("data-host");
        await deleteDoc(doc(db, `companies/${activeCompany.id}/customDomains`, domainId));
        if (activeCompany.customDomainHost === host) {
          await updateDoc(doc(db, "companies", activeCompany.id), {
            customDomainHost: "",
            updatedAt: serverTimestamp(),
          });
        }
        await appendAudit("CUSTOM_DOMAIN_REMOVED", "CustomDomain", domainId, `Removed custom domain ${host}`);
        showToast(`Removed domain ${host}.`);
      } catch (err) {
        showToast(err.message || "Unable to remove domain.", true);
      }
    });
  });
}

// --- SETTINGS -> USERS & ROLE SECURITY ---
const WEB_PERMISSION_OPTIONS = [
  { val: "VIEW", label: "View" },
  { val: "CREATE", label: "Create" },
  { val: "EDIT", label: "Edit" },
  { val: "DELETE", label: "Delete" },
  { val: "APPROVE", label: "Approve" },
  { val: "EXPORT", label: "Export" },
  { val: "PRINT", label: "Print" },
  { val: "SETTINGS", label: "Settings" },
];

function defaultWebPermsForRole(role) {
  switch (role) {
    case "COMPANY_OWNER": return ["VIEW", "EXPORT"];
    case "COMPANY_ADMIN": return WEB_PERMISSION_OPTIONS.map((p) => p.val);
    case "MANAGER": return ["VIEW", "CREATE", "EDIT", "APPROVE", "EXPORT", "PRINT"];
    case "SUPERVISOR": return ["VIEW", "EXPORT", "PRINT"];
    default: return ["VIEW", "CREATE"];
  }
}

function renderUsersAndRoleSecurity() {
  const tbody = el("usersSecurityTbody");
  if (!tbody || !activeCompany) return;

  const admin = isAdminUser();
  const owner = isViewOnlyOwner();
  const supervisor = isViewOnlySupervisor();
  const staffOnly = isStaffRole();
  const canSeeAll = admin || owner || supervisor;

  ["addUserSecurityBtn", "createAdminBtn", "createOwnerBtn", "createSupervisorBtn", "createStaffBtn"].forEach((id) => {
    el(id)?.classList.toggle("hidden", !admin);
  });
  el("adminAuditHistoryCard")?.classList.toggle("hidden", !canViewAuditLogs());
  el("changeOwnPinBtn")?.classList.toggle("hidden", !currentMember);
  el("changeOwnPasswordBtn")?.classList.toggle("hidden", !currentMember);

  const nonDeleted = (state.members || []).filter((m) => !isDeletedMember(m));
  const seenIds = new Set();
  const legacyIssues = nonDeleted.filter((m) => {
    const eid = String(m.employeeId || "").trim().toUpperCase();
    if (!eid || seenIds.has(eid)) return true;
    seenIds.add(eid);
    return false;
  }).length;
  const migrateBtn = el("migrateEmployeeIdsBtn");
  if (migrateBtn) {
    migrateBtn.classList.toggle("hidden", !(admin && legacyIssues > 0));
    migrateBtn.textContent = `Upgrade Legacy IDs (${legacyIssues})`;
  }

  const roleBanner = el("usersSecurityRoleBanner");
  if (roleBanner) {
    if (owner) {
      roleBanner.textContent = "Company Owner (View-Only): View company team roles, PIN & Password status, login history, and audit trail. User/credential changes require Company Admin.";
      roleBanner.classList.remove("hidden");
    } else if (supervisor) {
      roleBanner.textContent = "Supervisor (View-Only): View assigned directory and login events. Creating users or changing another user's credentials is disabled.";
      roleBanner.classList.remove("hidden");
    } else if (staffOnly) {
      roleBanner.textContent = "Staff Security Scope: Showing your own Employee ID, PIN & Password status, and personal login history.";
      roleBanner.classList.remove("hidden");
    } else {
      roleBanner.classList.add("hidden");
    }
  }

  const nowMs = Date.now();
  const q = (el("usersSearchInput")?.value || "").trim().toLowerCase();
  const statusFilter = el("usersStatusFilter")?.value || "NON_DELETED";
  const basePool = statusFilter === "DELETED" ? (state.members || []) : nonDeleted;
  const scopedPool = canSeeAll ? basePool : basePool.filter((m) => (m.userId || m.id) === currentUser?.uid);
  const filtered = scopedPool.filter((m) => {
    const st = m.softDeleted ? "DELETED" : (m.active === false ? (m.accountStatus || "INACTIVE") : (m.accountStatus || "ACTIVE"));
    if (statusFilter === "ACTIVE" && !isMemberActiveNow(m)) return false;
    if (statusFilter === "INACTIVE" && st !== "INACTIVE") return false;
    if (statusFilter === "SUSPENDED" && st !== "SUSPENDED") return false;
    if (statusFilter === "DELETED" && !isDeletedMember(m)) return false;
    if (!q) return true;
    return [m.displayName, m.employeeId, m.username, m.role, m.department, m.email].some((v) =>
      String(v || "").toLowerCase().includes(q)
    );
  });

  const sortedMembers = [...filtered].sort((a, b) =>
    String(a.displayName || "").localeCompare(String(b.displayName || ""))
  );

  tbody.innerHTML = sortedMembers.length
    ? sortedMembers.map((m) => {
      const uid = m.userId || m.id;
      const pinStatus = computePinStatus(m, nowMs);
      const pwdStatus = computePasswordStatus(m, nowMs);
      const pinBadgeClass = pinStatus === "PIN SET" ? "pill-success" : (pinStatus === "LOCKED" ? "pill-warning" : "pill-indigo");
      const pwdBadgeClass = pwdStatus === "PASSWORD SET" ? "pill-success" : (pwdStatus === "LOCKED" ? "pill-warning" : "pill-indigo");
      const deleted = isDeletedMember(m);
      const active = isMemberActiveNow(m);
      const statusText = deleted ? "DELETED" : (active ? "ACTIVE" : (m.accountStatus || "INACTIVE"));
      const statusBadgeClass = active ? "pill-success" : "pill-warning";
      const roleLabel = String(m.role || "STAFF").replace("COMPANY_", "");
      const empIdText = m.employeeId ? escapeHtml(m.employeeId) : "<span class=\"muted\">UNASSIGNED</span>";
      const usernameText = m.username ? `@${escapeHtml(m.username)}` : "<span class=\"muted\">—</span>";

      const actionButtons = [
        `<button type="button" class="btn btn-ghost btn-sm sec-view-btn" data-uid="${escapeHtml(uid)}">View</button>`,
      ];
      if (admin && !deleted) {
        actionButtons.push(
          `<button type="button" class="btn btn-ghost btn-sm sec-edit-btn" data-uid="${escapeHtml(uid)}">Edit</button>`,
          `<button type="button" class="btn btn-cyan btn-sm sec-pin-btn" data-uid="${escapeHtml(uid)}">${pinStatus === "NO PIN" ? "Set PIN" : "Reset PIN"}</button>`,
          `<button type="button" class="btn btn-cyan btn-sm sec-pwd-btn" data-uid="${escapeHtml(uid)}">${pwdStatus === "NO PASSWORD" ? "Set Password" : "Reset Password"}</button>`
        );
        if (pinStatus === "LOCKED" || Number(m.failedPinAttempts || 0) > 0) {
          actionButtons.push(
            `<button type="button" class="btn btn-primary btn-sm sec-unlock-btn" data-uid="${escapeHtml(uid)}">Unlock</button>`
          );
        }
        const deactCheck = canDeactivateOrDeleteWebMember(m, false);
        if (!active || deactCheck.allowed) {
          actionButtons.push(
            `<button type="button" class="btn btn-ghost btn-sm sec-status-btn" data-uid="${escapeHtml(uid)}" data-next="${active ? "INACTIVE" : "ACTIVE"}">${active ? "Deactivate" : "Activate"}</button>`
          );
        }
        const delCheck = canDeactivateOrDeleteWebMember(m, true);
        if (delCheck.allowed) {
          actionButtons.push(
            `<button type="button" class="btn btn-danger btn-sm sec-delete-btn" data-uid="${escapeHtml(uid)}">Delete</button>`
          );
        }
      } else if (uid === currentUser?.uid && !deleted) {
        actionButtons.push(
          `<button type="button" class="btn btn-ghost btn-sm sec-self-pin-btn">Change PIN</button>`,
          `<button type="button" class="btn btn-ghost btn-sm sec-self-pwd-btn">Change Password</button>`
        );
      }

      return `<tr>
        <td><strong>${escapeHtml(m.displayName || uid)}</strong>${m.department ? `<div class="muted" style="font-size:11px;">${escapeHtml(m.department)}</div>` : ""}</td>
        <td><code>${empIdText}</code></td>
        <td>${usernameText}</td>
        <td><span class="pill pill-indigo">${escapeHtml(roleLabel)}</span></td>
        <td><span class="pill ${pinBadgeClass}">${escapeHtml(pinStatus)}</span></td>
        <td><span class="pill ${pwdBadgeClass}">${escapeHtml(pwdStatus)}</span></td>
        <td><span class="pill ${statusBadgeClass}">${escapeHtml(statusText)}</span></td>
        <td><div style="display:flex;gap:6px;flex-wrap:wrap;">${actionButtons.join("")}</div></td>
      </tr>`;
    }).join("")
    : `<tr><td colspan="8" class="muted">No matching user accounts found for this company.</td></tr>`;

  tbody.querySelectorAll(".sec-view-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const m = (state.members || []).find((x) => (x.userId || x.id) === btn.getAttribute("data-uid"));
      if (m) openUserDetailModal(m);
    });
  });
  tbody.querySelectorAll(".sec-pin-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const m = (state.members || []).find((x) => (x.userId || x.id) === btn.getAttribute("data-uid"));
      if (m) openPinSetResetModal(m);
    });
  });
  tbody.querySelectorAll(".sec-pwd-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const m = (state.members || []).find((x) => (x.userId || x.id) === btn.getAttribute("data-uid"));
      if (m) openPasswordSetResetModal(m);
    });
  });
  tbody.querySelectorAll(".sec-edit-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const m = (state.members || []).find((x) => (x.userId || x.id) === btn.getAttribute("data-uid"));
      if (m) openUserSecurityModal(m);
    });
  });
  tbody.querySelectorAll(".sec-delete-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const m = (state.members || []).find((x) => (x.userId || x.id) === btn.getAttribute("data-uid"));
      if (m) openDeleteUserConfirmModal(m);
    });
  });
  tbody.querySelectorAll(".sec-unlock-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const uid = btn.getAttribute("data-uid");
      try {
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action: "UNLOCK_ACCOUNT",
          payload: { memberUid: uid },
        });
        showToast("Account lockout cleared.");
      } catch (err) {
        showToast(err.message || "Unable to unlock account.", true);
      }
    });
  });
  tbody.querySelectorAll(".sec-status-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const uid = btn.getAttribute("data-uid");
      const nextStatus = btn.getAttribute("data-next");
      try {
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action: "SET_ACCOUNT_STATUS",
          payload: { memberUid: uid, accountStatus: nextStatus },
        });
        showToast(`User account ${nextStatus === "ACTIVE" ? "activated" : "deactivated"}.`);
      } catch (err) {
        showToast(err.message || "Unable to update account status.", true);
      }
    });
  });
  tbody.querySelectorAll(".sec-self-pin-btn").forEach((btn) => {
    btn.addEventListener("click", () => openChangeOwnPinModal());
  });
  tbody.querySelectorAll(".sec-self-pwd-btn").forEach((btn) => {
    btn.addEventListener("click", () => openChangeOwnPasswordModal());
  });

  // Render Login & Security Events (scoped to own events for STAFF)
  const evList = el("securityEventsList");
  if (evList) {
    const rawEvents = (state.staffSecurityEvents || []).filter((ev) =>
      canSeeAll ? true : (ev.memberUid === currentUser?.uid || ev.actorUid === currentUser?.uid)
    );
    rawEvents.sort((a, b) => (b.createdAt?.toMillis?.() || 0) - (a.createdAt?.toMillis?.() || 0));
    evList.innerHTML = rawEvents.slice(0, 20).map((ev) => {
      const dt = ev.createdAt?.toMillis ? formatCompanyDateTime(ev.createdAt.toMillis()) : "-";
      return `<li>
        <div><strong>${escapeHtml(ev.eventType || "EVENT")}</strong> • ${escapeHtml(ev.displayName || ev.memberUid || "")} ${ev.employeeId ? `(<code>${escapeHtml(ev.employeeId)}</code>)` : ""}</div>
        <div class="muted">${escapeHtml(ev.detail || "")} • ${escapeHtml(dt)}</div>
      </li>`;
    }).join("") || "<li class=\"muted\">No login or security events recorded yet.</li>";
  }

  // Render Admin / Owner Audit Logs
  const auditList = el("auditLogsList");
  if (auditList && canViewAuditLogs()) {
    const rawAudits = [...(state.auditLogs || [])];
    rawAudits.sort((a, b) => (b.createdAt?.toMillis?.() || 0) - (a.createdAt?.toMillis?.() || 0));
    auditList.innerHTML = rawAudits.slice(0, 20).map((a) => {
      const dt = a.createdAt?.toMillis ? formatCompanyDateTime(a.createdAt.toMillis()) : "-";
      return `<li>
        <div><strong>${escapeHtml(a.action || "AUDIT")}</strong> • ${escapeHtml(a.actorName || a.actorUid || "")}</div>
        <div class="muted">${escapeHtml(a.summary || "")} • ${escapeHtml(dt)}</div>
      </li>`;
    }).join("") || "<li class=\"muted\">No audit events recorded yet.</li>";
  }
}

function openUserDetailModal(member) {
  const uid = member.userId || member.id;
  const nowMs = Date.now();
  const perms = Array.isArray(member.permissions) && member.permissions.length ? member.permissions : defaultWebPermsForRole(member.role);
  openModal(`User Profile — ${member.displayName || uid}`, `
    <div class="stack-form">
      <div><strong>Full Name:</strong> ${escapeHtml(member.displayName || uid)}</div>
      <div><strong>Employee ID:</strong> <code>${escapeHtml(member.employeeId || "UNASSIGNED")}</code></div>
      <div><strong>Username:</strong> ${escapeHtml(member.username || "—")}</div>
      <div><strong>Role:</strong> ${escapeHtml(member.role || "STAFF")}</div>
      <div><strong>Department:</strong> ${escapeHtml(member.department || "—")}</div>
      <div><strong>Work Email:</strong> ${escapeHtml(member.email || "—")}</div>
      <div><strong>PIN Status:</strong> <span class="pill pill-indigo">${escapeHtml(computePinStatus(member, nowMs))}</span> &nbsp; <strong>Password Status:</strong> <span class="pill pill-indigo">${escapeHtml(computePasswordStatus(member, nowMs))}</span></div>
      <div><strong>Account Status:</strong> ${escapeHtml(isDeletedMember(member) ? "DELETED" : (member.accountStatus || (member.active !== false ? "ACTIVE" : "INACTIVE")))}</div>
      <div><strong>Permissions:</strong> ${escapeHtml(perms.join(", "))}</div>
      <div><strong>Last Sign-In:</strong> ${escapeHtml(member.lastLoginEpochMs ? formatCompanyDateTime(member.lastLoginEpochMs) : "Never")}</div>
      <div class="muted" style="font-size:12px;">Passwords and PINs are salted PBKDF2-HMAC-SHA256 hashes and are never readable or recoverable.</div>
    </div>
  `);
}

function openUserSecurityModal(existing = null, defaultRole = "STAFF") {
  if (!isAdminUser()) return showToast("Only Company Admin can create or edit users.", true);
  const isNew = !existing;
  const existingUid = existing ? (existing.userId || existing.id) : "";
  const initialRole = existing?.role || defaultRole;
  const initialEmpId = existing?.employeeId || generateGlobalEmployeeIdCandidate();
  const initialStatus = isDeletedMember(existing) ? "INACTIVE" : (existing?.accountStatus || (existing?.active === false ? "INACTIVE" : "ACTIVE"));
  const initialPerms = Array.isArray(existing?.permissions) && existing.permissions.length
    ? existing.permissions
    : defaultWebPermsForRole(initialRole);

  const roles = [
    { val: "COMPANY_OWNER", label: "Owner (View-Only)" },
    { val: "COMPANY_ADMIN", label: "Admin (Full Management)" },
    { val: "SUPERVISOR", label: "Supervisor (View-Only)" },
    { val: "STAFF", label: "Staff (Operational)" },
    { val: "MANAGER", label: "Manager" },
  ];
  const roleOpts = roles.map((r) =>
    `<option value="${r.val}" ${initialRole === r.val ? "selected" : ""}>${r.label}</option>`
  ).join("");
  const statusOpts = ["ACTIVE", "INACTIVE", "SUSPENDED"].map((st) =>
    `<option value="${st}" ${initialStatus === st ? "selected" : ""}>${st}</option>`
  ).join("");
  const permBoxes = WEB_PERMISSION_OPTIONS.map((p) => `
    <label style="flex-direction:row;align-items:center;gap:6px;display:inline-flex;margin-right:10px;">
      <input type="checkbox" class="usm-perm-cb" value="${p.val}" ${initialPerms.includes(p.val) ? "checked" : ""} style="width:auto;" />
      <span>${p.label}</span>
    </label>
  `).join("");

  openModal(isNew ? `Create ${initialRole.replace("COMPANY_", "")} User` : `Edit User — ${existing.displayName || existingUid}`, `
    <form id="userSecModalForm" class="stack-form">
      <label><span>Full Name *</span><input id="usmName" type="text" required minlength="2" maxlength="80" value="${escapeHtml(existing?.displayName || "")}" /></label>
      <label>
        <span>Unique Employee ID *</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="usmEmpId" type="text" required maxlength="32" value="${escapeHtml(initialEmpId)}" style="flex:1;" />
          <button id="usmRegenIdBtn" type="button" class="btn btn-ghost btn-sm">Generate ID</button>
        </div>
      </label>
      <label><span>Username (optional, 3–40 chars)</span><input id="usmUsername" type="text" maxlength="40" placeholder="e.g. ahmed.ops" value="${escapeHtml(existing?.username || "")}" /></label>
      <label><span>Role *</span><select id="usmRole" class="select">${roleOpts}</select></label>
      <label><span>Department (optional)</span><input id="usmDepartment" type="text" maxlength="60" value="${escapeHtml(existing?.department || "")}" /></label>
      <label><span>Account Status *</span><select id="usmStatus" class="select">${statusOpts}</select></label>
      <label><span>Work Email (optional)</span><input id="usmEmail" type="email" maxlength="120" value="${escapeHtml(existing?.email || "")}" /></label>
      <div>
        <div style="font-weight:600;margin-bottom:4px;">Permissions</div>
        <div style="display:flex;flex-wrap:wrap;gap:4px;">${permBoxes}</div>
      </div>
      <label>
        <span>${isNew ? "Individual PIN (4–8 digits)" : "Reset PIN (leave blank to keep existing)"}</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="usmPin" type="password" inputmode="numeric" maxlength="8" placeholder="4–8 digits" style="flex:1;" />
          <button id="usmToggleCredBtn" type="button" class="btn btn-ghost btn-sm">Show</button>
        </div>
      </label>
      <label><span>Confirm Individual PIN</span><input id="usmPinConfirm" type="password" inputmode="numeric" maxlength="8" placeholder="Re-enter PIN" /></label>
      <label><span>${isNew ? "Individual Password (6–64 chars)" : "Reset Password (leave blank to keep existing)"}</span><input id="usmPassword" type="password" maxlength="64" placeholder="Min 6 characters" /></label>
      <label><span>Confirm Individual Password</span><input id="usmPasswordConfirm" type="password" maxlength="64" placeholder="Re-enter Password" /></label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="usmForceChange" type="checkbox" style="width:auto;" />
        <span>Require PIN change on next login</span>
      </label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="usmForcePwdChange" type="checkbox" style="width:auto;" />
        <span>Require Password change on next login</span>
      </label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="usmConfirmSave" type="checkbox" required style="width:auto;" />
        <span>Confirm saving user account &amp; hashed credentials</span>
      </label>
      <button type="submit" class="btn btn-primary">${isNew ? "Create User" : "Save User Changes"}</button>
    </form>
  `, () => {
    el("usmRegenIdBtn")?.addEventListener("click", () => {
      el("usmEmpId").value = generateGlobalEmployeeIdCandidate();
    });
    el("usmRole")?.addEventListener("change", (ev) => {
      const defaults = defaultWebPermsForRole(ev.target.value);
      document.querySelectorAll(".usm-perm-cb").forEach((cb) => {
        cb.checked = defaults.includes(cb.value);
      });
    });
    el("usmToggleCredBtn")?.addEventListener("click", () => {
      const show = el("usmPin").type === "password";
      ["usmPin", "usmPinConfirm", "usmPassword", "usmPasswordConfirm"].forEach((id) => {
        if (el(id)) el(id).type = show ? "text" : "password";
      });
      el("usmToggleCredBtn").textContent = show ? "Hide" : "Show";
    });
    el("userSecModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        if (!el("usmConfirmSave")?.checked) throw new Error("Please confirm saving before submitting.");
        const pin = el("usmPin").value.trim();
        const confirmPin = el("usmPinConfirm").value.trim();
        const password = el("usmPassword").value;
        const confirmPassword = el("usmPasswordConfirm").value;
        const username = el("usmUsername").value.trim().toLowerCase() || null;
        if (username && !/^[a-z0-9._-]{3,40}$/.test(username)) {
          throw new Error("Username must be 3–40 chars (letters, digits, dot, underscore, dash).");
        }
        if (isNew && !pin && !password) {
          throw new Error("Provide an Individual PIN (4–8 digits) or Password (6+ chars) for a new user.");
        }
        if (pin || confirmPin) {
          if (!/^\d{4,8}$/.test(pin)) throw new Error("PIN must be 4–8 numeric digits.");
          if (pin !== confirmPin) throw new Error("PIN and Confirm PIN do not match.");
        }
        if (password || confirmPassword) {
          if (password.length < 6 || password.length > 64) throw new Error("Password must be 6–64 characters.");
          if (password !== confirmPassword) throw new Error("Password and Confirm Password do not match.");
        }
        const permissions = Array.from(document.querySelectorAll(".usm-perm-cb:checked")).map((cb) => cb.value);
        if (isNew) {
          const res = await callBillingFunction("manageMemberSecurity", {
            companyId: activeCompany.id,
            action: "CREATE_USER",
            payload: {
              displayName: el("usmName").value.trim(),
              employeeId: el("usmEmpId").value.trim().toUpperCase(),
              username,
              department: el("usmDepartment").value.trim() || null,
              role: el("usmRole").value,
              accountStatus: el("usmStatus").value,
              permissions,
              email: el("usmEmail").value.trim() || null,
              pin: pin || null,
              confirmPin: confirmPin || null,
              password: password || null,
              confirmPassword: confirmPassword || null,
              forcePinChange: Boolean(el("usmForceChange")?.checked),
              forcePasswordChange: Boolean(el("usmForcePwdChange")?.checked),
            },
          });
          closeModal();
          showToast(`User created with ID ${res.employeeId}.`);
        } else {
          await callBillingFunction("manageMemberSecurity", {
            companyId: activeCompany.id,
            action: "UPDATE_USER",
            payload: {
              memberUid: existingUid,
              displayName: el("usmName").value.trim(),
              employeeId: el("usmEmpId").value.trim().toUpperCase(),
              username,
              department: el("usmDepartment").value.trim() || null,
              email: el("usmEmail").value.trim() || null,
              role: el("usmRole").value,
              accountStatus: el("usmStatus").value,
              permissions,
            },
          });
          if (pin) {
            await callBillingFunction("manageMemberSecurity", {
              companyId: activeCompany.id,
              action: existing?.pinHash ? "RESET_PIN" : "SET_PIN",
              payload: { memberUid: existingUid, pin, confirmPin, forcePinChange: Boolean(el("usmForceChange")?.checked) },
            });
          }
          if (password) {
            await callBillingFunction("manageMemberSecurity", {
              companyId: activeCompany.id,
              action: existing?.passwordHash ? "RESET_PASSWORD" : "SET_PASSWORD",
              payload: { memberUid: existingUid, password, confirmPassword, forcePasswordChange: Boolean(el("usmForcePwdChange")?.checked) },
            });
          }
          closeModal();
          showToast("User account, role, and credentials updated.");
        }
      } catch (err) {
        showToast(err.message || "Unable to save user.", true);
      }
    });
  });
}

function openPinSetResetModal(member) {
  if (!isAdminUser()) return showToast("Only Company Admin can create or reset employee PINs.", true);
  const uid = member.userId || member.id;
  const status = computePinStatus(member);
  const action = status === "NO PIN" ? "SET_PIN" : "RESET_PIN";
  const label = status === "NO PIN" ? "Create PIN" : "Reset PIN";

  openModal(`${label} — ${member.displayName || uid}`, `
    <form id="pinResetModalForm" class="stack-form">
      <div class="muted">Employee ID: <code>${escapeHtml(member.employeeId || uid)}</code> • Current Status: <strong>${escapeHtml(status)}</strong></div>
      <label>
        <span>New Individual PIN (4–8 digits)</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="prmPin" type="password" inputmode="numeric" maxlength="8" required style="flex:1;" />
          <button id="prmToggleBtn" type="button" class="btn btn-ghost btn-sm">Show</button>
        </div>
      </label>
      <label><span>Confirm PIN</span><input id="prmConfirm" type="password" inputmode="numeric" maxlength="8" required /></label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="prmForce" type="checkbox" style="width:auto;" />
        <span>Require user to change PIN after next sign-in</span>
      </label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="prmConfirmSave" type="checkbox" required style="width:auto;" />
        <span>Confirm updating employee PIN hash</span>
      </label>
      <button type="submit" class="btn btn-primary">${label}</button>
    </form>
  `, () => {
    el("prmToggleBtn").addEventListener("click", () => {
      const inp = el("prmPin");
      const conf = el("prmConfirm");
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      conf.type = show ? "text" : "password";
      el("prmToggleBtn").textContent = show ? "Hide" : "Show";
    });
    el("pinResetModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const pin = el("prmPin").value.trim();
        const confirmPin = el("prmConfirm").value.trim();
        if (!/^\d{4,8}$/.test(pin)) throw new Error("PIN must be 4–8 numeric digits.");
        if (pin !== confirmPin) throw new Error("PIN and Confirm PIN do not match.");
        if (!el("prmConfirmSave")?.checked) throw new Error("Please confirm before saving.");
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action,
          payload: {
            memberUid: uid,
            pin,
            confirmPin,
            forcePinChange: Boolean(el("prmForce")?.checked),
          },
        });
        closeModal();
        showToast(`${label} saved & hashed on server.`);
      } catch (err) {
        showToast(err.message || `Failed to ${label.toLowerCase()}.`, true);
      }
    });
  });
}

function openPasswordSetResetModal(member) {
  if (!isAdminUser()) return showToast("Only Company Admin can set or reset employee passwords.", true);
  const uid = member.userId || member.id;
  const status = computePasswordStatus(member);
  const action = status === "NO PASSWORD" ? "SET_PASSWORD" : "RESET_PASSWORD";
  const label = status === "NO PASSWORD" ? "Set Password" : "Reset Password";

  openModal(`${label} — ${member.displayName || uid}`, `
    <form id="pwdResetModalForm" class="stack-form">
      <div class="muted">Employee ID: <code>${escapeHtml(member.employeeId || uid)}</code> • Current Status: <strong>${escapeHtml(status)}</strong></div>
      <label>
        <span>New Password (6–64 chars)</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="pwrmPwd" type="password" minlength="6" maxlength="64" required style="flex:1;" />
          <button id="pwrmToggleBtn" type="button" class="btn btn-ghost btn-sm">Show</button>
        </div>
      </label>
      <label><span>Confirm Password</span><input id="pwrmConfirm" type="password" minlength="6" maxlength="64" required /></label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="pwrmForce" type="checkbox" style="width:auto;" />
        <span>Require user to change password on next sign-in</span>
      </label>
      <label style="flex-direction:row;align-items:center;gap:8px;">
        <input id="pwrmConfirmSave" type="checkbox" required style="width:auto;" />
        <span>Confirm updating employee password hash</span>
      </label>
      <button type="submit" class="btn btn-primary">${label}</button>
    </form>
  `, () => {
    el("pwrmToggleBtn").addEventListener("click", () => {
      const inp = el("pwrmPwd");
      const conf = el("pwrmConfirm");
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      conf.type = show ? "text" : "password";
      el("pwrmToggleBtn").textContent = show ? "Hide" : "Show";
    });
    el("pwdResetModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const password = el("pwrmPwd").value;
        const confirmPassword = el("pwrmConfirm").value;
        if (password.length < 6 || password.length > 64) throw new Error("Password must be 6–64 characters.");
        if (password !== confirmPassword) throw new Error("Password and Confirm Password do not match.");
        if (!el("pwrmConfirmSave")?.checked) throw new Error("Please confirm before saving.");
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action,
          payload: {
            memberUid: uid,
            password,
            confirmPassword,
            forcePasswordChange: Boolean(el("pwrmForce")?.checked),
          },
        });
        closeModal();
        showToast(`${label} saved & hashed on server.`);
      } catch (err) {
        showToast(err.message || `Failed to ${label.toLowerCase()}.`, true);
      }
    });
  });
}

function openChangeOwnPinModal() {
  if (!activeCompany || !currentMember) return;
  const hasExisting = Boolean(currentMember.pinHash);
  openModal("Change My Individual PIN", `
    <form id="selfPinModalForm" class="stack-form">
      ${hasExisting ? `<label><span>Current PIN</span><input id="spmCurrent" type="password" inputmode="numeric" maxlength="8" required /></label>` : ""}
      <label>
        <span>New PIN (4–8 digits)</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="spmNew" type="password" inputmode="numeric" maxlength="8" required style="flex:1;" />
          <button id="spmToggleBtn" type="button" class="btn btn-ghost btn-sm">Show</button>
        </div>
      </label>
      <label><span>Confirm New PIN</span><input id="spmConfirm" type="password" inputmode="numeric" maxlength="8" required /></label>
      <button type="submit" class="btn btn-primary">Update My PIN</button>
    </form>
  `, () => {
    el("spmToggleBtn").addEventListener("click", () => {
      const show = el("spmNew").type === "password";
      el("spmNew").type = show ? "text" : "password";
      el("spmConfirm").type = show ? "text" : "password";
      if (el("spmCurrent")) el("spmCurrent").type = show ? "text" : "password";
      el("spmToggleBtn").textContent = show ? "Hide" : "Show";
    });
    el("selfPinModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const currentPin = el("spmCurrent") ? el("spmCurrent").value.trim() : "";
        const newPin = el("spmNew").value.trim();
        const confirmPin = el("spmConfirm").value.trim();
        if (!/^\d{4,8}$/.test(newPin)) throw new Error("PIN must be 4–8 numeric digits.");
        if (newPin !== confirmPin) throw new Error("New PIN and Confirm PIN do not match.");
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action: "CHANGE_OWN_PIN",
          payload: { currentPin, newPin, confirmPin },
        });
        closeModal();
        showToast("Your personal PIN has been updated.");
      } catch (err) {
        showToast(err.message || "Unable to change PIN.", true);
      }
    });
  });
}

function openChangeOwnPasswordModal() {
  if (!activeCompany || !currentMember) return;
  const hasExisting = Boolean(currentMember.passwordHash);
  openModal("Change My Password", `
    <form id="selfPwdModalForm" class="stack-form">
      ${hasExisting ? `<label><span>Current Password</span><input id="spwmCurrent" type="password" maxlength="64" required /></label>` : ""}
      <label>
        <span>New Password (6–64 chars)</span>
        <div style="display:flex;gap:8px;align-items:center;">
          <input id="spwmNew" type="password" minlength="6" maxlength="64" required style="flex:1;" />
          <button id="spwmToggleBtn" type="button" class="btn btn-ghost btn-sm">Show</button>
        </div>
      </label>
      <label><span>Confirm New Password</span><input id="spwmConfirm" type="password" minlength="6" maxlength="64" required /></label>
      <button type="submit" class="btn btn-primary">Update My Password</button>
    </form>
  `, () => {
    el("spwmToggleBtn").addEventListener("click", () => {
      const show = el("spwmNew").type === "password";
      el("spwmNew").type = show ? "text" : "password";
      el("spwmConfirm").type = show ? "text" : "password";
      if (el("spwmCurrent")) el("spwmCurrent").type = show ? "text" : "password";
      el("spwmToggleBtn").textContent = show ? "Hide" : "Show";
    });
    el("selfPwdModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const currentPassword = el("spwmCurrent") ? el("spwmCurrent").value : "";
        const newPassword = el("spwmNew").value;
        const confirmPassword = el("spwmConfirm").value;
        if (newPassword.length < 6 || newPassword.length > 64) throw new Error("Password must be 6–64 characters.");
        if (newPassword !== confirmPassword) throw new Error("New Password and Confirm Password do not match.");
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action: "CHANGE_OWN_PASSWORD",
          payload: { currentPassword, newPassword, confirmPassword },
        });
        closeModal();
        showToast("Your personal password has been updated.");
      } catch (err) {
        showToast(err.message || "Unable to change password.", true);
      }
    });
  });
}

function openDeleteUserConfirmModal(member) {
  if (!isAdminUser()) return showToast("Only Company Admin can delete users.", true);
  const uid = member.userId || member.id;
  const roleLabel = String(member.role || "STAFF").replace("COMPANY_", "");
  openModal("Delete User Account?", `
    <div class="stack-form">
      <div><strong>Employee:</strong> ${escapeHtml(member.displayName || uid)} (${escapeHtml(member.employeeId || uid)})</div>
      <div><strong>Role:</strong> ${escapeHtml(roleLabel)}</div>
      <div class="banner banner-error" style="margin:0;">
        Account access will be permanently revoked and all active sessions terminated. Historical stock movements, sales, customer records, and audit logs will remain safely preserved.
      </div>
      <div class="form-actions" style="justify-content:flex-end;margin-top:8px;">
        <button id="cancelDeleteUserBtn" type="button" class="btn btn-ghost">Cancel</button>
        <button id="confirmDeleteUserBtn" type="button" class="btn btn-danger">Revoke &amp; Delete User</button>
      </div>
    </div>
  `, () => {
    el("cancelDeleteUserBtn")?.addEventListener("click", closeModal);
    el("confirmDeleteUserBtn")?.addEventListener("click", async () => {
      try {
        await callBillingFunction("manageMemberSecurity", {
          companyId: activeCompany.id,
          action: "DELETE_USER",
          payload: { memberUid: uid },
        });
        closeModal();
        showToast(`User ${member.displayName || uid} removed. Historical records preserved.`);
      } catch (err) {
        showToast(err.message || "Unable to delete user.", true);
      }
    });
  });
}

// --- INTERNATIONAL BILLING, TAX & GATEWAY WORKFLOWS ---
const PLAN_META = [
  { code: "MONTHLY", title: "Monthly Plan", durationLabel: "1 Month Access", recurring: true, oneTime: false, badge: "Flexible" },
  { code: "YEARLY", title: "Yearly Plan", durationLabel: "12 Months Access", recurring: true, oneTime: false, badge: "Popular" },
  { code: "FIVE_YEAR", title: "5-Year Plan", durationLabel: "5 Years (One-Time)", recurring: false, oneTime: true, badge: "No Auto-Renew" },
  { code: "SEVEN_YEAR", title: "7-Year Plan", durationLabel: "7 Years (One-Time)", recurring: false, oneTime: true, badge: "Long-Term" },
  { code: "LIFETIME", title: "Lifetime Access", durationLabel: "Never Expires", recurring: false, oneTime: true, badge: "Lifetime" },
];

function getBillingApiBase() {
  const configured = platformConfig.paymentGateways?.billingApiBaseUrl;
  return configured ? configured.replace(/\/+$/, "") : `https://us-central1-${PROJECT_ID}.cloudfunctions.net`;
}

async function callBillingFunction(fnName, payload) {
  if (!currentUser) throw new Error("Sign in required.");
  const token = await currentUser.getIdToken();
  const res = await fetch(`${getBillingApiBase()}/${fnName}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify(payload),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || `Billing endpoint ${fnName} returned HTTP ${res.status}`);
  }
  return data;
}

function getEffectiveCountryTaxRule(company) {
  const cc = (company?.countryCode || "AE").toUpperCase();
  const preset = platformConfig.taxRules?.countries?.[cc];
  if (preset) return preset;
  const rate = Number(company?.taxRatePercent ?? 0);
  const code = company?.taxRuleCode || `${cc}_TAX`;
  return {
    taxRuleCode: code,
    taxLabel: `${code} (${rate}%)`,
    ratePercent: rate,
    taxInclusive: true,
    components: [{ name: code, ratePercent: rate }],
  };
}

function computeClientTaxPreview(amount, taxRule) {
  const rate = Math.max(0, Number(taxRule?.ratePercent || 0));
  const inclusive = taxRule?.taxInclusive !== false;
  let subtotal = amount;
  let taxAmount = 0;
  let total = amount;
  if (rate > 0) {
    if (inclusive) {
      subtotal = Math.round((amount / (1 + rate / 100)) * 100) / 100;
      taxAmount = Math.round((amount - subtotal) * 100) / 100;
      total = Math.round(amount * 100) / 100;
    } else {
      subtotal = Math.round(amount * 100) / 100;
      taxAmount = Math.round(subtotal * (rate / 100) * 100) / 100;
      total = Math.round((subtotal + taxAmount) * 100) / 100;
    }
  }
  return { subtotal, taxAmount, total };
}

function renderBillingTab() {
  if (!activeCompany || !el("tab-billing")) return;
  const cc = (activeCompany.countryCode || "AE").toUpperCase();
  const catalog = platformConfig.billingCatalog?.countries?.[cc] || null;
  const taxRule = getEffectiveCountryTaxRule(activeCompany);
  const sub = state.subscriptions[0] || null;
  const cycle = (sub?.billingCycle || activeCompany.billingCycle || (activeCompany.subscriptionPlan === "FREE_TRIAL" ? "TRIAL_30D" : "MONTHLY")).toUpperCase();
  const isLifetime = Boolean(activeCompany.lifetimeAccess || sub?.lifetimeAccess || cycle === "LIFETIME");
  const expiryMs = Number(sub?.expiryEpochMs || activeCompany.subscriptionExpiresAtEpochMs || 0);
  const cur = catalog?.currencyCode || activeCompany.currencyCode || "AED";

  el("billingCountrySubtitle").textContent = `${cc} • ${cur} • ${taxRule.taxLabel || taxRule.taxRuleCode} • Time Zone: ${activeCompany.timeZoneId || "UTC"}`;
  el("billingActiveSummary").innerHTML = `
    <div><strong>Active Plan:</strong> ${escapeHtml(cycle)} &nbsp;|&nbsp; <strong>Status:</strong> ${escapeHtml(activeCompany.status)} &nbsp;|&nbsp; <strong>Auto-Renew:</strong> ${sub?.autoRenew ? "Enabled (Monthly/Yearly)" : "One-Time / Off"}</div>
    <div style="margin-top:4px;"><strong>Expiry:</strong> ${escapeHtml(formatExpiryLabel(cycle, expiryMs, isLifetime))}</div>
  `;

  el("cancelAutoRenewWebBtn").classList.toggle("hidden", !sub?.autoRenew);

  // Pre-fill legal billing inputs once
  if (!el("billLegalName").value) el("billLegalName").value = activeCompany.name || "";
  if (!el("billCustomerTaxId").value && activeCompany.vatNumber) el("billCustomerTaxId").value = activeCompany.vatNumber;
  if (!el("billAddressInput").value && activeCompany.companyAddress) el("billAddressInput").value = activeCompany.companyAddress;

  // Populate enabled gateways
  const gwSel = el("billGatewaySelect");
  const prevGw = gwSel.value;
  const providers = platformConfig.paymentGateways?.enabledProviders || ["STRIPE", "RAZORPAY", "PAYPAL"];
  gwSel.innerHTML = providers.map((p) => `<option value="${escapeHtml(p)}">${escapeHtml(p)}</option>`).join("");
  if (prevGw && providers.includes(prevGw)) gwSel.value = prevGw;

  // Free trial trigger if eligible (no subscriptions or expired trial not used)
  const trialWrap = el("billingTrialActionWrap");
  const trialDays = Number(catalog?.trialDays || 30);
  if (state.subscriptions.length === 0 && isAdminUser()) {
    trialWrap.innerHTML = `<button id="startFreeTrialWebBtn" type="button" class="btn btn-cyan btn-sm">Start ${trialDays}-Day Free Trial</button>`;
    el("startFreeTrialWebBtn").addEventListener("click", async () => {
      try {
        await callBillingFunction("activateFreeTrial", { companyId: activeCompany.id });
        showToast(`${trialDays}-day Free Trial activated & synced!`);
      } catch (err) {
        showToast(err.message || "Unable to activate Free Trial.", true);
      }
    });
  } else {
    trialWrap.innerHTML = "";
  }

  // Country pricing plans grid (zero hardcoded FX math!)
  const grid = el("billingPlansGrid");
  const unconfiguredBanner = el("billingCatalogUnconfigured");
  if (!catalog || !catalog.plans) {
    unconfiguredBanner.classList.remove("hidden");
    grid.innerHTML = "";
  } else {
    unconfiguredBanner.classList.add("hidden");
    const promoCodeInput = (el("billPromoInput").value || "").trim().toUpperCase();
    const matchedPromo = (catalog.promos || []).find((p) => p && p.active !== false && String(p.code || "").toUpperCase() === promoCodeInput);
    const discountPct = matchedPromo ? Math.min(90, Math.max(0, Number(matchedPromo.discountPercent || 0))) : 0;

    grid.innerHTML = PLAN_META.map((meta) => {
      const basePrice = Number(catalog.plans[meta.code] ?? 0);
      const overridePrice = matchedPromo?.planPrices?.[meta.code];
      const effectiveBase = Number.isFinite(Number(overridePrice)) ? Number(overridePrice) : basePrice;
      const discountAmt = Math.round(effectiveBase * (discountPct / 100) * 100) / 100;
      const netPrice = Math.max(0, Math.round((effectiveBase - discountAmt) * 100) / 100);
      const breakdown = computeClientTaxPreview(netPrice, taxRule);
      const allowRecurring = meta.recurring && catalog.recurringEnabled !== false;

      return `<div class="subcard" style="display:flex;flex-direction:column;justify-content:space-between;gap:10px;">
        <div>
          <div style="display:flex;justify-content:space-between;align-items:center;">
            <strong>${escapeHtml(meta.title)}</strong>
            <span class="pill pill-indigo">${escapeHtml(meta.badge)}</span>
          </div>
          <div style="font-size:1.35rem;font-weight:700;margin:8px 0;">${escapeHtml(cur)} ${breakdown.total.toFixed(2)}</div>
          <div class="muted" style="font-size:0.85rem;">${escapeHtml(meta.durationLabel)} • ${meta.oneTime ? "One-time payment" : (allowRecurring ? "Auto-renewable" : "Single cycle")}</div>
          <div class="muted" style="font-size:0.82rem;margin-top:4px;">Subtotal: ${escapeHtml(cur)} ${breakdown.subtotal.toFixed(2)} + ${escapeHtml(taxRule.taxLabel || "Tax")}: ${escapeHtml(cur)} ${breakdown.taxAmount.toFixed(2)}</div>
          ${discountAmt > 0 ? `<div style="color:#229B72;font-size:0.82rem;margin-top:3px;">Promo ${escapeHtml(promoCodeInput)} (-${discountPct}%): -${escapeHtml(cur)} ${discountAmt.toFixed(2)}</div>` : ""}
        </div>
        <button type="button" class="btn btn-primary btn-sm web-checkout-btn admin-only-gated" data-plan="${meta.code}" ${!isAdminUser() ? "disabled" : ""}>
          Checkout ${escapeHtml(cur)} ${breakdown.total.toFixed(2)}
        </button>
      </div>`;
    }).join("");

    grid.querySelectorAll(".web-checkout-btn").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const planCode = btn.getAttribute("data-plan");
        try {
          const data = await callBillingFunction("createCheckoutSession", {
            companyId: activeCompany.id,
            planCode,
            paymentProvider: el("billGatewaySelect").value || "STRIPE",
            promoCode: (el("billPromoInput").value || "").trim().toUpperCase(),
            billingName: el("billLegalName").value.trim(),
            billingAddress: el("billAddressInput").value.trim(),
            customerTaxId: el("billCustomerTaxId").value.trim(),
          });
          showToast(`Checkout session ${data.sessionId} created (${formatCompanyCurrency(data.totalAmount || data.amountAed || 0, data.currencyCode)}). Complete gateway payment to verify.`);
          if (data.checkoutUrl && isSafeHttpsUrl(data.checkoutUrl)) {
            window.open(data.checkoutUrl, "_blank", "noopener,noreferrer");
          } else if (data.checkoutUrl) {
            showToast("Blocked non-HTTPS checkout redirect URL.", true);
          }
        } catch (err) {
          showToast(err.message || "Unable to initialize gateway checkout.", true);
        }
      });
    });
  }

  // Pending checkouts
  const pending = state.checkoutSessions.filter((s) => s.verificationStatus === "PENDING_VERIFICATION");
  el("pendingCheckoutsCard").classList.toggle("hidden", pending.length === 0);
  el("pendingCheckoutsTbody").innerHTML = pending.map((s) => {
    const total = s.totalAmount ?? s.amount ?? s.amountAed ?? 0;
    const sCur = s.currencyCode || cur;
    return `<tr>
      <td><code>${escapeHtml(s.id)}</code></td>
      <td>${escapeHtml(s.billingCycle)}</td>
      <td>${escapeHtml(s.paymentProvider || "STRIPE")}</td>
      <td>${escapeHtml(sCur)} ${Number(total).toFixed(2)}</td>
      <td><span class="pill pill-warning">${escapeHtml(s.verificationStatus || "PENDING_VERIFICATION")}</span></td>
      <td>
        <button type="button" class="btn btn-cyan btn-sm verify-session-btn" data-id="${escapeHtml(s.id)}">Verify Payment</button>
        <button type="button" class="btn btn-ghost btn-sm cancel-session-btn" data-id="${escapeHtml(s.id)}">Cancel</button>
      </td>
    </tr>`;
  }).join("");

  el("pendingCheckoutsTbody").querySelectorAll(".verify-session-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      try {
        const res = await callBillingFunction("verifyCheckoutPayment", {
          companyId: activeCompany.id,
          sessionId: btn.getAttribute("data-id"),
        });
        showToast(`Verified payment! Plan ${res.planCode} activated.`);
      } catch (err) {
        showToast(err.message || "Gateway payment not verified yet.", true);
      }
    });
  });

  el("pendingCheckoutsTbody").querySelectorAll(".cancel-session-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const sid = btn.getAttribute("data-id");
      await updateDoc(doc(db, `companies/${activeCompany.id}/checkoutSessions`, sid), {
        verificationStatus: "CANCELLED",
        failureReason: "Cancelled by Company Admin before verification",
        updatedAt: serverTimestamp(),
      }).catch(() => {});
      showToast("Checkout session cancelled.");
    });
  });

  // Billing Tax Invoices + PDF download
  const billInvBody = el("billingInvoicesTbody");
  billInvBody.innerHTML = state.subscriptionInvoices.length === 0
    ? `<tr><td colspan="6" class="muted">No tax invoices or credit notes yet.</td></tr>`
    : state.subscriptionInvoices.map((inv) => {
      const iCur = inv.currencyCode || cur;
      const iTax = inv.taxAmount ?? inv.vatAmountAed ?? 0;
      const iTot = inv.totalAmount ?? inv.totalAed ?? 0;
      return `<tr>
        <td><code>${escapeHtml(inv.invoiceNumber || inv.id)}</code></td>
        <td>${escapeHtml(inv.planTitle || inv.billingCycle)}</td>
        <td>${escapeHtml(inv.taxLabel || `${iCur} ${Number(iTax).toFixed(2)}`)}</td>
        <td><strong>${escapeHtml(iCur)} ${Number(iTot).toFixed(2)}</strong></td>
        <td><span class="pill ${inv.verificationStatus === "REFUNDED" ? "pill-error" : "pill-indigo"}">${escapeHtml(inv.verificationStatus || "VERIFIED")}</span></td>
        <td><button type="button" class="btn btn-ghost btn-sm bill-pdf-btn" data-id="${escapeHtml(inv.id)}">PDF</button></td>
      </tr>`;
    }).join("");
  billInvBody.querySelectorAll(".bill-pdf-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const inv = state.subscriptionInvoices.find((x) => x.id === btn.getAttribute("data-id"));
      if (inv) downloadSubscriptionInvoicePdf(inv, activeCompany);
    });
  });

  // Payment Gateway History
  const histSorted = [...state.paymentHistory].sort(
    (a, b) => Number(b.recordedAtEpochMs || b.createdEpochMs || 0) - Number(a.recordedAtEpochMs || a.createdEpochMs || 0)
  );
  el("paymentHistoryTbody").innerHTML = histSorted.length === 0
    ? `<tr><td colspan="5" class="muted">No gateway payment events logged yet.</td></tr>`
    : histSorted.map((h) => {
      const ts = Number(h.recordedAtEpochMs || h.createdEpochMs || 0);
      return `<tr>
        <td>${escapeHtml(h.eventType || "PAYMENT")}</td>
        <td>${escapeHtml(h.paymentProvider || h.provider || "-")}</td>
        <td>${escapeHtml(h.currencyCode || cur)} ${Number(h.amount || 0).toFixed(2)}</td>
        <td><span class="pill ${h.status === "FAILED" || h.status === "REFUNDED" ? "pill-error" : "pill-success"}">${escapeHtml(h.status || "RECORDED")}</span></td>
        <td>${ts ? escapeHtml(formatCompanyDate(ts)) : "-"}</td>
      </tr>`;
    }).join("");
}

function populateSuperAdminPricingForm() {
  if (!el("saPricingCountry")) return;
  const cc = (el("saPricingCountry").value || "AE").toUpperCase();
  const cInfo = INTERNATIONAL_COUNTRIES.find((x) => x.code === cc);
  const existing = platformConfig.billingCatalog?.countries?.[cc] || (cc === "AE" ? DEFAULT_AE_CATALOG : null);
  el("saPricingCurrency").value = existing?.currencyCode || cInfo?.currency || "USD";
  el("saTrialDays").value = existing?.trialDays ?? 30;
  el("saGraceDays").value = existing?.gracePeriodDays ?? 7;
  el("saReminderDays").value = existing?.reminderDaysBefore ?? 7;
  el("saRecurringEnabled").value = existing?.recurringEnabled === false ? "false" : "true";
  el("saPriceMonthly").value = existing?.plans?.MONTHLY ?? "";
  el("saPriceYearly").value = existing?.plans?.YEARLY ?? "";
  el("saPrice5Y").value = existing?.plans?.FIVE_YEAR ?? "";
  el("saPrice7Y").value = existing?.plans?.SEVEN_YEAR ?? "";
  el("saPriceLifetime").value = existing?.plans?.LIFETIME ?? "";
  const promo = existing?.promos?.[0];
  el("saPromoCode").value = promo?.code || "";
  el("saPromoPct").value = promo?.discountPercent ?? 0;
}

function populateSuperAdminTaxForm() {
  if (!el("saTaxCountry")) return;
  const cc = (el("saTaxCountry").value || "AE").toUpperCase();
  const cInfo = INTERNATIONAL_COUNTRIES.find((x) => x.code === cc);
  const existing = platformConfig.taxRules?.countries?.[cc];
  el("saTaxCode").value = existing?.taxRuleCode || cInfo?.taxRuleCode || `${cc}_TAX`;
  el("saTaxLabel").value = existing?.taxLabel || cInfo?.taxLabel || "Tax";
  el("saTaxRate").value = existing?.ratePercent ?? cInfo?.defaultTaxPercent ?? 0;
  el("saTaxInclusive").value = existing?.taxInclusive === false ? "false" : "true";
  el("saTaxComponents").value = existing?.components ? JSON.stringify(existing.components) : "";
}

function populateSuperAdminGatewaysForm() {
  if (!el("saEnabledGateways")) return;
  el("saEnabledGateways").value = (platformConfig.paymentGateways?.enabledProviders || ["STRIPE", "RAZORPAY", "PAYPAL"]).join(",");
  el("saBillingApiUrl").value = platformConfig.paymentGateways?.billingApiBaseUrl || "";
}

async function appendAudit(action, entityType, entityId, summary) {
  if (!activeCompany || !currentUser) return;
  await addDoc(collection(db, `companies/${activeCompany.id}/auditLogs`), {
    companyId: activeCompany.id,
    actorUid: currentUser.uid,
    actorName: (currentUser.displayName || currentUser.email || "Web User").slice(0, 80),
    action: action.slice(0, 64),
    entityType: entityType.slice(0, 64),
    entityId: entityId.slice(0, 128),
    summary: summary.slice(0, 240),
    deviceId: "web_portal",
    deviceModel: navigator.userAgent.slice(0, 96),
    memberUids: getMemberUids(),
    createdAt: serverTimestamp(),
  }).catch(() => {});
}

// --- ONBOARDING / CREATE WORKSPACE ---
function openOnboardingModal() {
  const countryOpts = INTERNATIONAL_COUNTRIES.map((c) => `<option value="${c.code}">${escapeHtml(c.name)} (${escapeHtml(c.currency)})</option>`).join("");
  const indOpts = INDUSTRY_TYPES.map((i) => `<option value="${i.code}">${escapeHtml(i.label)}</option>`).join("");
  const langOpts = LANGUAGES.map((l) => `<option value="${l.code}">${escapeHtml(l.label)}</option>`).join("");

  openModal("Create International Business Workspace", `
    <form id="onboardingForm" class="form-grid">
      <label><span>Business / Company Name</span><input id="obName" type="text" minlength="2" maxlength="100" required placeholder="e.g., Horizon Trading LLC" /></label>
      <label><span>Industry Type</span><select id="obIndustry" class="select">${indOpts}</select></label>
      <label><span>Country</span><select id="obCountry" class="select">${countryOpts}</select></label>
      <label><span>Region / State</span><input id="obRegion" type="text" value="Dubai" maxlength="64" /></label>
      <label><span>Currency</span><input id="obCurrency" type="text" value="AED" maxlength="6" required /></label>
      <label><span>Time Zone</span><input id="obTz" type="text" value="Asia/Dubai" maxlength="64" required /></label>
      <label><span>Tax Rule</span><input id="obTaxRule" type="text" value="UAE_VAT_5" maxlength="40" /></label>
      <label><span>Default Tax (%)</span><input id="obTaxRate" type="number" step="0.01" min="0" max="100" value="5" required /></label>
      <label><span>Date Format</span><input id="obDateFmt" type="text" value="dd/MM/yyyy" maxlength="24" /></label>
      <label><span>Language</span><select id="obLang" class="select">${langOpts}</select></label>
      <label><span>VAT / GST / Tax ID (Optional)</span><input id="obVatNo" type="text" maxlength="40" /></label>
      <label><span>Phone (Optional)</span><input id="obPhone" type="text" maxlength="40" /></label>
      <label style="grid-column:1 / -1;"><span>Address (Optional)</span><input id="obAddr" type="text" maxlength="240" /></label>
      <div class="form-actions" style="grid-column:1 / -1;">
        <button type="submit" class="btn btn-primary">Launch Workspace &amp; Activate Eligibility</button>
      </div>
    </form>
  `, () => {
    const syncCountryDefaults = () => {
      const c = INTERNATIONAL_COUNTRIES.find((x) => x.code === el("obCountry").value) || INTERNATIONAL_COUNTRIES[0];
      el("obCurrency").value = c.currency;
      el("obTz").value = c.timeZone;
      el("obTaxRule").value = c.taxRuleCode;
      el("obTaxRate").value = c.defaultTaxPercent;
      el("obDateFmt").value = c.dateFormat;
      el("obLang").value = c.defaultLanguage;
      el("obRegion").value = c.regions[0] || "";
    };
    el("obCountry").addEventListener("change", syncCountryDefaults);

    el("onboardingForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const uid = currentUser.uid;
        const name = el("obName").value.trim();
        if (name.length < 2) throw new Error("Company name must be at least 2 characters.");
        const companyId = genId("cmp");
        const now = Date.now();

        await ensureUserProfile(currentUser);
        const profSnap = await getDoc(doc(db, "userProfiles", uid)).catch(() => null);
        const prof = profSnap && profSnap.exists() ? profSnap.data() : {};
        const trialEligible = !prof.freeTrialUsed && companies.every((c) => c.ownerId !== uid);
        const expiryMs = trialEligible ? now + 30 * 86400000 : null;
        const countryCode = el("obCountry").value;
        const currencyCode = el("obCurrency").value.trim().toUpperCase().slice(0, 6);
        const taxRatePercent = Math.max(0, Math.min(100, Number(el("obTaxRate").value) || 0));
        const actorName = (currentUser.displayName || currentUser.email || "Admin").slice(0, 80);

        const companyPayload = omitNulls({
          name,
          industryType: el("obIndustry").value,
          ownerId: uid,
          memberUids: [uid],
          status: trialEligible ? "TRIAL" : "EXPIRED",
          subscriptionPlan: trialEligible ? "FREE_TRIAL" : "ENTERPRISE",
          countryCode,
          regionCode: el("obRegion").value.trim().slice(0, 64),
          timeZoneId: el("obTz").value.trim().slice(0, 64),
          taxRuleCode: el("obTaxRule").value.trim().toUpperCase().slice(0, 40),
          currencyCode,
          taxRatePercent,
          dateFormat: el("obDateFmt").value.trim().slice(0, 24),
          languageCode: el("obLang").value || "en",
          primaryColorHex: "#5367D9",
          enabledModules: CORE_LAUNCH_MODULES,
          billingCycle: trialEligible ? "TRIAL_30D" : "MONTHLY",
          lifetimeAccess: false,
          subscriptionExpiresAtEpochMs: expiryMs || undefined,
          vatNumber: el("obVatNo").value.trim() || undefined,
          companyPhone: el("obPhone").value.trim() || undefined,
          companyAddress: el("obAddr").value.trim() || undefined,
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        });

        await setDoc(doc(db, "companies", companyId), companyPayload);

        await setDoc(doc(db, `companies/${companyId}/members`, uid), omitNulls({
          companyId,
          userId: uid,
          email: currentUser.email || undefined,
          displayName: actorName,
          role: "COMPANY_ADMIN",
          permissions: FULL_ADMIN_PERMS,
          active: true,
          memberUids: [uid],
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        }));

        await Promise.all([
          setDoc(doc(db, `companies/${companyId}/locations`, "loc_hq"), {
            companyId, code: "HQ-01", name: "Headquarters Branch", locationType: "BRANCH",
            active: true, memberUids: [uid], createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
          }),
          setDoc(doc(db, `companies/${companyId}/locations`, "loc_wh"), {
            companyId, code: "WH-01", name: "Main Warehouse", locationType: "WAREHOUSE",
            active: true, memberUids: [uid], createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
          }),
          setDoc(doc(db, `companies/${companyId}/categories`, "cat_default"), {
            companyId, name: "General Merchandise", description: "Default product group",
            colorHex: "#5367D9", memberUids: [uid], createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
          }),
        ]);

        if (trialEligible) {
          const invNum = `INV-TRIAL-${companyId.slice(-6).toUpperCase()}`;
          const taxPreset = getEffectiveCountryTaxRule({ countryCode, taxRuleCode: el("obTaxRule").value, taxRatePercent });
          await setDoc(doc(db, `companies/${companyId}/subscriptions`, "current"), {
            companyId, planCode: "FREE_TRIAL", billingCycle: "TRIAL_30D", status: "TRIAL",
            startEpochMs: now, expiryEpochMs: expiryMs, gracePeriodDays: 7,
            autoRenew: false, lifetimeAccess: false, oneTimePayment: true,
            priceAmount: 0, currencyCode, paymentProvider: "STOCKORA_TRIAL",
            verificationStatus: "TRIAL", paymentReference: invNum, invoiceNumber: invNum,
            includedFeatures: CORE_LAUNCH_FEATURES, maxUsers: 50, maxBranches: 15,
            maxDevices: 25, maxStorageMb: 10240, renewalReminderSent: false,
            memberUids: [uid], createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
          });
          await setDoc(doc(db, `companies/${companyId}/subscriptionInvoices`, "inv_trial_30d"), {
            companyId, companyName: name.slice(0, 100), countryCode, invoiceNumber: invNum,
            planCode: "FREE_TRIAL", billingCycle: "TRIAL_30D", planTitle: "STOCKORA 30-Day Free Trial",
            taxRuleCode: taxPreset.taxRuleCode, taxLabel: taxPreset.taxLabel,
            taxInclusive: taxPreset.taxInclusive !== false,
            taxComponents: (taxPreset.components || []).map((c) => ({ ...c, amount: 0 })),
            subtotalAmount: 0, taxAmount: 0, totalAmount: 0, discountAmount: 0,
            subtotalAed: 0, vatRatePercent: taxRatePercent, vatAmountAed: 0, totalAed: 0,
            currencyCode, paymentType: "TRIAL_30D", verificationStatus: "TRIAL",
            paymentProvider: "STOCKORA_TRIAL", paymentReference: invNum,
            issuedAtEpochMs: now, periodStartEpochMs: now, periodExpiryEpochMs: expiryMs,
            lifetimeAccess: false, includedFeatures: CORE_LAUNCH_FEATURES,
            memberUids: [uid], createdAt: serverTimestamp(),
          });
          await updateDoc(doc(db, "userProfiles", uid), {
            activeCompanyId: companyId,
            freeTrialUsed: true,
            freeTrialCompanyId: companyId,
            freeTrialUsedAtEpochMs: now,
            updatedAt: serverTimestamp(),
          });
        } else {
          await updateDoc(doc(db, "userProfiles", uid), {
            activeCompanyId: companyId,
            updatedAt: serverTimestamp(),
          });
        }

        await addDoc(collection(db, `companies/${companyId}/auditLogs`), {
          companyId, actorUid: uid, actorName,
          action: "WORKSPACE_CREATED", entityType: "Company", entityId: companyId,
          summary: `Created global workspace ${name} (${countryCode}/${currencyCode})`,
          memberUids: [uid], createdAt: serverTimestamp(),
        });

        closeModal();
        showToast(`Workspace "${name}" created & synced!`);
      } catch (err) {
        showToast(err.message || "Failed to create workspace.", true);
      }
    });
  });
}

// --- INVENTORY MODALS ---
function openProductModal(existing = null) {
  const locOpts = state.locations.map((l) => `<option value="${escapeHtml(l.id)}">${escapeHtml(l.name)} (${escapeHtml(l.code)})</option>`).join("");
  openModal(existing ? `Edit Product — ${existing.sku}` : "Add New Product", `
    <form id="productModalForm" class="form-grid">
      <label><span>SKU</span><input id="pmSku" type="text" required maxlength="64" value="${escapeHtml(existing?.sku || "")}" /></label>
      <label><span>Barcode / QR</span><input id="pmBarcode" type="text" maxlength="128" value="${escapeHtml(existing?.barcode || "")}" /></label>
      <label><span>Product Name</span><input id="pmName" type="text" required maxlength="120" value="${escapeHtml(existing?.name || "")}" /></label>
      <label><span>Category</span><input id="pmCategory" type="text" maxlength="80" value="${escapeHtml(existing?.categoryName || "General Merchandise")}" /></label>
      <label><span>Unit</span><input id="pmUnit" type="text" required maxlength="24" value="${escapeHtml(existing?.unitOfMeasure || "PCS")}" /></label>
      <label><span>Cost Price</span><input id="pmCost" type="number" step="0.01" min="0" required value="${Number(existing?.costPrice ?? 0)}" /></label>
      <label><span>Selling Price</span><input id="pmSell" type="number" step="0.01" min="0" required value="${Number(existing?.sellingPrice ?? 0)}" /></label>
      <label><span>Tax %</span><input id="pmTax" type="number" step="0.01" min="0" max="100" required value="${Number(existing?.taxRatePercent ?? activeCompany?.taxRatePercent ?? 5)}" /></label>
      <label><span>Stock Quantity</span><input id="pmQty" type="number" step="1" min="0" required value="${Math.round(existing?.stockQuantity ?? 0)}" /></label>
      <label><span>Reorder Level</span><input id="pmReorder" type="number" step="1" min="0" required value="${Math.round(existing?.reorderLevel ?? 5)}" /></label>
      <label><span>Default Location</span><select id="pmLoc" class="select">${locOpts}</select></label>
      <label><span>Brand</span><input id="pmBrand" type="text" maxlength="80" value="${escapeHtml(existing?.brand || "")}" /></label>
      <div class="form-actions" style="grid-column:1 / -1;">
        <button type="submit" class="btn btn-primary">${existing ? "Save Product Changes" : "Create Product"}</button>
      </div>
    </form>
  `, () => {
    if (existing?.warehouseId) el("pmLoc").value = existing.warehouseId;
    el("productModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const uid = currentUser.uid;
        const companyId = activeCompany.id;
        const memberUids = getMemberUids();
        const pid = existing ? existing.id : genId("prd");
        const qty = Math.max(0, Math.round(Number(el("pmQty").value) || 0));
        const locId = el("pmLoc").value || "loc_wh";
        const locObj = state.locations.find((l) => l.id === locId);
        const payload = {
          sku: el("pmSku").value.trim().slice(0, 64),
          name: el("pmName").value.trim().slice(0, 120),
          categoryName: el("pmCategory").value.trim().slice(0, 80) || "General",
          unitOfMeasure: el("pmUnit").value.trim().slice(0, 24) || "PCS",
          costPrice: Math.max(0, Number(el("pmCost").value) || 0),
          sellingPrice: Math.max(0, Number(el("pmSell").value) || 0),
          taxRatePercent: Math.max(0, Math.min(100, Number(el("pmTax").value) || 0)),
          stockQuantity: qty,
          reorderLevel: Math.max(0, Math.round(Number(el("pmReorder").value) || 0)),
          warehouseId: locId,
          trackBatch: Boolean(existing?.trackBatch),
          trackSerial: Boolean(existing?.trackSerial),
          active: true,
          memberUids,
          updatedAt: serverTimestamp(),
        };
        const bc = el("pmBarcode").value.trim();
        const brand = el("pmBrand").value.trim();
        if (bc) payload.barcode = bc.slice(0, 128);
        if (brand) payload.brand = brand.slice(0, 80);

        if (existing) {
          await updateDoc(doc(db, `companies/${companyId}/products`, pid), payload);
          await appendAudit("PRODUCT_UPDATED", "Product", pid, `Updated ${payload.name} (${payload.sku})`);
        } else {
          await setDoc(doc(db, `companies/${companyId}/products`, pid), {
            companyId, ...payload, createdAt: serverTimestamp(),
          });
          if (locObj) {
            const balId = `${locId}_${pid}`;
            await setDoc(doc(db, `companies/${companyId}/warehouseStock`, balId), {
              companyId, locationId: locId, locationCode: locObj.code, locationName: locObj.name,
              productId: pid, productSku: payload.sku, productName: payload.name,
              quantity: qty, memberUids, updatedAt: serverTimestamp(),
            });
          }
          await appendAudit("PRODUCT_CREATED", "Product", pid, `Created SKU ${payload.sku} (${payload.name})`);
        }
        closeModal();
        showToast("Product saved and synced.");
      } catch (err) {
        showToast(err.message || "Unable to save product.", true);
      }
    });
  });
}

function openLocationModal() {
  openModal("Add Warehouse or Branch", `
    <form id="locModalForm" class="stack-form">
      <label><span>Location Code</span><input id="lmCode" type="text" required maxlength="24" placeholder="WH-02" /></label>
      <label><span>Location Name</span><input id="lmName" type="text" required minlength="2" maxlength="80" placeholder="Regional Fulfillment Hub" /></label>
      <label><span>Type</span><select id="lmType" class="select"><option value="WAREHOUSE">WAREHOUSE</option><option value="BRANCH">BRANCH</option></select></label>
      <label><span>Manager Name</span><input id="lmManager" type="text" maxlength="80" /></label>
      <label><span>Address</span><input id="lmAddr" type="text" maxlength="200" /></label>
      <button type="submit" class="btn btn-primary">Save Location</button>
    </form>
  `, () => {
    el("locModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const locId = genId("loc");
        await setDoc(doc(db, `companies/${activeCompany.id}/locations`, locId), omitNulls({
          companyId: activeCompany.id,
          code: el("lmCode").value.trim().toUpperCase().slice(0, 24),
          name: el("lmName").value.trim().slice(0, 80),
          locationType: el("lmType").value,
          managerName: el("lmManager").value.trim().slice(0, 80) || undefined,
          address: el("lmAddr").value.trim().slice(0, 200) || undefined,
          active: true,
          memberUids: getMemberUids(),
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        }));
        closeModal();
        showToast("Warehouse/Branch added.");
      } catch (err) {
        showToast(err.message || "Failed to add location.", true);
      }
    });
  });
}

function openStockAdjustModal() {
  if (!state.products.length) return showToast("Create a product first.", true);
  const prodOpts = state.products.map((p) => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.sku)} — ${escapeHtml(p.name)} (Stock: ${p.stockQuantity})</option>`).join("");
  const locOpts = state.locations.map((l) => `<option value="${escapeHtml(l.id)}">${escapeHtml(l.name)}</option>`).join("");

  openModal("Manual Stock Adjustment / Transfer", `
    <form id="stockAdjForm" class="stack-form">
      <label><span>Product</span><select id="saProd" class="select">${prodOpts}</select></label>
      <label><span>Action</span>
        <select id="saType" class="select">
          <option value="IN">Stock In (+ Add)</option>
          <option value="OUT">Stock Out (- Deduct)</option>
          <option value="TRANSFER">Warehouse-to-Warehouse Transfer</option>
        </select>
      </label>
      <label><span>Source / Target Location</span><select id="saFromLoc" class="select">${locOpts}</select></label>
      <label id="saToLocWrap" class="hidden"><span>Destination Location</span><select id="saToLoc" class="select">${locOpts}</select></label>
      <label><span>Quantity</span><input id="saQty" type="number" min="1" step="1" value="1" required /></label>
      <label><span>Notes</span><input id="saNotes" type="text" maxlength="250" placeholder="Cycle count or replenishment" /></label>
      <button type="submit" class="btn btn-primary">Apply Stock Movement</button>
    </form>
  `, () => {
    el("saType").addEventListener("change", () => {
      el("saToLocWrap").classList.toggle("hidden", el("saType").value !== "TRANSFER");
    });
    el("stockAdjForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const companyId = activeCompany.id;
        const memberUids = getMemberUids();
        const prod = state.products.find((p) => p.id === el("saProd").value);
        const mode = el("saType").value;
        const qty = Math.max(1, Math.round(Number(el("saQty").value) || 0));
        const fromLocId = el("saFromLoc").value;
        const toLocId = el("saToLoc").value;
        const prev = Number(prod.stockQuantity || 0);
        const batch = writeBatch(db);
        const refNo = `MOV-${Date.now().toString().slice(-6)}`;

        if (mode === "TRANSFER") {
          if (fromLocId === toLocId) throw new Error("Choose two different locations for transfer.");
          const fromBal = state.warehouseStock.find((w) => w.locationId === fromLocId && w.productId === prod.id);
          const toBal = state.warehouseStock.find((w) => w.locationId === toLocId && w.productId === prod.id);
          const fromLoc = state.locations.find((l) => l.id === fromLocId);
          const toLoc = state.locations.find((l) => l.id === toLocId);
          const curFrom = Number(fromBal?.quantity || 0);
          if (curFrom < qty) throw new Error(`Insufficient stock in ${fromLoc?.name || fromLocId} (Available: ${curFrom}).`);

          batch.set(doc(db, `companies/${companyId}/warehouseStock`, `${fromLocId}_${prod.id}`), {
            companyId, locationId: fromLocId, locationCode: fromLoc?.code || "LOC", locationName: fromLoc?.name || "Source",
            productId: prod.id, productSku: prod.sku, productName: prod.name,
            quantity: curFrom - qty, memberUids, updatedAt: serverTimestamp(),
          });
          batch.set(doc(db, `companies/${companyId}/warehouseStock`, `${toLocId}_${prod.id}`), {
            companyId, locationId: toLocId, locationCode: toLoc?.code || "LOC", locationName: toLoc?.name || "Target",
            productId: prod.id, productSku: prod.sku, productName: prod.name,
            quantity: Number(toBal?.quantity || 0) + qty, memberUids, updatedAt: serverTimestamp(),
          });
          batch.set(doc(db, `companies/${companyId}/stockMovements`, genId("mov")), {
            companyId, movementType: "TRANSFER_OUT", productId: prod.id, productSku: prod.sku, productName: prod.name,
            qtyIn: 0, qtyOut: qty, previousStock: curFrom, newStock: curFrom - qty,
            unitCost: Number(prod.costPrice || 0), fromLocationId: fromLocId, toLocationId: toLocId,
            referenceType: "TRANSFER", referenceId: refNo, referenceNo: refNo, idempotencyKey: genId("idem"),
            notes: el("saNotes").value.trim(), createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
          });
        } else {
          const nextStock = mode === "IN" ? prev + qty : prev - qty;
          if (nextStock < 0) throw new Error(`Insufficient product stock (Current: ${prev}).`);
          batch.update(doc(db, `companies/${companyId}/products`, prod.id), {
            stockQuantity: nextStock, updatedAt: serverTimestamp(),
          });
          if (fromLocId) {
            const locObj = state.locations.find((l) => l.id === fromLocId);
            const curBal = Number(state.warehouseStock.find((w) => w.locationId === fromLocId && w.productId === prod.id)?.quantity || 0);
            const nextLocQty = mode === "IN" ? curBal + qty : Math.max(0, curBal - qty);
            batch.set(doc(db, `companies/${companyId}/warehouseStock`, `${fromLocId}_${prod.id}`), {
              companyId, locationId: fromLocId, locationCode: locObj?.code || "LOC", locationName: locObj?.name || "Warehouse",
              productId: prod.id, productSku: prod.sku, productName: prod.name,
              quantity: nextLocQty, memberUids, updatedAt: serverTimestamp(),
            });
          }
          batch.set(doc(db, `companies/${companyId}/stockMovements`, genId("mov")), omitNulls({
            companyId, movementType: "MANUAL_ADJUSTMENT", productId: prod.id, productSku: prod.sku, productName: prod.name,
            qtyIn: mode === "IN" ? qty : 0, qtyOut: mode === "OUT" ? qty : 0, previousStock: prev, newStock: nextStock,
            unitCost: Number(prod.costPrice || 0), fromLocationId: fromLocId || undefined,
            referenceType: "ADJUSTMENT", referenceId: refNo, referenceNo: refNo, idempotencyKey: genId("idem"),
            notes: el("saNotes").value.trim() || undefined, createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
          }));
        }
        await batch.commit();
        await appendAudit("STOCK_ADJUSTED", "Product", prod.id, `${mode} ${qty} x ${prod.sku} (${refNo})`);
        closeModal();
        showToast("Stock updated and synced.");
      } catch (err) {
        showToast(err.message || "Stock movement failed.", true);
      }
    });
  });
}

// --- SUPPLIER & PURCHASE MODALS ---
function openSupplierModal() {
  openModal("Add New Supplier", `
    <form id="supModalForm" class="stack-form">
      <label><span>Supplier Code</span><input id="smCode" type="text" required maxlength="32" value="SUP-${String(state.suppliers.length + 1).padStart(3, "0")}" /></label>
      <label><span>Supplier Company Name</span><input id="smName" type="text" required minlength="2" maxlength="120" /></label>
      <label><span>Contact Person</span><input id="smContact" type="text" maxlength="80" /></label>
      <label><span>Mobile</span><input id="smMobile" type="text" maxlength="32" /></label>
      <label><span>Payment Terms (Days)</span><input id="smTerms" type="number" min="0" max="365" value="30" required /></label>
      <button type="submit" class="btn btn-primary">Save Supplier</button>
    </form>
  `, () => {
    el("supModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const sid = genId("sup");
        await setDoc(doc(db, `companies/${activeCompany.id}/suppliers`, sid), omitNulls({
          companyId: activeCompany.id,
          supplierCode: el("smCode").value.trim().toUpperCase().slice(0, 32),
          companyName: el("smName").value.trim().slice(0, 120),
          contactPerson: el("smContact").value.trim().slice(0, 80) || undefined,
          mobile: el("smMobile").value.trim().slice(0, 32) || undefined,
          paymentTermsDays: Math.min(365, Math.max(0, Math.round(Number(el("smTerms").value) || 0))),
          creditLimit: 0, openingBalance: 0, currentBalance: 0, totalPurchased: 0, totalPaid: 0,
          active: true, memberUids: getMemberUids(), createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        }));
        closeModal();
        showToast("Supplier saved.");
      } catch (err) {
        showToast(err.message || "Failed to create supplier.", true);
      }
    });
  });
}

function openPurchaseOrderModal() {
  if (!state.suppliers.length || !state.products.length) {
    return showToast("Add at least 1 supplier and 1 product first.", true);
  }
  const supOpts = state.suppliers.map((s) => `<option value="${escapeHtml(s.id)}">${escapeHtml(s.companyName)}</option>`).join("");
  const prodOpts = state.products.map((p) => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.sku)} — ${escapeHtml(p.name)}</option>`).join("");
  const taxPct = Number(activeCompany.taxRatePercent ?? 5);

  openModal("Create Purchase Order", `
    <form id="poModalForm" class="stack-form">
      <label><span>Supplier</span><select id="pomSup" class="select">${supOpts}</select></label>
      <label><span>Product</span><select id="pomProd" class="select">${prodOpts}</select></label>
      <label><span>Ordered Quantity</span><input id="pomQty" type="number" min="1" step="1" value="10" required /></label>
      <label><span>Unit Cost (${escapeHtml(activeCompany.currencyCode || "AED")})</span><input id="pomCost" type="number" step="0.01" min="0" required /></label>
      <label><span>Tax %</span><input id="pomTax" type="number" step="0.01" min="0" max="100" value="${taxPct}" required /></label>
      <label><span>Initial Status</span>
        <select id="pomStatus" class="select">
          <option value="PURCHASE_ORDER">PURCHASE_ORDER (Open)</option>
          <option value="RECEIVED">RECEIVED (Receive into Stock Now)</option>
        </select>
      </label>
      <button type="submit" class="btn btn-primary">Create Purchase Order</button>
    </form>
  `, () => {
    const syncDefaultCost = () => {
      const pr = state.products.find((x) => x.id === el("pomProd").value);
      if (pr) el("pomCost").value = Number(pr.costPrice || 0);
    };
    el("pomProd").addEventListener("change", syncDefaultCost);
    syncDefaultCost();

    el("poModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const companyId = activeCompany.id;
        const memberUids = getMemberUids();
        const sup = state.suppliers.find((s) => s.id === el("pomSup").value);
        const prod = state.products.find((p) => p.id === el("pomProd").value);
        const qty = Math.max(1, Math.round(Number(el("pomQty").value) || 0));
        const unitCost = Math.max(0, Number(el("pomCost").value) || 0);
        const taxRate = Math.max(0, Math.min(100, Number(el("pomTax").value) || 0));
        const subtotal = Math.round(qty * unitCost * 100) / 100;
        const vatAmount = Math.round(subtotal * (taxRate / 100) * 100) / 100;
        const grandTotal = Math.round((subtotal + vatAmount) * 100) / 100;
        const poId = genId("po");
        const poNumber = `PO-${Date.now().toString().slice(-6)}`;
        const status = el("pomStatus").value;
        const receivedNow = status === "RECEIVED";

        await setDoc(doc(db, `companies/${companyId}/purchaseOrders`, poId), {
          companyId, poNumber, status, supplierId: sup.id, supplierName: sup.companyName,
          subtotal, discountTotal: 0, vatPercent: taxRate, vatAmount, grandTotal, paidAmount: 0,
          paymentStatus: "UNPAID",
          items: [{
            productId: prod.id, productSku: prod.sku, productName: prod.name,
            orderedQty: qty, receivedQty: receivedNow ? qty : 0, unitCost,
            discountAmount: 0, taxPercent: taxRate, taxAmount: vatAmount, lineTotal: grandTotal,
          }],
          createdByUid: currentUser.uid, createdByName: currentUser.displayName || "Admin",
          memberUids, createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        });

        if (receivedNow) {
          const prev = Number(prod.stockQuantity || 0);
          await updateDoc(doc(db, `companies/${companyId}/products`, prod.id), {
            stockQuantity: prev + qty, costPrice: unitCost, updatedAt: serverTimestamp(),
          });
          await setDoc(doc(db, `companies/${companyId}/stockMovements`, genId("mov")), {
            companyId, movementType: "PURCHASE_IN", productId: prod.id, productSku: prod.sku, productName: prod.name,
            qtyIn: qty, qtyOut: 0, previousStock: prev, newStock: prev + qty, unitCost,
            referenceType: "PURCHASE_ORDER", referenceId: poId, referenceNo: poNumber, idempotencyKey: genId("idem"),
            notes: `Received from ${sup.companyName}`, createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
          });
        }
        await appendAudit("PO_CREATED", "PurchaseOrder", poId, `Created ${poNumber} (${status}) for ${sup.companyName}`);
        closeModal();
        showToast(`Purchase Order ${poNumber} created.`);
      } catch (err) {
        showToast(err.message || "Failed to create Purchase Order.", true);
      }
    });
  });
}

async function receivePurchaseOrder(poId) {
  const po = state.purchaseOrders.find((x) => x.id === poId);
  if (!po) return;
  try {
    const companyId = activeCompany.id;
    const memberUids = getMemberUids();
    const batch = writeBatch(db);
    const updatedItems = (po.items || []).map((item) => {
      const prod = state.products.find((p) => p.id === item.productId);
      const qty = Math.max(0, Math.round(Number(item.orderedQty || 0) - Number(item.receivedQty || 0)));
      if (prod && qty > 0) {
        const prev = Number(prod.stockQuantity || 0);
        batch.update(doc(db, `companies/${companyId}/products`, prod.id), {
          stockQuantity: prev + qty, updatedAt: serverTimestamp(),
        });
        batch.set(doc(db, `companies/${companyId}/stockMovements`, genId("mov")), {
          companyId, movementType: "PURCHASE_IN", productId: prod.id, productSku: prod.sku, productName: prod.name,
          qtyIn: qty, qtyOut: 0, previousStock: prev, newStock: prev + qty, unitCost: Number(item.unitCost || 0),
          referenceType: "PURCHASE_ORDER", referenceId: poId, referenceNo: po.poNumber, idempotencyKey: genId("idem"),
          createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
        });
      }
      return { ...item, receivedQty: Number(item.orderedQty || 0) };
    });
    batch.update(doc(db, `companies/${companyId}/purchaseOrders`, poId), {
      status: "RECEIVED", items: updatedItems, updatedAt: serverTimestamp(),
    });
    await batch.commit();
    await appendAudit("PO_RECEIVED", "PurchaseOrder", poId, `Received stock for ${po.poNumber}`);
    showToast(`${po.poNumber} marked RECEIVED & stock incremented.`);
  } catch (err) {
    showToast(err.message || "Failed to receive PO.", true);
  }
}

// --- CUSTOMER & SALES MODALS ---
function openCustomerModal() {
  openModal("Add New Customer", `
    <form id="cusModalForm" class="stack-form">
      <label><span>Customer Code</span><input id="cmCode" type="text" required maxlength="32" value="CUS-${String(state.customers.length + 1).padStart(3, "0")}" /></label>
      <label><span>Customer Name</span><input id="cmName" type="text" required minlength="2" maxlength="120" /></label>
      <label><span>Mobile</span><input id="cmMobile" type="text" maxlength="32" /></label>
      <label><span>Email</span><input id="cmEmail" type="email" maxlength="120" /></label>
      <label><span>VAT / Tax ID</span><input id="cmTax" type="text" maxlength="48" /></label>
      <label><span>Credit Limit</span><input id="cmLimit" type="number" min="0" step="0.01" value="0" required /></label>
      <button type="submit" class="btn btn-primary">Save Customer</button>
    </form>
  `, () => {
    el("cusModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const cid = genId("cus");
        await setDoc(doc(db, `companies/${activeCompany.id}/customers`, cid), omitNulls({
          companyId: activeCompany.id,
          customerCode: el("cmCode").value.trim().toUpperCase().slice(0, 32),
          name: el("cmName").value.trim().slice(0, 120),
          mobile: el("cmMobile").value.trim().slice(0, 32) || undefined,
          email: el("cmEmail").value.trim().slice(0, 120) || undefined,
          vatTrnNumber: el("cmTax").value.trim().slice(0, 48) || undefined,
          creditLimit: Math.max(0, Number(el("cmLimit").value) || 0),
          openingBalance: 0, currentBalance: 0, totalInvoiced: 0, totalPaid: 0,
          active: true, memberUids: getMemberUids(), createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        }));
        closeModal();
        showToast("Customer saved.");
      } catch (err) {
        showToast(err.message || "Failed to save customer.", true);
      }
    });
  });
}

function openSalesModal() {
  if (!state.products.length) return showToast("Create at least 1 product first.", true);
  const cusOpts = [`<option value="">Walk-In Customer</option>`]
    .concat(state.customers.map((c) => `<option value="${escapeHtml(c.id)}">${escapeHtml(c.name)}</option>`)).join("");
  const prodOpts = state.products.map((p) => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.sku)} — ${escapeHtml(p.name)} (${p.stockQuantity} left)</option>`).join("");
  const taxPct = Number(activeCompany.taxRatePercent ?? 5);

  openModal("Create Sales Invoice / Order", `
    <form id="saleModalForm" class="stack-form">
      <label><span>Document Type</span>
        <select id="smDocType" class="select">
          <option value="SALES_INVOICE">SALES_INVOICE (Deducts Stock)</option>
          <option value="SALES_ORDER">SALES_ORDER</option>
          <option value="QUOTATION">QUOTATION</option>
        </select>
      </label>
      <label><span>Customer</span><select id="smCus" class="select">${cusOpts}</select></label>
      <label><span>Product</span><select id="smProd" class="select">${prodOpts}</select></label>
      <label><span>Quantity</span><input id="smQty" type="number" min="1" step="1" value="1" required /></label>
      <label><span>Unit Price (${escapeHtml(activeCompany.currencyCode || "AED")})</span><input id="smPrice" type="number" step="0.01" min="0" required /></label>
      <label><span>Tax %</span><input id="smTax" type="number" step="0.01" min="0" max="100" value="${taxPct}" required /></label>
      <label><span>Payment Method</span>
        <select id="smPayMethod" class="select">
          <option value="CASH">CASH</option>
          <option value="CARD">CARD</option>
          <option value="BANK_TRANSFER">BANK_TRANSFER</option>
          <option value="CREDIT">CREDIT</option>
        </select>
      </label>
      <button type="submit" class="btn btn-primary">Issue Sales Document</button>
    </form>
  `, () => {
    const syncPrice = () => {
      const pr = state.products.find((p) => p.id === el("smProd").value);
      if (pr) el("smPrice").value = Number(pr.sellingPrice || 0);
    };
    el("smProd").addEventListener("change", syncPrice);
    syncPrice();

    el("saleModalForm").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const companyId = activeCompany.id;
        const memberUids = getMemberUids();
        const docType = el("smDocType").value;
        const prod = state.products.find((p) => p.id === el("smProd").value);
        const cus = state.customers.find((c) => c.id === el("smCus").value);
        const qty = Math.max(1, Math.round(Number(el("smQty").value) || 0));
        const unitPrice = Math.max(0, Number(el("smPrice").value) || 0);
        const taxRate = Math.max(0, Math.min(100, Number(el("smTax").value) || 0));
        const payMethod = el("smPayMethod").value;

        if (docType === "SALES_INVOICE" && Number(prod.stockQuantity || 0) < qty) {
          throw new Error(`Insufficient stock for ${prod.name} (Available: ${prod.stockQuantity}).`);
        }

        const subtotal = Math.round(qty * unitPrice * 100) / 100;
        const vatAmount = Math.round(subtotal * (taxRate / 100) * 100) / 100;
        const grandTotal = Math.round((subtotal + vatAmount) * 100) / 100;
        const paidAmount = payMethod === "CREDIT" || docType === "QUOTATION" ? 0 : grandTotal;
        const now = Date.now();
        const docId = genId("so");
        const docNumber = `INV-${now.toString().slice(-6)}`;
        const deduct = docType === "SALES_INVOICE";

        const batch = writeBatch(db);
        const actorName = (currentUser.displayName || currentUser.email || "Admin").slice(0, 80);
        batch.set(doc(db, `companies/${companyId}/salesOrders`, docId), omitNulls({
          companyId, docNumber, docType,
          customerId: cus?.id || undefined,
          customerName: cus?.name || "Walk-In Customer",
          paymentMethod: payMethod,
          paymentTermsDays: 0,
          issueEpochMs: now,
          dueEpochMs: now + 86400000,
          subtotal, discountTotal: 0, taxableAmount: subtotal, vatPercent: taxRate,
          vatAmount, grandTotal, paidAmount,
          paymentStatus: paidAmount >= grandTotal ? "PAID" : "UNPAID",
          stockDeducted: deduct,
          items: [{
            productId: prod.id, productSku: prod.sku, productName: prod.name,
            quantity: qty, unitPrice, discountAmount: 0, vatPercent: taxRate,
            vatAmount, lineTotal: grandTotal,
          }],
          createdByUid: currentUser.uid, createdByName: actorName,
          memberUids, createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        }));

        if (deduct) {
          const prev = Number(prod.stockQuantity || 0);
          batch.update(doc(db, `companies/${companyId}/products`, prod.id), {
            stockQuantity: prev - qty, updatedAt: serverTimestamp(),
          });
          batch.set(doc(db, `companies/${companyId}/stockMovements`, genId("mov")), {
            companyId, movementType: "SALE_OUT", productId: prod.id, productSku: prod.sku, productName: prod.name,
            qtyIn: 0, qtyOut: qty, previousStock: prev, newStock: prev - qty, unitCost: Number(prod.costPrice || 0),
            referenceType: "SALES_INVOICE", referenceId: docId, referenceNo: docNumber, idempotencyKey: genId("idem"),
            createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
          });
        }
        if (paidAmount > 0) {
          batch.set(doc(db, `companies/${companyId}/payments`, genId("pay")), omitNulls({
            companyId, receiptNumber: `RCP-${now.toString().slice(-6)}`, entryKind: "RECEIPT",
            method: payMethod, customerId: cus?.id || undefined, customerName: cus?.name || "Walk-In Customer",
            salesOrderId: docId, salesDocNumber: docNumber, amount: paidAmount, paymentEpochMs: now,
            createdByUid: currentUser.uid, memberUids, createdAt: serverTimestamp(),
          }));
        }
        await batch.commit();
        await appendAudit("SALE_ISSUED", "SalesOrder", docId, `Issued ${docNumber} (${grandTotal.toFixed(2)})`);
        closeModal();
        showToast(`${docNumber} issued & synced!`);
      } catch (err) {
        showToast(err.message || "Failed to issue sales document.", true);
      }
    });
  });
}

// --- CSV EXPORTS ---
function downloadCsv(filename, headers, rows) {
  const esc = (v) => `"${String(v ?? "").replace(/"/g, '""')}"`;
  const csv = [headers.map(esc).join(","), ...rows.map((r) => r.map(esc).join(","))].join("\n");
  const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = filename;
  a.click();
  URL.revokeObjectURL(a.href);
}

// --- GLOBAL SUPER ADMIN DIRECTORY & ZERO-LEDGER TELEMETRY ---
async function sha256HexClient(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
}

function renderSuperAdminTelemetry(metrics) {
  if (!metrics) return;
  const subs = metrics.subscriptionsSummary || {};
  const pay = metrics.paymentStatus || {};
  const health = metrics.portalHealth || {};
  const grants = metrics.supportGrants || {};

  el("saKpiGrid").innerHTML = `
    <div class="kpi-card"><div class="kpi-label">Total Companies</div><div class="kpi-val">${Number(metrics.totalCompanies || 0)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Active Subscriptions</div><div class="kpi-val highlight">${Number(subs.activeSubscriptions || 0)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Trial Accounts</div><div class="kpi-val">${Number(subs.trialAccounts || 0)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Expired / Suspended</div><div class="kpi-val">${Number(subs.expiredAccounts || 0)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Lifetime Plans</div><div class="kpi-val">${Number(subs.lifetimeSubscriptions || 0)}</div></div>
    <div class="kpi-card"><div class="kpi-label">Web Portal Health</div><div class="kpi-val">${escapeHtml(health.status || "ONLINE")} (${Number(health.queryLatencyMs || 0)}ms)</div></div>
  `;

  const countries = metrics.companiesByCountry || [];
  el("saCountriesTbody").innerHTML = countries.length === 0
    ? `<tr><td colspan="5" class="muted">No country data yet.</td></tr>`
    : countries.map((c) => `<tr>
      <td><strong>${escapeHtml(c.countryCode)}</strong></td>
      <td>${Number(c.total || 0)}</td>
      <td><span class="pill pill-success">${Number(c.active || 0)}</span></td>
      <td><span class="pill pill-cyan">${Number(c.trial || 0)}</span></td>
      <td><span class="pill pill-warning">${Number(c.expired || 0)}</span></td>
    </tr>`).join("");

  const rev = metrics.revenueByCurrency || [];
  el("saRevenueTbody").innerHTML = rev.length === 0
    ? `<tr><td colspan="5" class="muted">No verified SaaS billing invoices recorded yet.</td></tr>`
    : rev.map((r) => `<tr>
      <td><strong>${escapeHtml(r.currencyCode)}</strong></td>
      <td>${Number(r.grossRevenue || 0).toFixed(2)}</td>
      <td>${Number(r.taxCollected || 0).toFixed(2)}</td>
      <td>${Number(r.paidInvoices || 0)}</td>
      <td>${Number(r.refundedCount || 0)}</td>
    </tr>`).join("");

  const rel = metrics.androidRelease;
  el("saReleaseBanner").textContent = rel
    ? `Published Android Release: v${rel.latestVersionName || "?"} (Build ${rel.latestVersionCode || "?"}) • Total Devices: ${Number(metrics.totalRegisteredDevices || 0)}`
    : `Total Registered Devices: ${Number(metrics.totalRegisteredDevices || 0)}`;

  const versions = metrics.appVersions || [];
  el("saVersionsTbody").innerHTML = versions.length === 0
    ? `<tr><td colspan="3" class="muted">No device version telemetry recorded yet.</td></tr>`
    : versions.map((v) => `<tr>
      <td><code>v${escapeHtml(v.appVersion)}</code></td>
      <td>${Number(v.deviceCount || 0)}</td>
      <td>${Number(v.activeDevices || 0)}</td>
    </tr>`).join("");

  el("saHealthBreakdown").innerHTML = `
    <div style="display:flex;gap:8px;flex-wrap:wrap;">
      <span class="pill pill-success">Verified Payments: ${Number(pay.VERIFIED || 0)}</span>
      <span class="pill pill-indigo">Pending Checkout: ${Number(pay.PENDING_VERIFICATION || 0)}</span>
      <span class="pill pill-error">Failed: ${Number(pay.FAILED || 0)}</span>
      <span class="pill pill-warning">Refunded: ${Number(pay.REFUNDED || 0)}</span>
    </div>
    <div class="muted" style="font-size:13px;">
      <strong>Custom Domains:</strong> ${Number(health.verifiedDomains || 0)} Verified (${Number(health.activeTlsDomains || 0)} SSL Active) / ${Number(health.pendingDomains || 0)} Pending DNS
    </div>
    <div class="muted" style="font-size:13px;">
      <strong>Portal Service:</strong> ${escapeHtml(health.version || "6.0.0")} • <strong>Active Support Grants:</strong> ${Number(grants.activeCount || 0)} • <strong>Zero Ledger Read:</strong> ${metrics.zeroLedgerAccessEnforced !== false ? "Verified" : "Strict"}
    </div>
  `;

  const recentGrants = grants.recent || [];
  el("saSupportGrantsTbody").innerHTML = recentGrants.length === 0
    ? `<tr><td colspan="4" class="muted">No customer support grants issued. Private tenant ledgers remain locked.</td></tr>`
    : recentGrants.map((g) => `<tr>
      <td><code>${escapeHtml(g.companyId)}</code></td>
      <td>${escapeHtml(g.reason)}</td>
      <td><span class="pill ${g.status === "ACTIVE" ? "pill-warning" : "pill-indigo"}">${escapeHtml(g.status)}</span></td>
      <td>${g.expiresAtEpochMs ? escapeHtml(formatCompanyDateTime(g.expiresAtEpochMs)) : "-"}</td>
    </tr>`).join("");

  const audits = metrics.recentAuditLogs || [];
  el("saAuditLogsList").innerHTML = audits.length === 0
    ? `<li class="muted">No security audit logs recorded yet.</li>`
    : audits.map((a) => `<li>
      <strong>${escapeHtml(a.action)}</strong> <span class="pill pill-indigo">${escapeHtml(a.outcome)}</span><br/>
      <span class="muted" style="font-size:12px;">${escapeHtml(a.detail || "")} • ${a.recordedAtEpochMs ? escapeHtml(formatCompanyDateTime(a.recordedAtEpochMs)) : ""}</span>
    </li>`).join("");

  const tbody = el("superAdminCompaniesTbody");
  tbody.innerHTML = "";
  (metrics.companies || []).forEach((c) => {
    const nextStatus = c.status === "ACTIVE" ? "SUSPENDED" : "ACTIVE";
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td><code>${escapeHtml(c.id)}</code></td>
      <td>${escapeHtml(c.name)}</td>
      <td>${escapeHtml(c.countryCode || "AE")} / ${escapeHtml(c.currencyCode || "AED")}</td>
      <td>${escapeHtml(c.lifetimeAccess ? "LIFETIME" : (c.billingCycle || c.subscriptionPlan || "-"))}</td>
      <td>${c.customDomainHost ? `<code>${escapeHtml(c.customDomainHost)}</code>` : "<span class='muted'>-</span>"}</td>
      <td>${escapeHtml(c.status)}</td>
      <td><button type="button" class="btn btn-ghost btn-sm sa-toggle" data-id="${escapeHtml(c.id)}" data-next="${nextStatus}">Set ${nextStatus}</button></td>`;
    tbody.appendChild(tr);
  });
  tbody.querySelectorAll(".sa-toggle").forEach((btn) => {
    btn.addEventListener("click", async () => {
      await updateDoc(doc(db, "companies", btn.getAttribute("data-id")), {
        status: btn.getAttribute("data-next"),
        updatedAt: serverTimestamp(),
      });
      await loadSuperAdminDirectory();
      showToast("Tenant status updated.");
    });
  });
}

async function loadSuperAdminDirectory() {
  if (!db || !isSuperAdminUser) return;
  try {
    const metrics = await callBillingFunction("getSuperAdminDashboardMetrics", {});
    renderSuperAdminTelemetry(metrics);
    return;
  } catch (_) {
    // Fallback strictly uses metadata collections only (companies + androidRelease), NEVER private tenant ledgers
  }
  const [snap, relSnap] = await Promise.all([
    getDocs(collection(db, "companies")).catch(() => null),
    getDoc(doc(db, "platformConfig", "androidRelease")).catch(() => null),
  ]);
  if (!snap) return;
  const countryMap = new Map();
  let active = 0; let trial = 0; let expired = 0; let lifetime = 0;
  const companyRows = snap.docs.map((d) => {
    const c = d.data() || {};
    const cc = String(c.countryCode || "AE").toUpperCase();
    const st = String(c.status || "TRIAL").toUpperCase();
    if (!countryMap.has(cc)) countryMap.set(cc, { countryCode: cc, total: 0, active: 0, trial: 0, expired: 0 });
    const b = countryMap.get(cc);
    b.total += 1;
    if (st === "ACTIVE") { active += 1; b.active += 1; }
    else if (st === "TRIAL") { trial += 1; b.trial += 1; }
    else { expired += 1; b.expired += 1; }
    if (c.lifetimeAccess || c.billingCycle === "LIFETIME") lifetime += 1;
    return {
      id: d.id,
      name: c.name || d.id,
      countryCode: cc,
      currencyCode: c.currencyCode || "AED",
      billingCycle: c.billingCycle || c.subscriptionPlan || "FREE_TRIAL",
      lifetimeAccess: Boolean(c.lifetimeAccess),
      customDomainHost: c.customDomainHost || null,
      status: st,
    };
  });
  let pingStatus = "STANDBY";
  let pingLatency = 0;
  try {
    const t0 = Date.now();
    const hRes = await fetch(`${getBillingApiBase()}/healthStatus`);
    pingLatency = Math.max(1, Date.now() - t0);
    if (hRes.ok) pingStatus = "ONLINE";
  } catch (_) {}

  renderSuperAdminTelemetry({
    zeroLedgerAccessEnforced: true,
    totalCompanies: companyRows.length,
    companiesByCountry: Array.from(countryMap.values()),
    subscriptionsSummary: { activeSubscriptions: active, trialAccounts: trial, expiredAccounts: expired, lifetimeSubscriptions: lifetime },
    revenueByCurrency: [],
    paymentStatus: { VERIFIED: 0, PENDING_VERIFICATION: 0, FAILED: 0, REFUNDED: 0 },
    portalHealth: { status: pingStatus, queryLatencyMs: pingLatency, version: "6.0.0-metadata-fallback", verifiedDomains: 0, pendingDomains: 0, activeTlsDomains: 0 },
    appVersions: [],
    totalRegisteredDevices: 0,
    androidRelease: relSnap && relSnap.exists() ? relSnap.data() : null,
    supportGrants: { activeCount: 0, recent: [] },
    recentAuditLogs: [],
    companies: companyRows,
  });
}

// --- CLIENT-SIDE .stkbkp DECRYPTOR ---
async function decryptStkbkpFile(fileInputId, passInputId, previewId) {
  const file = el(fileInputId).files?.[0];
  const passphrase = el(passInputId).value.trim();
  const preview = el(previewId);
  preview.classList.remove("hidden");

  if (!file || !passphrase) {
    preview.textContent = "Select a .stkbkp file and enter the backup passphrase.";
    return;
  }
  try {
    const env = JSON.parse(await file.text());
    if (env.format !== "STOCKORA_BKP_V1") throw new Error(`Unsupported format: ${env.format}`);
    const b64ToBytes = (b64) => Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
    const salt = b64ToBytes(env.saltBase64);
    const iv = b64ToBytes(env.ivBase64);
    const ciphertext = b64ToBytes(env.ciphertextBase64);
    const baseKey = await crypto.subtle.importKey("raw", new TextEncoder().encode(passphrase), "PBKDF2", false, ["deriveKey"]);
    const aesKey = await crypto.subtle.deriveKey(
      { name: "PBKDF2", salt, iterations: env.iterations || 65536, hash: "SHA-256" },
      baseKey,
      { name: "AES-GCM", length: 256 },
      false,
      ["decrypt"]
    );
    const plainBuf = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, aesKey, ciphertext);
    const hashBuf = await crypto.subtle.digest("SHA-256", plainBuf);
    const actualSha = Array.from(new Uint8Array(hashBuf)).map((b) => b.toString(16).padStart(2, "0")).join("");
    if (actualSha.toLowerCase() !== String(env.plaintextSha256 || "").toLowerCase()) {
      throw new Error("SHA-256 integrity mismatch!");
    }
    const payload = JSON.parse(new TextDecoder().decode(plainBuf));
    preview.textContent = JSON.stringify({
      verifiedSha256: actualSha,
      companyName: payload.companyName,
      schemaVersion: payload.schemaVersion,
      totalRecords: payload.totalRecords,
      counts: {
        categories: (payload.categories || []).length,
        locations: (payload.locations || []).length,
        warehouseStock: (payload.warehouseStock || []).length,
        products: (payload.products || []).length,
        suppliers: (payload.suppliers || []).length,
        customers: (payload.customers || []).length,
        vehicles: (payload.vehicles || []).length,
        financeAccounts: (payload.financeAccounts || []).length,
      },
      sampleProducts: (payload.products || []).slice(0, 5),
    }, null, 2);
  } catch (err) {
    preview.textContent = `Decryption failed: ${err.message || err}`;
  }
}

// --- EVENT WIRING ---
initThemeToggle();
initSelectors();
bindTabsAndAuthPanes();

el("signInGoogleBtn").addEventListener("click", async () => {
  if (!auth) return showToast("Enter Firebase Web App config first.", true);
  try {
    clearWebPinSession();
    await signInWithPopup(auth, new GoogleAuthProvider());
  } catch (err) {
    el("authStatus").textContent = err.message || "Google sign-in failed.";
  }
});

el("authPane-email").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!auth) return showToast("Firebase not initialized.", true);
  try {
    clearWebPinSession();
    await signInWithEmailAndPassword(auth, el("emailInput").value.trim(), el("passwordInput").value);
  } catch (err) {
    el("authStatus").textContent = err.message || "Sign-in failed.";
  }
});

el("emailRegisterBtn").addEventListener("click", async () => {
  if (!auth) return showToast("Firebase not initialized.", true);
  try {
    const email = el("emailInput").value.trim();
    const pass = el("passwordInput").value;
    const displayName = el("emailDisplayName").value.trim() || email.split("@")[0];
    const cred = await createUserWithEmailAndPassword(auth, email, pass);
    await updateProfile(cred.user, { displayName });
    await ensureUserProfile(cred.user, displayName);
    showToast("Account registered! Create your company workspace next.");
  } catch (err) {
    el("authStatus").textContent = err.message || "Registration failed.";
  }
});

el("emailResetBtn").addEventListener("click", async () => {
  if (!auth) return showToast("Firebase not initialized.", true);
  const email = el("emailInput").value.trim();
  if (!email) return showToast("Enter your email address first.", true);
  try {
    await sendPasswordResetEmail(auth, email);
    showToast("Password reset link sent to your email.");
  } catch (err) {
    showToast(err.message || "Unable to send reset email.", true);
  }
});

el("pinToggleVisBtn")?.addEventListener("click", () => {
  const input = el("pinSecret");
  if (!input) return;
  const show = input.type === "password";
  input.type = show ? "text" : "password";
  el("pinToggleVisBtn").textContent = show ? "Hide" : "Show";
});

el("pinForgotBtn")?.addEventListener("click", () => {
  el("pinForgotBanner")?.classList.toggle("hidden");
});

let webCredentialLoginMode = "PIN";

function setWebCredentialLoginMode(mode) {
  webCredentialLoginMode = mode === "PASSWORD" ? "PASSWORD" : "PIN";
  const isPwd = webCredentialLoginMode === "PASSWORD";
  el("loginModePinBtn")?.classList.toggle("btn-primary", !isPwd);
  el("loginModePinBtn")?.classList.toggle("btn-ghost", isPwd);
  el("loginModePwdBtn")?.classList.toggle("btn-primary", isPwd);
  el("loginModePwdBtn")?.classList.toggle("btn-ghost", !isPwd);
  if (el("pinIdentifierLabel")) {
    el("pinIdentifierLabel").textContent = isPwd ? "Employee ID, Username, or Email" : "Employee ID";
  }
  if (el("pinEmployeeId")) {
    el("pinEmployeeId").placeholder = isPwd ? "STK-... / username / email" : "e.g. STK-482190";
  }
  if (el("pinSecretLabel")) {
    el("pinSecretLabel").textContent = isPwd ? "Individual Password" : "Individual PIN (4–8 digits)";
  }
  const secretInp = el("pinSecret");
  if (secretInp) {
    secretInp.value = "";
    secretInp.maxLength = isPwd ? 64 : 8;
    secretInp.inputMode = isPwd ? "text" : "numeric";
    secretInp.placeholder = isPwd ? "Enter individual password" : "4–8 digit PIN";
  }
  if (el("pinSignInBtn")) {
    el("pinSignInBtn").textContent = isPwd ? "Sign In with Password" : "Sign In with PIN";
  }
  el("pinAuthError")?.classList.add("hidden");
}

el("loginModePinBtn")?.addEventListener("click", () => setWebCredentialLoginMode("PIN"));
el("loginModePwdBtn")?.addEventListener("click", () => setWebCredentialLoginMode("PASSWORD"));

el("authPane-pin").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!auth) return showToast("Firebase not initialized.", true);
  const errBox = el("pinAuthError");
  const submitBtn = el("pinSignInBtn");
  errBox?.classList.add("hidden");
  const isPwd = webCredentialLoginMode === "PASSWORD";
  const rawId = el("pinEmployeeId").value.trim();
  const identifier = isPwd ? rawId : rawId.toUpperCase();
  const secret = el("pinSecret").value;
  if (!identifier) {
    if (errBox) {
      errBox.textContent = isPwd ? "Please enter your Employee ID, Username, or Email." : "Please enter your Employee ID.";
      errBox.classList.remove("hidden");
    }
    return;
  }
  if (!isPwd && !/^\d{4,8}$/.test(secret.trim())) {
    if (errBox) { errBox.textContent = "Individual PIN must be 4–8 numeric digits."; errBox.classList.remove("hidden"); }
    return;
  }
  if (isPwd && (secret.length < 6 || secret.length > 64)) {
    if (errBox) { errBox.textContent = "Password must be 6–64 characters."; errBox.classList.remove("hidden"); }
    return;
  }
  if (submitBtn) {
    submitBtn.disabled = true;
    submitBtn.textContent = "Signing In...";
  }
  try {
    const payload = isPwd
      ? { identifier, password: secret, authMode: "PASSWORD" }
      : { identifier, employeeId: identifier, pin: secret.trim(), authMode: "PIN" };
    const res = await fetch(`${getBillingApiBase()}/staffPinLogin`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
    const data = await res.json();
    if (!res.ok || !data.customToken) throw new Error(data.error || "Invalid credentials.");
    saveWebPinSession({
      uid: data.memberUid,
      companyId: data.companyId,
      employeeId: data.employeeId || identifier,
      role: data.role || "STAFF",
      expiresAtEpochMs: data.sessionExpiresAtEpochMs || (Date.now() + 12 * 3600 * 1000),
    });
    el("pinSecret").value = "";
    await signInWithCustomToken(auth, data.customToken);
    if (data.forcePinChange) {
      showToast("PIN change required. Please update your PIN in Company Profile -> Users & Role Security.");
    } else if (data.forcePasswordChange) {
      showToast("Password change required. Please update your password in Company Profile -> Users & Role Security.");
    }
  } catch (err) {
    const msg = err.message || "Authentication failed.";
    if (errBox) {
      errBox.textContent = msg;
      errBox.classList.remove("hidden");
    }
    el("authStatus").textContent = msg;
  } finally {
    if (submitBtn) {
      submitBtn.disabled = false;
      submitBtn.textContent = isPwd ? "Sign In with Password" : "Sign In with PIN";
    }
  }
});

el("authPane-config").addEventListener("submit", async (e) => {
  e.preventDefault();
  const cfg = {
    apiKey: el("cfgApiKey").value.trim(),
    authDomain: el("cfgAuthDomain").value.trim(),
    appId: el("cfgAppId").value.trim(),
  };
  localStorage.setItem(STORAGE_KEY, JSON.stringify(cfg));
  await tryInitFirebase(cfg);
  showToast("Firebase Web config saved.");
});

el("signOutBtn").addEventListener("click", async () => {
  await performWebLogout();
});

el("addUserSecurityBtn")?.addEventListener("click", () => openUserSecurityModal(null, "STAFF"));
el("createAdminBtn")?.addEventListener("click", () => openUserSecurityModal(null, "COMPANY_ADMIN"));
el("createOwnerBtn")?.addEventListener("click", () => openUserSecurityModal(null, "COMPANY_OWNER"));
el("createSupervisorBtn")?.addEventListener("click", () => openUserSecurityModal(null, "SUPERVISOR"));
el("createStaffBtn")?.addEventListener("click", () => openUserSecurityModal(null, "STAFF"));
el("changeOwnPinBtn")?.addEventListener("click", () => openChangeOwnPinModal());
el("changeOwnPasswordBtn")?.addEventListener("click", () => openChangeOwnPasswordModal());
el("usersSearchInput")?.addEventListener("input", renderUsersAndRoleSecurity);
el("usersStatusFilter")?.addEventListener("change", renderUsersAndRoleSecurity);
el("migrateEmployeeIdsBtn")?.addEventListener("click", async () => {
  if (!activeCompany || !isAdminUser()) return;
  try {
    const res = await callBillingFunction("manageMemberSecurity", {
      companyId: activeCompany.id,
      action: "MIGRATE_EMPLOYEE_IDS",
      payload: {},
    });
    showToast(res.migratedCount > 0 ? `Assigned unique STK IDs to ${res.migratedCount} legacy user(s).` : "All Employee IDs are already unique.");
  } catch (err) {
    showToast(err.message || "Unable to upgrade legacy Employee IDs.", true);
  }
});

el("companySelect").addEventListener("change", async (e) => {
  const found = companies.find((c) => c.id === e.target.value);
  if (found) await attachCompanyRealtime(found);
});

el("productSearch").addEventListener("input", renderInventory);
el("newWorkspaceTopBtn").addEventListener("click", openOnboardingModal);
el("openOnboardingEmptyBtn").addEventListener("click", openOnboardingModal);
el("createAnotherCompanyBtn").addEventListener("click", openOnboardingModal);
el("openAddProductBtn").addEventListener("click", () => openProductModal(null));
el("openAddLocationBtn").addEventListener("click", openLocationModal);
el("openStockAdjustBtn").addEventListener("click", openStockAdjustModal);
el("openNewSupplierBtn").addEventListener("click", openSupplierModal);
el("openNewPoBtn").addEventListener("click", openPurchaseOrderModal);
el("openNewCustomerBtn").addEventListener("click", openCustomerModal);
el("openNewSaleBtn").addEventListener("click", openSalesModal);

el("companySettingsForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!activeCompany || isWriteRestricted()) return;
  try {
    await updateDoc(doc(db, "companies", activeCompany.id), {
      name: el("setCompanyName").value.trim().slice(0, 100),
      industryType: el("setIndustry").value,
      countryCode: el("setCountry").value,
      regionCode: el("setRegion").value.trim().slice(0, 64),
      timeZoneId: el("setTimeZone").value.trim().slice(0, 64),
      currencyCode: el("setCurrency").value.trim().toUpperCase().slice(0, 6),
      taxRuleCode: el("setTaxRule").value.trim().toUpperCase().slice(0, 40),
      taxRatePercent: Math.max(0, Math.min(100, Number(el("setTaxRate").value) || 0)),
      vatNumber: el("setVatNumber").value.trim().slice(0, 40),
      dateFormat: el("setDateFormat").value.trim().slice(0, 24),
      languageCode: el("setLanguage").value,
      companyPhone: el("setPhone").value.trim().slice(0, 40),
      companyAddress: el("setAddress").value.trim().slice(0, 240),
      invoiceHeaderNote: el("setInvoiceHeader").value.trim().slice(0, 200),
      invoiceFooterNote: el("setInvoiceFooter").value.trim().slice(0, 200),
      updatedAt: serverTimestamp(),
    });
    await appendAudit("COMPANY_UPDATED", "Company", activeCompany.id, "Updated regional & business profile via Web Portal");
    showToast("Company configuration saved & synced.");
  } catch (err) {
    showToast(err.message || "Unable to update settings.", true);
  }
});

el("supportGrantForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!activeCompany || !isAdminUser()) return;
  try {
    const grantId = genId("grant");
    const now = Date.now();
    const hours = Math.min(72, Math.max(1, Number(el("grantHours").value) || 12));
    await setDoc(doc(db, `companies/${activeCompany.id}/supportGrants`, grantId), {
      companyId: activeCompany.id,
      supportAgentUid: el("grantAgentUid").value.trim().slice(0, 128),
      authorizedByUid: currentUser.uid,
      authorizedByName: currentUser.displayName || "Admin",
      reason: el("grantReason").value.trim().slice(0, 240),
      status: "ACTIVE",
      grantedAtEpochMs: now,
      expiresAtEpochMs: now + hours * 3600000,
      memberUids: getMemberUids(),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
    await updateDoc(doc(db, "companies", activeCompany.id), {
      activeSupportGrantId: grantId,
      updatedAt: serverTimestamp(),
    });
    el("supportGrantForm").reset();
    showToast("Time-bounded support grant created.");
  } catch (err) {
    showToast(err.message || "Failed to create grant.", true);
  }
});

el("customDomainForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!activeCompany || !isAdminUser()) return;
  try {
    const cleanHost = el("domainHostnameInput").value
      .trim()
      .toLowerCase()
      .replace(/^https?:\/\//, "")
      .replace(/\/.*$/, "");
    if (!/^[a-z0-9][a-z0-9.-]{2,118}[a-z0-9]$/.test(cleanHost) || !cleanHost.includes(".")) {
      return showToast("Enter a valid custom domain hostname (e.g. erp.yourcompany.com).", true);
    }
    const hostHash = await sha256HexClient(cleanHost);
    const tokHash = await sha256HexClient(`${activeCompany.id}:${cleanHost}`);
    const domId = `dom_${hostHash.slice(0, 12)}`;
    const verificationToken = `stockora-verify=${tokHash.slice(0, 24)}`;
    await setDoc(doc(db, `companies/${activeCompany.id}/customDomains`, domId), {
      companyId: activeCompany.id,
      hostname: cleanHost,
      verificationToken,
      verificationStatus: "PENDING_DNS",
      tlsStatus: "PENDING_PROVISION",
      cnameVerified: false,
      txtVerified: false,
      primaryDomain: true,
      redirectToPrimary: Boolean(el("domainRedirectPrimary").checked),
      configuredByUid: currentUser.uid,
      memberUids: getMemberUids(),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
    await appendAudit("CUSTOM_DOMAIN_ADDED", "CustomDomain", domId, `Added ${cleanHost} (pending DNS TXT & CNAME verification)`);
    el("domainHostnameInput").value = "";
    showToast(`Saved ${cleanHost}. Configure CNAME & TXT records, then click Verify DNS.`);
  } catch (err) {
    showToast(err.message || "Unable to save custom domain.", true);
  }
});

el("refreshSuperAdminMetricsBtn").addEventListener("click", async () => {
  await loadSuperAdminDirectory();
  showToast("Global Super Admin telemetry refreshed.");
});

el("exportProductsCsvBtn").addEventListener("click", () => {
  downloadCsv(
    `stockora-inventory-${activeCompany?.id || "export"}.csv`,
    ["SKU", "Barcode", "Name", "Category", "Unit", "Stock", "Reorder", "Cost", "Selling"],
    state.products.map((p) => [p.sku, p.barcode || "", p.name, p.categoryName || "", p.unitOfMeasure, p.stockQuantity, p.reorderLevel, p.costPrice, p.sellingPrice])
  );
});
el("exportSalesCsvBtn").addEventListener("click", () => {
  downloadCsv(
    `stockora-sales-${activeCompany?.id || "export"}.csv`,
    ["DocNumber", "DocType", "Customer", "Subtotal", "Tax", "GrandTotal", "Paid", "Status"],
    state.salesOrders.map((s) => [s.docNumber, s.docType, s.customerName, s.subtotal, s.vatAmount, s.grandTotal, s.paidAmount, s.paymentStatus])
  );
});
el("exportPurchasesCsvBtn").addEventListener("click", () => {
  downloadCsv(
    `stockora-purchases-${activeCompany?.id || "export"}.csv`,
    ["PONumber", "Status", "Supplier", "Subtotal", "Tax", "GrandTotal"],
    state.purchaseOrders.map((p) => [p.poNumber, p.status, p.supplierName, p.subtotal, p.vatAmount, p.grandTotal])
  );
});
el("exportMovementsCsvBtn").addEventListener("click", () => {
  downloadCsv(
    `stockora-stock-movements-${activeCompany?.id || "export"}.csv`,
    ["Ref", "Type", "SKU", "Product", "QtyIn", "QtyOut", "PrevStock", "NewStock", "Notes"],
    state.stockMovements.map((m) => [m.referenceNo || "", m.movementType, m.productSku, m.productName, m.qtyIn, m.qtyOut, m.previousStock, m.newStock, m.notes || ""])
  );
});

el("publicDecryptBackupBtn").addEventListener("click", () => decryptStkbkpFile("publicBackupFileInput", "publicBackupPassphrase", "publicBackupPreview"));
el("decryptBackupBtn").addEventListener("click", () => decryptStkbkpFile("backupFileInput", "backupPassphrase", "backupPreview"));

el("billPromoInput").addEventListener("input", () => renderBillingTab());
el("checkRenewalsBtn").addEventListener("click", async () => {
  if (!activeCompany) return;
  try {
    const res = await callBillingFunction("checkSubscriptionRenewals", { companyId: activeCompany.id });
    showToast(res.reminded ? `Renewal reminder logged (${res.daysRemaining}d remaining).` : (res.reason || "No upcoming renewal action needed."));
  } catch (err) {
    showToast(err.message || "Unable to check renewal reminders.", true);
  }
});
el("cancelAutoRenewWebBtn").addEventListener("click", async () => {
  if (!activeCompany || !isAdminUser()) return;
  try {
    await updateDoc(doc(db, `companies/${activeCompany.id}/subscriptions`, "current"), {
      autoRenew: false,
      updatedAt: serverTimestamp(),
    });
    showToast("Auto-renewal paused.");
  } catch (err) {
    showToast(err.message || "Unable to pause auto-renewal.", true);
  }
});

el("saCountryPricingForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!isSuperAdminUser) return;
  try {
    const cc = el("saPricingCountry").value.toUpperCase();
    const promoCode = el("saPromoCode").value.trim().toUpperCase();
    const promoPct = Number(el("saPromoPct").value || 0);
    const entry = {
      currencyCode: el("saPricingCurrency").value.trim().toUpperCase().slice(0, 6),
      trialDays: Math.min(90, Math.max(1, Number(el("saTrialDays").value || 30))),
      gracePeriodDays: Math.min(60, Math.max(0, Number(el("saGraceDays").value || 7))),
      reminderDaysBefore: Math.min(30, Math.max(1, Number(el("saReminderDays").value || 7))),
      recurringEnabled: el("saRecurringEnabled").value !== "false",
      plans: {
        MONTHLY: Math.max(0, Number(el("saPriceMonthly").value || 0)),
        YEARLY: Math.max(0, Number(el("saPriceYearly").value || 0)),
        FIVE_YEAR: Math.max(0, Number(el("saPrice5Y").value || 0)),
        SEVEN_YEAR: Math.max(0, Number(el("saPrice7Y").value || 0)),
        LIFETIME: Math.max(0, Number(el("saPriceLifetime").value || 0)),
      },
      promos: promoCode ? [{ code: promoCode, discountPercent: Math.min(90, Math.max(0, promoPct)), active: true }] : [],
    };
    const nextCountries = { ...(platformConfig.billingCatalog?.countries || {}), [cc]: entry };
    await setDoc(doc(db, "platformConfig", "billingCatalog"), {
      defaultCountryCode: "AE",
      countries: nextCountries,
      updatedAt: serverTimestamp(),
    }, { merge: true });
    await loadPlatformBillingConfig();
    showToast(`Dynamic pricing catalog saved for ${cc} (${entry.currencyCode}).`);
  } catch (err) {
    showToast(err.message || "Failed to save country pricing.", true);
  }
});

el("saTaxRuleForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!isSuperAdminUser) return;
  try {
    const cc = el("saTaxCountry").value.toUpperCase();
    let components = [];
    const compRaw = el("saTaxComponents").value.trim();
    if (compRaw) components = JSON.parse(compRaw);
    const rule = {
      taxRuleCode: el("saTaxCode").value.trim().toUpperCase().slice(0, 40),
      taxLabel: el("saTaxLabel").value.trim().slice(0, 64),
      ratePercent: Math.min(100, Math.max(0, Number(el("saTaxRate").value || 0))),
      taxInclusive: el("saTaxInclusive").value !== "false",
      components,
    };
    const nextCountries = { ...(platformConfig.taxRules?.countries || {}), [cc]: rule };
    await setDoc(doc(db, "platformConfig", "taxRules"), {
      countries: nextCountries,
      updatedAt: serverTimestamp(),
    }, { merge: true });
    await loadPlatformBillingConfig();
    showToast(`Tax rule ${rule.taxRuleCode} saved for ${cc}.`);
  } catch (err) {
    showToast(err.message || "Failed to save tax rule (check Components JSON).", true);
  }
});

el("saGatewaysForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!isSuperAdminUser) return;
  try {
    const providers = el("saEnabledGateways").value.split(",").map((x) => x.trim().toUpperCase()).filter(Boolean);
    const billingApiBaseUrl = el("saBillingApiUrl").value.trim().replace(/\/+$/, "");
    await setDoc(doc(db, "platformConfig", "paymentGateways"), {
      enabledProviders: providers.length ? providers : ["STRIPE", "RAZORPAY", "PAYPAL"],
      billingApiBaseUrl,
      updatedAt: serverTimestamp(),
    }, { merge: true });
    await loadPlatformBillingConfig();
    showToast("Payment gateways configuration updated.");
  } catch (err) {
    showToast(err.message || "Failed to save payment gateway config.", true);
  }
});

async function verifyActiveCustomDomainHost() {
  const host = (window.location.hostname || "").toLowerCase();
  const isBuiltinHost =
    !host ||
    host === "localhost" ||
    host === "127.0.0.1" ||
    /\.(web\.app|firebaseapp\.com|run\.app)$/.test(host);
  if (isBuiltinHost) return true;
  if (window.location.protocol === "http:") {
    window.location.replace(`https://${window.location.host}${window.location.pathname}${window.location.search}`);
    return false;
  }
  try {
    const res = await fetch(`${getBillingApiBase()}/resolveTenantByDomain?hostname=${encodeURIComponent(host)}`);
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data.resolved) {
      el("customDomainLockBanner").classList.remove("hidden");
      el("customDomainLockMsg").textContent = data.error || `Unverified custom domain '${host}' is locked until DNS & SSL verification completes.`;
      el("authPortalMain").classList.add("hidden");
      el("appPortalShell").classList.add("hidden");
      return false;
    }
    resolvedCustomDomainTenant = data;
    if (data.languageCode) applyLanguage(data.languageCode, false);
    if (data.companyName) {
      document.title = `${data.companyName} — STOCKORA SaaS Portal`;
      el("portalBrandName").textContent = data.companyName;
      el("portalBrandBadge").textContent = data.companyName.trim().slice(0, 1).toUpperCase() || "S";
      if (data.tagline) el("portalBrandSub").textContent = data.tagline;
    }
    if (/^#[0-9a-fA-F]{6}$/.test(String(data.primaryColorHex || ""))) {
      document.documentElement.style.setProperty("--indigo", data.primaryColorHex);
    }
    return true;
  } catch (_) {
    el("customDomainLockBanner").classList.remove("hidden");
    el("customDomainLockMsg").textContent = `Unable to verify custom domain '${host}'. Portal locked for security.`;
    el("authPortalMain").classList.add("hidden");
    el("appPortalShell").classList.add("hidden");
    return false;
  }
}

function resetIdleSessionGuard() {
  clearTimeout(idleSessionTimer);
  if (!currentUser || !auth) return;
  idleSessionTimer = setTimeout(async () => {
    try {
      await signOut(auth);
      showToast("Session timed out due to inactivity. Please sign in again.");
    } catch (_) {}
  }, SESSION_IDLE_MS);
}

["click", "keydown", "pointermove"].forEach((evt) => {
  window.addEventListener(evt, resetIdleSessionGuard, { passive: true });
});

(async () => {
  if (!(await verifyActiveCustomDomainHost())) return;
  try {
    const hostingRes = await fetch("/__/firebase/init.json");
    if (hostingRes.ok) {
      const cfg = await hostingRes.json();
      if (await tryInitFirebase(cfg)) return;
    }
  } catch (_) {}
  const saved = localStorage.getItem(STORAGE_KEY);
  if (saved) {
    try {
      if (await tryInitFirebase(JSON.parse(saved))) return;
    } catch (_) {}
  }
  el("firebaseConnPill").textContent = "Setup Needed";
  el("firebaseConnPill").className = "pill pill-warning";
  el("authStatus").textContent = "Hosted auto-init unavailable here. Open 'Connection Setup' tab to paste your Firebase Web App config.";
})();

