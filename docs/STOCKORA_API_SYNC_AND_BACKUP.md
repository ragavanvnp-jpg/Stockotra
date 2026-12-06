# STOCKORA Sync Engine, Cloud API & Encrypted Backup Specification

## 1. Room Offline Database (Schema Version 5)
- Non-destructive migrations `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, and `MIGRATION_4_5` preserve all queued transactions, offline attendance punches, delivery updates, and cached product/customer/warehouse snapshots.
- `offline_queue` stores `deviceId`, `payloadVersion`, `dependencyId`, `checksumSha256`, `serverAckEpochMs`, `linesJson`, plus AES-256-GCM `encryptedPayload` + `payloadIv` (`LocalCipherHelper`) alongside deterministic `clientOfflineId`.
- `cached_warehouse_stock` tracks offline per-warehouse SKU quantities synced with `/companies/{companyId}/warehouseStock`.
- `sync_cursors` records per-company, per-collection delta checkpoints (`lastSyncedEpochMs`, `lastRecordCount`, `deviceId`).

## 2. WorkManager Background & Immediate Sync (`StockoraSyncWorker`)
- Scheduled periodically (`ExistingPeriodicWorkPolicy.KEEP`) and triggered immediately (`ExistingWorkPolicy.REPLACE`) on `NetworkType.CONNECTED` whenever offline records are enqueued.
- Verifies device registration (`approvalStatus != REVOKED`) before draining:
  1. Pending offline transactions & multi-product 4-way transfers (`syncPendingOfflineQueue`)
  2. Offline attendance punches (`syncOfflineAttendancePunches`)
  3. Offline delivery PoD updates (`syncOfflineDeliveryUpdates`)
- Conflicts (e.g., missing product or server-side concurrent depletion) transition records to `REQUIRES_REVIEW` with descriptive diagnostics visible in **Sync Monitor**.

## 3. Cloud Functions v2 API (`/functions/index.js`)
- `GET /healthStatus`: Service status, version (`5.0.0`), and named database ID.
- `POST /staffPinLogin`: Employee ID + PIN auth with constant-time PBKDF2/SHA-256 verification and 5-attempt / 15-min lockout.
- `POST /deltaSyncBatch`: Firebase ID token authenticated multi-device delta query and idempotent batch receipt acknowledgement (`syncReceipts`).
- `POST /subscriptionWebhook`: HMAC-SHA256 verified webhook (`x-stockora-signature` against `BILLING_WEBHOOK_SECRET`) updating tenant status non-destructively.
- `POST /verifyCustomDomainTxt`: Authenticated DNS `TXT` lookup verifying domain ownership before TLS activation.

## 4. Client-Side Encrypted Backup Format (`.stkbkp` / `STOCKORA_BKP_V1`)
- **Key Derivation:** `PBKDF2WithHmacSHA256`, 65,536 iterations, random 16-byte salt, 256-bit AES key.
- **Authenticated Encryption:** `AES/GCM/NoPadding`, random 12-byte IV, 128-bit GCM auth tag.
- **Integrity Check:** `plaintextSha256` verified on decrypt before previewing or non-destructively merging records back into Firestore/Room.
- **Google Drive AppData:** Uses Play Services `Identity.getAuthorizationClient` with `https://www.googleapis.com/auth/drive.appdata` (sandboxed app folder; zero broad Drive file permissions). Tokens remain strictly in memory.
