# STOCKORA Responsive SaaS Web Portal Architecture (`/web/`)

The domain models (`SaasModels.kt`, `V4SaasModels.kt`), Firestore schema (`firebase-blueprint.json`), and rules (`firestore.rules`) are platform-independent so Android, `/web/`, and a future iOS client share the exact same multi-tenant database and security rules.

## 1. Web Portal (`/web/index.html`, `/web/styles.css`, `/web/app.js`)
- **Authentication:** Google Sign-In via Firebase Web SDK (`signInWithPopup` + `GoogleAuthProvider`) targeting project `gen-lang-client-0012111168` and named Enterprise Firestore database `ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500`.
- **Auto-Connect & Custom Config:** Automatically reads `/__/firebase/init.json` when hosted on Firebase Hosting, or prompts once for Firebase Web API Key + Web App ID (persisted only in browser `localStorage`, never hardcoded in source).
- **21 Languages + RTL:** Language switcher supports all 21 STOCKORA languages with automatic `dir="rtl"` for Arabic, Urdu, Pashto, and Persian.
- **Multi-Tenant Views:**
  - **Overview:** KPI cards (Products, Low Stock Alerts, Sales Documents, Purchase Orders, Customers, Active Deliveries), enabled SaaS modules, workspace announcements, and non-destructive Read-Only banner when `EXPIRED`/`SUSPENDED`/`CANCELLED`.
  - **Inventory & Operations:** Searchable SKU catalog and recent Sales/Purchase ledgers.
  - **Devices & Sync:** Real-time visibility into registered company devices, OS/App versions, pending/failed queue counts, and `REVOKED` status.
  - **Support & Domains:** Lists time-bounded Super Admin support access grants and custom domain DNS `TXT` verification tokens.
  - **Client-Side `.stkbkp` Inspector:** Uses browser **WebCrypto** (`PBKDF2WithHmacSHA256` 65,536 iterations + `AES-256-GCM` + `SHA-256` verification) matching Android `EncryptedBackupManager.kt` so admins can inspect encrypted backups offline without sending passphrases over the network.
  - **Super Admin Registry Tab:** Available only to verified `superAdmin` accounts (`admins/{uid}` or custom claim) for tenant status/plan management without exposing private company business records.
