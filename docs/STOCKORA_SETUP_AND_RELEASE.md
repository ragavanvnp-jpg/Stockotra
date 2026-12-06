# STOCKORA — Architecture, Security & Automated Release Guide (v4.0.0)

## 1. Independent Product Identity
- **Product Name:** STOCKORA (*One Platform. Every Business. Complete Control.*)
- **Application ID (Immutable):** `com.aistudio.stockora.qxkmpz`
- **Version:** `versionCode = 4`, `versionName = "4.0.0"`
- **Firebase Project:** `gen-lang-client-0012111168` (`1:101429291360:android:0923960936011ec75d5605`)
- **Database Environment:** Dedicated Cloud Firestore Enterprise database (`ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500`) + local Room offline database (`stockora_offline.db`, schema v4).
- **Localization:** 21 languages (`en`, `ar`, `ta`, `ml`, `hi`, `ur`, `ps`, `bn`, `fr`, `es`, `de`, `zh`, `ru`, `ja`, `pt`, `id`, `si`, `ne`, `fil`, `tr`, `fa`) with automatic RTL (`ar`, `ur`, `ps`, `fa`).

## 2. Multi-Tenant Architecture & Zero-Trust Security
- Every company exists as an isolated tenant document `/companies/{companyId}` with validated subcollections (`members`, `categories`, `products`, `locations`, `parties`, `transactions`, `suppliers`, `purchaseOrders`, `trackedItems`, `stockMovements`, `shiftConfigs`, `attendancePolicies`, `attendancePunches`, `stockVerifications`, `staffSecurityEvents`, `vehicles`, `vehicleAssignments`, `vehicleMaintenance`, `vehicleStock`, `customers`, `salesOrders`, `payments`, `deliveries`, `financeAccounts`, `financialEntries`, `devices`, `subscriptions`, `supportGrants`, `backups`, `customDomains`, `announcements`, `auditLogs`, `notifications`).
- **Zero-Trust Super Admin Privacy:** Platform Super Admins can manage top-level tenant status and subscription tiers on `/companies/{companyId}`, but are **denied** reading private company subcollections unless a Company Owner/Admin creates an active, non-expired, non-revoked `/supportGrants/{grantId}` linked via `activeSupportGrantId`.
- **Non-Destructive Subscription Expiry:** When a tenant enters `EXPIRED`, `SUSPENDED`, or `CANCELLED`, operational writes are rejected while reads, backups, exports, and subscription renewals remain accessible.

## 3. External Infrastructure Prerequisites
1. **Google Drive Backup (`drive.appdata`):** Enable Google Drive API in Google Cloud Project `gen-lang-client-0012111168` and include `https://www.googleapis.com/auth/drive.appdata` on your OAuth consent screen for Google Play verification.
2. **Cloud Functions v2 (`functions/index.js`):** Deploy `staffPinLogin`, `healthStatus`, `deltaSyncBatch`, `subscriptionWebhook`, and `verifyCustomDomainTxt`:
   ```bash
   cd functions && npm install && firebase deploy --only functions --project gen-lang-client-0012111168
   ```
   Configure `STAFF_PIN_AUTH_URL` in AI Studio Secrets and `BILLING_WEBHOOK_SECRET` in Cloud Functions secrets for Stripe/PayPal webhook HMAC-SHA256 verification.
3. **Custom Web Domains:** Deploy `/web/` to Firebase Hosting (`firebase deploy --only hosting`) or a managed HTTPS reverse proxy, and configure DNS `CNAME` + `TXT` verification tokens generated per tenant.

## 4. GitHub Actions Build & Release Setup
1. **Required for Firebase (`GOOGLE_SERVICES_JSON_BASE64`):** Register your release SHA-1 & SHA-256 in Firebase Console (`gen-lang-client-0012111168`, package `com.aistudio.stockora.qxkmpz`), download `google-services.json`, and store it in GitHub Actions Secret `GOOGLE_SERVICES_JSON_BASE64`.
2. **Required Secrets:** `GOOGLE_SERVICES_JSON_BASE64`, `SIGNING_KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD` (`upload` key alias).
3. Push to `main` or run **Actions -> STOCKORA Android Release Pipeline -> Run workflow**.
