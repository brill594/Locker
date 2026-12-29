package com.brill.locker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.anim.MochiMotionTokens
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.picker.MochiWheelPicker
import ui.feice.mochi.picker.MochiWheelPickerDefaults
import ui.feice.mochi.picker.MochiWheelPickerGroup
import ui.feice.mochi.theme.MochiTheme
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

// 定义主题颜色
val ColorBackground = LockerBackground       // 极淡的樱花粉背景
val ColorMainPink = LockerMainPink           // 主题桃粉色 (标题、按钮)
val ColorLightPink = LockerLightPink         // 浅粉色 (次要按钮)
val ColorTextPrimary = LockerTextPrimary     // 深咖色 (正文文本，比纯黑柔和)
val ColorTextSecondary = LockerTextSecondary // 灰粉色 (次要文本)

internal val MINUTE_RANGE: IntRange = 1..120
internal const val DEFAULT_MINUTES: Int = 10
internal const val MODE_PAGE_COUNTDOWN: Int = 0
internal const val MODE_PAGE_SCHEDULE: Int = 1
private const val MODE_PAGE_COUNT: Int = 2

private val MINUTE_ITEMS = MINUTE_RANGE.map(Int::toString).toImmutableList()
private val HOUR_ITEMS = (0..23).map { it.toString().padStart(2, '0') }.toImmutableList()
private val MINUTE_OF_HOUR_ITEMS = (0..59).map { it.toString().padStart(2, '0') }.toImmutableList()
private val MODE_LABELS = listOf("倒计时", "定时").toImmutableList()

private val ScheduleCardShape = RoundedCornerShape(20.dp)
private val ArmedCardShape = RoundedCornerShape(24.dp)

internal fun minutesToWheelIndex(minutes: Int, range: IntRange = MINUTE_RANGE): Int =
    minutes.coerceIn(range) - range.first

internal fun wheelIndexToMinutes(index: Int, range: IntRange = MINUTE_RANGE): Int =
    (range.first + index).coerceIn(range)

internal fun formatCountdown(seconds: Long): String =
    LockStateManager.formatCountdown(seconds)

internal fun computeLockTimerFontSizeSp(
    formattedText: String,
    maxWidthDp: Float,
    maxHeightDp: Float,
    fontScale: Float,
): Float {
    val baseSp = when {
        maxWidthDp < 320f || maxHeightDp < 300f -> 48f
        maxWidthDp < 400f || maxHeightDp < 420f -> 64f
        else -> 80f
    }
    val availableWidthDp = (maxWidthDp - 48f).coerceAtLeast(160f)
    val safeFontScale = fontScale.coerceAtLeast(0.5f)
    val estimatedEmWidth = formattedText.sumOf { ch ->
        if (ch.isDigit()) 0.72 else 0.40
    }.toFloat().coerceAtLeast(1f)
    val maxFittingSp = availableWidthDp / (estimatedEmWidth * safeFontScale)
    return minOf(baseSp, maxFittingSp).coerceAtLeast(24f)
}

internal fun formatHourMinute(hour: Int, minute: Int): String {
    val safeHour = hour.coerceIn(0, 23).toString().padStart(2, '0')
    val safeMinute = minute.coerceIn(0, 59).toString().padStart(2, '0')
    return "$safeHour:$safeMinute"
}

internal fun formatScheduleCountdown(seconds: Long): String {
    val safeSeconds = seconds.coerceAtLeast(0L)
    val hh = (safeSeconds / 3600L).toString().padStart(2, '0')
    val mm = ((safeSeconds % 3600L) / 60L).toString().padStart(2, '0')
    val ss = (safeSeconds % 60L).toString().padStart(2, '0')
    return "$hh:$mm:$ss"
}

internal fun computeDefaultScheduleTimes(
    now: LocalTime = LocalTime.now(),
): Pair<Pair<Int, Int>, Pair<Int, Int>> {
    val minutesPerDay = 24 * 60
    val nowMinutes = now.hour * 60 + now.minute
    val buffered = nowMinutes + 5
    val startTotal = (((buffered + 14) / 15) * 15) % minutesPerDay
    val endTotal = (startTotal + 30) % minutesPerDay
    return Pair(startTotal / 60, startTotal % 60) to Pair(endTotal / 60, endTotal % 60)
}

