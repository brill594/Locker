package com.brill.locker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.brill.locker.ui.theme.LockerBackground
import com.brill.locker.ui.theme.LockerLightPink
import com.brill.locker.ui.theme.LockerMainPink
import com.brill.locker.ui.theme.LockerTextPrimary
import com.brill.locker.ui.theme.LockerTextSecondary
import com.brill.locker.ui.theme.LockerTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

// 定义主题颜色
val ColorBackground = LockerBackground       // 极淡的樱花粉背景
val ColorMainPink = LockerMainPink           // 主题桃粉色 (标题、按钮)
val ColorLightPink = LockerLightPink         // 浅粉色 (次要按钮)
val ColorTextPrimary = LockerTextPrimary     // 深咖色 (正文文本，比纯黑柔和)
val ColorTextSecondary = LockerTextSecondary // 灰粉色 (次要文本)

class MainActivity : ComponentActivity() {
    private val viewModel: LockViewModel by viewModels()

    private val activityLifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
            viewModel.refreshStatus()
        }
    }

    private val processLifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP && viewModel.isLocked) {
            viewModel.bringAppToFront()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            postTestNotification()
        } else {
            Toast.makeText(this, "未授予通知权限，无法发送测试通知", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )

        lifecycle.addObserver(activityLifecycleObserver)
        ProcessLifecycleOwner.get().lifecycle.addObserver(processLifecycleObserver)

        setContent {
            LockerTheme {
                // Edge-to-edge 粉白背景
                Surface(modifier = Modifier.fillMaxSize(), color = ColorBackground) {
                    AppContent(viewModel)
                }
            }
        }
    }

    internal fun sendTestNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        postTestNotification()
    }

    private fun postTestNotification() {
        val channelId = "test_channel"
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) {
            Toast.makeText(this, "系统已关闭本应用通知权限", Toast.LENGTH_SHORT).show()
            return
        }

        if (nm.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(
                channelId,
                "测试噪音通道",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Debug测试"
                enableVibration(true)
                enableLights(true)
            }
            nm.createNotificationChannel(channel)
        }

        val notification = Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Debug测试")
            .setContentText("这是一条测试通知")
            .setAutoCancel(true)
            .build()

        try {
            nm.notify(999, notification)
        } catch (e: Exception) {
            Toast.makeText(this, "发送测试通知失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycle.removeObserver(activityLifecycleObserver)
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processLifecycleObserver)
    }
}

@Composable
fun AppContent(viewModel: LockViewModel) {
    val isLocked = viewModel.isLocked
    val timeLeftSeconds = viewModel.timeLeftSeconds
    val isAccessibilityReady = viewModel.isAccessibilityReady
    val isShizukuAvailable = viewModel.isShizukuAvailable
    val isShizukuPermissionGranted = viewModel.isShizukuPermissionGranted

    if (viewModel.showDebugDialog) {
        DebugDialog(
            text = viewModel.debugOutput,
            onDismiss = { viewModel.dismissDialog() }
        )
    }

    if (!isLocked) {
        SetupScreen(
            onStart = { minutes -> viewModel.startLock(minutes) },
            isAccessibilityReady = isAccessibilityReady,
            isShizukuAvailable = isShizukuAvailable,
            isShizukuPermissionGranted = isShizukuPermissionGranted,
            onRequestShizukuPermission = { viewModel.requestShizukuPermission() }
        )
    } else {
        LockScreen(
            seconds = timeLeftSeconds,
            isLocked = isLocked,
            onEmergency = { viewModel.unlock() }
        )
    }
}

@Composable
fun DebugDialog(text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        titleContentColor = ColorTextPrimary,
        title = { Text("执行错误") },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = text,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ColorMainPink
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    try {
                        val clipboard =
                            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("Error Log", text)
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                        Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ColorMainPink)
            ) { Text("复制日志", color = Color.White) }
        },
        dismissButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = ColorLightPink)
            ) { Text("关闭", color = Color.White) }
        }
    )
}

@Composable
fun SetupScreen(
    onStart: (Int) -> Unit,
    isAccessibilityReady: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    onRequestShizukuPermission: () -> Unit
) {
    var selectedMinutes by rememberSaveable { mutableIntStateOf(10) }
    val context = LocalContext.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .safeDrawingPadding()
    ) {
        val minViewportHeight = maxHeight
        val isCompactHeight = maxHeight < 520.dp
        val isWideCompact = maxHeight < 460.dp && maxWidth >= 520.dp

        if (isWideCompact) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minViewportHeight)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "LOCKER",
                        color = ColorMainPink,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        lineHeight = 36.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WheelPicker(
                            range = 1..120,
                            initialValue = selectedMinutes,
                            onValueChange = { selectedMinutes = it }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "MIN",
                            color = ColorMainPink,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SetupActionSection(
                        selectedMinutes = selectedMinutes,
                        onStart = onStart,
                        isAccessibilityReady = isAccessibilityReady,
                        isShizukuAvailable = isShizukuAvailable,
                        isShizukuPermissionGranted = isShizukuPermissionGranted,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        context = context,
                        compact = true
                    )
                }
            }
        } else {
            val sectionSpacing = if (isCompactHeight) 24.dp else 60.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minViewportHeight)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "LOCKER",
                    color = ColorMainPink,
                    fontSize = if (isCompactHeight) 32.sp else 40.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    lineHeight = if (isCompactHeight) 36.sp else 45.sp
                )

                Spacer(modifier = Modifier.height(sectionSpacing))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    WheelPicker(
                        range = 1..120,
                        initialValue = selectedMinutes,
                        onValueChange = { selectedMinutes = it }
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "MIN",
                        color = ColorMainPink,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(sectionSpacing))

                SetupActionSection(
                    selectedMinutes = selectedMinutes,
                    onStart = onStart,
                    isAccessibilityReady = isAccessibilityReady,
                    isShizukuAvailable = isShizukuAvailable,
                    isShizukuPermissionGranted = isShizukuPermissionGranted,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    context = context,
                    compact = isCompactHeight
                )
            }
        }
    }
}

