import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signOut,
  onAuthStateChanged,
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import {
  getFirestore,
  collection,
  doc,
  getDoc,
  getDocs,
  query,
  where,
  updateDoc,
  serverTimestamp,
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";

const PROJECT_ID = "gen-lang-client-0012111168";
const DATABASE_ID = "ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500";
const STORAGE_KEY = "stockora_web_firebase_cfg";
const THEME_KEY = "stockora_web_theme";

const LANGUAGES = [
  { code: "en", label: "English", rtl: false },
  { code: "ar", label: "العربية (Arabic)", rtl: true },
  { code: "ta", label: "தமிழ் (Tamil)", rtl: false },
  { code: "ml", label: "മലയാളം (Malayalam)", rtl: false },
  { code: "hi", label: "हिन्दी (Hindi)", rtl: false },
  { code: "ur", label: "اردو (Urdu)", rtl: true },
  { code: "ps", label: "پښتو (Pashto)", rtl: true },
  { code: "bn", label: "বাংলা (Bengali)", rtl: false },
  { code: "fr", label: "Français", rtl: false },
  { code: "es", label: "Español", rtl: false },
  { code: "de", label: "Deutsch", rtl: false },
  { code: "zh", label: "中文 (Chinese)", rtl: false },
  { code: "ru", label: "Русский", rtl: false },
  { code: "ja", label: "日本語", rtl: false },
  { code: "pt", label: "Português", rtl: false },
  { code: "id", label: "Bahasa Indonesia", rtl: false },
  { code: "si", label: "සිංහල (Sinhala)", rtl: false },
  { code: "ne", label: "नेपाली (Nepali)", rtl: false },
  { code: "fil", label: "Filipino", rtl: false },
  { code: "tr", label: "Türkçe", rtl: false },
  { code: "fa", label: "فارسی (Persian)", rtl: true },
];

const I18N = {
  en: {
    tagline: "One Platform. Every Business. Complete Control.",
    nav_overview: "Overview",
    nav_inventory: "Inventory & Warehouses",
    nav_operations: "Purchases, Sales & Transfers",
    nav_devices: "Devices & Sync",
    nav_security: "Support & Domains",
    nav_backup: "Backup Decrypt",
  },
  ar: {
    tagline: "منصة واحدة. لكل الأعمال. تحكم كامل.",
    nav_overview: "نظرة عامة",
    nav_inventory: "المخزون والمستودعات",
    nav_operations: "المشتريات والمبيعات والتحويلات",
    nav_devices: "الأجهزة والمزامنة",
    nav_security: "الدعم والنطاقات",
    nav_backup: "فك تشفير النسخ",
  },
  ta: {
    tagline: "ஒரே தளம். அனைத்து வணிகமும். முழு கட்டுப்பாடு.",
    nav_overview: "மேலோட்டம்",
    nav_inventory: "சரக்கு & கிடங்குகள்",
    nav_operations: "கொள்முதல், விற்பனை & மாற்றம்",
    nav_devices: "சாதனங்கள் & ஒத்திசைவு",
    nav_security: "ஆதரவு & டொமைன்கள்",
    nav_backup: "காப்பு மறைகுறியீடு",
  },
  ja: {
    tagline: "ひとつのプラットフォーム。すべてのビジネスを完全に管理。",
    nav_overview: "概要",
    nav_inventory: "在庫と倉庫",
    nav_operations: "購買・販売・移動",
    nav_devices: "デバイスと同期",
    nav_security: "サポートとドメイン",
    nav_backup: "バックアップ復号",
  },
};

let firebaseApp = null;
let auth = null;
let db = null;
let currentUser = null;
let isSuperAdminUser = false;
let companies = [];
let activeCompany = null;
let cachedProducts = [];

const UAE_LAUNCH_PLANS = [
  { code: "TRIAL_30D", name: "30-Day Free Trial", priceAed: 0, billing: "Eligible new customers only • 30 days • No auto-charge" },
  { code: "MONTHLY", name: "Monthly", priceAed: 9, billing: "AED 9 / month • Recurring renewal" },
  { code: "YEARLY", name: "Yearly", priceAed: 79, billing: "AED 79 / year • Recurring renewal" },
  { code: "FIVE_YEAR", name: "5 Years", priceAed: 249, billing: "AED 249 one-time • No recurring renewal" },
  { code: "SEVEN_YEAR", name: "7 Years", priceAed: 349, billing: "AED 349 one-time • No recurring renewal" },
  { code: "LIFETIME", name: "Lifetime", priceAed: 499, billing: "AED 499 one-time • Never expires • No recurring renewal" },
];

const CORE_LAUNCH_FEATURES = [
  "Manual Stock Entry",
  "QR Code Scanning",
  "Inventory Management",
  "Sales & Purchase Management",
  "Customer Management",
  "Business Reports",
];

const el = (id) => document.getElementById(id);

function initThemeToggle() {
  const saved = localStorage.getItem(THEME_KEY) || "light";
  applyTheme(saved === "dark");
  el("themeToggleBtn").addEventListener("click", () => {
    const nextDark = !document.body.classList.contains("dark-theme");
    localStorage.setItem(THEME_KEY, nextDark ? "dark" : "light");
    applyTheme(nextDark);
  });
}

function applyTheme(dark) {
  document.body.classList.toggle("dark-theme", dark);
  el("themeToggleBtn").textContent = dark ? "Light Surface" : "Charcoal Dark";
}

function initLanguageSelector() {
  const select = el("languageSelect");
  LANGUAGES.forEach((l) => {
    const opt = document.createElement("option");
    opt.value = l.code;
    opt.textContent = l.label;
    select.appendChild(opt);
  });
  select.addEventListener("change", () => applyLanguage(select.value));
}

function applyLanguage(code) {
  const lang = LANGUAGES.find((l) => l.code === code) || LANGUAGES[0];
  document.documentElement.lang = lang.code;
  document.documentElement.dir = lang.rtl ? "rtl" : "ltr";
  const dict = I18N[lang.code] || I18N.en;
  document.querySelectorAll("[data-i18n]").forEach((node) => {
    const key = node.getAttribute("data-i18n");
    if (dict[key]) node.textContent = dict[key];
  });
}

function bindTabs() {
  document.querySelectorAll(".tab").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".tab").forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      const target = btn.getAttribute("data-tab");
      document.querySelectorAll(".tab-panel").forEach((p) => {
        if (p.id === `tab-${target}`) p.classList.remove("hidden");
        else if (p.id !== "tab-backup" || target !== "backup") p.classList.add("hidden");
      });
    });
  });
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
  el("authStatus").textContent = "Connected to STOCKORA Firebase Auth & Enterprise Firestore.";

  onAuthStateChanged(auth, async (user) => {
    currentUser = user;
    if (!user) {
      el("signInBtn").classList.remove("hidden");
      el("signOutBtn").classList.add("hidden");
      el("portalNav").classList.add("hidden");
      el("tenantSwitcherWrap").classList.add("hidden");
      el("readonlyBanner").classList.add("hidden");
      return;
    }
    el("signInBtn").classList.add("hidden");
    el("signOutBtn").classList.remove("hidden");
    el("portalNav").classList.remove("hidden");
    el("configSection").classList.add("hidden");

    const tokenRes = await user.getIdTokenResult();
    const adminDoc = await getDoc(doc(db, "admins", user.uid)).catch(() => null);
    isSuperAdminUser = Boolean(tokenRes.claims.superAdmin || (adminDoc && adminDoc.exists()));
    if (isSuperAdminUser) {
      el("superAdminTabBtn").classList.remove("hidden");
    }
    await loadTenantWorkspaces();
  });
  return true;
}

