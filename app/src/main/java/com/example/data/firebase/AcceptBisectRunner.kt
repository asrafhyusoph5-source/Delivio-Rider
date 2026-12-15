package com.example.data.firebase

import android.util.Log
import com.example.data.constants.OrderStepConstants
import com.example.data.models.AcceptOrderRules
import com.example.data.models.OfferLogRules
import com.example.data.models.Order
import com.example.data.models.Rider
import com.example.data.models.StatusHistoryHelper
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class BisectStepStatus {
    PASS,
    DENIED,
    SKIPPED
}

data class BisectStepResult(
    val stepNumber: Int,
    val category: String,
    val title: String,
    val pathOrQuery: String,
    val status: BisectStepStatus,
    val detail: String = "",
    val errorMessage: String = ""
)

data class TestOrderReleaseResult(
    val success: Boolean,
    val orderId: String,
    val message: String
)

data class AcceptBisectReport(
    val ranAtMillis: Long = System.currentTimeMillis(),
    val authUid: String? = null,
    val testOrderId: String? = null,
    val originalOrderStatus: String? = null,
    val orderDiscoveryNote: String = "",
    val readPaths: List<BisectStepResult> = emptyList(),
    val queryChecks: List<BisectStepResult> = emptyList(),
    val writeSteps: List<BisectStepResult> = emptyList(),
    val releaseAfterTestNote: String = "",
    val firstDeniedStep: BisectStepResult? = null
) {
    val allExecutedPassed: Boolean
        get() = firstDeniedStep == null && (readPaths.isNotEmpty() || queryChecks.isNotEmpty() || writeSteps.isNotEmpty())

    fun toShareableText(): String = buildString {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        appendLine("=== ACCEPT BISECT ===")
        appendLine("Time: ${fmt.format(Date(ranAtMillis))}")
        appendLine("Auth UID: ${authUid?.takeIf { it.isNotBlank() } ?: "NULL"}")
        appendLine("Test Order ID: ${testOrderId?.takeIf { it.isNotBlank() } ?: "(none)"}")
        appendLine("Original Order Status: ${originalOrderStatus ?: "(unknown)"}")
        if (orderDiscoveryNote.isNotBlank()) {
            appendLine("Order Selection: $orderDiscoveryNote")
        }
        val firstDenied = firstDeniedStep
        if (firstDenied != null) {
            appendLine("FIRST DENIED STEP: Step ${firstDenied.stepNumber} (${firstDenied.title}) | path=${firstDenied.pathOrQuery} | error=${firstDenied.errorMessage}")
        } else {
            appendLine("FIRST DENIED STEP: NONE (all executed steps PASSED)")
        }
        appendLine()
        appendLine("1. Accept reads these paths:")
        if (readPaths.isEmpty()) {
            appendLine("  (none)")
        } else {
            readPaths.forEach { step ->
                val errSuffix = if (step.errorMessage.isNotBlank()) " | error=${step.errorMessage}" else ""
                val detSuffix = if (step.detail.isNotBlank()) " (${step.detail})" else ""
                appendLine("  [${step.status.name}] ${step.pathOrQuery} — ${step.title}$detSuffix$errSuffix")
            }
        }
        appendLine()
        appendLine("2. Accept & dispatch queries:")
        if (queryChecks.isEmpty()) {
            appendLine("  (none)")
        } else {
            queryChecks.forEach { step ->
                val errSuffix = if (step.errorMessage.isNotBlank()) " | error=${step.errorMessage}" else ""
                val detSuffix = if (step.detail.isNotBlank()) " (${step.detail})" else ""
                appendLine("  [${step.status.name}] ${step.pathOrQuery}$detSuffix$errSuffix")
            }
        }
        appendLine()
        appendLine("3-6. Write & transaction bisect:")
        if (writeSteps.isEmpty()) {
            appendLine("  (none)")
        } else {
            writeSteps.forEach { step ->
                val errSuffix = if (step.errorMessage.isNotBlank()) " | error=${step.errorMessage}" else ""
                val detSuffix = if (step.detail.isNotBlank()) " — ${step.detail}" else ""
                appendLine("  [${step.status.name}] Step ${step.stepNumber}: ${step.title} | ${step.pathOrQuery}$detSuffix$errSuffix")
            }
        }
        if (releaseAfterTestNote.isNotBlank()) {
            appendLine()
            appendLine("Release status: $releaseAfterTestNote")
        }
    }
}

object AcceptBisectRunner {
    private const val TAG = "ACCEPT_BISECT"

