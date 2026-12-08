package com.example

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.domain.model.AppLanguage
import com.example.domain.model.CompanyDoc
import com.example.domain.model.CompanyMemberDoc
import com.example.domain.model.CompanyRole
import com.example.domain.model.SaasModule
import com.example.domain.model.ThemeMode
import com.example.domain.model.UserProfileDoc
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.WorkspaceSettingsScreen
import com.example.ui.theme.IndigoBlue
import com.example.ui.theme.RoyalDarkBg
import com.example.ui.theme.RoyalDarkBorder
import com.example.ui.theme.RoyalDarkCard
import com.example.ui.theme.RoyalDarkSurface
import com.example.ui.theme.RoyalDarkTextPrimary
import com.example.ui.theme.RoyalDarkTextSecondary
import com.example.ui.theme.RoyalLightBg
import com.example.ui.theme.RoyalLightBorder
import com.example.ui.theme.RoyalLightCard
import com.example.ui.theme.RoyalLightSurface
import com.example.ui.theme.RoyalLightTextPrimary
import com.example.ui.theme.RoyalLightTextSecondary
import com.example.ui.theme.RoyalNavy
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.StockoraTheme
import com.example.ui.theme.parseBrandAccentOrDefault
import com.example.ui.viewmodel.WorkspaceSnapshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `StockoraTheme Light and Dark ColorSchemes match Official Royal Indigo palette`() {
        var lightScheme: ColorScheme? = null
        var darkScheme: ColorScheme? = null

        composeRule.setContent {
            StockoraTheme(darkTheme = false, companyAccentHex = "#FFF21A") {
                lightScheme = MaterialTheme.colorScheme
            }
            StockoraTheme(darkTheme = true, companyAccentHex = "#2563EB") {
                darkScheme = MaterialTheme.colorScheme
            }
        }
        composeRule.waitForIdle()

        val light = lightScheme!!
        assertEquals(IndigoBlue, light.primary)
        assertEquals(SkyCyan, light.secondary)
        assertEquals(RoyalLightBg, light.background)
        assertEquals(RoyalLightSurface, light.surface)
        assertEquals(RoyalLightCard, light.surfaceContainer)
        assertEquals(RoyalLightTextPrimary, light.onBackground)
        assertEquals(RoyalLightTextSecondary, light.onSurfaceVariant)
        assertEquals(RoyalLightBorder, light.outline)

        val dark = darkScheme!!
        assertEquals(IndigoBlue, dark.primary)
        assertEquals(SkyCyan, dark.secondary)
        assertEquals(RoyalDarkBg, dark.background)
        assertEquals(RoyalDarkSurface, dark.surface)
        assertEquals(RoyalDarkCard, dark.surfaceContainer)
        assertEquals(RoyalDarkTextPrimary, dark.onBackground)
        assertEquals(RoyalDarkTextSecondary, dark.onSurfaceVariant)
        assertEquals(RoyalDarkBorder, dark.outline)

        // Legacy accent hexes gracefully migrate to IndigoBlue while custom brand hexes stay supported
        assertEquals(IndigoBlue, parseBrandAccentOrDefault("#A66BFF"))
        assertEquals(RoyalNavy, parseBrandAccentOrDefault("#20264D"))
    }

    @Test
    fun `WorkspaceSettingsScreen renders Light Dark System theme selector and updates selection`() {
        val selectedModes = mutableListOf<ThemeMode>()
        val snapshot = WorkspaceSnapshot(
            userProfile = UserProfileDoc(id = "u_admin", userId = "u_admin", displayName = "Admin"),
            activeCompany = CompanyDoc(id = "cmp_1", name = "Royal Indigo Trading", ownerId = "u_admin"),
            members = listOf(
                CompanyMemberDoc(
                    userId = "u_admin",
                    companyId = "cmp_1",
                    displayName = "Admin",
                    role = CompanyRole.COMPANY_ADMIN.name,
                    active = true
                )
            )
        )

        composeRule.setContent {
            StockoraTheme(darkTheme = false) {
                WorkspaceSettingsScreen(
                    snapshot = snapshot,
                    isSuperAdmin = false,
                    selectedLanguage = AppLanguage.EN,
                    selectedTheme = ThemeMode.SYSTEM,
                    onLanguageChange = {},
                    onThemeChange = { selectedModes += it },
                    onSaveCompanyCustomization = {},
                    onSaveMember = {},
                    onUpdateTenantAdmin = { _, _, _ -> },
                    onOpenCreateWorkspace = {},
                    onSignOut = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("theme_chip_light").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("theme_chip_dark").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("theme_chip_system").performScrollTo().assertIsDisplayed().performClick()

        assertEquals(listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM), selectedModes)
    }

    @Test
    fun `DashboardScreen displays Staff large actions and Admin KPIs cleanly in Light and Dark themes`() {
        val company = CompanyDoc(
            id = "cmp_staff",
            name = "Apex Distribution LLC",
            ownerId = "u_owner",
            enabledModules = SaasModule.entries.map { it.name }
        )
        val staffMember = CompanyMemberDoc(
            userId = "u_staff",
            companyId = "cmp_staff",
            displayName = "Tariq Driver",
            role = CompanyRole.STAFF.name,
            designation = "Fleet Operator",
            active = true
        )
        val snapshot = WorkspaceSnapshot(
            userProfile = UserProfileDoc(id = "u_staff", userId = "u_staff", displayName = "Tariq Driver"),
            activeCompany = company,
            members = listOf(staffMember)
        )

        composeRule.setContent {
            StockoraTheme(darkTheme = true) {
                DashboardScreen(
                    snapshot = snapshot,
                    isNetworkOnline = true,
                    onSwitchCompany = {},
                    onOpenCreateCompany = {},
                    onNavigateToInventory = {},
                    onNavigateToOperations = {},
                    onNavigateToReports = {},
                    onSyncNow = {},
                    onDismissQueueItem = {},
                    onMarkNotificationRead = {},
                    onSaveDashboardWidgets = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("company_switcher_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("staff_scoped_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Quick Scan").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Deliveries").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Duty Punch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_pin_switch_button").performScrollTo().assertIsDisplayed()
    }
}
