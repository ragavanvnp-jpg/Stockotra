# STOCKORA Phase 2 — Complete Baseline Backup & Architecture Manifest

**Snapshot Timestamp:** `2026-12-08`  
**Baseline Release:** `versionCode = 5`, `versionName = "5.0.0"`  
**Android Application ID (Immutable):** `com.aistudio.stockora.qxkmpz` (`namespace = "com.example"`)  
**Firebase Project:** `gen-lang-client-0012111168` (`project_number = 101429291360`)  
**Named Firestore Database:** `ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500`

---

## 1. Source Backup Snapshot & Integrity Verification

- **Archive Path:** `backups/pre_global_saas_20261208/stockora_baseline_snapshot.tar.gz`
- **Checksum File:** `backups/pre_global_saas_20261208/SHA256SUMS.txt`
- **Archived File Count:** `207` files
- **SHA-256 Digest:** `4bedc6df32a10f7b7eb01e1a98ab569e0466f292506a06fa47fbde0049f9d338`
- **Included Paths:** `app/src`, `app/build.gradle.kts`, `app/google-services.json`, `app/proguard-rules.pro`, `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`, `functions/`, `web/`, `docs/`, `firestore.rules`, `firestore.test.js`, `firebase.json`, `firebase-blueprint.json`, `metadata.json`, `.env.example`
- **Excluded Paths (Preserved Untouched):** `debug.keystore*`, `my-upload-key.jks`, `.env`, `node_modules/`, `build/`, `.gradle/`

**Verify & Restore Commands:**
```bash
(cd backups/pre_global_saas_20261208 && sha256sum -c SHA256SUMS.txt)
# Non-destructive inspection:
tar -tzf backups/pre_global_saas_20261208/stockora_baseline_snapshot.tar.gz
# Rollback extraction (if ever required):
tar -xzf backups/pre_global_saas_20261208/stockora_baseline_snapshot.tar.gz -C .
```

> **Live Data Protection Note:** No production Firestore documents, Firebase Auth users, or on-device Room databases (`stockora_offline.db`) were altered or cleared during backup.

---

## 2. Existing Features Inventory

### 2.1 Android Application (`app/src/main/java/com/example/`)
- **Screens (22 Compose Screens):**
  - `SplashAndAuthScreens.kt`: Google Sign-In (`CredentialManager`), Individual Staff PIN Auth, Workspace Onboarding/Selector.
  - `DashboardScreen.kt`: KPI overview, widget customization, sync status, subscription expiry banner, read-only lock banner.
  - `InventoryScreen.kt`: Product Master, SKU/Barcode management, multi-level categories, batch/serial/expiry tracking, warehouse stock lookup.
  - `OperationsScreen.kt`: Sales, Purchases, 4-Way Smart Stock Transfers (`SmartTransferExecutor`), Returns, Adjustments, Stock Verification.
  - `PurchaseCompaniesScreen.kt` & `SmartPurchaseScreen.kt`: Supplier master, PO lifecycle (`DRAFT` → `RECEIVED`/`RETURNED`), payables.
  - `CustomersScreen.kt` & `SalesBillingScreen.kt`: Customer ledger, credit limits, Quotations/Orders/Invoices/Credit Notes, receipts.
  - `DeliveriesScreen.kt` & `VehiclesScreen.kt`: Dispatch queue, PoD capture (photo, signature, GPS, consent), fleet maintenance, vehicle stock.
  - `StaffModulesScreens.kt`, `DutyPunchScreen.kt`, `AttendanceDashboardScreen.kt`: Staff Master, salted PBKDF2/SHA-256 PINs, shift configs, GPS geofenced duty punches (`Asia/Dubai` baseline).
  - `AccountsExpensesScreen.kt`: Cash/Bank accounts, financial ledger vouchers, daily closing.
  - `ReportsScreen.kt`: Financial/inventory/attendance reports exported via `ReportExporter` (PDF, CSV, Excel, QR/Code-128B label sheets).
  - `SmartScanScreen.kt`: CameraX + ML Kit barcode/QR scanner, serialized `TrackedItemDoc` scanning, duplicate detection.
  - `SyncMonitorScreen.kt` & `DriveBackupScreen.kt`: Offline queue inspection/retry, `.stkbkp` (`STOCKORA_BKP_V1` PBKDF2 + AES-256-GCM + SHA-256) export/import, Google Drive `drive.appdata` sync.
  - `DeviceSubscriptionAdminScreens.kt`, `SubscriptionPlansScreen.kt`, `WorkspaceSettingsScreen.kt`: Registered devices, Support Access Grants (`supportGrants`), custom domain TXT config, Super Admin directory, UAE subscription plans & checkout/invoice history.
  - `StockoraAiAdvisorSheet.kt`: Firebase AI Logic (`firebase-ai`) business advisor.
