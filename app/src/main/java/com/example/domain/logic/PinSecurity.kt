package com.example.domain.logic

import com.example.domain.model.CompanyDoc
import com.example.domain.model.CompanyMemberDoc
import com.example.domain.model.CompanyRole
import com.example.domain.model.StaffAccountStatus
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class PinStatus(val label: String) {
    PIN_SET("PIN SET"),
    NO_PIN("NO PIN"),
    LOCKED("LOCKED")
}

enum class PasswordStatus(val label: String) {
    PASSWORD_SET("PASSWORD SET"),
    NO_PASSWORD("NO PASSWORD"),
    LOCKED("LOCKED")
}

data class AccountActionEligibility(
    val allowed: Boolean,
    val reason: String? = null
)

data class PinAttemptEvaluation(
    val allowed: Boolean,
    val pinMatched: Boolean,
    val updatedFailedAttempts: Int,
    val lockedUntilEpochMs: Long?,
    val message: String
)

object PinSecurity {
    private val secureRandom = SecureRandom()
    private const val PBKDF2_PREFIX = "pbkdf2"
    private const val PBKDF2_ITERATIONS = 12000
    private const val PASSWORD_PBKDF2_ITERATIONS = 100000
    private const val PBKDF2_KEY_LEN_BITS = 256
    private const val EMP_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    const val MIN_PASSWORD_LENGTH = 6
    const val MAX_PASSWORD_LENGTH = 64
    const val MAX_FAILED_ATTEMPTS = 5
    const val LOCKOUT_DURATION_MS = 15L * 60L * 1000L
    const val PIN_SESSION_TTL_MS = 12L * 60L * 60L * 1000L

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun generateMemberUid(): String {
        val bytes = ByteArray(6)
        secureRandom.nextBytes(bytes)
        return "usr_${bytes.joinToString("") { "%02x".format(it) }}"
    }

    fun normalizeEmployeeId(rawId: String?): String =
        rawId.orEmpty().trim().uppercase().replace(Regex("[^A-Z0-9_-]"), "").take(32)

    fun normalizeUsername(rawUsername: String?): String =
        rawUsername.orEmpty().trim().lowercase().replace(Regex("[^a-z0-9._-]"), "").take(40)

    fun isValidUsernameFormat(rawUsername: String): Boolean {
        val clean = rawUsername.trim()
        if (clean.isEmpty()) return true
        return clean.lowercase().matches(Regex("^[a-z0-9._-]{3,40}$"))
    }

    fun generateGlobalEmployeeId(
        companyId: String,
        existingMembers: List<CompanyMemberDoc> = emptyList()
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(companyId.toByteArray(Charsets.UTF_8))
        val compCode = digest.take(2).joinToString("") { "%02X".format(it) }.take(3)
        val used = existingMembers.mapNotNull { it.employeeId?.trim()?.uppercase() }.toHashSet()
        repeat(16) {
            val bytes = ByteArray(4)
            secureRandom.nextBytes(bytes)
            val suffix = bytes.joinToString("") { b ->
                val idx = (b.toInt() and 0xFF) % EMP_ALPHABET.length
                EMP_ALPHABET[idx].toString()
            }
            val candidate = "STK-$compCode-$suffix"
            if (candidate !in used) return candidate
        }
        val fallbackBytes = ByteArray(3)
        secureRandom.nextBytes(fallbackBytes)
        return "STK-$compCode-${fallbackBytes.joinToString("") { "%02X".format(it) }}"
    }

