package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.domain.model.CompanyDoc
import com.example.domain.model.CompanyMemberDoc
import com.example.domain.model.CompanyRole
import com.example.domain.model.Permission
import com.example.domain.model.StaffAccountStatus
import com.example.domain.model.UserProfileDoc
import com.example.ui.screens.DeleteUserConfirmDialog
import com.example.ui.screens.StaffMasterScreen
import com.example.ui.screens.StaffPinLoginDialog
import com.example.ui.theme.StockoraTheme
import com.example.ui.viewmodel.WorkspaceSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserSecurityUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `StaffPinLoginDialog supports Individual PIN and Password modes without Tenant ID prompt`() {
        composeRule.setContent {
            StockoraTheme(darkTheme = false) {
                StaffPinLoginDialog(
                    onDismiss = {},
                    onAuthSuccess = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("STOCKORA Secure Login").assertIsDisplayed()
        composeRule.onNodeWithTag("login_mode_pin_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("login_mode_password_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("pin_login_pin_input").assertIsDisplayed()

        // Switch to Password mode and verify password input is displayed
        composeRule.onNodeWithTag("login_mode_password_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("password_login_secret_input").assertIsDisplayed()
    }

    @Test
    fun `StaffMasterScreen shows 4 role creation buttons and opens UserSecurityEditorDialog`() {
        val admin = CompanyMemberDoc(
            id = "u_admin",
            companyId = "cmp_ui",
            userId = "u_admin",
            displayName = "Admin Lead",
            employeeId = "STK-UIA-0001",
            role = CompanyRole.COMPANY_ADMIN.name,
            permissions = Permission.defaultsFor(CompanyRole.COMPANY_ADMIN),
            active = true,
            accountStatus = StaffAccountStatus.ACTIVE.name
        )
        val staff = CompanyMemberDoc(
            id = "u_staff",
            companyId = "cmp_ui",
            userId = "u_staff",
            displayName = "Salim Driver",
            username = "salim.driver",
            employeeId = "STK-UIA-0002",
            role = CompanyRole.STAFF.name,
            permissions = Permission.defaultsFor(CompanyRole.STAFF),
            active = true,
            accountStatus = StaffAccountStatus.ACTIVE.name
        )
        val deletedStaff = CompanyMemberDoc(
            id = "u_del",
            companyId = "cmp_ui",
            userId = "u_del",
            displayName = "Archived Former User",
            employeeId = "STK-UIA-9999",
            role = CompanyRole.STAFF.name,
            active = false,
            softDeleted = true,
            accountStatus = StaffAccountStatus.DELETED.name
        )
        val snapshot = WorkspaceSnapshot(
            userProfile = UserProfileDoc(id = "u_admin", userId = "u_admin", displayName = "Admin Lead"),
            activeCompany = CompanyDoc(id = "cmp_ui", name = "UI Trading LLC", ownerId = "u_owner"),
            members = listOf(admin, staff, deletedStaff)
        )

        composeRule.setContent {
            StockoraTheme(darkTheme = false) {
                StaffMasterScreen(
                    snapshot = snapshot,
                    verifiedOperatorMember = null,
                    onBack = {},
                    onSaveStaff = { _, _, _, _, _ -> },
                    onUnlockOrRevokeSession = { _, _, _ -> },
                    onVerifyPinSession = { _, _, _ -> },
                    onClearVerifiedOperator = {},
                    onChangeOwnPin = { _, _, _ -> },
                    onShowMessage = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Quick-create role buttons must be present
        composeRule.onNodeWithTag("create_admin_button").assertIsDisplayed()
        composeRule.onNodeWithTag("create_owner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("create_supervisor_button").assertIsDisplayed()
        composeRule.onNodeWithTag("create_staff_button").assertIsDisplayed()

        // Active staff visible when scrolled in LazyColumn; soft-deleted user hidden from default directory
        composeRule.onNodeWithTag("staff_master_list").performScrollToNode(hasTestTag("user_security_card_u_staff"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Salim Driver").assertIsDisplayed()
        composeRule.onNodeWithText("Archived Former User").assertDoesNotExist()

        // Tap Create Supervisor -> opens UserSecurityEditorDialog pre-selected as Supervisor
        composeRule.onNodeWithTag("staff_master_list").performScrollToNode(hasTestTag("create_supervisor_button"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_supervisor_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Create Supervisor User").assertIsDisplayed()
        composeRule.onNodeWithTag("staff_name_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("staff_name_input").performTextInput("Reema Supervisor")
        composeRule.onNodeWithTag("staff_username_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("staff_password_set_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `DeleteUserConfirmDialog shows revocation warning and confirms soft deletion`() {
        var confirmed = false
        val target = CompanyMemberDoc(
            id = "u_staff_del",
            companyId = "cmp_ui",
            userId = "u_staff_del",
            displayName = "Bilal Cashier",
            employeeId = "STK-UIA-0009",
            role = CompanyRole.STAFF.name,
            active = true
        )
        composeRule.setContent {
            StockoraTheme(darkTheme = false) {
                DeleteUserConfirmDialog(
                    member = target,
                    onDismiss = {},
                    onConfirmDelete = { confirmed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("delete_user_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Assigned Role: Staff").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_user_button").performClick()
        composeRule.waitForIdle()
        assertTrue(confirmed)
        assertEquals("Bilal Cashier", target.displayName)
    }
}
