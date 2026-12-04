package com.example

import com.example.core.barcode.BarcodeGenerator
import com.example.core.i18n.StockoraLocalization
import com.example.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun industryTemplates_configureOptionalModulesCleanly() {
        val retailModules = SaasModule.defaultFor(IndustryType.RETAIL)
        val gasModules = SaasModule.defaultFor(IndustryType.GAS_DELIVERY)
        val mfgModules = SaasModule.defaultFor(IndustryType.MANUFACTURING)

        assertFalse(SaasModule.CYLINDER_EXCHANGE.name in retailModules)
        assertTrue(SaasModule.CYLINDER_EXCHANGE.name in gasModules)
        assertTrue(SaasModule.BATCH_TRACKING.name in mfgModules)
    }

    @Test
    fun rbacPermissions_restrictStaffAndGrantOwners() {
        val ownerPerms = Permission.defaultsFor(CompanyRole.COMPANY_OWNER)
        val staffPerms = Permission.defaultsFor(CompanyRole.STAFF)

        assertEquals(Permission.entries.size, ownerPerms.size)
        assertTrue(Permission.CREATE.name in staffPerms)
        assertFalse(Permission.DELETE.name in staffPerms)
        assertFalse(Permission.MANAGE_SETTINGS.name in staffPerms)
        assertFalse(Permission.MANAGE_USERS.name in staffPerms)
    }

    @Test
    fun multilingualLocalization_supportsAllSixLanguagesAndRtl() {
        assertEquals(6, AppLanguage.entries.size)
        assertTrue(AppLanguage.AR.isRtl)
        assertTrue(AppLanguage.PS.isRtl)
        assertFalse(AppLanguage.EN.isRtl)
        assertFalse(AppLanguage.TA.isRtl)
        assertFalse(AppLanguage.ML.isRtl)
        assertFalse(AppLanguage.HI.isRtl)

        AppLanguage.entries.forEach { lang ->
            val strings = StockoraLocalization.stringsFor(lang)
            assertTrue(strings.signInWithGoogle.isNotBlank())
            assertTrue(strings.tagline.isNotBlank())
        }
    }

    @Test
    fun barcodeAndQrGenerators_produceDeterministicPatterns() {
        val bits = BarcodeGenerator.encodeCode128B("SKU-1001")
        assertTrue(bits.isNotEmpty())
        assertEquals(bits, BarcodeGenerator.encodeCode128B("SKU-1001"))

        val qr = BarcodeGenerator.buildQrMatrix("cmp_1|SKU-1001")
        assertEquals(21, qr.size)
        assertTrue(qr[0][0]) // Finder corner
    }

    @Test
    fun firestoreModels_omitDocumentIdAndNullsFromCreateMaps() {
        val product = ProductDoc(
            id = "prd_123",
            companyId = "cmp_1",
            sku = "SKU-99",
            name = "Smart Valve",
            barcode = null,
            memberUids = listOf("uid_1")
        )
        val map = product.toCreateMap()
        assertFalse(map.containsKey("id"))
        assertFalse(map.containsKey("barcode"))
        assertEquals("cmp_1", map["companyId"])
    }

    @Test
    fun authTokenValidation_rejectsEmptyOrMalformedTokens() {
        assertFalse(com.example.ui.auth.isValidJwtStructure(""))
        assertFalse(com.example.ui.auth.isValidJwtStructure("ya29.access_token_only"))
        assertFalse(com.example.ui.auth.isValidJwtStructure("header.payload"))
        assertTrue(com.example.ui.auth.isValidJwtStructure("eyJhbGciOi.eyJzdWIiOi.c2lnbmF0dXJl"))
    }

    @Test
    fun authErrorMapping_identifiesFirebaseAndOAuthErrorsCleanly() {
        val (invCode, _, invMsg) = com.example.ui.auth.mapFirebaseAuthCode("ERROR_INVALID_CREDENTIAL", "bad token")
        assertEquals("ERROR_INVALID_CREDENTIAL", invCode)
        assertTrue(invMsg.contains("Web OAuth client"))

        val (disabledCode, _, _) = com.example.ui.auth.mapFirebaseAuthCode("ERROR_USER_DISABLED", "disabled")
        assertEquals("ERROR_USER_DISABLED", disabledCode)

        val (notAllowedCode, _, _) = com.example.ui.auth.mapFirebaseAuthCode("ERROR_OPERATION_NOT_ALLOWED", "disabled")
        assertEquals("ERROR_OPERATION_NOT_ALLOWED", notAllowedCode)

        val apiDevErr = com.google.android.gms.common.api.ApiException(
            com.google.android.gms.common.api.Status(com.google.android.gms.common.api.CommonStatusCodes.DEVELOPER_ERROR)
        )
        val mapped = com.example.ui.auth.mapAuthException(com.example.ui.auth.AuthStage.A_ACCOUNT_SELECTION, apiDevErr)
        assertEquals("DEVELOPER_ERROR_10", mapped.errorCode)

        assertTrue(com.example.ui.auth.isAccountReauthError16("[16] Account reauth failed.", null))
        assertTrue(com.example.ui.auth.isAccountReauthError16("Cancelled", 16))
        assertFalse(com.example.ui.auth.isAccountReauthError16("activity is cancelled by the user", null))

        val reauthEx = com.google.android.gms.common.api.ApiException(
            com.google.android.gms.common.api.Status(16, "Account reauth failed.")
        )
        val reauthMapped = com.example.ui.auth.mapAuthException(com.example.ui.auth.AuthStage.A_ACCOUNT_SELECTION, reauthEx)
        assertEquals("ACCOUNT_REAUTH_FAILED_16", reauthMapped.errorCode)
    }
}