async function loadTenantWorkspaces() {
  if (!currentUser || !db) return;
  const q = query(collection(db, "companies"), where("memberUids", "array-contains", currentUser.uid));
  const snap = await getDocs(q);
  companies = snap.docs.map((d) => ({ id: d.id, ...d.data() }));

  const sel = el("companySelect");
  sel.innerHTML = "";
  companies.forEach((c) => {
    const opt = document.createElement("option");
    opt.value = c.id;
    opt.textContent = `${c.name} (${c.industryType || "WORKSPACE"})`;
    sel.appendChild(opt);
  });

  if (companies.length > 0) {
    el("tenantSwitcherWrap").classList.remove("hidden");
    activeCompany = companies[0];
    await loadCompanyData(activeCompany);
  }
  if (isSuperAdminUser) {
    await loadSuperAdminDirectory();
  }
}

async function loadCompanyData(company) {
  if (!company || !db || !currentUser) return;
  activeCompany = company;
  el("companyTitle").textContent = company.name;
  el("companyMeta").textContent = `${company.industryType} • ${company.currencyCode} • VAT ${company.taxRatePercent}%`;
  el("statusBadge").textContent = company.status || "ACTIVE";

  if (["EXPIRED", "SUSPENDED", "CANCELLED"].includes(company.status)) {
    el("readonlyBanner").classList.remove("hidden");
    el("readonlyBannerMsg").textContent = `Workspace status is ${company.status}. Existing data is preserved in read-only mode.`;
  } else {
    el("readonlyBanner").classList.add("hidden");
  }

  const memberSnap = await getDoc(doc(db, `companies/${company.id}/members`, currentUser.uid)).catch(() => null);
  const role = memberSnap && memberSnap.exists() ? memberSnap.data().role : (company.ownerId === currentUser.uid ? "COMPANY_OWNER" : "MEMBER");
  el("roleBadge").textContent = role;

  const modsWrap = el("modulesList");
  modsWrap.innerHTML = "";
  (company.enabledModules || []).forEach((m) => {
    const chip = document.createElement("span");
    chip.className = "chip";
    chip.textContent = m;
    modsWrap.appendChild(chip);
  });

  const subQ = (sub) =>
    getDocs(query(collection(db, `companies/${company.id}/${sub}`), where("memberUids", "array-contains", currentUser.uid)))
      .then((s) => s.docs.map((d) => ({ id: d.id, ...d.data() })))
      .catch(() => []);

  const [products, warehouseStock, stockMovements, sales, pos, customers, deliveries, devices, grants, domains, announcements, subscriptions, subInvoices] = await Promise.all([
    subQ("products"),
    subQ("warehouseStock"),
    subQ("stockMovements"),
    subQ("salesOrders"),
    subQ("purchaseOrders"),
    subQ("customers"),
    subQ("deliveries"),
    subQ("devices"),
    subQ("supportGrants"),
    subQ("customDomains"),
    subQ("announcements"),
    subQ("subscriptions"),
    subQ("subscriptionInvoices"),
  ]);

  cachedProducts = products;
  const stockValuation = products.reduce(
    (sum, p) => sum + Number(p.stockQuantity || 0) * Number(p.costPrice || 0),
    0
  );
  el("kpiProducts").textContent = String(products.length);
  el("kpiValuation").textContent = `${company.currencyCode || "AED"} ${stockValuation.toFixed(2)}`;
  el("kpiLowStock").textContent = String(
    products.filter((p) => Number(p.stockQuantity || 0) <= Math.max(Number(p.reorderLevel || 0), Number(p.minStock || 0))).length
  );
  el("kpiWarehouseBalances").textContent = String(warehouseStock.length);
  el("kpiSales").textContent = String(sales.length);
  el("kpiPurchases").textContent = String(pos.length);
  el("kpiCustomers").textContent = String(customers.length);
  el("kpiDeliveries").textContent = String(deliveries.filter((d) => !["DELIVERED", "CANCELLED"].includes(d.status)).length);

  renderUaeSubscriptionSection(company, subscriptions[0] || null, subInvoices);
  renderProducts(products);
  renderWarehouseStock(warehouseStock);
  renderSalesAndPurchases(sales, pos, stockMovements);
  renderDevices(devices);
  renderSecurity(grants, domains, announcements);
}