    fun getPinStatus(
        member: CompanyMemberDoc,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PinStatus {
        val lockedUntil = member.lockedUntilEpochMs
        if (lockedUntil != null && lockedUntil > nowEpochMs) {
            return PinStatus.LOCKED
        }
        return if (!member.pinHash.isNullOrBlank() && !member.pinSalt.isNullOrBlank()) {
            PinStatus.PIN_SET
        } else {
            PinStatus.NO_PIN
        }
    }

    fun getPasswordStatus(
        member: CompanyMemberDoc,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PasswordStatus {
        val lockedUntil = member.lockedUntilEpochMs
        if (lockedUntil != null && lockedUntil > nowEpochMs) {
            return PasswordStatus.LOCKED
        }
        return if (!member.passwordHash.isNullOrBlank() && !member.passwordSalt.isNullOrBlank()) {
            PasswordStatus.PASSWORD_SET
        } else {
            PasswordStatus.NO_PASSWORD
        }
    }

    fun isSessionExpired(
        sessionExpiresAtEpochMs: Long?,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean = sessionExpiresAtEpochMs != null && sessionExpiresAtEpochMs > 0L && nowEpochMs > sessionExpiresAtEpochMs

    fun isValidPinFormat(pin: String): Boolean {
        val clean = pin.trim()
        return clean.length in 4..8 && clean.all { it.isDigit() }
    }

    fun validateNewPinWithConfirmation(pin: String, confirmPin: String): String? {
        val cleanPin = pin.trim()
        val cleanConfirm = confirmPin.trim()
        if (!isValidPinFormat(cleanPin)) return "PIN must be 4 to 8 numeric digits."
        if (cleanPin != cleanConfirm) return "PIN and Confirm PIN do not match."
        return null
    }

    fun isValidPasswordFormat(password: String): Boolean {
        if (password.isBlank()) return false
        if (password.length !in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH) return false
        return password.none { it.isISOControl() }
    }

    fun validateNewPasswordWithConfirmation(password: String, confirmPassword: String): String? {
        if (!isValidPasswordFormat(password)) {
            return "Password must be $MIN_PASSWORD_LENGTH to $MAX_PASSWORD_LENGTH characters."
        }
        if (password != confirmPassword) {
            return "Password and Confirm Password do not match."
        }
        return null
    }

    /**
     * Generates a strong salted PBKDF2WithHmacSHA256 hash (`pbkdf2$12000$<hex>`).
     * Never stores or logs plaintext PINs.
     */
    fun hashPin(pin: String, salt: String): String {
        val clean = pin.trim()
        require(isValidPinFormat(clean)) {
            "PIN must be 4 to 8 digits."
        }
        val spec = PBEKeySpec(
            clean.toCharArray(),
            salt.toByteArray(Charsets.UTF_8),
            PBKDF2_ITERATIONS,
            PBKDF2_KEY_LEN_BITS
        )
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = factory.generateSecret(spec).encoded
            "$PBKDF2_PREFIX$$PBKDF2_ITERATIONS$${derived.joinToString("") { "%02x".format(it) }}"
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * Generates a strong salted PBKDF2WithHmacSHA256 hash (`pbkdf2$100000$<hex>`) for individual passwords.
     * Never stores or logs plaintext passwords.
     */
    fun hashPassword(password: String, salt: String): String {
        require(isValidPasswordFormat(password)) {
            "Password must be $MIN_PASSWORD_LENGTH to $MAX_PASSWORD_LENGTH characters."
        }
        val spec = PBEKeySpec(
            password.toCharArray(),
            salt.toByteArray(Charsets.UTF_8),
            PASSWORD_PBKDF2_ITERATIONS,
            PBKDF2_KEY_LEN_BITS
        )
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = factory.generateSecret(spec).encoded
            "$PBKDF2_PREFIX$$PASSWORD_PBKDF2_ITERATIONS$${derived.joinToString("") { "%02x".format(it) }}"
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * Legacy v2 SHA-256 verification preserved purely for backward compatibility with existing accounts
     * so existing user PINs are never reset or broken during an in-place app update.
     */
    internal fun hashLegacySha256(pin: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = "$salt:$pin".toByteArray(Charsets.UTF_8)
        return digest.digest(input).joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, storedHash: String?, storedSalt: String?): Boolean {
        val cleanPin = pin.trim()
        if (storedHash.isNullOrBlank() || storedSalt.isNullOrBlank()) return false
        if (cleanPin.length !in 4..8 || !cleanPin.all { it.isDigit() }) return false
        return if (storedHash.startsWith("$PBKDF2_PREFIX$")) {
            val parts = storedHash.split("$")
            val iterations = parts.getOrNull(1)?.toIntOrNull() ?: return false
            val expectedHex = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: return false
            val spec = PBEKeySpec(cleanPin.toCharArray(), storedSalt.toByteArray(Charsets.UTF_8), iterations, PBKDF2_KEY_LEN_BITS)
            try {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                val computedHex = factory.generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
                constantTimeEquals(computedHex, expectedHex)
            } finally {
                spec.clearPassword()
            }
        } else {
            val computedLegacy = hashLegacySha256(cleanPin, storedSalt)
            constantTimeEquals(computedLegacy, storedHash)
        }
    }

    fun verifyPassword(password: String, storedHash: String?, storedSalt: String?): Boolean {
        if (storedHash.isNullOrBlank() || storedSalt.isNullOrBlank()) return false
        if (!isValidPasswordFormat(password)) return false
        if (!storedHash.startsWith("$PBKDF2_PREFIX$")) return false
        val parts = storedHash.split("$")
        val iterations = parts.getOrNull(1)?.toIntOrNull() ?: return false
        val expectedHex = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: return false
        val spec = PBEKeySpec(password.toCharArray(), storedSalt.toByteArray(Charsets.UTF_8), iterations, PBKDF2_KEY_LEN_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val computedHex = factory.generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
            constantTimeEquals(computedHex, expectedHex)
        } finally {
            spec.clearPassword()
        }
    }

    fun evaluateStaffPinLogin(
        member: CompanyMemberDoc,
        rawPin: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PinAttemptEvaluation {
        val status = StaffAccountStatus.fromRaw(member.accountStatus)
        if (member.softDeleted || status == StaffAccountStatus.DELETED) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = member.lockedUntilEpochMs,
                message = "Account has been deleted/revoked. Contact your Company Admin."
            )
        }
        if (!member.active || status != StaffAccountStatus.ACTIVE) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = member.lockedUntilEpochMs,
                message = "Account is ${status.label}. Contact your Company Admin."
            )
        }
        val lockedUntil = member.lockedUntilEpochMs
        if (lockedUntil != null && lockedUntil > nowEpochMs) {
            val minsLeft = ((lockedUntil - nowEpochMs) / 60000L).coerceAtLeast(1L)
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = lockedUntil,
                message = "Account temporarily locked after repeated incorrect attempts. Try again in ~$minsLeft min or contact your Company Admin."
            )
        }
        if (member.pinHash.isNullOrBlank() || member.pinSalt.isNullOrBlank()) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = null,
                message = "Individual PIN is not configured for this employee yet. Ask Admin to set a PIN."
            )
        }
        val matched = verifyPin(rawPin, member.pinHash, member.pinSalt)
        if (matched) {
            return PinAttemptEvaluation(
                allowed = true,
                pinMatched = true,
                updatedFailedAttempts = 0,
                lockedUntilEpochMs = null,
                message = if (member.forcePinChange) "PIN verified. PIN update required." else "PIN verified."
            )
        }
        val baseFailures = if (lockedUntil != null && lockedUntil <= nowEpochMs) 0 else member.failedPinAttempts
        val nextFailures = baseFailures + 1
        val nextLock = if (nextFailures >= MAX_FAILED_ATTEMPTS) nowEpochMs + LOCKOUT_DURATION_MS else null
        val msg = if (nextLock != null) {
            "Too many failed PIN attempts ($nextFailures/$MAX_FAILED_ATTEMPTS). Account locked for 15 minutes."
        } else {
            "Incorrect Employee PIN (${MAX_FAILED_ATTEMPTS - nextFailures} attempt(s) left before lockout)."
        }
        return PinAttemptEvaluation(
            allowed = false,
            pinMatched = false,
            updatedFailedAttempts = nextFailures,
            lockedUntilEpochMs = nextLock,
            message = msg
        )
    }

    fun evaluateStaffPasswordLogin(
        member: CompanyMemberDoc,
        rawPassword: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PinAttemptEvaluation {
        val status = StaffAccountStatus.fromRaw(member.accountStatus)
        if (member.softDeleted || status == StaffAccountStatus.DELETED) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = member.lockedUntilEpochMs,
                message = "Account has been deleted/revoked. Contact your Company Admin."
            )
        }
        if (!member.active || status != StaffAccountStatus.ACTIVE) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = member.lockedUntilEpochMs,
                message = "Account is ${status.label}. Contact your Company Admin."
            )
        }
        val lockedUntil = member.lockedUntilEpochMs
        if (lockedUntil != null && lockedUntil > nowEpochMs) {
            val minsLeft = ((lockedUntil - nowEpochMs) / 60000L).coerceAtLeast(1L)
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = lockedUntil,
                message = "Account temporarily locked after repeated incorrect attempts. Try again in ~$minsLeft min or contact your Company Admin."
            )
        }
        if (member.passwordHash.isNullOrBlank() || member.passwordSalt.isNullOrBlank()) {
            return PinAttemptEvaluation(
                allowed = false,
                pinMatched = false,
                updatedFailedAttempts = member.failedPinAttempts,
                lockedUntilEpochMs = null,
                message = "Individual Password is not configured for this employee yet. Ask Admin to set a Password."
            )
        }
        val matched = verifyPassword(rawPassword, member.passwordHash, member.passwordSalt)
        if (matched) {
            return PinAttemptEvaluation(
                allowed = true,
                pinMatched = true,
                updatedFailedAttempts = 0,
                lockedUntilEpochMs = null,
                message = if (member.forcePasswordChange) "Password verified. Password update required." else "Password verified."
            )
        }
        val baseFailures = if (lockedUntil != null && lockedUntil <= nowEpochMs) 0 else member.failedPinAttempts
        val nextFailures = baseFailures + 1
        val nextLock = if (nextFailures >= MAX_FAILED_ATTEMPTS) nowEpochMs + LOCKOUT_DURATION_MS else null
        val msg = if (nextLock != null) {
            "Too many failed password attempts ($nextFailures/$MAX_FAILED_ATTEMPTS). Account locked for 15 minutes."
        } else {
            "Incorrect Employee Password (${MAX_FAILED_ATTEMPTS - nextFailures} attempt(s) left before lockout)."
        }
        return PinAttemptEvaluation(
            allowed = false,
            pinMatched = false,
            updatedFailedAttempts = nextFailures,
            lockedUntilEpochMs = nextLock,
            message = msg
        )
    }

    fun canDeactivateOrDeleteMember(
        company: CompanyDoc,
        members: List<CompanyMemberDoc>,
        targetMember: CompanyMemberDoc,
        actorUid: String,
        isDeletion: Boolean
    ): AccountActionEligibility {
        if (isDeletion && targetMember.userId == actorUid) {
            return AccountActionEligibility(false, "You cannot delete your own account.")
        }
        if (targetMember.userId == company.ownerId) {
            return AccountActionEligibility(
                false,
                if (isDeletion) "Primary Company Owner account cannot be deleted."
                else "Primary Company Owner account cannot be deactivated."
            )
        }
        val targetIsActiveAdmin = CompanyRole.fromRaw(targetMember.role) == CompanyRole.COMPANY_ADMIN &&
            targetMember.isCurrentlyActive()
        if (targetIsActiveAdmin) {
            val remainingActiveAdmins = members.count { m ->
                m.userId != targetMember.userId &&
                    !m.softDeleted &&
                    m.isCurrentlyActive() &&
                    CompanyRole.fromRaw(m.role) == CompanyRole.COMPANY_ADMIN
            }
            if (remainingActiveAdmins == 0) {
                return AccountActionEligibility(
                    false,
                    if (isDeletion) "Cannot delete the last active Company Admin."
                    else "Cannot deactivate the last active Company Admin."
                )
            }
        }
        return AccountActionEligibility(true)
    }

    fun canChangeMemberRole(
        members: List<CompanyMemberDoc>,
        targetMember: CompanyMemberDoc,
        nextRole: CompanyRole
    ): AccountActionEligibility {
        val wasActiveAdmin = CompanyRole.fromRaw(targetMember.role) == CompanyRole.COMPANY_ADMIN &&
            targetMember.isCurrentlyActive()
        if (wasActiveAdmin && nextRole != CompanyRole.COMPANY_ADMIN) {
            val remainingActiveAdmins = members.count { m ->
                m.userId != targetMember.userId &&
                    !m.softDeleted &&
                    m.isCurrentlyActive() &&
                    CompanyRole.fromRaw(m.role) == CompanyRole.COMPANY_ADMIN
            }
            if (remainingActiveAdmins == 0) {
                return AccountActionEligibility(false, "Cannot downgrade the last active Company Admin.")
            }
        }
        return AccountActionEligibility(true)
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        val aBytes = a.toByteArray(Charsets.UTF_8)
        val bBytes = b.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(aBytes, bBytes)
    }
}