    private val RIDER_ACCEPT_FIELDS_TO_REMOVE = listOf(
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

    fun buildTestOrderReleaseUpdates(
        restoreStatus: String? = null,
        updatedAtValue: Any = FieldValue.serverTimestamp(),
        deleteFieldValue: Any = FieldValue.delete()
    ): Map<String, Any?> {
        val updates = linkedMapOf<String, Any?>(
            "riderId" to null,
            "updatedAt" to updatedAtValue
        )
        RIDER_ACCEPT_FIELDS_TO_REMOVE.forEach { field ->
            updates[field] = deleteFieldValue
        }
        val cleanStatus = restoreStatus?.trim()
        if (!cleanStatus.isNullOrBlank() && cleanStatus in AcceptOrderRules.EXACT_ACCEPTABLE_STATUSES) {
            updates["status"] = cleanStatus
        }
        return updates
    }

    fun findFirstDeniedStep(vararg groups: List<BisectStepResult>): BisectStepResult? {
        for (group in groups) {
            val found = group.firstOrNull { it.status == BisectStepStatus.DENIED }
            if (found != null) return found
        }
        return null
    }

    fun buildCombinedShareableText(
        connectionReport: ConnectionSelfTestReport?,
        bisectReport: AcceptBisectReport?
    ): String = buildString {
        if (connectionReport != null) {
            append(connectionReport.toShareableText().trimEnd())
        }
        if (bisectReport != null) {
            if (connectionReport != null) {
                appendLine()
                appendLine()
            }
            append(bisectReport.toShareableText().trimEnd())
        }
    }

    fun run(
        repoAuth: FirebaseAuth,
        repoDb: FirebaseFirestore,
        currentRider: Rider?,
        candidateOrder: Order?,
        manualOrderId: String?
    ): AcceptBisectReport {
        val uid = repoAuth.currentUser?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            val denied = BisectStepResult(
                stepNumber = 1,
                category = "READ_PATH",
                title = "FirebaseAuth.currentUser",
                pathOrQuery = "auth/currentUser",
                status = BisectStepStatus.DENIED,
                errorMessage = "Not signed in (FirebaseAuth.currentUser is null)"
            )
            return AcceptBisectReport(
                authUid = null,
                orderDiscoveryNote = "Cannot run bisect while signed out",
                readPaths = listOf(denied),
                firstDeniedStep = denied
            )
        }

        // Resolve test order: manual ID -> candidate order -> server query for Ready & unassigned order
        var targetOrderId = manualOrderId?.trim()?.takeIf { it.isNotBlank() }
            ?: candidateOrder?.id?.trim()?.takeIf { it.isNotBlank() }
        var discoveryNote = when {
            !manualOrderId.isNullOrBlank() -> "Using entered Order ID '$targetOrderId'"
            candidateOrder != null -> "Using in-memory offer '${candidateOrder.id}'"
            else -> "Searching Firestore for a Ready unassigned order"
        }

        if (targetOrderId.isNullOrBlank()) {
            val errors = mutableListOf<String>()
            var foundDoc: DocumentSnapshot? = null
            try {
                val readySnap = Tasks.await(
                    repoDb.collection("orders")
                        .whereEqualTo("riderId", null)
                        .whereEqualTo("status", OrderStepConstants.STATUS_READY)
                        .limit(10)
                        .get(Source.SERVER)
                )
                foundDoc = readySnap.documents.firstOrNull { doc ->
                    doc.get("riderId")?.toString()?.trim().isNullOrEmpty()
                }
            } catch (e: Exception) {
                errors.add("Ready query: ${formatException(unwrapException(e))}")
            }
            if (foundDoc == null) {
                try {
                    val offersSnap = Tasks.await(
                        repoDb.collection("orders")
                            .whereEqualTo("riderId", null)
                            .whereIn(
                                "status",
                                listOf(
                                    OrderStepConstants.STATUS_READY,
                                    OrderStepConstants.STATUS_PREPARING,
                                    OrderStepConstants.STATUS_PLACED_ORDER
                                )
                            )
                            .limit(15)
                            .get(Source.SERVER)
                    )
                    val unassigned = offersSnap.documents.filter { doc ->
                        doc.get("riderId")?.toString()?.trim().isNullOrEmpty()
                    }
                    foundDoc = unassigned.firstOrNull {
                        it.get("status")?.toString()?.trim() == OrderStepConstants.STATUS_READY
                    } ?: unassigned.firstOrNull()
                } catch (e: Exception) {
                    errors.add("Offers query: ${formatException(unwrapException(e))}")
                }
            }
            if (foundDoc != null) {
                targetOrderId = foundDoc.id
                val foundStatus = foundDoc.get("status")?.toString()?.trim().orEmpty()
                discoveryNote = "Auto-selected unassigned order '$targetOrderId' (status='$foundStatus')"
            } else {
                discoveryNote = if (errors.isNotEmpty()) {
                    "No Ready unassigned order found (${errors.joinToString("; ")})"
                } else {
                    "No Ready unassigned order found in orders (riderId==null, status=='Ready')"
                }
            }
        }

        val readPaths = mutableListOf<BisectStepResult>()
        val queryChecks = mutableListOf<BisectStepResult>()
        val writeSteps = mutableListOf<BisectStepResult>()

        // Read target order first so we know customerId / merchantId / cityId
        var orderSnap: DocumentSnapshot? = null
        if (!targetOrderId.isNullOrBlank()) {
            val orderPath = "orders/$targetOrderId"
            try {
                val snap = Tasks.await(repoDb.collection("orders").document(targetOrderId).get(Source.SERVER))
                orderSnap = snap
                if (snap.exists()) {
                    readPaths.add(
                        BisectStepResult(
                            stepNumber = 1,
                            category = "READ_PATH",
                            title = "Order doc (read inside tx)",
                            pathOrQuery = orderPath,
                            status = BisectStepStatus.PASS,
                            detail = "status=${snap.get("status")}, serviceType=${snap.get("serviceType")}, riderId=${snap.get("riderId") ?: "null"}"
                        )
                    )
                } else {
                    readPaths.add(
                        BisectStepResult(
                            stepNumber = 1,
                            category = "READ_PATH",
                            title = "Order doc (read inside tx)",
                            pathOrQuery = orderPath,
                            status = BisectStepStatus.DENIED,
                            errorMessage = "Document does not exist on server"
                        )
                    )
                }
            } catch (e: Exception) {
                val root = unwrapException(e)
                readPaths.add(
                    BisectStepResult(
                        stepNumber = 1,
                        category = "READ_PATH",
                        title = "Order doc (read inside tx)",
                        pathOrQuery = orderPath,
                        status = BisectStepStatus.DENIED,
                        errorMessage = formatException(root)
                    )
                )
            }
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Order doc (read inside tx)",
                    pathOrQuery = "orders/{id}",
                    status = BisectStepStatus.SKIPPED,
                    detail = discoveryNote
                )
            )
        }

        // Read riders/{me}
        var riderSnap: DocumentSnapshot? = null
        run {
            val path = "riders/$uid"
            try {
                val snap = Tasks.await(repoDb.collection("riders").document(uid).get(Source.SERVER))
                riderSnap = snap
                readPaths.add(
                    BisectStepResult(
                        stepNumber = 1,
                        category = "READ_PATH",
                        title = "Rider profile (pre-read outside tx)",
                        pathOrQuery = path,
                        status = if (snap.exists()) BisectStepStatus.PASS else BisectStepStatus.DENIED,
                        detail = if (snap.exists()) "status=${snap.get("status")}, vehicleType=${snap.get("vehicleType")}" else "",
                        errorMessage = if (snap.exists()) "" else "Missing document $path"
                    )
                )
            } catch (e: Exception) {
                readPaths.add(
                    BisectStepResult(
                        stepNumber = 1,
                        category = "READ_PATH",
                        title = "Rider profile (pre-read outside tx)",
                        pathOrQuery = path,
                        status = BisectStepStatus.DENIED,
                        errorMessage = formatException(unwrapException(e))
                    )
                )
            }
        }

        // Read users/{me}
        run {
            val path = "users/$uid"
            try {
                val snap = Tasks.await(repoDb.collection("users").document(uid).get(Source.SERVER))
                readPaths.add(
                    BisectStepResult(
                        stepNumber = 1,
                        category = "READ_PATH",
                        title = "User doc (pre-read outside tx)",
                        pathOrQuery = path,
                        status = if (snap.exists()) BisectStepStatus.PASS else BisectStepStatus.DENIED,
                        detail = if (snap.exists()) "role=${snap.get("role")}, walletBalance=${snap.get("walletBalance")}" else "",
                        errorMessage = if (snap.exists()) "" else "Missing document $path"
                    )
                )
            } catch (e: Exception) {
                readPaths.add(
                    BisectStepResult(
                        stepNumber = 1,
                        category = "READ_PATH",
                        title = "User doc (pre-read outside tx)",
                        pathOrQuery = path,
                        status = BisectStepStatus.DENIED,
                        errorMessage = formatException(unwrapException(e))
                    )
                )
            }
        }

        val customerId = orderSnap?.get("customerId")?.toString()?.trim()?.takeIf { it.isNotBlank() }
        if (customerId != null) {
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("users").document(customerId),
                    title = "Customer user doc (lookup probe)",
                    path = "users/$customerId"
                )
            )
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Customer user doc (lookup probe)",
                    pathOrQuery = "users/{customerId}",
                    status = BisectStepStatus.SKIPPED,
                    detail = "order.customerId is blank or order not loaded"
                )
            )
        }

        val merchantId = orderSnap?.get("merchantId")?.toString()?.trim()?.takeIf { it.isNotBlank() }
        if (merchantId != null) {
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("merchants").document(merchantId),
                    title = "Merchant doc (lookup probe)",
                    path = "merchants/$merchantId"
                )
            )
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Merchant doc (lookup probe)",
                    pathOrQuery = "merchants/{merchantId}",
                    status = BisectStepStatus.SKIPPED,
                    detail = "order.merchantId is blank or order not loaded"
                )
            )
        }

        val cityId = orderSnap?.get("cityId")?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: riderSnap?.get("cityId")?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: currentRider?.cityId?.trim()?.takeIf { it.isNotBlank() }
        if (cityId != null) {
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("cities").document(cityId),
                    title = "City config (pre-read outside tx)",
                    path = "cities/$cityId"
                )
            )
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "City config (pre-read outside tx)",
                    pathOrQuery = "cities/{cityId}",
                    status = BisectStepStatus.SKIPPED,
                    detail = "cityId is blank"
                )
            )
        }

        if (!targetOrderId.isNullOrBlank()) {
            val chatId = "${targetOrderId}_rider_$uid"
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("orderChats").document(chatId),
                    title = "Order chat thread (lookup probe)",
                    path = "orderChats/$chatId",
                    missingIsPass = true
                )
            )
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Order chat thread (lookup probe)",
                    pathOrQuery = "orderChats/{id}_rider_$uid",
                    status = BisectStepStatus.SKIPPED,
                    detail = "No order ID"
                )
            )
        }

        if (cityId != null) {
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("deliveryRates").document(cityId),
                    title = "Delivery rates (lookup probe)",
                    path = "deliveryRates/$cityId",
                    missingIsPass = true
                )
            )
        } else {
            readPaths.add(
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = "Delivery rates (lookup probe)",
                    pathOrQuery = "deliveryRates/{cityId}",
                    status = BisectStepStatus.SKIPPED,
                    detail = "cityId is blank"
                )
            )
        }

        readPaths.add(
            probeDocRead(
                dbRef = repoDb.collection("settings").document("platform"),
                title = "Platform settings",
                path = "settings/platform",
                missingIsPass = true
            )
        )
        readPaths.add(
            probeDocRead(
                dbRef = repoDb.collection("settings").document("dispatch"),
                title = "Dispatch settings",
                path = "settings/dispatch",
                missingIsPass = true
            )
        )
        readPaths.add(
            probeDocRead(
                dbRef = repoDb.collection("settings").document("commission"),
                title = "Commission settings",
                path = "settings/commission",
                missingIsPass = true
            )
        )

        if (!targetOrderId.isNullOrBlank()) {
            readPaths.add(
                probeDocRead(
                    dbRef = repoDb.collection("riders").document(uid)
                        .collection("offerLog").document(targetOrderId),
                    title = "OfferLog doc (post-accept check)",
                    path = "riders/$uid/offerLog/$targetOrderId",
                    missingIsPass = true
                )
            )
        }

        // STEP 2: Queries
        queryChecks.add(
            probeQuery(
                title = "Active orders query",
                pathOrQuery = "collection=orders, whereEqualTo(riderId, \"$uid\")",
                query = repoDb.collection("orders").whereEqualTo("riderId", uid).limit(10)
            )
        )
        val probeBatchId = orderSnap?.get("batchId")?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: "__bisect_batch_probe__"
        queryChecks.add(
            probeQuery(
                title = "Orders by batchId query",
                pathOrQuery = "collection=orders, whereEqualTo(batchId, \"$probeBatchId\")",
                query = repoDb.collection("orders").whereEqualTo("batchId", probeBatchId).limit(10)
            )
        )
        queryChecks.add(
            probeQuery(
                title = "Available offers query",
                pathOrQuery = "collection=orders, whereEqualTo(riderId, null), whereIn(status, [Placed Order, Preparing, Ready])",
                query = repoDb.collection("orders")
                    .whereEqualTo("riderId", null)
                    .whereIn(
                        "status",
                        listOf(
                            OrderStepConstants.STATUS_PLACED_ORDER,
                            OrderStepConstants.STATUS_PREPARING,
                            OrderStepConstants.STATUS_READY
                        )
                    )
                    .limit(10)
            )
        )
        queryChecks.add(
            probeQuery(
                title = "OrderChats listener query",
                pathOrQuery = "collection=orderChats, whereEqualTo(riderId, \"$uid\"), whereEqualTo(channel, \"rider\")",
                query = repoDb.collection("orderChats")
                    .whereEqualTo("riderId", uid)
                    .whereEqualTo("channel", "rider")
                    .limit(10)
            )
        )

        // STEP 3-5: Writes on orders/{id}
        val orderExists = orderSnap?.exists() == true
        val originalStatus = orderSnap?.get("status")?.toString()?.trim()
        val existingRiderId = orderSnap?.get("riderId")?.toString()?.trim().orEmpty()
        val orderRef = targetOrderId?.let { repoDb.collection("orders").document(it) }
        var releaseNote = ""

        if (!orderExists || orderRef == null || targetOrderId.isNullOrBlank()) {
            val reason = if (targetOrderId.isNullOrBlank()) "No test order ID" else "orders/$targetOrderId missing or unreadable"
            writeSteps.add(
                BisectStepResult(3, "WRITE_MINIMAL", "Minimal updateDoc(orders/{id})", "orders/${targetOrderId ?: "{id}"}", BisectStepStatus.SKIPPED, reason)
            )
            writeSteps.add(
                BisectStepResult(4, "WRITE_FULL", "Full-field updateDoc(orders/{id})", "orders/${targetOrderId ?: "{id}"}", BisectStepStatus.SKIPPED, reason)
            )
            writeSteps.add(
                BisectStepResult(5, "WRITE_TX", "runTransaction(tx.get + tx.update)", "orders/${targetOrderId ?: "{id}"}", BisectStepStatus.SKIPPED, reason)
            )
        } else if (existingRiderId.isNotEmpty()) {
            val reason = if (existingRiderId == uid) {
                "Order is currently assigned to you (riderId=$uid). Tap 'Release test order' first, then re-run bisect."
            } else {
                "Order is already assigned to another rider ($existingRiderId). Choose an unassigned Ready order."
            }
            writeSteps.add(
                BisectStepResult(3, "WRITE_MINIMAL", "Minimal updateDoc(orders/{id})", "orders/$targetOrderId", BisectStepStatus.SKIPPED, reason)
            )
            writeSteps.add(
                BisectStepResult(4, "WRITE_FULL", "Full-field updateDoc(orders/{id})", "orders/$targetOrderId", BisectStepStatus.SKIPPED, reason)
            )
            writeSteps.add(
                BisectStepResult(5, "WRITE_TX", "runTransaction(tx.get + tx.update)", "orders/$targetOrderId", BisectStepStatus.SKIPPED, reason)
            )
        } else {
            val orderPath = "orders/$targetOrderId"
            val restoreStatus = originalStatus?.takeIf { it in AcceptOrderRules.EXACT_ACCEPTABLE_STATUSES }
                ?: OrderStepConstants.STATUS_READY

            // Step 3: minimal updateDoc({riderId: myUid, updatedAt: serverTimestamp()}) then release
            val step3Res = try {
                Log.d(TAG, "Step 3 minimal updateDoc on $orderPath")
                Tasks.await(
                    orderRef.update(
                        mapOf(
                            "riderId" to uid,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                )
                val relErr = releaseOrderSync(orderRef, restoreStatus = restoreStatus)
                releaseNote = relErr ?: "Released $orderPath after Step 3"
                BisectStepResult(
                    stepNumber = 3,
                    category = "WRITE_MINIMAL",
                    title = "Minimal updateDoc(orders/{id})",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.PASS,
                    detail = if (relErr == null) "fields=[riderId, updatedAt]; released back to null" else "fields=[riderId, updatedAt]; release warning: $relErr"
                )
            } catch (e: Exception) {
                val root = unwrapException(e)
                BisectStepResult(
                    stepNumber = 3,
                    category = "WRITE_MINIMAL",
                    title = "Minimal updateDoc(orders/{id})",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.DENIED,
                    detail = "fields=[riderId, updatedAt]",
                    errorMessage = formatException(root)
                )
            }
            writeSteps.add(step3Res)

            // Build full real field set
            val fullUpdates = buildFullAcceptUpdatesForBisect(
                uid = uid,
                riderSnap = riderSnap,
                currentRider = currentRider,
                orderSnap = orderSnap!!,
                candidateOrder = candidateOrder
            )
            val fullFieldNames = fullUpdates.keys.sorted().joinToString(", ")

            // Step 4: plain updateDoc with full field set then release
            val step4Res = try {
                Log.d(TAG, "Step 4 full updateDoc on $orderPath fields=[$fullFieldNames]")
                Tasks.await(orderRef.update(fullUpdates))
                val relErr = releaseOrderSync(orderRef, restoreStatus = restoreStatus)
                releaseNote = relErr ?: "Released $orderPath after Step 4"
                BisectStepResult(
                    stepNumber = 4,
                    category = "WRITE_FULL",
                    title = "Full-field updateDoc(orders/{id})",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.PASS,
                    detail = if (relErr == null) "fields=[$fullFieldNames]; released back to null" else "fields=[$fullFieldNames]; release warning: $relErr"
                )
            } catch (e: Exception) {
                val root = unwrapException(e)
                BisectStepResult(
                    stepNumber = 4,
                    category = "WRITE_FULL",
                    title = "Full-field updateDoc(orders/{id})",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.DENIED,
                    detail = "fields=[$fullFieldNames]",
                    errorMessage = formatException(root)
                )
            }
            writeSteps.add(step4Res)

            // Step 5: runTransaction (tx.get + tx.update) with full field set then release
            val step5Res = try {
                Log.d(TAG, "Step 5 runTransaction on $orderPath fields=[$fullFieldNames]")
                Tasks.await(
                    repoDb.runTransaction { tx ->
                        val txSnap = tx.get(orderRef)
                        if (!txSnap.exists()) {
                            throw FirebaseFirestoreException(
                                "Order $targetOrderId disappeared",
                                FirebaseFirestoreException.Code.ABORTED
                            )
                        }
                        tx.update(orderRef, fullUpdates)
                        null
                    }
                )
                val relErr = releaseOrderSync(orderRef, restoreStatus = restoreStatus)
                releaseNote = relErr ?: "Released $orderPath after Step 5"
                BisectStepResult(
                    stepNumber = 5,
                    category = "WRITE_TX",
                    title = "runTransaction(tx.get + tx.update)",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.PASS,
                    detail = if (relErr == null) "fields=[$fullFieldNames]; released back to null" else "fields=[$fullFieldNames]; release warning: $relErr"
                )
            } catch (e: Exception) {
                val root = unwrapException(e)
                BisectStepResult(
                    stepNumber = 5,
                    category = "WRITE_TX",
                    title = "runTransaction(tx.get + tx.update)",
                    pathOrQuery = orderPath,
                    status = BisectStepStatus.DENIED,
                    detail = "fields=[$fullFieldNames]",
                    errorMessage = formatException(root)
                )
            }
            writeSteps.add(step5Res)
        }

        // Step 6: Other documents the accept writes afterwards, each on its own
        if (!targetOrderId.isNullOrBlank()) {
            val offerLogPath = "riders/$uid/offerLog/$targetOrderId"
            val offerLogRef = repoDb.collection("riders").document(uid)
                .collection("offerLog").document(targetOrderId)
            val svc = orderSnap?.get("serviceType")?.toString()?.trim().orEmpty()
                .ifBlank { candidateOrder?.serviceType ?: OrderStepConstants.SERVICE_FOOD }
            val step6OfferLog = try {
                val existingOfferLog = try {
                    Tasks.await(offerLogRef.get(Source.SERVER))
                } catch (_: Exception) {
                    null
                }
                if (existingOfferLog?.exists() == true) {
                    val upd = OfferLogRules.buildFinalOutcomeUpdatePayload(
                        finalOutcome = "accepted",
                        finalAtValue = FieldValue.serverTimestamp()
                    )
                    Tasks.await(offerLogRef.update(upd))
                    BisectStepResult(
                        stepNumber = 6,
                        category = "WRITE_AFTER",
                        title = "Post-accept offerLog update",
                        pathOrQuery = offerLogPath,
                        status = BisectStepStatus.PASS,
                        detail = "op=update (doc already existed), fields=[finalOutcome, finalAt]"
                    )
                } else {
                    val payload = OfferLogRules.buildCreatePayload(
                        orderId = targetOrderId,
                        serviceType = svc,
                        outcome = "accepted",
                        timerSeconds = 30,
                        atValue = FieldValue.serverTimestamp()
                    )
                    Tasks.await(offerLogRef.set(payload))
                    BisectStepResult(
                        stepNumber = 6,
                        category = "WRITE_AFTER",
                        title = "Post-accept offerLog create",
                        pathOrQuery = offerLogPath,
                        status = BisectStepStatus.PASS,
                        detail = "op=create, fields=[${payload.keys.sorted().joinToString(", ")}]"
                    )
                }
            } catch (e: Exception) {
                BisectStepResult(
                    stepNumber = 6,
                    category = "WRITE_AFTER",
                    title = "Post-accept offerLog write",
                    pathOrQuery = offerLogPath,
                    status = BisectStepStatus.DENIED,
                    detail = "op=create/update",
                    errorMessage = formatException(unwrapException(e))
                )
            }
            writeSteps.add(step6OfferLog)
        } else {
            writeSteps.add(
                BisectStepResult(
                    stepNumber = 6,
                    category = "WRITE_AFTER",
                    title = "Post-accept offerLog write",
                    pathOrQuery = "riders/$uid/offerLog/{id}",
                    status = BisectStepStatus.SKIPPED,
                    detail = "No test order ID"
                )
            )
        }

        // Step 6b: allowed self-write on riders/{me}
        val riderSelfPath = "riders/$uid"
        val step6RiderSelf = try {
            Tasks.await(
                repoDb.collection("riders").document(uid)
                    .update("lastSeenAt", FieldValue.serverTimestamp())
            )
            BisectStepResult(
                stepNumber = 6,
                category = "WRITE_AFTER",
                title = "Rider self-write (lastSeenAt)",
                pathOrQuery = riderSelfPath,
                status = BisectStepStatus.PASS,
                detail = "op=update, fields=[lastSeenAt]"
            )
        } catch (e: Exception) {
            BisectStepResult(
                stepNumber = 6,
                category = "WRITE_AFTER",
                title = "Rider self-write (lastSeenAt)",
                pathOrQuery = riderSelfPath,
                status = BisectStepStatus.DENIED,
                detail = "op=update, fields=[lastSeenAt]",
                errorMessage = formatException(unwrapException(e))
            )
        }
        writeSteps.add(step6RiderSelf)

        val firstDenied = findFirstDeniedStep(readPaths, queryChecks, writeSteps)
        return AcceptBisectReport(
            ranAtMillis = System.currentTimeMillis(),
            authUid = uid,
            testOrderId = targetOrderId,
            originalOrderStatus = originalStatus,
            orderDiscoveryNote = discoveryNote,
            readPaths = readPaths,
            queryChecks = queryChecks,
            writeSteps = writeSteps,
            releaseAfterTestNote = releaseNote,
            firstDeniedStep = firstDenied
        )
    }

    fun releaseTestOrder(
        repoAuth: FirebaseAuth,
        repoDb: FirebaseFirestore,
        manualOrderId: String?,
        fallbackOrder: Order?
    ): TestOrderReleaseResult {
        val uid = repoAuth.currentUser?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            return TestOrderReleaseResult(
                success = false,
                orderId = "",
                message = "Cannot release test order: not signed in"
            )
        }
        var targetOrderId = manualOrderId?.trim()?.takeIf { it.isNotBlank() }
            ?: fallbackOrder?.id?.trim()?.takeIf { it.isNotBlank() }

        if (targetOrderId.isNullOrBlank()) {
            try {
                val mine = Tasks.await(
                    repoDb.collection("orders")
                        .whereEqualTo("riderId", uid)
                        .limit(5)
                        .get(Source.SERVER)
                )
                targetOrderId = mine.documents.firstOrNull()?.id
            } catch (_: Exception) {
            }
        }

        if (targetOrderId.isNullOrBlank()) {
            return TestOrderReleaseResult(
                success = false,
                orderId = "",
                message = "Enter an Order ID above (no assigned test order found)"
            )
        }

        val orderRef = repoDb.collection("orders").document(targetOrderId)
        return try {
            val snap = Tasks.await(orderRef.get(Source.SERVER))
            if (!snap.exists()) {
                return TestOrderReleaseResult(
                    success = false,
                    orderId = targetOrderId,
                    message = "orders/$targetOrderId does not exist"
                )
            }
            val curRiderId = snap.get("riderId")?.toString()?.trim().orEmpty()
            if (curRiderId.isEmpty()) {
                return TestOrderReleaseResult(
                    success = true,
                    orderId = targetOrderId,
                    message = "orders/$targetOrderId is already unassigned (riderId=null)"
                )
            }
            if (curRiderId != uid) {
                return TestOrderReleaseResult(
                    success = false,
                    orderId = targetOrderId,
                    message = "orders/$targetOrderId is assigned to another rider ($curRiderId)"
                )
            }
            val curStatus = snap.get("status")?.toString()?.trim()
            val restoreStatus = if (curStatus in AcceptOrderRules.EXACT_ACCEPTABLE_STATUSES) {
                curStatus
            } else {
                OrderStepConstants.STATUS_READY
            }
            val err = releaseOrderSync(orderRef, restoreStatus = restoreStatus)
            if (err == null) {
                TestOrderReleaseResult(
                    success = true,
                    orderId = targetOrderId,
                    message = "Released orders/$targetOrderId (riderId=null, rider fields removed, status=$restoreStatus)"
                )
            } else {
                TestOrderReleaseResult(
                    success = false,
                    orderId = targetOrderId,
                    message = "Failed to release orders/$targetOrderId: $err"
                )
            }
        } catch (e: Exception) {
            TestOrderReleaseResult(
                success = false,
                orderId = targetOrderId,
                message = "Failed to release orders/$targetOrderId: ${formatException(unwrapException(e))}"
            )
        }
    }

    private fun releaseOrderSync(
        orderRef: DocumentReference,
        restoreStatus: String?
    ): String? {
        return try {
            val updates = buildTestOrderReleaseUpdates(restoreStatus = restoreStatus)
            Tasks.await(orderRef.update(updates))
            null
        } catch (e: Exception) {
            formatException(unwrapException(e))
        }
    }

    private fun buildFullAcceptUpdatesForBisect(
        uid: String,
        riderSnap: DocumentSnapshot?,
        currentRider: Rider?,
        orderSnap: DocumentSnapshot,
        candidateOrder: Order?
    ): Map<String, Any> {
        val rawService = orderSnap.get("serviceType")?.toString()?.trim().orEmpty()
            .ifBlank { candidateOrder?.serviceType ?: OrderStepConstants.SERVICE_FOOD }
        val serviceType = OrderStepConstants.normalizeOrderServiceKey(rawService)
            .ifBlank { OrderStepConstants.SERVICE_FOOD }
        val existingStatus = orderSnap.get("status")?.toString()?.trim().orEmpty()
            .ifBlank { OrderStepConstants.STATUS_READY }
        val stepForOrder = when (serviceType) {
            OrderStepConstants.SERVICE_TAXI -> OrderStepConstants.STEP_TO_PICKUP
            OrderStepConstants.SERVICE_PARCEL -> OrderStepConstants.STEP_TO_SENDER
            OrderStepConstants.SERVICE_PABILI -> OrderStepConstants.STEP_TO_VENDOR
            else -> OrderStepConstants.STEP_TO_MERCHANT
        }
        val (_, historyStatus) = AcceptOrderRules.resolveAcceptStatusUpdate(
            serviceType = serviceType,
            existingDbStatus = existingStatus
        )
        val historyEntry = StatusHistoryHelper.buildEntry(
            status = historyStatus,
            at = Timestamp.now()
        )
        val riderName = riderSnap?.get("name")?.toString()?.takeIf { it.isNotBlank() }
            ?: currentRider?.name?.takeIf { it.isNotBlank() }
            ?: "Rider"
        val riderPhone = riderSnap?.get("phone")?.toString()
            ?: currentRider?.phone
            ?: ""
        val riderPhotoUrl = riderSnap?.get("photoUrl")?.toString()
            ?: currentRider?.photoUrl
            ?: ""
        val vehMap = riderSnap?.get("vehicle") as? Map<*, *>
        val vehType = vehMap?.get("type")?.toString()?.takeIf { it.isNotBlank() }
            ?: riderSnap?.get("vehicleType")?.toString()?.takeIf { it.isNotBlank() }
            ?: currentRider?.vehicle?.type?.takeIf { it.isNotBlank() }
            ?: OrderStepConstants.VEHICLE_MOTORCYCLE
        val vehPlate = vehMap?.get("plateNumber")?.toString()
            ?: riderSnap?.get("plate")?.toString()
            ?: currentRider?.vehicle?.plateNumber
            ?: ""
        val vehModel = vehMap?.get("model")?.toString()
            ?: riderSnap?.get("vehicleModel")?.toString()
            ?: currentRider?.vehicle?.model
            ?: ""
        val vehColor = vehMap?.get("color")?.toString()
            ?: currentRider?.vehicle?.color
            ?: ""
        val feeEstimate = candidateOrder?.riderFeeEstimate ?: 45.0
        val quoteMap = candidateOrder?.riderQuote?.toFirestoreMap(useServerTimestamp = false) ?: mapOf(
            "pickupKm" to 1.0,
            "pickupFee" to 0.0,
            "deliveryFee" to feeEstimate,
            "batchIndex" to 1,
            "commissionRate" to 0.0,
            "commissionAmount" to 0.0,
            "gross" to feeEstimate,
            "net" to feeEstimate,
            "calculatedAt" to Timestamp.now()
        )
        return AcceptOrderRules.buildAcceptUpdates(
            authUid = uid,
            riderName = riderName,
            riderPhone = riderPhone,
            riderPhotoUrl = riderPhotoUrl,
            riderVehicle = mapOf(
                "type" to vehType,
                "plate" to vehPlate,
                "model" to vehModel,
                "color" to vehColor
            ),
            serviceType = serviceType,
            existingDbStatus = existingStatus,
            stepForOrder = stepForOrder,
            batchId = UUID.randomUUID().toString(),
            batchIndex = 1,
            feeEstimate = feeEstimate,
            riderQuoteMap = quoteMap,
            statusHistoryValue = FieldValue.arrayUnion(historyEntry),
            updatedAtValue = FieldValue.serverTimestamp()
        )
    }

    private fun probeDocRead(
        dbRef: DocumentReference,
        title: String,
        path: String,
        missingIsPass: Boolean = false
    ): BisectStepResult {
        return try {
            val snap = Tasks.await(dbRef.get(Source.SERVER))
            if (snap.exists() || missingIsPass) {
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = title,
                    pathOrQuery = path,
                    status = BisectStepStatus.PASS,
                    detail = if (snap.exists()) "exists=true" else "exists=false (read allowed)"
                )
            } else {
                BisectStepResult(
                    stepNumber = 1,
                    category = "READ_PATH",
                    title = title,
                    pathOrQuery = path,
                    status = BisectStepStatus.DENIED,
                    errorMessage = "Document does not exist at $path"
                )
            }
        } catch (e: Exception) {
            BisectStepResult(
                stepNumber = 1,
                category = "READ_PATH",
                title = title,
                pathOrQuery = path,
                status = BisectStepStatus.DENIED,
                errorMessage = formatException(unwrapException(e))
            )
        }
    }

    private fun probeQuery(
        title: String,
        pathOrQuery: String,
        query: com.google.firebase.firestore.Query
    ): BisectStepResult {
        return try {
            val snaps = Tasks.await(query.get(Source.SERVER))
            BisectStepResult(
                stepNumber = 2,
                category = "QUERY",
                title = title,
                pathOrQuery = pathOrQuery,
                status = BisectStepStatus.PASS,
                detail = "${snaps.size()} doc(s) returned"
            )
        } catch (e: Exception) {
            BisectStepResult(
                stepNumber = 2,
                category = "QUERY",
                title = title,
                pathOrQuery = pathOrQuery,
                status = BisectStepStatus.DENIED,
                errorMessage = formatException(unwrapException(e))
            )
        }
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
