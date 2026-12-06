# STOCKORA Sync Engine, Cloud API & Encrypted Backup Specification

## 1. Room Offline Database (Schema Version 4)
- Non-destructive migrations `MIGRATION_1_2`, `MIGRATION_2_3`, and `MIGRATION_3_4` preserve all queued transactions, offline attendance punches, delivery updates, and cached product/customer snapshots.
- `offline_queue` stores `deviceId`, `payloadVersion`, `dependencyId`, `checksumSha256`, and `serverAckEpochMs` alongside deterministic `clientOfflineId`.
- `sync_cursors` records per-company, per-collection delta checkpoints (`lastPulledEpochMs`, `lastRecordCount`, `deviceId`).

## 2. WorkManager Background & Immediate Sync (`StockoraSyncWorker`)
- Scheduled periodically (`ExistingPeriodicWorkPolicy.KEEP`) and triggered immediately (`ExistingWorkPolicy.REPLACE`) on `NetworkType.CONNECTED` whenever offline records are enqueued.
- Verifies device registration (`approvalStatus != REVOKED`) before draining:
  1. Pending offline transactions (`syncPendingOfflineQueue`)
  2. Offline attendance punches (`syncOfflineAttendancePunches`)
  3. Offline delivery PoD updates (`syncOfflineDeliveryUpdates`)
- Conflicts (e.g., missing product or server-side concurrent depletion) transition records to `REQUIRES_REVIEW` with descriptive diagnostics visible in **Sync Monitor**.

## 3. Cloud Functions v2 API (`/functions/index.js`)
- `GET /healthStatus`: Service status, version (`4.0.0`), and named database ID.
- `POST /staffPinLogin`: Employee ID + PIN auth with constant-time PBKDF2/SHA-256 verification and 5-attempt / 15-min lockout.
- `POST /deltaSyncBatch`: Firebase ID token authenticated multi-device delta query and idempotent batch receipt acknowledgement (`syncReceipts`).
- `POST /subscriptionWebhook`: HMAC-SHA256 verified billing webhook (`x-stockora-signature` against `BILLING_WEBHOOK_SECRET`) updating tenant plan/status non-destructively.
- `POST /verifyCustomDomainTxt`: Authenticated DNS `TXT` lookup verifying domain ownership before TLS activation.

## 4. Client-Side Encrypted Backup Format (`.stkbkp` / `STOCKORA_BKP_V1`)
- **Key Derivation:** `PBKDF2WithHmacSHA256`, 65,536 iterations, random 16-byte salt, 256-bit AES key.
- **Authenticated Encryption:** `AES/GCM/NoPadding`, random 12-byte IV, 128-bit GCM auth tag.
- **Integrity Check:** `plaintextSha256` verified on decrypt before previewing or non-destructively merging records back into Firestore/Room.
- **Google Drive AppData:** Uses Play Services `Identity.getAuthorizationClient` with `https://www.googleapis.com/auth/drive.appdata` (sandboxed app folder; zero broad Drive file permissions). Tokens remain strictly in memory.
