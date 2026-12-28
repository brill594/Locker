package com.brill.locker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.feice.mochi.anim.MochiMotionTokens
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.basic.Text
import ui.feice.mochi.theme.MochiTheme

internal const val OOBE_STEP_WELCOME = 0
internal const val OOBE_STEP_ACCESSIBILITY = 1
internal const val OOBE_STEP_OPTIONAL = 2
internal const val OOBE_STEP_COUNT = 3

internal enum class AppDestination {
    LOCK,
    OOBE,
    SETUP,
}

internal fun resolveAppDestination(
    isLocked: Boolean,
    isOobeCompleted: Boolean,
): AppDestination = when {
    isLocked -> AppDestination.LOCK
    !isOobeCompleted -> AppDestination.OOBE
    else -> AppDestination.SETUP
}

internal fun clampOobeStep(step: Int): Int = step.coerceIn(0, OOBE_STEP_COUNT - 1)

internal fun nextOobeStep(currentStep: Int): Int = clampOobeStep(currentStep + 1)

internal fun previousOobeStep(currentStep: Int): Int = clampOobeStep(currentStep - 1)

internal fun isLastOobeStep(step: Int): Boolean = clampOobeStep(step) == OOBE_STEP_COUNT - 1

internal fun openAccessibilitySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    } catch (_: Exception) {
        Toast.makeText(context, "无法打开无障碍设置", Toast.LENGTH_SHORT).show()
    }
}

private fun openAppDetailsSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "无法打开应用详情", Toast.LENGTH_SHORT).show()
    }
}

private fun openDndPolicySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    } catch (_: Exception) {
        Toast.makeText(context, "无法打开勿扰权限设置", Toast.LENGTH_SHORT).show()
    }
}

private val CardShape = RoundedCornerShape(20.dp)
private val HelperCardShape = RoundedCornerShape(16.dp)
private val SoftCardSurfaceColor = Color(0xFFFFF7FA)

@Composable
fun OobeScreen(
    isAccessibilityReady: Boolean,
    isDndPermissionGranted: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    isShizukuStrictEnabled: Boolean,
    onRequestShizukuPermission: () -> Unit,
    onToggleShizukuStrict: (Boolean) -> Unit,
    onComplete: () -> Unit,
) {
    var currentStep by rememberSaveable { mutableIntStateOf(OOBE_STEP_WELCOME) }
    val safeStep = clampOobeStep(currentStep)
    val context = LocalContext.current

    BackHandler(enabled = safeStep > OOBE_STEP_WELCOME) {
        currentStep = previousOobeStep(safeStep)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .safeDrawingPadding()
    ) {
        val minViewportHeight = maxHeight
        val isCompactHeight = maxHeight < 520.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minViewportHeight)
                .padding(horizontal = 24.dp, vertical = if (isCompactHeight) 14.dp else 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OobeStepIndicator(
                currentStep = safeStep,
                totalSteps = OOBE_STEP_COUNT,
                modifier = Modifier.padding(top = if (isCompactHeight) 2.dp else 8.dp),
            )

            AnimatedContent(
                targetState = safeStep,
                transitionSpec = {
                    val forward = targetState >= initialState
                    val slideIn = slideInHorizontally { fullWidth ->
                        if (forward) fullWidth / 4 else -fullWidth / 4
                    } + fadeIn(animationSpec = MochiMotionTokens.Fade)
                    val slideOut = slideOutHorizontally { fullWidth ->
                        if (forward) -fullWidth / 4 else fullWidth / 4
                    } + fadeOut(animationSpec = MochiMotionTokens.FadeOut)
                    slideIn togetherWith slideOut
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 440.dp)
                    .padding(vertical = if (isCompactHeight) 16.dp else 24.dp),
                label = "oobe_step_content",
            ) { step ->
                when (step) {
                    OOBE_STEP_WELCOME -> WelcomeStepContent(compact = isCompactHeight)
                    OOBE_STEP_ACCESSIBILITY -> AccessibilityStepContent(
                        isAccessibilityReady = isAccessibilityReady,
                        onOpenAccessibilitySettings = { openAccessibilitySettings(context) },
                        onOpenAppDetails = { openAppDetailsSettings(context) },
                    )
                    else -> OptionalPermissionsStepContent(
                        isDndPermissionGranted = isDndPermissionGranted,
                        isShizukuAvailable = isShizukuAvailable,
                        isShizukuPermissionGranted = isShizukuPermissionGranted,
                        isShizukuStrictEnabled = isShizukuStrictEnabled,
                        onOpenDndSettings = { openDndPolicySettings(context) },
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onToggleShizukuStrict = onToggleShizukuStrict,
                    )
                }
            }

            OobeBottomNavigation(
                currentStep = safeStep,
                isAccessibilityReady = isAccessibilityReady,
                onPrevious = { currentStep = previousOobeStep(safeStep) },
                onNext = { currentStep = nextOobeStep(safeStep) },
                onComplete = onComplete,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 440.dp)
                    .padding(bottom = if (isCompactHeight) 4.dp else 8.dp),
            )
        }
    }
}