function formatExpiryLabel(planCode, expiryEpochMs, lifetimeAccess) {
  if (lifetimeAccess || planCode === "LIFETIME") return "Never Expires (Lifetime Access)";
  if (!expiryEpochMs || Number(expiryEpochMs) <= 0) return "No active expiry date";
  return new Date(Number(expiryEpochMs)).toLocaleDateString("en-AE", {
    year: "numeric",
    month: "short",
    day: "numeric",
  });
}

function renderUaeSubscriptionSection(company, currentSub, invoices) {
  const cycle = (currentSub?.billingCycle || company.billingCycle || (company.subscriptionPlan === "FREE_TRIAL" ? "TRIAL_30D" : "MONTHLY")).toUpperCase();
  const planSpec = UAE_LAUNCH_PLANS.find((p) => p.code === cycle) || UAE_LAUNCH_PLANS[1];
  const isLifetime = Boolean(company.lifetimeAccess || currentSub?.lifetimeAccess || cycle === "LIFETIME");
  const expiryEpochMs = Number(currentSub?.expiryEpochMs || company.subscriptionExpiresAtEpochMs || 0);
  const expiryText = formatExpiryLabel(cycle, expiryEpochMs, isLifetime);

  el("planBadge").textContent = `${planSpec.name} • AED ${planSpec.priceAed}`;
  const billingMode = isLifetime
    ? "One-time payment • No recurring renewal • Lifetime access"
    : ["FIVE_YEAR", "SEVEN_YEAR"].includes(cycle)
      ? "One-time payment • No recurring renewal"
      : cycle === "TRIAL_30D"
        ? "30-day free trial for eligible new customers"
        : currentSub?.autoRenew === false
          ? "Auto-renewal paused"
          : "Recurring renewal";
  el("subscriptionSummary").innerHTML = `
    <div><strong>Plan:</strong> ${escapeHtml(planSpec.name)} (AED ${planSpec.priceAed})</div>
    <div><strong>Billing:</strong> ${escapeHtml(billingMode)}</div>
    <div><strong>Expiry:</strong> ${escapeHtml(expiryText)}</div>`;

  const featuresWrap = el("coreFeaturesList");
  featuresWrap.innerHTML = "";
  CORE_LAUNCH_FEATURES.forEach((f) => {
    const chip = document.createElement("span");
    chip.className = "chip";
    chip.textContent = `✓ ${f}`;
    featuresWrap.appendChild(chip);
  });

  const pricingUl = el("uaePricingList");
  pricingUl.innerHTML = "";
  UAE_LAUNCH_PLANS.forEach((p) => {
    const li = document.createElement("li");
    const isActive = p.code === cycle;
    li.innerHTML = `<strong>${escapeHtml(p.name)} — AED ${p.priceAed}</strong>${isActive ? ' <span class="pill pill-lemon">CURRENT</span>' : ""}<div class="muted">${escapeHtml(p.billing)}</div>`;
    pricingUl.appendChild(li);
  });

  const invBody = el("subscriptionInvoicesTbody");
  invBody.innerHTML = "";
  if (!invoices || invoices.length === 0) {
    invBody.innerHTML = `<tr><td colspan="6" class="muted">No verified subscription invoices recorded yet.</td></tr>`;
    return;
  }
  invoices.forEach((inv) => {
    const tr = document.createElement("tr");
    const invLifetime = Boolean(inv.lifetimeAccess || inv.billingCycle === "LIFETIME");
    const invExpiry = formatExpiryLabel(inv.billingCycle, inv.periodExpiryEpochMs || inv.expiryEpochMs, invLifetime);
    const isOneTime = inv.paymentType ? inv.paymentType !== "RECURRING" : Boolean(inv.oneTimePayment);
    const billingTxt = isOneTime ? "One-time (No renewal)" : "Recurring";
    tr.innerHTML = `
      <td><code>${escapeHtml(inv.invoiceNumber || inv.id)}</code></td>
      <td>${escapeHtml(inv.planTitle || inv.planDisplayName || inv.billingCycle)}</td>
      <td>${escapeHtml(billingTxt)}</td>
      <td>${escapeHtml(inv.currencyCode || "AED")} ${Number(inv.totalAed || 0).toFixed(2)}</td>
      <td>${escapeHtml(invExpiry)}</td>
      <td><span class="pill pill-lavender">${escapeHtml(inv.verificationStatus || inv.paymentStatus || "VERIFIED")}</span></td>`;
    invBody.appendChild(tr);
  });
}

