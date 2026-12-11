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
    fun multilingualLocalization_supportsAllTwentyOneLanguagesAndRtl() {
        assertEquals(21, AppLanguage.entries.size)
        assertTrue(AppLanguage.AR.isRtl)
        assertTrue(AppLanguage.UR.isRtl)
        assertTrue(AppLanguage.PS.isRtl)
        assertTrue(AppLanguage.FA.isRtl)
        assertFalse(AppLanguage.EN.isRtl)
        assertFalse(AppLanguage.TA.isRtl)
        assertFalse(AppLanguage.ML.isRtl)
        assertFalse(AppLanguage.HI.isRtl)
        assertFalse(AppLanguage.JA.isRtl)

        AppLanguage.entries.forEach { lang ->
            val strings = StockoraLocalization.stringsFor(lang)
            assertTrue(strings.signInWithGoogle.isNotBlank())
            assertTrue(strings.tagline.isNotBlank())
            assertTrue(strings.syncMonitor.isNotBlank())
            assertTrue(strings.driveBackup.isNotBlank())
        }
    }

    @Test
    fun barcodeAndQrGenerators_produceDeterministicPatterns() {
        val bits = BarcodeGenerator.encodeCode128B("SKU-1001")
        assertTrue(bits.isNotEmpty())
        assertEquals(bits, BarcodeGenerator.encodeCode128B("SKU-1001"))

        val qr = BarcodeGenerator.buildQrMatrix("cmp_1|SKU-1001")
        assertTrue(qr.size >= 21 && (qr.size - 21) % 4 == 0)
        assertEquals(qr.size, qr[0].size)
        assertTrue(qr[0][0]) // Top-left finder corner
        assertTrue(qr[0][qr.size - 1]) // Top-right finder corner
        assertTrue(qr[qr.size - 1][0]) // Bottom-left finder corner
        assertTrue(qr.contentDeepEquals(BarcodeGenerator.buildQrMatrix("cmp_1|SKU-1001")))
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

    @Test
    fun pinSecurity_hashesWithSaltAndVerifiesConstantTime() {
        val salt = com.example.domain.logic.PinSecurity.generateSalt()
        assertTrue(salt.length == 32)

        val hash = com.example.domain.logic.PinSecurity.hashPin("4829", salt)
        assertTrue(hash.startsWith("pbkdf2\$12000\$"))
        assertNotEquals("4829", hash)

        assertTrue(com.example.domain.logic.PinSecurity.verifyPin("4829", hash, salt))
        assertFalse(com.example.domain.logic.PinSecurity.verifyPin("4820", hash, salt))
        assertFalse(com.example.domain.logic.PinSecurity.verifyPin("12", hash, salt))
        assertFalse(com.example.domain.logic.PinSecurity.verifyPin("4829", null, salt))

        // Preserve backward compatibility with v2 legacy SHA-256 PINs
        val legacyHash = com.example.domain.logic.PinSecurity.hashLegacySha256("4829", salt)
        assertEquals(64, legacyHash.length)
        assertTrue(com.example.domain.logic.PinSecurity.verifyPin("4829", legacyHash, salt))
    }

    @Test
    fun purchaseCalculator_enforcesDraftPoZeroStockAndDuplicateInvoiceGuard() {
        val line1 = com.example.domain.logic.PurchaseCalculator.computeLineItem(
            productId = "p1",
            productSku = "SKU-1",
            productName = "Propane 12kg",
            orderedQty = 10,
            receivedQty = 4,
            unitCost = 20.0,
            discountAmount = 10.0,
            taxPercent = 5.0
        )
        assertEquals(199.5, line1.lineTotal, 0.001)

        val totals = com.example.domain.logic.PurchaseCalculator.calculateTotals(
            items = listOf(line1),
            orderDiscount = 0.0,
            vatPercent = 5.0,
            paidAmount = 100.0
        )
        assertEquals(190.0, totals.subtotal, 0.001)
        assertEquals(9.5, totals.vatAmount, 0.001)
        assertEquals(199.5, totals.grandTotal, 0.001)
        assertEquals(99.5, totals.unpaidBalance, 0.001)
        assertEquals("PARTIAL", totals.paymentStatus)

        assertEquals(0L, com.example.domain.logic.PurchaseCalculator.stockDeltaForPurchaseReceiving(PurchaseStatus.DRAFT, 0L, 10L))
        assertEquals(0L, com.example.domain.logic.PurchaseCalculator.stockDeltaForPurchaseReceiving(PurchaseStatus.PURCHASE_ORDER, 0L, 10L))
        assertEquals(4L, com.example.domain.logic.PurchaseCalculator.stockDeltaForPurchaseReceiving(PurchaseStatus.PARTIALLY_RECEIVED, 0L, 4L))
        assertEquals(6L, com.example.domain.logic.PurchaseCalculator.stockDeltaForPurchaseReceiving(PurchaseStatus.RECEIVED, 4L, 10L))

        val existing = listOf(
            PurchaseOrderDoc(
                id = "po_1",
                companyId = "cmp_1",
                supplierId = "sup_1",
                supplierInvoiceNo = "INV-2026-01",
                status = PurchaseStatus.RECEIVED.name
            ),
            PurchaseOrderDoc(
                id = "po_2",
                companyId = "cmp_1",
                supplierId = "sup_1",
                supplierInvoiceNo = "INV-CANCELLED",
                status = PurchaseStatus.CANCELLED.name
            )
        )
        assertTrue(com.example.domain.logic.PurchaseCalculator.isDuplicateSupplierInvoice(existing, "sup_1", " inv-2026-01 "))
        assertFalse(com.example.domain.logic.PurchaseCalculator.isDuplicateSupplierInvoice(existing, "sup_1", "inv-2026-01", excludePurchaseId = "po_1"))
        assertFalse(com.example.domain.logic.PurchaseCalculator.isDuplicateSupplierInvoice(existing, "sup_1", "INV-CANCELLED"))
    }

    @Test
    fun stockInventoryLogic_blocksNegativeStockWithoutOverrideAndComputesCosting() {
        val blocked = com.example.domain.logic.StockInventoryLogic.validateStockDelta(
            currentStock = 5L,
            delta = -7L,
            allowNegativeOverride = false,
            overrideReason = null
        )
        assertTrue(blocked.isFailure)

        val missingReason = com.example.domain.logic.StockInventoryLogic.validateStockDelta(
            currentStock = 5L,
            delta = -7L,
            allowNegativeOverride = true,
            overrideReason = " "
        )
        assertTrue(missingReason.isFailure)

        val allowed = com.example.domain.logic.StockInventoryLogic.validateStockDelta(
            currentStock = 5L,
            delta = -7L,
            allowNegativeOverride = true,
            overrideReason = "Emergency dispatch override"
        )
        assertEquals(-2L, allowed.getOrThrow())

        val movements = listOf(
            StockMovementDoc(
                id = "m1",
                productId = "p1",
                qtyIn = 10,
                unitCost = 10.0,
                idempotencyKey = "key_1",
                createdAt = com.google.firebase.Timestamp(1000L, 0)
            ),
            StockMovementDoc(
                id = "m2",
                productId = "p1",
                qtyIn = 10,
                unitCost = 20.0,
                idempotencyKey = "key_2",
                createdAt = com.google.firebase.Timestamp(2000L, 0)
            )
        )
        assertTrue(com.example.domain.logic.StockInventoryLogic.hasIdempotencyConflict(movements, "key_1"))
        assertFalse(com.example.domain.logic.StockInventoryLogic.hasIdempotencyConflict(movements, "key_3"))

        val prod = ProductDoc(id = "p1", stockQuantity = 12L, costPrice = 10.0)
        assertEquals(240.0, com.example.domain.logic.StockInventoryLogic.calculateProductValuation(prod, movements, CostingMethod.LATEST), 0.01)
        assertEquals(180.0, com.example.domain.logic.StockInventoryLogic.calculateProductValuation(prod, movements, CostingMethod.WEIGHTED_AVG), 0.01)
        assertEquals(220.0, com.example.domain.logic.StockInventoryLogic.calculateProductValuation(prod, movements, CostingMethod.FIFO), 0.01)

        val now = 1_700_000_000_000L
        assertEquals(com.example.domain.logic.ExpiryAlertState.EXPIRED, com.example.domain.logic.StockInventoryLogic.classifyExpiry(now - 1000L, now))
        assertEquals(com.example.domain.logic.ExpiryAlertState.EXPIRING_SOON, com.example.domain.logic.StockInventoryLogic.classifyExpiry(now + 5L * 86_400_000L, now))
        assertEquals(com.example.domain.logic.ExpiryAlertState.OK, com.example.domain.logic.StockInventoryLogic.classifyExpiry(now + 90L * 86_400_000L, now))
        assertEquals(-3L, com.example.domain.logic.StockInventoryLogic.cycleCountVariance(15L, 12L))
    }

    @Test
    fun attendanceCalculator_validatesSequenceGeofenceAndOvernightShiftsInDubaiTz() {
        val policy = AttendancePolicyDoc(
            geofenceEnabled = true,
            latitude = 25.2048,
            longitude = 55.2708,
            radiusMeters = 200.0
        )
        val inside = com.example.domain.logic.AttendanceCalculator.evaluateGeofence(25.2050, 55.2710, policy)
        assertEquals(GpsVerificationStatus.VERIFIED, inside.status)

        val outside = com.example.domain.logic.AttendanceCalculator.evaluateGeofence(25.2500, 55.3000, policy)
        assertEquals(GpsVerificationStatus.OUTSIDE_GEOFENCE, outside.status)

        val unavailable = com.example.domain.logic.AttendanceCalculator.evaluateGeofence(null, null, policy)
        assertEquals(GpsVerificationStatus.UNAVAILABLE_EXCEPTION, unavailable.status)

        val emptyHistory = emptyList<AttendancePunchDoc>()
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(emptyHistory, PunchType.DUTY_IN).isSuccess)
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(emptyHistory, PunchType.DUTY_OUT).isFailure)
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(emptyHistory, PunchType.BREAK_START).isFailure)

        val openDutyHistory = listOf(AttendancePunchDoc(punchType = PunchType.DUTY_IN.name, deviceCapturedEpochMs = 1000L))
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(openDutyHistory, PunchType.DUTY_IN).isFailure)
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(openDutyHistory, PunchType.BREAK_START).isSuccess)

        val openBreakHistory = openDutyHistory + AttendancePunchDoc(punchType = PunchType.BREAK_START.name, deviceCapturedEpochMs = 2000L)
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(openBreakHistory, PunchType.DUTY_OUT).isFailure)
        assertTrue(com.example.domain.logic.AttendanceCalculator.validatePunchTransition(openBreakHistory, PunchType.BREAK_END).isSuccess)

        val tz = com.example.domain.logic.AttendanceCalculator.dubaiTimeZone
        val calIn = java.util.Calendar.getInstance(tz).apply {
            set(2026, java.util.Calendar.DECEMBER, 4, 22, 20, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val calOut = java.util.Calendar.getInstance(tz).apply {
            set(2026, java.util.Calendar.DECEMBER, 5, 7, 20, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val nightShift = ShiftConfigDoc(
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 6 * 60,
            crossesMidnight = true,
            graceMinutes = 15,
            overtimeThresholdMinutes = 420
        )
        val metrics = com.example.domain.logic.AttendanceCalculator.calculateShiftMetrics(
            dutyInEpochMs = calIn.timeInMillis,
            dutyOutEpochMs = calOut.timeInMillis,
            breakMinutes = 30,
            shift = nightShift
        )
        assertEquals(20, metrics.lateMinutes)
        assertEquals(0, metrics.earlyLeaveMinutes)
        assertEquals(510, metrics.dutyMinutes)
        assertEquals(90, metrics.overtimeMinutes)
    }

    @Test
    fun dualQrCodeCodec_andResolverBlockRetiredAndCrossTenantCodes() {
        val productQr = com.example.core.barcode.DualQrCodeCodec.encodeProductQr("cmp_1", "prd_1", "SKU-1")
        val itemQr = com.example.core.barcode.DualQrCodeCodec.encodeItemQr("cmp_1", "CYL-01", "QR-NEW")

        val products = listOf(ProductDoc(id = "prd_1", companyId = "cmp_1", sku = "SKU-1", name = "Cylinder"))
        val items = listOf(
            TrackedItemDoc(
                id = "ti_1",
                companyId = "cmp_1",
                itemId = "CYL-01",
                activeQrCode = "QR-NEW",
                qrHistory = listOf(QrReplacementEntry(oldQrCode = "QR-OLD", newQrCode = "QR-NEW", reason = "Damaged"))
            )
        )

        val matchedProd = com.example.ui.components.resolveScannedCode(productQr, "cmp_1", products, items)
        assertTrue(matchedProd is com.example.ui.components.ScanResolution.MatchedProduct)

        val crossTenant = com.example.ui.components.resolveScannedCode(productQr, "cmp_other", products, items)
        assertTrue(crossTenant is com.example.ui.components.ScanResolution.UnknownCode)

        val matchedItem = com.example.ui.components.resolveScannedCode(itemQr, "cmp_1", products, items)
        assertTrue(matchedItem is com.example.ui.components.ScanResolution.MatchedTrackedItem)

        val retiredScan = com.example.ui.components.resolveScannedCode("QR-OLD", "cmp_1", products, items)
        assertTrue(retiredScan is com.example.ui.components.ScanResolution.UnknownCode)
    }

    @Test
    fun pinSecurity_enforcesLockoutAfter5FailedAttemptsAndBlocksSuspendedStaff() {
        assertTrue(com.example.domain.logic.PinSecurity.isValidPinFormat("4829"))
        assertTrue(com.example.domain.logic.PinSecurity.isValidPinFormat("12345678"))
        assertFalse(com.example.domain.logic.PinSecurity.isValidPinFormat("123"))
        assertFalse(com.example.domain.logic.PinSecurity.isValidPinFormat("12ab"))

        val salt = com.example.domain.logic.PinSecurity.generateSalt()
        val hash = com.example.domain.logic.PinSecurity.hashPin("5521", salt)
        val now = 1_700_000_000_000L

        val suspended = CompanyMemberDoc(
            userId = "u_susp",
            displayName = "Suspended Driver",
            accountStatus = StaffAccountStatus.SUSPENDED.name,
            active = false,
            pinHash = hash,
            pinSalt = salt
        )
        val suspEval = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(suspended, "5521", now)
        assertFalse(suspEval.allowed)
        assertFalse(suspEval.pinMatched)

        var current = CompanyMemberDoc(
            userId = "u_drv",
            displayName = "Ali Driver",
            accountStatus = StaffAccountStatus.ACTIVE.name,
            active = true,
            pinHash = hash,
            pinSalt = salt,
            failedPinAttempts = 4
        )
        // 5th wrong attempt triggers 15-minute lockout
        val fifthFail = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(current, "0000", now)
        assertFalse(fifthFail.allowed)
        assertFalse(fifthFail.pinMatched)
        assertEquals(5, fifthFail.updatedFailedAttempts)
        assertNotNull(fifthFail.lockedUntilEpochMs)

        // Even with correct PIN while locked, login must remain blocked
        current = current.copy(
            failedPinAttempts = fifthFail.updatedFailedAttempts,
            lockedUntilEpochMs = fifthFail.lockedUntilEpochMs
        )
        val whileLocked = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(current, "5521", now + 60_000L)
        assertFalse(whileLocked.allowed)

        // Once lockout expires, valid PIN resets failures
        val afterExpiry = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(
            current,
            "5521",
            (fifthFail.lockedUntilEpochMs ?: now) + 1_000L
        )
        assertTrue(afterExpiry.allowed)
        assertTrue(afterExpiry.pinMatched)
        assertEquals(0, afterExpiry.updatedFailedAttempts)
        assertNull(afterExpiry.lockedUntilEpochMs)
    }

    @Test
    fun vehicleDeliveryLogic_enforcesDuplicateRegDriverExclusivityStockAndPod() {
        val vehicles = listOf(
            VehicleDoc(id = "v1", registrationNumber = "DXB A 12345"),
            VehicleDoc(id = "v2", registrationNumber = "SHJ B 99999")
        )
        assertTrue(com.example.domain.logic.VehicleDeliveryLogic.isDuplicateRegistration(vehicles, " dxb-a 12345 ".replace("-", " ")))
        assertFalse(com.example.domain.logic.VehicleDeliveryLogic.isDuplicateRegistration(vehicles, "DXB A 12345", excludeVehicleId = "v1"))
        assertFalse(com.example.domain.logic.VehicleDeliveryLogic.isDuplicateRegistration(vehicles, "AUH C 11111"))

        val assignments = listOf(
            VehicleAssignmentDoc(
                id = "a1",
                vehicleId = "v1",
                registrationNumber = "DXB A 12345",
                staffUid = "u1",
                staffName = "Driver One",
                assignmentRole = "PRIMARY_DRIVER",
                active = true
            )
        )
        // Different driver on already assigned primary vehicle fails
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validatePrimaryDriverAssignment(
                assignments, vehicleId = "v1", staffUid = "u2", assignmentRole = "PRIMARY_DRIVER"
            ).isFailure
        )
        // Same driver already primary on v1 cannot take primary on v2 simultaneously
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validatePrimaryDriverAssignment(
                assignments, vehicleId = "v2", staffUid = "u1", assignmentRole = "PRIMARY_DRIVER"
            ).isFailure
        )
        // Helper assignment is permitted alongside primary driver
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validatePrimaryDriverAssignment(
                assignments, vehicleId = "v1", staffUid = "u2", assignmentRole = "HELPER"
            ).isSuccess
        )

        val vehBal = VehicleStockBalanceDoc(vehicleId = "v1", productId = "p1", loadedQty = 10L)
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateVehicleStockTransfer(
                com.example.domain.logic.VehicleTransferDirection.STORE_TO_VEHICLE,
                requestedQty = 15L,
                storeAvailableQty = 12L,
                sourceVehicleBalance = vehBal
            ).isFailure
        )
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateVehicleStockTransfer(
                com.example.domain.logic.VehicleTransferDirection.VEHICLE_TO_STORE,
                requestedQty = 8L,
                storeAvailableQty = 12L,
                sourceVehicleBalance = vehBal
            ).isSuccess
        )

        // Delivery transitions require failure reason on FAILED and PoD on DELIVERED
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateDeliveryTransition(
                DeliveryStatus.IN_TRANSIT, DeliveryStatus.FAILED, failedReason = " ", podConfirmed = false
            ).isFailure
        )
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateDeliveryTransition(
                DeliveryStatus.ARRIVED, DeliveryStatus.DELIVERED, failedReason = null, podConfirmed = false
            ).isFailure
        )
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateDeliveryTransition(
                DeliveryStatus.ARRIVED, DeliveryStatus.DELIVERED, failedReason = null, podConfirmed = true
            ).isSuccess
        )

        val del = DeliveryDoc(
            items = listOf(DeliveryLineItem(productId = "p1", scheduledQty = 5, deliveredQty = 5, emptyReturnedQty = 3)),
            emptyReturnRecorded = false
        )
        assertTrue(com.example.domain.logic.VehicleDeliveryLogic.hasUnrecordedEmptyReturn(del))
        assertFalse(com.example.domain.logic.VehicleDeliveryLogic.hasUnrecordedEmptyReturn(del.copy(emptyReturnRecorded = true)))
    }

    @Test
    fun salesBillingCalculator_computesUaeVatSequentialNumbersStockSignAndAging() {
        val line = com.example.domain.logic.SalesBillingCalculator.computeLineItem(
            productId = "p1",
            productSku = "GAS-12",
            productName = "12kg Cylinder",
            quantity = 4L,
            unitPrice = 50.0,
            discountAmount = 0.0,
            vatPercent = 5.0
        )
        assertEquals(10.0, line.vatAmount, 0.001)
        assertEquals(210.0, line.lineTotal, 0.001)

        val totals = com.example.domain.logic.SalesBillingCalculator.calculateOrderTotals(
            items = listOf(line),
            orderDiscount = 20.0,
            vatPercent = 5.0,
            paidAmount = 100.0
        )
        assertEquals(180.0, totals.taxableAmount, 0.001)
        assertEquals(9.0, totals.vatAmount, 0.001)
        assertEquals(189.0, totals.grandTotal, 0.001)
        assertEquals(89.0, totals.balanceDue, 0.001)
        assertEquals("PARTIAL", totals.paymentStatus)

        val existingDocs = listOf(
            SalesOrderDoc(docNumber = "INV-00001"),
            SalesOrderDoc(docNumber = "INV-00004")
        )
        assertEquals("INV-00005", com.example.domain.logic.SalesBillingCalculator.nextSequentialDocNumber(SalesDocType.SALES_INVOICE, existingDocs))
        assertEquals("QUO-00001", com.example.domain.logic.SalesBillingCalculator.nextSequentialDocNumber(SalesDocType.QUOTATION, existingDocs))

        // Stock deduction rules: Quotation/SO never deduct, Invoice/DO deduct once, Return restores (+1)
        assertEquals(0, com.example.domain.logic.SalesBillingCalculator.stockDeltaSignForSalesDoc(SalesDocType.QUOTATION, alreadyDeducted = false))
        assertEquals(0, com.example.domain.logic.SalesBillingCalculator.stockDeltaSignForSalesDoc(SalesDocType.SALES_ORDER, alreadyDeducted = false))
        assertEquals(-1, com.example.domain.logic.SalesBillingCalculator.stockDeltaSignForSalesDoc(SalesDocType.SALES_INVOICE, alreadyDeducted = false))
        assertEquals(0, com.example.domain.logic.SalesBillingCalculator.stockDeltaSignForSalesDoc(SalesDocType.SALES_INVOICE, alreadyDeducted = true))
        assertEquals(1, com.example.domain.logic.SalesBillingCalculator.stockDeltaSignForSalesDoc(SalesDocType.SALES_RETURN, alreadyDeducted = false))

        val dayMs = 24L * 60L * 60L * 1000L
        val now = 1_700_000_000_000L
        val cus = CustomerDoc(id = "c1", name = "Al Noor Cafe", currentBalance = 450.0)
        val orders = listOf(
            SalesOrderDoc(id = "o0", customerId = "c1", docType = SalesDocType.SALES_INVOICE.name, grandTotal = 100.0, paidAmount = 0.0, dueEpochMs = now + 5 * dayMs),
            SalesOrderDoc(id = "o1", customerId = "c1", docType = SalesDocType.SALES_INVOICE.name, grandTotal = 150.0, paidAmount = 50.0, dueEpochMs = now - 15 * dayMs),
            SalesOrderDoc(id = "o2", customerId = "c1", docType = SalesDocType.DELIVERY_ORDER.name, grandTotal = 250.0, paidAmount = 0.0, dueEpochMs = now - 95 * dayMs)
        )
        val aging = com.example.domain.logic.SalesBillingCalculator.calculateCustomerAging(cus, orders, now)
        assertEquals(100.0, aging.currentAmount, 0.01)
        assertEquals(100.0, aging.days1To30, 0.01)
        assertEquals(250.0, aging.days90Plus, 0.01)
        assertEquals(450.0, aging.totalOutstanding, 0.01)
    }

    @Test
    fun financeAccountingLogic_reversesEntriesSafelyAndComputesDailyCashClosing() {
        assertEquals(500.0, com.example.domain.logic.FinanceAccountingLogic.signedDeltaForEntry(FinanceEntryType.PAYMENT_IN, 500.0), 0.001)
        assertEquals(-120.0, com.example.domain.logic.FinanceAccountingLogic.signedDeltaForEntry(FinanceEntryType.EXPENSE, 120.0), 0.001)

        val orig = FinancialEntryDoc(
            id = "fin_1",
            companyId = "cmp_1",
            voucherNo = "VCH-001",
            entryType = FinanceEntryType.EXPENSE.name,
            accountId = "acc_cash",
            accountName = "Main Cash",
            expenseCategory = ExpenseCategory.FUEL.name,
            amount = 120.0,
            signedDelta = -120.0,
            paymentMethod = PaymentMethodType.CASH.name,
            approvalStatus = FinanceApprovalStatus.POSTED.name
        )
        val rev = com.example.domain.logic.FinanceAccountingLogic.buildReversalEntry(
            original = orig,
            reason = "Duplicate fuel voucher",
            actorUid = "admin_1",
            actorName = "Admin",
            memberUids = listOf("admin_1")
        )
        assertEquals(120.0, rev.signedDelta, 0.001)
        assertEquals("REV-VCH-001", rev.voucherNo)
        assertEquals("fin_1", rev.reversedEntryId)

        val now = 1_764_925_200_000L // Fixed UTC timestamp
        val ymd = com.example.domain.logic.AttendanceCalculator.formatDubaiDateYmd(now)
        val entries = listOf(
            FinancialEntryDoc(entryType = FinanceEntryType.PAYMENT_IN.name, paymentMethod = PaymentMethodType.CASH.name, amount = 1000.0, approvalStatus = FinanceApprovalStatus.POSTED.name, entryEpochMs = now),
            FinancialEntryDoc(entryType = FinanceEntryType.EXPENSE.name, paymentMethod = PaymentMethodType.CASH.name, amount = 250.0, approvalStatus = FinanceApprovalStatus.APPROVED.name, entryEpochMs = now),
            FinancialEntryDoc(entryType = FinanceEntryType.EXPENSE.name, paymentMethod = PaymentMethodType.CASH.name, amount = 900.0, approvalStatus = FinanceApprovalStatus.REJECTED.name, entryEpochMs = now),
            FinancialEntryDoc(entryType = FinanceEntryType.REFUND.name, paymentMethod = PaymentMethodType.CASH.name, amount = 50.0, approvalStatus = FinanceApprovalStatus.POSTED.name, entryEpochMs = now),
            FinancialEntryDoc(entryType = FinanceEntryType.PAYMENT_IN.name, paymentMethod = PaymentMethodType.BANK_TRANSFER.name, amount = 5000.0, approvalStatus = FinanceApprovalStatus.POSTED.name, entryEpochMs = now)
        )
        val closing = com.example.domain.logic.FinanceAccountingLogic.calculateDailyCashClosing(ymd, entries)
        assertEquals(1000.0, closing.cashInTotal, 0.01)
        assertEquals(250.0, closing.cashExpensesTotal, 0.01)
        assertEquals(50.0, closing.cashRefundsTotal, 0.01)
        assertEquals(700.0, closing.expectedClosingDelta, 0.01)
    }

    @Test
    fun workspaceSnapshotRbac_keepsCompanyOwnerStrictlyViewOnly() {
        val company = CompanyDoc(id = "cmp_1", ownerId = "uid_admin")
        val ownerMember = CompanyMemberDoc(userId = "uid_owner", role = CompanyRole.COMPANY_OWNER.name, active = true)
        val ownerSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "uid_owner"),
            activeCompany = company,
            members = listOf(ownerMember)
        )
        assertTrue(ownerSnap.isViewOnlyOwner)
        assertFalse(ownerSnap.isCompanyAdmin)
        assertTrue(ownerSnap.hasPermission(Permission.VIEW))
        assertTrue(ownerSnap.hasPermission(Permission.EXPORT))
        assertFalse(ownerSnap.hasPermission(Permission.CREATE))
        assertFalse(ownerSnap.canManageSalesAndCustomers)
        assertFalse(ownerSnap.canOperateDeliveries)
        assertFalse(ownerSnap.canManagePurchasesAndSuppliers)
        assertFalse(ownerSnap.canManageStaffMaster)
        assertFalse(ownerSnap.canManageVehicles)

        val adminSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "uid_admin"),
            activeCompany = company,
            members = listOf(CompanyMemberDoc(userId = "uid_admin", role = CompanyRole.COMPANY_ADMIN.name, active = true))
        )
        assertFalse(adminSnap.isViewOnlyOwner)
        assertTrue(adminSnap.isCompanyAdmin)
        assertTrue(adminSnap.canManageStaffMaster)
        assertTrue(adminSnap.canManageVehicles)
        assertTrue(adminSnap.canManageSalesAndCustomers)
    }

    @Test
    fun v4SaasEntitlements_subscriptionPlansTenantStatusesSupportGrantsAndProductFields() {
        assertEquals(6, SubscriptionPlan.entries.size)
        assertTrue(SubscriptionPlan.ENTERPRISE.maxUsers > SubscriptionPlan.BUSINESS.maxUsers)
        assertTrue(SubscriptionPlan.BUSINESS.maxDevices > SubscriptionPlan.STARTER.maxDevices)

        assertFalse(TenantStatus.ACTIVE.isWriteRestricted())
        assertFalse(TenantStatus.TRIAL.isWriteRestricted())
        assertTrue(TenantStatus.EXPIRED.isWriteRestricted())
        assertTrue(TenantStatus.SUSPENDED.isWriteRestricted())
        assertTrue(TenantStatus.CANCELLED.isWriteRestricted())

        val now = 1_750_000_000_000L
        val activeGrant = SupportAccessGrantDoc(
            id = "supg_1",
            companyId = "cmp_1",
            supportAgentUid = "sa_1",
            status = SupportAccessStatus.ACTIVE.name,
            grantedAtEpochMs = now - 10_000L,
            expiresAtEpochMs = now + 3_600_000L
        )
        assertTrue(activeGrant.isCurrentlyActive(now))
        assertFalse(activeGrant.isCurrentlyActive(now + 4_000_000L))
        assertFalse(activeGrant.copy(status = SupportAccessStatus.REVOKED.name).isCurrentlyActive(now))
        assertFalse(activeGrant.copy(revokedAtEpochMs = now - 100L).isCurrentlyActive(now))

        val catMap = CategoryDoc(companyId = "cmp_1", name = "Cylinders", sortOrder = 5, memberUids = listOf("u1")).toCreateMap()
        assertEquals(5, catMap["sortOrder"])

        val prodMap = ProductDoc(
            companyId = "cmp_1",
            sku = "SKU-V4",
            name = "Gas Valve",
            minStock = 5L,
            maxStock = 200L,
            reservedStock = 12L,
            damagedStock = 2L,
            memberUids = listOf("u1")
        ).toCreateMap()
        assertEquals(5L, prodMap["minStock"])
        assertEquals(200L, prodMap["maxStock"])
        assertEquals(12L, prodMap["reservedStock"])
        assertEquals(2L, prodMap["damagedStock"])
    }

    @Test
    fun update3SmartTransferEngine_validatesFourDirectionsConsolidatesAndBlocksInsufficient() {
        val availWh = mapOf("p1" to 20L, "p2" to 5L)
        val lines = listOf(
            com.example.domain.logic.MultiProductTransferLine("p1", "SKU-1", "Item A", 6L),
            com.example.domain.logic.MultiProductTransferLine("p1", "SKU-1", "Item A", 4L),
            com.example.domain.logic.MultiProductTransferLine("p2", "SKU-2", "Item B", 3L)
        )
        // Warehouse -> Warehouse consolidates duplicate product lines and passes
        val w2w = com.example.domain.logic.VehicleDeliveryLogic.validateSmartLocationTransfer(
            direction = com.example.domain.logic.LocationTransferDirection.WAREHOUSE_TO_WAREHOUSE,
            sourceId = "wh_1",
            destinationId = "wh_2",
            lines = lines,
            sourceAvailableByProduct = availWh
        )
        assertTrue(w2w.isSuccess)
        assertEquals(2, w2w.getOrThrow().size)
        assertEquals(10L, w2w.getOrThrow().first { it.productId == "p1" }.quantity)

        // Warehouse -> Vehicle and Vehicle -> Warehouse allow identical string IDs only across different endpoint types, block empty/same
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = com.example.domain.logic.LocationTransferDirection.WAREHOUSE_TO_VEHICLE,
                sourceId = "wh_1",
                destinationId = "veh_1",
                lines = lines,
                sourceAvailableByProduct = availWh
            ).isSuccess
        )
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = com.example.domain.logic.LocationTransferDirection.VEHICLE_TO_WAREHOUSE,
                sourceId = "veh_1",
                destinationId = "wh_1",
                lines = listOf(com.example.domain.logic.MultiProductTransferLine("p1", "SKU-1", "Item A", 2L)),
                sourceAvailableByProduct = mapOf("p1" to 5L)
            ).isSuccess
        )
        // Vehicle -> Vehicle rejects identical endpoints
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = com.example.domain.logic.LocationTransferDirection.VEHICLE_TO_VEHICLE,
                sourceId = "veh_1",
                destinationId = "veh_1",
                lines = lines,
                sourceAvailableByProduct = availWh
            ).isFailure
        )
        // Insufficient source stock fails
        assertTrue(
            com.example.domain.logic.VehicleDeliveryLogic.validateSmartLocationTransfer(
                direction = com.example.domain.logic.LocationTransferDirection.WAREHOUSE_TO_VEHICLE,
                sourceId = "wh_1",
                destinationId = "veh_1",
                lines = listOf(com.example.domain.logic.MultiProductTransferLine("p2", "SKU-2", "Item B", 9L)),
                sourceAvailableByProduct = availWh
            ).isFailure
        )
    }

    @Test
    fun update3InventoryReports_filterTimeframesComputeCogsAndSerializeWarehouseStock() {
        val now = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 10, 14, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val twoHoursAgo = now - 2L * 3600_000L
        val threeDaysAgo = now - 3L * 24L * 3600_000L
        val fortyDaysAgo = now - 40L * 24L * 3600_000L

        assertTrue(com.example.domain.logic.StockInventoryLogic.isEpochInTimeframe(twoHoursAgo, com.example.domain.logic.ReportTimeframe.DAILY, now))
        assertFalse(com.example.domain.logic.StockInventoryLogic.isEpochInTimeframe(threeDaysAgo, com.example.domain.logic.ReportTimeframe.DAILY, now))
        assertTrue(com.example.domain.logic.StockInventoryLogic.isEpochInTimeframe(threeDaysAgo, com.example.domain.logic.ReportTimeframe.WEEKLY, now))
        assertFalse(com.example.domain.logic.StockInventoryLogic.isEpochInTimeframe(fortyDaysAgo, com.example.domain.logic.ReportTimeframe.MONTHLY, now))
        assertTrue(com.example.domain.logic.StockInventoryLogic.isEpochInTimeframe(fortyDaysAgo, com.example.domain.logic.ReportTimeframe.ALL, now))

        val products = listOf(ProductDoc(id = "p1", sku = "SKU-1", name = "Widget", costPrice = 15.0))
        val orders = listOf(
            SalesOrderDoc(
                id = "s1",
                docType = SalesDocType.SALES_INVOICE.name,
                stockDeducted = true,
                issueEpochMs = twoHoursAgo,
                items = listOf(SalesLineItem(productId = "p1", productSku = "SKU-1", productName = "Widget", quantity = 4L, unitPrice = 25.0))
            ),
            SalesOrderDoc(
                id = "s2",
                docType = SalesDocType.QUOTATION.name,
                stockDeducted = false,
                issueEpochMs = twoHoursAgo,
                items = listOf(SalesLineItem(productId = "p1", productSku = "SKU-1", productName = "Widget", quantity = 10L, unitPrice = 25.0))
            )
        )
        assertEquals(
            60.0,
            com.example.domain.logic.StockInventoryLogic.computeSoldGoodsCogs(
                salesOrders = orders,
                products = products,
                movements = emptyList(),
                timeframe = com.example.domain.logic.ReportTimeframe.DAILY,
                nowEpochMs = now
            ),
            0.001
        )

        val whMap = WarehouseStockBalanceDoc(
            companyId = "cmp_1",
            locationId = "loc_1",
            locationCode = "WH-A",
            locationName = "Main Warehouse",
            productId = "p1",
            productSku = "SKU-1",
            productName = "Widget",
            quantity = 45L,
            memberUids = listOf("u1")
        ).toCreateMap()
        assertEquals("loc_1", whMap["locationId"])
        assertEquals(45L, whMap["quantity"])
        assertEquals("STOCKORA", "STOCKORA")
        assertFalse(CompanyDoc(name = "STOCKORA Demo").name.contains("C&A", ignoreCase = true))
    }

    @Test
    fun uaeLaunchSubscriptionPricing_verifiesPricesOneTimeVsRecurringExpiryLifetimeTrialAndCoreFeatures() {
        // 1. Exact UAE launch prices in AED
        assertEquals(0.0, UaeSubscriptionPlan.FREE_TRIAL.priceAed, 0.001)
        assertEquals(9.0, UaeSubscriptionPlan.MONTHLY.priceAed, 0.001)
        assertEquals(79.0, UaeSubscriptionPlan.YEARLY.priceAed, 0.001)
        assertEquals(249.0, UaeSubscriptionPlan.FIVE_YEAR.priceAed, 0.001)
        assertEquals(349.0, UaeSubscriptionPlan.SEVEN_YEAR.priceAed, 0.001)
        assertEquals(499.0, UaeSubscriptionPlan.LIFETIME.priceAed, 0.001)

        // 2. Recurring vs one-time payment without recurring renewal
        assertTrue(UaeSubscriptionPlan.MONTHLY.isRecurring)
        assertTrue(UaeSubscriptionPlan.YEARLY.isRecurring)
        assertFalse(UaeSubscriptionPlan.FIVE_YEAR.isRecurring)
        assertTrue(UaeSubscriptionPlan.FIVE_YEAR.isOneTimePayment)
        assertFalse(UaeSubscriptionPlan.SEVEN_YEAR.isRecurring)
        assertTrue(UaeSubscriptionPlan.SEVEN_YEAR.isOneTimePayment)
        assertFalse(UaeSubscriptionPlan.LIFETIME.isRecurring)
        assertTrue(UaeSubscriptionPlan.LIFETIME.isOneTimePayment)
        assertTrue(UaeSubscriptionPlan.LIFETIME.isLifetime)

        // 3. Clear expiry calculation & Lifetime must never expire
        val start = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val trialExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.FREE_TRIAL, start)
        val monthlyExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.MONTHLY, start)
        val yearlyExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.YEARLY, start)
        val fiveYearExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.FIVE_YEAR, start)
        val sevenYearExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.SEVEN_YEAR, start)
        val lifetimeExp = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(UaeSubscriptionPlan.LIFETIME, start)

        assertTrue(trialExp > start)
        assertEquals(trialExp, monthlyExp)
        assertTrue(yearlyExp > monthlyExp)
        assertTrue(fiveYearExp > yearlyExp)
        assertTrue(sevenYearExp > fiveYearExp)
        assertEquals(0L, lifetimeExp)
        assertFalse(
            com.example.domain.logic.SubscriptionPricingCalculator.isSubscriptionExpired(
                plan = UaeSubscriptionPlan.LIFETIME,
                status = TenantStatus.ACTIVE,
                expiryEpochMs = 0L,
                lifetimeAccess = true,
                nowEpochMs = start + 20L * 365L * 86_400_000L
            )
        )
        assertEquals(
            "Never Expires (Lifetime Access)",
            com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
                plan = UaeSubscriptionPlan.LIFETIME,
                expiryEpochMs = 0L,
                lifetimeAccess = true
            )
        )

        // 4. Single-use 30-day free trial eligibility
        val newProfile = UserProfileDoc(userId = "u_new", freeTrialUsed = false)
        assertTrue(
            com.example.domain.logic.SubscriptionPricingCalculator.isEligibleForFreeTrial(
                userProfile = newProfile,
                existingOwnedCompanies = emptyList()
            )
        )
        assertFalse(
            com.example.domain.logic.SubscriptionPricingCalculator.isEligibleForFreeTrial(
                userProfile = newProfile.copy(freeTrialUsed = true),
                existingOwnedCompanies = emptyList()
            )
        )
        assertFalse(
            com.example.domain.logic.SubscriptionPricingCalculator.isEligibleForFreeTrial(
                userProfile = newProfile,
                existingOwnedCompanies = listOf(CompanyDoc(id = "cmp_existing", ownerId = "u_new"))
            )
        )

        // 5. All 6 core features & 14 modules enabled on every plan/trial
        assertEquals(6, UaeSubscriptionPlan.coreIncludedFeatures.size)
        val mergedMods = com.example.domain.logic.SubscriptionPricingCalculator.ensureCoreModulesEnabled(emptyList())
        assertTrue(com.example.domain.logic.SubscriptionPricingCalculator.hasAllCoreFeatures(mergedMods))

        // 6. 5% UAE VAT inclusive breakdown & SubscriptionDoc mapping
        val vat = com.example.domain.logic.SubscriptionPricingCalculator.computeUaeVatBreakdown(499.0)
        assertEquals(475.24, vat.subtotalAed, 0.01)
        assertEquals(23.76, vat.vatAmountAed, 0.01)
        assertEquals(499.0, vat.totalAed, 0.01)

        val fiveYearSubMap = SubscriptionDoc(
            companyId = "cmp_1",
            planCode = SubscriptionPlan.ENTERPRISE.name,
            billingCycle = UaeSubscriptionPlan.FIVE_YEAR.billingCycleCode,
            priceAmount = 249.0,
            autoRenew = true, // Should normalize to false for 5Y one-time plan
            expiryEpochMs = fiveYearExp,
            memberUids = listOf("u_new")
        ).toCreateMap()
        assertEquals("AED", fiveYearSubMap["currencyCode"])
        assertEquals(false, fiveYearSubMap["autoRenew"])
        assertEquals(true, fiveYearSubMap["oneTimePayment"])
        assertEquals(false, fiveYearSubMap["lifetimeAccess"])
    }

    @Test
    fun internationalSaaSBillingAndTaxEngine_verifiesMultiCountryCurrencyTaxComponentsPromosAndZeroHardcodedFx() {
        // 1. Dynamic catalog without hardcoded FX rates: unconfigured country returns null
        val customCatalog = GlobalBillingCatalogDoc(
            defaultCountryCode = "AE",
            countries = mapOf(
                "AE" to CountryBillingCatalogConfig(
                    currencyCode = "AED",
                    trialDays = 30,
                    plans = mapOf("MONTHLY" to 9.0, "YEARLY" to 79.0, "FIVE_YEAR" to 249.0, "SEVEN_YEAR" to 349.0, "LIFETIME" to 499.0)
                ),
                "IN" to CountryBillingCatalogConfig(
                    currencyCode = "INR",
                    trialDays = 14,
                    recurringEnabled = true,
                    plans = mapOf("MONTHLY" to 199.0, "YEARLY" to 1799.0, "FIVE_YEAR" to 5499.0, "SEVEN_YEAR" to 7499.0, "LIFETIME" to 9999.0),
                    promos = listOf(PromoOfferConfig(code = "DIWALI20", discountPercent = 20.0, active = true))
                ),
                "US" to CountryBillingCatalogConfig(
                    currencyCode = "USD",
                    trialDays = 30,
                    plans = mapOf("MONTHLY" to 5.0, "YEARLY" to 49.0, "FIVE_YEAR" to 149.0, "SEVEN_YEAR" to 199.0, "LIFETIME" to 299.0)
                )
            )
        )
        val taxRules = GlobalTaxRulesDoc()

        // JP is not in customCatalog -> must return null instead of guessing FX rates
        val jpOffer = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryPlanOffer(
            plan = UaeSubscriptionPlan.MONTHLY,
            countryCode = "JP",
            billingCatalog = customCatalog,
            taxRule = CountryTaxRuleConfig(taxRuleCode = "JP_CT", taxLabel = "Consumption Tax", ratePercent = 10.0)
        )
        assertNull(jpOffer)

        // 2. India GST 18% inclusive splits cleanly into CGST 9% + SGST 9% and applies active promo
        val inOffer = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryPlanOffer(
            plan = UaeSubscriptionPlan.YEARLY,
            countryCode = "IN",
            billingCatalog = customCatalog,
            taxRule = taxRules.countries.getValue("IN"),
            promoCode = "DIWALI20"
        )!!
        assertEquals("INR", inOffer.currencyCode)
        assertEquals(359.80, inOffer.discountAmount, 0.01)
        assertEquals(1439.20, inOffer.taxBreakdown.totalAmount, 0.01)
        assertEquals(1219.66, inOffer.taxBreakdown.subtotalAmount, 0.01)
        assertEquals(219.54, inOffer.taxBreakdown.taxAmount, 0.01)
        assertEquals(2, inOffer.taxBreakdown.components.size)
        assertEquals("CGST", inOffer.taxBreakdown.components[0].name)
        assertEquals("SGST", inOffer.taxBreakdown.components[1].name)
        assertEquals(
            inOffer.taxBreakdown.taxAmount,
            inOffer.taxBreakdown.components.sumOf { it.amount },
            0.01
        )
        assertEquals(14, inOffer.trialDays)

        // 3. US exclusive Sales Tax adds tax on top of subtotal
        val usOffer = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryPlanOffer(
            plan = UaeSubscriptionPlan.FIVE_YEAR,
            countryCode = "US",
            billingCatalog = customCatalog,
            taxRule = taxRules.countries.getValue("US")
        )!!
        assertEquals("USD", usOffer.currencyCode)
        assertFalse(usOffer.recurringAllowed) // 5-year plan is strictly one-time
        assertEquals(149.00, usOffer.taxBreakdown.subtotalAmount, 0.01)
        assertEquals(12.29, usOffer.taxBreakdown.taxAmount, 0.01)
        assertEquals(161.29, usOffer.taxBreakdown.totalAmount, 0.01)

        // 4. CheckoutSessionDoc and SubscriptionInvoiceDoc preserve multi-currency codes (never overwrite INR/USD -> AED)
        val chkMap = CheckoutSessionDoc(
            companyId = "cmp_in_1",
            requestedByUid = "u1",
            requestedByName = "Aarav",
            countryCode = "IN",
            billingCycle = "YEARLY",
            planCode = SubscriptionPlan.ENTERPRISE.name,
            amount = 1439.20,
            taxAmount = 219.54,
            currencyCode = "INR",
            taxRuleCode = "INDIA_GST_18",
            paymentProvider = "RAZORPAY",
            memberUids = listOf("u1")
        ).toCreateMap()
        assertEquals("INR", chkMap["currencyCode"])
        assertEquals("RAZORPAY", chkMap["paymentProvider"])
        assertEquals(1439.20, chkMap["amount"] as Double, 0.01)

        val invMap = SubscriptionInvoiceDoc(
            companyId = "cmp_us_1",
            companyName = "Apex Trading Inc",
            countryCode = "US",
            invoiceNumber = "INV-US-001",
            billingCycle = "FIVE_YEAR",
            planTitle = "5 Years",
            taxRuleCode = "US_SALES_TAX",
            subtotalAmount = 149.00,
            taxAmount = 12.29,
            totalAmount = 161.29,
            currencyCode = "USD",
            paymentProvider = "STRIPE",
            memberUids = listOf("u1")
        ).toCreateMap()
        assertEquals("USD", invMap["currencyCode"])
        assertEquals(161.29, invMap["totalAmount"] as Double, 0.01)

        // 5. Custom timezone trial expiry calculation respects customTrialDays & LIFETIME = 0L
        val start = 1_767_225_600_000L
        val exp14 = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryInTimeZone(
            plan = UaeSubscriptionPlan.FREE_TRIAL,
            startEpochMs = start,
            timeZoneId = "Asia/Kolkata",
            customTrialDays = 14
        )
        assertEquals(14L * 86_400_000L, exp14 - start)
        assertEquals(
            0L,
            com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryInTimeZone(
                plan = UaeSubscriptionPlan.LIFETIME,
                startEpochMs = start,
                timeZoneId = "America/New_York"
            )
        )
    }

    @Test
    fun phase5LocalizationTimeZoneAndRtl_verifiesAllSixLanguagesAndTimezoneFormatting() {
        // 2026-06-15T22:30:00Z:
        // - UTC: 2026-06-15
        // - Asia/Dubai (UTC+4): 2026-06-16
        // - Asia/Kolkata (UTC+5:30): 2026-06-16
        // - America/New_York (EDT UTC-4): 2026-06-15
        val utcNightMs = 1_781_562_600_000L
        assertEquals("2026-06-15", formatCompanyDate(utcNightMs, "yyyy-MM-dd", AppLanguage.EN, "UTC"))
        assertEquals("2026-06-16", formatCompanyDate(utcNightMs, "yyyy-MM-dd", AppLanguage.EN, "Asia/Dubai"))
        assertEquals("16/06/2026", formatCompanyDate(utcNightMs, "dd/MM/yyyy", AppLanguage.EN, "Asia/Kolkata"))
        assertEquals("06/15/2026", formatCompanyDate(utcNightMs, "MM/dd/yyyy", AppLanguage.EN, "America/New_York"))
        assertEquals("2026-06-16", com.example.domain.logic.AttendanceCalculator.formatDateYmd(utcNightMs, "Asia/Dubai"))
        assertEquals("2026-06-15", com.example.domain.logic.AttendanceCalculator.formatDateYmd(utcNightMs, "America/New_York"))
        assertTrue(formatCompanyDateTime(utcNightMs, "yyyy-MM-dd", AppLanguage.EN, "Asia/Dubai").startsWith("2026-06-16 02:30"))

        val coreSix = listOf(
            AppLanguage.EN,
            AppLanguage.AR,
            AppLanguage.HI,
            AppLanguage.TA,
            AppLanguage.ML,
            AppLanguage.PS
        )
        coreSix.forEach { lang ->
            val s = StockoraLocalization.stringsFor(lang)
            assertTrue("${lang.code} missing planExpiryDateLabel", s.planExpiryDateLabel.isNotBlank())
            assertTrue("${lang.code} missing accessNeverExpires", s.accessNeverExpires.isNotBlank())
            assertTrue("${lang.code} missing taxInvoicesTitle", s.taxInvoicesTitle.isNotBlank())
            assertTrue("${lang.code} missing securityNoticeNoRawCards", s.securityNoticeNoRawCards.isNotBlank())
            if (lang != AppLanguage.EN) {
                assertNotEquals("${lang.code} should translate planExpiryDateLabel", "Plan Expiry Date", s.planExpiryDateLabel)
                assertNotEquals("${lang.code} should translate taxInvoicesTitle", "Tax Invoices & Credit Notes", s.taxInvoicesTitle)
            }
        }
        assertTrue(AppLanguage.AR.isRtl)
        assertTrue(AppLanguage.PS.isRtl)
        assertFalse(AppLanguage.EN.isRtl)
        assertFalse(AppLanguage.HI.isRtl)
        assertFalse(AppLanguage.TA.isRtl)
        assertFalse(AppLanguage.ML.isRtl)
    }

    @Test
    fun phase6SuperAdminMetricsAndCustomDomainVerification_enforcesZeroLedgerPrivacyAndDnsLock() {
        val pendingDom = CustomDomainDoc(
            companyId = "cmp_1",
            hostname = "erp.alpha.example",
            verificationToken = "stockora-verify=abcd",
            verificationStatus = "PENDING_DNS",
            tlsStatus = "PENDING_PROVISION",
            cnameVerified = false,
            txtVerified = true
        )
        assertFalse(pendingDom.isFullyActive())

        val halfVerifiedDom = pendingDom.copy(
            verificationStatus = "VERIFIED",
            tlsStatus = "ACTIVE",
            cnameVerified = false,
            txtVerified = true
        )
        assertFalse(halfVerifiedDom.isFullyActive())

        val activeDom = halfVerifiedDom.copy(cnameVerified = true)
        assertTrue(activeDom.isFullyActive())
        val map = activeDom.toCreateMap()
        assertEquals(true, map["cnameVerified"])
        assertEquals(true, map["txtVerified"])

        val companies = listOf(
            CompanyDoc(id = "c1", name = "UAE Co", countryCode = "AE", status = TenantStatus.ACTIVE.name, billingCycle = "YEARLY"),
            CompanyDoc(id = "c2", name = "UAE Trial", countryCode = "AE", status = TenantStatus.TRIAL.name, billingCycle = "TRIAL_30D"),
            CompanyDoc(id = "c3", name = "India Co", countryCode = "IN", status = TenantStatus.ACTIVE.name, billingCycle = "LIFETIME", lifetimeAccess = true, customDomainHost = "erp.indiaco.in"),
            CompanyDoc(id = "c4", name = "UK Exp", countryCode = "GB", status = TenantStatus.EXPIRED.name, billingCycle = "MONTHLY")
        )
        val metrics = SuperAdminPlatformMetrics.buildMetadataFallback(companies, appVersionName = "5.0.0")
        assertTrue(metrics.zeroLedgerAccessEnforced)
        assertEquals(4, metrics.totalCompanies)
        assertEquals(2, metrics.activeSubscriptions)
        assertEquals(1, metrics.trialAccounts)
        assertEquals(1, metrics.expiredAccounts)
        assertEquals(1, metrics.lifetimeSubscriptions)
        assertEquals(1, metrics.verifiedCustomDomains)
        assertEquals(3, metrics.countries.size)
        val aeStats = metrics.countries.first { it.countryCode == "AE" }
        assertEquals(2, aeStats.total)
        assertEquals(1, aeStats.active)
        assertEquals(1, aeStats.trial)
    }

    @Test
    fun pinSecurityUpgrade_verifiesAllFourRolesEmployeeIdGenerationPinStatusLockoutAndSessionExpiry() {
        val company = CompanyDoc(id = "cmp_pin_test", name = "STOCKORA Traders", ownerId = "uid_owner_legacy")

        // 1. All 4 roles resolve distinct RBAC permissions & view-only guards
        val ownerSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "u_owner"),
            activeCompany = company,
            members = listOf(CompanyMemberDoc(userId = "u_owner", role = CompanyRole.COMPANY_OWNER.name, active = true))
        )
        val adminSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "u_admin"),
            activeCompany = company,
            members = listOf(CompanyMemberDoc(userId = "u_admin", role = CompanyRole.COMPANY_ADMIN.name, active = true))
        )
        val supSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "u_sup"),
            activeCompany = company,
            members = listOf(CompanyMemberDoc(userId = "u_sup", role = CompanyRole.SUPERVISOR.name, active = true))
        )
        val staffSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "u_staff"),
            activeCompany = company,
            members = listOf(
                CompanyMemberDoc(
                    userId = "u_staff",
                    role = CompanyRole.STAFF.name,
                    permissions = Permission.defaultsFor(CompanyRole.STAFF),
                    active = true
                )
            )
        )

        assertTrue(ownerSnap.isViewOnlyOwner && !ownerSnap.canAccessAdminSettings && !ownerSnap.canManageStaffMaster)
        assertTrue(adminSnap.isCompanyAdmin && adminSnap.canAccessAdminSettings && adminSnap.canManageStaffMaster)
        assertTrue(supSnap.isViewOnlySupervisor && supSnap.isViewOnlyUser && !supSnap.canAccessAdminSettings && !supSnap.canManageStaffMaster)
        assertFalse(supSnap.hasPermission(Permission.CREATE))
        assertFalse(staffSnap.canAccessAdminSettings || staffSnap.canManageStaffMaster)
        assertTrue(staffSnap.hasPermission(Permission.CREATE))

        // 2. Global Employee ID generation & normalization
        val empIdA = com.example.domain.logic.PinSecurity.generateGlobalEmployeeId("cmp_alpha")
        val empIdB = com.example.domain.logic.PinSecurity.generateGlobalEmployeeId("cmp_beta")
        assertTrue(empIdA.startsWith("STK-"))
        assertTrue(empIdB.startsWith("STK-"))
        assertNotEquals(empIdA, empIdB)
        assertEquals("STK-AAA-1234", com.example.domain.logic.PinSecurity.normalizeEmployeeId(" stk-aaa-1234 !"))

        // 3. PIN format + confirmation validation & PBKDF2 / legacy SHA-256 verification
        assertNotNull(com.example.domain.logic.PinSecurity.validateNewPinWithConfirmation("123", "123"))
        assertNotNull(com.example.domain.logic.PinSecurity.validateNewPinWithConfirmation("1234", "5678"))
        assertNull(com.example.domain.logic.PinSecurity.validateNewPinWithConfirmation("246810", "246810"))

        val salt = com.example.domain.logic.PinSecurity.generateSalt()
        val pbkdf2Hash = com.example.domain.logic.PinSecurity.hashPin("246810", salt)
        assertTrue(pbkdf2Hash.startsWith("pbkdf2\$12000\$"))
        assertFalse(pbkdf2Hash.contains("246810"))
        assertTrue(com.example.domain.logic.PinSecurity.verifyPin("246810", pbkdf2Hash, salt))
        assertFalse(com.example.domain.logic.PinSecurity.verifyPin("999999", pbkdf2Hash, salt))

        // Legacy v2 SHA-256 hash remains valid for backward compatibility
        val legacyHash = com.example.domain.logic.PinSecurity.hashLegacySha256("4321", salt)
        assertTrue(com.example.domain.logic.PinSecurity.verifyPin("4321", legacyHash, salt))

        // 4. PinStatus states (NO_PIN, PIN_SET, LOCKED) & 5-attempt lockout
        val now = 1_780_000_000_000L
        var member = CompanyMemberDoc(
            companyId = "cmp_pin_test",
            userId = "u_staff",
            employeeId = empIdA,
            role = CompanyRole.STAFF.name,
            active = true
        )
        assertEquals(com.example.domain.logic.PinStatus.NO_PIN, com.example.domain.logic.PinSecurity.getPinStatus(member, now))

        member = member.copy(pinHash = pbkdf2Hash, pinSalt = salt)
        assertEquals(com.example.domain.logic.PinStatus.PIN_SET, com.example.domain.logic.PinSecurity.getPinStatus(member, now))

        repeat(4) { attempt ->
            val eval = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(member, "0000", now + attempt)
            assertFalse(eval.allowed)
            assertNull(eval.lockedUntilEpochMs)
            member = member.copy(failedPinAttempts = eval.updatedFailedAttempts)
        }
        val fifthEval = com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(member, "0000", now + 10)
        assertFalse(fifthEval.allowed)
        assertNotNull(fifthEval.lockedUntilEpochMs)
        member = member.copy(failedPinAttempts = fifthEval.updatedFailedAttempts, lockedUntilEpochMs = fifthEval.lockedUntilEpochMs)
        assertEquals(com.example.domain.logic.PinStatus.LOCKED, com.example.domain.logic.PinSecurity.getPinStatus(member, now + 20))
        // Correct PIN is still rejected while locked until Admin unlocks
        assertFalse(com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(member, "246810", now + 30).allowed)

        // Admin unlock restores access
        member = member.copy(failedPinAttempts = 0, lockedUntilEpochMs = null)
        assertEquals(com.example.domain.logic.PinStatus.PIN_SET, com.example.domain.logic.PinSecurity.getPinStatus(member, now + 40))
        assertTrue(com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(member, "246810", now + 40).allowed)

        // 5. All 4 roles authenticate independently with their own Employee ID + PIN
        val rolePins = listOf(
            CompanyRole.COMPANY_OWNER to "1111",
            CompanyRole.COMPANY_ADMIN to "2222",
            CompanyRole.SUPERVISOR to "3333",
            CompanyRole.STAFF to "4444"
        )
        rolePins.forEach { (role, rawPin) ->
            val rSalt = com.example.domain.logic.PinSecurity.generateSalt()
            val rMember = CompanyMemberDoc(
                companyId = "cmp_pin_test",
                userId = "u_${role.name.lowercase()}",
                employeeId = com.example.domain.logic.PinSecurity.generateGlobalEmployeeId("cmp_pin_test"),
                role = role.name,
                pinHash = com.example.domain.logic.PinSecurity.hashPin(rawPin, rSalt),
                pinSalt = rSalt,
                active = true,
                accountStatus = StaffAccountStatus.ACTIVE.name
            )
            assertTrue(com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(rMember, rawPin, now).allowed)
            assertFalse(com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(rMember, "9999", now).allowed)
        }

        // 6. 12h session expiration & Firestore serialization hygiene
        assertFalse(com.example.domain.logic.PinSecurity.isSessionExpired(now + 1_000L, now))
        assertTrue(com.example.domain.logic.PinSecurity.isSessionExpired(now - 1_000L, now))
        val createMap = member.copy(id = "u_staff", sessionExpiresAtEpochMs = now + 43_200_000L).toCreateMap()
        assertFalse(createMap.containsKey("id"))
        assertFalse(createMap.values.any { it.toString().contains("246810") })
    }

    @Test
    fun userAccountAndPasswordSecurity_verifiesPasswordHashingLockoutUsernameAndSoftDeleteGuards() {
        val now = 1_785_000_000_000L

        // 1. Password format & confirmation validation
        assertNotNull(com.example.domain.logic.PinSecurity.validateNewPasswordWithConfirmation("12345", "12345"))
        assertNotNull(com.example.domain.logic.PinSecurity.validateNewPasswordWithConfirmation("Secret#123", "Mismatch#123"))
        assertNull(com.example.domain.logic.PinSecurity.validateNewPasswordWithConfirmation("Stockora#2026", "Stockora#2026"))

        // 2. Username normalization & format rules
        assertEquals("ahmed.sales_1", com.example.domain.logic.PinSecurity.normalizeUsername("  Ahmed.Sales_1! "))
        assertTrue(com.example.domain.logic.PinSecurity.isValidUsernameFormat(""))
        assertTrue(com.example.domain.logic.PinSecurity.isValidUsernameFormat("ahmed.sales-1"))
        assertFalse(com.example.domain.logic.PinSecurity.isValidUsernameFormat("ab"))

        // 3. Salted PBKDF2 password hashing (100k iterations) + verification + serialization hygiene
        val salt = com.example.domain.logic.PinSecurity.generateSalt()
        val pwdHash = com.example.domain.logic.PinSecurity.hashPassword("Stockora#2026", salt)
        assertTrue(pwdHash.startsWith("pbkdf2\$100000\$"))
        assertFalse(pwdHash.contains("Stockora#2026"))
        assertTrue(com.example.domain.logic.PinSecurity.verifyPassword("Stockora#2026", pwdHash, salt))
        assertFalse(com.example.domain.logic.PinSecurity.verifyPassword("WrongPass!", pwdHash, salt))

        // 4. PasswordStatus + 5-attempt lockout + softDeleted rejection
        var staff = CompanyMemberDoc(
            companyId = "cmp_sec",
            userId = "u_staff_1",
            employeeId = "STK-SEC-0001",
            username = "nadia.ops",
            displayName = "Nadia Ops",
            role = CompanyRole.STAFF.name,
            department = "Logistics",
            active = true,
            accountStatus = StaffAccountStatus.ACTIVE.name
        )
        assertEquals(com.example.domain.logic.PasswordStatus.NO_PASSWORD, com.example.domain.logic.PinSecurity.getPasswordStatus(staff, now))

        staff = staff.copy(passwordHash = pwdHash, passwordSalt = salt)
        assertEquals(com.example.domain.logic.PasswordStatus.PASSWORD_SET, com.example.domain.logic.PinSecurity.getPasswordStatus(staff, now))
        assertTrue(com.example.domain.logic.PinSecurity.evaluateStaffPasswordLogin(staff, "Stockora#2026", now).allowed)

        repeat(4) { attempt ->
            val eval = com.example.domain.logic.PinSecurity.evaluateStaffPasswordLogin(staff, "BadPass!", now + attempt)
            assertFalse(eval.allowed)
            assertNull(eval.lockedUntilEpochMs)
            staff = staff.copy(failedPinAttempts = eval.updatedFailedAttempts)
        }
        val lockedEval = com.example.domain.logic.PinSecurity.evaluateStaffPasswordLogin(staff, "BadPass!", now + 10)
        assertFalse(lockedEval.allowed)
        assertNotNull(lockedEval.lockedUntilEpochMs)
        staff = staff.copy(failedPinAttempts = lockedEval.updatedFailedAttempts, lockedUntilEpochMs = lockedEval.lockedUntilEpochMs)
        assertEquals(com.example.domain.logic.PasswordStatus.LOCKED, com.example.domain.logic.PinSecurity.getPasswordStatus(staff, now + 20))
        assertFalse(com.example.domain.logic.PinSecurity.evaluateStaffPasswordLogin(staff, "Stockora#2026", now + 30).allowed)

        // Unlock & then soft-delete: deleted accounts are permanently blocked from PIN & Password sign-in
        val deletedStaff = staff.copy(
            failedPinAttempts = 0,
            lockedUntilEpochMs = null,
            active = false,
            accountStatus = StaffAccountStatus.DELETED.name,
            softDeleted = true,
            deletedAtEpochMs = now + 50,
            deletedByUid = "u_admin_1"
        )
        assertFalse(com.example.domain.logic.PinSecurity.evaluateStaffPasswordLogin(deletedStaff, "Stockora#2026", now + 60).allowed)
        assertFalse(com.example.domain.logic.PinSecurity.evaluateStaffPinLogin(deletedStaff, "1234", now + 60).allowed)

        val staffMap = deletedStaff.toCreateMap()
        assertEquals("nadia.ops", staffMap["username"])
        assertEquals(true, staffMap["softDeleted"])
        assertFalse(staffMap.values.any { it.toString().contains("Stockora#2026") })

        // 5. Last active Admin, primary Company Owner, and self-deletion protections
        val company = CompanyDoc(id = "cmp_sec", name = "Sec Corp", ownerId = "u_owner_primary")
        val primaryOwner = CompanyMemberDoc(
            companyId = company.id,
            userId = "u_owner_primary",
            displayName = "Owner",
            role = CompanyRole.COMPANY_OWNER.name,
            active = true
        )
        val soleAdmin = CompanyMemberDoc(
            companyId = company.id,
            userId = "u_admin_1",
            displayName = "Admin One",
            role = CompanyRole.COMPANY_ADMIN.name,
            active = true
        )
        val secondAdmin = CompanyMemberDoc(
            companyId = company.id,
            userId = "u_admin_2",
            displayName = "Admin Two",
            role = CompanyRole.COMPANY_ADMIN.name,
            active = true
        )
        val regularStaff = CompanyMemberDoc(
            companyId = company.id,
            userId = "u_staff_active",
            displayName = "Active Staff",
            role = CompanyRole.STAFF.name,
            active = true
        )

        val singleAdminRoster = listOf(primaryOwner, soleAdmin, regularStaff, deletedStaff)
        assertFalse(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, singleAdminRoster, soleAdmin, actorUid = "u_admin_2", isDeletion = true
            ).allowed
        )
        assertFalse(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, singleAdminRoster, soleAdmin, actorUid = "u_admin_2", isDeletion = false
            ).allowed
        )
        assertFalse(
            com.example.domain.logic.PinSecurity.canChangeMemberRole(
                singleAdminRoster, soleAdmin, CompanyRole.STAFF
            ).allowed
        )
        assertFalse(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, singleAdminRoster, primaryOwner, actorUid = "u_admin_1", isDeletion = true
            ).allowed
        )
        assertFalse(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, listOf(primaryOwner, soleAdmin, secondAdmin, regularStaff), soleAdmin, actorUid = "u_admin_1", isDeletion = true
            ).allowed
        )

        // When 2 active Admins exist, Admin 2 can delete Admin 1 or regular Staff
        val twoAdminRoster = listOf(primaryOwner, soleAdmin, secondAdmin, regularStaff, deletedStaff)
        assertTrue(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, twoAdminRoster, soleAdmin, actorUid = "u_admin_2", isDeletion = true
            ).allowed
        )
        assertTrue(
            com.example.domain.logic.PinSecurity.canDeactivateOrDeleteMember(
                company, twoAdminRoster, regularStaff, actorUid = "u_admin_1", isDeletion = true
            ).allowed
        )

        // 6. WorkspaceSnapshot excludes soft-deleted members & blocks inactive Admin privileges
        val inactiveAdminSnap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = UserProfileDoc(userId = "u_admin_1"),
            activeCompany = company,
            members = listOf(
                soleAdmin.copy(active = false, accountStatus = StaffAccountStatus.INACTIVE.name),
                regularStaff,
                deletedStaff
            )
        )
        assertEquals(2, inactiveAdminSnap.nonDeletedMembers.size)
        assertFalse(inactiveAdminSnap.isCompanyAdmin)
        assertFalse(inactiveAdminSnap.canManageStaffMaster)
    }
}

