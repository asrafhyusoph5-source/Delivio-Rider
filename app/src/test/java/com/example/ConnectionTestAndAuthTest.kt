package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.firebase.ConnectionCheckResult
import com.example.data.firebase.ConnectionCheckStatus
import com.example.data.firebase.ConnectionSelfTestReport
import com.example.data.firebase.ConnectionSelfTestRunner
import com.example.data.firebase.FirebaseClientProvider
import com.example.ui.screens.ConnectionTestContent
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.DelivioRiderTheme
import com.example.viewmodel.RiderViewModel
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ConnectionTestAndAuthTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firebaseClientProvider_usesSingleDefaultAppAndSameAppForAuthAndFirestore() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val defaultApp = FirebaseClientProvider.getDefaultApp(context)
        val auth = FirebaseClientProvider.getAuth(context)
        val firestore = FirebaseClientProvider.getFirestore(context)

        assertEquals(FirebaseApp.DEFAULT_APP_NAME, defaultApp.name)
        assertEquals("delivio-371d3", defaultApp.options.projectId)
        assertEquals("(default)", FirebaseClientProvider.resolveFirestoreDatabaseId(firestore, defaultApp))
        assertSame(defaultApp, auth.app)
        assertSame(defaultApp, firestore.app)
        assertSame(auth.app, firestore.app)
        assertEquals(1, FirebaseApp.getApps(context).size)
    }

    @Test
    fun evaluateInstanceSnapshot_passesOnDefaultAndFailsOnSecondAppOrFirestore() {
        val valid = ConnectionSelfTestRunner.FirebaseInstanceSnapshot(
            appName = "[DEFAULT]",
            projectId = "delivio-371d3",
            applicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            databaseId = "(default)",
            registeredApps = listOf("[DEFAULT] (delivio-371d3)"),
            authAppName = "[DEFAULT]",
            firestoreAppName = "[DEFAULT]",
            sameFirebaseAppInstance = true,
            extraFirebaseApps = emptyList(),
            hasSecondaryFirestoreInstance = false,
            secondaryFirestoreDescription = null
        )
        val (instPass, samePass) = ConnectionSelfTestRunner.evaluateInstanceSnapshot(valid)
        assertEquals(ConnectionCheckStatus.PASS, instPass.status)
        assertEquals(ConnectionCheckStatus.PASS, samePass.status)

        val withSecondAppAndDb = valid.copy(
            registeredApps = listOf("[DEFAULT] (delivio-371d3)", "secondary (other-proj)"),
            authAppName = "[DEFAULT]",
            firestoreAppName = "secondary",
            sameFirebaseAppInstance = false,
            extraFirebaseApps = listOf("secondary (project=other-proj, appId=1:2:android:3)"),
            hasSecondaryFirestoreInstance = true,
            secondaryFirestoreDescription = "repoDb(secondary) != default([DEFAULT])"
        )
        val (instFail, sameFail) = ConnectionSelfTestRunner.evaluateInstanceSnapshot(withSecondAppAndDb)
        assertEquals(ConnectionCheckStatus.FAIL, instFail.status)
        assertTrue(instFail.summary.contains("secondary"))
        assertTrue(instFail.summary.contains("second Firestore instance"))
        assertEquals(ConnectionCheckStatus.FAIL, sameFail.status)
        assertTrue(sameFail.summary.contains("Mismatch"))
    }

    @Test
    fun connectionTestContent_displaysAllRequiredValuesAndExactFieldsList() {
        val report = ConnectionSelfTestReport(
            projectId = "delivio-371d3",
            applicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            appName = "[DEFAULT]",
            databaseId = "(default)",
            authUid = "rider_uid_123",
            tokenObtained = true,
            appCheckTokenObtained = true,
            testedOrderId = "order_ready_1",
            checks = listOf(
                ConnectionCheckResult(
                    key = "auth_current_user",
                    title = "FirebaseAuth.currentUser & ID token",
                    status = ConnectionCheckStatus.PASS,
                    summary = "uid=rider_uid_123, isNull=false, token obtained (len=900)"
                ),
                ConnectionCheckResult(
                    key = "write_rider_last_seen",
                    title = "Write riders/rider_uid_123.lastSeenAt",
                    status = ConnectionCheckStatus.PASS,
                    summary = "Success: updated lastSeenAt = serverTimestamp()"
                )
            ),
            exactUpdatedFields = listOf(
                "dryRunExecuted" to "NO (inspection only — orders/{id} was NOT written)",
                "riderId" to "rider_uid_123",
                "statusHistory" to "FieldValue.arrayUnion([status='Ready', at=Timestamp (Firestore Timestamp)])",
                "updatedAt" to "FieldValue.serverTimestamp()"
            )
        )

        var runClicks = 0
        composeRule.setContent {
            DelivioRiderTheme {
                ConnectionTestContent(
                    report = report,
                    isRunning = false,
                    orderIdInput = "order_ready_1",
                    onOrderIdChange = {},
                    onRunTest = { runClicks += 1 },
                    onCopyReport = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("connection_test_list")
            .performScrollToNode(hasTestTag("connection_test_summary_card"))
        composeRule.onNodeWithTag("connection_test_summary_card").assertIsDisplayed()
        composeRule.onNodeWithText("delivio-371d3").assertIsDisplayed()
        composeRule.onNodeWithText("(default)").assertIsDisplayed()
        composeRule.onNodeWithText("rider_uid_123").assertIsDisplayed()

        composeRule.onNodeWithTag("connection_test_list")
            .performScrollToNode(hasTestTag("connection_check_write_rider_last_seen"))
        composeRule.onNodeWithTag("connection_check_write_rider_last_seen").assertIsDisplayed()

        composeRule.onNodeWithTag("connection_test_list")
            .performScrollToNode(hasTestTag("connection_exact_fields_card"))
        composeRule.onNodeWithTag("connection_exact_fields_card").assertIsDisplayed()

        composeRule.onNodeWithTag("connection_test_list")
            .performScrollToNode(hasTestTag("run_connection_test_button"))
        composeRule.onNodeWithTag("run_connection_test_button").performClick()
        assertEquals(1, runClicks)

        val exported = report.toShareableText()
        assertTrue(exported.contains("Project ID: delivio-371d3"))
        assertTrue(exported.contains("Firestore Database ID: (default)"))
        assertTrue(exported.contains("Auth UID: rider_uid_123"))
        assertTrue(exported.contains("ID Token Obtained (getIdToken(true)): true"))
        assertFalse(exported.contains("dryRunExecuted: YES"))
    }

    @Test
    fun settingsScreen_showsConnectionTestOnlyWhenDebugEnabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RiderViewModel(app)
        var opened = false

        composeRule.setContent {
            DelivioRiderTheme {
                SettingsScreen(
                    viewModel = vm,
                    onBack = {},
                    onLogout = {},
                    onOpenConnectionTest = { opened = true },
                    showConnectionTest = true
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("connection_test_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("connection_test_row").performClick()
        assertTrue(opened)
    }

    @Test
    fun settingsScreen_hidesConnectionTestWhenDebugDisabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RiderViewModel(app)

        composeRule.setContent {
            DelivioRiderTheme {
                SettingsScreen(
                    viewModel = vm,
                    onBack = {},
                    onLogout = {},
                    onOpenConnectionTest = {},
                    showConnectionTest = false
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("logout_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("connection_test_row").assertDoesNotExist()
    }
}
