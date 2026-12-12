package com.example.data.firebase

import android.content.Context
import com.example.data.constants.OrderStepConstants
import com.example.data.models.AcceptOrderRules
import com.example.data.models.Order
import com.example.data.models.Rider
import com.example.data.models.StatusHistoryHelper
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionCheckStatus {
    PASS,
    FAIL,
    INFO
}

data class ConnectionCheckResult(
    val key: String,
    val title: String,
    val status: ConnectionCheckStatus,
    val summary: String,
    val details: List<String> = emptyList()
)

data class ConnectionSelfTestReport(
    val ranAtMillis: Long = System.currentTimeMillis(),
    val projectId: String = "",
    val applicationId: String = "",
    val appName: String = "",
    val databaseId: String = "",
    val authAppName: String = "",
    val authProjectId: String = "",
    val authApplicationId: String = "",
    val sameFirebaseApp: Boolean = true,
    val authUid: String? = null,
    val tokenObtained: Boolean = false,
    val tokenStatusText: String = "",
    val appCheckTokenObtained: Boolean? = null,
    val appCheckStatusText: String = "",
    val testedOrderId: String? = null,
    val orderReadResultText: String = "",
    val riderWriteResultText: String = "",
    val secondFirebaseAppSummary: String = "NO",
    val secondFirestoreSummary: String = "NO",
    val customFirebaseOptionsSummary: String = "NO",
    val checks: List<ConnectionCheckResult> = emptyList(),
    val exactUpdatedFields: List<Pair<String, String>> = emptyList()
) {
    val allRequiredPassed: Boolean
        get() = checks.isNotEmpty() && checks.none { it.status == ConnectionCheckStatus.FAIL }

    fun toConnectionFactsLines(): List<String> {
        val uidDisplay = authUid?.takeIf { it.isNotBlank() } ?: "NULL"
        val tokenDisplay = tokenStatusText.ifBlank { if (tokenObtained) "YES" else "NO" }
        val orderPath = testedOrderId?.takeIf { it.isNotBlank() }?.let { "orders/$it" } ?: "orders/(none)"
        val riderPath = authUid?.takeIf { it.isNotBlank() }?.let { "riders/$it.lastSeenAt" } ?: "riders/(null).lastSeenAt"
        val appCheckDisplay = appCheckStatusText.ifBlank {
            when (appCheckTokenObtained) {
                true -> "YES (token obtained)"
                false -> "NO (failed or no AppCheckProvider)"
                null -> "not tested"
            }
        }
        return listOf(
            "FirebaseAuth.currentUser uid: $uidDisplay | getIdToken(true): $tokenDisplay",
            "Firestore FirebaseApp: name=${appName.ifBlank { "(unknown)" }}, projectId=${projectId.ifBlank { "(unknown)" }}, applicationId=${applicationId.ifBlank { "(unknown)" }}, databaseId=${databaseId.ifBlank { "(unknown)" }}",
            "Auth FirebaseApp: name=${authAppName.ifBlank { appName.ifBlank { "(unknown)" } }}, projectId=${authProjectId.ifBlank { projectId.ifBlank { "(unknown)" } }}, applicationId=${authApplicationId.ifBlank { applicationId.ifBlank { "(unknown)" } }}, sameApp=$sameFirebaseApp",
            "App Check token: $appCheckDisplay",
            "Read $orderPath: ${orderReadResultText.ifBlank { "(not run)" }}",
            "Write $riderPath = serverTimestamp(): ${riderWriteResultText.ifBlank { "(not run)" }}",
            "Extra instances/options: secondFirebaseApp=$secondFirebaseAppSummary | secondFirestore=$secondFirestoreSummary | customFirebaseOptions=$customFirebaseOptionsSummary"
        )
    }

    fun toShareableText(): String = buildString {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        appendLine("=== DELIVIO DRIVER CONNECTION TEST ===")
        appendLine("Time: ${fmt.format(Date(ranAtMillis))}")
        appendLine("Overall Result: ${if (allRequiredPassed) "PASS" else "FAIL"}")
        appendLine()
        appendLine("Connection Facts:")
        toConnectionFactsLines().forEach { line ->
            appendLine("  • $line")
        }
        appendLine()
        appendLine("App Check Token Obtained: ${appCheckTokenObtained?.toString() ?: "not configured"}")
        appendLine()
        appendLine("Checks:")
        checks.forEach { item ->
            appendLine("  [${item.status.name}] ${item.title}: ${item.summary}")
            item.details.forEach { d ->
                appendLine("      • $d")
            }
        }
        appendLine()
        appendLine("Exact Order Claim Updated-Fields List (Dry-Run NOT Executed):")
        if (exactUpdatedFields.isEmpty()) {
            appendLine("  (none)")
        } else {
            exactUpdatedFields.forEach { (k, v) ->
                appendLine("  • $k: $v")
            }
        }
    }
}