function renderProducts(list) {
  const tbody = el("productsTbody");
  tbody.innerHTML = "";
  list.slice(0, 120).forEach((p) => {
    const tr = document.createElement("tr");
    const catLabel = p.subcategoryName ? `${p.categoryName || "-"} › ${p.subcategoryName}` : (p.categoryName || "-");
    const skuCell = p.barcode ? `<code>${escapeHtml(p.sku)}</code><br/><small class="muted">${escapeHtml(p.barcode)}</small>` : `<code>${escapeHtml(p.sku)}</code>`;
    tr.innerHTML = `
      <td>${skuCell}</td>
      <td>${escapeHtml(p.name)}</td>
      <td>${escapeHtml(catLabel)}</td>
      <td><strong>${p.stockQuantity ?? 0}</strong> ${escapeHtml(p.unitOfMeasure || "")}</td>
      <td>${p.reorderLevel ?? 0}</td>
      <td>${Number(p.costPrice || 0).toFixed(2)}</td>
      <td>${Number(p.sellingPrice || 0).toFixed(2)}</td>`;
    tbody.appendChild(tr);
  });
}

function renderWarehouseStock(balances) {
  const tbody = el("warehouseStockTbody");
  tbody.innerHTML = "";
  balances.slice(0, 120).forEach((w) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td>${escapeHtml(w.locationName || w.locationCode || w.locationId)}</td>
      <td><code>${escapeHtml(w.productSku)}</code></td>
      <td>${escapeHtml(w.productName)}</td>
      <td><strong>${w.quantity ?? 0}</strong></td>`;
    tbody.appendChild(tr);
  });
}

function renderSalesAndPurchases(sales, pos, movements) {
  const sBody = el("salesTbody");
  sBody.innerHTML = "";
  sales.slice(0, 30).forEach((s) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `<td>${escapeHtml(s.docNumber)}</td><td>${escapeHtml(s.customerName)}</td><td>${escapeHtml(s.docType)}</td><td>${Number(s.grandTotal || 0).toFixed(2)}</td>`;
    sBody.appendChild(tr);
  });
  const pBody = el("poTbody");
  pBody.innerHTML = "";
  pos.slice(0, 30).forEach((p) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `<td>${escapeHtml(p.poNumber)}</td><td>${escapeHtml(p.supplierName)}</td><td>${escapeHtml(p.status)}</td><td>${Number(p.grandTotal || 0).toFixed(2)}</td>`;
    pBody.appendChild(tr);
  });
  const mBody = el("movementsTbody");
  mBody.innerHTML = "";
  movements.slice(0, 40).forEach((m) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td><code>${escapeHtml(m.referenceNo || "-")}</code></td>
      <td>${escapeHtml(m.movementType)}</td>
      <td>${escapeHtml(m.productName || m.productSku)}</td>
      <td>+${m.qtyIn ?? 0} / -${m.qtyOut ?? 0}</td>
      <td>${escapeHtml(m.notes || "-")}</td>`;
    mBody.appendChild(tr);
  });
}

