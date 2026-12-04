# STOCKORA — Architecture, Security & Automated Release Guide

## 1. Independent Product Identity
- **Product Name:** STOCKORA (*One Platform. Every Business. Complete Control.*)
- **Application ID:** `com.aistudio.stockora.qxkmpz`
- **Database Environment:** Dedicated Cloud Firestore Enterprise database (`ai-studio-android-stockora-6065f047-9996-4a35-8351-59fb3b935500`) + local Room offline database (`stockora_offline.db`).
- **Visual Identity:** Deep Royal Blue (`#0F2D6B`), Electric Blue (`#2563EB`), Platinum White (`#F8FAFC`), Graphite Grey (`#1E293B`), Premium Orange (`#FF6B2C`), bundled Plus Jakarta Sans + Inter + JetBrains Mono fonts.

## 2. Multi-Tenant Architecture & Zero-Trust Security
- Every company exists as an isolated tenant document `/companies/{companyId}` with subcollections (`members`, `categories`, `products`, `locations`, `parties`, `transactions`, `auditLogs`, `notifications`).
- `firestore.rules` enforces `request.auth != null`, `request.auth.uid in resource.data.memberUids` for list queries, and server-side RBAC permission checks (`VIEW`, `CREATE`, `EDIT`, `DELETE`, `APPROVE`, `EXPORT`, `MANAGE_USERS`, `MANAGE_SETTINGS`, `MANAGE_INVENTORY`).
- `auditLogs` are strictly append-only (`allow update, delete: if false`).

## 3. Offline Queue & Synchronization
- When offline, stock-impacting transactions are persisted into Room (`offline_queue`) using a deterministic `clientOfflineId`.
- On reconnect, `StockoraRepository.syncPendingOfflineQueue` verifies document existence before applying stock or party balance deltas, preventing duplicate submissions and flagging stock conflicts cleanly.

## 4. GitHub Actions Build & Release Setup
1. **Required for Firebase (`GOOGLE_SERVICES_JSON_BASE64`):** Download `google-services.json` from Firebase Console (`gen-lang-client-0012111168`, package `com.aistudio.stockora.qxkmpz`) after registering your release SHA-1 & SHA-256, and store it (raw JSON or base64) in GitHub Actions Repository Secret `GOOGLE_SERVICES_JSON_BASE64`.
2. **Required for Persistent Release Signing (fails clearly if missing):**
   Generate a single persistent upload keystore once locally with key alias `upload` (never commit this file):
   ```bash
   keytool -genkeypair -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   keytool -list -v -keystore my-upload-key.jks -alias upload
   ```
   Register the printed **SHA-1** and **SHA-256** in Firebase Console -> Project Settings -> Android app (`com.aistudio.stockora.qxkmpz`), download the updated `google-services.json`, and configure these GitHub Actions Repository Secrets:
   - `GOOGLE_SERVICES_JSON_BASE64`: Updated `app/google-services.json` (base64 or raw JSON)
   - `SIGNING_KEYSTORE_BASE64`: Base64 contents of `my-upload-key.jks`
   - `STORE_PASSWORD`: Keystore password
   - `KEY_PASSWORD`: `upload` key password
3. Push to `main` or run **Actions -> STOCKORA Android Release Pipeline -> Run workflow**.
4. The workflow validates `google-services.json` (`client_type = 3` Web Client ID & package match), builds the signed release APK, inspects certificates via `apksigner` + `keytool`, uploads `STOCKORA-release.apk`, `.aab`, and `STOCKORA-release-fingerprint-report.txt` as workflow artifacts, and fails before release publishing if the APK's SHA-1 is not registered in `google-services.json`.
5. Direct release link published on GitHub Releases:
   - `https://github.com/<OWNER>/<REPO>/releases/latest/download/STOCKORA-release.apk`
