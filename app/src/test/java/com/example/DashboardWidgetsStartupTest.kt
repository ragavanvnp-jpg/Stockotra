package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.domain.model.CompanyDoc
import com.example.domain.model.UserProfileDoc
import com.example.ui.screens.DashboardScreen
import com.example.ui.theme.StockoraTheme
import com.example.ui.viewmodel.WorkspaceSnapshot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DashboardWidgetsStartupTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `DashboardScreen deduplicates persisted dashboardWidgets keys without crashing`() {
        val snapshot = WorkspaceSnapshot(
            userProfile = UserProfileDoc(
                id = "u_1",
                userId = "u_1",
                displayName = "Alex Owner",
                dashboardWidgets = listOf(
                    "KPI_OVERVIEW",
                    "KPI_OVERVIEW",
                    "OPERATIONS_HUB",
                    "OPERATIONS_HUB"
                )
            ),
            activeCompany = CompanyDoc(
                id = "cmp_1",
                name = "Stockora Test Trading",
                ownerId = "u_1"
            )
        )

        composeRule.setContent {
            StockoraTheme(darkTheme = true) {
                DashboardScreen(
                    snapshot = snapshot,
                    isNetworkOnline = false,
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
        composeRule.onNodeWithText("Stockora Test Trading").assertIsDisplayed()
    }
}