function renderDevices(devices) {
  const tbody = el("devicesTbody");
  tbody.innerHTML = "";
  devices.forEach((d) => {
    const tr = document.createElement("tr");
    const lastSync = d.lastSyncEpochMs ? new Date(d.lastSyncEpochMs).toLocaleString() : "-";
    tr.innerHTML = `
      <td>${escapeHtml(d.deviceName)}</td>
      <td>${escapeHtml(d.assignedUserName)}</td>
      <td>${escapeHtml(d.osVersion)} / v${escapeHtml(d.appVersion)}</td>
      <td><span class="pill ${d.approvalStatus === "REVOKED" ? "pill-lemon" : "pill-lavender"}">${escapeHtml(d.approvalStatus)}</span></td>
      <td>${d.pendingQueueCount || 0} pending / ${d.failedQueueCount || 0} err</td>
      <td>${escapeHtml(lastSync)}</td>`;
    tbody.appendChild(tr);
  });
}

function renderSecurity(grants, domains, announcements) {
  const gList = el("grantsList");
  gList.innerHTML = grants.length ? "" : "<li>No support access grants issued.</li>";
  grants.forEach((g) => {
    const li = document.createElement("li");
    li.textContent = `${g.status} • Agent ${g.supportAgentUid} • Reason: ${g.reason} • Expires: ${new Date(g.expiresAtEpochMs).toLocaleString()}`;
    gList.appendChild(li);
  });

  const dList = el("domainsList");
  dList.innerHTML = domains.length ? "" : "<li>No custom domains configured.</li>";
  domains.forEach((d) => {
    const li = document.createElement("li");
    li.innerHTML = `<strong>${escapeHtml(d.hostname)}</strong> — ${escapeHtml(d.verificationStatus)}<br/><code>TXT: ${escapeHtml(d.verificationToken)}</code>`;
    dList.appendChild(li);
  });

  const aList = el("announcementsList");
  aList.innerHTML = announcements.length ? "" : "<li>No workspace announcements yet.</li>";
  announcements.slice(0, 10).forEach((a) => {
    const li = document.createElement("li");
    li.innerHTML = `<strong>[${escapeHtml(a.priority)}] ${escapeHtml(a.title)}</strong><div>${escapeHtml(a.body)}</div>`;
    aList.appendChild(li);
  });
}

