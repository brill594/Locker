package com.brill.locker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.brill.locker.ui.theme.LockerBackground
import com.brill.locker.ui.theme.LockerLightPink
import com.brill.locker.ui.theme.LockerMainPink
import com.brill.locker.ui.theme.LockerTextPrimary
import com.brill.locker.ui.theme.LockerTextSecondary
import com.brill.locker.ui.theme.LockerTheme
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.picker.MochiWheelPicker
import ui.feice.mochi.picker.MochiWheelPickerDefaults
import ui.feice.mochi.theme.MochiTheme

// 定义主题颜色
val ColorBackground = LockerBackground       // 极淡的樱花粉背景
val ColorMainPink = LockerMainPink           // 主题桃粉色 (标题、按钮)
val ColorLightPink = LockerLightPink         // 浅粉色 (次要按钮)
val ColorTextPrimary = LockerTextPrimary     // 深咖色 (正文文本，比纯黑柔和)
val ColorTextSecondary = LockerTextSecondary // 灰粉色 (次要文本)

internal val MINUTE_RANGE: IntRange = 1..120
internal const val DEFAULT_MINUTES: Int = 10
private val MINUTE_ITEMS = MINUTE_RANGE.map(Int::toString).toImmutableList()

internal fun minutesToWheelIndex(minutes: Int, range: IntRange = MINUTE_RANGE): Int =
    minutes.coerceIn(range) - range.first

internal fun wheelIndexToMinutes(index: Int, range: IntRange = MINUTE_RANGE): Int =
    (range.first + index).coerceIn(range)

internal fun formatCountdown(seconds: Long): String {
    val safeSeconds = seconds.coerceAtLeast(0L)
    val mm = (safeSeconds / 60).toString().padStart(2, '0')
    val ss = (safeSeconds % 60).toString().padStart(2, '0')
    return "$mm : $ss"
}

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
                MochiSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape,
                    color = ColorBackground,
                    contentColor = ColorTextPrimary,
                ) {
                    AppContent(viewModel)
                }
            }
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

    if (!isLocked) {
        SetupScreen(
            onStart = { minutes -> viewModel.startLock(minutes) },
            isAccessibilityReady = viewModel.isAccessibilityReady,
            isDndPermissionGranted = viewModel.isDndPermissionGranted,
            isShizukuAvailable = viewModel.isShizukuAvailable,
            isShizukuPermissionGranted = viewModel.isShizukuPermissionGranted,
            isShizukuStrictEnabled = viewModel.isShizukuStrictEnabled,
            effectiveMode = viewModel.effectiveMode,
            onRequestShizukuPermission = { viewModel.requestShizukuPermission() },
            onToggleShizukuStrict = { enabled -> viewModel.setShizukuStrictEnabled(enabled) },
        )
    } else {
        LockScreen(
            seconds = viewModel.timeLeftSeconds,
            activeLockMode = viewModel.activeLockMode,
            isLocked = isLocked,
        )
    }
}

@Composable
fun SetupScreen(
    onStart: (Int) -> Unit,
    isAccessibilityReady: Boolean,
    isDndPermissionGranted: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    isShizukuStrictEnabled: Boolean,
    effectiveMode: LockMode,
    onRequestShizukuPermission: () -> Unit,
    onToggleShizukuStrict: (Boolean) -> Unit,
) {
    var selectedMinutes by rememberSaveable { mutableIntStateOf(DEFAULT_MINUTES) }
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "LOCKER",
                        color = ColorMainPink,
                        style = MochiTheme.textStyles.largeTitle.copy(
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            lineHeight = 36.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    MinutesWheelPicker(
                        selectedMinutes = selectedMinutes,
                        onMinutesChange = { selectedMinutes = it },
                        compact = true,
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SetupActionSection(
                        selectedMinutes = selectedMinutes,
                        onStart = onStart,
                        isAccessibilityReady = isAccessibilityReady,
                        isDndPermissionGranted = isDndPermissionGranted,
                        isShizukuAvailable = isShizukuAvailable,
                        isShizukuPermissionGranted = isShizukuPermissionGranted,
                        isShizukuStrictEnabled = isShizukuStrictEnabled,
                        effectiveMode = effectiveMode,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onToggleShizukuStrict = onToggleShizukuStrict,
                        context = context,
                        compact = true,
                    )
                }
            }
        } else {
            val sectionSpacing = if (isCompactHeight) 24.dp else 48.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minViewportHeight)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "LOCKER",
                    color = ColorMainPink,
                    style = MochiTheme.textStyles.largeTitle.copy(
                        fontSize = if (isCompactHeight) 32.sp else 40.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        lineHeight = if (isCompactHeight) 36.sp else 45.sp,
                    ),
                )

                Spacer(modifier = Modifier.height(sectionSpacing))

                MinutesWheelPicker(
                    selectedMinutes = selectedMinutes,
                    onMinutesChange = { selectedMinutes = it },
                    compact = isCompactHeight,
                )

                Spacer(modifier = Modifier.height(sectionSpacing))

                SetupActionSection(
                    selectedMinutes = selectedMinutes,
                    onStart = onStart,
                    isAccessibilityReady = isAccessibilityReady,
                    isDndPermissionGranted = isDndPermissionGranted,
                    isShizukuAvailable = isShizukuAvailable,
                    isShizukuPermissionGranted = isShizukuPermissionGranted,
                    isShizukuStrictEnabled = isShizukuStrictEnabled,
                    effectiveMode = effectiveMode,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    onToggleShizukuStrict = onToggleShizukuStrict,
                    context = context,
                    compact = isCompactHeight,
                )
            }
        }
    }
}

