# STOCKORA Enterprise Security, RBAC & Multi-Tenant Privacy

## 1. Zero-Trust Tenant Isolation (`firestore.rules`)
- Every business record lives under `/companies/{companyId}/...`, carries `companyId` + `memberUids`, and requires `request.auth != null` plus `request.auth.uid in resource.data.memberUids` for list queries.
- `warehouseStock` enforces `companyId`, `memberUids`, non-negative `quantity`, and admin/operator write rules matching `products` and `vehicleStock`.
- Verified with automated Firebase Emulator rules tests (`firestore.test.js`).

## 2. Role-Based Access Control (6 Roles, 11 Permissions)
- **Roles:** `COMPANY_OWNER` (strictly view-only monitor), `COMPANY_ADMIN` (full operational control), `MANAGER`, `SUPERVISOR`, `STAFF`, `CUSTOM`.
- **Permissions:** `VIEW`, `CREATE`, `EDIT`, `DELETE`, `APPROVE`, `EXPORT`, `PRINT`, `CONFIGURE`, `MANAGE_USERS`, `MANAGE_SETTINGS`, `MANAGE_INVENTORY`.
- **Smart QR & Transfer RBAC:**
  - `COMPANY_ADMIN` can register/edit/retire individual QR items (`trackedItems`), print QR/Code-128B sheets, perform manual quantity adjustments/negative-stock overrides, and execute or review transfers.
  - `STAFF` / `SUPERVISOR` can perform batch/single scanning with duplicate detection and run cycle counts / permitted transfers without unauthorized QR creation or unrestricted stock editing.
  - Notification feeds (`visibleNotifications`) filter `targetRoles` per signed-in role.
- **Immutable Audit Trails:** `auditLogs`, `stockMovements`, `staffSecurityEvents`, `vehicleAssignments`, `vehicleMaintenance`, `payments`, and `financialEntries` disallow destructive client deletes or amount tampering.

## 3. Time-Bounded Super Admin Privacy Protection
- Platform Super Admins (`admins/{uid}` or `superAdmin == true` custom claim) can inspect top-level `/companies/{companyId}` metadata only.
- Reads against private subcollections (`products`, `warehouseStock`, `suppliers`, `purchaseOrders`, `customers`, `salesOrders`, `financialEntries`, `attendancePunches`, `deliveries`, etc.) are **denied by default** for Super Admins unless a Company Owner/Admin issues an active `supportGrants/{grantId}` (with reason, duration 1–72h, `expiresAtEpochMs > request.time.toMillis()`, and linked `activeSupportGrantId`). Revoking the grant immediately terminates access.

## 4. Google Play & Android Security Compliance
- Zero `signInAnonymously()` or hardcoded API keys; Google Sign-In uses Jetpack `CredentialManager`.
- Zero `READ_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES` permissions; uses Android Photo Picker (`PickVisualMedia`) and Storage Access Framework (`OpenDocument`).
- Sensitive offline Room queue payloads are encrypted with hardware/Keystore-backed AES-256-GCM (`LocalCipherHelper`).
- Minimum SDK compatibility preserved (`minSdk = 24`, no `java.time.*` calls).