async function loadSuperAdminDirectory() {
  if (!db) return;
  const snap = await getDocs(collection(db, "companies")).catch(() => null);
  if (!snap) return;
  const tbody = el("superAdminCompaniesTbody");
  tbody.innerHTML = "";
  snap.docs.forEach((d) => {
    const c = d.data();
    const tr = document.createElement("tr");
    const nextStatus = c.status === "ACTIVE" ? "SUSPENDED" : "ACTIVE";
    tr.innerHTML = `
      <td><code>${escapeHtml(d.id)}</code></td>
      <td>${escapeHtml(c.name)}</td>
      <td>${escapeHtml(c.industryType)}</td>
      <td>${escapeHtml(c.status)}</td>
      <td><button class="btn btn-ghost sa-toggle" data-id="${escapeHtml(d.id)}" data-next="${nextStatus}">Set ${nextStatus}</button></td>`;
    tbody.appendChild(tr);
  });
  tbody.querySelectorAll(".sa-toggle").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const id = btn.getAttribute("data-id");
      const next = btn.getAttribute("data-next");
      await updateDoc(doc(db, "companies", id), { status: next, updatedAt: serverTimestamp() });
      await loadSuperAdminDirectory();
    });
  });
}

async function decryptStkbkpFile() {
  const file = el("backupFileInput").files?.[0];
  const passphrase = el("backupPassphrase").value.trim();
  const preview = el("backupPreview");
  preview.classList.remove("hidden");

  if (!file || !passphrase) {
    preview.textContent = "Select a .stkbkp file and enter the backup passphrase.";
    return;
  }
  try {
    const rawText = await file.text();
    const env = JSON.parse(rawText);
    if (env.format !== "STOCKORA_BKP_V1") {
      throw new Error(`Unsupported format: ${env.format}`);
    }
    const b64ToBytes = (b64) => Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
    const salt = b64ToBytes(env.saltBase64);
    const iv = b64ToBytes(env.ivBase64);
    const ciphertext = b64ToBytes(env.ciphertextBase64);

    const enc = new TextEncoder();
    const baseKey = await crypto.subtle.importKey("raw", enc.encode(passphrase), "PBKDF2", false, ["deriveKey"]);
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
    preview.textContent = JSON.stringify(
      {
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
      },
      null,
      2
    );
  } catch (err) {
    preview.textContent = `Decryption failed: ${err.message || err}`;
  }
}

function escapeHtml(val) {
  return String(val ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

initThemeToggle();
initLanguageSelector();
bindTabs();

el("signInBtn").addEventListener("click", async () => {
  if (!auth) {
    el("configSection").classList.remove("hidden");
    el("authStatus").textContent = "Configure your Firebase Web API Key and Web App ID first.";
    return;
  }
  await signInWithPopup(auth, new GoogleAuthProvider());
});

el("signOutBtn").addEventListener("click", async () => {
  if (auth) await signOut(auth);
});

el("companySelect").addEventListener("change", async (e) => {
  const found = companies.find((c) => c.id === e.target.value);
  if (found) await loadCompanyData(found);
});

el("productSearch").addEventListener("input", (e) => {
  const q = e.target.value.trim().toLowerCase();
  renderProducts(
    cachedProducts.filter(
      (p) =>
        (p.name || "").toLowerCase().includes(q) ||
        (p.sku || "").toLowerCase().includes(q) ||
        (p.barcode || "").toLowerCase().includes(q)
    )
  );
});

el("toggleConfigBtn").addEventListener("click", () => el("configSection").classList.add("hidden"));
el("decryptBackupBtn").addEventListener("click", decryptStkbkpFile);

el("firebaseConfigForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const cfg = {
    apiKey: el("cfgApiKey").value.trim(),
    authDomain: el("cfgAuthDomain").value.trim(),
    appId: el("cfgAppId").value.trim(),
  };
  localStorage.setItem(STORAGE_KEY, JSON.stringify(cfg));
  await tryInitFirebase(cfg);
});

(async () => {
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
      await tryInitFirebase(JSON.parse(saved));
    } catch (_) {}
  }
})();
