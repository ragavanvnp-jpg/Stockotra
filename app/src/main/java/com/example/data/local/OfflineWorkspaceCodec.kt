package com.example.data.local

import com.example.domain.model.*
import org.json.JSONArray
import org.json.JSONObject

data class DecodedCachedWorkspace(
    val userProfile: UserProfileDoc?,
    val companies: List<CompanyDoc>,
    val activeCompanyId: String?,
    val members: List<CompanyMemberDoc>,
    val categories: List<CategoryDoc>,
    val locations: List<LocationDoc>
)

object OfflineWorkspaceCodec {
    fun encode(
        userId: String,
        userProfile: UserProfileDoc?,
        companies: List<CompanyDoc>,
        activeCompanyId: String?,
        members: List<CompanyMemberDoc>,
        categories: List<CategoryDoc>,
        locations: List<LocationDoc>
    ): CachedWorkspaceEntity {
        return CachedWorkspaceEntity(
            userId = userId,
            activeCompanyId = activeCompanyId,
            userProfileJson = encodeUserProfile(userProfile),
            companiesJson = encodeCompanies(companies),
            membersJson = encodeMembers(members),
            categoriesJson = encodeCategories(categories),
            locationsJson = encodeLocations(locations),
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    fun decode(entity: CachedWorkspaceEntity): DecodedCachedWorkspace {
        return DecodedCachedWorkspace(
            userProfile = decodeUserProfile(entity.userProfileJson),
            companies = decodeCompanies(entity.companiesJson),
            activeCompanyId = entity.activeCompanyId,
            members = decodeMembers(entity.membersJson),
            categories = decodeCategories(entity.categoriesJson),
            locations = decodeLocations(entity.locationsJson)
        )
    }

    private fun encodeUserProfile(p: UserProfileDoc?): String {
        if (p == null) return ""
        return JSONObject().apply {
            put("id", p.id)
            put("userId", p.userId)
            put("displayName", p.displayName)
            putOpt("email", p.email)
            putOpt("activeCompanyId", p.activeCompanyId)
            put("languageCode", p.languageCode)
            put("themeMode", p.themeMode)
            put("dashboardWidgets", JSONArray(p.dashboardWidgets))
            put("freeTrialUsed", p.freeTrialUsed)
            putOpt("freeTrialCompanyId", p.freeTrialCompanyId)
            p.freeTrialUsedAtEpochMs?.let { put("freeTrialUsedAtEpochMs", it) }
        }.toString()
    }

    private fun decodeUserProfile(raw: String): UserProfileDoc? {
        if (raw.isBlank()) return null
        return runCatching {
            val o = JSONObject(raw)
            val widgets = o.optJSONArray("dashboardWidgets")?.toStringList().orEmpty()
                .ifEmpty { DashboardWidgetType.defaultOrder() }
            UserProfileDoc(
                id = o.optString("id"),
                userId = o.optString("userId"),
                displayName = o.optString("displayName"),
                email = o.optStringOrNull("email"),
                activeCompanyId = o.optStringOrNull("activeCompanyId"),
                languageCode = o.optString("languageCode", "en"),
                themeMode = o.optString("themeMode", ThemeMode.LIGHT.name),
                dashboardWidgets = widgets,
                freeTrialUsed = o.optBoolean("freeTrialUsed", false),
                freeTrialCompanyId = o.optStringOrNull("freeTrialCompanyId"),
                freeTrialUsedAtEpochMs = o.optLong("freeTrialUsedAtEpochMs", 0L).takeIf { it > 0L }
            )
        }.getOrNull()
    }

    private fun encodeCompanies(list: List<CompanyDoc>): String {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("industryType", c.industryType)
                put("ownerId", c.ownerId)
                put("memberUids", JSONArray(c.memberUids))
                put("status", c.status)
                put("subscriptionPlan", c.subscriptionPlan)
                put("currencyCode", c.currencyCode)
                put("taxRatePercent", c.taxRatePercent)
                putOpt("vatNumber", c.vatNumber)
                putOpt("dateFormat", c.dateFormat)
                put("languageCode", c.languageCode)
                putOpt("primaryColorHex", c.primaryColorHex)
                putOpt("tagline", c.tagline)
                put("enabledModules", JSONArray(c.enabledModules))
                c.subscriptionExpiresAtEpochMs?.let { put("subscriptionExpiresAtEpochMs", it) }
                putOpt("billingCycle", c.billingCycle)
                put("lifetimeAccess", c.lifetimeAccess)
                putOpt("lastVerifiedPaymentId", c.lastVerifiedPaymentId)
                putOpt("companyAddress", c.companyAddress)
                putOpt("companyPhone", c.companyPhone)
                putOpt("invoiceHeaderNote", c.invoiceHeaderNote)
                putOpt("invoiceFooterNote", c.invoiceFooterNote)
            })
        }
        return arr.toString()
    }

    private fun decodeCompanies(raw: String): List<CompanyDoc> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val industry = o.optString("industryType", IndustryType.GENERAL_TRADING.name)
                    val mods = o.optJSONArray("enabledModules")?.toStringList()
                        ?: SaasModule.defaultFor(IndustryType.fromRaw(industry))
                    add(
                        CompanyDoc(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            industryType = industry,
                            ownerId = o.optString("ownerId"),
                            memberUids = o.optJSONArray("memberUids")?.toStringList().orEmpty(),
                            status = o.optString("status", TenantStatus.ACTIVE.name),
                            subscriptionPlan = o.optString("subscriptionPlan", SubscriptionPlan.ENTERPRISE.name),
                            currencyCode = o.optString("currencyCode", "AED"),
                            taxRatePercent = o.optDouble("taxRatePercent", 5.0),
                            vatNumber = o.optStringOrNull("vatNumber"),
                            dateFormat = o.optStringOrNull("dateFormat") ?: "yyyy-MM-dd",
                            languageCode = o.optString("languageCode", "en"),
                            primaryColorHex = o.optStringOrNull("primaryColorHex"),
                            tagline = o.optStringOrNull("tagline"),
                            enabledModules = mods,
                            subscriptionExpiresAtEpochMs = o.optLong("subscriptionExpiresAtEpochMs", 0L).takeIf { it > 0L },
                            billingCycle = o.optStringOrNull("billingCycle"),
                            lifetimeAccess = o.optBoolean("lifetimeAccess", false),
                            lastVerifiedPaymentId = o.optStringOrNull("lastVerifiedPaymentId"),
                            companyAddress = o.optStringOrNull("companyAddress"),
                            companyPhone = o.optStringOrNull("companyPhone"),
                            invoiceHeaderNote = o.optStringOrNull("invoiceHeaderNote"),
                            invoiceFooterNote = o.optStringOrNull("invoiceFooterNote")
                        )
                    )
                }
            }.filter { it.id.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun encodeMembers(list: List<CompanyMemberDoc>): String {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("companyId", m.companyId)
                put("userId", m.userId)
                putOpt("email", m.email)
                putOpt("username", m.username)
                put("displayName", m.displayName)
                put("role", m.role)
                put("permissions", JSONArray(m.permissions))
                putOpt("branchId", m.branchId)
                put("active", m.active)
                putOpt("assignedShiftId", m.assignedShiftId)
                put("assignedModules", JSONArray(m.assignedModules))
                putOpt("employeeId", m.employeeId)
                putOpt("designation", m.designation)
                putOpt("department", m.department)
                putOpt("primaryVehicleId", m.primaryVehicleId)
                putOpt("secondaryVehicleId", m.secondaryVehicleId)
                put("accountStatus", m.accountStatus)
                put("forcePinChange", m.forcePinChange)
                put("forcePasswordChange", m.forcePasswordChange)
                put("softDeleted", m.softDeleted)
            })
        }
        return arr.toString()
    }

    private fun decodeMembers(raw: String): List<CompanyMemberDoc> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        CompanyMemberDoc(
                            id = o.optString("id"),
                            companyId = o.optString("companyId"),
                            userId = o.optString("userId"),
                            email = o.optStringOrNull("email"),
                            username = o.optStringOrNull("username"),
                            displayName = o.optString("displayName"),
                            role = o.optString("role", CompanyRole.STAFF.name),
                            permissions = o.optJSONArray("permissions")?.toStringList().orEmpty(),
                            branchId = o.optStringOrNull("branchId"),
                            active = o.optBoolean("active", true),
                            assignedShiftId = o.optStringOrNull("assignedShiftId"),
                            assignedModules = o.optJSONArray("assignedModules")?.toStringList().orEmpty(),
                            employeeId = o.optStringOrNull("employeeId"),
                            designation = o.optStringOrNull("designation"),
                            department = o.optStringOrNull("department"),
                            primaryVehicleId = o.optStringOrNull("primaryVehicleId"),
                            secondaryVehicleId = o.optStringOrNull("secondaryVehicleId"),
                            accountStatus = o.optString("accountStatus", StaffAccountStatus.ACTIVE.name),
                            forcePinChange = o.optBoolean("forcePinChange", false),
                            forcePasswordChange = o.optBoolean("forcePasswordChange", false),
                            softDeleted = o.optBoolean("softDeleted", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeCategories(list: List<CategoryDoc>): String {
        val arr = JSONArray()
        list.forEach { cat ->
            arr.put(JSONObject().apply {
                put("id", cat.id)
                put("companyId", cat.companyId)
                put("name", cat.name)
                putOpt("parentCategoryId", cat.parentCategoryId)
                putOpt("description", cat.description)
                putOpt("colorHex", cat.colorHex)
                put("sortOrder", cat.sortOrder)
            })
        }
        return arr.toString()
    }

    private fun decodeCategories(raw: String): List<CategoryDoc> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        CategoryDoc(
                            id = o.optString("id"),
                            companyId = o.optString("companyId"),
                            name = o.optString("name"),
                            parentCategoryId = o.optStringOrNull("parentCategoryId"),
                            description = o.optStringOrNull("description"),
                            colorHex = o.optStringOrNull("colorHex"),
                            sortOrder = o.optInt("sortOrder", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeLocations(list: List<LocationDoc>): String {
        val arr = JSONArray()
        list.forEach { loc ->
            arr.put(JSONObject().apply {
                put("id", loc.id)
                put("companyId", loc.companyId)
                put("code", loc.code)
                put("name", loc.name)
                put("locationType", loc.locationType)
                putOpt("address", loc.address)
                putOpt("phone", loc.phone)
                putOpt("managerName", loc.managerName)
                put("active", loc.active)
            })
        }
        return arr.toString()
    }

    private fun decodeLocations(raw: String): List<LocationDoc> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        LocationDoc(
                            id = o.optString("id"),
                            companyId = o.optString("companyId"),
                            code = o.optString("code"),
                            name = o.optString("name"),
                            locationType = o.optString("locationType", LocationType.WAREHOUSE.name),
                            address = o.optStringOrNull("address"),
                            phone = o.optStringOrNull("phone"),
                            managerName = o.optStringOrNull("managerName"),
                            active = o.optBoolean("active", true)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun CachedProductEntity.toDomainProduct(): ProductDoc = ProductDoc(
        id = productId,
        companyId = companyId,
        sku = sku,
        barcode = barcode,
        name = name,
        categoryName = categoryName,
        unitOfMeasure = unitOfMeasure,
        sellingPrice = sellingPrice,
        stockQuantity = stockQuantity,
        reorderLevel = reorderLevel,
        active = true
    )

    fun CachedCustomerEntity.toDomainCustomer(): CustomerDoc = CustomerDoc(
        id = customerId,
        companyId = companyId,
        customerCode = customerCode,
        name = name,
        mobile = mobile,
        whatsapp = whatsapp,
        vatTrnNumber = taxTrn,
        creditLimit = creditLimit,
        currentBalance = currentBalance,
        active = active
    )

    fun CachedWarehouseStockEntity.toDomainWarehouseStock(): WarehouseStockBalanceDoc = WarehouseStockBalanceDoc(
        id = balanceId,
        companyId = companyId,
        locationId = locationId,
        locationCode = locationCode,
        productId = productId,
        productSku = productSku,
        productName = productName,
        quantity = quantity
    )

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JSONArray.toStringList(): List<String> = buildList(length()) {
        for (i in 0 until length()) {
            val s = optString(i)
            if (s.isNotBlank()) add(s)
        }
    }
}
