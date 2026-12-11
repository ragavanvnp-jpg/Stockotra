package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.BuildConfig
import com.example.core.security.LocalCipherHelper
import com.example.core.sync.DeviceIdentityHelper
import com.example.data.local.CachedCustomerEntity
import com.example.data.local.OfflineDeliveryUpdateEntity
import com.example.data.local.OfflineQueueEntity
import com.example.data.local.StockoraDao
import com.example.domain.logic.*
import com.example.domain.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class StaffPinRemoteLoginResult(
    val memberUid: String,
    val sessionId: String,
    val forcePinChange: Boolean,
    val forcePasswordChange: Boolean = false,
    val companyId: String = "",
    val companyName: String = "",
    val role: String = CompanyRole.STAFF.name,
    val employeeId: String = "",
    val username: String? = null,
    val displayName: String = "",
    val authMethod: String = "PIN",
    val sessionExpiresAtEpochMs: Long = 0L
)

class StockoraEnterpriseRepository(
    private val db: FirebaseFirestore,
    private val dao: StockoraDao,
    private val appContext: Context,
    private val auth: FirebaseAuth
) {
    private fun requireUid(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Authenticated session required.")

    fun isNetworkConnected(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    private inline fun <reified T> observeSubcollection(
        companyId: String,
        subcollection: String,
        userId: String
    ): Flow<List<T>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        emitAll(
            db.collection("companies").document(companyId).collection(subcollection)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error ->
                    if (error is CancellationException) throw error
                    emit(emptyList())
                }
        )
    }

    fun observeStaffSecurityEvents(companyId: String, userId: String, canViewAll: Boolean): Flow<List<StaffSecurityEventDoc>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        val col = db.collection("companies").document(companyId).collection("staffSecurityEvents")
        val query = if (canViewAll) {
            col.whereArrayContains("memberUids", uid)
        } else {
            col.whereEqualTo("memberUid", uid).whereArrayContains("memberUids", uid)
        }
        emitAll(
            query.snapshots()
                .map { snap ->
                    snap.toObjects(StaffSecurityEventDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    if (error is CancellationException) throw error
                    emit(emptyList())
                }
        )
    }

    fun observeVehicles(companyId: String, userId: String): Flow<List<VehicleDoc>> =
        observeSubcollection<VehicleDoc>(companyId, "vehicles", userId).map { list ->
            list.sortedBy { it.vehicleCode.lowercase() }
        }

    fun observeVehicleAssignments(companyId: String, userId: String): Flow<List<VehicleAssignmentDoc>> =
        observeSubcollection<VehicleAssignmentDoc>(companyId, "vehicleAssignments", userId).map { list ->
            list.sortedByDescending { it.startEpochMs }
        }

    fun observeVehicleMaintenance(companyId: String, userId: String): Flow<List<VehicleMaintenanceDoc>> =
        observeSubcollection<VehicleMaintenanceDoc>(companyId, "vehicleMaintenance", userId).map { list ->
            list.sortedByDescending { it.serviceDateEpochMs }
        }

    fun observeVehicleStock(companyId: String, userId: String): Flow<List<VehicleStockBalanceDoc>> =
        observeSubcollection<VehicleStockBalanceDoc>(companyId, "vehicleStock", userId).map { list ->
            list.sortedBy { "${it.registrationNumber}-${it.productName}" }
        }

    fun observeCustomers(companyId: String, userId: String): Flow<List<CustomerDoc>> =
        observeSubcollection<CustomerDoc>(companyId, "customers", userId).map { list ->
            val cached = list.map { c ->
                CachedCustomerEntity(
                    customerId = c.id,
                    companyId = companyId,
                    customerCode = c.customerCode,
                    name = c.name,
                    mobile = c.mobile.orEmpty(),
                    whatsapp = c.whatsapp,
                    taxTrn = c.vatTrnNumber,
                    creditLimit = c.creditLimit,
                    currentBalance = c.currentBalance,
                    active = c.active
                )
            }
            if (cached.isNotEmpty()) {
                dao.upsertCachedCustomers(cached)
            }
            list.sortedBy { it.name.lowercase() }
        }

    fun observeCachedCustomersOffline(companyId: String): Flow<List<CachedCustomerEntity>> =
        dao.observeCachedCustomers(companyId)

    fun observeSalesOrders(companyId: String, userId: String): Flow<List<SalesOrderDoc>> =
        observeSubcollection<SalesOrderDoc>(companyId, "salesOrders", userId).map { list ->
            list.sortedByDescending { it.issueEpochMs }
        }

    fun observePayments(companyId: String, userId: String): Flow<List<PaymentDoc>> =
        observeSubcollection<PaymentDoc>(companyId, "payments", userId).map { list ->
            list.sortedByDescending { it.paymentEpochMs }
        }

    fun observeDeliveries(companyId: String, userId: String): Flow<List<DeliveryDoc>> =
        observeSubcollection<DeliveryDoc>(companyId, "deliveries", userId).map { list ->
            list.sortedByDescending { it.scheduledEpochMs }
        }

    fun observeOfflineDeliveryUpdates(companyId: String): Flow<List<OfflineDeliveryUpdateEntity>> =
        dao.observeOfflineDeliveryUpdates(companyId)

    fun observeFinanceAccounts(companyId: String, userId: String): Flow<List<FinanceAccountDoc>> =
        observeSubcollection<FinanceAccountDoc>(companyId, "financeAccounts", userId).map { list ->
            list.sortedBy { it.accountName.lowercase() }
        }

    fun observeFinancialEntries(companyId: String, userId: String): Flow<List<FinancialEntryDoc>> =
        observeSubcollection<FinancialEntryDoc>(companyId, "financialEntries", userId).map { list ->
            list.sortedByDescending { it.entryEpochMs }
        }

    // --- STAFF MASTER & INDIVIDUAL PIN LOGIN / SECURITY ---

    suspend fun signInStaffViaPinEndpoint(
        employeeId: String,
        rawPin: String,
        companyId: String = ""
    ): Result<StaffPinRemoteLoginResult> =
        performStaffPinRemoteLogin(auth, employeeId, rawPin, companyId)

    companion object {
        const val DEFAULT_STAFF_PIN_AUTH_URL =
            "https://us-central1-gen-lang-client-0012111168.cloudfunctions.net/staffPinLogin"

        suspend fun performStaffPinRemoteLogin(
            auth: FirebaseAuth,
            employeeId: String,
            rawPin: String,
            companyId: String = ""
        ): Result<StaffPinRemoteLoginResult> =
            performStaffCredentialRemoteLogin(
                auth = auth,
                identifier = employeeId,
                secret = rawPin,
                usePassword = false,
                companyId = companyId
            )

        suspend fun performStaffCredentialRemoteLogin(
            auth: FirebaseAuth,
            identifier: String,
            secret: String,
            usePassword: Boolean,
            companyId: String = ""
        ): Result<StaffPinRemoteLoginResult> = withContext(Dispatchers.IO) {
            val endpoint = BuildConfig.STAFF_PIN_AUTH_URL.trim().ifBlank { DEFAULT_STAFF_PIN_AUTH_URL }
            val cleanIdentifier = identifier.trim()
            val cleanEmp = PinSecurity.normalizeEmployeeId(cleanIdentifier)
            val cleanCompany = companyId.trim()
            if (cleanIdentifier.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter your Employee ID, Username, or Work Email.")
                )
            }
            if (usePassword) {
                if (!PinSecurity.isValidPasswordFormat(secret)) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Password must be 6 to 64 characters.")
                    )
                }
            } else {
                if (cleanEmp.isBlank() || !PinSecurity.isValidPinFormat(secret)) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Enter a valid Employee ID and 4–8 digit PIN.")
                    )
                }
            }

            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                val payload = JSONObject().apply {
                    put("identifier", cleanIdentifier)
                    if (!usePassword) {
                        put("employeeId", cleanEmp)
                        put("pin", secret.trim())
                        put("authMode", "PIN")
                    } else {
                        put("password", secret)
                        put("authMode", "PASSWORD")
                    }
                    if (cleanCompany.isNotBlank()) {
                        put("companyId", cleanCompany)
                    }
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (status !in 200..299 || json == null) {
                    val errMsg = json?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Login failed (HTTP $status)."
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val token = json.optString("customToken")
                if (token.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("Auth server did not return a Firebase token."))
                }
                auth.signInWithCustomToken(token).await()
                Result.success(
                    StaffPinRemoteLoginResult(
                        memberUid = json.optString("memberUid"),
                        sessionId = json.optString("sessionId"),
                        forcePinChange = json.optBoolean("forcePinChange", false),
                        forcePasswordChange = json.optBoolean("forcePasswordChange", false),
                        companyId = json.optString("companyId"),
                        companyName = json.optString("companyName"),
                        role = json.optString("role", CompanyRole.STAFF.name),
                        employeeId = json.optString("employeeId", cleanEmp),
                        username = json.optString("username").takeIf { it.isNotBlank() },
                        displayName = json.optString("displayName"),
                        authMethod = json.optString("authMethod", if (usePassword) "PASSWORD" else "PIN"),
                        sessionExpiresAtEpochMs = json.optLong("sessionExpiresAtEpochMs", System.currentTimeMillis() + PinSecurity.PIN_SESSION_TTL_MS)
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        const val DEFAULT_LOGOUT_PIN_SESSION_URL =
            "https://us-central1-gen-lang-client-0012111168.cloudfunctions.net/logoutPinSession"

        suspend fun performPinSessionLogout(
            auth: FirebaseAuth,
            companyId: String? = null
        ): Result<Unit> = withContext(Dispatchers.IO) {
            val user = auth.currentUser ?: return@withContext Result.success(Unit)
            val idToken = runCatching { user.getIdToken(false).await().token }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: return@withContext Result.success(Unit)
            val base = BuildConfig.STAFF_PIN_AUTH_URL.trim().ifBlank { DEFAULT_STAFF_PIN_AUTH_URL }
                .substringBeforeLast("/", "")
            val url = if (base.isNotBlank()) "$base/logoutPinSession" else DEFAULT_LOGOUT_PIN_SESSION_URL
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Authorization", "Bearer $idToken")
                }
                val payload = JSONObject().apply {
                    if (!companyId.isNullOrBlank()) put("companyId", companyId.trim())
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                }
                conn.responseCode
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun saveStaffMember(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        existingMembers: List<CompanyMemberDoc>,
        newRawPin: String?,
        forcePinChangeOnNext: Boolean,
        actorName: String,
        newRawPassword: String? = null,
        forcePasswordChangeOnNext: Boolean = false
    ): Result<String> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val isNewUser = member.userId.isBlank() || existingMembers.none { it.userId == member.userId.trim() }
        val targetUid = member.userId.trim().ifBlank { PinSecurity.generateMemberUid() }
        return try {
            require(targetUid.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "User ID must be alphanumeric, dash, or underscore."
            }
            require(member.displayName.trim().length >= 2) { "Full name is required (min 2 chars)." }

            val normEmpId = PinSecurity.normalizeEmployeeId(member.employeeId).ifBlank {
                PinSecurity.generateGlobalEmployeeId(company.id, existingMembers)
            }
            val dupEmp = existingMembers.any {
                it.userId != targetUid && it.employeeId?.trim()?.equals(normEmpId, ignoreCase = true) == true
            }
            if (dupEmp) {
                return Result.failure(IllegalStateException("Employee ID '$normEmpId' is already assigned in this company."))
            }

            val rawUsername = member.username.orEmpty().trim()
            if (rawUsername.isNotEmpty()) {
                require(PinSecurity.isValidUsernameFormat(rawUsername)) {
                    "Username must be 3 to 40 characters (letters, digits, dot, underscore, dash)."
                }
            }
            val normUsername = PinSecurity.normalizeUsername(rawUsername).ifBlank { null }
            if (normUsername != null) {
                val dupUser = existingMembers.any {
                    it.userId != targetUid && !it.softDeleted &&
                        it.username?.trim()?.equals(normUsername, ignoreCase = true) == true
                }
                if (dupUser) {
                    return Result.failure(IllegalStateException("Username '$normUsername' is already used in this company."))
                }
            }

            val previousMember = existingMembers.firstOrNull { it.userId == targetUid }
            val status = StaffAccountStatus.fromRaw(member.accountStatus)
            val isEffectiveActive = !member.softDeleted && member.active && status == StaffAccountStatus.ACTIVE
            val effectiveStatus = when {
                member.softDeleted || status == StaffAccountStatus.DELETED -> StaffAccountStatus.DELETED
                isEffectiveActive -> StaffAccountStatus.ACTIVE
                status == StaffAccountStatus.SUSPENDED -> StaffAccountStatus.SUSPENDED
                else -> StaffAccountStatus.INACTIVE
            }
            val role = CompanyRole.fromRaw(member.role)

            if (previousMember != null) {
                val roleEligibility = PinSecurity.canChangeMemberRole(existingMembers, previousMember, role)
                if (!roleEligibility.allowed) {
                    return Result.failure(IllegalStateException(roleEligibility.reason))
                }
                if (!isEffectiveActive && previousMember.isCurrentlyActive()) {
                    val deactivateEligibility = PinSecurity.canDeactivateOrDeleteMember(
                        company = company,
                        members = existingMembers,
                        targetMember = previousMember,
                        actorUid = actorUid,
                        isDeletion = false
                    )
                    if (!deactivateEligibility.allowed) {
                        return Result.failure(IllegalStateException(deactivateEligibility.reason))
                    }
                }
            }

            var pinHash = member.pinHash
            var pinSalt = member.pinSalt
            val hadExistingPin = !member.pinHash.isNullOrBlank() && !member.pinSalt.isNullOrBlank()
            val pinWasUpdated = !newRawPin.isNullOrBlank()
            if (pinWasUpdated) {
                require(PinSecurity.isValidPinFormat(newRawPin!!)) { "PIN must be 4 to 8 digits." }
                val salt = PinSecurity.generateSalt()
                pinSalt = salt
                pinHash = PinSecurity.hashPin(newRawPin, salt)
            }

            var passwordHash = member.passwordHash
            var passwordSalt = member.passwordSalt
            val hadExistingPwd = !member.passwordHash.isNullOrBlank() && !member.passwordSalt.isNullOrBlank()
            val pwdWasUpdated = !newRawPassword.isNullOrBlank()
            if (pwdWasUpdated) {
                require(PinSecurity.isValidPasswordFormat(newRawPassword!!)) {
                    "Password must be ${PinSecurity.MIN_PASSWORD_LENGTH} to ${PinSecurity.MAX_PASSWORD_LENGTH} characters."
                }
                val pSalt = PinSecurity.generateSalt()
                passwordSalt = pSalt
                passwordHash = PinSecurity.hashPassword(newRawPassword, pSalt)
            }

            val updatedMemberUids = (company.memberUids + targetUid).distinct().take(50)
            if (targetUid !in company.memberUids && !member.softDeleted) {
                db.collection("companies").document(company.id).update(
                    mapOf("memberUids" to updatedMemberUids, "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }

            val effectivePerms = if (member.permissions.isNotEmpty()) {
                member.permissions.distinct()
            } else {
                Permission.defaultsFor(role)
            }

            val revokeTargetSession = ((hadExistingPin && pinWasUpdated) || (hadExistingPwd && pwdWasUpdated) || !isEffectiveActive) &&
                targetUid != actorUid && !member.activeSessionId.isNullOrBlank()
            val clean = member.copy(
                companyId = company.id,
                userId = targetUid,
                employeeId = normEmpId,
                username = normUsername,
                role = role.name,
                permissions = effectivePerms,
                pinHash = pinHash,
                pinSalt = pinSalt,
                passwordHash = passwordHash,
                passwordSalt = passwordSalt,
                accountStatus = effectiveStatus.name,
                active = isEffectiveActive,
                failedPinAttempts = if (pinWasUpdated || pwdWasUpdated) 0 else member.failedPinAttempts,
                lockedUntilEpochMs = if (pinWasUpdated || pwdWasUpdated) 0L else member.lockedUntilEpochMs,
                forcePinChange = if (pinWasUpdated) forcePinChangeOnNext else member.forcePinChange,
                forcePasswordChange = if (pwdWasUpdated) forcePasswordChangeOnNext else member.forcePasswordChange,
                activeSessionId = if (revokeTargetSession) "revoked_${UUID.randomUUID().toString().replace("-", "").take(8)}" else member.activeSessionId,
                sessionExpiresAtEpochMs = if (revokeTargetSession) 0L else member.sessionExpiresAtEpochMs,
                memberUids = updatedMemberUids
            )
            val docRef = db.collection("companies").document(company.id).collection("members").document(targetUid)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                if (clean.username.isNullOrBlank()) map["username"] = FieldValue.delete()
                if (clean.department.isNullOrBlank()) map["department"] = FieldValue.delete()
                if (clean.designation.isNullOrBlank()) map["designation"] = FieldValue.delete()
                if (clean.email.isNullOrBlank()) map["email"] = FieldValue.delete()
                if (clean.mobile.isNullOrBlank()) map["mobile"] = FieldValue.delete()
                docRef.update(map).await()
            } else {
                docRef.set(clean.toCreateMap()).await()
            }

            val secEventType = when {
                isNewUser -> "USER_CREATED"
                pwdWasUpdated && !hadExistingPwd -> "PASSWORD_SET"
                pwdWasUpdated && hadExistingPwd -> "PASSWORD_RESET"
                pinWasUpdated && !hadExistingPin -> "PIN_CREATED"
                pinWasUpdated && hadExistingPin -> "PIN_RESET"
                previousMember != null && previousMember.role != role.name -> "ROLE_CHANGED"
                previousMember != null && previousMember.active != isEffectiveActive -> if (isEffectiveActive) "USER_ACTIVATED" else "USER_DEACTIVATED"
                else -> "USER_EDITED"
            }
            val credsSummary = listOfNotNull(
                if (pinWasUpdated) "PIN" else null,
                if (pwdWasUpdated) "Password" else null
            ).joinToString(" & ")
            val secDetail = when (secEventType) {
                "USER_CREATED" -> "Created ${role.label} user ${clean.displayName} ($normEmpId)${if (credsSummary.isNotBlank()) " with $credsSummary" else ""}"
                "PASSWORD_SET" -> "Admin set individual password for ${clean.displayName} ($normEmpId)"
                "PASSWORD_RESET" -> "Admin reset individual password for ${clean.displayName} ($normEmpId)"
                "PIN_CREATED" -> "Admin created individual PIN for ${clean.displayName} ($normEmpId)"
                "PIN_RESET" -> "Admin reset individual PIN for ${clean.displayName} ($normEmpId)"
                "ROLE_CHANGED" -> "Role changed from ${previousMember?.role} to ${role.name} for ${clean.displayName}"
                "USER_ACTIVATED" -> "Activated account for ${clean.displayName} ($normEmpId)"
                "USER_DEACTIVATED" -> "Deactivated account for ${clean.displayName} ($normEmpId)"
                else -> "Updated user details for ${clean.displayName} ($normEmpId, ${effectiveStatus.name})"
            }
            recordSecurityEventInternal(
                companyId = company.id,
                memberUid = targetUid,
                employeeId = normEmpId,
                memberName = clean.displayName,
                eventType = secEventType,
                detail = secDetail,
                actorUid = actorUid,
                memberUids = updatedMemberUids
            )
            appendAudit(company.id, updatedMemberUids, actorName, secEventType, "Member", targetUid, secDetail)
            Result.success(normEmpId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun migrateLegacyEmployeeIds(
        company: CompanyDoc,
        existingMembers: List<CompanyMemberDoc>,
        actorName: String
    ): Result<Int> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val seen = HashSet<String>()
            val working = existingMembers.toMutableList()
            var updatedCount = 0
            for (i in working.indices) {
                val m = working[i]
                val norm = PinSecurity.normalizeEmployeeId(m.employeeId)
                val needsUpgrade = norm.isBlank() || !seen.add(norm)
                if (needsUpgrade) {
                    val freshId = PinSecurity.generateGlobalEmployeeId(company.id, working)
                    seen.add(freshId)
                    db.collection("companies").document(company.id)
                        .collection("members").document(m.userId)
                        .update(
                            mapOf(
                                "employeeId" to freshId,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    working[i] = m.copy(employeeId = freshId)
                    updatedCount += 1
                }
            }
            if (updatedCount > 0) {
                val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
                appendAudit(
                    company.id, memberUids, actorName, "EMPLOYEE_IDS_MIGRATED",
                    "Company", company.id, "Assigned globally unique Employee IDs to $updatedCount legacy account(s)"
                )
            }
            Result.success(updatedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleMemberActiveStatus(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        makeActive: Boolean,
        actorName: String,
        existingMembers: List<CompanyMemberDoc> = emptyList()
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            if (!makeActive) {
                val eligibility = PinSecurity.canDeactivateOrDeleteMember(
                    company = company,
                    members = existingMembers.ifEmpty { listOf(member) },
                    targetMember = member,
                    actorUid = actorUid,
                    isDeletion = false
                )
                if (!eligibility.allowed) {
                    return Result.failure(IllegalStateException(eligibility.reason))
                }
            }
            val nextStatus = if (makeActive) StaffAccountStatus.ACTIVE.name else StaffAccountStatus.INACTIVE.name
            val updates = mutableMapOf<String, Any>(
                "active" to makeActive,
                "accountStatus" to nextStatus,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!makeActive) {
                updates["activeSessionId"] = "revoked_${UUID.randomUUID().toString().replace("-", "").take(8)}"
                updates["sessionExpiresAtEpochMs"] = 0L
            }
            db.collection("companies").document(company.id)
                .collection("members").document(member.userId)
                .update(updates).await()
            val eventType = if (makeActive) "USER_ACTIVATED" else "USER_DEACTIVATED"
            val summary = "${if (makeActive) "Activated" else "Deactivated"} ${member.displayName} (${member.employeeId ?: member.userId})"
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                eventType, summary, actorUid, memberUids
            )
            appendAudit(company.id, memberUids, actorName, eventType, "Member", member.userId, summary)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setOrResetMemberPassword(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        newRawPassword: String,
        forcePasswordChangeOnNext: Boolean,
        actorName: String
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(PinSecurity.isValidPasswordFormat(newRawPassword)) {
                "Password must be ${PinSecurity.MIN_PASSWORD_LENGTH} to ${PinSecurity.MAX_PASSWORD_LENGTH} characters."
            }
            val hadExistingPwd = !member.passwordHash.isNullOrBlank() && !member.passwordSalt.isNullOrBlank()
            val salt = PinSecurity.generateSalt()
            val hash = PinSecurity.hashPassword(newRawPassword, salt)
            val updates = mutableMapOf<String, Any>(
                "passwordHash" to hash,
                "passwordSalt" to salt,
                "forcePasswordChange" to forcePasswordChangeOnNext,
                "failedPinAttempts" to 0,
                "lockedUntilEpochMs" to 0L,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (hadExistingPwd && member.userId != actorUid && !member.activeSessionId.isNullOrBlank()) {
                updates["activeSessionId"] = "revoked_${UUID.randomUUID().toString().replace("-", "").take(8)}"
                updates["sessionExpiresAtEpochMs"] = 0L
            }
            db.collection("companies").document(company.id)
                .collection("members").document(member.userId)
                .update(updates).await()
            val eventType = if (hadExistingPwd) "PASSWORD_RESET" else "PASSWORD_SET"
            val summary = "Admin ${if (hadExistingPwd) "reset" else "set"} individual password for ${member.displayName} (${member.employeeId ?: member.userId})"
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                eventType, summary, actorUid, memberUids
            )
            appendAudit(company.id, memberUids, actorName, eventType, "Member", member.userId, summary)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun changeOwnPassword(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        currentPassword: String?,
        newPassword: String,
        actorName: String
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(PinSecurity.isValidPasswordFormat(newPassword)) {
                "Password must be ${PinSecurity.MIN_PASSWORD_LENGTH} to ${PinSecurity.MAX_PASSWORD_LENGTH} characters."
            }
            val lockedUntil = member.lockedUntilEpochMs
            require(lockedUntil == null || lockedUntil <= System.currentTimeMillis()) {
                "Account is locked. Ask your Company Admin to unlock it first."
            }
            if (!member.passwordHash.isNullOrBlank() && !member.passwordSalt.isNullOrBlank()) {
                require(!currentPassword.isNullOrEmpty()) { "Current password is required." }
                val ok = PinSecurity.verifyPassword(currentPassword, member.passwordHash, member.passwordSalt)
                require(ok) { "Current password does not match." }
            }
            val salt = PinSecurity.generateSalt()
            val hash = PinSecurity.hashPassword(newPassword, salt)
            db.collection("companies").document(company.id).collection("members").document(member.userId)
                .update(
                    mapOf(
                        "passwordHash" to hash,
                        "passwordSalt" to salt,
                        "forcePasswordChange" to false,
                        "failedPinAttempts" to 0,
                        "lockedUntilEpochMs" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                "PASSWORD_CHANGED", "User updated personal password", actorUid, memberUids
            )
            appendAudit(company.id, memberUids, actorName, "PASSWORD_CHANGED", "Member", member.userId, "${member.displayName} updated password")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun softDeleteMember(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        existingMembers: List<CompanyMemberDoc>,
        actorName: String
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val eligibility = PinSecurity.canDeactivateOrDeleteMember(
                company = company,
                members = existingMembers,
                targetMember = member,
                actorUid = actorUid,
                isDeletion = true
            )
            if (!eligibility.allowed) {
                return Result.failure(IllegalStateException(eligibility.reason))
            }
            val now = System.currentTimeMillis()
            val remainingMemberUids = (company.memberUids - member.userId).ifEmpty { listOf(actorUid) }
            db.collection("companies").document(company.id)
                .collection("members").document(member.userId)
                .update(
                    mapOf(
                        "active" to false,
                        "accountStatus" to StaffAccountStatus.DELETED.name,
                        "softDeleted" to true,
                        "deletedAtEpochMs" to now,
                        "deletedByUid" to actorUid,
                        "activeSessionId" to "revoked_${UUID.randomUUID().toString().replace("-", "").take(8)}",
                        "sessionExpiresAtEpochMs" to 0L,
                        "memberUids" to remainingMemberUids,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            db.collection("companies").document(company.id)
                .update(
                    mapOf(
                        "memberUids" to FieldValue.arrayRemove(member.userId),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            val summary = "Soft-deleted user ${member.displayName} (${member.employeeId ?: member.userId}, ${member.role}); active sessions revoked and historical business records preserved"
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                "USER_DELETED", summary, actorUid, remainingMemberUids
            )
            appendAudit(company.id, remainingMemberUids, actorName, "USER_DELETED", "Member", member.userId, summary)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyStaffPinInSession(
        company: CompanyDoc,
        targetMember: CompanyMemberDoc,
        rawPin: String,
        actorName: String
    ): Result<PinAttemptEvaluation> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val now = System.currentTimeMillis()
            val eval = PinSecurity.evaluateStaffPinLogin(targetMember, rawPin, now)
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            val memberRef = db.collection("companies").document(company.id).collection("members").document(targetMember.userId)
            val canWriteMember = actorUid == targetMember.userId || company.ownerId == actorUid ||
                db.collection("companies").document(company.id).collection("members").document(actorUid)
                    .get().await().getString("role") == CompanyRole.COMPANY_ADMIN.name

            if (eval.allowed && eval.pinMatched) {
                val sessionId = "sess_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val expiresAt = now + PinSecurity.PIN_SESSION_TTL_MS
                if (canWriteMember) {
                    memberRef.update(
                        mapOf(
                            "failedPinAttempts" to 0,
                            "lockedUntilEpochMs" to 0L,
                            "lastLoginEpochMs" to now,
                            "activeSessionId" to sessionId,
                            "sessionExpiresAtEpochMs" to expiresAt,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                recordSecurityEventInternal(
                    companyId = company.id,
                    memberUid = targetMember.userId,
                    employeeId = targetMember.employeeId.orEmpty(),
                    memberName = targetMember.displayName,
                    eventType = "LOGIN_SUCCESS",
                    detail = "Verified PIN for ${targetMember.displayName} ($sessionId)",
                    actorUid = actorUid,
                    memberUids = memberUids
                )
            } else {
                if (canWriteMember) {
                    val updates = mutableMapOf<String, Any>(
                        "failedPinAttempts" to eval.updatedFailedAttempts,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    eval.lockedUntilEpochMs?.let { updates["lockedUntilEpochMs"] = it }
                    memberRef.update(updates).await()
                }
                recordSecurityEventInternal(
                    companyId = company.id,
                    memberUid = targetMember.userId,
                    employeeId = targetMember.employeeId.orEmpty(),
                    memberName = targetMember.displayName,
                    eventType = if (eval.lockedUntilEpochMs != null) "PIN_LOCKED" else "PIN_FAILED",
                    detail = eval.message,
                    actorUid = actorUid,
                    memberUids = memberUids
                )
            }
            Result.success(eval)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun changeOwnPin(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        currentPin: String?,
        newPin: String,
        actorName: String
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(PinSecurity.isValidPinFormat(newPin)) { "New PIN must be 4 to 8 digits." }
            val lockedUntil = member.lockedUntilEpochMs
            require(lockedUntil == null || lockedUntil <= System.currentTimeMillis()) {
                "Account is locked. Ask your Company Admin to unlock it first."
            }
            if (!member.pinHash.isNullOrBlank()) {
                require(!currentPin.isNullOrBlank()) { "Current PIN is required." }
                val ok = PinSecurity.verifyPin(currentPin, member.pinHash, member.pinSalt)
                require(ok) { "Current PIN does not match." }
            }
            val salt = PinSecurity.generateSalt()
            val hash = PinSecurity.hashPin(newPin, salt)
            db.collection("companies").document(company.id).collection("members").document(member.userId)
                .update(
                    mapOf(
                        "pinHash" to hash,
                        "pinSalt" to salt,
                        "forcePinChange" to false,
                        "failedPinAttempts" to 0,
                        "lockedUntilEpochMs" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                "PIN_CHANGED", "User updated personal PIN", actorUid, memberUids
            )
            appendAudit(company.id, memberUids, actorName, "PIN_CHANGED", "Member", member.userId, "${member.displayName} updated PIN")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun unlockOrRevokeStaffSession(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        unlockPin: Boolean,
        revokeSession: Boolean,
        actorName: String
    ): Result<Unit> {
        val actorUid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (unlockPin) {
                updates["failedPinAttempts"] = 0
                updates["lockedUntilEpochMs"] = 0L
            }
            if (revokeSession) {
                updates["activeSessionId"] = ""
                updates["sessionExpiresAtEpochMs"] = 0L
            }
            db.collection("companies").document(company.id).collection("members").document(member.userId)
                .update(updates).await()
            val memberUids = company.memberUids.ifEmpty { listOf(actorUid) }
            val eventType = if (revokeSession) "SESSION_REVOKED" else "ACCOUNT_UNLOCKED"
            val summary = if (revokeSession) "Revoked active session for ${member.displayName}" else "Unlocked PIN lockout for ${member.displayName}"
            recordSecurityEventInternal(
                company.id, member.userId, member.employeeId.orEmpty(), member.displayName,
                eventType, summary, actorUid, memberUids
            )
            appendAudit(company.id, memberUids, actorName, eventType, "Member", member.userId, summary)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun recordSecurityEventInternal(
        companyId: String,
        memberUid: String,
        employeeId: String,
        memberName: String,
        eventType: String,
        detail: String,
        actorUid: String,
        memberUids: List<String>
    ) {
        val id = "sec_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val evt = StaffSecurityEventDoc(
            companyId = companyId,
            memberUid = memberUid,
            employeeId = employeeId,
            memberName = memberName,
            eventType = eventType,
            detail = detail,
            actorUid = actorUid,
            memberUids = memberUids
        )
        runCatching {
            db.collection("companies").document(companyId).collection("staffSecurityEvents").document(id)
                .set(evt.toCreateMap()).await()
        }
    }

    // --- VEHICLES, ASSIGNMENTS, MAINTENANCE & VEHICLE STOCK ---

    suspend fun saveVehicle(
        company: CompanyDoc,
        vehicle: VehicleDoc,
        existingVehicles: List<VehicleDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val vehId = vehicle.id.ifBlank { "veh_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        return try {
            require(vehicle.registrationNumber.trim().length >= 2 && vehicle.name.trim().isNotBlank()) {
                "Vehicle name and registration number are required."
            }
            if (VehicleDeliveryLogic.isDuplicateRegistration(existingVehicles, vehicle.registrationNumber, vehicle.id)) {
                return Result.failure(IllegalStateException("Registration '${vehicle.registrationNumber.trim().uppercase()}' is already registered."))
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val code = vehicle.vehicleCode.trim().uppercase().ifBlank { "VEH-${vehId.takeLast(4).uppercase()}" }
            val statusEnum = if (!vehicle.active) VehicleStatus.INACTIVE else VehicleStatus.fromRaw(vehicle.status)
            val clean = vehicle.copy(
                id = vehId,
                companyId = company.id,
                vehicleCode = code,
                registrationNumber = VehicleDeliveryLogic.normalizeRegistration(vehicle.registrationNumber),
                status = statusEnum.name,
                memberUids = memberUids
            )
            val ref = db.collection("companies").document(company.id).collection("vehicles").document(vehId)
            if (vehicle.id.isBlank()) {
                ref.set(clean.toCreateMap()).await()
            } else {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                ref.update(map).await()
            }
            appendAudit(company.id, memberUids, actorName, "VEHICLE_SAVED", "Vehicle", vehId, "Saved ${clean.registrationNumber} (${clean.name})")
            Result.success(vehId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun assignStaffToVehicle(
        company: CompanyDoc,
        vehicle: VehicleDoc,
        staff: CompanyMemberDoc,
        assignmentRole: String,
        shift: ShiftConfigDoc?,
        notes: String?,
        existingAssignments: List<VehicleAssignmentDoc>,
        replaceExistingPrimary: Boolean,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val assignId = "vas_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        return try {
            if (!replaceExistingPrimary) {
                val validation = VehicleDeliveryLogic.validatePrimaryDriverAssignment(
                    existingAssignments = existingAssignments,
                    vehicleId = vehicle.id,
                    staffUid = staff.userId,
                    assignmentRole = assignmentRole
                )
                if (validation.isFailure) {
                    return Result.failure(validation.exceptionOrNull()!!)
                }
            }

            val now = System.currentTimeMillis()
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)

            // Deactivate conflicting primary assignment if replaceExistingPrimary = true
            if (assignmentRole == "PRIMARY_DRIVER" && replaceExistingPrimary) {
                val conflicts = existingAssignments.filter {
                    it.active && it.assignmentRole == "PRIMARY_DRIVER" &&
                        (it.vehicleId == vehicle.id || it.staffUid == staff.userId)
                }
                for (c in conflicts) {
                    compRef.collection("vehicleAssignments").document(c.id).update(
                        mapOf("active" to false, "endEpochMs" to now, "updatedAt" to FieldValue.serverTimestamp())
                    ).await()
                }
            }

            val assignment = VehicleAssignmentDoc(
                id = assignId,
                companyId = company.id,
                vehicleId = vehicle.id,
                registrationNumber = vehicle.registrationNumber,
                staffUid = staff.userId,
                staffName = staff.displayName,
                assignmentRole = assignmentRole,
                shiftId = shift?.id,
                shiftName = shift?.name,
                startEpochMs = now,
                active = true,
                notes = notes,
                assignedByUid = uid,
                memberUids = memberUids
            )
            compRef.collection("vehicleAssignments").document(assignId).set(assignment.toCreateMap()).await()

            val vehUpdates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            val memUpdates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (assignmentRole == "PRIMARY_DRIVER") {
                vehUpdates["primaryDriverUid"] = staff.userId
                vehUpdates["primaryDriverName"] = staff.displayName
                if (vehicle.status == VehicleStatus.AVAILABLE.name) vehUpdates["status"] = VehicleStatus.ASSIGNED.name
                memUpdates["primaryVehicleId"] = vehicle.id
            } else {
                vehUpdates["secondaryStaffUid"] = staff.userId
                vehUpdates["secondaryStaffName"] = staff.displayName
                memUpdates["secondaryVehicleId"] = vehicle.id
            }
            compRef.collection("vehicles").document(vehicle.id).update(vehUpdates).await()
            compRef.collection("members").document(staff.userId).update(memUpdates).await()

            appendAudit(company.id, memberUids, actorName, "VEHICLE_ASSIGNED", "Vehicle", vehicle.id, "Assigned ${staff.displayName} ($assignmentRole) -> ${vehicle.registrationNumber}")
            Result.success(assignId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordVehicleMaintenance(
        company: CompanyDoc,
        vehicle: VehicleDoc,
        maintenance: VehicleMaintenanceDoc,
        alsoCreateExpense: Boolean,
        account: FinanceAccountDoc?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val maintId = "mnt_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val clean = maintenance.copy(
                id = maintId,
                companyId = company.id,
                vehicleId = vehicle.id,
                registrationNumber = vehicle.registrationNumber,
                recordedByUid = uid,
                memberUids = memberUids
            )
            compRef.collection("vehicleMaintenance").document(maintId).set(clean.toCreateMap()).await()

            val vehUpdates = mutableMapOf<String, Any>(
                "odometerKm" to maxOf(vehicle.odometerKm, maintenance.odometerKm),
                "lastServiceEpochMs" to maintenance.serviceDateEpochMs,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            maintenance.nextServiceDueEpochMs?.takeIf { it > 0L }?.let { vehUpdates["nextServiceDueEpochMs"] = it }
            compRef.collection("vehicles").document(vehicle.id).update(vehUpdates).await()

            if (alsoCreateExpense && maintenance.costAmount > 0.0 && account != null) {
                recordFinancialEntry(
                    company = company,
                    entry = FinancialEntryDoc(
                        voucherNo = "VMT-${maintId.takeLast(5).uppercase()}",
                        entryType = FinanceEntryType.EXPENSE.name,
                        accountId = account.id,
                        accountName = account.accountName,
                        expenseCategory = ExpenseCategory.VEHICLE_MAINTENANCE.name,
                        amount = maintenance.costAmount,
                        paymentMethod = if (account.accountType == FinanceAccountType.BANK.name) PaymentMethodType.BANK_TRANSFER.name else PaymentMethodType.CASH.name,
                        linkedVehicleId = vehicle.id,
                        linkedVehicleReg = vehicle.registrationNumber,
                        approvalStatus = FinanceApprovalStatus.POSTED.name,
                        entryEpochMs = maintenance.serviceDateEpochMs,
                        notes = "${maintenance.maintenanceType} • ${maintenance.vendorName ?: ""}".trim()
                    ),
                    actorName = actorName
                )
            }
            appendAudit(company.id, memberUids, actorName, "VEHICLE_MAINTENANCE", "Vehicle", vehicle.id, "Logged ${maintenance.maintenanceType} on ${vehicle.registrationNumber}")
            Result.success(maintId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun transferVehicleStock(
        company: CompanyDoc,
        direction: VehicleTransferDirection,
        product: ProductDoc,
        quantity: Long,
        sourceVehicle: VehicleDoc?,
        targetVehicle: VehicleDoc?,
        warehouseId: String?,
        notes: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val compRef = db.collection("companies").document(company.id)
            val prodRef = compRef.collection("products").document(product.id)
            val srcBalId = sourceVehicle?.let { "${it.id}_${product.id}" }
            val dstBalId = targetVehicle?.let { "${it.id}_${product.id}" }
            val srcBalRef = srcBalId?.let { compRef.collection("vehicleStock").document(it) }
            val dstBalRef = dstBalId?.let { compRef.collection("vehicleStock").document(it) }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val movKey = "vtr_${UUID.randomUUID().toString().replace("-", "").take(12)}"

            db.runTransaction { tr ->
                val latestProd = tr.get(prodRef).toObject(ProductDoc::class.java)
                    ?: throw IllegalStateException("Product not found.")
                val srcBal = srcBalRef?.let { tr.get(it).toObject(VehicleStockBalanceDoc::class.java) }
                val dstBal = dstBalRef?.let { tr.get(it).toObject(VehicleStockBalanceDoc::class.java) }

                val check = VehicleDeliveryLogic.validateVehicleStockTransfer(
                    direction = direction,
                    requestedQty = quantity,
                    storeAvailableQty = latestProd.stockQuantity,
                    sourceVehicleBalance = srcBal
                )
                if (check.isFailure) throw check.exceptionOrNull()!!

                val storeBefore = latestProd.stockQuantity
                var storeAfter = storeBefore
                var movType = StockMovementType.VEHICLE_TRANSFER
                var qtyIn = 0L
                var qtyOut = 0L

                when (direction) {
                    VehicleTransferDirection.STORE_TO_VEHICLE -> {
                        val tv = targetVehicle ?: throw IllegalArgumentException("Select destination vehicle.")
                        storeAfter = storeBefore - quantity
                        tr.update(prodRef, mapOf("stockQuantity" to storeAfter, "updatedAt" to FieldValue.serverTimestamp()))
                        val newVehQty = (dstBal?.loadedQty ?: 0L) + quantity
                        val balDoc = (dstBal ?: VehicleStockBalanceDoc(
                            companyId = company.id,
                            vehicleId = tv.id,
                            registrationNumber = tv.registrationNumber,
                            productId = latestProd.id,
                            productSku = latestProd.sku,
                            productName = latestProd.name,
                            memberUids = memberUids
                        )).copy(loadedQty = newVehQty, memberUids = memberUids)
                        tr.set(dstBalRef!!, balDoc.toCreateMap())
                        movType = StockMovementType.VEHICLE_LOAD
                        qtyOut = quantity
                    }
                    VehicleTransferDirection.VEHICLE_TO_STORE -> {
                        val sv = sourceVehicle ?: throw IllegalArgumentException("Select source vehicle.")
                        storeAfter = storeBefore + quantity
                        tr.update(prodRef, mapOf("stockQuantity" to storeAfter, "updatedAt" to FieldValue.serverTimestamp()))
                        val newVehQty = (srcBal?.loadedQty ?: 0L) - quantity
                        tr.update(srcBalRef!!, mapOf("loadedQty" to newVehQty, "updatedAt" to FieldValue.serverTimestamp()))
                        movType = StockMovementType.VEHICLE_UNLOAD
                        qtyIn = quantity
                    }
                    VehicleTransferDirection.VEHICLE_TO_VEHICLE -> {
                        val sv = sourceVehicle ?: throw IllegalArgumentException("Select source vehicle.")
                        val tv = targetVehicle ?: throw IllegalArgumentException("Select destination vehicle.")
                        require(sv.id != tv.id) { "Source and destination vehicles must differ." }
                        val newSrcQty = (srcBal?.loadedQty ?: 0L) - quantity
                        val newDstQty = (dstBal?.loadedQty ?: 0L) + quantity
                        tr.update(srcBalRef!!, mapOf("loadedQty" to newSrcQty, "updatedAt" to FieldValue.serverTimestamp()))
                        val balDoc = (dstBal ?: VehicleStockBalanceDoc(
                            companyId = company.id,
                            vehicleId = tv.id,
                            registrationNumber = tv.registrationNumber,
                            productId = latestProd.id,
                            productSku = latestProd.sku,
                            productName = latestProd.name,
                            memberUids = memberUids
                        )).copy(loadedQty = newDstQty, memberUids = memberUids)
                        tr.set(dstBalRef!!, balDoc.toCreateMap())
                        movType = StockMovementType.VEHICLE_TRANSFER
                    }
                }

                val movement = StockMovementDoc(
                    companyId = company.id,
                    movementType = movType.name,
                    productId = latestProd.id,
                    productSku = latestProd.sku,
                    productName = latestProd.name,
                    qtyIn = qtyIn,
                    qtyOut = qtyOut,
                    previousStock = storeBefore,
                    newStock = storeAfter,
                    unitCost = latestProd.costPrice,
                    fromLocationId = sourceVehicle?.id ?: warehouseId,
                    toLocationId = targetVehicle?.id ?: warehouseId,
                    referenceType = "VehicleTransfer",
                    referenceId = movKey,
                    referenceNo = (targetVehicle?.registrationNumber ?: sourceVehicle?.registrationNumber).orEmpty(),
                    idempotencyKey = movKey,
                    notes = notes ?: "${direction.name} ($quantity ${latestProd.unitOfMeasure})",
                    createdByUid = uid,
                    createdByName = actorName,
                    memberUids = memberUids
                )
                tr.set(compRef.collection("stockMovements").document(movKey), movement.toCreateMap())
            }.await()

            appendAudit(company.id, memberUids, actorName, "VEHICLE_STOCK_${direction.name}", "Product", product.id, "Transferred $quantity ${product.sku}")
            Result.success(movKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun executeSmartLocationTransfer(
        company: CompanyDoc,
        direction: LocationTransferDirection,
        sourceId: String,
        sourceName: String,
        destinationId: String,
        destinationName: String,
        lines: List<MultiProductTransferLine>,
        productsById: Map<String, ProductDoc>,
        warehouseStock: List<WarehouseStockBalanceDoc>,
        vehicleStock: List<VehicleStockBalanceDoc>,
        notes: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        if (!isNetworkConnected()) {
            // Offline pre-validation using latest cached/snapshot balances
            val availMap = lines.associate { line ->
                val avail = if (direction.sourceType == TransferEndpointType.WAREHOUSE) {
                    warehouseStock.firstOrNull { it.locationId == sourceId && it.productId == line.productId }?.quantity
                        ?: productsById[line.productId]?.stockQuantity ?: 0L
                } else {
                    vehicleStock.firstOrNull { it.vehicleId == sourceId && it.productId == line.productId }?.loadedQty ?: 0L
                }
                line.productId to avail
            }
            val consolidated = VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = direction,
                sourceId = sourceId,
                destinationId = destinationId,
                lines = lines,
                sourceAvailableByProduct = availMap
            ).getOrElse { return Result.failure(it) }

            val offlineId = "trf_${UUID.randomUUID().toString().replace("-", "").take(14)}"
            val refNo = "TRF-${offlineId.takeLast(6).uppercase()}"
            val metadataJson = SmartTransferExecutor.serializeTransferMetadata(
                direction = direction,
                sourceId = sourceId,
                sourceName = sourceName,
                destinationId = destinationId,
                destinationName = destinationName,
                notes = notes,
                lines = consolidated
            )
            val encrypted = LocalCipherHelper.encryptText(appContext, metadataJson)
            val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
            val totalQty = consolidated.sumOf { it.quantity }
            val totalVal = consolidated.sumOf { it.quantity * (productsById[it.productId]?.costPrice ?: 0.0) }
            val checksum = DeviceIdentityHelper.sha256Hex("$offlineId|${company.id}|$refNo|$totalQty|$totalVal")

            dao.upsertQueueItem(
                OfflineQueueEntity(
                    clientOfflineId = offlineId,
                    companyId = company.id,
                    referenceNo = refNo,
                    txType = TransactionType.TRANSFER.name,
                    status = TransactionStatus.COMPLETED.name,
                    productId = consolidated.firstOrNull()?.productId,
                    productName = "${consolidated.size} SKU(s): $sourceName -> $destinationName".take(120),
                    quantity = totalQty,
                    unitPrice = if (totalQty > 0L) totalVal / totalQty else 0.0,
                    taxAmount = 0.0,
                    discountAmount = 0.0,
                    totalAmount = totalVal,
                    paidAmount = 0.0,
                    partyId = null,
                    partyName = null,
                    sourceLocationId = sourceId,
                    targetLocationId = destinationId,
                    notes = if (encrypted != null) "[Encrypted transfer payload]" else notes,
                    createdByUid = uid,
                    createdByName = actorName,
                    syncState = "PENDING",
                    deviceId = deviceMeta.deviceId,
                    payloadVersion = 2,
                    checksumSha256 = checksum,
                    encryptedPayload = encrypted?.ciphertextBase64,
                    payloadIv = encrypted?.ivBase64,
                    linesJson = if (encrypted == null) metadataJson else null
                )
            )
            com.example.data.sync.StockoraSyncScheduler.enqueueImmediateSync(appContext)
            return Result.success("QUEUED_OFFLINE:$offlineId")
        }

        return SmartTransferExecutor.executeOnline(
            db = db,
            appContext = appContext,
            uid = uid,
            company = company,
            direction = direction,
            sourceId = sourceId,
            sourceName = sourceName,
            destinationId = destinationId,
            destinationName = destinationName,
            lines = lines,
            notes = notes,
            actorName = actorName
        )
    }

    // --- CUSTOMERS ---

    suspend fun saveCustomer(
        company: CompanyDoc,
        customer: CustomerDoc,
        existingCustomers: List<CustomerDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val cusId = customer.id.ifBlank { "cus_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        return try {
            require(customer.name.trim().length >= 2) { "Customer name must be at least 2 characters." }
            val code = customer.customerCode.trim().uppercase().ifBlank { "CUS-${cusId.takeLast(4).uppercase()}" }
            val dup = existingCustomers.any {
                it.id != customer.id && (it.customerCode.equals(code, ignoreCase = true) ||
                    (it.name.trim().equals(customer.name.trim(), ignoreCase = true) && !customer.mobile.isNullOrBlank() && it.mobile == customer.mobile))
            }
            if (dup) {
                return Result.failure(IllegalStateException("Duplicate customer code '$code' or matching customer already exists."))
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val initBal = if (customer.id.isBlank() && customer.currentBalance == 0.0) customer.openingBalance else customer.currentBalance
            val clean = customer.copy(
                id = cusId,
                companyId = company.id,
                customerCode = code,
                currentBalance = initBal,
                memberUids = memberUids
            )
            val ref = db.collection("companies").document(company.id).collection("customers").document(cusId)
            if (customer.id.isBlank()) {
                ref.set(clean.toCreateMap()).await()
            } else {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                ref.update(map).await()
            }
            appendAudit(company.id, memberUids, actorName, "CUSTOMER_SAVED", "Customer", cusId, "Saved customer ${clean.name} ($code)")
            Result.success(cusId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- SALES, QUOTATIONS, UAE VAT BILLING & CUSTOMER PAYMENTS ---

    suspend fun saveOrFinalizeSalesOrder(
        company: CompanyDoc,
        order: SalesOrderDoc,
        existingOrders: List<SalesOrderDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val docId = order.id.ifBlank { "sal_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        return try {
            val targetType = SalesDocType.fromRaw(order.docType)
            require(order.items.isNotEmpty()) { "Add at least one line item." }
            if (targetType == SalesDocType.CANCELLED) {
                require(!order.cancellationReason.isNullOrBlank()) { "Cancellation reason is required." }
            }

            val computedLines = order.items.map { line ->
                SalesBillingCalculator.computeLineItem(
                    productId = line.productId,
                    productSku = line.productSku,
                    productName = line.productName,
                    quantity = line.quantity,
                    unitPrice = line.unitPrice,
                    discountAmount = line.discountAmount,
                    vatPercent = if (line.vatPercent > 0.0 || order.vatPercent == 0.0) line.vatPercent else order.vatPercent,
                    trackedItemId = line.trackedItemId
                )
            }
            val totals = SalesBillingCalculator.calculateOrderTotals(
                items = computedLines,
                orderDiscount = order.discountTotal,
                vatPercent = order.vatPercent,
                paidAmount = order.paidAmount
            )
            val docNo = order.docNumber.trim().ifBlank {
                SalesBillingCalculator.nextSequentialDocNumber(targetType, existingOrders)
            }
            val issueMs = order.issueEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            val dueMs = order.dueEpochMs.takeIf { it > 0L }
                ?: (issueMs + order.paymentTermsDays.coerceAtLeast(0) * 24L * 60L * 60L * 1000L)

            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val docRef = compRef.collection("salesOrders").document(docId)
            val cusRef = order.customerId?.takeIf { it.isNotBlank() }?.let { compRef.collection("customers").document(it) }
            val isNew = order.id.isBlank()

            val whId = order.warehouseId?.takeIf { it.isNotBlank() }
            db.runTransaction { tr ->
                val prevSnap = if (!isNew) tr.get(docRef) else null
                val prevOrder = prevSnap?.toObject(SalesOrderDoc::class.java)
                val wasStockDeducted = prevOrder?.stockDeducted == true
                val deltaSign = SalesBillingCalculator.stockDeltaSignForSalesDoc(targetType, wasStockDeducted)
                val cusSnap = cusRef?.let { tr.get(it) }
                val customer = cusSnap?.toObject(CustomerDoc::class.java)

                val whLoc = whId?.let { tr.get(compRef.collection("locations").document(it)).toObject(LocationDoc::class.java) }
                val prodSnaps = computedLines.associate { line ->
                    line.productId to tr.get(compRef.collection("products").document(line.productId))
                }
                val whBalSnaps = if (whId != null) {
                    computedLines.associate { line ->
                        line.productId to tr.get(compRef.collection("warehouseStock").document("${whId}_${line.productId}"))
                    }
                } else emptyMap()

                var nextStockDeducted = wasStockDeducted

                if (deltaSign < 0 && !wasStockDeducted) {
                    // Single stock deduction on Sales Invoice / Delivery Order
                    for (line in computedLines) {
                        if (line.quantity <= 0L) continue
                        val prodRef = compRef.collection("products").document(line.productId)
                        val prod = prodSnaps[line.productId]?.toObject(ProductDoc::class.java)
                            ?: throw IllegalStateException("Product ${line.productName} not found.")
                        val newStock = prod.stockQuantity - line.quantity
                        if (newStock < 0L) {
                            throw IllegalStateException("Insufficient stock for ${prod.name} (available: ${prod.stockQuantity}, needed: ${line.quantity})")
                        }
                        tr.update(prodRef, mapOf("stockQuantity" to newStock, "updatedAt" to FieldValue.serverTimestamp()))
                        if (whId != null && whLoc != null) {
                            val existingWh = whBalSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                            val nextWhQty = ((existingWh?.quantity ?: prod.stockQuantity) - line.quantity).coerceAtLeast(0L)
                            tr.set(
                                compRef.collection("warehouseStock").document("${whId}_${prod.id}"),
                                WarehouseStockBalanceDoc(
                                    id = "${whId}_${prod.id}",
                                    companyId = company.id,
                                    locationId = whId,
                                    locationCode = whLoc.code.ifBlank { whId.take(12) },
                                    locationName = whLoc.name.ifBlank { existingWh?.locationName?.ifBlank { whId } ?: whId },
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = nextWhQty,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                        }
                        val movId = "mov_sal_${docId}_${line.productId}".take(120)
                        val movement = StockMovementDoc(
                            companyId = company.id,
                            movementType = StockMovementType.SALE_OUT.name,
                            productId = prod.id,
                            productSku = prod.sku,
                            productName = prod.name,
                            itemId = line.trackedItemId,
                            qtyIn = 0L,
                            qtyOut = line.quantity,
                            previousStock = prod.stockQuantity,
                            newStock = newStock,
                            unitCost = prod.costPrice,
                            fromLocationId = whId,
                            referenceType = targetType.name,
                            referenceId = docId,
                            referenceNo = docNo,
                            idempotencyKey = movId,
                            notes = "${targetType.label} to ${order.customerName}",
                            createdByUid = uid,
                            createdByName = actorName,
                            memberUids = memberUids
                        )
                        tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                    }
                    nextStockDeducted = true
                } else if (deltaSign > 0 && !wasStockDeducted) {
                    // Sales Return adds stock back cleanly
                    for (line in computedLines) {
                        if (line.quantity <= 0L) continue
                        val prodRef = compRef.collection("products").document(line.productId)
                        val prod = prodSnaps[line.productId]?.toObject(ProductDoc::class.java)
                            ?: throw IllegalStateException("Product ${line.productName} not found.")
                        val newStock = prod.stockQuantity + line.quantity
                        tr.update(prodRef, mapOf("stockQuantity" to newStock, "updatedAt" to FieldValue.serverTimestamp()))
                        if (whId != null && whLoc != null) {
                            val existingWh = whBalSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                            val nextWhQty = (existingWh?.quantity ?: 0L) + line.quantity
                            tr.set(
                                compRef.collection("warehouseStock").document("${whId}_${prod.id}"),
                                WarehouseStockBalanceDoc(
                                    id = "${whId}_${prod.id}",
                                    companyId = company.id,
                                    locationId = whId,
                                    locationCode = whLoc.code.ifBlank { whId.take(12) },
                                    locationName = whLoc.name.ifBlank { existingWh?.locationName?.ifBlank { whId } ?: whId },
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = nextWhQty,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                        }
                        val movId = "mov_sret_${docId}_${line.productId}".take(120)
                        val movement = StockMovementDoc(
                            companyId = company.id,
                            movementType = StockMovementType.SALES_RETURN.name,
                            productId = prod.id,
                            productSku = prod.sku,
                            productName = prod.name,
                            itemId = line.trackedItemId,
                            qtyIn = line.quantity,
                            qtyOut = 0L,
                            previousStock = prod.stockQuantity,
                            newStock = newStock,
                            unitCost = prod.costPrice,
                            toLocationId = whId,
                            referenceType = SalesDocType.SALES_RETURN.name,
                            referenceId = docId,
                            referenceNo = docNo,
                            idempotencyKey = movId,
                            notes = "Sales Return from ${order.customerName}",
                            createdByUid = uid,
                            createdByName = actorName,
                            memberUids = memberUids
                        )
                        tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                    }
                    nextStockDeducted = true
                } else if (targetType == SalesDocType.CANCELLED && wasStockDeducted) {
                    // Restore deducted stock on authorized cancellation
                    for (line in computedLines) {
                        if (line.quantity <= 0L) continue
                        val prodRef = compRef.collection("products").document(line.productId)
                        val prod = prodSnaps[line.productId]?.toObject(ProductDoc::class.java) ?: continue
                        val newStock = prod.stockQuantity + line.quantity
                        tr.update(prodRef, mapOf("stockQuantity" to newStock, "updatedAt" to FieldValue.serverTimestamp()))
                        if (whId != null && whLoc != null) {
                            val existingWh = whBalSnaps[line.productId]?.toObject(WarehouseStockBalanceDoc::class.java)
                            val nextWhQty = (existingWh?.quantity ?: 0L) + line.quantity
                            tr.set(
                                compRef.collection("warehouseStock").document("${whId}_${prod.id}"),
                                WarehouseStockBalanceDoc(
                                    id = "${whId}_${prod.id}",
                                    companyId = company.id,
                                    locationId = whId,
                                    locationCode = whLoc.code.ifBlank { whId.take(12) },
                                    locationName = whLoc.name.ifBlank { existingWh?.locationName?.ifBlank { whId } ?: whId },
                                    productId = prod.id,
                                    productSku = prod.sku,
                                    productName = prod.name,
                                    quantity = nextWhQty,
                                    memberUids = memberUids
                                ).toCreateMap()
                            )
                        }
                        val movId = "mov_scanc_${docId}_${line.productId}".take(120)
                        val movement = StockMovementDoc(
                            companyId = company.id,
                            movementType = StockMovementType.SALES_RETURN.name,
                            productId = prod.id,
                            productSku = prod.sku,
                            productName = prod.name,
                            qtyIn = line.quantity,
                            qtyOut = 0L,
                            previousStock = prod.stockQuantity,
                            newStock = newStock,
                            unitCost = prod.costPrice,
                            toLocationId = whId,
                            referenceType = "SalesCancellation",
                            referenceId = docId,
                            referenceNo = docNo,
                            idempotencyKey = movId,
                            notes = "Cancelled ${order.cancellationReason}",
                            createdByUid = uid,
                            createdByName = actorName,
                            memberUids = memberUids
                        )
                        tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                    }
                    nextStockDeducted = false
                }

                // Update customer ledger balance only on financial docs (Invoice / Delivery Order / Return / Credit Note)
                if (cusRef != null && customer != null) {
                    val prevPosted = prevOrder != null && SalesDocType.fromRaw(prevOrder.docType) in setOf(
                        SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER
                    )
                    if (targetType in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER) && !prevPosted) {
                        val addedUnpaid = (totals.grandTotal - order.paidAmount.coerceIn(0.0, totals.grandTotal)).coerceAtLeast(0.0)
                        tr.update(
                            cusRef,
                            mapOf(
                                "totalInvoiced" to PurchaseCalculator.round2(customer.totalInvoiced + totals.grandTotal),
                                "totalPaid" to PurchaseCalculator.round2(customer.totalPaid + order.paidAmount.coerceIn(0.0, totals.grandTotal)),
                                "currentBalance" to PurchaseCalculator.round2(customer.currentBalance + addedUnpaid),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else if (targetType in setOf(SalesDocType.SALES_RETURN, SalesDocType.CREDIT_NOTE) && prevOrder == null) {
                        tr.update(
                            cusRef,
                            mapOf(
                                "currentBalance" to PurchaseCalculator.round2((customer.currentBalance - totals.grandTotal).coerceAtLeast(0.0)),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else if (targetType == SalesDocType.CANCELLED && prevPosted) {
                        val open = (prevOrder.grandTotal - prevOrder.paidAmount).coerceAtLeast(0.0)
                        tr.update(
                            cusRef,
                            mapOf(
                                "currentBalance" to PurchaseCalculator.round2((customer.currentBalance - open).coerceAtLeast(0.0)),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }

                val cleanOrder = order.copy(
                    id = docId,
                    companyId = company.id,
                    docNumber = docNo,
                    docType = targetType.name,
                    issueEpochMs = issueMs,
                    dueEpochMs = dueMs,
                    subtotal = totals.subtotal,
                    discountTotal = totals.discountTotal,
                    taxableAmount = totals.taxableAmount,
                    vatAmount = totals.vatAmount,
                    grandTotal = totals.grandTotal,
                    paidAmount = order.paidAmount.coerceIn(0.0, totals.grandTotal),
                    paymentStatus = totals.paymentStatus,
                    stockDeducted = nextStockDeducted,
                    items = computedLines,
                    createdByUid = prevOrder?.createdByUid ?: uid,
                    createdByName = prevOrder?.createdByName ?: actorName,
                    memberUids = memberUids
                )
                if (prevSnap == null || !prevSnap.exists()) {
                    tr.set(docRef, cleanOrder.toCreateMap())
                } else {
                    val map = cleanOrder.toCreateMap().toMutableMap()
                    map.remove("createdAt")
                    tr.update(docRef, map)
                }
            }.await()

            appendAudit(company.id, memberUids, actorName, "SALES_${targetType.name}", "SalesOrder", docId, "${targetType.label} $docNo (${formatMoney(totals.grandTotal, company.currencyCode)})")
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordCustomerPayment(
        company: CompanyDoc,
        payment: PaymentDoc,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        if (payment.amount <= 0.0) return Result.failure(IllegalArgumentException("Amount must be greater than zero."))
        val payId = "pay_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        return try {
            val kind = PaymentEntryKind.fromRaw(payment.entryKind)
            val method = PaymentMethodType.fromRaw(payment.method)
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val cusRef = payment.customerId?.takeIf { it.isNotBlank() }?.let { compRef.collection("customers").document(it) }
            val ordRef = payment.salesOrderId?.takeIf { it.isNotBlank() }?.let { compRef.collection("salesOrders").document(it) }
            val accRef = payment.financeAccountId?.takeIf { it.isNotBlank() }?.let { compRef.collection("financeAccounts").document(it) }
            val receiptNo = payment.receiptNumber.trim().ifBlank { "RCP-${payId.takeLast(5).uppercase()}" }

            db.runTransaction { tr ->
                val cus = cusRef?.let { tr.get(it).toObject(CustomerDoc::class.java) }
                val ord = ordRef?.let { tr.get(it).toObject(SalesOrderDoc::class.java) }
                val acc = accRef?.let { tr.get(it).toObject(FinanceAccountDoc::class.java) }

                if (cusRef != null && cus != null) {
                    val newBal = when (kind) {
                        PaymentEntryKind.RECEIPT, PaymentEntryKind.ADVANCE ->
                            PurchaseCalculator.round2((cus.currentBalance - payment.amount).coerceAtLeast(0.0))
                        PaymentEntryKind.REFUND ->
                            PurchaseCalculator.round2(cus.currentBalance + payment.amount)
                    }
                    val newPaid = when (kind) {
                        PaymentEntryKind.RECEIPT, PaymentEntryKind.ADVANCE ->
                            PurchaseCalculator.round2(cus.totalPaid + payment.amount)
                        PaymentEntryKind.REFUND ->
                            PurchaseCalculator.round2((cus.totalPaid - payment.amount).coerceAtLeast(0.0))
                    }
                    tr.update(cusRef, mapOf("currentBalance" to newBal, "totalPaid" to newPaid, "updatedAt" to FieldValue.serverTimestamp()))
                }

                if (ordRef != null && ord != null && kind == PaymentEntryKind.RECEIPT) {
                    val nextPaid = PurchaseCalculator.round2((ord.paidAmount + payment.amount).coerceAtMost(ord.grandTotal))
                    val payStatus = when {
                        ord.grandTotal - nextPaid <= 0.01 -> "PAID"
                        nextPaid > 0.0 -> "PARTIAL"
                        else -> "UNPAID"
                    }
                    tr.update(ordRef, mapOf("paidAmount" to nextPaid, "paymentStatus" to payStatus, "updatedAt" to FieldValue.serverTimestamp()))
                }

                if (accRef != null && acc != null) {
                    val finType = if (kind == PaymentEntryKind.REFUND) FinanceEntryType.REFUND else FinanceEntryType.PAYMENT_IN
                    val delta = FinanceAccountingLogic.signedDeltaForEntry(finType, payment.amount)
                    val newAccBal = PurchaseCalculator.round2(acc.currentBalance + delta)
                    tr.update(accRef, mapOf("currentBalance" to newAccBal, "updatedAt" to FieldValue.serverTimestamp()))
                    val finId = "fin_${payId}"
                    val entry = FinancialEntryDoc(
                        companyId = company.id,
                        voucherNo = receiptNo,
                        entryType = finType.name,
                        accountId = acc.id,
                        accountName = acc.accountName,
                        amount = payment.amount,
                        signedDelta = delta,
                        paymentMethod = method.name,
                        linkedPartyId = payment.customerId,
                        linkedPartyName = payment.customerName,
                        approvalStatus = FinanceApprovalStatus.POSTED.name,
                        entryEpochMs = payment.paymentEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        notes = payment.notes ?: "${kind.label} (${method.label})",
                        createdByUid = uid,
                        createdByName = actorName,
                        memberUids = memberUids
                    )
                    tr.set(compRef.collection("financialEntries").document(finId), entry.toCreateMap())
                }

                val cleanPay = payment.copy(
                    id = payId,
                    companyId = company.id,
                    receiptNumber = receiptNo,
                    entryKind = kind.name,
                    method = method.name,
                    paymentEpochMs = payment.paymentEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    createdByUid = uid,
                    createdByName = actorName,
                    memberUids = memberUids
                )
                tr.set(compRef.collection("payments").document(payId), cleanPay.toCreateMap())
            }.await()

            appendAudit(company.id, memberUids, actorName, "PAYMENT_${kind.name}", "Payment", payId, "$receiptNo ${formatMoney(payment.amount, company.currencyCode)} (${method.label})")
            Result.success(payId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- DELIVERIES, DRIVER POD & EMPTY RETURNS ---

    suspend fun saveDelivery(
        company: CompanyDoc,
        delivery: DeliveryDoc,
        existingDeliveries: List<DeliveryDoc>,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val delId = delivery.id.ifBlank { "del_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        return try {
            require(delivery.customerName.isNotBlank()) { "Customer name is required." }
            val delNo = delivery.deliveryNumber.trim().ifBlank {
                val maxExisting = existingDeliveries
                    .asSequence()
                    .filter { it.deliveryNumber.startsWith("DEL-") }
                    .mapNotNull { it.deliveryNumber.removePrefix("DEL-").toIntOrNull() }
                    .maxOrNull() ?: 0
                String.format(java.util.Locale.US, "DEL-%05d", maxExisting + 1)
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val clean = delivery.copy(
                id = delId,
                companyId = company.id,
                deliveryNumber = delNo,
                scheduledEpochMs = delivery.scheduledEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                createdByUid = delivery.createdByUid.ifBlank { uid },
                memberUids = memberUids
            )
            val ref = db.collection("companies").document(company.id).collection("deliveries").document(delId)
            if (delivery.id.isBlank()) {
                ref.set(clean.toCreateMap()).await()
            } else {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                ref.update(map).await()
            }
            appendAudit(company.id, memberUids, actorName, "DELIVERY_SAVED", "Delivery", delId, "Delivery $delNo (${DeliveryStatus.fromRaw(clean.status).label})")
            Result.success(delId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateDeliveryProgressAndPod(
        company: CompanyDoc,
        delivery: DeliveryDoc,
        targetStatus: DeliveryStatus,
        updatedItems: List<DeliveryLineItem>,
        qrValidated: Boolean,
        failedReason: String?,
        podSignatureRef: String?,
        podPhotoRef: String?,
        podLat: Double?,
        podLng: Double?,
        podConsentRecorded: Boolean,
        podNotes: String?,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val currentStatus = DeliveryStatus.fromRaw(delivery.status)
        val validation = VehicleDeliveryLogic.validateDeliveryTransition(
            currentStatus = currentStatus,
            targetStatus = targetStatus,
            failedReason = failedReason,
            podConfirmed = podConsentRecorded ||
                !podSignatureRef.isNullOrBlank() ||
                !podPhotoRef.isNullOrBlank() ||
                delivery.podConsentRecorded ||
                !delivery.podSignatureRef.isNullOrBlank() ||
                !delivery.podPhotoRef.isNullOrBlank()
        )
        if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)

        if (!isNetworkConnected()) {
            val offId = "odel_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val firstDelivered = updatedItems.sumOf { it.deliveredQty }
            dao.upsertOfflineDeliveryUpdate(
                OfflineDeliveryUpdateEntity(
                    clientOfflineId = offId,
                    companyId = company.id,
                    deliveryId = delivery.id,
                    targetStatus = targetStatus.name,
                    deliveredQty = firstDelivered,
                    failedReason = failedReason,
                    podSignatureRef = podSignatureRef,
                    podSignatureSha256 = null,
                    podPhotoRef = podPhotoRef,
                    podPhotoSha256 = null,
                    podLatitude = podLat,
                    podLongitude = podLng,
                    podConsentCaptured = podConsentRecorded,
                    podNotes = podNotes,
                    capturedEpochMs = System.currentTimeMillis(),
                    updatedByUid = uid
                )
            )
            com.example.data.sync.StockoraSyncScheduler.enqueueImmediateSync(appContext)
            return Result.success("QUEUED_OFFLINE:$offId")
        }

        return try {
            val updated = delivery.copy(
                status = targetStatus.name,
                qrValidated = qrValidated || delivery.qrValidated,
                items = updatedItems,
                failedReason = failedReason ?: delivery.failedReason,
                podSignatureRef = podSignatureRef ?: delivery.podSignatureRef,
                podPhotoRef = podPhotoRef ?: delivery.podPhotoRef,
                podLatitude = podLat ?: delivery.podLatitude,
                podLongitude = podLng ?: delivery.podLongitude,
                podTimestampMs = if (targetStatus in setOf(DeliveryStatus.DELIVERED, DeliveryStatus.PARTIALLY_DELIVERED)) System.currentTimeMillis() else delivery.podTimestampMs,
                podConsentRecorded = podConsentRecorded || delivery.podConsentRecorded,
                podNotes = podNotes ?: delivery.podNotes
            )
            val map = updated.toCreateMap().toMutableMap()
            map.remove("createdAt")
            db.collection("companies").document(company.id).collection("deliveries").document(delivery.id)
                .update(map).await()
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            appendAudit(company.id, memberUids, actorName, "DELIVERY_${targetStatus.name}", "Delivery", delivery.id, "Delivery ${delivery.deliveryNumber} -> ${targetStatus.label}")
            Result.success(delivery.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordDeliveryEmptyReturn(
        company: CompanyDoc,
        delivery: DeliveryDoc,
        emptyQuantitiesByProductId: Map<String, Long>,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(emptyQuantitiesByProductId.values.any { it > 0L }) {
                "Enter at least one empty cylinder/unit return quantity."
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val delRef = compRef.collection("deliveries").document(delivery.id)
            val updatedLines = delivery.items.map { item ->
                val ret = emptyQuantitiesByProductId[item.productId]?.coerceAtLeast(0L) ?: item.emptyReturnedQty
                item.copy(emptyReturnedQty = ret)
            }

            db.runTransaction { tr ->
                val vehId = delivery.vehicleId?.takeIf { it.isNotBlank() }
                for (line in updatedLines) {
                    val qty = emptyQuantitiesByProductId[line.productId] ?: 0L
                    if (qty <= 0L) continue
                    if (vehId != null) {
                        val balId = "${vehId}_${line.productId}"
                        val balRef = compRef.collection("vehicleStock").document(balId)
                        val bal = tr.get(balRef).toObject(VehicleStockBalanceDoc::class.java)
                        val nextEmpty = (bal?.emptyReturnQty ?: 0L) + qty
                        val balDoc = (bal ?: VehicleStockBalanceDoc(
                            companyId = company.id,
                            vehicleId = vehId,
                            registrationNumber = delivery.vehicleRegNo.orEmpty().ifBlank { vehId },
                            productId = line.productId,
                            productSku = line.productSku,
                            productName = line.productName,
                            memberUids = memberUids
                        )).copy(emptyReturnQty = nextEmpty, memberUids = memberUids)
                        tr.set(balRef, balDoc.toCreateMap())
                    }
                    val movId = "mov_eret_${delivery.id}_${line.productId}".take(120)
                    val movement = StockMovementDoc(
                        companyId = company.id,
                        movementType = StockMovementType.EMPTY_RETURN.name,
                        productId = line.productId,
                        productSku = line.productSku,
                        productName = line.productName,
                        qtyIn = qty,
                        qtyOut = 0L,
                        previousStock = 0L,
                        newStock = qty,
                        unitCost = 0.0,
                        toLocationId = vehId,
                        referenceType = "DeliveryEmptyReturn",
                        referenceId = delivery.id,
                        referenceNo = delivery.deliveryNumber,
                        idempotencyKey = movId,
                        notes = "Empty return collected from ${delivery.customerName}",
                        createdByUid = uid,
                        createdByName = actorName,
                        memberUids = memberUids
                    )
                    tr.set(compRef.collection("stockMovements").document(movId), movement.toCreateMap())
                }

                val lineMaps = updatedLines.map { l ->
                    mapOf(
                        "productId" to l.productId,
                        "productSku" to l.productSku.take(64),
                        "productName" to l.productName.take(120),
                        "scheduledQty" to l.scheduledQty,
                        "deliveredQty" to l.deliveredQty,
                        "emptyReturnedQty" to l.emptyReturnedQty,
                        "trackedItemId" to l.trackedItemId
                    ).filterValues { it != null }
                }
                tr.update(
                    delRef,
                    mapOf(
                        "items" to lineMaps,
                        "emptyReturnRecorded" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }.await()

            appendAudit(company.id, memberUids, actorName, "DELIVERY_EMPTY_RETURN", "Delivery", delivery.id, "Empty returns recorded for ${delivery.deliveryNumber}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncOfflineDeliveryUpdates(company: CompanyDoc, deliveries: List<DeliveryDoc>, actorName: String): Result<Int> {
        if (!isNetworkConnected()) return Result.failure(IllegalStateException("Offline"))
        val pending = dao.getPendingOfflineDeliveryUpdates(company.id)
        var synced = 0
        for (item in pending) {
            val target = deliveries.firstOrNull { it.id == item.deliveryId } ?: continue
            val nextStatus = DeliveryStatus.fromRaw(item.targetStatus)
            val res = updateDeliveryProgressAndPod(
                company = company,
                delivery = target,
                targetStatus = nextStatus,
                updatedItems = target.items,
                qrValidated = target.qrValidated,
                failedReason = item.failedReason,
                podSignatureRef = item.podSignatureRef,
                podPhotoRef = item.podPhotoRef,
                podLat = item.podLatitude,
                podLng = item.podLongitude,
                podConsentRecorded = item.podConsentCaptured,
                podNotes = item.podNotes,
                actorName = actorName
            )
            if (res.isSuccess) {
                dao.deleteOfflineDeliveryUpdate(item.clientOfflineId)
                synced++
            } else {
                dao.updateOfflineDeliveryState(item.clientOfflineId, "FAILED", res.exceptionOrNull()?.localizedMessage)
            }
        }
        return Result.success(synced)
    }

    // --- BUSINESS ACCOUNTS, EXPENSES & DAILY CASH CLOSING ---

    suspend fun saveFinanceAccount(company: CompanyDoc, account: FinanceAccountDoc, actorName: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val accId = account.id.ifBlank { "acc_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        return try {
            require(account.accountName.trim().length >= 2) { "Account name is required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val initBal = if (account.id.isBlank() && account.currentBalance == 0.0) account.openingBalance else account.currentBalance
            val clean = account.copy(
                id = accId,
                companyId = company.id,
                currentBalance = initBal,
                memberUids = memberUids
            )
            val ref = db.collection("companies").document(company.id).collection("financeAccounts").document(accId)
            if (account.id.isBlank()) {
                ref.set(clean.toCreateMap()).await()
            } else {
                val map = clean.toCreateMap().toMutableMap()
                map.remove("createdAt")
                ref.update(map).await()
            }
            appendAudit(company.id, memberUids, actorName, "ACCOUNT_SAVED", "FinanceAccount", accId, "Saved account ${clean.accountName}")
            Result.success(accId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordFinancialEntry(
        company: CompanyDoc,
        entry: FinancialEntryDoc,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val entryId = "fin_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        return try {
            val type = FinanceEntryType.fromRaw(entry.entryType)
            val status = FinanceApprovalStatus.fromRaw(entry.approvalStatus)
            require(entry.accountId.isNotBlank()) { "Select a Cash or Bank account." }
            if (type != FinanceEntryType.DAILY_CLOSING) {
                require(entry.amount > 0.0) { "Amount must be greater than zero." }
            }
            val signedDelta = FinanceAccountingLogic.signedDeltaForEntry(type, entry.amount)
            val voucher = entry.voucherNo.trim().ifBlank { "VCH-${entryId.takeLast(5).uppercase()}" }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val accRef = compRef.collection("financeAccounts").document(entry.accountId)

            db.runTransaction { tr ->
                val acc = tr.get(accRef).toObject(FinanceAccountDoc::class.java)
                    ?: throw IllegalStateException("Selected account does not exist.")
                if (status in setOf(FinanceApprovalStatus.POSTED, FinanceApprovalStatus.APPROVED) && signedDelta != 0.0) {
                    val nextBal = PurchaseCalculator.round2(acc.currentBalance + signedDelta)
                    tr.update(accRef, mapOf("currentBalance" to nextBal, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val clean = entry.copy(
                    id = entryId,
                    companyId = company.id,
                    voucherNo = voucher,
                    entryType = type.name,
                    accountName = acc.accountName,
                    signedDelta = signedDelta,
                    approvalStatus = status.name,
                    entryEpochMs = entry.entryEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    createdByUid = uid,
                    createdByName = actorName,
                    memberUids = memberUids
                )
                tr.set(compRef.collection("financialEntries").document(entryId), clean.toCreateMap())
            }.await()

            appendAudit(company.id, memberUids, actorName, "FIN_${type.name}", "FinancialEntry", entryId, "$voucher ${type.label}: ${formatMoney(entry.amount, company.currencyCode)}")
            Result.success(entryId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun approveOrRejectFinancialEntry(
        company: CompanyDoc,
        entry: FinancialEntryDoc,
        approve: Boolean,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val currentStatus = FinanceApprovalStatus.fromRaw(entry.approvalStatus)
            require(currentStatus == FinanceApprovalStatus.PENDING) { "Only pending entries can be approved or rejected." }
            val nextStatus = if (approve) FinanceApprovalStatus.APPROVED else FinanceApprovalStatus.REJECTED
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val compRef = db.collection("companies").document(company.id)
            val entryRef = compRef.collection("financialEntries").document(entry.id)
            val accRef = compRef.collection("financeAccounts").document(entry.accountId)

            db.runTransaction { tr ->
                val acc = tr.get(accRef).toObject(FinanceAccountDoc::class.java)
                if (approve && acc != null && entry.signedDelta != 0.0) {
                    tr.update(accRef, mapOf("currentBalance" to PurchaseCalculator.round2(acc.currentBalance + entry.signedDelta), "updatedAt" to FieldValue.serverTimestamp()))
                }
                tr.update(entryRef, mapOf("approvalStatus" to nextStatus.name, "updatedAt" to FieldValue.serverTimestamp()))
            }.await()

            appendAudit(company.id, memberUids, actorName, "FIN_${nextStatus.name}", "FinancialEntry", entry.id, "${nextStatus.label} ${entry.voucherNo}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun reverseFinancialEntry(
        company: CompanyDoc,
        original: FinancialEntryDoc,
        reason: String,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val revId = "rev_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val reversal = FinanceAccountingLogic.buildReversalEntry(
                original = original,
                reason = reason,
                actorUid = uid,
                actorName = actorName,
                memberUids = memberUids
            ).copy(id = revId)

            val compRef = db.collection("companies").document(company.id)
            val origRef = compRef.collection("financialEntries").document(original.id)
            val revRef = compRef.collection("financialEntries").document(revId)
            val accRef = compRef.collection("financeAccounts").document(original.accountId)

            db.runTransaction { tr ->
                val acc = tr.get(accRef).toObject(FinanceAccountDoc::class.java)
                val wasPosted = FinanceApprovalStatus.fromRaw(original.approvalStatus) in setOf(
                    FinanceApprovalStatus.POSTED, FinanceApprovalStatus.APPROVED
                )
                if (wasPosted && acc != null && reversal.signedDelta != 0.0) {
                    tr.update(accRef, mapOf("currentBalance" to PurchaseCalculator.round2(acc.currentBalance + reversal.signedDelta), "updatedAt" to FieldValue.serverTimestamp()))
                }
                tr.update(origRef, mapOf("approvalStatus" to FinanceApprovalStatus.REVERSED.name, "updatedAt" to FieldValue.serverTimestamp()))
                tr.set(revRef, reversal.toCreateMap())
            }.await()

            appendAudit(company.id, memberUids, actorName, "FIN_REVERSED", "FinancialEntry", original.id, "Reversed ${original.voucherNo}: $reason")
            Result.success(revId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun appendAudit(
        companyId: String,
        memberUids: List<String>,
        actorName: String,
        action: String,
        entityType: String,
        entityId: String,
        summary: String,
        previousValue: String? = null,
        newValue: String? = null,
        transactionRef: String? = null
    ) {
        val uid = auth.currentUser?.uid ?: return
        val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val log = AuditLogDoc(
            companyId = companyId,
            actorUid = uid,
            actorName = actorName,
            action = action,
            entityType = entityType,
            entityId = entityId,
            summary = summary,
            previousValue = previousValue,
            newValue = newValue,
            deviceId = deviceMeta.deviceId,
            deviceModel = deviceMeta.deviceName,
            transactionRef = transactionRef,
            memberUids = memberUids
        )
        runCatching {
            db.collection("companies").document(companyId).collection("auditLogs").document(logId)
                .set(log.toCreateMap()).await()
        }
    }
}