- **Core Services:**
  - `StockoraApplication.kt` & `StockoraDiagnostics.kt`: Startup stage diagnostics & crash resilience.
  - `LocalCipherHelper.kt`: Keystore-backed AES-256-GCM encryption for offline queue payloads.
  - `StockoraSyncWorker.kt`: WorkManager immediate + periodic offline sync (`offline_queue`, `offline_attendance_punches`, `offline_delivery_updates`).
  - `StockoraStrings.kt`: 21 declared `AppLanguage` entries (`en`, `ar`, `ta`, `ml`, `hi`, `ur`, `ps`, `bn`, `fr`, `es`, `de`, `zh`, `ru`, `ja`, `pt`, `id`, `si`, `ne`, `fil`, `tr`, `fa`) with RTL (`ar`, `ur`, `ps`, `fa`).

### 2.2 Cloud Functions v2 (`functions/index.js`)
- `healthStatus` (`GET`): Service status & named Firestore DB ID.
- `staffPinLogin` (`POST`): Employee ID + PIN verification (`PBKDF2`/`SHA-256`), 5-attempt / 15-min lockout, security event audit log, Firebase Custom Token issuance.
- `deltaSyncBatch` (`POST`): Bearer-authenticated idempotent sync receipt ingestion (`syncReceipts`) + delta pulls (`products`, `categories`, `warehouseStock`, `stockMovements`).
- `activateFreeTrial` (`POST`): 30-day free trial activation gated by `userProfiles.freeTrialUsed` + existing workspace check.
- `createCheckoutSession` (`POST`): Stripe Checkout session creation for UAE plans (`MONTHLY` AED 9, `YEARLY` AED 79, `FIVE_YEAR` AED 249, `SEVEN_YEAR` AED 349, `LIFETIME` AED 499).
- `verifyCheckoutPayment` (`POST`): Server-side Stripe session verification, subscription activation, and UAE 5% VAT invoice generation.
- `subscriptionWebhook` (`POST`): HMAC-SHA256 verified Stripe / STOCKORA webhook (`checkout.session.completed`, `customer.subscription.deleted`).
- `verifyCustomDomainTxt` (`POST`): DNS `TXT` verification against `customDomains/{domainId}`.

### 2.3 Web Portal (`web/index.html`, `web/app.js`, `web/styles.css`)
- Google Sign-In (`signInWithPopup`), `/__/firebase/init.json` auto-init + `localStorage` fallback config form.
- Light/Charcoal Dark theme toggle, 21-language selector (4 translated UI dicts: `en`, `ar`, `ta`, `ja`), RTL toggle.
- Read-only views for Overview KPIs, UAE plans & invoices, Inventory, Warehouse Stock, Sales/POs/Movements, Devices, Support Grants & Custom Domains, client-side WebCrypto `.stkbkp` decryptor, and Super Admin company status toggle.

---

## 3. Database Structures

### 3.1 Local Room Database (`stockora_offline.db`, Schema Version `6`)
Non-destructive migrations `MIGRATION_1_2`..`MIGRATION_5_6` with `.fallbackToDestructiveMigration(dropAllTables = false)` + Firestore `100 MB` `PersistentCacheSettings`.

| Table Name | Primary Key | Purpose & Key Columns |
|---|---|---|
| `offline_queue` | `clientOfflineId` | Pending/failed offline transactions & 4-way transfers (`companyId`, `referenceNo`, `txType`, `status`, `deviceId`, `payloadVersion`, `dependencyId`, `checksumSha256`, `serverAckEpochMs`, `encryptedPayload`, `payloadIv`, `linesJson`, `syncState`, `attempts`) |
| `cached_products` | `productId` | Offline product snapshot (`companyId`, `sku`, `barcode`, `name`, `categoryName`, `unitOfMeasure`, `sellingPrice`, `stockQuantity`, `reorderLevel`) |
| `offline_attendance_punches` | `clientOfflineId` | Queued duty punches (`companyId`, `staffUid`, `punchType`, `localDateYmd`, `deviceCapturedEpochMs`, `latitude`, `longitude`, `gpsStatus`, `selfieSha256`, `syncState`) |
| `cached_customers` | `customerId` | Offline customer snapshot (`companyId`, `customerCode`, `name`, `mobile`, `taxTrn`, `creditLimit`, `currentBalance`, `active`) |
| `offline_delivery_updates` | `clientOfflineId` | Offline dispatch & PoD queue (`companyId`, `deliveryId`, `targetStatus`, `deliveredQty`, `podSignatureSha256`, `podPhotoSha256`, `podConsentCaptured`, `syncState`) |
| `sync_cursors` | `cursorKey` | Delta sync checkpoints (`companyId`, `collectionName`, `lastSyncedEpochMs`, `lastPullCount`, `lastPushCount`, `lastHealthStatus`) |
| `cached_warehouse_stock` | `balanceId` | Offline per-location SKU stock (`companyId`, `locationId`, `locationCode`, `productId`, `productSku`, `quantity`) |
| `cached_workspaces` | `userId` | Offline tenant & RBAC cache (`activeCompanyId`, `userProfileJson`, `companiesJson`, `membersJson`, `categoriesJson`, `locationsJson`) |