@Composable
private fun OobeStepIndicator(
    currentStep: Int,
    totalSteps: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until totalSteps) {
            val isCurrent = index == currentStep
            val isCompleted = index < currentStep
            val pillWidth by animateDpAsState(
                targetValue = if (isCurrent) 28.dp else 8.dp,
                label = "oobe_pill_width_$index",
            )
            val pillColor by animateColorAsState(
                targetValue = when {
                    isCurrent -> ColorMainPink
                    isCompleted -> ColorMainPink.copy(alpha = 0.45f)
                    else -> ColorLightPink.copy(alpha = 0.45f)
                },
                label = "oobe_pill_color_$index",
            )
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(pillWidth)
                    .clip(CircleShape)
                    .background(pillColor)
            )
        }
    }
}

@Composable
private fun WelcomeStepContent(compact: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "LOCKER",
            color = ColorMainPink,
            style = MochiTheme.textStyles.largeTitle.copy(
                fontSize = if (compact) 34.sp else 44.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
            ),
        )
        Spacer(modifier = Modifier.height(if (compact) 16.dp else 24.dp))
        Text(
            text = "放下手机，回归当下。\n无需 Root，无联网权限，重启后依然可靠。",
            color = ColorTextSecondary,
            style = MochiTheme.textStyles.bodyLarge.copy(
                fontSize = 15.sp,
                lineHeight = 25.sp,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

@Composable
private fun AccessibilityStepContent(
    isAccessibilityReady: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    val filledButtonColors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
        container = ColorMainPink,
        content = Color.White,
    )
    val subtleTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.14f),
        content = ColorTextPrimary,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StepHeader(
            title = "开启无障碍服务",
            badgeText = "核心 · 唯一必需",
        )

        OobeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "无障碍服务",
                    color = ColorTextPrimary,
                    style = MochiTheme.textStyles.titleMedium.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                StatusPill(
                    text = if (isAccessibilityReady) "已开启" else "未开启",
                    active = isAccessibilityReady,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "用于屏蔽干扰按键、收起通知栏并在专注期间守住锁屏界面，重启后由系统自动恢复。",
                color = ColorTextSecondary,
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                ),
            )

            Spacer(modifier = Modifier.height(14.dp))

            MochiButton(
                onClick = onOpenAccessibilitySettings,
                style = if (isAccessibilityReady) MochiButtonStyle.Tonal else MochiButtonStyle.Filled,
                colors = if (isAccessibilityReady) subtleTonalColors else filledButtonColors,
                minHeight = 42.dp,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp),
            ) {
                Text(
                    text = "前往无障碍设置",
                    style = MochiTheme.textStyles.labelLarge.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }

        AnimatedVisibility(visible = !isAccessibilityReady) {
            MochiSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = ColorMainPink.copy(alpha = 0.18f),
                        shape = HelperCardShape,
                    ),
                shape = HelperCardShape,
                color = SoftCardSurfaceColor,
                contentColor = ColorTextPrimary,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "若开关呈灰色：请先打开应用详情 → 右上角 ⋮ → 允许受限制的设置。",
                        color = ColorTextSecondary,
                        style = MochiTheme.textStyles.bodySmall.copy(
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MochiButton(
                        onClick = onOpenAppDetails,
                        style = MochiButtonStyle.Tonal,
                        colors = subtleTonalColors,
                        minHeight = 36.dp,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "打开应用详情",
                            style = MochiTheme.textStyles.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionalPermissionsStepContent(
    isDndPermissionGranted: Boolean,
    isShizukuAvailable: Boolean,
    isShizukuPermissionGranted: Boolean,
    isShizukuStrictEnabled: Boolean,
    onOpenDndSettings: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onToggleShizukuStrict: (Boolean) -> Unit,
) {
    val subtleTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.14f),
        content = ColorTextPrimary,
    )
    val activeTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.2f),
        content = ColorMainPink,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StepHeader(
            title = "静音与可选增强",
            badgeText = "均为可选",
        )

        OobeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "勿扰静音（推荐）",
                    color = ColorTextPrimary,
                    style = MochiTheme.textStyles.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                StatusPill(
                    text = if (isDndPermissionGranted) "已开启" else "未开启",
                    active = isDndPermissionGranted,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "专注期间自动静音通知并保留闹钟，授权一次跨重启有效。",
                color = ColorTextSecondary,
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                ),
            )

            if (!isDndPermissionGranted) {
                Spacer(modifier = Modifier.height(12.dp))
                MochiButton(
                    onClick = onOpenDndSettings,
                    style = MochiButtonStyle.Tonal,
                    colors = subtleTonalColors,
                    minHeight = 38.dp,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "前往授权",
                        style = MochiTheme.textStyles.labelMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }

        OobeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Shizuku 强力模式",
                    color = ColorTextPrimary,
                    style = MochiTheme.textStyles.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                if (isShizukuAvailable && isShizukuPermissionGranted) {
                    StatusPill(text = "已授权", active = true)
                } else if (isShizukuAvailable) {
                    StatusPill(text = "未授权", active = false)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when {
                isShizukuAvailable && isShizukuPermissionGranted -> {
                    Text(
                        text = "专注期间可临时接管桌面，进一步增强防退出能力。",
                        color = ColorTextSecondary,
                        style = MochiTheme.textStyles.bodySmall.copy(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    MochiButton(
                        onClick = { onToggleShizukuStrict(!isShizukuStrictEnabled) },
                        style = MochiButtonStyle.Tonal,
                        colors = if (isShizukuStrictEnabled) activeTonalColors else subtleTonalColors,
                        minHeight = 38.dp,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = if (isShizukuStrictEnabled) "强力模式：开" else "强力模式：关",
                            style = MochiTheme.textStyles.labelMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }

                isShizukuAvailable -> {
                    Text(
                        text = "检测到 Shizuku，授权后可在专注期间启用桌面接管。",
                        color = ColorTextSecondary,
                        style = MochiTheme.textStyles.bodySmall.copy(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    MochiButton(
                        onClick = onRequestShizukuPermission,
                        style = MochiButtonStyle.Tonal,
                        colors = subtleTonalColors,
                        minHeight = 38.dp,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "授权 Shizuku",
                            style = MochiTheme.textStyles.labelMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }

                else -> {
                    Text(
                        text = "未检测到 Shizuku（当前纯无障碍模式已足够使用）",
                        color = ColorTextSecondary,
                        style = MochiTheme.textStyles.bodySmall.copy(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun StepHeader(
    title: String,
    badgeText: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            color = ColorTextPrimary,
            style = MochiTheme.textStyles.titleLarge.copy(
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Text(
            text = badgeText,
            color = ColorMainPink,
            style = MochiTheme.textStyles.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

@Composable
private fun OobeCard(
    content: @Composable () -> Unit,
) {
    MochiSurface(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = ColorMainPink.copy(alpha = 0.12f),
                shape = CardShape,
            ),
        shape = CardShape,
        color = Color.White,
        contentColor = ColorTextPrimary,
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    active: Boolean,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (active) ColorMainPink.copy(alpha = 0.14f) else ColorBackground
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = if (active) ColorMainPink else ColorTextSecondary,
            style = MochiTheme.textStyles.labelSmall.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

@Composable
private fun OobeBottomNavigation(
    currentStep: Int,
    isAccessibilityReady: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryColors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
        container = ColorMainPink,
        content = Color.White,
    )
    val tonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.14f),
        content = ColorTextPrimary,
    )
    val textColors = MochiButtonDefaults.colors(MochiButtonStyle.Text).copy(
        content = ColorTextSecondary,
    )

    when (currentStep) {
        OOBE_STEP_WELCOME -> {
            Column(
                modifier = modifier,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MochiButton(
                    onClick = onNext,
                    style = MochiButtonStyle.Filled,
                    colors = primaryColors,
                    minHeight = 52.dp,
                    behavior = MochiButtonDefaults.heroBehavior(),
                    modifier = Modifier.widthIn(min = 180.dp),
                ) {
                    Text(
                        text = "开始配置",
                        style = MochiTheme.textStyles.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                MochiButton(
                    onClick = onComplete,
                    style = MochiButtonStyle.Text,
                    colors = textColors,
                    minHeight = 40.dp,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "跳过",
                        style = MochiTheme.textStyles.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
        }

        OOBE_STEP_ACCESSIBILITY -> {
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MochiButton(
                    onClick = onPrevious,
                    style = MochiButtonStyle.Text,
                    colors = textColors,
                    minHeight = 44.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "上一步",
                        style = MochiTheme.textStyles.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
                MochiButton(
                    onClick = onNext,
                    style = if (isAccessibilityReady) MochiButtonStyle.Filled else MochiButtonStyle.Tonal,
                    colors = if (isAccessibilityReady) primaryColors else tonalColors,
                    minHeight = 46.dp,
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (isAccessibilityReady) "下一步" else "跳过此步",
                        style = MochiTheme.textStyles.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }

        else -> {
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MochiButton(
                    onClick = onPrevious,
                    style = MochiButtonStyle.Text,
                    colors = textColors,
                    minHeight = 44.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "上一步",
                        style = MochiTheme.textStyles.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
                MochiButton(
                    onClick = onComplete,
                    style = MochiButtonStyle.Filled,
                    colors = primaryColors,
                    minHeight = 48.dp,
                    behavior = MochiButtonDefaults.heroBehavior(),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "完成设置",
                        style = MochiTheme.textStyles.labelLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
            }
        }
    }
}
