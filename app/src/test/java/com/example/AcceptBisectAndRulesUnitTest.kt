package com.example

import com.example.data.constants.OrderStepConstants
import com.example.data.firebase.AcceptBisectReport
import com.example.data.firebase.AcceptBisectRunner
import com.example.data.firebase.BisectStepResult
import com.example.data.firebase.BisectStepStatus
import com.example.data.firebase.ConnectionCheckResult
import com.example.data.firebase.ConnectionCheckStatus
import com.example.data.firebase.ConnectionSelfTestReport
import com.example.data.models.AcceptOrderRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptBisectAndRulesUnitTest {

    @Test
    fun releaseUpdates_clearsRiderFieldsWithoutTouchingExcludeRiderIds() {
        val sentinelDelete = "DELETE_FIELD"
        val sentinelTimestamp = "SERVER_TS"

        val updates = AcceptBisectRunner.buildTestOrderReleaseUpdates(
            restoreStatus = OrderStepConstants.STATUS_READY,
            updatedAtValue = sentinelTimestamp,
            deleteFieldValue = sentinelDelete
        )

        assertTrue(updates.containsKey("riderId"))
        assertNull(updates["riderId"])
        assertEquals(sentinelTimestamp, updates["updatedAt"])
        assertEquals(OrderStepConstants.STATUS_READY, updates["status"])
        assertFalse(updates.containsKey("excludeRiderIds"))

        val expectedDeleted = listOf(
            "riderName",
            "riderPhone",
            "riderPhotoUrl",
            "riderStep",
            "batchId",
            "batchIndex",
            "riderFeeEstimate",
            "riderQuote",
            "riderVehicle"
        )
        expectedDeleted.forEach { key ->
            assertEquals("Expected delete sentinel for $key", sentinelDelete, updates[key])
        }
    }

    @Test
    fun findFirstDeniedStep_returnsEarliestDeniedStep() {
        val readPass = BisectStepResult(1, "READ_PATH", "orders/{id}", "orders/o1", BisectStepStatus.PASS)
        val readDenied = BisectStepResult(1, "READ_PATH", "users/customer1", "users/customer1", BisectStepStatus.DENIED, errorMessage = "PERMISSION_DENIED")
        val writeDenied = BisectStepResult(3, "WRITE_MINIMAL", "Minimal updateDoc", "orders/o1", BisectStepStatus.DENIED, errorMessage = "PERMISSION_DENIED")

        val first = AcceptBisectRunner.findFirstDeniedStep(
            listOf(readPass, readDenied),
            emptyList(),
            listOf(writeDenied)
        )
        assertEquals(readDenied, first)

        val allPass = AcceptBisectRunner.findFirstDeniedStep(
            listOf(readPass),
            listOf(BisectStepResult(2, "QUERY", "Active", "orders", BisectStepStatus.SKIPPED)),
            emptyList()
        )
        assertNull(allPass)
    }

    @Test
    fun shareableReport_containsReadsHeaderFirstDeniedAndCombinedOutput() {
        val deniedStep = BisectStepResult(
            stepNumber = 4,
            category = "WRITE_FULL",
            title = "Full-field updateDoc(orders/{id})",
            pathOrQuery = "orders/ord-123",
            status = BisectStepStatus.DENIED,
            errorMessage = "PERMISSION_DENIED: Missing permissions"
        )
        val bisect = AcceptBisectReport(
            authUid = "rider-uid-1",
            testOrderId = "ord-123",
            originalOrderStatus = "Ready",
            readPaths = listOf(
                BisectStepResult(1, "READ_PATH", "Order doc", "orders/ord-123", BisectStepStatus.PASS),
                BisectStepResult(1, "READ_PATH", "Rider profile", "riders/rider-uid-1", BisectStepStatus.PASS)
            ),
            queryChecks = listOf(
                BisectStepResult(2, "QUERY", "Active orders", "collection=orders, whereEqualTo(riderId, \"rider-uid-1\")", BisectStepStatus.PASS)
            ),
            writeSteps = listOf(
                BisectStepResult(3, "WRITE_MINIMAL", "Minimal updateDoc(orders/{id})", "orders/ord-123", BisectStepStatus.PASS),
                deniedStep
            ),
            releaseAfterTestNote = "Released orders/ord-123 after Step 3",
            firstDeniedStep = deniedStep
        )
        val connReport = ConnectionSelfTestReport(
            appName = "[DEFAULT]",
            projectId = "delivio-test",
            authUid = "rider-uid-1",
            checks = listOf(
                ConnectionCheckResult("auth", "Auth", ConnectionCheckStatus.PASS, "OK")
            )
        )

        val combined = AcceptBisectRunner.buildCombinedShareableText(connReport, bisect)
        assertTrue(combined.contains("=== DELIVIO DRIVER CONNECTION TEST ==="))
        assertTrue(combined.contains("=== ACCEPT BISECT ==="))
        assertTrue(combined.contains("FIRST DENIED STEP: Step 4 (Full-field updateDoc(orders/{id})) | path=orders/ord-123"))
        assertTrue(combined.contains("1. Accept reads these paths:"))
        assertTrue(combined.contains("[PASS] orders/ord-123"))
        assertTrue(combined.contains("[DENIED] Step 4: Full-field updateDoc(orders/{id}) | orders/ord-123"))
        assertTrue(combined.contains("Released orders/ord-123 after Step 3"))
    }

    @Test
    fun acceptChecks_succeedEvenWhenOptionalExternalFieldsUseCachedFallback() {
        val checks = AcceptOrderRules.evaluateAcceptChecks(
            myUid = "rider-1",
            riderStatus = "active",
            riderAllowedServices = emptyList(),
            riderTopLevelVehicleType = "motorcycle",
            orderServiceType = "food",
            orderVehicleType = "",
            orderCityId = "city-1",
            isCityServiceOn = true,
            excludeRiderIds = emptyList(),
            onHold = false,
            isCashOrder = true,
            userWalletBalance = 150.0,
            orderRiderId = "",
            orderFulfillment = "delivery",
            orderPaymentMethod = "cod",
            orderStatus = OrderStepConstants.STATUS_READY,
            orderRiderIdIsNull = true,
            userRole = "rider",
            userDocExists = true,
            userRoleValidForRules = true,
            riderDocExists = true,
            riderStatusValidForRules = true,
            riderAllowedServicesValidForRules = true,
            riderAllowedServicesEmptyMeansAll = true
        )
        assertTrue(checks.all { it.passed })
    }
}