### 3.2 Cloud Firestore (`ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500`)
Governed by `firestore.rules` (1,661 lines) and `firebase-blueprint.json`:
- **Root Collections:**
  - `admins/{adminId}` (read-own-doc only; client write forbidden)
  - `platformConfig/{docId}` (signed-in read; Super Admin write)
  - `userProfiles/{userId}` (strict user isolation; guards `freeTrialUsed`, `freeTrialCompanyId`, `freeTrialUsedAtEpochMs`)
  - `companies/{companyId}` (tenant metadata, `ownerId`, `memberUids`, `status`, `subscriptionPlan`, `billingCycle`, `currencyCode`, `taxRatePercent`, `enabledModules`, `activeSupportGrantId`, `customDomainHost`)
- **Tenant Subcollections (`/companies/{companyId}/...`):**
  - **Core & Inventory:** `members`, `categories`, `products`, `locations`, `warehouseStock`, `trackedItems`, `stockMovements`, `stockVerifications`, `syncReceipts`
  - **Commercial & Ops:** `parties`, `transactions`, `suppliers`, `purchaseOrders`, `customers`, `salesOrders`, `payments`, `deliveries`
  - **Fleet & HR:** `vehicles`, `vehicleAssignments`, `vehicleMaintenance`, `vehicleStock`, `shiftConfigs`, `attendancePolicies`, `attendancePunches`, `staffSecurityEvents`
  - **Finance & SaaS:** `financeAccounts`, `financialEntries`, `devices`, `subscriptions`, `checkoutSessions`, `subscriptionInvoices`, `supportGrants`, `backups`, `customDomains`, `announcements`, `auditLogs`, `notifications`

---

## 4. Firebase & Platform Configuration

- **Project ID:** `gen-lang-client-0012111168`
- **Project Number:** `101429291360`
- **Storage Bucket:** `gen-lang-client-0012111168.firebasestorage.app`
- **Android Mobile SDK App ID (`app/google-services.json`):** `1:101429291360:android:0923960936011ec75d5605`
- **OAuth Clients Configured (`app/google-services.json`):**
  - Android SHA-1 `af9262a6a0697dca31cde379d2041dc2a6e61910` (`101429291360-igr1oag7ib5lrcmtsgct3ik546q806em.apps.googleusercontent.com`)
  - Android SHA-1 `4e272f786c853116bed11ac50aa810d53ffe871c` (`101429291360-jim9rlrdgg8k15jt73jaebt8vjsgnch0.apps.googleusercontent.com`)
  - Web OAuth Client (`101429291360-9roq8r14i484rgv1t0itvktsbvgq8rp2.apps.googleusercontent.com`)
- **`firebase.json`:** Currently configures named `firestore` database (`firestore.rules`) and local Firestore emulator (`127.0.0.1:8085`). Hosting & Functions sections are not yet configured (scheduled for Phases 3–8).
- **Cloud Functions Runtime (`functions/package.json`):** Node `20`, `firebase-admin ^12.7.0`, `firebase-functions ^6.0.1`.
- **Android `BuildConfig` & Secrets:** `STAFF_PIN_AUTH_URL`, `BILLING_API_BASE_URL` via Secrets Gradle Plugin (`.env` / `.env.example`, ignoring `FIREBASE_APPCHECK_DEBUG_TOKEN`).

---

## 5. Android Build & Dependency Manifest (`gradle/libs.versions.toml` & `app/build.gradle.kts`)

- **SDK & Build:** `compileSdk = 36` (minorApiLevel `1`), `minSdk = 24`, `targetSdk = 36`, Java `VERSION_11`, `AGP = 9.1.1`, `Kotlin = 2.4.21`, `KSP = 2.3.14`, `Google Services = 4.5.0`, `Secrets Plugin = 2.0.1`.
- **Jetpack Compose & Lifecycle:** `composeBom = 2024.09.00` (Material3, UI, Icons Core/Extended), `activityCompose = 1.10.1`, `navigationCompose = 2.8.9`, `lifecycle = 2.8.7`, `coreKtx = 1.18.0`, `datastorePreferences = 1.1.7`.
- **Firebase & Auth (`firebaseBom = 35.1.0`):** `firebase-ai`, `firebase-firestore`, `firebase-auth`, `firebase-appcheck-recaptcha`, `firebase-appcheck-debug`, `credentials = 1.5.0`, `googleid = 1.1.1`, `play-services-auth = 21.3.0`.
- **Local Storage, Sync & Hardware:** `room = 2.7.0` (`runtime`, `ktx`, `ksp` compiler), `work-runtime-ktx = 2.10.0`, `coroutines = 1.10.2`, `coil-compose = 2.7.0`, `camera = 1.5.0` (`core`, `camera2`, `lifecycle`, `view`), `mlkit-barcode-scanning = 17.3.0`, `zxing-core = 3.5.4`, `play-services-location = 21.3.0`.
- **Testing:** `junit = 4.13.2`, `androidx.test.ext:junit = 1.3.0`, `robolectric = 4.16.1`, `kotlinx-coroutines-test = 1.10.2`, `androidx.work:work-testing = 2.10.0`.