internal fun formatScheduleDuration(durationMinutes: Long): String {
    val safeMinutes = durationMinutes.coerceAtLeast(1L)
    return when {
        safeMinutes <= 120L -> "$safeMinutes 分钟"
        safeMinutes % 60L == 0L -> "${safeMinutes / 60L} 小时"
        else -> "${safeMinutes / 60L} 小时 ${safeMinutes % 60L} 分钟"
    }
}

internal fun formatSchedulePreviewSummary(
    window: ScheduledLock?,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (window == null) return "结束时间需晚于开始时间"
    val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    val startDate = Instant.ofEpochMilli(window.startTimestamp).atZone(zoneId).toLocalDate()
    val endDate = Instant.ofEpochMilli(window.endTimestamp).atZone(zoneId).toLocalDate()
    val startDayPrefix = if (startDate.isAfter(today)) "明日 " else "今日 "
    val endDayPrefix = if (endDate.isAfter(startDate)) "次日 " else ""
    val startText = formatHourMinute(window.startHour, window.startMinute)
    val endText = formatHourMinute(window.endHour, window.endMinute)
    val durationMinutes = ((window.endTimestamp - window.startTimestamp) / 60_000L).coerceAtLeast(1L)
    return "$startDayPrefix$startText → $endDayPrefix$endText · ${formatScheduleDuration(durationMinutes)}"
}

internal fun formatArmedScheduleWindow(
    scheduledLock: ScheduledLock,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    val startDate = Instant.ofEpochMilli(scheduledLock.startTimestamp).atZone(zoneId).toLocalDate()
    val endDate = Instant.ofEpochMilli(scheduledLock.endTimestamp).atZone(zoneId).toLocalDate()
    val startDayPrefix = if (startDate.isAfter(today)) "明日 " else ""
    val endDayPrefix = if (endDate.isAfter(startDate)) "次日 " else ""
    val startText = formatHourMinute(scheduledLock.startHour, scheduledLock.startMinute)
    val endText = formatHourMinute(scheduledLock.endHour, scheduledLock.endMinute)
    return "$startDayPrefix$startText → $endDayPrefix$endText"
}

private fun openExactAlarmSettings(context: Context) {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    try {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
        )
    } catch (_: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            )
        } catch (_: Exception) {
            Toast.makeText(context, "无法打开定时权限设置", Toast.LENGTH_SHORT).show()
        }
    }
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
    when (
        resolveAppDestination(
            isLocked = viewModel.isLocked,
            isOobeCompleted = viewModel.isOobeCompleted,
        )
    ) {
        AppDestination.LOCK -> LockScreen(
            seconds = viewModel.timeLeftSeconds,
            isLocked = true,
        )

        AppDestination.OOBE -> OobeScreen(
            isAccessibilityReady = viewModel.isAccessibilityReady,
            isDndPermissionGranted = viewModel.isDndPermissionGranted,
            isShizukuAvailable = viewModel.isShizukuAvailable,
            isShizukuPermissionGranted = viewModel.isShizukuPermissionGranted,
            isShizukuStrictEnabled = viewModel.isShizukuStrictEnabled,
            onRequestShizukuPermission = { viewModel.requestShizukuPermission() },
            onToggleShizukuStrict = { enabled -> viewModel.setShizukuStrictEnabled(enabled) },
            onComplete = { viewModel.completeOobe() },
        )

        AppDestination.SETUP -> SetupScreen(
            isLocked = viewModel.isLocked,
            isAccessibilityReady = viewModel.isAccessibilityReady,
            scheduledLock = viewModel.scheduledLock,
            secondsUntilScheduledStart = viewModel.secondsUntilScheduledStart,
            canScheduleExactAlarms = viewModel.canScheduleExactAlarms,
            onStart = { minutes -> viewModel.startLock(minutes) },
            onScheduleLock = { startHour, startMinute, endHour, endMinute ->
                viewModel.scheduleLock(startHour, startMinute, endHour, endMinute)
            },
            onCancelScheduledLock = { viewModel.cancelScheduledLock() },
            onReopenOobe = { viewModel.reopenOobe() },
        )
    }
}

