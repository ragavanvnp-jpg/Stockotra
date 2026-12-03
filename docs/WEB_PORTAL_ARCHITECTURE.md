# STOCKORA Responsive SaaS Web Portals Architecture (iOS & Web Ready)

The domain models (`SaasModels.kt`) and Firestore schema (`firebase-blueprint.json` + `firestore.rules`) are platform-independent so Web Portals and a future iOS client connect to the exact same multi-tenant database and security rules.

## 1. STOCKORA Super Admin Portal (`/super-admin`)
- **Authentication:** Google Sign-In (`Firebase Auth`) gated by `isSuperAdmin()` (`admins/{uid}` or verified super-admin token).
- **Capabilities:**
  - Tenant directory (`companies` collection) with status toggles (`ACTIVE`, `TRIAL`, `SUSPENDED`).
  - Subscription plan & entitlement management (`STARTER`, `GROWTH`, `ENTERPRISE`).
  - Platform-wide active tenant & member metrics and health monitoring.

## 2. Company Admin Portal (`/app/:companyId`)
- **Authentication & Isolation:** Scoped strictly to `/companies/{companyId}` where `uid in memberUids` and member `role` is `COMPANY_OWNER` or `COMPANY_ADMIN`.
- **Capabilities:**
  - Company Customization Center (name, tagline, currency, VAT %, date format, accent color, 23 toggleable SaaS modules).
  - Product Master, Categories, Multi-Warehouse & Branch inventory, Sales/Purchases/Transfers/Returns, CRM Balances.
  - User & Role RBAC Matrix (9 granular permissions).
  - Branded PDF, CSV, and Excel reports + Immutable Audit History.