object ConnectionSelfTestRunner {

    data class FirebaseInstanceSnapshot(
        val appName: String,
        val projectId: String,
        val applicationId: String,
        val databaseId: String,
        val registeredApps: List<String>,
        val authAppName: String,
        val firestoreAppName: String,
        val sameFirebaseAppInstance: Boolean,
        val extraFirebaseApps: List<String>,
        val hasSecondaryFirestoreInstance: Boolean,
        val secondaryFirestoreDescription: String?,
        val hasCustomFirebaseOptions: Boolean = false,
        val customFirebaseOptionsDescription: String? = null
    )

    fun evaluateInstanceSnapshot(snapshot: FirebaseInstanceSnapshot): Pair<ConnectionCheckResult, ConnectionCheckResult> {
        val isDefaultName = snapshot.appName == FirebaseApp.DEFAULT_APP_NAME
        val isExpectedProject = snapshot.projectId == FirebaseClientProvider.EXPECTED_PROJECT_ID
        val isExpectedDb = snapshot.databaseId == FirebaseClientProvider.EXPECTED_DATABASE_ID
        val hasExtraApps = snapshot.extraFirebaseApps.isNotEmpty()
        val hasExtraDb = snapshot.hasSecondaryFirestoreInstance
        val hasCustomOptions = snapshot.hasCustomFirebaseOptions

        val instancePassed = isDefaultName && isExpectedProject && isExpectedDb && !hasExtraApps && !hasExtraDb && !hasCustomOptions
        val failureReasons = buildList {
            if (!isDefaultName) add("app.name='${snapshot.appName}' (expected '${FirebaseApp.DEFAULT_APP_NAME}')")
            if (!isExpectedProject) add("projectId='${snapshot.projectId}' (expected '${FirebaseClientProvider.EXPECTED_PROJECT_ID}')")
            if (!isExpectedDb) add("databaseId='${snapshot.databaseId}' (expected '${FirebaseClientProvider.EXPECTED_DATABASE_ID}')")
            if (hasExtraApps) add("extra FirebaseApp(s): ${snapshot.extraFirebaseApps.joinToString(", ")}")
            if (hasExtraDb) add("second Firestore instance: ${snapshot.secondaryFirestoreDescription ?: "mismatch"}")
            if (hasCustomOptions) add("custom FirebaseOptions: ${snapshot.customFirebaseOptionsDescription ?: "mismatch"}")
        }

        val repoInstanceCheck = ConnectionCheckResult(
            key = "firebase_app_and_firestore",
            title = "Repository FirebaseApp & Firestore",
            status = if (instancePassed) ConnectionCheckStatus.PASS else ConnectionCheckStatus.FAIL,
            summary = if (instancePassed) {
                "Default app '${snapshot.appName}', project '${snapshot.projectId}', database '${snapshot.databaseId}'"
            } else {
                failureReasons.joinToString("; ")
            },
            details = listOf(
                "app.name = ${snapshot.appName} (expected ${FirebaseApp.DEFAULT_APP_NAME})",
                "options.projectId = ${snapshot.projectId} (expected ${FirebaseClientProvider.EXPECTED_PROJECT_ID})",
                "options.applicationId = ${snapshot.applicationId}",
                "Firestore databaseId = ${snapshot.databaseId} (expected ${FirebaseClientProvider.EXPECTED_DATABASE_ID})",
                "Registered FirebaseApps (${snapshot.registeredApps.size}): ${snapshot.registeredApps.joinToString(" | ").ifBlank { "(none)" }}",
                if (hasExtraDb) "Second Firestore instance detected: ${snapshot.secondaryFirestoreDescription}" else "Single default Firestore instance verified"
            )
        )

        val sameAppCheck = ConnectionCheckResult(
            key = "same_firebase_app",
            title = "Firestore & Auth share same FirebaseApp",
            status = if (snapshot.sameFirebaseAppInstance) ConnectionCheckStatus.PASS else ConnectionCheckStatus.FAIL,
            summary = if (snapshot.sameFirebaseAppInstance) {
                "Both bound to '${snapshot.firestoreAppName}'"
            } else {
                "Mismatch: firestore.app='${snapshot.firestoreAppName}', auth.app='${snapshot.authAppName}'"
            },
            details = listOf(
                "firestore.app.name = ${snapshot.firestoreAppName}",
                "auth.app.name = ${snapshot.authAppName}",
                "Same FirebaseApp object reference = ${snapshot.sameFirebaseAppInstance}"
            )
        )

        return repoInstanceCheck to sameAppCheck
    }

