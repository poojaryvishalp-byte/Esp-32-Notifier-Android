package com.example

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Shared flow to track logs/payloads visually inside the UI
object DiagnosticTracker {
    private val _lastPayload = MutableStateFlow<String?>(null)
    val lastPayload: StateFlow<String?> = _lastPayload.asStateFlow()

    fun updatePayload(payload: String) {
        _lastPayload.value = payload
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize BLE manager
        BleManager.initialize(applicationContext)

        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize()
                ) { innerPadding ->
                    ESP32NotifierScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _notificationAccessGranted = MutableStateFlow(false)
    val notificationAccessGranted: StateFlow<Boolean> =
        _notificationAccessGranted.asStateFlow()

    private val _bluetoothPermissionGranted = MutableStateFlow(false)
    val bluetoothPermissionGranted: StateFlow<Boolean> =
        _bluetoothPermissionGranted.asStateFlow()

    val isConnected: StateFlow<Boolean> = BleManager.isConnected
    val lastPayload: StateFlow<String?> = DiagnosticTracker.lastPayload

    fun refreshStatuses() {
        val context = getApplication<Application>()

        val hasNotificationAccess = checkNotificationAccess(context)
        val hasBluetoothPerm = checkBluetoothPermission(context)

        _notificationAccessGranted.value = hasNotificationAccess
        _bluetoothPermissionGranted.value = hasBluetoothPerm

        // Start background BLE connection service
        if (hasBluetoothPerm) {
            try {
                val serviceIntent = Intent(
                    context,
                    BleConnectionService::class.java
                )

                ContextCompat.startForegroundService(
                    context,
                    serviceIntent
                )

            } catch (e: Exception) {
                android.util.Log.e(
                    "MainViewModel",
                    "Unable to start BLE background service",
                    e
                )
            }
        }
    }
}

@Composable
fun ESP32NotifierScreen(
    modifier: Modifier = Modifier,
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val notificationAccessGranted by viewModel.notificationAccessGranted.collectAsStateWithLifecycle()
    val bluetoothPermissionGranted by viewModel.bluetoothPermissionGranted.collectAsStateWithLifecycle()
    val isConnected by viewModel.isConnected.collectAsStateWithLifecycle()
    val lastPayload by viewModel.lastPayload.collectAsStateWithLifecycle()
    val bikeConnected by BleManager.bikeConnected.collectAsStateWithLifecycle()
    val dockConnected by BleManager.dockConnected.collectAsStateWithLifecycle()

    // Handle Bluetooth Permission Request Result
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.refreshStatuses()
    }

    // Refresh statuses when app returns to foreground.
    // The background service handles BLE connection monitoring.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshStatuses()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        HeaderSection(isConnected = isConnected)
        Text("Bike display: " + if (bikeConnected) "Connected" else "Disconnected")
        Text("Desk dock: " + if (dockConnected) "Connected" else "Disconnected")

        StatusPanel(
            notificationAccessGranted = notificationAccessGranted,
            bluetoothPermissionGranted = bluetoothPermissionGranted,
            isConnected = isConnected
        )

        ActionsPanel(
            notificationAccessGranted = notificationAccessGranted,
            bluetoothPermissionGranted = bluetoothPermissionGranted,
            onOpenSettings = {
                try {
                    context.startActivity(
                        Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    )
                } catch (e: Exception) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            },
            onRequestBluetooth = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    bluetoothPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.BLUETOOTH_SCAN,
                            Manifest.permission.BLUETOOTH_CONNECT
                        )
                    )
                } else {
                    bluetoothPermissionLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                    )
                }
            },
            onTestNotification = {
                val payload =
                    "{\"a\":\"com.example.test\",\"t\":\"ESP32 Test\",\"m\":\"Phone notification bridge is working\",\"s\":7}"

                DiagnosticTracker.updatePayload(payload)
                BleManager.sendNotification(payload)
            }
        )

        ActiveConsoleLogSection(lastPayload = lastPayload)

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun HeaderSection(isConnected: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isConnected) Icons.Default.Check else Icons.Default.Refresh,
                contentDescription = "Connection symbol logo icon",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(24.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "ESP32 Notifier",
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = if (isConnected) "BLE Bridge Active" else "BLE Bridge Idle",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun StatusPanel(
    notificationAccessGranted: Boolean,
    bluetoothPermissionGranted: Boolean,
    isConnected: Boolean
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("status_panel"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            StatusRow(
                title = "Notification Access",
                subtitle = if (notificationAccessGranted) "Service operational" else "Needs authorization",
                isOk = notificationAccessGranted,
                testTag = "status_row_notification_access"
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
            )

            StatusRow(
                title = "Bluetooth Authorization",
                subtitle = if (bluetoothPermissionGranted) "Scan & connection enabled" else "Permissions required",
                isOk = bluetoothPermissionGranted,
                testTag = "status_row_bluetooth_permission"
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
            )

            StatusRow(
                title = "ESP32 BLE Connection",
                subtitle = if (isConnected) "At least one ESP32 connected" else "Searching or idle background service",
                isOk = isConnected,
                testTag = "status_row_esp32_connection"
            )
        }
    }
}

