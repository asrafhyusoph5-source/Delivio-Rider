package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.filled.LockOpen
import com.example.data.firebase.AcceptBisectReport
import com.example.data.firebase.AcceptBisectRunner
import com.example.data.firebase.BisectStepResult
import com.example.data.firebase.BisectStepStatus
import com.example.data.firebase.ConnectionCheckResult
import com.example.data.firebase.ConnectionCheckStatus
import com.example.data.firebase.ConnectionSelfTestReport
import com.example.ui.theme.DelivioGreen
import com.example.ui.theme.DelivioRed
import com.example.viewmodel.RiderViewModel

@Composable
fun ConnectionTestScreen(
    viewModel: RiderViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val report by viewModel.connectionTestReport.collectAsState()
    val isRunning by viewModel.isConnectionTestRunning.collectAsState()
    val bisectReport by viewModel.acceptBisectReport.collectAsState()
    val isBisectRunning by viewModel.isAcceptBisectRunning.collectAsState()
    val isReleasingTestOrder by viewModel.isReleasingTestOrder.collectAsState()
    val releaseTestOrderMessage by viewModel.releaseTestOrderMessage.collectAsState()
    val incomingBundle by viewModel.incomingOfferBundle.collectAsState()
    val incomingOffer by viewModel.incomingOffer.collectAsState()
    val activeOrders by viewModel.activeOrders.collectAsState()

    val defaultOrderId = remember(incomingBundle, incomingOffer, activeOrders) {
        incomingBundle?.orders?.firstOrNull()?.id
            ?: incomingOffer?.id
            ?: activeOrders.firstOrNull()?.id
            ?: ""
    }
    var orderIdInput by remember(defaultOrderId) { mutableStateOf(defaultOrderId) }

    LaunchedEffect(Unit) {
        viewModel.runConnectionSelfTest(orderIdInput.ifBlank { null })
    }

    ConnectionTestContent(
        report = report,
        isRunning = isRunning,
        orderIdInput = orderIdInput,
        onOrderIdChange = { orderIdInput = it },
        onRunTest = { viewModel.runConnectionSelfTest(orderIdInput.ifBlank { null }) },
        onCopyReport = { currentReport ->
            val text = AcceptBisectRunner.buildCombinedShareableText(currentReport, bisectReport)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(
                ClipData.newPlainText("Connection Self-Test & Accept Bisect", text)
            )
            Toast.makeText(context, "Test & bisect report copied", Toast.LENGTH_SHORT).show()
        },
        onBack = onBack,
        bisectReport = bisectReport,
        isBisectRunning = isBisectRunning,
        isReleasingTestOrder = isReleasingTestOrder,
        releaseTestOrderMessage = releaseTestOrderMessage,
        onRunBisect = { viewModel.runAcceptBisect(orderIdInput.ifBlank { null }) },
        onReleaseTestOrder = { viewModel.releaseTestOrder(orderIdInput.ifBlank { null }) },
        onCopyAll = { currentReport, currentBisect ->
            val text = AcceptBisectRunner.buildCombinedShareableText(currentReport, currentBisect)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(
                ClipData.newPlainText("Connection Self-Test & Accept Bisect", text)
            )
            Toast.makeText(context, "Test & bisect report copied", Toast.LENGTH_SHORT).show()
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionTestContent(
    report: ConnectionSelfTestReport?,
    isRunning: Boolean,
    orderIdInput: String,
    onOrderIdChange: (String) -> Unit,
    onRunTest: () -> Unit,
    onCopyReport: (ConnectionSelfTestReport) -> Unit,
    onBack: () -> Unit,
    bisectReport: AcceptBisectReport? = null,
    isBisectRunning: Boolean = false,
    isReleasingTestOrder: Boolean = false,
    releaseTestOrderMessage: String? = null,
    onRunBisect: () -> Unit = {},
    onReleaseTestOrder: () -> Unit = {},
    onCopyAll: ((ConnectionSelfTestReport?, AcceptBisectReport?) -> Unit)? = null
) {
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Connection test", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("connection_test_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        modifier = Modifier.testTag("connection_test_screen")
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .testTag("connection_test_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Firebase Auth, App & Firestore Self-Test",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Verifies default FirebaseApp, Auth user/token, App Check token, server read on orders/{id}, harmless update riders/{myUid}.lastSeenAt, and exact order claim fields.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = orderIdInput,
                            onValueChange = onOrderIdChange,
                            label = { Text("Offer / Order ID (optional override)") },
                            placeholder = { Text("Auto-selects Ready unassigned order if empty") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("connection_test_order_id_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onRunTest,
                                enabled = !isRunning,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("run_connection_test_button")
                            ) {
                                if (isRunning) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Running...", fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Run test", fontWeight = FontWeight.Bold)
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    if (onCopyAll != null) {
                                        onCopyAll(report, bisectReport)
                                    } else if (report != null) {
                                        onCopyReport(report)
                                    } else if (bisectReport != null) {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            ClipData.newPlainText("Accept Bisect", bisectReport.toShareableText())
                                        )
                                        Toast.makeText(context, "Bisect report copied", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = (report != null || bisectReport != null) && !isRunning && !isBisectRunning,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("copy_connection_test_button")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy report", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy")
                            }
                        }
                    }
                }
            }

            item {
                AcceptBisectSectionCard(
                    bisectReport = bisectReport,
                    isBisectRunning = isBisectRunning,
                    isReleasingTestOrder = isReleasingTestOrder,
                    releaseTestOrderMessage = releaseTestOrderMessage,
                    onRunBisect = onRunBisect,
                    onReleaseTestOrder = onReleaseTestOrder
                )
            }

            if (report != null) {
                item {
                    ConnectionFactsCard(facts = report.toConnectionFactsLines())
                }

                item {
                    SummaryMetadataCard(report = report)
                }

                items(report.checks, key = { it.key }) { check ->
                    ConnectionCheckCard(check = check)
                }

                item {
                    ExactUpdatedFieldsCard(fields = report.exactUpdatedFields)
                }
            }
        }
    }
}