@Composable
private fun SetupActionSection(
    selectedMinutes: Int,
    onStart: (Int) -> Unit,
    isAccessibilityReady: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    onRequestShizukuPermission: () -> Unit,
    context: Context,
    compact: Boolean
) {
    Button(
        colors = ButtonDefaults.buttonColors(containerColor = ColorMainPink),
        onClick = { onStart(selectedMinutes) },
        modifier = Modifier
            .height(50.dp)
            .width(150.dp)
    ) {
        Text("START", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }

    Spacer(modifier = Modifier.height(if (compact) 12.dp else 20.dp))

    if (!isShizukuAvailable) {
        Text("Shizuku 未连接", color = ColorTextSecondary, fontSize = 12.sp)
    } else if (!isShizukuPermissionGranted) {
        Button(
            onClick = onRequestShizukuPermission,
            colors = ButtonDefaults.buttonColors(containerColor = ColorLightPink)
        ) {
            Text("授权 Shizuku", fontSize = 12.sp, color = Color.White)
        }
    }

    if (!isAccessibilityReady) {
        Button(
            onClick = {
                try {
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, "无法打开无障碍设置", Toast.LENGTH_SHORT).show()
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = ColorLightPink),
            modifier = Modifier.padding(top = 10.dp)
        ) {
            Text("开启无障碍服务", fontSize = 12.sp, color = Color.White)
        }
    } else {
        Text(
            "已就绪",
            color = ColorMainPink,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
    }

    if (BuildConfig.DEBUG) {
        Spacer(modifier = Modifier.height(if (compact) 12.dp else 20.dp))
        Button(
            onClick = { (context as? MainActivity)?.sendTestNotification() },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF81D4FA))
        ) {
            Text("[DEBUG] 测试通知", color = Color.White)
        }
    }
}

@Composable
fun LockScreen(
    seconds: Long,
    isLocked: Boolean = true,
    onEmergency: () -> Unit
) {
    BackHandler(enabled = isLocked) {}

    val safeSeconds = seconds.coerceAtLeast(0L)
    val mm = (safeSeconds / 60).toString().padStart(2, '0')
    val ss = (safeSeconds % 60).toString().padStart(2, '0')

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .safeDrawingPadding()
    ) {
        val minViewportHeight = maxHeight
        val timerFontSize = when {
            maxWidth < 320.dp || maxHeight < 300.dp -> 48.sp
            maxWidth < 400.dp || maxHeight < 420.dp -> 64.sp
            else -> 80.sp
        }
        val debugSpacing = if (maxHeight < 420.dp) 24.dp else 50.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minViewportHeight)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$mm : $ss",
                color = ColorMainPink,
                fontSize = timerFontSize,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
            Text(
                text = "FOCUS MODE",
                color = ColorTextSecondary,
                fontSize = 16.sp,
                letterSpacing = 4.sp
            )

            if (BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(debugSpacing))
                Button(
                    onClick = onEmergency,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent)
                ) {
                    Text("[DEBUG] Emergency Unlock", color = ColorLightPink, fontSize = 12.sp)
                }

                val context = LocalContext.current
                Button(
                    onClick = { (context as? MainActivity)?.sendTestNotification() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF81D4FA))
                ) {
                    Text("[DEBUG] 测试通知", color = Color.White)
                }
            }
        }
    }
}

@Composable
fun WheelPicker(
    range: IntRange,
    initialValue: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (range.isEmpty()) return

    val itemHeight = 40.dp
    val height = itemHeight * 3 // 120.dp: 3 rows fit cleanly with 40.dp top/bottom contentPadding
    val verticalPadding = (height - itemHeight) / 2
    val itemCount = range.last - range.first + 1
    val coercedInitial = initialValue.coerceIn(range)
    val initialIndex = coercedInitial - range.first

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex,
        initialFirstVisibleItemScrollOffset = 0
    )
    val snapBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Center
    )
    val coroutineScope = rememberCoroutineScope()
    val latestInitialIndex by rememberUpdatedState(initialIndex)
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    val centeredIndex by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                latestInitialIndex
            } else {
                val viewportCenter =
                    (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index ?: latestInitialIndex
            }
        }
    }

    LaunchedEffect(listState, range) {
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { index ->
                val value = (range.first + index).coerceIn(range)
                currentOnValueChange(value)
            }
    }

    Box(
        modifier = modifier
            .height(height)
            .width(80.dp),
        contentAlignment = Alignment.Center
    ) {
        // 滚轮中间的选中条：半透明粉色圆角胶囊
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeight)
                .background(
                    color = ColorMainPink.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(12.dp)
                )
        )
        LazyColumn(
            state = listState,
            flingBehavior = snapBehavior,
            contentPadding = PaddingValues(vertical = verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            items(
                count = itemCount,
                key = { index -> range.first + index }
            ) { index ->
                val value = range.first + index
                val isSelected = index == centeredIndex
                Box(
                    modifier = Modifier
                        .height(itemHeight)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (index != centeredIndex) {
                                coroutineScope.launch {
                                    listState.animateScrollToItem(index)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = value.toString(),
                        color = ColorTextPrimary.copy(alpha = if (isSelected) 1f else 0.42f),
                        fontSize = if (isSelected) 24.sp else 20.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
