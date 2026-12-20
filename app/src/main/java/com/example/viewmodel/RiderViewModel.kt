package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.constants.OrderStepConstants
import com.example.data.models.*
import com.example.data.repository.RiderRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.data.service.RiderLocationTracker
import com.example.data.firebase.FirebaseClientProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class RiderViewModel(application: Application) : AndroidViewModel(application) {

    val prefsRepository = UserPreferencesRepository(application.applicationContext)
    val riderRepository = RiderRepository(application.applicationContext)
    private val auth: FirebaseAuth by lazy {
        FirebaseClientProvider.getAuth(application)
    }
    private val db: FirebaseFirestore by lazy {
        FirebaseClientProvider.getFirestore(application)
    }

    // Theme & preferences
    val isDarkMode = prefsRepository.isDarkMode
    val soundEnabled = prefsRepository.soundEnabled
    val vibrationEnabled = prefsRepository.vibrationEnabled
    val currencySymbol = prefsRepository.currencySymbol

    // Admin-posted Session Schedule state
    val isScheduleLoading: StateFlow<Boolean> = riderRepository.isScheduleLoading
    val isScheduleRefreshing: StateFlow<Boolean> = riderRepository.isScheduleRefreshing
    val scheduleLoadError: StateFlow<String?> = riderRepository.scheduleLoadError

    private val _swapSourceSession = MutableStateFlow<ScheduleSession?>(null)
    val swapSourceSession: StateFlow<ScheduleSession?> = _swapSourceSession.asStateFlow()

    private val _isBookingActionInProgress = MutableStateFlow(false)
    val isBookingActionInProgress: StateFlow<Boolean> = _isBookingActionInProgress.asStateFlow()

    private val _scheduleErrorMessage = MutableStateFlow<String?>(null)
    val scheduleErrorMessage: StateFlow<String?> = _scheduleErrorMessage.asStateFlow()

    private val _scheduleTickMillis = MutableStateFlow(System.currentTimeMillis())

    init {
        viewModelScope.launch {
            var tick = 0
            while (true) {
                kotlinx.coroutines.delay(30_000L)
                tick += 1
                _scheduleTickMillis.value = System.currentTimeMillis()
                riderRepository.checkAndCreateSessionClaimsForEndedBookedSessions()
                if (tick % 2 == 0) {
                    riderRepository.processPendingCodLedgerQueue()
                }
            }
        }
    }

    // Demand Heat Map ("Busy areas")
    private val _isBusyAreasOverlayVisible = MutableStateFlow(false)
    val isBusyAreasOverlayVisible: StateFlow<Boolean> = _isBusyAreasOverlayVisible.asStateFlow()

    fun toggleBusyAreasOverlay() {
        _isBusyAreasOverlayVisible.value = !_isBusyAreasOverlayVisible.value
    }

    val busyGridCells: StateFlow<List<BusyGridCell>> = combine(
        riderRepository.candidateOrders,
        riderRepository.activeOrders,
        riderRepository.deliveredOrders
    ) { candidates, active, delivered ->
        val allReadable = (candidates + active + delivered).distinctBy { it.id }
        BusyHeatMapCalculator.computeGridCells(allReadable)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Document-expiry reminders (license, registration, insurance)
    private val _dismissedDocumentAlertTypes = MutableStateFlow<Set<String>>(emptySet())

    val documentExpiryAlerts: StateFlow<List<DocumentExpiryAlert>> = combine(
        riderRepository.rider,
        _dismissedDocumentAlertTypes
    ) { currentRider, dismissed ->
        currentRider?.documentExpiryAlerts?.filter { it.document.type.lowercase().trim() !in dismissed } ?: emptyList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun dismissDocumentAlert(type: String) {
        _dismissedDocumentAlertTypes.value = _dismissedDocumentAlertTypes.value + type.lowercase().trim()
    }

    // Live state from repository
    val rider = riderRepository.rider
    val activeOrders = riderRepository.activeOrders
    val incomingOffer = riderRepository.incomingOffer
    val incomingOfferBundle = riderRepository.incomingOfferBundle
    val deliveredOrders = riderRepository.deliveredOrders
    val cancelledOrders = riderRepository.cancelledOrders
    val merchantCancelledEvent = riderRepository.merchantCancelledEvent
    fun clearMerchantCancelledEvent() = riderRepository.clearMerchantCancelledEvent()
    val sessionClaims = riderRepository.sessionClaims
    val commissionSettings = riderRepository.commissionSettings
    val deliveryRatesV2 = riderRepository.deliveryRatesV2
    val tierConfigs = riderRepository.tierConfigs
    val inboxMessages = riderRepository.inboxMessages
    val supportPhone = riderRepository.supportPhone
    val coins = riderRepository.coins
    val coinHistory = riderRepository.coinHistory
    val newlyReachedTier = riderRepository.newlyReachedTier
    val listenerError = riderRepository.listenerError
    val platformTimezone: StateFlow<String> = riderRepository.platformTimezone
    val isWalletLoading: StateFlow<Boolean> = riderRepository.isWalletLoading
    val isWalletRefreshing: StateFlow<Boolean> = riderRepository.isWalletRefreshing
    val walletLoadError: StateFlow<String?> = riderRepository.walletLoadError
    val isWalletSyncing: StateFlow<Boolean> = combine(
        prefsRepository.pendingCodLedgerEntries,
        riderRepository.isSyncingWallet
    ) { pending, syncing ->
        pending.isNotEmpty() || syncing
    }.stateIn(viewModelScope, SharingStarted.Lazily, false)
    val currentLocation = RiderLocationTracker.currentLocation
    val lastLocationTimeMillis: StateFlow<Long> = combine(
        RiderLocationTracker.lastLocationTimeMillis,
        riderRepository.riderDocLocationUpdatedAtMs
    ) { trackerMs, docMs ->
        maxOf(trackerMs, docMs)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    val heading: StateFlow<Float> = RiderLocationTracker.heading
    val speedKmh: StateFlow<Int> = RiderLocationTracker.speedKmh

    // Dispatch Status Sheet flows
    val onlineSinceMillis: StateFlow<Long> = riderRepository.onlineSinceMillis
    val dispatchListenerStatus: StateFlow<DispatchListenerStatus> = riderRepository.dispatchListenerStatus
    val ordersSeenCount: StateFlow<Int> = riderRepository.ordersSeenCount
    val badDataSkippedCount: StateFlow<Int> = riderRepository.badDataSkippedCount
    val eligibleOrdersCount: StateFlow<Int> = riderRepository.eligibleOrdersCount
    val skippedOrderRecords: StateFlow<List<SkippedOrderRecord>> = riderRepository.skippedOrderRecords
    val lastTaxiDiagnostics: StateFlow<TaxiOrderDiagnostics?> = riderRepository.lastTaxiDiagnostics

    val enabledDispatchServices: StateFlow<List<String>> = combine(
        rider,
        riderRepository.platformServices,
        riderRepository.cityServices
    ) { currentRider, platformSvcs, citySvcs ->
        if (currentRider == null) {
            emptyList()
        } else {
            val riderVeh = OrderStepConstants.normalizeVehicleType(currentRider.vehicle.type)
            val vehicleAllowed = OrderStepConstants.getServicesForVehicle(riderVeh)
                .map { it.lowercase().trim() }
                .toSet()
            OrderStepConstants.SERVICE_DEFINITIONS.mapNotNull { def ->
                val key = OrderStepConstants.normalizeOrderServiceKey(def.key)
                val riderAllowed = currentRider.isServiceAllowedByAdmin(key)
                val riderActive = currentRider.activeServices.any { OrderStepConstants.normalizeOrderServiceKey(it) == key }
                val platformOn = platformSvcs[key] != false
                val cityOn = citySvcs[key] != false
                val vehicleOk = key in vehicleAllowed
                if (riderAllowed && riderActive && platformOn && cityOn && vehicleOk) {
                    def.displayName
                } else null
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Customer Order Chat
    val chatThreads = riderRepository.chatThreads
    val activeChatMessages = riderRepository.activeChatMessages

    private val _activeChatOrder = MutableStateFlow<Order?>(null)
    val activeChatOrder: StateFlow<Order?> = _activeChatOrder.asStateFlow()

    fun openChatForOrder(order: Order) {
        val currentUid = rider.value?.uid ?: auth.currentUser?.uid ?: ""
        val chatId = "${order.id}_rider_${currentUid}"
        riderRepository.openOrderChat(chatId)
        _activeChatOrder.value = order
    }

    fun closeChat() {
        riderRepository.closeOrderChat()
        _activeChatOrder.value = null
    }

    fun hasUnreadChat(orderId: String): Boolean {
        return chatThreads.value[orderId]?.hasUnreadForDriver() == true
    }

    fun cleanupExpiredChats(force: Boolean = false) {
        riderRepository.cleanupExpiredChats(force)
    }

    fun sendChatMessage(
        order: Order,
        text: String,
        imageDataUri: String? = null,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        riderRepository.sendOrderChatMessage(
            order = order,
            text = text,
            imageDataUri = imageDataUri,
            onSuccess = onSuccess,
            onError = { err ->
                showToast(err)
                onError(err)
            }
        )
    }

    fun openTripChat(
        orderId: String,
        orderNumber: String,
        serviceType: String,
        customerName: String,
        customerId: String = "",
        merchantName: String = "",
        branchName: String = "",
        branchCode: String = "",
        closedTimeMillis: Long? = null
    ) {
        val tripOrder = Order(
            id = orderId,
            orderNumber = orderNumber,
            serviceType = serviceType,
            status = "Delivered",
            customerName = customerName,
            customerId = customerId,
            merchantName = merchantName,
            branchName = branchName,
            branchCode = branchCode,
            deliveredAt = closedTimeMillis?.let { com.google.firebase.Timestamp(java.util.Date(it)) }
        )
        openChatForOrder(tripOrder)
    }

    // Order Switcher (index 0 or 1)
    private val _selectedOrderIndex = MutableStateFlow(0)
    val selectedOrderIndex: StateFlow<Int> = _selectedOrderIndex.asStateFlow()

    private var previousStopsCache = listOf<RouteStop>()

    val batchStops: StateFlow<List<RouteStop>> = combine(
        activeOrders,
        currentLocation
    ) { orders, loc ->
        val lat = loc?.first ?: 0.0
        val lng = loc?.second ?: 0.0
        val computed = RouteStopCalculator.computeBatchStops(
            activeOrders = orders,
            driverLat = lat,
            driverLng = lng,
            previousStops = previousStopsCache
        )
        previousStopsCache = computed
        computed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val currentRouteStop: StateFlow<RouteStop?> = batchStops.map { stops ->
        stops.firstOrNull { it.status == StopStatus.CURRENT }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _focusedStopOnMap = MutableStateFlow<RouteStop?>(null)
    val focusedStopOnMap: StateFlow<RouteStop?> = _focusedStopOnMap.asStateFlow()

    fun focusStopOnMap(stop: RouteStop?) {
        _focusedStopOnMap.value = stop
    }

    val currentActiveOrder: StateFlow<Order?> = combine(activeOrders, currentRouteStop, _selectedOrderIndex) { orders, currentStop, idx ->
        if (orders.isEmpty()) null
        else if (currentStop != null) {
            orders.firstOrNull { it.id == currentStop.orderId } ?: orders.getOrNull(idx) ?: orders.firstOrNull()
        } else {
            orders.getOrNull(idx) ?: orders.firstOrNull()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // Auth & Application State
    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    private val _isAuthLoading = MutableStateFlow(false)
    val isAuthLoading: StateFlow<Boolean> = _isAuthLoading.asStateFlow()

    private val _needsRegistration = MutableStateFlow(false)
    val needsRegistration: StateFlow<Boolean> = _needsRegistration.asStateFlow()

    private val _signedInUserEmail = MutableStateFlow(try { auth.currentUser?.email ?: "" } catch (_: Throwable) { "" })
    val signedInUserEmail: StateFlow<String> = _signedInUserEmail.asStateFlow()

    private val _signedInUserName = MutableStateFlow(try { auth.currentUser?.displayName ?: "" } catch (_: Throwable) { "" })
    val signedInUserName: StateFlow<String> = _signedInUserName.asStateFlow()

    private val _applicationState = MutableStateFlow<RiderApplication?>(null)
    val applicationState: StateFlow<RiderApplication?> = _applicationState.asStateFlow()

    private val _isBlocked = MutableStateFlow<String?>(null)
    val isBlocked: StateFlow<String?> = _isBlocked.asStateFlow()

    // Snackbar & Toast error message state
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()
    val toastMessage: StateFlow<String?> = snackbarMessage

    // Accept Order Error Dialog State
    private val _acceptOrderError = MutableStateFlow<AcceptOrderErrorDetails?>(null)
    val acceptOrderError: StateFlow<AcceptOrderErrorDetails?> = _acceptOrderError.asStateFlow()

    fun dismissAcceptOrderError() {
        _acceptOrderError.value = null
    }

    // Auth Session Expiry / Re-Auth Notice
    private val _authSessionNotice = MutableStateFlow<String?>(null)
    val authSessionNotice: StateFlow<String?> = _authSessionNotice.asStateFlow()

    fun clearAuthSessionNotice() {
        _authSessionNotice.value = null
    }

    // Connection Self-Test State (Debug builds)
    private val _connectionTestReport = MutableStateFlow<com.example.data.firebase.ConnectionSelfTestReport?>(null)
    val connectionTestReport: StateFlow<com.example.data.firebase.ConnectionSelfTestReport?> = _connectionTestReport.asStateFlow()

    private val _isConnectionTestRunning = MutableStateFlow(false)
    val isConnectionTestRunning: StateFlow<Boolean> = _isConnectionTestRunning.asStateFlow()

    fun runConnectionSelfTest(manualOrderId: String? = null) {
        if (_isConnectionTestRunning.value) return
        _isConnectionTestRunning.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val report = try {
                riderRepository.runConnectionSelfTest(manualOrderId)
            } catch (t: Throwable) {
                com.example.data.firebase.ConnectionSelfTestReport(
                    authUid = auth.currentUser?.uid,
                    checks = listOf(
                        com.example.data.firebase.ConnectionCheckResult(
                            key = "runner_exception",
                            title = "Self-test execution",
                            status = com.example.data.firebase.ConnectionCheckStatus.FAIL,
                            summary = t.localizedMessage ?: t.javaClass.simpleName
                        )
                    )
                )
            }
            _connectionTestReport.value = report
            _isConnectionTestRunning.value = false
        }
    }

    private val _acceptBisectReport = MutableStateFlow<com.example.data.firebase.AcceptBisectReport?>(null)
    val acceptBisectReport: StateFlow<com.example.data.firebase.AcceptBisectReport?> = _acceptBisectReport.asStateFlow()

    private val _isAcceptBisectRunning = MutableStateFlow(false)
    val isAcceptBisectRunning: StateFlow<Boolean> = _isAcceptBisectRunning.asStateFlow()

    private val _isReleasingTestOrder = MutableStateFlow(false)
    val isReleasingTestOrder: StateFlow<Boolean> = _isReleasingTestOrder.asStateFlow()

    private val _releaseTestOrderMessage = MutableStateFlow<String?>(null)
    val releaseTestOrderMessage: StateFlow<String?> = _releaseTestOrderMessage.asStateFlow()

    fun runAcceptBisect(manualOrderId: String? = null) {
        if (_isAcceptBisectRunning.value || _isReleasingTestOrder.value) return
        _isAcceptBisectRunning.value = true
        _releaseTestOrderMessage.value = null
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val report = try {
                riderRepository.runAcceptBisect(manualOrderId)
            } catch (t: Throwable) {
                val err = t.localizedMessage ?: t.javaClass.simpleName
                val errStep = com.example.data.firebase.BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Bisect execution",
                    pathOrQuery = "bisect/runner",
                    status = com.example.data.firebase.BisectStepStatus.DENIED,
                    errorMessage = err
                )
                com.example.data.firebase.AcceptBisectReport(
                    authUid = auth.currentUser?.uid,
                    orderDiscoveryNote = "Bisect failed: $err",
                    readPaths = listOf(errStep),
                    firstDeniedStep = errStep
                )
            }
            _acceptBisectReport.value = report
            _isAcceptBisectRunning.value = false
        }
    }

    fun releaseTestOrder(manualOrderId: String? = null) {
        if (_isReleasingTestOrder.value || _isAcceptBisectRunning.value) return
        _isReleasingTestOrder.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val res = try {
                riderRepository.releaseTestOrder(manualOrderId)
            } catch (t: Throwable) {
                com.example.data.firebase.TestOrderReleaseResult(
                    success = false,
                    orderId = manualOrderId.orEmpty(),
                    message = "Release failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            }
            _releaseTestOrderMessage.value = res.message
            _isReleasingTestOrder.value = false
        }
    }

    // Notifications & Inbox
    val notifications: StateFlow<List<MessageNotification>> = inboxMessages
    val unreadNotificationCount: StateFlow<Int> = inboxMessages.map { list ->
        list.count { !it.isRead }
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0)

    // Navigation App Preference
    val navigationApp: StateFlow<String> = prefsRepository.navigationApp

    // Monthly Tier Status & Summary
    val tierStatus: StateFlow<RiderTierStatus> = combine(
        deliveredOrders,
        coins,
        coinHistory,
        newlyReachedTier
    ) { delivered, coinCount, history, newlyReached ->
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val firstDayMs = cal.timeInMillis

        val ridesThisMonth = delivered.count { order ->
            val delMs = OrderDocumentParser.parseTolerantTimeMillisOrZero(order.deliveredAt)
            delMs <= 0L || delMs > firstDayMs
        }

        val currentTier = when {
            ridesThisMonth >= TierLevel.PLATINUM.monthlyRidesRequired -> TierLevel.PLATINUM
            ridesThisMonth >= TierLevel.GOLD.monthlyRidesRequired -> TierLevel.GOLD
            ridesThisMonth >= TierLevel.SILVER.monthlyRidesRequired -> TierLevel.SILVER
            ridesThisMonth >= TierLevel.BRONZE.monthlyRidesRequired -> TierLevel.BRONZE
            else -> null
        }

        val nowCal = java.util.Calendar.getInstance()
        val maxDays = nowCal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        val currentDay = nowCal.get(java.util.Calendar.DAY_OF_MONTH)
        val daysRemaining = (maxDays - currentDay).coerceAtLeast(0)

        val claimedRewards = mutableSetOf<String>()
        if (currentTier != null) {
            when (currentTier) {
                TierLevel.PLATINUM -> claimedRewards.addAll(listOf("BRONZE", "SILVER", "GOLD", "PLATINUM"))
                TierLevel.GOLD -> claimedRewards.addAll(listOf("BRONZE", "SILVER", "GOLD"))
                TierLevel.SILVER -> claimedRewards.addAll(listOf("BRONZE", "SILVER"))
                TierLevel.BRONZE -> claimedRewards.add("BRONZE")
            }
        }

        val achievedTierLevel = when (newlyReached?.id?.lowercase()) {
            "platinum" -> TierLevel.PLATINUM
            "gold" -> TierLevel.GOLD
            "silver" -> TierLevel.SILVER
            "bronze" -> TierLevel.BRONZE
            else -> null
        }

        RiderTierStatus(
            currentMonthRides = ridesThisMonth,
            currentTier = currentTier,
            currentCoins = coinCount,
            daysRemainingInMonth = daysRemaining,
            claimedTierRewards = claimedRewards,
            coinHistory = history,
            newlyAchievedTier = achievedTierLevel
        )
    }.stateIn(viewModelScope, SharingStarted.Lazily, RiderTierStatus())

    val earningsSummary: StateFlow<EarningSummary> = combine(
        deliveredOrders,
        riderRepository.questClaims,
        sessionClaims,
        platformTimezone
    ) { orders, qClaims, sClaims, tzId ->
        val tz = WalletLedgerHelper.resolveTimeZone(tzId)
        val nowMs = System.currentTimeMillis()
        val nowCal = java.util.Calendar.getInstance(tz).apply { timeInMillis = nowMs }
        val todayYear = nowCal.get(java.util.Calendar.YEAR)
        val todayDoy = nowCal.get(java.util.Calendar.DAY_OF_YEAR)
        val todayMonth = nowCal.get(java.util.Calendar.MONTH)
        val weekCal = java.util.Calendar.getInstance(tz).apply {
            firstDayOfWeek = java.util.Calendar.MONDAY
            timeInMillis = nowMs
        }
        val currentWeek = weekCal.get(java.util.Calendar.WEEK_OF_YEAR)
        val currentWeekYear = weekCal.get(java.util.Calendar.YEAR)

        fun isSameDay(tsMs: Long): Boolean {
            if (tsMs <= 0L) return false
            val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = tsMs }
            return c.get(java.util.Calendar.YEAR) == todayYear && c.get(java.util.Calendar.DAY_OF_YEAR) == todayDoy
        }

        fun isSameWeek(tsMs: Long): Boolean {
            if (tsMs <= 0L) return false
            val c = java.util.Calendar.getInstance(tz).apply {
                firstDayOfWeek = java.util.Calendar.MONDAY
                timeInMillis = tsMs
            }
            return c.get(java.util.Calendar.YEAR) == currentWeekYear && c.get(java.util.Calendar.WEEK_OF_YEAR) == currentWeek
        }

        fun isSameMonth(tsMs: Long): Boolean {
            if (tsMs <= 0L) return false
            val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = tsMs }
            return c.get(java.util.Calendar.YEAR) == todayYear && c.get(java.util.Calendar.MONTH) == todayMonth
        }

        fun orderTs(order: Order): Long {
            val d = order.deliveredAtMillis
            if (d > 0L) return d
            val c = OrderDocumentParser.parseTolerantTimeMillisOrZero(order.completedAt)
            if (c > 0L) return c
            val u = OrderDocumentParser.parseTolerantTimeMillisOrZero(order.updatedAt)
            if (u > 0L) return u
            return OrderChatConstants.getOrderClosedTimeMillis(order) ?: 0L
        }

        val creditedStatuses = setOf("credited", "approved", "paid")
        val bonusItems: List<Pair<Long, Double>> =
            qClaims.values.filter { it.status.trim().lowercase() in creditedStatuses && it.rewardAmount > 0.0 }
                .map { (it.createdAt?.toDate()?.time ?: 0L) to it.rewardAmount } +
            sClaims.filter { it.status.trim().lowercase() in creditedStatuses && it.rewardAmount > 0.0 }
                .map { it.createdAtMillis to it.rewardAmount }

        val todayOrders = orders.filter { isSameDay(orderTs(it)) }
        val weekOrders = orders.filter { isSameWeek(orderTs(it)) }
        val monthOrders = orders.filter { isSameMonth(orderTs(it)) }

        val todayNet = todayOrders.sumOf { it.estimatedEarnings } + bonusItems.filter { isSameDay(it.first) }.sumOf { it.second }
        val weekNet = weekOrders.sumOf { it.estimatedEarnings } + bonusItems.filter { isSameWeek(it.first) }.sumOf { it.second }
        val monthNet = monthOrders.sumOf { it.estimatedEarnings } + bonusItems.filter { isSameMonth(it.first) }.sumOf { it.second }

        EarningSummary(
            todayNet = todayNet,
            weekNet = weekNet,
            monthNet = monthNet,
            jobsCompletedToday = todayOrders.size,
            onlineHoursToday = 0.0
        )
    }.stateIn(viewModelScope, SharingStarted.Lazily, EarningSummary())

    val isSharedWallet: StateFlow<Boolean> = rider.map { r ->
        !r?.linkedCustomerUid.isNullOrBlank()
    }.stateIn(viewModelScope, SharingStarted.Lazily, false)

    // Wallet balance: live from users/{linkedCustomerUid}.walletBalance if linked, else users/{uid}.walletBalance (or riders/{uid}.walletBalance fallback)
    val walletBalance: StateFlow<Double> = combine(
        rider,
        riderRepository.userWalletBalance,
        riderRepository.sharedCustomerWalletBalance
    ) { r, userBal, sharedBal ->
        when {
            !r?.linkedCustomerUid.isNullOrBlank() && sharedBal != null -> sharedBal
            userBal != null -> userBal
            else -> r?.walletBalance ?: 0.0
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    val isCodPausedByNegativeWallet: StateFlow<Boolean> = walletBalance
        .map { WalletLedgerHelper.isCodBlockedForWallet(it) }
        .stateIn(viewModelScope, SharingStarted.Lazily, false)

    fun refreshWallet() {
        riderRepository.refreshWallet()
    }

    val earningsAvailableToWithdraw: StateFlow<Double> = combine(
        deliveredOrders,
        riderRepository.questClaims,
        sessionClaims
    ) { orders, qClaims, sClaims ->
        val creditedStatuses = setOf("credited", "approved", "paid")
        val questBonuses = qClaims.values
            .filter { it.status.trim().lowercase() in creditedStatuses }
            .sumOf { it.rewardAmount }
        val sessionBonuses = sClaims
            .filter { it.status.trim().lowercase() in creditedStatuses }
            .sumOf { it.rewardAmount }
        orders.sumOf { it.estimatedEarnings } + questBonuses + sessionBonuses
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    // Real COD cash collected and Remittance due
    val totalCodCollected: StateFlow<Double> = deliveredOrders.map { orders ->
        orders.filter { it.isCod }.sumOf { it.codCollected }
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    val cashRemitted: StateFlow<Double> = rider.map { r ->
        r?.cashRemitted ?: 0.0
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    val remittanceDue: StateFlow<Double> = combine(totalCodCollected, cashRemitted) { cod, remitted ->
        (cod - remitted).coerceAtLeast(0.0)
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    val cashOnHand: StateFlow<Double> = combine(deliveredOrders, rider) { orders, r ->
        val totalCod = orders.filter { it.isCod }.sumOf { it.codCollected }
        (totalCod - (r?.cashRemitted ?: 0.0)).coerceAtLeast(0.0)
    }.stateIn(viewModelScope, SharingStarted.Lazily, 0.0)

    // Wallet history live from walletTransactions collection (sorted newest first in code)
    val transactions: StateFlow<List<WalletTransaction>> = riderRepository.walletTransactions
    val walletHistory: StateFlow<List<WalletTransaction>> = transactions

    // Offer Logs and Customer Reviews
    val offerLogs: StateFlow<List<OfferLogEntry>> = riderRepository.offerLogs
    val customerReviews: StateFlow<List<CustomerReview>> = riderRepository.customerReviews

    val averageCustomerRating: StateFlow<Double> = customerReviews.map { revs ->
        if (revs.isEmpty()) 5.0 else revs.map { it.ratingRider }.average()
    }.stateIn(viewModelScope, SharingStarted.Lazily, 5.0)

    val customerReviewCount: StateFlow<Int> = customerReviews.map { it.size }
        .stateIn(viewModelScope, SharingStarted.Lazily, 0)

    val lateTipBanner: StateFlow<LateTipBannerInfo?> = riderRepository.lateTipBanner

    fun dismissLateTipBanner() {
        riderRepository.dismissLateTipBanner()
    }

    // Live Support Tickets
    val supportTickets: StateFlow<List<SupportTicket>> = riderRepository.supportTickets
    val unresolvedTickets: StateFlow<List<SupportTicket>> = riderRepository.unresolvedTickets
    val activeTicket: StateFlow<SupportTicket?> = riderRepository.activeTicket
    val activeTicketMessages: StateFlow<List<SupportTicketMessage>> = riderRepository.activeTicketMessages
    val adminMessageBanner: StateFlow<AdminMessageBannerInfo?> = riderRepository.adminMessageBanner

    val hasUnresolvedTicket: StateFlow<Boolean> = unresolvedTickets.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Lazily, false)

    val hasUnreadAdminMessage: StateFlow<Boolean> = unresolvedTickets.map { tickets ->
        tickets.any { it.unreadByRider }
    }.stateIn(viewModelScope, SharingStarted.Lazily, false)

    // Live Quests & Claims
    val quests: StateFlow<List<Quest>> = riderRepository.quests
    val questClaims: StateFlow<Map<String, QuestClaim>> = riderRepository.questClaims

    val questProgressList: StateFlow<List<QuestProgress>> = combine(
        riderRepository.quests,
        riderRepository.deliveredOrders,
        riderRepository.offerLogs,
        riderRepository.questClaims,
        riderRepository.rider
    ) { questsList, delivered, logs, claims, currentRider ->
        questsList.filter { it.appliesTo(currentRider) }.map { q ->
            riderRepository.computeQuestProgress(q, delivered, logs, claims[q.id])
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun refreshQuests() {
        riderRepository.checkAndCreateClaimsForEndedQuests()
    }

    val scheduleFilterResult: StateFlow<ScheduleFilterResult> = combine(
        riderRepository.scheduleSessions,
        riderRepository.scheduleParseSkippedReasons,
        riderRepository.bookedSessionsById,
        riderRepository.sessionClaims,
        rider,
        _swapSourceSession,
        _scheduleTickMillis
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val sessions = values[0] as List<ScheduleSession>
        @Suppress("UNCHECKED_CAST")
        val skipped = values[1] as List<HiddenSessionDebugEntry>
        @Suppress("UNCHECKED_CAST")
        val booked = values[2] as Map<String, SessionBooking>
        @Suppress("UNCHECKED_CAST")
        val claims = values[3] as List<SessionClaim>
        val currentRider = values[4] as Rider?
        val swapSource = values[5] as ScheduleSession?
        val nowMs = values[6] as Long

        ScheduleRules.evaluateSessions(
            parsedSessions = sessions,
            skippedParseReasons = skipped,
            bookedBySessionId = booked,
            claimsBySessionId = claims.associateBy { it.sessionId },
            riderCityId = currentRider?.cityId ?: "",
            riderVehicleType = currentRider?.vehicle?.type ?: "",
            nowMillis = nowMs,
            swapExcludingSessionId = swapSource?.id
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScheduleFilterResult())

    val activeLiveBookedSession: StateFlow<BookedSessionItem?> = combine(
        scheduleFilterResult,
        _scheduleTickMillis
    ) { result, nowMs ->
        result.bookedDisplayed.firstOrNull { item ->
            item.session.statusAt(nowMs) == BookedSessionStatus.LIVE_NOW
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun loadScheduleSessions(forceRefresh: Boolean = false) {
        _scheduleTickMillis.value = System.currentTimeMillis()
        riderRepository.loadScheduleSessions(forceRefresh = forceRefresh)
    }

    fun bookScheduleSession(session: ScheduleSession, onBooked: () -> Unit = {}) {
        if (_isBookingActionInProgress.value) return
        _isBookingActionInProgress.value = true
        _scheduleErrorMessage.value = null
        riderRepository.bookScheduleSession(
            session = session,
            onSuccess = {
                _isBookingActionInProgress.value = false
                _scheduleTickMillis.value = System.currentTimeMillis()
                showSnackbar("Session booked")
                onBooked()
            },
            onError = { err ->
                _isBookingActionInProgress.value = false
                _scheduleErrorMessage.value = err
            }
        )
    }

    fun startSwapForSession(session: ScheduleSession) {
        _swapSourceSession.value = session
    }

    fun cancelSwapMode() {
        _swapSourceSession.value = null
    }

    fun confirmSwapScheduleSession(newSession: ScheduleSession, onSwapped: () -> Unit = {}) {
        val oldSession = _swapSourceSession.value ?: return
        if (_isBookingActionInProgress.value) return
        _isBookingActionInProgress.value = true
        _scheduleErrorMessage.value = null
        riderRepository.swapScheduleSession(
            oldSession = oldSession,
            newSession = newSession,
            onSuccess = {
                _isBookingActionInProgress.value = false
                _swapSourceSession.value = null
                _scheduleTickMillis.value = System.currentTimeMillis()
                showSnackbar("Session swapped")
                onSwapped()
            },
            onError = { err ->
                _isBookingActionInProgress.value = false
                _scheduleErrorMessage.value = err
            }
        )
    }

    fun dismissScheduleError() {
        _scheduleErrorMessage.value = null
    }

    val hasOrderAtMerchant: StateFlow<Boolean> = activeOrders.map { orders ->
        orders.any { ord ->
            val s = ord.serviceType.lowercase().trim()
            val isFoodOrConv = s in listOf("food", "convenience", "mart", OrderStepConstants.SERVICE_FOOD, OrderStepConstants.SERVICE_MART)
            val step = ord.riderStep.lowercase().trim()
            val atMerchant = step in setOf(
                OrderStepConstants.STEP_AT_MERCHANT,
                OrderStepConstants.STEP_ARRIVED_AT_MERCHANT,
                "at_merchant",
                "arrived_at_merchant"
            )
            isFoodOrConv && atMerchant
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, false)

    fun logOfferDisplayed(bundle: OfferBundle) {
        riderRepository.logOfferDisplayed(bundle)
    }

    fun selectSupportTicket(ticketId: String) {
        riderRepository.selectTicket(ticketId)
    }

    fun dismissAdminMessageBanner() {
        riderRepository.dismissAdminMessageBanner()
    }

    fun createSupportTicket(
        order: Order,
        reasonKey: String,
        reasonLabel: String,
        splitItems: List<String>,
        title: String,
        details: String,
        photosBase64: List<String>,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        riderRepository.createSupportTicket(
            order = order,
            reasonKey = reasonKey,
            reasonLabel = reasonLabel,
            splitItems = splitItems,
            title = title,
            details = details,
            photosBase64 = photosBase64,
            onSuccess = onSuccess,
            onError = onError
        )
    }

    fun sendTicketMessage(
        ticketId: String,
        text: String,
        imageData: String? = null,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        riderRepository.sendTicketMessage(ticketId, text, imageData, onSuccess, onError)
    }

    // Rate the shop dialog state
    private val _rateShopOrder = MutableStateFlow<Order?>(null)
    val rateShopOrder: StateFlow<Order?> = _rateShopOrder.asStateFlow()

    fun promptRateShop(order: Order) {
        _rateShopOrder.value = order
    }

    fun dismissRateShop() {
        _rateShopOrder.value = null
    }

    fun submitShopReview(order: Order, ratingMerchant: Int, comment: String) {
        val oId = order.id
        val mId = order.merchantId.ifBlank { "unknown_merchant" }
        val sType = order.serviceType
        dismissRateShop()
        riderRepository.submitShopReview(
            orderId = oId,
            merchantId = mId,
            serviceType = sType,
            ratingMerchant = ratingMerchant,
            comment = comment,
            onSuccess = {
                showSnackbar("Thank you! Shop rating submitted.")
            },
            onError = { showSnackbar(it) }
        )
    }

    val platformServices = riderRepository.platformServices
    val cityServices = riderRepository.cityServices
    val currentCityName = riderRepository.currentCityName

    fun isServiceOn(serviceType: String): Boolean = riderRepository.isServiceOn(serviceType)
    fun isPlatformServiceOn(serviceType: String): Boolean = riderRepository.isPlatformServiceOn(serviceType)
    fun isCityServiceOn(serviceType: String): Boolean = riderRepository.isCityServiceOn(serviceType)
    fun getCityDisplayName(): String = riderRepository.getCityDisplayName()

    fun getServiceLockReason(serviceType: String): String? {
        val currentRider = rider.value
        val normService = OrderStepConstants.normalizeOrderServiceKey(serviceType)
        val isAllowed = currentRider?.isServiceAllowedByAdmin(normService) ?: true
        val isPlatformOn = isPlatformServiceOn(serviceType)
        val isCityOn = isCityServiceOn(serviceType)
        val vehicleType = currentRider?.vehicle?.type
        val supportedServices = OrderStepConstants.getServicesForVehicle(vehicleType)
        val isVehicleSupported = supportedServices.any { OrderStepConstants.normalizeOrderServiceKey(it) == normService }
        val vehicleName = OrderStepConstants.getVehicleDisplayName(vehicleType)
        return OrderStepConstants.getServiceLockReason(
            isPlatformOn = isPlatformOn,
            isCityOn = isCityOn,
            isAllowed = isAllowed,
            cityName = getCityDisplayName(),
            isVehicleSupported = isVehicleSupported,
            vehicleName = vehicleName
        )
    }

    // Support chat
    private val _supportChatMessages = MutableStateFlow<List<ChatMessage>>(listOf(
        ChatMessage(
            id = "welcome",
            senderName = "Delivio Support",
            message = "Hi! How can we assist you with your deliveries today?",
            timestampText = "Just now",
            isFromMe = false,
            senderType = "support"
        )
    ))
    val supportChatMessages: StateFlow<List<ChatMessage>> = _supportChatMessages.asStateFlow()

    // Success dialog for completed delivery
    private val _completedDeliveryOrder = MutableStateFlow<Order?>(null)
    val completedDeliveryOrder: StateFlow<Order?> = _completedDeliveryOrder.asStateFlow()

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val user = auth.currentUser
                if (user != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        _isAuthLoading.value = true
                    }
                    val tokenCheck = riderRepository.ensureValidAuthToken(forceRefresh = false, signOutOnFailure = false)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        if (tokenCheck.ok && auth.currentUser?.uid == user.uid) {
                            _signedInUserEmail.value = user.email ?: ""
                            _signedInUserName.value = user.displayName ?: ""
                            checkUserRoleAndListen(user.uid)
                        } else {
                            val msg = tokenCheck.errorMessage ?: "Your previous session expired. Please sign in again."
                            logout {
                                _authSessionNotice.value = msg
                                showSnackbar(msg)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    _isAuthLoading.value = false
                    _isLoggedIn.value = false
                }
            }
        }
        viewModelScope.launch {
            try {
                riderRepository.authSessionExpiredEvent.collect { expiredMsg ->
                    expiredMsg?.let { msg ->
                        riderRepository.clearAuthSessionExpiredEvent()
                        logout {
                            _authSessionNotice.value = msg
                            showSnackbar(msg)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        viewModelScope.launch {
            try {
                riderRepository.listenerError.collect { err ->
                    err?.let {
                        showSnackbar(it)
                        riderRepository.clearListenerError()
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    fun selectOrderIndex(index: Int) {
        _selectedOrderIndex.value = index
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun clearToast() = clearSnackbar()

    fun showSnackbar(msg: String) {
        _snackbarMessage.value = msg
    }

    fun showToast(msg: String) = showSnackbar(msg)

    fun toggleTheme(isDark: Boolean) {
        prefsRepository.setDarkMode(isDark)
    }

    fun setNavigationApp(app: String) {
        prefsRepository.setNavigationApp(app)
    }

    fun dismissDeliverySuccess() {
        _completedDeliveryOrder.value = null
    }

    fun dismissCelebration() {
        riderRepository.dismissNewlyReachedTier()
    }

    fun dismissTierCelebration() {
        riderRepository.dismissNewlyReachedTier()
    }

    fun markNotificationRead(id: String) {
        riderRepository.markInboxMessageRead(id)
    }

    fun markAllNotificationsRead() {
        riderRepository.markAllInboxRead()
    }

    fun openDialer(phone: String, @Suppress("UNUSED_PARAMETER") label: String = "") {
        launchExternalDialer(phone)
    }

    fun launchExternalDialer(phoneNumber: String) {
        val cleaned = com.example.util.PhoneUtils.cleanPhoneNumber(phoneNumber)
        if (cleaned.isEmpty()) {
            showSnackbar("No phone number")
            return
        }
        val started = com.example.util.PhoneUtils.openSystemDialer(getApplication<Application>(), cleaned)
        if (!started) {
            showSnackbar("Cannot open dialer for $cleaned")
        }
    }

    fun setSoundEnabled(enabled: Boolean) {
        prefsRepository.setSoundEnabled(enabled)
    }

    fun setVibrationEnabled(enabled: Boolean) {
        prefsRepository.setVibrationEnabled(enabled)
    }

    fun performLogout(onComplete: () -> Unit) {
        auth.signOut()
        _isLoggedIn.value = false
        _isAuthLoading.value = false
        _needsRegistration.value = false
        _applicationState.value = null
        _isBlocked.value = null
        _signedInUserEmail.value = ""
        _signedInUserName.value = ""
        riderRepository.stopListening()
        onComplete()
    }

    fun cashOut(amount: Double = 0.0, method: String = ""): Boolean {
        showSnackbar("Coming soon")
        return true
    }

    fun sendSupportMessage(text: String) {
        val userMsg = ChatMessage(
            id = System.currentTimeMillis().toString(),
            senderName = rider.value?.name ?: "Rider",
            message = text,
            timestampText = "Now",
            isFromMe = true,
            senderType = "rider"
        )
        _supportChatMessages.value = _supportChatMessages.value + userMsg
    }

    fun setAuthLoading(loading: Boolean) {
        _isAuthLoading.value = loading
    }

    // CHECK USER ROLE & STATUS
    fun checkUserRoleAndListen(uid: String) {
        val currentUser = auth.currentUser
        if (currentUser == null || currentUser.uid != uid || uid.isBlank()) {
            _isAuthLoading.value = false
            _isLoggedIn.value = false
            _isBlocked.value = "Authentication required. Please sign in again."
            riderRepository.stopListening()
            return
        }
        _isAuthLoading.value = true
        db.collection("users").document(uid).get(com.google.firebase.firestore.Source.SERVER)
            .addOnSuccessListener { userDoc ->
                val role = userDoc.getString("role")?.trim()?.lowercase(java.util.Locale.US)
                if (role == "rider") {
                    // Check riders/{uid} exists & status == active (matches Firestore rules isActiveRider())
                    db.collection("riders").document(uid).get(com.google.firebase.firestore.Source.SERVER)
                        .addOnSuccessListener { riderDoc ->
                            _isAuthLoading.value = false
                            if (!riderDoc.exists()) {
                                _isBlocked.value = "Rider profile riders/$uid does not exist. Please contact support."
                                _applicationState.value = null
                                _needsRegistration.value = false
                                _isLoggedIn.value = false
                                return@addOnSuccessListener
                            }
                            val status = (riderDoc.getString("status") ?: "active").trim()
                            if (!status.equals("active", ignoreCase = true)) {
                                _isBlocked.value = "Your rider account is currently $status. Please contact support."
                                _applicationState.value = null
                                _needsRegistration.value = false
                                _isLoggedIn.value = false
                            } else {
                                _isBlocked.value = null
                                _applicationState.value = null
                                _needsRegistration.value = false
                                _isLoggedIn.value = true
                                riderRepository.startListeningForRider(uid, prefsRepository)
                            }
                        }
                        .addOnFailureListener {
                            _isAuthLoading.value = false
                            _isBlocked.value = "Failed to load rider status: ${it.localizedMessage}"
                            _needsRegistration.value = false
                            _isLoggedIn.value = false
                        }
                } else {
                    // Check riderApplications/{uid}
                    db.collection("riderApplications").document(uid).get()
                        .addOnSuccessListener { appDoc ->
                            _isAuthLoading.value = false
                            if (appDoc.exists()) {
                                val emergencyMap = appDoc.get("emergencyContact") as? Map<*, *>
                                val docsMap = appDoc.get("documents") as? Map<*, *>
                                val app = RiderApplication(
                                    ownerUid = appDoc.getString("ownerUid") ?: uid,
                                    name = appDoc.getString("name") ?: "",
                                    phone = appDoc.getString("phone") ?: "",
                                    email = appDoc.getString("email") ?: "",
                                    cityId = appDoc.getString("cityId") ?: "",
                                    vehicleType = appDoc.getString("vehicleType") ?: "motorcycle",
                                    plate = appDoc.getString("plate") ?: "",
                                    vehicleModel = appDoc.getString("vehicleModel") ?: "",
                                    vehicleColor = appDoc.getString("vehicleColor") ?: "",
                                    seats = appDoc.getLong("seats")?.toInt() ?: 1,
                                    emergencyContact = emergencyMap?.entries?.associate { it.key.toString() to (it.value?.toString() ?: "") } ?: emptyMap(),
                                    documents = docsMap?.entries?.associate { it.key.toString() to (it.value?.toString() ?: "") } ?: emptyMap(),
                                    status = appDoc.getString("status") ?: "Pending",
                                    rejectionReason = appDoc.getString("rejectionReason") ?: "",
                                    needsInfoReason = appDoc.getString("needsInfoReason") ?: ""
                                )
                                _applicationState.value = app
                                _needsRegistration.value = false
                                _isBlocked.value = null
                                _isLoggedIn.value = false
                            } else {
                                _applicationState.value = null
                                _needsRegistration.value = false
                                _isBlocked.value = "No driver account found for this user. Please register as a driver."
                                _isLoggedIn.value = false
                            }
                        }
                        .addOnFailureListener {
                            _isAuthLoading.value = false
                            _isBlocked.value = "Failed to check application: ${it.localizedMessage}"
                            _needsRegistration.value = false
                            _isLoggedIn.value = false
                        }
                }
            }
            .addOnFailureListener {
                _isAuthLoading.value = false
                _isBlocked.value = "Login verification failed: ${it.localizedMessage}"
                _needsRegistration.value = false
                _isLoggedIn.value = false
            }
    }

    private fun ensureFirebaseConfigured(): Boolean {
        val ctx = getApplication<Application>().applicationContext
        com.example.DelivioApplication.ensureFirebase(ctx)
        if (com.google.firebase.FirebaseApp.getApps(ctx).isEmpty()) {
            _isAuthLoading.value = false
            showSnackbar("Firebase is not configured. Please add app/google-services.json.")
            return false
        }
        return true
    }

    // LOGIN (Email/Password Auth)
    fun login(email: String, pass: String, onSuccess: () -> Unit) {
        if (email.isBlank() || pass.isBlank()) {
            showSnackbar("Please enter your email and password")
            return
        }
        if (!ensureFirebaseConfigured()) return

        _isAuthLoading.value = true
        _authSessionNotice.value = null
        auth.signInWithEmailAndPassword(email.trim(), pass.trim())
            .addOnSuccessListener { authResult ->
                val user = auth.currentUser ?: authResult.user
                val uid = user?.uid
                if (user == null || uid.isNullOrBlank()) {
                    _isAuthLoading.value = false
                    showSnackbar("Login failed: missing user session")
                    return@addOnSuccessListener
                }
                user.getIdToken(true)
                    .addOnSuccessListener { tokenResult ->
                        if (tokenResult?.token.isNullOrBlank()) {
                            auth.signOut()
                            _isAuthLoading.value = false
                            val msg = "Sign-in finished without an ID token. Please try signing in again."
                            _authSessionNotice.value = msg
                            showSnackbar(msg)
                            return@addOnSuccessListener
                        }
                        _signedInUserEmail.value = user.email ?: ""
                        _signedInUserName.value = user.displayName ?: ""
                        checkUserRoleAndListen(uid)
                        onSuccess()
                    }
                    .addOnFailureListener { tokenErr ->
                        auth.signOut()
                        _isAuthLoading.value = false
                        val msg = "Failed to verify auth token (${tokenErr.localizedMessage ?: "unknown error"}). Please sign in again."
                        _authSessionNotice.value = msg
                        showSnackbar(msg)
                    }
            }
            .addOnFailureListener {
                _isAuthLoading.value = false
                showSnackbar(it.localizedMessage ?: "Login failed")
            }
    }

    // FORGOT PASSWORD
    fun forgotPassword(email: String, onSuccess: () -> Unit) {
        if (email.isBlank()) {
            showSnackbar("Please enter your email to reset password")
            return
        }
        if (!ensureFirebaseConfigured()) return
        auth.sendPasswordResetEmail(email.trim())
            .addOnSuccessListener {
                showSnackbar("Password reset email sent to $email")
                onSuccess()
            }
            .addOnFailureListener {
                showSnackbar(it.localizedMessage ?: "Failed to send reset email")
            }
    }

    // REGISTER AS A DRIVER
    fun registerAsDriver(
        name: String,
        phone: String,
        email: String,
        pass: String,
        cityId: String,
        vehicleType: String,
        plate: String,
        vehicleModel: String,
        vehicleColor: String,
        seats: Int,
        vehiclePhotoUrl: String,
        franchiseUrl: String? = null,
        emergencyName: String,
        emergencyPhone: String,
        licenseUrl: String,
        orcrUrl: String,
        nbiUrl: String,
        validIdUrl: String,
        selfieUrl: String,
        onSuccess: () -> Unit
    ) {
        if (!ensureFirebaseConfigured()) return
        _isAuthLoading.value = true
        auth.createUserWithEmailAndPassword(email.trim(), pass.trim())
            .addOnSuccessListener { authResult ->
                val user = auth.currentUser ?: authResult.user
                val uid = user?.uid
                if (user == null || uid.isNullOrBlank()) {
                    _isAuthLoading.value = false
                    showSnackbar("Registration failed: missing user ID")
                    return@addOnSuccessListener
                }
                val docsMap = mutableMapOf(
                    "licenseUrl" to licenseUrl.trim(),
                    "orcrUrl" to orcrUrl.trim(),
                    "nbiUrl" to nbiUrl.trim(),
                    "validIdUrl" to validIdUrl.trim(),
                    "selfieUrl" to selfieUrl.trim(),
                    "vehiclePhotoUrl" to vehiclePhotoUrl.trim()
                )
                if (!franchiseUrl.isNullOrBlank()) {
                    docsMap["franchiseUrl"] = franchiseUrl.trim()
                }

                val applicationData = mapOf(
                    "ownerUid" to uid,
                    "name" to name.trim(),
                    "phone" to phone.trim(),
                    "email" to email.trim(),
                    "cityId" to cityId.trim(),
                    "vehicleType" to vehicleType,
                    "plate" to plate.trim().uppercase(),
                    "vehicleModel" to vehicleModel.trim(),
                    "vehicleColor" to vehicleColor.trim(),
                    "seats" to seats,
                    "emergencyContact" to mapOf("name" to emergencyName.trim(), "phone" to emergencyPhone.trim()),
                    "documents" to docsMap,
                    "status" to "Pending",
                    "submittedAt" to FieldValue.serverTimestamp()
                )

                user.getIdToken(true)
                    .addOnSuccessListener {
                        db.collection("riderApplications").document(uid).set(applicationData)
                            .addOnSuccessListener {
                                _isAuthLoading.value = false
                                showSnackbar("Application submitted. Wait for admin approval.")
                                checkUserRoleAndListen(uid)
                                onSuccess()
                            }
                            .addOnFailureListener {
                                _isAuthLoading.value = false
                                showSnackbar("Application saved with error: ${it.localizedMessage}")
                            }
                    }
                    .addOnFailureListener { tokenErr ->
                        _isAuthLoading.value = false
                        showSnackbar("Auth token error before saving application: ${tokenErr.localizedMessage}")
                    }
            }
            .addOnFailureListener {
                _isAuthLoading.value = false
                showSnackbar(it.localizedMessage ?: "Registration failed")
            }
    }

    // Legacy alias
    fun registerAsRider(
        name: String,
        phone: String,
        email: String,
        pass: String,
        cityId: String,
        vehicleType: String,
        plate: String,
        vehicleModel: String,
        emergencyName: String,
        emergencyPhone: String,
        licenseUrl: String,
        orcrUrl: String,
        nbiUrl: String,
        validIdUrl: String,
        selfieUrl: String,
        onSuccess: () -> Unit
    ) {
        registerAsDriver(
            name = name,
            phone = phone,
            email = email,
            pass = pass,
            cityId = cityId,
            vehicleType = vehicleType,
            plate = plate,
            vehicleModel = vehicleModel,
            vehicleColor = "",
            seats = if (vehicleType == OrderStepConstants.VEHICLE_CAR8) 8 else 4,
            vehiclePhotoUrl = "",
            franchiseUrl = null,
            emergencyName = emergencyName,
            emergencyPhone = emergencyPhone,
            licenseUrl = licenseUrl,
            orcrUrl = orcrUrl,
            nbiUrl = nbiUrl,
            validIdUrl = validIdUrl,
            selfieUrl = selfieUrl,
            onSuccess = onSuccess
        )
    }

    // RESUBMIT APPLICATION (when status is Needs Info)
    fun resubmitApplication(
        phone: String,
        vehicleModel: String,
        plate: String,
        licenseUrl: String,
        orcrUrl: String,
        nbiUrl: String,
        validIdUrl: String,
        selfieUrl: String,
        onSuccess: () -> Unit
    ) {
        val uid = auth.currentUser?.uid ?: return
        val updates = mutableMapOf<String, Any>(
            "phone" to phone.trim(),
            "vehicleModel" to vehicleModel.trim(),
            "plate" to plate.trim().uppercase(),
            "documents" to mapOf(
                "licenseUrl" to licenseUrl.trim(),
                "orcrUrl" to orcrUrl.trim(),
                "nbiUrl" to nbiUrl.trim(),
                "validIdUrl" to validIdUrl.trim(),
                "selfieUrl" to selfieUrl.trim()
            ),
            "status" to "Pending",
            "submittedAt" to FieldValue.serverTimestamp()
        )

        db.collection("riderApplications").document(uid).update(updates)
            .addOnSuccessListener {
                showSnackbar("Application updated and submitted for review.")
                checkUserRoleAndListen(uid)
                onSuccess()
            }
            .addOnFailureListener {
                showSnackbar(it.localizedMessage ?: "Failed to resubmit application")
            }
    }

    fun logout(onSuccess: () -> Unit) {
        riderRepository.stopListening()
        auth.signOut()
        _isLoggedIn.value = false
        _isAuthLoading.value = false
        _needsRegistration.value = false
        _applicationState.value = null
        _isBlocked.value = null
        _signedInUserEmail.value = ""
        _signedInUserName.value = ""
        onSuccess()
    }

    // PROFILE UPDATE (phone only editable)
    fun updatePhone(newPhone: String) {
        riderRepository.updatePhone(newPhone,
            onSuccess = { showSnackbar("Phone number updated successfully") },
            onError = { showSnackbar(it) }
        )
    }

    // SERVICE TOGGLE
    fun toggleService(serviceKey: String, enabled: Boolean) {
        riderRepository.toggleServiceType(serviceKey, enabled,
            onSuccess = { showSnackbar("Service settings updated") },
            onError = { showSnackbar(it) }
        )
    }

    // ONLINE / OFFLINE TOGGLE
    fun toggleOnline(context: Context) {
        val currentOnline = rider.value?.isOnline ?: false
        val newOnline = !currentOnline
        riderRepository.setOnline(newOnline, context,
            onSuccess = {
                showSnackbar(if (newOnline) "You are now Online and receiving dispatches" else "You went Offline")
            },
            onError = { showSnackbar(it) }
        )
    }

    // ACCEPT OFFER BUNDLE
    fun acceptIncomingOfferBundle(bundle: OfferBundle) {
        triggerVibration()
        riderRepository.acceptOfferBundle(bundle,
            onSuccess = {
                val msg = when (bundle.type) {
                    OfferType.DOUBLE_BOOKING -> "Double booking accepted! Heading to pickup."
                    OfferType.ADD_TO_BOOKING -> "Order added to your booking! Heading to pickup."
                    else -> "Order accepted! Heading to pickup."
                }
                showSnackbar(msg)
            },
            onError = { errorDetails ->
                _acceptOrderError.value = errorDetails
            }
        )
    }

    // DECLINE OFFER BUNDLE
    fun declineIncomingOfferBundle(bundle: OfferBundle) {
        riderRepository.declineOfferBundle(bundle, prefsRepository)
    }

    // MISS OFFER BUNDLE
    fun missIncomingOfferBundle(bundle: OfferBundle) {
        riderRepository.missOfferBundle(bundle, prefsRepository)
    }

    // ACCEPT OFFER (Single or fallback)
    fun acceptIncomingOffer(orderId: String) {
        val bundle = incomingOfferBundle.value
        if (bundle != null && bundle.orders.any { it.id == orderId }) {
            acceptIncomingOfferBundle(bundle)
            return
        }
        triggerVibration()
        riderRepository.acceptOrder(orderId,
            onSuccess = {
                showSnackbar("Order accepted! Heading to pickup.")
            },
            onError = { errorDetails ->
                _acceptOrderError.value = errorDetails
            }
        )
    }

    // DECLINE OFFER
    fun declineIncomingOffer(orderId: String, serviceType: String = "") {
        val bundle = incomingOfferBundle.value
        if (bundle != null && bundle.orders.any { it.id == orderId }) {
            declineIncomingOfferBundle(bundle)
            return
        }
        val sType = serviceType.ifEmpty { incomingOffer.value?.serviceType ?: OrderStepConstants.SERVICE_FOOD }
        riderRepository.declineOffer(orderId, sType, prefsRepository)
    }

    // MISS OFFER (30s timer expired)
    fun missIncomingOffer(orderId: String, serviceType: String = "") {
        val bundle = incomingOfferBundle.value
        if (bundle != null && bundle.orders.any { it.id == orderId }) {
            missIncomingOfferBundle(bundle)
            return
        }
        val sType = serviceType.ifEmpty { incomingOffer.value?.serviceType ?: OrderStepConstants.SERVICE_FOOD }
        riderRepository.missOffer(orderId, sType, prefsRepository)
    }

    // ADVANCE STEP
    fun advanceCurrentOrderStep(
        finalReceiptTotal: Double? = null,
        targetOrderId: String? = null,
        overBudgetApproved: Boolean = false
    ) {
        val targetId = targetOrderId ?: currentRouteStop.value?.orderId ?: currentActiveOrder.value?.id ?: return
        val order = activeOrders.value.firstOrNull { it.id == targetId } ?: currentActiveOrder.value ?: return
        triggerVibration()
        val isFinal = when (order.serviceType.lowercase()) {
            OrderStepConstants.SERVICE_PARCEL -> order.parcelStepStage == com.example.data.models.ParcelStepStage.AT_RECIPIENT
            OrderStepConstants.SERVICE_PABILI -> order.pabiliStepStage == com.example.data.models.PabiliStepStage.AT_RECIPIENT
            OrderStepConstants.SERVICE_TAXI -> order.taxiStepStage == com.example.data.models.TaxiStepStage.AT_DROPOFF
            else -> order.foodStepStage == com.example.data.models.FoodStepStage.AT_CUSTOMER
        }
        riderRepository.advanceOrderStep(
            order = order,
            finalReceiptTotal = finalReceiptTotal,
            overBudgetApproved = overBudgetApproved,
            onSuccess = {
                if (isFinal) {
                    // Show celebration delivery success dialog with accurate codCollected
                    val codAmountFinal = if (order.isCod) order.cashAmountToCollect else 0.0
                    val finalStatus = if (order.isTaxi) OrderStepConstants.STATUS_COMPLETED else OrderStepConstants.STATUS_DELIVERED
                    val collectedStageFinal = when {
                        order.isParcel && order.parcelCollectsAtDropoff -> "dropoff"
                        order.isParcel && order.parcelCollectsAtPickup -> "pickup"
                        else -> order.cashCollectedStage
                    }
                    val finalQuote = order.riderQuote ?: run {
                        val rates = deliveryRatesV2.value
                        if (rates?.isSchema2 == true || order.pricing?.schema == 2) {
                            PricingEngine.computeRiderQuote(
                                order = order,
                                pickupKm = order.pickupDistanceKm,
                                batchIndex = order.batchIndex.coerceAtLeast(1),
                                rates = rates,
                                commission = commissionSettings.value,
                                legacyPaySettings = riderRepository.riderPaySettings.value,
                                legacySpecialRadiusExtra = riderRepository.dispatchSettings.value.specialRadiusRiderExtra
                            )
                        } else null
                    }
                    _completedDeliveryOrder.value = order.copy(
                        status = finalStatus,
                        riderStep = OrderStepConstants.STEP_COMPLETED,
                        codCollected = codAmountFinal,
                        cashCollected = if (order.isParcel) codAmountFinal else order.cashCollected,
                        cashCollectedStage = collectedStageFinal,
                        riderQuote = finalQuote
                    )
                } else {
                    showSnackbar("Stage updated successfully")
                }
            },
            onError = { showSnackbar(it) }
        )
    }

    // RELEASE ORDER
    fun releaseOrder(
        reason: String,
        reportType: String = com.example.data.models.OrderReleaseRules.REPORT_TYPE_CR_CANCELLATION,
        orderId: String? = null
    ) {
        val order = if (!orderId.isNullOrBlank()) {
            activeOrders.value.firstOrNull { it.id == orderId } ?: currentActiveOrder.value
        } else {
            currentActiveOrder.value
        } ?: return
        riderRepository.releaseOrder(
            order = order,
            reason = reason,
            reportType = reportType,
            userPrefs = prefsRepository,
            onSuccess = {
                val message = if (reportType == com.example.data.models.OrderReleaseRules.REPORT_TYPE_CLOSE_RESTAURANT) {
                    "Store closed reported; order placed on hold for review"
                } else {
                    "Order released back to dispatch"
                }
                showSnackbar(message)
            },
            onError = { showSnackbar(it) }
        )
    }

    // ACCEPTANCE & CANCELLATION RATE STATS
    fun getFilteredOfferLogs(period: String): List<OfferLogEntry> {
        val allLogs = offerLogs.value
        val now = System.currentTimeMillis()
        val cutoff = when (period) {
            "7 days" -> now - (7L * 24 * 60 * 60 * 1000L)
            "30 days" -> now - (30L * 24 * 60 * 60 * 1000L)
            else -> 0L
        }
        return allLogs.filter { log ->
            if (cutoff <= 0L) true
            else {
                val millis = log.at?.toDate()?.time ?: log.atMillis
                millis >= cutoff
            }
        }.sortedByDescending { it.at?.toDate()?.time ?: it.atMillis }
    }

    fun calculateAcceptanceRate(logs: List<OfferLogEntry>): Double? {
        val accepted = logs.count { it.outcome == "accepted" }
        val declined = logs.count { it.outcome == "declined" }
        val missed = logs.count { it.outcome == "missed" }
        val total = accepted + declined + missed
        if (total == 0) return null
        return (accepted.toDouble() / total) * 100.0
    }

    fun calculateCancellationRate(logs: List<OfferLogEntry>): Double? {
        val accepted = logs.count { it.outcome == "accepted" }
        if (accepted == 0) return null
        val released = logs.count { it.finalOutcome == "released" }
        return (released.toDouble() / accepted) * 100.0
    }

    fun getServiceAcceptanceBreakdown(period: String): List<ServiceRateItem> {
        val logs = getFilteredOfferLogs(period)
        val services = OrderStepConstants.SERVICE_DEFINITIONS.map {
            it.key to it.displayName
        }
        return services.map { (key, displayName) ->
            val normKey = OrderStepConstants.normalizeOrderServiceKey(key)
            val svcLogs = logs.filter {
                OrderStepConstants.normalizeOrderServiceKey(it.serviceType) == normKey
            }
            val accepted = svcLogs.count { it.outcome == "accepted" }
            val declined = svcLogs.count { it.outcome == "declined" }
            val missed = svcLogs.count { it.outcome == "missed" }
            val total = accepted + declined + missed
            if (total == 0) {
                ServiceRateItem(
                    serviceType = key,
                    displayName = displayName,
                    ratePercentage = null,
                    numerator = 0,
                    denominator = 0,
                    countLabel = "No data yet"
                )
            } else {
                val rate = (accepted.toDouble() / total) * 100.0
                ServiceRateItem(
                    serviceType = key,
                    displayName = displayName,
                    ratePercentage = rate,
                    numerator = accepted,
                    denominator = total,
                    countLabel = "$accepted of $total offers"
                )
            }
        }
    }

    fun getServiceCancellationBreakdown(period: String): List<ServiceRateItem> {
        val logs = getFilteredOfferLogs(period)
        val services = OrderStepConstants.SERVICE_DEFINITIONS.map {
            it.key to it.displayName
        }
        return services.map { (key, displayName) ->
            val normKey = OrderStepConstants.normalizeOrderServiceKey(key)
            val svcLogs = logs.filter {
                OrderStepConstants.normalizeOrderServiceKey(it.serviceType) == normKey
            }
            val accepted = svcLogs.count { it.outcome == "accepted" }
            val released = svcLogs.count { it.finalOutcome == "released" }
            if (accepted == 0) {
                ServiceRateItem(
                    serviceType = key,
                    displayName = displayName,
                    ratePercentage = null,
                    numerator = 0,
                    denominator = 0,
                    countLabel = "No data yet"
                )
            } else {
                val rate = (released.toDouble() / accepted) * 100.0
                ServiceRateItem(
                    serviceType = key,
                    displayName = displayName,
                    ratePercentage = rate,
                    numerator = released,
                    denominator = accepted,
                    countLabel = "$released of $accepted accepted"
                )
            }
        }
    }

    // REPORT INCIDENT
    fun reportProblem(orderId: String, reason: String) {
        riderRepository.reportIncident(orderId, reason,
            onSuccess = { showSnackbar("Report submitted to dispatch") },
            onError = { showSnackbar(it) }
        )
    }

    fun contactSupport(context: Context) {
        val cleaned = com.example.util.PhoneUtils.cleanPhoneNumber(supportPhone.value)
        if (cleaned.isNotEmpty()) {
            val started = com.example.util.PhoneUtils.openSystemDialer(context, cleaned)
            if (!started) {
                showSnackbar("Unable to open dialer for support: $cleaned")
            }
        } else {
            showSnackbar("No phone number")
        }
    }

    // INBOX ACTIONS
    fun markInboxRead(msgId: String) {
        riderRepository.markInboxMessageRead(msgId)
    }

    fun markAllInboxRead() {
        riderRepository.markAllInboxRead()
    }

    private fun triggerVibration() {
        if (!prefsRepository.vibrationEnabled.value) return
        try {
            val ctx = getApplication<Application>().applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(150, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(150)
            }
        } catch (_: Exception) {}
    }

    override fun onCleared() {
        riderRepository.stopListening()
        super.onCleared()
    }
}