@Composable
private fun MinutesWheelPicker(
    selectedMinutes: Int,
    onMinutesChange: (Int) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val selectedIndex = minutesToWheelIndex(selectedMinutes)
    val pickerColors = MochiWheelPickerDefaults.colors(
        content = ColorTextPrimary,
        disabledContent = ColorTextSecondary.copy(alpha = 0.4f),
        selection = ColorMainPink.copy(alpha = 0.18f),
    )
    val pickerTextStyle = remember {
        TextStyle(
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
        )
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MochiWheelPicker(
            items = MINUTE_ITEMS,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = { index ->
                onMinutesChange(wheelIndexToMinutes(index))
            },
            modifier = Modifier.width(112.dp),
            cyclic = false,
            visibleCount = if (compact) 3 else MochiWheelPickerDefaults.VisibleCount,
            itemHeight = 40.dp,
            alignment = Alignment.CenterHorizontally,
            colors = pickerColors,
            textStyle = pickerTextStyle,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "MIN",
            color = ColorMainPink,
            style = MochiTheme.textStyles.titleLarge.copy(
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}

@Composable
private fun SetupActionSection(
    selectedMinutes: Int,
    onStart: (Int) -> Unit,
    isAccessibilityReady: Boolean,
    isDndPermissionGranted: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    isShizukuStrictEnabled: Boolean,
    effectiveMode: LockMode,
    onRequestShizukuPermission: () -> Unit,
    onToggleShizukuStrict: (Boolean) -> Unit,
    context: Context,
    compact: Boolean,
) {
    val primaryButtonColors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
        container = ColorMainPink,
        content = Color.White,
    )
    val attentionTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorLightPink,
        content = Color.White,
    )
    val subtleTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.14f),
        content = ColorTextPrimary,
    )
    val subtleToggleColors = MochiButtonDefaults.colors(MochiButtonStyle.Text).copy(
        content = if (isShizukuStrictEnabled) ColorMainPink else ColorTextSecondary,
    )

    MochiButton(
        onClick = { onStart(selectedMinutes) },
        style = MochiButtonStyle.Filled,
        colors = primaryButtonColors,
        minHeight = 52.dp,
        behavior = MochiButtonDefaults.heroBehavior(),
        modifier = Modifier.widthIn(min = 160.dp),
    ) {
        Text(
            text = "START",
            style = MochiTheme.textStyles.titleMedium.copy(
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            ),
        )
    }

    Spacer(modifier = Modifier.height(if (compact) 12.dp else 20.dp))

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
    ) {
        if (!isAccessibilityReady) {
            MochiButton(
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开无障碍设置", Toast.LENGTH_SHORT).show()
                    }
                },
                style = MochiButtonStyle.Tonal,
                colors = attentionTonalColors,
                minHeight = 40.dp,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "开启无障碍服务",
                    style = MochiTheme.textStyles.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
            Text(
                text = "只需开启无障碍即可专注（重启后自动生效）",
                color = ColorTextSecondary,
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                ),
            )
        } else {
            val statusText = when (effectiveMode) {
                LockMode.SHIZUKU_STRICT -> "Shizuku 强力模式 · 已就绪"
                LockMode.ACCESSIBILITY -> "纯无障碍模式 · 已就绪"
            }
            Text(
                text = statusText,
                color = ColorMainPink,
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
            )
        }

        if (!isDndPermissionGranted) {
            MochiButton(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        )
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开勿扰权限设置", Toast.LENGTH_SHORT).show()
                    }
                },
                style = MochiButtonStyle.Tonal,
                colors = subtleTonalColors,
                minHeight = 38.dp,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "开启勿扰静音（可选）",
                    style = MochiTheme.textStyles.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }
        }

        if (isShizukuAvailable) {
            if (!isShizukuPermissionGranted) {
                MochiButton(
                    onClick = onRequestShizukuPermission,
                    style = MochiButtonStyle.Tonal,
                    colors = subtleTonalColors,
                    minHeight = 38.dp,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "授权 Shizuku（强力模式）",
                        style = MochiTheme.textStyles.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            } else {
                MochiButton(
                    onClick = { onToggleShizukuStrict(!isShizukuStrictEnabled) },
                    style = MochiButtonStyle.Text,
                    colors = subtleToggleColors,
                    minHeight = 34.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (isShizukuStrictEnabled) {
                            "Shizuku 强力模式：开"
                        } else {
                            "Shizuku 强力模式：关"
                        },
                        style = MochiTheme.textStyles.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
fun LockScreen(
    seconds: Long,
    activeLockMode: LockMode,
    isLocked: Boolean = true,
) {
    BackHandler(enabled = isLocked) {}

    val safeSeconds = seconds.coerceAtLeast(0L)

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

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minViewportHeight)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MochiCounterText(
                value = safeSeconds,
                color = ColorMainPink,
                style = MochiTheme.textStyles.displayLarge.copy(
                    fontSize = timerFontSize,
                    lineHeight = timerFontSize * 1.15f,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
                format = ::formatCountdown,
            )
            Text(
                text = "FOCUS MODE",
                color = ColorTextSecondary,
                style = MochiTheme.textStyles.bodyLarge.copy(
                    fontSize = 16.sp,
                    letterSpacing = 4.sp,
                ),
            )
            Text(
                text = when (activeLockMode) {
                    LockMode.SHIZUKU_STRICT -> "Shizuku 强力模式"
                    LockMode.ACCESSIBILITY -> "纯无障碍模式"
                },
                color = ColorTextSecondary.copy(alpha = 0.7f),
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