    fun run(
        context: Context,
        repoAuth: FirebaseAuth,
        repoDb: FirebaseFirestore,
        targetOrder: Order?,
        manualOrderId: String?,
        currentRider: Rider?
    ): ConnectionSelfTestReport {
        val appCtx = context.applicationContext ?: context
        val allApps = try {
            FirebaseApp.getApps(appCtx)
        } catch (_: Throwable) {
            emptyList()
        }
        val defaultApp = allApps.firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            ?: try { FirebaseApp.getInstance() } catch (_: Throwable) { null }

        val repoApp = repoDb.app
        val repoAuthApp = repoAuth.app
        val resolvedDbId = FirebaseClientProvider.resolveFirestoreDatabaseId(repoDb, defaultApp)
        val extraApps = allApps
            .filter { it.name != FirebaseApp.DEFAULT_APP_NAME }
            .map { "${it.name} (project=${it.options.projectId}, appId=${it.options.applicationId})" }
            .let { nonDefault ->
                if (allApps.size > 1 && nonDefault.isEmpty()) {
                    allApps.drop(1).map { "${it.name} (duplicate)" }
                } else {
                    nonDefault
                }
            }

        val canonicalDefaultDb = if (defaultApp != null) {
            try {
                FirebaseFirestore.getInstance(defaultApp)
            } catch (_: Throwable) {
                null
            }
        } else null

        val hasSecondFirestore = canonicalDefaultDb == null ||
            repoDb !== canonicalDefaultDb ||
            resolvedDbId != FirebaseClientProvider.EXPECTED_DATABASE_ID

        val secondFirestoreDesc = if (hasSecondFirestore) {
            "repoDb(app=${repoApp.name}, dbId=$resolvedDbId, id=${System.identityHashCode(repoDb)}) != default(app=${defaultApp?.name}, dbId=${FirebaseClientProvider.EXPECTED_DATABASE_ID}, id=${canonicalDefaultDb?.let { System.identityHashCode(it) }})"
        } else null

        val resourceOptions = try {
            FirebaseOptions.fromResource(appCtx)
        } catch (_: Throwable) {
            null
        }
        val customOptionsMismatches = allApps.mapNotNull { app ->
            if (resourceOptions == null) {
                if (app.name != FirebaseApp.DEFAULT_APP_NAME) {
                    "${app.name}(project=${app.options.projectId})"
                } else null
            } else {
                val opts = app.options
                val diffs = buildList {
                    if (opts.projectId != resourceOptions.projectId) add("projectId=${opts.projectId}")
                    if (opts.applicationId != resourceOptions.applicationId) add("appId=${opts.applicationId}")
                    if (opts.apiKey != resourceOptions.apiKey) add("apiKey differs")
                }
                if (diffs.isNotEmpty()) "${app.name}(${diffs.joinToString(",")})" else null
            }
        }
        val hasCustomOptions = customOptionsMismatches.isNotEmpty()
        val customOptionsDesc = if (hasCustomOptions) customOptionsMismatches.joinToString("; ") else null

        val snapshot = FirebaseInstanceSnapshot(
            appName = repoApp.name,
            projectId = repoApp.options.projectId.orEmpty(),
            applicationId = repoApp.options.applicationId,
            databaseId = resolvedDbId,
            registeredApps = allApps.map { "${it.name} (${it.options.projectId ?: "?"})" },
            authAppName = repoAuthApp.name,
            firestoreAppName = repoApp.name,
            sameFirebaseAppInstance = (repoApp === repoAuthApp) && (defaultApp == null || repoApp === defaultApp) && repoApp.name == repoAuthApp.name,
            extraFirebaseApps = extraApps,
            hasSecondaryFirestoreInstance = hasSecondFirestore,
            secondaryFirestoreDescription = secondFirestoreDesc,
            hasCustomFirebaseOptions = hasCustomOptions,
            customFirebaseOptionsDescription = customOptionsDesc
        )

        val (instanceCheck, sameAppCheck) = evaluateInstanceSnapshot(snapshot)

        val checks = mutableListOf<ConnectionCheckResult>()

        // 1. FirebaseAuth.currentUser + getIdToken(true)
        val currentUser = repoAuth.currentUser
        val uid = currentUser?.uid
        var tokenObtained = false
        var tokenStatusText: String
        val authCheck = if (currentUser == null) {
            tokenStatusText = "NO (currentUser is NULL)"
            ConnectionCheckResult(
                key = "auth_current_user",
                title = "FirebaseAuth.currentUser & ID token",
                status = ConnectionCheckStatus.FAIL,
                summary = "currentUser is NULL (uid=NULL, token=false)",
                details = listOf(
                    "currentUser == null: true",
                    "uid: NULL",
                    "getIdToken(true): skipped (not signed in)"
                )
            )
        } else {
            try {
                val tokenResult = Tasks.await(currentUser.getIdToken(true))
                val token = tokenResult?.token
                tokenObtained = !token.isNullOrBlank()
                val expMs = (tokenResult?.expirationTimestamp ?: 0L) * 1000L
                val expStr = if (expMs > 0L) {
                    SimpleDateFormat("HH:mm:ss z", Locale.US).format(Date(expMs))
                } else {
                    "unknown"
                }
                tokenStatusText = if (tokenObtained) "YES (len=${token!!.length}, exp=$expStr)" else "NO (empty token)"
                ConnectionCheckResult(
                    key = "auth_current_user",
                    title = "FirebaseAuth.currentUser & ID token",
                    status = if (tokenObtained) ConnectionCheckStatus.PASS else ConnectionCheckStatus.FAIL,
                    summary = if (tokenObtained) {
                        "uid=${currentUser.uid}, isNull=false, token obtained (len=${token!!.length})"
                    } else {
                        "uid=${currentUser.uid}, isNull=false, getIdToken(true) returned empty token"
                    },
                    details = listOf(
                        "currentUser == null: false",
                        "uid = ${currentUser.uid}",
                        "email = ${currentUser.email ?: "(none)"}",
                        "getIdToken(true) returned token = $tokenObtained (len=${token?.length ?: 0}, expires=$expStr)"
                    )
                )
            } catch (e: Exception) {
                val root = unwrapException(e)
                tokenStatusText = "ERROR (${formatException(root)})"
                ConnectionCheckResult(
                    key = "auth_current_user",
                    title = "FirebaseAuth.currentUser & ID token",
                    status = ConnectionCheckStatus.FAIL,
                    summary = "uid=${currentUser.uid}, getIdToken(true) failed: ${formatException(root)}",
                    details = listOf(
                        "currentUser == null: false",
                        "uid = ${currentUser.uid}",
                        "getIdToken(true) error: ${formatException(root)}"
                    )
                )
            }
        }
        checks.add(authCheck)
        checks.add(instanceCheck)
        checks.add(sameAppCheck)

        // 4. App Check token status
        var appCheckTokenObtained: Boolean? = null
        var appCheckStatusText: String
        val appCheckResult = try {
            val appCheck = if (defaultApp != null) {
                FirebaseAppCheck.getInstance(defaultApp)
            } else {
                FirebaseAppCheck.getInstance()
            }
            val tokenRes = Tasks.await(appCheck.getAppCheckToken(false))
            val tok = tokenRes?.token
            if (!tok.isNullOrBlank()) {
                appCheckTokenObtained = true
                appCheckStatusText = "YES (len=${tok.length})"
                ConnectionCheckResult(
                    key = "app_check",
                    title = "Firebase App Check token",
                    status = ConnectionCheckStatus.PASS,
                    summary = "App Check token obtained (len=${tok.length})",
                    details = listOf(
                        "token obtained = true",
                        "expireTimeMillis = ${tokenRes.expireTimeMillis}"
                    )
                )
            } else {
                appCheckTokenObtained = false
                appCheckStatusText = "NO (empty token)"
                ConnectionCheckResult(
                    key = "app_check",
                    title = "Firebase App Check token",
                    status = ConnectionCheckStatus.FAIL,
                    summary = "App Check returned empty token",
                    details = listOf("token obtained = false")
                )
            }
        } catch (e: Exception) {
            val root = unwrapException(e)
            val msg = formatException(root)
            val noProvider = msg.contains("No AppCheckProvider", ignoreCase = true)
            appCheckTokenObtained = false
            appCheckStatusText = if (noProvider) {
                "NONE (No AppCheckProvider installed)"
            } else {
                "ERROR ($msg)"
            }
            ConnectionCheckResult(
                key = "app_check",
                title = "Firebase App Check token",
                status = if (noProvider) ConnectionCheckStatus.INFO else ConnectionCheckStatus.FAIL,
                summary = if (noProvider) {
                    "No AppCheckProvider installed in app (token not obtained)"
                } else {
                    "App Check token error: $msg"
                },
                details = listOf(
                    "token obtained = false",
                    "detail = $msg"
                )
            )
        }
        checks.add(appCheckResult)

        // 5. Read orders/{id} of the current offer (server read)
        val effectiveOrderId = manualOrderId?.trim()?.takeIf { it.isNotBlank() }
            ?: targetOrder?.id?.trim()?.takeIf { it.isNotBlank() }
        var fetchedOrderServiceType: String? = targetOrder?.serviceType
        var fetchedOrderStatus: String? = targetOrder?.status

        var orderReadResultText: String
        val orderReadCheck = if (effectiveOrderId == null) {
            orderReadResultText = "SKIPPED (no current offer/order ID)"
            ConnectionCheckResult(
                key = "read_current_order",
                title = "Read orders/{id} of current offer",
                status = ConnectionCheckStatus.INFO,
                summary = "No current offer/order ID in memory (enter an Order ID above to test server read)",
                details = listOf("orders/{id}: not tested (no offer ID available)")
            )
        } else {
            try {
                val snap = Tasks.await(
                    repoDb.collection("orders").document(effectiveOrderId).get(Source.SERVER)
                )
                if (!snap.exists()) {
                    orderReadResultText = "NOT_FOUND (read ok, doc missing)"
                    ConnectionCheckResult(
                        key = "read_current_order",
                        title = "Read orders/$effectiveOrderId (server)",
                        status = ConnectionCheckStatus.FAIL,
                        summary = "Read succeeded but orders/$effectiveOrderId does not exist",
                        details = listOf("exists = false", "source = SERVER")
                    )
                } else {
                    val status = snap.get("status")?.toString()
                    val serviceType = snap.get("serviceType")?.toString()
                    val riderId = snap.get("riderId")?.toString()
                    val cityId = snap.get("cityId")?.toString()
                    val fulfillment = snap.get("fulfillment")?.toString()
                    val paymentMethod = snap.get("paymentMethod")?.toString()
                    val onHold = snap.get("onHold")?.toString()
                    fetchedOrderServiceType = serviceType ?: fetchedOrderServiceType
                    fetchedOrderStatus = status ?: fetchedOrderStatus
                    orderReadResultText = "SUCCESS (status='$status', serviceType='$serviceType', riderId=${riderId ?: "null"})"
                    ConnectionCheckResult(
                        key = "read_current_order",
                        title = "Read orders/$effectiveOrderId (server)",
                        status = ConnectionCheckStatus.PASS,
                        summary = "Success: status='$status', serviceType='$serviceType', riderId=${riderId ?: "null"}",
                        details = listOf(
                            "path = orders/$effectiveOrderId (Source.SERVER)",
                            "status = ${AcceptOrderRules.formatExactStoredValue(status)}",
                            "serviceType = ${AcceptOrderRules.formatExactStoredValue(serviceType)}",
                            "riderId = ${AcceptOrderRules.formatExactStoredValue(riderId)}",
                            "cityId = ${AcceptOrderRules.formatExactStoredValue(cityId)}",
                            "fulfillment = ${AcceptOrderRules.formatExactStoredValue(fulfillment)}",
                            "paymentMethod = ${AcceptOrderRules.formatExactStoredValue(paymentMethod)}",
                            "onHold = ${onHold ?: "null"}"
                        )
                    )
                }
            } catch (e: Exception) {
                val root = unwrapException(e)
                orderReadResultText = "ERROR (${formatException(root)})"
                ConnectionCheckResult(
                    key = "read_current_order",
                    title = "Read orders/$effectiveOrderId (server)",
                    status = ConnectionCheckStatus.FAIL,
                    summary = "Error: ${formatException(root)}",
                    details = listOf(
                        "path = orders/$effectiveOrderId (Source.SERVER)",
                        "error = ${formatException(root)}"
                    )
                )
            }
        }
        checks.add(orderReadCheck)

        // 6. Harmless write on riders/{myUid}: set lastSeenAt = serverTimestamp()
        var riderWriteResultText: String
        val riderWriteCheck = if (uid.isNullOrBlank()) {
            riderWriteResultText = "SKIPPED (currentUser is NULL)"
            ConnectionCheckResult(
                key = "write_rider_last_seen",
                title = "Write riders/{myUid}.lastSeenAt",
                status = ConnectionCheckStatus.FAIL,
                summary = "Skipped: auth.currentUser is null",
                details = listOf("operation = update riders/{myUid} { lastSeenAt: serverTimestamp() }")
            )
        } else {
            val riderPath = "riders/$uid"
            try {
                Tasks.await(
                    repoDb.collection("riders").document(uid)
                        .update("lastSeenAt", FieldValue.serverTimestamp())
                )
                riderWriteResultText = "SUCCESS"
                ConnectionCheckResult(
                    key = "write_rider_last_seen",
                    title = "Write $riderPath.lastSeenAt",
                    status = ConnectionCheckStatus.PASS,
                    summary = "Success: updated lastSeenAt = serverTimestamp()",
                    details = listOf(
                        "path = $riderPath",
                        "operation = update",
                        "field = lastSeenAt (FieldValue.serverTimestamp())"
                    )
                )
            } catch (e: Exception) {
                val root = unwrapException(e)
                riderWriteResultText = "ERROR (${formatException(root)})"
                ConnectionCheckResult(
                    key = "write_rider_last_seen",
                    title = "Write $riderPath.lastSeenAt",
                    status = ConnectionCheckStatus.FAIL,
                    summary = "Error: ${formatException(root)}",
                    details = listOf(
                        "path = $riderPath",
                        "operation = update",
                        "field = lastSeenAt (FieldValue.serverTimestamp())",
                        "error = ${formatException(root)}"
                    )
                )
            }
        }
        checks.add(riderWriteCheck)

        // 7. Exact updated-fields list (NO dry-run order claim write!)
        val sampleService = OrderStepConstants.normalizeOrderServiceKey(
            fetchedOrderServiceType ?: OrderStepConstants.SERVICE_FOOD
        ).ifBlank { OrderStepConstants.SERVICE_FOOD }
        val sampleExistingStatus = fetchedOrderStatus ?: OrderStepConstants.STATUS_READY
        val stepForOrder = when (sampleService) {
            OrderStepConstants.SERVICE_TAXI -> OrderStepConstants.STEP_TO_PICKUP
            OrderStepConstants.SERVICE_PARCEL -> OrderStepConstants.STEP_TO_SENDER
            OrderStepConstants.SERVICE_PABILI -> OrderStepConstants.STEP_TO_VENDOR
            else -> OrderStepConstants.STEP_TO_MERCHANT
        }
        val previewHistory = StatusHistoryHelper.buildEntry(
            status = AcceptOrderRules.resolveAcceptStatusUpdate(
                serviceType = sampleService,
                existingDbStatus = sampleExistingStatus
            ).second,
            at = Timestamp.now()
        )
        val previewUpdates = AcceptOrderRules.buildAcceptUpdates(
            authUid = uid ?: "<myUid>",
            riderName = currentRider?.name ?: "<riderName>",
            riderPhone = currentRider?.phone ?: "<riderPhone>",
            riderPhotoUrl = currentRider?.photoUrl ?: "<riderPhotoUrl>",
            riderVehicle = mapOf(
                "type" to (currentRider?.vehicle?.type ?: "motorcycle"),
                "plate" to (currentRider?.vehicle?.plateNumber ?: "<plate>"),
                "model" to (currentRider?.vehicle?.model ?: "<model>"),
                "color" to (currentRider?.vehicle?.color ?: "<color>")
            ),
            serviceType = sampleService,
            existingDbStatus = sampleExistingStatus,
            stepForOrder = stepForOrder,
            batchId = targetOrder?.batchId ?: "<batchId>",
            batchIndex = 1,
            feeEstimate = targetOrder?.riderFeeEstimate ?: 0.0,
            riderQuoteMap = targetOrder?.riderQuote?.toFirestoreMap(useServerTimestamp = false),
            statusHistoryValue = FieldValue.arrayUnion(previewHistory),
            updatedAtValue = FieldValue.serverTimestamp()
        )

        val exactFieldsList = buildList {
            add("dryRunExecuted" to "NO (inspection only — orders/{id} was NOT written)")
            add("targetServiceAndStatus" to "serviceType='$sampleService', currentStatus='$sampleExistingStatus' (status ${if (previewUpdates.containsKey("status")) "-> '${previewUpdates["status"]}'" else "unchanged / NOT written"})")
            previewUpdates.forEach { (key, value) ->
                val desc = when (key) {
                    "statusHistory" -> "FieldValue.arrayUnion([status='${previewHistory["status"]}', at=${StatusHistoryHelper.describeAtType(previewHistory["at"])}])"
                    "updatedAt" -> "FieldValue.serverTimestamp()"
                    "riderQuote" -> "Map(net=..., calculatedAt=Timestamp (Firestore Timestamp), ...)"
                    "riderVehicle" -> "Map(type, plate, model, color)"
                    "riderPhotoUrl" -> if ((value as? String).isNullOrBlank()) "\"\"" else "(url string)"
                    else -> value?.toString() ?: "null"
                }
                add(key to desc)
            }
        }

        checks.add(
            ConnectionCheckResult(
                key = "order_claim_fields_preview",
                title = "Order claim updated-fields list (no dry-run)",
                status = ConnectionCheckStatus.INFO,
                summary = "Dry-run NOT executed. ${previewUpdates.size} field(s) in orders/{id} update: ${previewUpdates.keys.joinToString(", ")}",
                details = exactFieldsList.map { (k, v) -> "$k: $v" }
            )
        )

        return ConnectionSelfTestReport(
            ranAtMillis = System.currentTimeMillis(),
            projectId = snapshot.projectId,
            applicationId = snapshot.applicationId,
            appName = snapshot.appName,
            databaseId = snapshot.databaseId,
            authAppName = repoAuthApp.name,
            authProjectId = repoAuthApp.options.projectId.orEmpty(),
            authApplicationId = repoAuthApp.options.applicationId,
            sameFirebaseApp = snapshot.sameFirebaseAppInstance,
            authUid = uid,
            tokenObtained = tokenObtained,
            tokenStatusText = tokenStatusText,
            appCheckTokenObtained = appCheckTokenObtained,
            appCheckStatusText = appCheckStatusText,
            testedOrderId = effectiveOrderId,
            orderReadResultText = orderReadResultText,
            riderWriteResultText = riderWriteResultText,
            secondFirebaseAppSummary = if (extraApps.isEmpty()) "NO" else "YES (${extraApps.joinToString(", ")})",
            secondFirestoreSummary = if (!hasSecondFirestore) "NO" else "YES ($secondFirestoreDesc)",
            customFirebaseOptionsSummary = if (!hasCustomOptions) "NO" else "YES ($customOptionsDesc)",
            checks = checks,
            exactUpdatedFields = exactFieldsList
        )
    }

    private fun unwrapException(e: Exception): Exception {
        var cur: Throwable = e
        while (cur is java.util.concurrent.ExecutionException && cur.cause != null) {
            cur = cur.cause!!
        }
        return (cur as? Exception) ?: e
    }

    private fun formatException(e: Exception): String {
        val codePrefix = (e as? FirebaseFirestoreException)?.code?.name?.let { "$it: " } ?: ""
        return codePrefix + (e.message ?: e.localizedMessage ?: e.javaClass.simpleName)
    }
}
