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

## 4. One-Time GitHub Actions Signing Setup
1. Generate a persistent upload keystore locally (never commit this file):
   ```bash
   keytool -genkey -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
2. Base64-encode the keystore and `app/google-services.json` and add the following **Repository Secrets** in GitHub (`Settings -> Secrets and variables -> Actions`):
   - `SIGNING_KEYSTORE_BASE64`: Base64 contents of `my-upload-key.jks`
   - `STORE_PASSWORD`: Keystore password
   - `KEY_PASSWORD`: `upload` key password
   - `GOOGLE_SERVICES_JSON_BASE64`: Base64 contents of `app/google-services.json` (if not checked into private repo)
3. Push to `main` or run **Actions -> STOCKORA Android Release Pipeline -> Run workflow**.
4. Stable direct APK download URL once published:
   `https://github.com/<OWNER>/<REPO>/releases/latest/download/STOCKORA-release.apk`
