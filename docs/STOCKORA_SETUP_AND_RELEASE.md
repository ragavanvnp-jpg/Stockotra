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
1. **Required for Firebase (`GOOGLE_SERVICES_JSON_BASE64`):** Because `app/google-services.json` is excluded when pushing to GitHub, open `app/google-services.json` in the AI Studio code explorer, copy its contents (or base64-encode it), and save it as a GitHub Actions Repository Secret named `GOOGLE_SERVICES_JSON_BASE64` (`Settings -> Secrets and variables -> Actions`). The workflow accepts either raw JSON or base64.
2. **Optional for Production Play Store Signing (falls back to `STOCKORA-debug.apk` if omitted):**
   Generate a persistent upload keystore locally (never commit this file):
   ```bash
   keytool -genkey -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
   Add these GitHub Actions Repository Secrets:
   - `SIGNING_KEYSTORE_BASE64`: Base64 contents of `my-upload-key.jks`
   - `STORE_PASSWORD`: Keystore password
   - `KEY_PASSWORD`: `upload` key password
3. Push to `main` or run **Actions -> STOCKORA Android Release Pipeline -> Run workflow**.
4. Direct download links published on GitHub Releases:
   - Debug fallback: `https://github.com/<OWNER>/<REPO>/releases/latest/download/STOCKORA-debug.apk`
   - Production signed: `https://github.com/<OWNER>/<REPO>/releases/latest/download/STOCKORA-release.apk`