@Composable
fun SetupScreen(
    isLocked: Boolean,
    isAccessibilityReady: Boolean,
    scheduledLock: ScheduledLock?,
    secondsUntilScheduledStart: Long,
    canScheduleExactAlarms: Boolean,
    onStart: (Int) -> Unit,
    onScheduleLock: (Int, Int, Int, Int) -> Unit,
    onCancelScheduledLock: () -> Unit,
    onReopenOobe: () -> Unit,
) {
    var selectedMinutes by rememberSaveable { mutableIntStateOf(DEFAULT_MINUTES) }
    val defaultSchedule = remember { computeDefaultScheduleTimes() }
    var startHour by rememberSaveable { mutableIntStateOf(defaultSchedule.first.first) }
    var startMinute by rememberSaveable { mutableIntStateOf(defaultSchedule.first.second) }
    var endHour by rememberSaveable { mutableIntStateOf(defaultSchedule.second.first) }
    var endMinute by rememberSaveable { mutableIntStateOf(defaultSchedule.second.second) }

    val isArmed = scheduledLock != null
    val canSwitchMode = !isLocked && !isArmed
    val pagerState = rememberPagerState(
        initialPage = if (isArmed) MODE_PAGE_SCHEDULE else MODE_PAGE_COUNTDOWN,
        pageCount = { MODE_PAGE_COUNT },
    )
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    // Sync armed schedule to Page 1 and restore its times for easy re-editing after cancel
    LaunchedEffect(scheduledLock) {
        if (scheduledLock != null) {
            startHour = scheduledLock.startHour.coerceIn(0, 23)
            startMinute = scheduledLock.startMinute.coerceIn(0, 59)
            endHour = scheduledLock.endHour.coerceIn(0, 23)
            endMinute = scheduledLock.endMinute.coerceIn(0, 59)
            if (pagerState.currentPage != MODE_PAGE_SCHEDULE) {
                pagerState.animateScrollToPage(MODE_PAGE_SCHEDULE)
            }
        }
    }

    // Keep schedule preview timestamp aligned to minute boundaries while editing
    var previewNowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isArmed, pagerState.currentPage) {
        previewNowMillis = System.currentTimeMillis()
        if (!isArmed && pagerState.currentPage == MODE_PAGE_SCHEDULE) {
            while (true) {
                val now = System.currentTimeMillis()
                val delayMs = (60_000L - (now % 60_000L)).coerceAtLeast(50L)
                delay(delayMs)
                previewNowMillis = System.currentTimeMillis()
            }
        }
    }

    val segmentedColors = MochiSegmentedDefaults.colors(
        track = ColorMainPink.copy(alpha = 0.14f),
        thumb = Color.White,
        selectedContent = ColorMainPink,
        content = ColorTextSecondary,
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .safeDrawingPadding()
    ) {
        val minViewportHeight = maxHeight
        val isCompactHeight = maxHeight < 560.dp
        val isWideCompact = maxHeight < 460.dp && maxWidth >= 520.dp
        val isNarrowWidth = maxWidth < 320.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minViewportHeight)
                .padding(vertical = if (isCompactHeight) 12.dp else 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top header: title + pill mode switcher
            if (isWideCompact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LOCKER",
                        color = ColorMainPink,
                        style = MochiTheme.textStyles.largeTitle.copy(
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 28.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    MochiSegmentedControl(
                        selectedIndex = pagerState.currentPage,
                        onSelect = { targetIndex ->
                            if (canSwitchMode && targetIndex != pagerState.currentPage) {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(targetIndex)
                                }
                            }
                        },
                        items = MODE_LABELS,
                        modifier = Modifier.width(196.dp),
                        enabled = canSwitchMode,
                        colors = segmentedColors,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 12.dp))
                    Text(
                        text = "LOCKER",
                        color = ColorMainPink,
                        style = MochiTheme.textStyles.largeTitle.copy(
                            fontSize = if (isCompactHeight) 30.sp else 38.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            lineHeight = if (isCompactHeight) 34.sp else 43.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(if (isCompactHeight) 12.dp else 18.dp))
                    MochiSegmentedControl(
                        selectedIndex = pagerState.currentPage,
                        onSelect = { targetIndex ->
                            if (canSwitchMode && targetIndex != pagerState.currentPage) {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(targetIndex)
                                }
                            }
                        },
                        items = MODE_LABELS,
                        modifier = Modifier.width(204.dp),
                        enabled = canSwitchMode,
                        colors = segmentedColors,
                    )
                }
            }

            // Middle: Horizontal-swipe pager between Instant Countdown (0) and Scheduled (1)
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (isCompactHeight) 10.dp else 16.dp),
                beyondViewportPageCount = 1,
                verticalAlignment = Alignment.CenterVertically,
                userScrollEnabled = canSwitchMode,
            ) { page ->
                when (page) {
                    MODE_PAGE_COUNTDOWN -> CountdownModePage(
                        selectedMinutes = selectedMinutes,
                        onMinutesChange = { selectedMinutes = it },
                        onStart = onStart,
                        compact = isCompactHeight,
                        wideCompact = isWideCompact,
                    )

                    else -> ScheduleModePage(
                        scheduledLock = scheduledLock,
                        secondsUntilScheduledStart = secondsUntilScheduledStart,
                        canScheduleExactAlarms = canScheduleExactAlarms,
                        startHour = startHour,
                        startMinute = startMinute,
                        endHour = endHour,
                        endMinute = endMinute,
                        previewNowMillis = previewNowMillis,
                        onStartHourChange = {
                            startHour = it
                            previewNowMillis = System.currentTimeMillis()
                        },
                        onStartMinuteChange = {
                            startMinute = it
                            previewNowMillis = System.currentTimeMillis()
                        },
                        onEndHourChange = {
                            endHour = it
                            previewNowMillis = System.currentTimeMillis()
                        },
                        onEndMinuteChange = {
                            endMinute = it
                            previewNowMillis = System.currentTimeMillis()
                        },
                        onScheduleLock = {
                            onScheduleLock(startHour, startMinute, endHour, endMinute)
                        },
                        onCancelScheduledLock = onCancelScheduledLock,
                        onOpenExactAlarmSettings = { openExactAlarmSettings(context) },
                        compact = isCompactHeight,
                        wideCompact = isWideCompact,
                        narrowWidth = isNarrowWidth,
                    )
                }
            }

            // Bottom minimalist accessibility status footer
            SetupStatusFooter(
                isAccessibilityReady = isAccessibilityReady,
                onReopenOobe = onReopenOobe,
                context = context,
                modifier = Modifier.padding(bottom = if (isCompactHeight) 2.dp else 8.dp),
            )
        }
    }
}