@Composable
fun StatusRow(
    title: String,
    subtitle: String,
    isOk: Boolean,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF2D2F33))
            ) {
                Icon(
                    imageVector = if (title.contains("Access")) {
                        Icons.Default.Notifications
                    } else if (title.contains("Bluetooth") || title.contains("Authorization")) {
                        Icons.Default.Share
                    } else {
                        Icons.Default.LocationOn
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column {
                Text(
                    text = if (title.contains("Access")) "SERVICE STATUS"
                    else if (title.contains("Bluetooth") || title.contains("Authorization")) "SYSTEM PERMISSION"
                    else "BLE PERIPHERAL",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        val badgeBg = if (isOk) Color(0xFF1A3D1A) else Color(0xFF3B1F1F)
        val badgeText = if (isOk) Color(0xFFB4E2B4) else Color(0xFFF2B8B8)

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(badgeBg)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (isOk) "GRANTED" else "PENDING",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = badgeText
            )
        }
    }
}

@Composable
fun ActionsPanel(
    notificationAccessGranted: Boolean,
    bluetoothPermissionGranted: Boolean,
    onOpenSettings: () -> Unit,
    onRequestBluetooth: () -> Unit,
    onTestNotification: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("actions_panel"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!bluetoothPermissionGranted) {
            Button(
                onClick = onRequestBluetooth,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("grant_bluetooth_permission_button"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "GRANT BLUETOOTH PERMISSION",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            OutlinedButton(
                onClick = { },
                enabled = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("bluetooth_authorized_button_disabled"),
                shape = CircleShape,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "BLUETOOTH FULLY AUTHORIZED",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Button(
            onClick = onTestNotification,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .testTag("send_test_notification_button"),
            shape = CircleShape
        ) {
            Icon(
                imageVector = Icons.Default.Send,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "SEND TEST TO ESP32",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }

        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .testTag("open_notification_access_button"),
            shape = CircleShape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (notificationAccessGranted) "SYSTEM ACCESS ACTIVE"
                else "OPEN NOTIFICATION SETTINGS",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun ActiveConsoleLogSection(lastPayload: String?) {
    val outlineColor = MaterialTheme.colorScheme.outline

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("console_card")
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
            .drawBehind {
                val strokeWidth = 1.dp.toPx()
                val pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f), 0f)

                drawRoundRect(
                    color = outlineColor,
                    style = Stroke(width = strokeWidth, pathEffect = pathEffect),
                    cornerRadius = CornerRadius(16.dp.toPx())
                )
            }
            .padding(20.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "RECENT TRAFFIC LOG",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (lastPayload != null) Color(0xFF34D399)
                            else Color(0xFFD0BCFF).copy(alpha = 0.3f)
                        )
                )
            }

            AnimatedContent(
                targetState = lastPayload,
                transitionSpec = {
                    slideInVertically { height -> height } + fadeIn() togetherWith
                        slideOutVertically { height -> -height } + fadeOut()
                },
                label = "console_text"
            ) { targetPayload ->
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (targetPayload != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "[TX]",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFB4E2B4),
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = targetPayload,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "[TX]",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFB4E2B4).copy(alpha = 0.6f)
                                )
                                Text(
                                    text = "{\"a\":\"com.whatsapp\",\"t\":\"Anna\",\"m\":\"See you...\"}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "[TX]",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFB4E2B4).copy(alpha = 0.6f)
                                )
                                Text(
                                    text = "{\"a\":\"com.google.android.gm\",\"t\":\"Meeting\",\"m\":\"10AM Room...\"}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                )
                            }
                        }
                    }

                    Text(
                        text = "_ awaiting next trigger",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

// System Checker Helpers
private fun checkNotificationAccess(context: Context): Boolean {
    val pkgName = context.packageName
    val flat = Settings.Secure.getString(
        context.contentResolver,
        "enabled_notification_listeners"
    )

    if (!flat.isNullOrEmpty()) {
        val names = flat.split(":")

        for (name in names) {
            val cn = ComponentName.unflattenFromString(name)

            if (cn != null && cn.packageName == pkgName) {
                return true
            }
        }
    }

    return false
}

private fun checkBluetoothPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }
}
