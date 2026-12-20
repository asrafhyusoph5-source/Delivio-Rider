package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.constants.OrderStepConstants
import com.example.data.models.Rider
import com.example.data.models.Vehicle
import com.example.ui.components.OnlineOfflinePill
import com.example.ui.components.OrderDetailsSheet
import com.example.ui.screens.DrawerMenuPanel
import com.example.ui.screens.ProfileContent
import com.example.ui.screens.ServiceTypesContent
import com.example.ui.screens.formatAssignedCityName
import com.example.ui.theme.DelivioRiderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class NavigationDrawerProfileServicesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun serviceTypesContent_showsAllSixServicesAndLockReasonsAndTogglesUnlockedService() {
        val rider = Rider(
            uid = "r1",
            name = "Test Driver",
            cityId = "puerto_princesa",
            vehicle = Vehicle(type = "tricycle"),
            allowedServices = listOf(
                OrderStepConstants.SERVICE_FOOD,
                OrderStepConstants.SERVICE_MART,
                OrderStepConstants.SERVICE_PARCEL,
                OrderStepConstants.SERVICE_PABILI,
                OrderStepConstants.SERVICE_TAXI
            ), // SERVICE_REQUEST admin-disabled
            activeServices = listOf(OrderStepConstants.SERVICE_PARCEL)
        )
        val toggled = mutableListOf<Pair<String, Boolean>>()
        var backedOut = false

        composeRule.setContent {
            DelivioRiderTheme {
                ServiceTypesContent(
                    rider = rider,
                    isPlatformServiceOn = { svc -> svc != OrderStepConstants.SERVICE_PARCEL }, // parcel platform-disabled
                    isCityServiceOn = { svc -> svc != OrderStepConstants.SERVICE_TAXI }, // taxi city-disabled
                    cityDisplayName = "Puerto Princesa",
                    onToggleService = { svc, enabled -> toggled.add(svc to enabled) },
                    onBack = { backedOut = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Service Types").assertIsDisplayed()

        // 1. food -> locked by vehicle (tricycle only supports parcel & taxi)
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_FOOD}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_FOOD}").assertIsDisplayed()
        composeRule.onNodeWithText("Delivio Food").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_FOOD}").assertIsNotEnabled()

        // 2. convenience (Delivio Mart) -> locked by vehicle
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_MART}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_MART}").assertIsDisplayed()
        composeRule.onNodeWithText("Delivio Mart").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_MART}").assertIsNotEnabled()

        // 3. parcel -> locked by platform
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_PARCEL}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_PARCEL}").assertIsDisplayed()
        composeRule.onNodeWithText("Delivio Parcel").assertIsDisplayed()
        composeRule.onNodeWithText("Disabled platform-wide").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_PARCEL}").assertIsNotEnabled()

        // 4. pabili -> locked by vehicle
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_PABILI}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_PABILI}").assertIsDisplayed()
        composeRule.onNodeWithText("Delivio Pabili").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_PABILI}").assertIsNotEnabled()

        // 5. request_rider (Delivio Instant) -> blocked by admin (allowedServices lacks request_rider): completely hidden!
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}").assertDoesNotExist()
        composeRule.onNodeWithText("Delivio Instant").assertDoesNotExist()
        composeRule.onNodeWithText("Disabled for your account by admin").assertDoesNotExist()

        // 6. taxi -> locked by city
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_TAXI}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_TAXI}").assertIsDisplayed()
        composeRule.onNodeWithText("Delivio Taxi").assertIsDisplayed()
        composeRule.onNodeWithText("Disabled in Puerto Princesa").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_TAXI}").assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backedOut)
        assertTrue(toggled.isEmpty())
    }

    @Test
    fun serviceTypesContent_allowsTogglingUnlockedServicesForMotorcycle() {
        val rider = Rider(
            uid = "r2",
            name = "Moto Driver",
            cityId = "puerto_princesa",
            vehicle = Vehicle(type = "motorcycle"),
            allowedServices = OrderStepConstants.ALL_SERVICES,
            activeServices = listOf(OrderStepConstants.SERVICE_FOOD)
        )
        val toggled = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            DelivioRiderTheme {
                ServiceTypesContent(
                    rider = rider,
                    cityDisplayName = "Puerto Princesa",
                    onToggleService = { svc, enabled -> toggled.add(svc to enabled) },
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_MART}"))
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_MART}").assertIsEnabled().performClick()
        assertEquals(listOf(OrderStepConstants.SERVICE_MART to true), toggled)
    }

    @Test
    fun onlineOfflinePill_updatesTextInstantlyBetweenOfflineAndOnline() {
        var onlineState by mutableStateOf(false)
        var clickCount = 0

        composeRule.setContent {
            DelivioRiderTheme {
                OnlineOfflinePill(
                    isOnline = onlineState,
                    onClick = { clickCount++ }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("online_offline_pill").assertIsDisplayed()
        composeRule.onNodeWithText("Offline").assertIsDisplayed()
        composeRule.onNodeWithText("Online").assertDoesNotExist()

        composeRule.runOnUiThread { onlineState = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Online").assertIsDisplayed()
        composeRule.onNodeWithText("Offline").assertDoesNotExist()

        composeRule.onNodeWithTag("online_offline_pill").performClick()
        assertEquals(1, clickCount)
    }

    @Test
    fun orderDetailsSheet_idleShowsMatchingStatusTitleAndButtonWithConfirmation() {
        var onlineState by mutableStateOf(false)
        var toggleCalls = 0

        composeRule.setContent {
            DelivioRiderTheme {
                OrderDetailsSheet(
                    batchStops = emptyList(),
                    currentStop = null,
                    activeOrders = emptyList(),
                    isOnline = onlineState,
                    walletBalance = 500.0,
                    todayEarnings = 250.0,
                    todayTrips = 3,
                    currencySymbol = "₱",
                    supportPhone = null,
                    onGoOnlineClick = { toggleCalls++ },
                    onAdvanceStep = { _, _ -> },
                    onReportProblem = {},
                    onCallClick = { _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("You are Offline").assertIsDisplayed()
        composeRule.onNodeWithTag("go_online_button").assertIsDisplayed()
        composeRule.onNodeWithText("Offline").assertIsDisplayed()
        composeRule.onNodeWithTag("go_offline_button").assertDoesNotExist()

        // Tap Offline button -> asks "Go Online?" first; Cancel does not toggle
        composeRule.onNodeWithTag("go_online_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Go Online?").assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_online_toggle_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, toggleCalls)

        // Tap Offline button -> confirm "Go Online" toggles state
        composeRule.onNodeWithTag("go_online_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_online_toggle_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggleCalls)

        composeRule.runOnUiThread { onlineState = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("You are Online").assertIsDisplayed()
        composeRule.onNodeWithTag("go_offline_button").assertIsDisplayed()
        composeRule.onNodeWithText("Online").assertIsDisplayed()
        composeRule.onNodeWithTag("go_online_button").assertDoesNotExist()

        // Tap Online button -> asks "Go Offline?" first -> confirm
        composeRule.onNodeWithTag("go_offline_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Go Offline?").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_online_toggle_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, toggleCalls)
    }

    @Test
    fun drawerMenuPanel_tappingGreetingOpensProfile_andServiceTypeDoesNotExpandInPlace() {
        val rider = Rider(uid = "r3", name = "Test User")
        val routes = mutableListOf<String>()
        var closeCount = 0

        composeRule.setContent {
            DelivioRiderTheme {
                DrawerMenuPanel(
                    isOpen = true,
                    rider = rider,
                    unreadInboxCount = 2,
                    averageRating = 4.9,
                    reviewCount = 12,
                    onClose = { closeCount++ },
                    onNavigate = { routes.add(it) }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Hi, Test 👋").assertIsDisplayed()
        composeRule.onNodeWithText("My profile").assertDoesNotExist()
        composeRule.onNodeWithTag("drawer_online_status_card").assertDoesNotExist()
        composeRule.onNodeWithTag("drawer_online_switch").assertDoesNotExist()

        composeRule.onNodeWithTag("drawer_profile_greeting_button").performClick()
        assertEquals(listOf("profile"), routes)
        assertEquals(1, closeCount)

        composeRule.onNodeWithTag("drawer_service_type_item").performScrollTo().performClick()
        // Service Type should navigate immediately rather than expanding inline cards
        composeRule.onNodeWithText("Delivio Food").assertDoesNotExist()
        assertEquals(listOf("profile", "service_types"), routes)
        assertEquals(2, closeCount)
    }

    @Test
    fun profileContent_omitsRatingsCardAndCompletedTrips_showsFormattedCityAndNavigatesOnRatingTap() {
        val rider = Rider(
            uid = "r4",
            name = "Test User",
            riderCode = "DRV-101",
            cityId = "puerto_princesa",
            rating = 4.85,
            totalTrips = 120
        )
        var reviewsOpened = false

        composeRule.setContent {
            DelivioRiderTheme {
                ProfileContent(
                    rider = rider,
                    cityDisplayName = "puerto_princesa",
                    onBack = {},
                    onNavigateToReviews = { reviewsOpened = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Completed Trips").assertDoesNotExist()
        composeRule.onNodeWithText("Ratings and reviews").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_ratings_reviews_row").assertDoesNotExist()

        composeRule.onNodeWithTag("profile_assigned_city_stat").assertIsDisplayed()
        composeRule.onNodeWithText("Assigned City").assertIsDisplayed()
        composeRule.onNodeWithText("Puerto Princesa").assertIsDisplayed()

        composeRule.onNodeWithTag("profile_rating_stat").assertIsDisplayed().performClick()
        assertTrue(reviewsOpened)
        assertEquals("Puerto Princesa", formatAssignedCityName("", "puerto_princesa"))
        assertEquals("Puerto Princesa", formatAssignedCityName("puerto princesa", ""))
    }

    @Test
    fun acceptOrderRules_checksAllEightConditionsAndCanonicalizesServices() {
        // Canonical service mapping ("instant" -> "request_rider", "mart" -> "convenience")
        val normalized = OrderStepConstants.normalizeOrderServiceKeys(
            listOf("food", "mart", "parcel", "pabili", "instant", "taxi")
        )
        assertEquals(
            listOf("food", "convenience", "parcel", "pabili", "request_rider", "taxi"),
            normalized
        )
        assertTrue(OrderStepConstants.isServiceAllowedMatch(listOf("instant"), "request_rider"))
        assertTrue(OrderStepConstants.isServiceAllowedMatch(listOf("request_rider"), "instant"))

        // Evaluate 12 checks: failing rider status, vehicle match, city off, excluded, onHold, negative cash wallet, taken riderId, invalid serviceType/status/fulfillment/timestamp
        val checks = com.example.data.models.AcceptOrderRules.evaluateAcceptChecks(
            myUid = "rider_1",
            riderStatus = "suspended",
            riderAllowedServices = listOf("food", "instant"),
            riderTopLevelVehicleType = "",
            riderFallbackVehicleType = "motorcycle",
            orderServiceType = "parcel",
            orderVehicleType = "sedan",
            orderCityId = "puerto_princesa",
            isCityServiceOn = false,
            excludeRiderIds = listOf("rider_1"),
            onHold = true,
            isCashOrder = true,
            userWalletBalance = -50.0,
            orderRiderId = "other_rider",
            orderFulfillment = "pickup",
            orderPaymentMethod = "cod",
            orderStatus = "ready",
            statusHistoryAtValue = 1700000000000L,
            orderRiderIdIsNull = false
        )
        val byKey = checks.associateBy { it.key }
        assertEquals(14, checks.size)
        assertFalse(byKey.getValue("rider_status").passed)
        assertTrue(byKey.getValue("service_type_valid").passed)
        assertFalse(byKey.getValue("order_status_valid").passed)
        assertTrue(byKey.containsKey("delivery_option"))
        assertTrue(byKey.containsKey("rider_request_status"))
        assertFalse(byKey.getValue("fulfillment_delivery").passed)
        assertFalse(byKey.getValue("allowed_services").passed)
        assertFalse(byKey.getValue("vehicle_match").passed)
        assertFalse(byKey.getValue("city_service").passed)
        assertFalse(byKey.getValue("exclude_riders").passed)
        assertFalse(byKey.getValue("on_hold").passed)
        assertFalse(byKey.getValue("cod_wallet").passed)
        assertFalse(byKey.getValue("rider_id_empty").passed)
        assertFalse(byKey.getValue("status_history_at_type").passed)

        // When riderId is already me -> ALREADY_OURS
        val alreadyOursEval = com.example.data.models.AcceptOrderRules.evaluateDocument(
            exists = true,
            riderIdRaw = "rider_1",
            statusRaw = "Preparing",
            riderRequestStatusRaw = null,
            serviceTypeRaw = "instant",
            excludeRiderIds = emptyList(),
            myUid = "rider_1",
            onHold = false
        )
        assertEquals(com.example.data.models.AcceptOrderDecision.ALREADY_OURS, alreadyOursEval.decision)
    }

    @Test
    fun acceptOrderErrorDialog_showsShortMessageAndDetailsButtonRevealingFailedChecks() {
        val tsAt = com.google.firebase.Timestamp.now()
        val checks = com.example.data.models.AcceptOrderRules.evaluateAcceptChecks(
            myUid = "rider_1",
            riderStatus = "active",
            riderAllowedServices = listOf("food"),
            riderTopLevelVehicleType = "motorcycle",
            orderServiceType = "taxi",
            orderVehicleType = "car4",
            orderCityId = "puerto_princesa",
            isCityServiceOn = true,
            excludeRiderIds = emptyList(),
            onHold = false,
            isCashOrder = false,
            userWalletBalance = 100.0,
            orderRiderId = "",
            orderFulfillment = "delivery",
            orderPaymentMethod = "wallet",
            orderStatus = "Ready",
            statusHistoryAtValue = tsAt,
            orderRiderIdIsNull = true
        )
        val details = com.example.data.models.AcceptOrderErrorDetails(
            exceptionMessage = "PERMISSION_DENIED",
            orderId = "ord_99",
            currentStatus = "Ready",
            authUid = "rider_1",
            shortMessage = com.example.data.models.AcceptOrderRules.buildShortFailureMessage(checks, "PERMISSION_DENIED"),
            checks = checks,
            rawServiceType = "taxi",
            rawVehicleType = "car4",
            rawFulfillment = "delivery",
            rawPaymentMethod = "wallet",
            rawStatus = "Ready",
            rawCityId = "puerto_princesa",
            statusHistoryAtType = com.example.data.models.StatusHistoryHelper.describeAtType(tsAt),
            rawUserRole = "String(\"rider\")",
            rawWalletBalance = "String(\"0\")",
            rawExcludeRiderIds = "null (explicit null)",
            rawOnHold = "Boolean(false)",
            writesInAccept = listOf(
                com.example.data.models.AcceptWriteRecord(
                    path = "orders/ord_99",
                    operation = "update",
                    fields = listOf("riderId", "statusHistory", "updatedAt"),
                    status = com.example.data.models.AcceptWriteStatus.PASS
                ),
                com.example.data.models.AcceptWriteRecord(
                    path = "riders/rider_1/offerLog/ord_99",
                    operation = "create",
                    fields = listOf("orderId", "outcome", "at"),
                    status = com.example.data.models.AcceptWriteStatus.DENIED,
                    errorMessage = "PERMISSION_DENIED: Missing or insufficient permissions."
                )
            )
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

        composeRule.onNodeWithTag("accept_order_error_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_error_short_message").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_error_details_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("accept_order_error_details_view").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_error_writes_header").assertIsDisplayed()
        composeRule.onNodeWithText("Writes in this accept").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_error_denied_paths_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Denied path: riders/rider_1/offerLog/ord_99").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_write_row_0").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_write_row_1").assertIsDisplayed()
        composeRule.onNodeWithText("orders/ord_99").assertExists()
        composeRule.onNodeWithText("riders/rider_1/offerLog/ord_99").assertExists()
        composeRule.onNodeWithText("Error: PERMISSION_DENIED: Missing or insufficient permissions.").assertExists()
        composeRule.onNodeWithTag("accept_check_vehicle_match").assertExists()
        composeRule.onNodeWithTag("accept_check_allowed_services").assertExists()
        composeRule.onNodeWithTag("accept_error_raw_values_card").assertExists()
        composeRule.onNodeWithText("• order.serviceType: \"taxi\"").assertExists()
        composeRule.onNodeWithText("• order.vehicleType: \"car4\"").assertExists()
        composeRule.onNodeWithText("• order.fulfillment: \"delivery\"").assertExists()
        composeRule.onNodeWithText("• order.paymentMethod: \"wallet\"").assertExists()
        composeRule.onNodeWithText("• order.status: \"Ready\"").assertExists()
        composeRule.onNodeWithText("• order.cityId: \"puerto_princesa\"").assertExists()
        composeRule.onNodeWithText("• statusHistory[new].at: Timestamp (Firestore Timestamp)").assertExists()
        composeRule.onNodeWithText("• users/{uid}.role (raw): String(\"rider\")").assertExists()
        composeRule.onNodeWithText("• users/{uid}.walletBalance (raw): String(\"0\")").assertExists()
        composeRule.onNodeWithText("• order.excludeRiderIds (raw): null (explicit null)").assertExists()
    }

    @Test
    fun serviceTypesContent_hidesAdminBlockedAndRestoresWithPreviousDriverSwitchOnAllow() {
        var riderState by mutableStateOf(
            Rider(
                uid = "r_live",
                name = "Live Rider",
                cityId = "puerto_princesa",
                vehicle = Vehicle(type = "motorcycle"),
                allowedServices = OrderStepConstants.ALL_SERVICES,
                activeServices = listOf(
                    OrderStepConstants.SERVICE_FOOD,
                    OrderStepConstants.SERVICE_MART,
                    OrderStepConstants.SERVICE_PARCEL,
                    OrderStepConstants.SERVICE_PABILI,
                    OrderStepConstants.SERVICE_REQUEST
                    // driver switched off taxi themselves
                ),
                blockedServices = emptyList()
            )
        )

        composeRule.setContent {
            DelivioRiderTheme {
                ServiceTypesContent(
                    rider = riderState,
                    cityDisplayName = "Puerto Princesa",
                    onToggleService = { _, _ -> },
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Driver switched off taxi themselves -> still visible with switch OFF
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_TAXI}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_TAXI}").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_TAXI}").assertIsEnabled().assertIsOff()

        // Instant (request_rider) initially allowed & ON
        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_REQUEST}").assertIsEnabled().assertIsOn()

        // Admin blocks Instant live -> disappears completely (no row, no message)
        composeRule.runOnUiThread {
            val access = OrderStepConstants.parseRiderServiceAccess(
                mapOf(
                    "allowedServices" to listOf("food", "convenience", "parcel", "pabili", "instant", "taxi"),
                    "driverToggles" to mapOf("instant" to "blocked", "taxi" to "allowed")
                )
            )
            riderState = riderState.copy(
                allowedServices = access.allowedServices,
                blockedServices = access.blockedServices
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}").assertDoesNotExist()
        composeRule.onNodeWithText("Delivio Instant").assertDoesNotExist()

        // Admin allows Instant again -> returns with driver's switch still ON
        composeRule.runOnUiThread {
            val access = OrderStepConstants.parseRiderServiceAccess(
                mapOf(
                    "allowedServices" to listOf("food", "convenience", "parcel", "pabili", "instant", "taxi"),
                    "driverToggles" to mapOf("instant" to "allowed", "taxi" to "allowed")
                )
            )
            riderState = riderState.copy(
                allowedServices = access.allowedServices,
                blockedServices = access.blockedServices
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("service_types_list").performScrollToNode(hasTestTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}"))
        composeRule.onNodeWithTag("service_type_card_${OrderStepConstants.SERVICE_REQUEST}").assertIsDisplayed()
        composeRule.onNodeWithTag("service_type_switch_${OrderStepConstants.SERVICE_REQUEST}").assertIsEnabled().assertIsOn()
    }

    @Test
    fun parseRiderServiceAccess_andDispatchEvaluators_filterAdminBlockedServices() {
        // 1. Parse admin toggle maps + explicit blocked lists + canonicalization ("instant" <-> "request_rider")
        val accessFromMap = OrderStepConstants.parseRiderServiceAccess(
            mapOf(
                "allowedServices" to listOf("food", "convenience", "parcel", "pabili", "instant", "taxi"),
                "driverToggles" to mapOf("instant" to "Blocked", "food" to "Allowed"),
                "blockedServices" to listOf("parcel")
            )
        )
        assertEquals(listOf("food", "convenience", "pabili", "taxi"), accessFromMap.allowedServices)
        assertEquals(listOf("parcel", "request_rider"), accessFromMap.blockedServices)

        val blockedRider = Rider(
            uid = "rider_blk",
            isOnline = true,
            status = "active",
            cityId = "ppc",
            vehicle = Vehicle(type = "motorcycle"),
            allowedServices = accessFromMap.allowedServices,
            activeServices = OrderStepConstants.ALL_SERVICES, // even with own switch ON!
            blockedServices = accessFromMap.blockedServices
        )

        val dispatch = com.example.data.constants.DispatchSettings()
        val riderLoc = Pair(9.7392, 118.7353)
        val instantOrder = com.example.data.models.Order(
            id = "inst_1",
            orderNumber = "IN101",
            serviceType = "instant",
            status = OrderStepConstants.REQ_SEARCHING,
            cityId = "ppc",
            pickupDistanceKm = 1.5
        )
        val parcelOrder = com.example.data.models.Order(
            id = "prc_1",
            orderNumber = "PR101",
            serviceType = "parcel",
            status = OrderStepConstants.STATUS_PREPARING,
            cityId = "ppc",
            pickupDistanceKm = 1.5
        )

        val instantSkip = com.example.data.constants.InstantDispatchEvaluator.evaluateSkipReason(
            order = instantOrder,
            rider = blockedRider,
            activeOrders = emptyList(),
            riderLoc = riderLoc,
            lastLocationTimeMs = System.currentTimeMillis(),
            nowMs = System.currentTimeMillis(),
            isPlatformServiceEnabled = true,
            isCityServiceEnabled = true,
            dispatch = dispatch
        )
        assertFalse(instantSkip.isEligible)

        val parcelSkip = com.example.data.constants.GeneralDispatchEvaluator.evaluateSkipReason(
            order = parcelOrder,
            rider = blockedRider,
            activeOrders = emptyList(),
            riderLoc = riderLoc,
            isPlatformServiceEnabled = true,
            isCityServiceEnabled = true,
            dispatch = dispatch
        )
        assertFalse(parcelSkip.isEligible)

        // Accept check also rejects blocked service
        val acceptChecks = com.example.data.models.AcceptOrderRules.evaluateAcceptChecks(
            myUid = blockedRider.uid,
            riderStatus = blockedRider.status,
            riderAllowedServices = blockedRider.effectiveAllowedServices,
            riderTopLevelVehicleType = blockedRider.vehicle.type,
            orderServiceType = "instant",
            orderVehicleType = "motorcycle",
            orderCityId = "ppc",
            isCityServiceOn = true,
            excludeRiderIds = emptyList(),
            onHold = false,
            isCashOrder = false,
            userWalletBalance = 100.0,
            orderRiderId = ""
        )
        assertFalse(acceptChecks.first { it.key == "allowed_services" }.passed)

        // Re-allowing Instant in admin restores eligibility without altering activeServices
        val restoredAccess = OrderStepConstants.parseRiderServiceAccess(
            mapOf(
                "allowedServices" to listOf("food", "convenience", "parcel", "pabili", "request_rider", "taxi"),
                "driverToggles" to mapOf("request_rider" to true)
            )
        )
        val restoredRider = blockedRider.copy(
            allowedServices = restoredAccess.allowedServices,
            blockedServices = restoredAccess.blockedServices
        )
        val instantPass = com.example.data.constants.InstantDispatchEvaluator.evaluateSkipReason(
            order = instantOrder,
            rider = restoredRider,
            activeOrders = emptyList(),
            riderLoc = riderLoc,
            lastLocationTimeMs = System.currentTimeMillis(),
            nowMs = System.currentTimeMillis(),
            isPlatformServiceEnabled = true,
            isCityServiceEnabled = true,
            dispatch = dispatch
        )
        assertTrue("Expected re-allowed Instant to be eligible: ${instantPass.skipReason}", instantPass.isEligible)
    }
}
