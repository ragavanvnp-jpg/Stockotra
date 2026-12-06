package com.example.core.backup

import android.content.Context
import com.example.domain.model.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

data class EncryptedBackupEnvelope(
    val fileName: String,
    val serializedBytes: ByteArray,
    val sha256Hex: String,
    val totalRecords: Int,
    val createdAtEpochMs: Long
)

data class DecryptedBackupSummary(
    val schemaVersion: Int,
    val companyId: String,
    val companyName: String,
    val createdAtEpochMs: Long,
    val plaintextSha256: String,
    val categories: List<CategoryDoc>,
    val locations: List<LocationDoc>,
    val products: List<ProductDoc>,
    val suppliers: List<SupplierDoc>,
    val customers: List<CustomerDoc>,
    val vehicles: List<VehicleDoc>,
    val financeAccounts: List<FinanceAccountDoc>,
    val totalRecords: Int
)

object EncryptedBackupManager {
    private const val FORMAT_ID = "STOCKORA_BKP_V1"
    private const val SCHEMA_VERSION = 4
    private const val PBKDF2_ITERATIONS = 65_536
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun encryptWorkspaceSnapshot(
        snapshot: WorkspaceSnapshot,
        passphrase: String
    ): Result<EncryptedBackupEnvelope> {
        val company = snapshot.activeCompany
            ?: return Result.failure(IllegalStateException("No active company workspace."))
        val cleanPass = passphrase.trim()
        if (cleanPass.length < 6) {
            return Result.failure(IllegalArgumentException("Backup passphrase must be at least 6 characters."))
        }

        return try {
            val now = System.currentTimeMillis()
            val payloadJson = buildPayloadJson(snapshot, company, now)
            val totalRecords = payloadJson.optInt("totalRecords", 0)
            val plaintextBytes = payloadJson.toString().toByteArray(StandardCharsets.UTF_8)
            val plaintextSha = sha256Hex(plaintextBytes)

            val rng = SecureRandom()
            val salt = ByteArray(16).also { rng.nextBytes(it) }
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val key = deriveAesKey(cleanPass, salt)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val ciphertext = cipher.doFinal(plaintextBytes)

            val envelope = JSONObject().apply {
                put("format", FORMAT_ID)
                put("schemaVersion", SCHEMA_VERSION)
                put("companyId", company.id)
                put("companyName", company.name)
                put("createdAtEpochMs", now)
                put("alg", "AES-256-GCM")
                put("kdf", "PBKDF2WithHmacSHA256")
                put("iterations", PBKDF2_ITERATIONS)
                put("saltBase64", Base64.encodeToString(salt, Base64.NO_WRAP))
                put("ivBase64", Base64.encodeToString(iv, Base64.NO_WRAP))
                put("ciphertextBase64", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                put("plaintextSha256", plaintextSha)
                put("totalRecords", totalRecords)
            }
            val outBytes = envelope.toString(2).toByteArray(StandardCharsets.UTF_8)
            val safeCompany = company.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "tenant" }
            val fileName = "stockora_${safeCompany}_${now}.stkbkp"
            Result.success(
                EncryptedBackupEnvelope(
                    fileName = fileName,
                    serializedBytes = outBytes,
                    sha256Hex = plaintextSha,
                    totalRecords = totalRecords,
                    createdAtEpochMs = now
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decryptAndVerifyEnvelope(
        rawBytes: ByteArray,
        passphrase: String
    ): Result<DecryptedBackupSummary> {
        val cleanPass = passphrase.trim()
        if (cleanPass.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter the backup decryption passphrase."))
        }
        return try {
            val env = JSONObject(String(rawBytes, StandardCharsets.UTF_8))
            val format = env.optString("format", "")
            require(format == FORMAT_ID) { "Unsupported backup format: $format" }

            val salt = Base64.decode(env.getString("saltBase64"), Base64.DEFAULT)
            val iv = Base64.decode(env.getString("ivBase64"), Base64.DEFAULT)
            val ciphertext = Base64.decode(env.getString("ciphertextBase64"), Base64.DEFAULT)
            val expectedSha = env.getString("plaintextSha256")

            val key = deriveAesKey(cleanPass, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintextBytes = cipher.doFinal(ciphertext)

            val actualSha = sha256Hex(plaintextBytes)
            require(actualSha.equals(expectedSha, ignoreCase = true)) {
                "Backup SHA-256 integrity verification failed."
            }

            val root = JSONObject(String(plaintextBytes, StandardCharsets.UTF_8))
            val companyId = root.getString("companyId")
            val companyName = root.optString("companyName", "Workspace")
            val createdAt = root.optLong("createdAtEpochMs", 0L)
            val schemaVersion = root.optInt("schemaVersion", SCHEMA_VERSION)

            val categories = parseCategories(root.optJSONArray("categories"), companyId)
            val locations = parseLocations(root.optJSONArray("locations"), companyId)
            val products = parseProducts(root.optJSONArray("products"), companyId)
            val suppliers = parseSuppliers(root.optJSONArray("suppliers"), companyId)
            val customers = parseCustomers(root.optJSONArray("customers"), companyId)
            val vehicles = parseVehicles(root.optJSONArray("vehicles"), companyId)
            val accounts = parseFinanceAccounts(root.optJSONArray("financeAccounts"), companyId)

            val total = categories.size + locations.size + products.size +
                suppliers.size + customers.size + vehicles.size + accounts.size

            Result.success(
                DecryptedBackupSummary(
                    schemaVersion = schemaVersion,
                    companyId = companyId,
                    companyName = companyName,
                    createdAtEpochMs = createdAt,
                    plaintextSha256 = actualSha,
                    categories = categories,
                    locations = locations,
                    products = products,
                    suppliers = suppliers,
                    customers = customers,
                    vehicles = vehicles,
                    financeAccounts = accounts,
                    totalRecords = total
                )
            )
        } catch (e: javax.crypto.AEADBadTagException) {
            Result.failure(IllegalArgumentException("Incorrect passphrase or corrupted/tampered backup file.", e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun savePrivateBackupFile(
        context: Context,
        companyId: String,
        envelope: EncryptedBackupEnvelope
    ): Result<File> {
        return try {
            val dir = File(context.filesDir, "backups/$companyId")
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, envelope.fileName)
            outFile.writeBytes(envelope.serializedBytes)
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun listPrivateBackupFiles(context: Context, companyId: String): List<File> {
        val dir = File(context.filesDir, "backups/$companyId")
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".stkbkp") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val encoded = factory.generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun buildPayloadJson(
        snapshot: WorkspaceSnapshot,
        company: CompanyDoc,
        now: Long
    ): JSONObject {
        val catArr = JSONArray().apply {
            snapshot.categories.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("description", c.description ?: "")
                    put("sortOrder", c.sortOrder)
                })
            }
        }
        val locArr = JSONArray().apply {
            snapshot.locations.forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id)
                    put("code", l.code)
                    put("name", l.name)
                    put("locationType", l.locationType)
                    put("address", l.address ?: "")
                    put("active", l.active)
                })
            }
        }
        val prodArr = JSONArray().apply {
            snapshot.products.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("sku", p.sku)
                    put("barcode", p.barcode ?: "")
                    put("name", p.name)
                    put("categoryName", p.categoryName ?: "")
                    put("unitOfMeasure", p.unitOfMeasure)
                    put("costPrice", p.costPrice)
                    put("sellingPrice", p.sellingPrice)
                    put("taxRatePercent", p.taxRatePercent)
                    put("stockQuantity", p.stockQuantity)
                    put("reorderLevel", p.reorderLevel)
                    p.minStock?.let { put("minStock", it) }
                    p.maxStock?.let { put("maxStock", it) }
                    put("reservedStock", p.reservedStock)
                    put("damagedStock", p.damagedStock)
                    put("warehouseId", p.warehouseId ?: "")
                    put("costingMethod", p.costingMethod ?: CostingMethod.WEIGHTED_AVG.name)
                    put("active", p.active)
                })
            }
        }
        val supArr = JSONArray().apply {
            snapshot.suppliers.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("supplierCode", s.supplierCode)
                    put("companyName", s.companyName)
                    put("mobile", s.mobile ?: "")
                    put("email", s.email ?: "")
                    put("vatTrnNumber", s.vatTrnNumber ?: "")
                    put("paymentTermsDays", s.paymentTermsDays)
                    put("creditLimit", s.creditLimit)
                    put("openingBalance", s.openingBalance)
                    put("currentBalance", s.currentBalance)
                    put("active", s.active)
                })
            }
        }
        val cusArr = JSONArray().apply {
            snapshot.customers.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("customerCode", c.customerCode)
                    put("name", c.name)
                    put("mobile", c.mobile ?: "")
                    put("email", c.email ?: "")
                    put("vatTrnNumber", c.vatTrnNumber ?: "")
                    put("creditLimit", c.creditLimit)
                    put("openingBalance", c.openingBalance)
                    put("currentBalance", c.currentBalance)
                    put("active", c.active)
                })
            }
        }
        val vehArr = JSONArray().apply {
            snapshot.vehicles.forEach { v ->
                put(JSONObject().apply {
                    put("id", v.id)
                    put("vehicleCode", v.vehicleCode)
                    put("registrationNumber", v.registrationNumber)
                    put("name", v.name)
                    put("vehicleType", v.vehicleType)
                    put("status", v.status)
                    put("active", v.active)
                })
            }
        }
        val accArr = JSONArray().apply {
            snapshot.financeAccounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id)
                    put("accountName", a.accountName)
                    put("accountType", a.accountType)
                    put("openingBalance", a.openingBalance)
                    put("currentBalance", a.currentBalance)
                    put("active", a.active)
                })
            }
        }

        val totalRecords = catArr.length() + locArr.length() + prodArr.length() +
            supArr.length() + cusArr.length() + vehArr.length() + accArr.length()

        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("companyId", company.id)
            put("companyName", company.name)
            put("currencyCode", company.currencyCode)
            put("createdAtEpochMs", now)
            put("totalRecords", totalRecords)
            put("categories", catArr)
            put("locations", locArr)
            put("products", prodArr)
            put("suppliers", supArr)
            put("customers", cusArr)
            put("vehicles", vehArr)
            put("financeAccounts", accArr)
        }
    }

    private fun parseCategories(arr: JSONArray?, companyId: String): List<CategoryDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            CategoryDoc(
                id = o.optString("id"),
                companyId = companyId,
                name = o.optString("name"),
                description = o.optString("description").ifBlank { null },
                sortOrder = o.optInt("sortOrder", 0)
            )
        }
    }

    private fun parseLocations(arr: JSONArray?, companyId: String): List<LocationDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            LocationDoc(
                id = o.optString("id"),
                companyId = companyId,
                code = o.optString("code"),
                name = o.optString("name"),
                locationType = o.optString("locationType", LocationType.WAREHOUSE.name),
                address = o.optString("address").ifBlank { null },
                active = o.optBoolean("active", true)
            )
        }
    }

    private fun parseProducts(arr: JSONArray?, companyId: String): List<ProductDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ProductDoc(
                id = o.optString("id"),
                companyId = companyId,
                sku = o.optString("sku"),
                barcode = o.optString("barcode").ifBlank { null },
                name = o.optString("name"),
                categoryName = o.optString("categoryName").ifBlank { null },
                unitOfMeasure = o.optString("unitOfMeasure", "PCS"),
                costPrice = o.optDouble("costPrice", 0.0),
                sellingPrice = o.optDouble("sellingPrice", 0.0),
                taxRatePercent = o.optDouble("taxRatePercent", 5.0),
                stockQuantity = o.optLong("stockQuantity", 0L),
                reorderLevel = o.optLong("reorderLevel", 5L),
                minStock = if (o.has("minStock")) o.optLong("minStock") else null,
                maxStock = if (o.has("maxStock")) o.optLong("maxStock") else null,
                reservedStock = o.optLong("reservedStock", 0L),
                damagedStock = o.optLong("damagedStock", 0L),
                warehouseId = o.optString("warehouseId").ifBlank { null },
                costingMethod = o.optString("costingMethod").ifBlank { null },
                active = o.optBoolean("active", true)
            )
        }
    }

    private fun parseSuppliers(arr: JSONArray?, companyId: String): List<SupplierDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SupplierDoc(
                id = o.optString("id"),
                companyId = companyId,
                supplierCode = o.optString("supplierCode"),
                companyName = o.optString("companyName"),
                mobile = o.optString("mobile").ifBlank { null },
                email = o.optString("email").ifBlank { null },
                vatTrnNumber = o.optString("vatTrnNumber").ifBlank { null },
                paymentTermsDays = o.optInt("paymentTermsDays", 30),
                creditLimit = o.optDouble("creditLimit", 0.0),
                openingBalance = o.optDouble("openingBalance", 0.0),
                currentBalance = o.optDouble("currentBalance", 0.0),
                active = o.optBoolean("active", true)
            )
        }
    }

    private fun parseCustomers(arr: JSONArray?, companyId: String): List<CustomerDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            CustomerDoc(
                id = o.optString("id"),
                companyId = companyId,
                customerCode = o.optString("customerCode"),
                name = o.optString("name"),
                mobile = o.optString("mobile").ifBlank { null },
                email = o.optString("email").ifBlank { null },
                vatTrnNumber = o.optString("vatTrnNumber").ifBlank { null },
                creditLimit = o.optDouble("creditLimit", 0.0),
                openingBalance = o.optDouble("openingBalance", 0.0),
                currentBalance = o.optDouble("currentBalance", 0.0),
                active = o.optBoolean("active", true)
            )
        }
    }

    private fun parseVehicles(arr: JSONArray?, companyId: String): List<VehicleDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            VehicleDoc(
                id = o.optString("id"),
                companyId = companyId,
                vehicleCode = o.optString("vehicleCode"),
                registrationNumber = o.optString("registrationNumber"),
                name = o.optString("name"),
                vehicleType = o.optString("vehicleType", VehicleType.VAN.name),
                status = o.optString("status", VehicleStatus.AVAILABLE.name),
                active = o.optBoolean("active", true)
            )
        }
    }

    private fun parseFinanceAccounts(arr: JSONArray?, companyId: String): List<FinanceAccountDoc> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FinanceAccountDoc(
                id = o.optString("id"),
                companyId = companyId,
                accountName = o.optString("accountName"),
                accountType = o.optString("accountType", FinanceAccountType.CASH.name),
                openingBalance = o.optDouble("openingBalance", 0.0),
                currentBalance = o.optDouble("currentBalance", 0.0),
                active = o.optBoolean("active", true)
            )
        }
    }
}