@Composable
private fun ConnectionFactsCard(facts: List<String>) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_facts_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Connection Facts",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.primary
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                facts.forEach { line ->
                    Text(
                        text = "• $line",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryMetadataCard(report: ConnectionSelfTestReport) {
    val badgeColor = if (report.allRequiredPassed) DelivioGreen else DelivioRed
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_test_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Environment Summary", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = if (report.allRequiredPassed) "PASS" else "FAIL",
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            MetaRow("FirebaseApp name", report.appName.ifBlank { "(unknown)" })
            MetaRow("Project ID", report.projectId.ifBlank { "(unknown)" })
            MetaRow("Application ID", report.applicationId.ifBlank { "(unknown)" })
            MetaRow("Firestore databaseId", report.databaseId.ifBlank { "(unknown)" })
            MetaRow("Auth UID", report.authUid ?: "null")
            MetaRow("ID token obtained", report.tokenObtained.toString())
            MetaRow(
                "App Check token",
                when (report.appCheckTokenObtained) {
                    true -> "obtained"
                    false -> "not obtained"
                    null -> "not checked"
                }
            )
            MetaRow("Tested Order ID", report.testedOrderId ?: "(none)")
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ConnectionCheckCard(check: ConnectionCheckResult) {
    val (statusColor, statusIcon) = when (check.status) {
        ConnectionCheckStatus.PASS -> DelivioGreen to Icons.Default.CheckCircle
        ConnectionCheckStatus.FAIL -> DelivioRed to Icons.Default.Error
        ConnectionCheckStatus.INFO -> MaterialTheme.colorScheme.primary to Icons.Default.Info
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_check_${check.key}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = check.status.name,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = check.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                Surface(
                    color = statusColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = check.status.name,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            Text(
                text = check.summary,
                fontSize = 12.sp,
                color = if (check.status == ConnectionCheckStatus.FAIL) DelivioRed else MaterialTheme.colorScheme.onSurface
            )

            if (check.details.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    check.details.forEach { line ->
                        Text(
                            text = line,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExactUpdatedFieldsCard(fields: List<Pair<String, String>>) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_exact_fields_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Exact Order Claim Updated-Fields List",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Text(
                text = "No dry-run write was executed on orders/{id}. Exact fields written during accept:",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                fields.forEach { (key, desc) ->
                    Text(
                        text = "• $key: $desc",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.Unspecified
                    )
                }
            }
        }
    }
}

@Composable
private fun AcceptBisectSectionCard(
    bisectReport: AcceptBisectReport?,
    isBisectRunning: Boolean,
    isReleasingTestOrder: Boolean,
    releaseTestOrderMessage: String?,
    onRunBisect: () -> Unit,
    onReleaseTestOrder: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("accept_bisect_section")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Accept bisect",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            Text(
                text = "Tests every read, query, plain order update (minimal & full), single-doc transaction, and post-accept write on a Ready unassigned order, then releases it.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRunBisect,
                    enabled = !isBisectRunning && !isReleasingTestOrder,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("run_accept_bisect_button")
                ) {
                    if (isBisectRunning) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Bisecting...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run bisect", fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onReleaseTestOrder,
                    enabled = !isReleasingTestOrder && !isBisectRunning,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("release_test_order_button")
                ) {
                    if (isReleasingTestOrder) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Releasing...", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    } else {
                        Icon(Icons.Default.LockOpen, contentDescription = "Release test order", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Release test order", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
            }

            if (!releaseTestOrderMessage.isNullOrBlank()) {
                val isReleaseSuccess = releaseTestOrderMessage.startsWith("Released ") ||
                    releaseTestOrderMessage.contains("already unassigned", ignoreCase = true)
                val bannerColor = if (isReleaseSuccess) DelivioGreen else DelivioRed
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = bannerColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("release_test_order_status")
                ) {
                    Text(
                        text = releaseTestOrderMessage,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = bannerColor,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (bisectReport != null) {
                val firstDenied = bisectReport.firstDeniedStep
                val topColor = if (firstDenied != null) DelivioRed else DelivioGreen
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = topColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, topColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("accept_bisect_first_denied_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (firstDenied != null) {
                                "FIRST DENIED: Step ${firstDenied.stepNumber} — ${firstDenied.title}"
                            } else {
                                "ALL EXECUTED BISECT STEPS PASSED"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = topColor
                        )
                        if (firstDenied != null) {
                            Text(
                                text = "Path/Query: ${firstDenied.pathOrQuery}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (firstDenied.errorMessage.isNotBlank()) {
                                Text(
                                    text = "Error: ${firstDenied.errorMessage}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = DelivioRed
                                )
                            }
                        } else {
                            Text(
                                text = "Test Order: ${bisectReport.testOrderId ?: "(none)"} • Auth UID: ${bisectReport.authUid ?: "NULL"}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (bisectReport.orderDiscoveryNote.isNotBlank() || bisectReport.releaseAfterTestNote.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (bisectReport.orderDiscoveryNote.isNotBlank()) {
                            Text(
                                text = "Order: ${bisectReport.orderDiscoveryNote} (status=${bisectReport.originalOrderStatus ?: "unknown"})",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (bisectReport.releaseAfterTestNote.isNotBlank()) {
                            Text(
                                text = "Release: ${bisectReport.releaseAfterTestNote}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Text(
                    text = "Accept reads these paths",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("accept_bisect_reads_header")
                )
                bisectReport.readPaths.forEachIndexed { idx, step ->
                    BisectStepRow(step = step, tag = "bisect_read_$idx")
                }

                Text(
                    text = "2. Queries",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("accept_bisect_queries_header")
                )
                bisectReport.queryChecks.forEachIndexed { idx, step ->
                    BisectStepRow(step = step, tag = "bisect_query_$idx")
                }

                Text(
                    text = "3–6. Writes & Transaction",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("accept_bisect_writes_header")
                )
                bisectReport.writeSteps.forEachIndexed { idx, step ->
                    BisectStepRow(step = step, tag = "bisect_write_$idx")
                }
            }
        }
    }
}

@Composable
private fun BisectStepRow(step: BisectStepResult, tag: String) {
    val badgeColor = when (step.status) {
        BisectStepStatus.PASS -> DelivioGreen
        BisectStepStatus.DENIED -> DelivioRed
        BisectStepStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = badgeColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Step ${step.stepNumber}: ${step.title}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = step.status.name,
                        color = badgeColor,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = step.pathOrQuery,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (step.detail.isNotBlank()) {
                Text(
                    text = step.detail,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (step.errorMessage.isNotBlank()) {
                Text(
                    text = "Error: ${step.errorMessage}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = DelivioRed
                )
            }
        }
    }
}
