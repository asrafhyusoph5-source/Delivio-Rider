package com.example

import com.example.data.constants.DispatchSettings
import com.example.data.constants.GeneralDispatchEvaluator
import com.example.data.constants.OrderStepConstants
import com.example.data.models.AcceptOrderDecision
import com.example.data.models.AcceptOrderRules
import com.example.data.models.EarningsHistoryCalculator
import com.example.data.models.Order
import com.example.data.models.Rider
import com.example.data.models.Vehicle
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriorityPreparingRulesUnitTest {

    private fun testRider(): Rider = Rider(
        uid = "rider_1",
        name = "Test Rider",
        status = "active",
        isOnline = true,
        allowedServices = listOf("food", "convenience"),
        activeServices = listOf("food", "convenience"),
        vehicle = Vehicle(type = OrderStepConstants.VEHICLE_MOTORCYCLE)
    )

    private fun merchantOrder(
        id: String,
        deliveryOption: String,
        status: String,
        serviceType: String = "food",
        estimatedTip: Double = 25.0,
        deliveryFee: Double = 55.0,
        updatedAtMillis: Long = System.currentTimeMillis()
    ): Order = Order(
        id = id,
        orderNumber = "1001",
        serviceType = serviceType,
        status = status,
        deliveryOption = deliveryOption,
        badge = deliveryOption.replaceFirstChar { it.uppercase() },
        isPriority = deliveryOption.equals("priority", ignoreCase = true),
        merchantLat = 9.74,
        merchantLng = 118.74,
        pickupDistanceKm = 1.0,
        deliveryFee = deliveryFee,
        tip = estimatedTip,
        riderFeeEstimate = deliveryFee,
        updatedAt = updatedAtMillis,
        deliveredAt = updatedAtMillis
    )

    @Test
    fun normalizeDeliveryOption_handlesCaseAndMissing() {
        assertEquals("priority", AcceptOrderRules.normalizeDeliveryOption("Priority"))
        assertEquals("priority", AcceptOrderRules.normalizeDeliveryOption("PRIORITY"))
        assertEquals("saver", AcceptOrderRules.normalizeDeliveryOption(" Saver "))
        assertEquals("standard", AcceptOrderRules.normalizeDeliveryOption("STANDARD"))
        assertEquals("standard", AcceptOrderRules.normalizeDeliveryOption(null))
        assertEquals("standard", AcceptOrderRules.normalizeDeliveryOption(""))
        assertEquals("standard", AcceptOrderRules.normalizeDeliveryOption("unknown"))
    }

    @Test
    fun dispatchOfferRules_priorityAtPreparingAndReadyOnly() {
        val rider = testRider()
        val dispatch = DispatchSettings(searchRadiusKm = 10.0)
        val loc = 9.74 to 118.74

        val placed = merchantOrder("o1", "priority", "Placed Order")
        val preparing = merchantOrder("o2", "priority", "Preparing")
        val ready = merchantOrder("o3", "priority", "Ready")

        assertFalse(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = placed,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertTrue(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = preparing,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertTrue(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = ready,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
    }

    @Test
    fun dispatchOfferRules_standardAndSaverAtReadyOnly() {
        val rider = testRider()
        val dispatch = DispatchSettings(searchRadiusKm = 10.0)
        val loc = 9.74 to 118.74

        val stdPlaced = merchantOrder("s1", "standard", "Placed Order")
        val stdPreparing = merchantOrder("s2", "standard", "Preparing")
        val stdReady = merchantOrder("s3", "standard", "Ready")
        val saverPreparing = merchantOrder("v1", "saver", "Preparing")
        val saverReady = merchantOrder("v2", "saver", "Ready")

        assertFalse(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = stdPlaced,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertFalse(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = stdPreparing,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertTrue(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = stdReady,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertFalse(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = saverPreparing,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
        assertTrue(
            GeneralDispatchEvaluator.evaluateSkipReason(
                order = saverReady,
                rider = rider,
                activeOrders = emptyList(),
                riderLoc = loc,
                isPlatformServiceEnabled = true,
                isCityServiceEnabled = true,
                dispatch = dispatch
            ).isEligible
        )
    }

    @Test
    fun acceptRules_enforceDeliveryOptionAndKeepStatusUnchanged() {
        val priPreparing = AcceptOrderRules.evaluateDocument(
            exists = true,
            riderIdRaw = null,
            statusRaw = "Preparing",
            riderRequestStatusRaw = null,
            serviceTypeRaw = "food",
            excludeRiderIds = emptyList(),
            myUid = "rider_1",
            deliveryOptionRaw = "Priority"
        )
        assertEquals(AcceptOrderDecision.ALLOW_ACCEPT, priPreparing.decision)

        val priPlaced = AcceptOrderRules.evaluateDocument(
            exists = true,
            riderIdRaw = null,
            statusRaw = "Placed Order",
            riderRequestStatusRaw = null,
            serviceTypeRaw = "food",
            excludeRiderIds = emptyList(),
            myUid = "rider_1",
            deliveryOptionRaw = "priority"
        )
        assertEquals(AcceptOrderDecision.UNAVAILABLE, priPlaced.decision)

        val stdPreparing = AcceptOrderRules.evaluateDocument(
            exists = true,
            riderIdRaw = null,
            statusRaw = "Preparing",
            riderRequestStatusRaw = null,
            serviceTypeRaw = "food",
            excludeRiderIds = emptyList(),
            myUid = "rider_1",
            deliveryOptionRaw = "standard"
        )
        assertEquals(AcceptOrderDecision.UNAVAILABLE, stdPreparing.decision)

        val saverReady = AcceptOrderRules.evaluateDocument(
            exists = true,
            riderIdRaw = null,
            statusRaw = "Ready",
            riderRequestStatusRaw = null,
            serviceTypeRaw = "food",
            excludeRiderIds = emptyList(),
            myUid = "rider_1",
            deliveryOptionRaw = "SAVER"
        )
        assertEquals(AcceptOrderDecision.ALLOW_ACCEPT, saverReady.decision)

        val updates = AcceptOrderRules.buildAcceptUpdates(
            authUid = "rider_1",
            riderName = "Rider",
            riderPhone = "0917",
            riderPhotoUrl = "",
            riderVehicle = mapOf("type" to "motorcycle"),
            serviceType = "food",
            existingDbStatus = "Preparing",
            stepForOrder = OrderStepConstants.STEP_TO_MERCHANT,
            batchId = "batch_1",
            batchIndex = 1,
            feeEstimate = 55.0,
            riderQuoteMap = mapOf("net" to 55.0),
            statusHistoryValue = listOf(mapOf("status" to "Preparing", "at" to Timestamp.now())),
            updatedAtValue = Timestamp.now()
        )
        assertNull(updates["status"])
        assertEquals(
            setOf(
                "riderId", "riderName", "riderPhone", "riderPhotoUrl",
                "riderStep", "batchId", "batchIndex", "riderFeeEstimate",
                "riderQuote", "riderVehicle", "statusHistory", "updatedAt"
            ),
            updates.keys
        )
    }

    @Test
    fun acceptChecks_includeDeliveryOptionStatusAndRiderRequestStatus() {
        val checks = AcceptOrderRules.evaluateAcceptChecks(
            myUid = "rider_1",
            riderStatus = "active",
            riderAllowedServices = listOf("food"),
            riderTopLevelVehicleType = "motorcycle",
            orderServiceType = "food",
            orderVehicleType = "motorcycle",
            orderCityId = "city_1",
            isCityServiceOn = true,
            excludeRiderIds = emptyList(),
            onHold = false,
            isCashOrder = false,
            userWalletBalance = 100.0,
            orderRiderId = "",
            orderStatus = "Preparing",
            orderDeliveryOption = "PRIORITY",
            riderRequestStatus = "searching"
        )
        val statusCheck = checks.first { it.key == "order_status_valid" }
        val deliveryOptionCheck = checks.first { it.key == "delivery_option" }
        val reqStatusCheck = checks.first { it.key == "rider_request_status" }

        assertTrue(statusCheck.passed)
        assertTrue(deliveryOptionCheck.detail.contains("priority"))
        assertTrue(reqStatusCheck.detail.contains("searching"))
    }

    @Test
    fun cancelledOrder_hasZeroEarningsAndExcludedFromTotals() {
        val now = 1_735_000_000_000L
        val delivered = merchantOrder("d1", "standard", "Delivered", deliveryFee = 60.0, estimatedTip = 20.0, updatedAtMillis = now)
        val cancelled = merchantOrder("c1", "priority", "Cancelled", deliveryFee = 80.0, estimatedTip = 30.0, updatedAtMillis = now)

        val summary = EarningsHistoryCalculator.computeTodaySummary(
            deliveredOrders = listOf(delivered),
            questClaims = emptyList(),
            sessionClaims = emptyList(),
            nowMillis = now,
            cancelledOrders = listOf(cancelled)
        )

        assertEquals(1, summary.jobsCount)
        assertEquals(2, summary.trips.size)
        val cancelledTrip = summary.trips.first { it.id == "c1" }
        assertTrue(cancelledTrip.isCancelled)
        assertEquals(0.0, cancelledTrip.deliveryIncomeAfterCommission, 0.001)
        assertEquals(0.0, cancelledTrip.totalTips, 0.001)
        assertEquals(0.0, cancelledTrip.totalIncome, 0.001)
        assertEquals(delivered.estimatedEarnings, summary.totalIncome, 0.001)
    }
}