@Composable
private fun CountdownModePage(
    selectedMinutes: Int,
    onMinutesChange: (Int) -> Unit,
    onStart: (Int) -> Unit,
    compact: Boolean,
    wideCompact: Boolean,
) {
    val primaryButtonColors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
        container = ColorMainPink,
        content = Color.White,
    )

    if (wideCompact) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinutesWheelPicker(
                selectedMinutes = selectedMinutes,
                onMinutesChange = onMinutesChange,
                compact = true,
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
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MinutesWheelPicker(
                selectedMinutes = selectedMinutes,
                onMinutesChange = onMinutesChange,
                compact = compact,
            )

            Spacer(modifier = Modifier.height(if (compact) 22.dp else 36.dp))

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
        }
    }
}

@Composable
private fun ScheduleModePage(
    scheduledLock: ScheduledLock?,
    secondsUntilScheduledStart: Long,
    canScheduleExactAlarms: Boolean,
    startHour: Int,
    startMinute: Int,
    endHour: Int,
    endMinute: Int,
    previewNowMillis: Long,
    onStartHourChange: (Int) -> Unit,
    onStartMinuteChange: (Int) -> Unit,
    onEndHourChange: (Int) -> Unit,
    onEndMinuteChange: (Int) -> Unit,
    onScheduleLock: () -> Unit,
    onCancelScheduledLock: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    compact: Boolean,
    wideCompact: Boolean,
    narrowWidth: Boolean,
) {
    AnimatedContent(
        targetState = scheduledLock != null,
        transitionSpec = {
            fadeIn(animationSpec = MochiMotionTokens.Fade) togetherWith
                fadeOut(animationSpec = MochiMotionTokens.FadeOut)
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        label = "schedule_page_state",
    ) { isArmed ->
        if (isArmed && scheduledLock != null) {
            ArmedScheduleCard(
                scheduledLock = scheduledLock,
                secondsUntilScheduledStart = secondsUntilScheduledStart,
                onCancelScheduledLock = onCancelScheduledLock,
                compact = compact,
                wideCompact = wideCompact,
            )
        } else {
            val previewWindow = LockStateManager.computeScheduleWindow(
                startHour = startHour,
                startMinute = startMinute,
                endHour = endHour,
                endMinute = endMinute,
                nowMillis = previewNowMillis,
            )
            val summaryText = formatSchedulePreviewSummary(
                window = previewWindow,
                nowMillis = previewNowMillis,
            )
            ScheduleEditorContent(
                startHour = startHour,
                startMinute = startMinute,
                endHour = endHour,
                endMinute = endMinute,
                summaryText = summaryText,
                isWindowValid = previewWindow != null,
                canScheduleExactAlarms = canScheduleExactAlarms,
                onStartHourChange = onStartHourChange,
                onStartMinuteChange = onStartMinuteChange,
                onEndHourChange = onEndHourChange,
                onEndMinuteChange = onEndMinuteChange,
                onScheduleLock = onScheduleLock,
                onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                compact = compact,
                wideCompact = wideCompact,
                narrowWidth = narrowWidth,
            )
        }
    }
}

@Composable
private fun ScheduleEditorContent(
    startHour: Int,
    startMinute: Int,
    endHour: Int,
    endMinute: Int,
    summaryText: String,
    isWindowValid: Boolean,
    canScheduleExactAlarms: Boolean,
    onStartHourChange: (Int) -> Unit,
    onStartMinuteChange: (Int) -> Unit,
    onEndHourChange: (Int) -> Unit,
    onEndMinuteChange: (Int) -> Unit,
    onScheduleLock: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    compact: Boolean,
    wideCompact: Boolean,
    narrowWidth: Boolean,
) {
    val primaryButtonColors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
        container = ColorMainPink,
        content = Color.White,
        disabledContainer = ColorLightPink.copy(alpha = 0.45f),
        disabledContent = Color.White.copy(alpha = 0.85f),
    )
    val exactAlarmTextColors = MochiButtonDefaults.colors(MochiButtonStyle.Text).copy(
        content = ColorTextSecondary,
    )

    if (wideCompact) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 340.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StartEndTimePickerPair(
                    startHour = startHour,
                    startMinute = startMinute,
                    endHour = endHour,
                    endMinute = endMinute,
                    onStartHourChange = onStartHourChange,
                    onStartMinuteChange = onStartMinuteChange,
                    onEndHourChange = onEndHourChange,
                    onEndMinuteChange = onEndMinuteChange,
                    compact = true,
                    narrowWidth = false,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = summaryText,
                    color = if (isWindowValid) ColorTextPrimary else ColorTextSecondary,
                    style = MochiTheme.textStyles.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                MochiButton(
                    onClick = onScheduleLock,
                    enabled = isWindowValid,
                    style = MochiButtonStyle.Filled,
                    colors = primaryButtonColors,
                    minHeight = 48.dp,
                    behavior = MochiButtonDefaults.heroBehavior(),
                    modifier = Modifier.widthIn(min = 152.dp),
                ) {
                    Text(
                        text = "设定定时",
                        style = MochiTheme.textStyles.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        ),
                    )
                }

                if (!canScheduleExactAlarms) {
                    Spacer(modifier = Modifier.height(4.dp))
                    MochiButton(
                        onClick = onOpenExactAlarmSettings,
                        style = MochiButtonStyle.Text,
                        colors = exactAlarmTextColors,
                        minHeight = 32.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "开启精确定时（可选）",
                            style = MochiTheme.textStyles.labelSmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StartEndTimePickerPair(
                startHour = startHour,
                startMinute = startMinute,
                endHour = endHour,
                endMinute = endMinute,
                onStartHourChange = onStartHourChange,
                onStartMinuteChange = onStartMinuteChange,
                onEndHourChange = onEndHourChange,
                onEndMinuteChange = onEndMinuteChange,
                compact = compact,
                narrowWidth = narrowWidth,
            )

            Spacer(modifier = Modifier.height(if (compact) 12.dp else 16.dp))

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (isWindowValid) ColorMainPink.copy(alpha = 0.10f)
                        else ColorTextSecondary.copy(alpha = 0.10f)
                    )
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = summaryText,
                    color = if (isWindowValid) ColorTextPrimary else ColorTextSecondary,
                    style = MochiTheme.textStyles.bodySmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }

            Spacer(modifier = Modifier.height(if (compact) 16.dp else 24.dp))

            MochiButton(
                onClick = onScheduleLock,
                enabled = isWindowValid,
                style = MochiButtonStyle.Filled,
                colors = primaryButtonColors,
                minHeight = 52.dp,
                behavior = MochiButtonDefaults.heroBehavior(),
                modifier = Modifier.widthIn(min = 160.dp),
            ) {
                Text(
                    text = "设定定时",
                    style = MochiTheme.textStyles.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    ),
                )
            }

            if (!canScheduleExactAlarms) {
                Spacer(modifier = Modifier.height(6.dp))
                MochiButton(
                    onClick = onOpenExactAlarmSettings,
                    style = MochiButtonStyle.Text,
                    colors = exactAlarmTextColors,
                    minHeight = 36.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "开启精确定时（可选）",
                        style = MochiTheme.textStyles.labelSmall.copy(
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
private fun StartEndTimePickerPair(
    startHour: Int,
    startMinute: Int,
    endHour: Int,
    endMinute: Int,
    onStartHourChange: (Int) -> Unit,
    onStartMinuteChange: (Int) -> Unit,
    onEndHourChange: (Int) -> Unit,
    onEndMinuteChange: (Int) -> Unit,
    compact: Boolean,
    narrowWidth: Boolean,
) {
    if (narrowWidth) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TimeWheelCard(
                label = "开始",
                hour = startHour,
                minute = startMinute,
                onHourChange = onStartHourChange,
                onMinuteChange = onStartMinuteChange,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "↓",
                color = ColorMainPink,
                style = MochiTheme.textStyles.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            TimeWheelCard(
                label = "结束",
                hour = endHour,
                minute = endMinute,
                onHourChange = onEndHourChange,
                onMinuteChange = onEndMinuteChange,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 400.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TimeWheelCard(
                label = "开始",
                hour = startHour,
                minute = startMinute,
                onHourChange = onStartHourChange,
                onMinuteChange = onStartMinuteChange,
                compact = compact,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "→",
                color = ColorMainPink,
                style = MochiTheme.textStyles.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            TimeWheelCard(
                label = "结束",
                hour = endHour,
                minute = endMinute,
                onHourChange = onEndHourChange,
                onMinuteChange = onEndMinuteChange,
                compact = compact,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TimeWheelCard(
    label: String,
    hour: Int,
    minute: Int,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val itemHeight = if (compact) 34.dp else 38.dp
    val pickerColors = MochiWheelPickerDefaults.colors(
        content = ColorTextPrimary,
        disabledContent = ColorTextSecondary.copy(alpha = 0.4f),
        selection = ColorMainPink.copy(alpha = 0.16f),
    )
    val wheelTextStyle = remember(compact) {
        TextStyle(
            fontSize = if (compact) 18.sp else 20.sp,
            lineHeight = if (compact) 22.sp else 26.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
        )
    }

    MochiSurface(
        modifier = modifier.border(
            width = 1.dp,
            color = ColorMainPink.copy(alpha = 0.14f),
            shape = ScheduleCardShape,
        ),
        shape = ScheduleCardShape,
        color = Color.White,
        contentColor = ColorTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = if (compact) 8.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                color = ColorTextSecondary,
                style = MochiTheme.textStyles.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                ),
            )
            Spacer(modifier = Modifier.height(if (compact) 4.dp else 6.dp))
            MochiWheelPickerGroup(
                modifier = Modifier.fillMaxWidth(),
                itemHeight = itemHeight,
                colors = pickerColors,
            ) {
                MochiWheelPicker(
                    items = HOUR_ITEMS,
                    selectedIndex = hour.coerceIn(0, 23),
                    onSelectedIndexChange = { index -> onHourChange(index.coerceIn(0, 23)) },
                    modifier = Modifier.weight(1f),
                    cyclic = true,
                    visibleCount = 3,
                    itemHeight = itemHeight,
                    alignment = Alignment.CenterHorizontally,
                    colors = pickerColors,
                    textStyle = wheelTextStyle,
                )
                Text(
                    text = ":",
                    color = ColorMainPink,
                    style = wheelTextStyle,
                    modifier = Modifier.padding(horizontal = 1.dp),
                )
                MochiWheelPicker(
                    items = MINUTE_OF_HOUR_ITEMS,
                    selectedIndex = minute.coerceIn(0, 59),
                    onSelectedIndexChange = { index -> onMinuteChange(index.coerceIn(0, 59)) },
                    modifier = Modifier.weight(1f),
                    cyclic = true,
                    visibleCount = 3,
                    itemHeight = itemHeight,
                    alignment = Alignment.CenterHorizontally,
                    colors = pickerColors,
                    textStyle = wheelTextStyle,
                )
            }
        }
    }
}

@Composable
private fun ArmedScheduleCard(
    scheduledLock: ScheduledLock,
    secondsUntilScheduledStart: Long,
    onCancelScheduledLock: () -> Unit,
    compact: Boolean,
    wideCompact: Boolean,
) {
    val cancelTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorMainPink.copy(alpha = 0.14f),
        content = ColorTextPrimary,
    )
    val windowText = formatArmedScheduleWindow(scheduledLock)
    val countdownText = "距开始 ${formatScheduleCountdown(secondsUntilScheduledStart)}"

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        MochiSurface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = if (wideCompact) 480.dp else 360.dp)
                .border(
                    width = 1.dp,
                    color = ColorMainPink.copy(alpha = 0.16f),
                    shape = ArmedCardShape,
                ),
            shape = ArmedCardShape,
            color = Color.White,
            contentColor = ColorTextPrimary,
        ) {
            if (wideCompact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "已设定定时专注",
                            color = ColorMainPink,
                            style = MochiTheme.textStyles.labelMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                            ),
                        )
                        Text(
                            text = windowText,
                            color = ColorTextPrimary,
                            style = MochiTheme.textStyles.titleLarge.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        Text(
                            text = countdownText,
                            color = ColorTextSecondary,
                            style = MochiTheme.textStyles.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }

                    MochiButton(
                        onClick = onCancelScheduledLock,
                        style = MochiButtonStyle.Tonal,
                        colors = cancelTonalColors,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "取消定时",
                            style = MochiTheme.textStyles.labelLarge.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = 24.dp,
                            vertical = if (compact) 20.dp else 28.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ColorMainPink.copy(alpha = 0.12f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "已设定定时专注",
                            color = ColorMainPink,
                            style = MochiTheme.textStyles.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                            ),
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = windowText,
                        color = ColorTextPrimary,
                        style = MochiTheme.textStyles.titleLarge.copy(
                            fontSize = if (compact) 22.sp else 26.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            fontFeatureSettings = "tnum",
                        ),
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = countdownText,
                        color = ColorTextSecondary,
                        style = MochiTheme.textStyles.bodyLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            fontFeatureSettings = "tnum",
                        ),
                    )

                    Spacer(modifier = Modifier.height(if (compact) 18.dp else 24.dp))

                    MochiButton(
                        onClick = onCancelScheduledLock,
                        style = MochiButtonStyle.Tonal,
                        colors = cancelTonalColors,
                        minHeight = 44.dp,
                        modifier = Modifier.widthIn(min = 144.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "取消定时",
                            style = MochiTheme.textStyles.labelLarge.copy(
                                fontSize = 14.sp,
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
private fun SetupStatusFooter(
    isAccessibilityReady: Boolean,
    onReopenOobe: () -> Unit,
    context: Context,
    modifier: Modifier = Modifier,
) {
    val attentionTonalColors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
        container = ColorLightPink,
        content = Color.White,
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (!isAccessibilityReady) {
            MochiButton(
                onClick = { openAccessibilitySettings(context) },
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
        } else {
            val interactionSource = remember { MutableInteractionSource() }
            Text(
                text = "已就绪",
                color = ColorMainPink,
                style = MochiTheme.textStyles.bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onReopenOobe,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun LockScreen(
    seconds: Long,
    isLocked: Boolean = true,
) {
    BackHandler(enabled = isLocked) {}

    val safeSeconds = seconds.coerceAtLeast(0L)
    val formattedCountdown = formatCountdown(safeSeconds)
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
            .safeDrawingPadding()
    ) {
        val minViewportHeight = maxHeight
        val timerFontSize = computeLockTimerFontSizeSp(
            formattedText = formattedCountdown,
            maxWidthDp = maxWidth.value,
            maxHeightDp = maxHeight.value,
            fontScale = fontScale,
        ).sp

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
        }
    }
}
