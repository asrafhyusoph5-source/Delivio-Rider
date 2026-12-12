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
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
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
            secondaryFirestoreDescription = "repoDb(secondary) != default([DEFAULT])",
            hasCustomFirebaseOptions = true,
            customFirebaseOptionsDescription = "[DEFAULT](projectId=other-proj)"
        )
        val (instFail, sameFail) = ConnectionSelfTestRunner.evaluateInstanceSnapshot(withSecondAppAndDb)
        assertEquals(ConnectionCheckStatus.FAIL, instFail.status)
        assertTrue(instFail.summary.contains("secondary"))
        assertTrue(instFail.summary.contains("second Firestore instance"))
        assertTrue(instFail.summary.contains("custom FirebaseOptions"))
        assertEquals(ConnectionCheckStatus.FAIL, sameFail.status)
        assertTrue(sameFail.summary.contains("Mismatch"))
    }

    @Test
    fun connectionSelfTestReport_formatsConnectionFactsLinesForSignedInAndNullUser() {
        val signedInReport = ConnectionSelfTestReport(
            projectId = "delivio-371d3",
            applicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            appName = "[DEFAULT]",
            databaseId = "(default)",
            authAppName = "[DEFAULT]",
            authProjectId = "delivio-371d3",
            authApplicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            sameFirebaseApp = true,
            authUid = "rider_uid_123",
            tokenObtained = true,
            tokenStatusText = "YES (len=888)",
            appCheckTokenObtained = true,
            appCheckStatusText = "YES (len=320)",
            testedOrderId = "order_abc",
            orderReadResultText = "SUCCESS (status='Ready', serviceType='food', riderId=null)",
            riderWriteResultText = "SUCCESS",
            secondFirebaseAppSummary = "NO",
            secondFirestoreSummary = "NO",
            customFirebaseOptionsSummary = "NO"
        )
        val lines = signedInReport.toConnectionFactsLines()
        assertEquals(7, lines.size)
        assertTrue(lines[0].contains("uid: rider_uid_123"))
        assertTrue(lines[0].contains("getIdToken(true): YES (len=888)"))
        assertTrue(lines[1].contains("name=[DEFAULT], projectId=delivio-371d3"))
        assertTrue(lines[1].contains("databaseId=(default)"))
        assertTrue(lines[2].contains("sameApp=true"))
        assertTrue(lines[3].contains("App Check token: YES (len=320)"))
        assertTrue(lines[4].contains("Read orders/order_abc: SUCCESS"))
        assertTrue(lines[5].contains("Write riders/rider_uid_123.lastSeenAt = serverTimestamp(): SUCCESS"))
        assertTrue(lines[6].contains("secondFirebaseApp=NO | secondFirestore=NO | customFirebaseOptions=NO"))

        val signedOutReport = signedInReport.copy(
            authUid = null,
            tokenObtained = false,
            tokenStatusText = "NO (currentUser is NULL)",
            appCheckTokenObtained = false,
            appCheckStatusText = "NONE (No AppCheckProvider installed)",
            orderReadResultText = "ERROR (PERMISSION_DENIED)",
            riderWriteResultText = "SKIPPED (currentUser is NULL)"
        )
        val nullLines = signedOutReport.toConnectionFactsLines()
        assertEquals(7, nullLines.size)
        assertTrue(nullLines[0].contains("uid: NULL"))
        assertTrue(nullLines[0].contains("getIdToken(true): NO"))
        assertTrue(nullLines[3].contains("No AppCheckProvider"))
        assertTrue(nullLines[5].contains("riders/(null).lastSeenAt"))
    }

    @Test
    fun connectionTestContent_displaysAllRequiredValuesConnectionFactsAndExactFieldsList() {
        val report = ConnectionSelfTestReport(
            projectId = "delivio-371d3",
            applicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            appName = "[DEFAULT]",
            databaseId = "(default)",
            authAppName = "[DEFAULT]",
            authProjectId = "delivio-371d3",
            authApplicationId = "1:490983557590:android:badecc9a93ba750e467c77",
            sameFirebaseApp = true,
            authUid = "rider_uid_123",
            tokenObtained = true,
            tokenStatusText = "YES (len=900)",
            appCheckTokenObtained = true,
            testedOrderId = "order_ready_1",
            orderReadResultText = "SUCCESS (status='Ready')",
            riderWriteResultText = "SUCCESS",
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

        composeRule.onNodeWithText("Connection test").assertIsDisplayed()

        composeRule.onNodeWithTag("connection_test_list")
            .performScrollToNode(hasTestTag("connection_facts_card"))
        composeRule.onNodeWithTag("connection_facts_card").assertIsDisplayed()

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
        assertTrue(exported.contains("Connection Facts:"))
        assertTrue(exported.contains("FirebaseAuth.currentUser uid: rider_uid_123 | getIdToken(true): YES (len=900)"))
        assertTrue(exported.contains("Read orders/order_ready_1: SUCCESS (status='Ready')"))
        assertTrue(exported.contains("Write riders/rider_uid_123.lastSeenAt = serverTimestamp(): SUCCESS"))
        assertFalse(exported.contains("dryRunExecuted: YES"))
    }

    @Test
    fun acceptOrderErrorDialog_printsConnectionFactsAtTopOfDetailsAndClipboard() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val facts = listOf(
            "FirebaseAuth.currentUser uid: rider_uid_123 | getIdToken(true): YES (len=800)",
            "Firestore FirebaseApp: name=[DEFAULT], projectId=delivio-371d3, applicationId=1:490983557590:android:badecc9a93ba750e467c77, databaseId=(default)",
            "Auth FirebaseApp: name=[DEFAULT], projectId=delivio-371d3, applicationId=1:490983557590:android:badecc9a93ba750e467c77, sameApp=true",
            "Read orders/CHkjnrYWxjOsKC3E3rV1: SUCCESS",
            "Write riders/rider_uid_123.lastSeenAt = serverTimestamp(): SUCCESS",
            "Extra instances/options: secondFirebaseApp=NO | secondFirestore=NO | customFirebaseOptions=NO"
        )
        val details = com.example.data.models.AcceptOrderErrorDetails(
            exceptionMessage = "PERMISSION_DENIED: Missing or insufficient permissions.",
            orderId = "CHkjnrYWxjOsKC3E3rV1",
            currentStatus = "Ready",
            authUid = "rider_uid_123",
            fieldsWritten = mapOf("riderId" to "rider_uid_123"),
            shortMessage = "Permission denied while accepting this order.",
            connectionFactsLines = facts
        )

        composeRule.setContent {
            DelivioRiderTheme {
                com.example.ui.components.AcceptOrderErrorDialog(
                    errorDetails = details,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("accept_error_details_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("accept_error_connection_facts_card").assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTION FACTS").assertIsDisplayed()

        composeRule.onNodeWithTag("copy_error_details_button").performClick()
        composeRule.waitForIdle()

        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("CONNECTION FACTS:"))
        assertTrue(copied.contains("FirebaseAuth.currentUser uid: rider_uid_123 | getIdToken(true): YES (len=800)"))
        assertTrue(copied.contains("Extra instances/options: secondFirebaseApp=NO | secondFirestore=NO | customFirebaseOptions=NO"))
    }

    @Test
    fun settingsScreen_showsConnectionTestByDefault() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RiderViewModel(app)
        var opened = false

        composeRule.setContent {
            DelivioRiderTheme {
                SettingsScreen(
                    viewModel = vm,
                    onBack = {},
                    onLogout = {},
                    onOpenConnectionTest = { opened = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("connection_test_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("connection_test_row").performClick()
        assertTrue(opened)
    }

    @Test
    fun settingsScreen_hidesConnectionTestWhenExplicitlyDisabled() {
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

    @Test
    fun riderQuoteToFirestoreMap_usesConcreteTimestampWhenServerTimestampDisabled() {
        val quote = com.example.data.models.RiderQuote(
            pickupKm = 1.5,
            pickupFee = 15.0,
            deliveryFee = 45.0,
            batchIndex = 1,
            commissionRate = 10.0,
            commissionAmount = 6.0,
            gross = 60.0,
            net = 54.0,
            calculatedAtMillis = 1_700_000_000_000L,
            ratesVersion = 2L
        )
        val map = quote.toFirestoreMap(useServerTimestamp = false)
        assertTrue(map["calculatedAt"] is com.google.firebase.Timestamp)
        assertFalse(map["calculatedAt"] is com.google.firebase.firestore.FieldValue)
    }

    @Test
    fun acceptOrderChecks_flagsMissingUserOrRiderDocInsteadOfMasking() {
        val missingUserChecks = com.example.data.models.AcceptOrderRules.evaluateAcceptChecks(
            myUid = "uid_123",
            riderStatus = "active",
            riderAllowedServices = listOf("food"),
            riderTopLevelVehicleType = "motorcycle",
            orderServiceType = "food",
            orderVehicleType = "",
            orderCityId = "puerto-princesa",
            isCityServiceOn = true,
            excludeRiderIds = emptyList(),
            onHold = false,
            isCashOrder = true,
            userWalletBalance = null,
            orderRiderId = "",
            orderFulfillment = "delivery",
            orderPaymentMethod = "cod",
            orderStatus = "Ready",
            orderRiderIdIsNull = true,
            userRole = null,
            userDocExists = false,
            userRoleValidForRules = false,
            userRoleRawDesc = "SERVER READ FAILED (PERMISSION_DENIED)",
            riderDocExists = false,
            riderStatusValidForRules = false,
            riderStatusRawDesc = "SERVER READ FAILED (PERMISSION_DENIED)",
            walletBalanceValidNumberForRules = false,
            walletBalanceRawDesc = "SERVER READ FAILED (PERMISSION_DENIED)"
        )
        val statusChk = missingUserChecks.first { it.key == "rider_status" }
        val walletChk = missingUserChecks.first { it.key == "cod_wallet" }
        assertFalse(statusChk.passed)
        assertFalse(walletChk.passed)
        assertTrue(walletChk.detail.contains("SERVER READ FAILED"))
    }
}
