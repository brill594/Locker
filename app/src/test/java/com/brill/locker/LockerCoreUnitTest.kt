package com.brill.locker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LockerCoreUnitTest {

    // --- ShizukuHelper.parseHomeActivityOutput tests ---

    @Test
    fun parseHomeActivityOutput_shorthandClassName_expandsWithPackage() {
        val output = """
            priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true
            com.microsoft.launcher/.Launcher
        """.trimIndent()

        val result = ShizukuHelper.parseHomeActivityOutput(output)
        assertEquals(Pair("com.microsoft.launcher", "com.microsoft.launcher.Launcher"), result)
    }

    @Test
    fun parseHomeActivityOutput_fullClassName_preserved() {
        val output = """
            priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true
            com.google.android.apps.nexuslauncher/com.google.android.apps.nexuslauncher.NexusLauncherActivity
        """.trimIndent()

        val result = ShizukuHelper.parseHomeActivityOutput(output)
        assertEquals(
            Pair(
                "com.google.android.apps.nexuslauncher",
                "com.google.android.apps.nexuslauncher.NexusLauncherActivity"
            ),
            result
        )
    }

    @Test
    fun parseHomeActivityOutput_ignoresMetadataLinesContainingSlash() {
        val output = """
            priority=0 preferredOrder=0 path=/system/priv-app/Launcher3/Launcher3.apk isDefault=true
            info=some/value another=foo/bar
            com.teslacoilsw.launcher/.NovaLauncher
        """.trimIndent()

        val result = ShizukuHelper.parseHomeActivityOutput(output)
        assertEquals(Pair("com.teslacoilsw.launcher", "com.teslacoilsw.launcher.NovaLauncher"), result)
    }

    @Test
    fun parseHomeActivityOutput_ignoresInvalidSystemPackages() {
        val resolverOutput = """
            priority=0 preferredOrder=0 match=0x0 specificIndex=-1 isDefault=false
            android/com.android.internal.app.ResolverActivity
        """.trimIndent()
        assertNull(ShizukuHelper.parseHomeActivityOutput(resolverOutput))

        val internalOutput = "com.android.internal.app/.ResolverActivity"
        assertNull(ShizukuHelper.parseHomeActivityOutput(internalOutput))

        val fallbackHomeOutput = "com.android.settings/.FallbackHome"
        assertNull(ShizukuHelper.parseHomeActivityOutput(fallbackHomeOutput))
    }

    @Test
    fun parseHomeActivityOutput_handlesEmptyAndMalformedInput() {
        assertNull(ShizukuHelper.parseHomeActivityOutput(""))
        assertNull(ShizukuHelper.parseHomeActivityOutput("No activity found"))
        assertNull(ShizukuHelper.parseHomeActivityOutput("/.Launcher"))
        assertNull(ShizukuHelper.parseHomeActivityOutput("com.example/"))
        assertNull(ShizukuHelper.parseHomeActivityOutput("com.example/."))
        assertNull(ShizukuHelper.parseHomeActivityOutput("a/b/c"))
    }

    @Test
    fun parseHomeActivityOutput_handlesCrLfAndSurroundingWhitespace() {
        val output = "priority=0 isDefault=true\r\n  com.sec.android.app.launcher/.activities.LauncherActivity  \r\n"
        val result = ShizukuHelper.parseHomeActivityOutput(output)
        assertEquals(
            Pair(
                "com.sec.android.app.launcher",
                "com.sec.android.app.launcher.activities.LauncherActivity"
            ),
            result
        )
    }

    // --- LockStateManager.calculateRemainingSeconds tests ---

    @Test
    fun calculateRemainingSeconds_exactMinutesShowsFullMinute() {
        assertEquals(600L, LockStateManager.calculateRemainingSeconds(600_000L))
        assertEquals(60L, LockStateManager.calculateRemainingSeconds(60_000L))
    }

    @Test
    fun calculateRemainingSeconds_roundsUpPartialSeconds() {
        // 599.001s -> displays 10:00 (600s)
        assertEquals(600L, LockStateManager.calculateRemainingSeconds(599_001L))
        // 599.000s -> displays 09:59 (599s)
        assertEquals(599L, LockStateManager.calculateRemainingSeconds(599_000L))
        // Last second (1ms..1000ms) -> displays 00:01 (1s), never stuck on 00:00
        assertEquals(1L, LockStateManager.calculateRemainingSeconds(1_000L))
        assertEquals(1L, LockStateManager.calculateRemainingSeconds(500L))
        assertEquals(1L, LockStateManager.calculateRemainingSeconds(1L))
    }

    @Test
    fun calculateRemainingSeconds_expiredReturnsZero() {
        assertEquals(0L, LockStateManager.calculateRemainingSeconds(0L))
        assertEquals(0L, LockStateManager.calculateRemainingSeconds(-1L))
        assertEquals(0L, LockStateManager.calculateRemainingSeconds(-60_000L))
    }

    @Test
    fun calculateRemainingSeconds_handlesLongDurationsWithoutOverflow() {
        val now = 1_700_000_000_000L
        val fortyDaysMinutes = 40 * 24 * 60
        val unlockTimestamp = now + fortyDaysMinutes * 60_000L
        assertEquals(fortyDaysMinutes * 60L, LockStateManager.calculateRemainingSeconds(unlockTimestamp, now))
        assertEquals(Long.MAX_VALUE / 1000L, LockStateManager.calculateRemainingSeconds(Long.MAX_VALUE))
    }

    // --- LockStateManager.isLockTimestampActive tests ---

    @Test
    fun isLockTimestampActive_returnsTrueOnlyWhenInFuture() {
        val now = 1_700_000_000_000L
        assertTrue(LockStateManager.isLockTimestampActive(now + 1L, now))
        assertTrue(LockStateManager.isLockTimestampActive(now + 600_000L, now))
        assertFalse(LockStateManager.isLockTimestampActive(now, now))
        assertFalse(LockStateManager.isLockTimestampActive(now - 1L, now))
        assertFalse(LockStateManager.isLockTimestampActive(0L, now))
    }

    // --- LockStateManager.resolveEffectiveMode tests ---

    @Test
    fun resolveEffectiveMode_strictOnlyWhenEnabledAvailableAndGranted() {
        assertEquals(
            LockMode.SHIZUKU_STRICT,
            LockStateManager.resolveEffectiveMode(
                shizukuStrictEnabled = true,
                shizukuAvailable = true,
                shizukuGranted = true
            )
        )
        assertEquals(
            LockMode.ACCESSIBILITY,
            LockStateManager.resolveEffectiveMode(
                shizukuStrictEnabled = false,
                shizukuAvailable = true,
                shizukuGranted = true
            )
        )
        assertEquals(
            LockMode.ACCESSIBILITY,
            LockStateManager.resolveEffectiveMode(
                shizukuStrictEnabled = true,
                shizukuAvailable = false,
                shizukuGranted = true
            )
        )
        assertEquals(
            LockMode.ACCESSIBILITY,
            LockStateManager.resolveEffectiveMode(
                shizukuStrictEnabled = true,
                shizukuAvailable = true,
                shizukuGranted = false
            )
        )
        assertEquals(
            LockMode.ACCESSIBILITY,
            LockStateManager.resolveEffectiveMode(
                shizukuStrictEnabled = false,
                shizukuAvailable = false,
                shizukuGranted = false
            )
        )
    }

    // --- AccessibilityBlocker.isAllowedSystemUiClass tests ---

    @Test
    fun isAllowedSystemUiClass_allowsPowerKeyguardVolumeBiometricAndBlocksShade() {
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.globalactions.GlobalActionsDialogLite"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.volume.VolumeDialogImpl"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.biometrics.BiometricPrompt"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.phone.EmergencyDialer"))

        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.shade.NotificationShadeWindowView"))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass("android.widget.FrameLayout"))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass(""))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass(null))
    }

    // --- AccessibilityBlocker.transientDialogRestoreDelayMs tests ---

    @Test
    fun transientDialogRestoreDelayMs_classifiesTransientVsPersistentWindows() {
        assertEquals(
            AccessibilityBlocker.VOLUME_DIALOG_RESTORE_DELAY_MS,
            AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.systemui.volume.VolumeDialogImpl")
        )
        assertEquals(
            AccessibilityBlocker.TRANSIENT_DIALOG_RESTORE_DELAY_MS,
            AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.systemui.globalactions.GlobalActionsDialogLite")
        )
        assertEquals(
            AccessibilityBlocker.TRANSIENT_DIALOG_RESTORE_DELAY_MS,
            AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.systemui.biometrics.BiometricPrompt")
        )

        // Persistent states (Keyguard, EmergencyDialer) and non-transient windows return null
        assertNull(AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager"))
        assertNull(AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.phone.EmergencyDialer"))
        assertNull(AccessibilityBlocker.transientDialogRestoreDelayMs("com.android.systemui.shade.NotificationShadeWindowView"))
        assertNull(AccessibilityBlocker.transientDialogRestoreDelayMs(""))
        assertNull(AccessibilityBlocker.transientDialogRestoreDelayMs(null))
    }

    // --- AccessibilityBlocker.isAllowedEmergencyPackage tests ---

    @Test
    fun isAllowedEmergencyPackage_allowsPhoneTelecomDialerAndRejectsRegularApps() {
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.incallui"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.server.telecom"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.phone"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.dialer"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.google.android.dialer"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.emergency"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.samsung.android.incallui"))
        assertTrue(AccessibilityBlocker.isAllowedEmergencyPackage("com.oplus.incallui"))

        assertFalse(AccessibilityBlocker.isAllowedEmergencyPackage("com.tencent.mm"))
        assertFalse(AccessibilityBlocker.isAllowedEmergencyPackage("com.google.android.apps.nexuslauncher"))
        assertFalse(AccessibilityBlocker.isAllowedEmergencyPackage("com.android.settings"))
        assertFalse(AccessibilityBlocker.isAllowedEmergencyPackage(""))
        assertFalse(AccessibilityBlocker.isAllowedEmergencyPackage(null))
    }

    // --- Wheel picker index & countdown formatting tests ---

    @Test
    fun wheelIndexMapping_defaultTenMinutesMapsToIndexNineAndRoundTrips() {
        assertEquals(9, minutesToWheelIndex(DEFAULT_MINUTES))
        assertEquals(DEFAULT_MINUTES, wheelIndexToMinutes(9))

        for (minutes in MINUTE_RANGE) {
            val index = minutesToWheelIndex(minutes)
            assertEquals(minutes, wheelIndexToMinutes(index))
        }
    }

    @Test
    fun wheelIndexMapping_clampsOutOfRangeValuesSafely() {
        assertEquals(0, minutesToWheelIndex(0))
        assertEquals(0, minutesToWheelIndex(-5))
        assertEquals(119, minutesToWheelIndex(999))

        assertEquals(1, wheelIndexToMinutes(-1))
        assertEquals(120, wheelIndexToMinutes(200))
    }

    @Test
    fun formatCountdown_formatsZeroNormalAndOverHourValues() {
        assertEquals("00 : 00", formatCountdown(0L))
        assertEquals("00 : 00", formatCountdown(-10L))
        assertEquals("00 : 05", formatCountdown(5L))
        assertEquals("10 : 00", formatCountdown(600L))
        assertEquals("120 : 00", formatCountdown(7200L))
        assertEquals("10 : 00", LockStateManager.formatCountdown(600L))
        assertEquals("480 : 00", LockStateManager.formatCountdown(8 * 3600L))
        assertEquals("1439 : 59", LockStateManager.formatCountdown(24 * 3600L - 1L))
    }

    // --- OOBE step navigation & destination routing tests ---

    @Test
    fun oobeStepHelpers_clampAndNavigateWithinBounds() {
        assertEquals(OOBE_STEP_WELCOME, clampOobeStep(-10))
        assertEquals(OOBE_STEP_WELCOME, clampOobeStep(0))
        assertEquals(OOBE_STEP_ACCESSIBILITY, clampOobeStep(1))
        assertEquals(OOBE_STEP_OPTIONAL, clampOobeStep(2))
        assertEquals(OOBE_STEP_OPTIONAL, clampOobeStep(99))

        assertEquals(OOBE_STEP_ACCESSIBILITY, nextOobeStep(OOBE_STEP_WELCOME))
        assertEquals(OOBE_STEP_OPTIONAL, nextOobeStep(OOBE_STEP_ACCESSIBILITY))
        assertEquals(OOBE_STEP_OPTIONAL, nextOobeStep(OOBE_STEP_OPTIONAL))
        assertEquals(OOBE_STEP_WELCOME, previousOobeStep(OOBE_STEP_WELCOME))
        assertEquals(OOBE_STEP_WELCOME, previousOobeStep(OOBE_STEP_ACCESSIBILITY))
        assertEquals(OOBE_STEP_ACCESSIBILITY, previousOobeStep(OOBE_STEP_OPTIONAL))

        assertFalse(isLastOobeStep(OOBE_STEP_WELCOME))
        assertFalse(isLastOobeStep(OOBE_STEP_ACCESSIBILITY))
        assertTrue(isLastOobeStep(OOBE_STEP_OPTIONAL))
        assertTrue(isLastOobeStep(10))
    }

    @Test
    fun resolveAppDestination_lockAlwaysTakesPriorityOverOobeAndSetup() {
        assertEquals(
            AppDestination.LOCK,
            resolveAppDestination(isLocked = true, isOobeCompleted = false)
        )
        assertEquals(
            AppDestination.LOCK,
            resolveAppDestination(isLocked = true, isOobeCompleted = true)
        )
        assertEquals(
            AppDestination.OOBE,
            resolveAppDestination(isLocked = false, isOobeCompleted = false)
        )
        assertEquals(
            AppDestination.SETUP,
            resolveAppDestination(isLocked = false, isOobeCompleted = true)
        )
    }

    // --- LockStateManager.computeScheduleWindow & classifySchedule tests ---

    @Test
    fun computeScheduleWindow_sameDayFutureStartAndEnd() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 5, 1, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        val result = LockStateManager.computeScheduleWindow(
            startHour = 14,
            startMinute = 15,
            endHour = 15,
            endMinute = 45,
            nowMillis = now,
            zoneId = zone
        )

        assertNotNull(result)
        val expectedStart = ZonedDateTime.of(2026, 5, 1, 14, 15, 0, 0, zone).toInstant().toEpochMilli()
        val expectedEnd = ZonedDateTime.of(2026, 5, 1, 15, 45, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedStart, result!!.startTimestamp)
        assertEquals(expectedEnd, result.endTimestamp)
        assertEquals(14, result.startHour)
        assertEquals(15, result.startMinute)
        assertEquals(15, result.endHour)
        assertEquals(45, result.endMinute)
    }

    @Test
    fun computeScheduleWindow_overnightEndAdvancesToNextDay() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 5, 1, 22, 0, 0, 0, zone).toInstant().toEpochMilli()

        val result = LockStateManager.computeScheduleWindow(
            startHour = 23,
            startMinute = 0,
            endHour = 0,
            endMinute = 30,
            nowMillis = now,
            zoneId = zone
        )

        assertNotNull(result)
        val expectedStart = ZonedDateTime.of(2026, 5, 1, 23, 0, 0, 0, zone).toInstant().toEpochMilli()
        val expectedEnd = ZonedDateTime.of(2026, 5, 2, 0, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedStart, result!!.startTimestamp)
        assertEquals(expectedEnd, result.endTimestamp)
        assertEquals(90 * 60_000L, result.endTimestamp - result.startTimestamp)
    }

    @Test
    fun computeScheduleWindow_pastOrEqualStartRollsToTomorrow() {
        val zone = ZoneId.of("Asia/Shanghai")
        val nowAfterStart = ZonedDateTime.of(2026, 5, 1, 15, 0, 0, 0, zone).toInstant().toEpochMilli()

        val pastResult = LockStateManager.computeScheduleWindow(
            startHour = 14,
            startMinute = 0,
            endHour = 15,
            endMinute = 30,
            nowMillis = nowAfterStart,
            zoneId = zone
        )

        assertNotNull(pastResult)
        assertEquals(
            ZonedDateTime.of(2026, 5, 2, 14, 0, 0, 0, zone).toInstant().toEpochMilli(),
            pastResult!!.startTimestamp
        )
        assertEquals(
            ZonedDateTime.of(2026, 5, 2, 15, 30, 0, 0, zone).toInstant().toEpochMilli(),
            pastResult.endTimestamp
        )

        // Exact-now start must also roll to tomorrow (startMillis <= nowMillis)
        val exactStartNow = ZonedDateTime.of(2026, 5, 1, 14, 0, 0, 0, zone).toInstant().toEpochMilli()
        val exactResult = LockStateManager.computeScheduleWindow(
            startHour = 14,
            startMinute = 0,
            endHour = 15,
            endMinute = 0,
            nowMillis = exactStartNow,
            zoneId = zone
        )

        assertNotNull(exactResult)
        assertEquals(
            ZonedDateTime.of(2026, 5, 2, 14, 0, 0, 0, zone).toInstant().toEpochMilli(),
            exactResult!!.startTimestamp
        )
        assertEquals(
            ZonedDateTime.of(2026, 5, 2, 15, 0, 0, 0, zone).toInstant().toEpochMilli(),
            exactResult.endTimestamp
        )
    }

    @Test
    fun computeScheduleWindow_pastStartWithOvernightEndRollsBothDays() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 5, 1, 23, 30, 0, 0, zone).toInstant().toEpochMilli()

        val result = LockStateManager.computeScheduleWindow(
            startHour = 23,
            startMinute = 0,
            endHour = 0,
            endMinute = 30,
            nowMillis = now,
            zoneId = zone
        )

        assertNotNull(result)
        assertEquals(
            ZonedDateTime.of(2026, 5, 2, 23, 0, 0, 0, zone).toInstant().toEpochMilli(),
            result!!.startTimestamp
        )
        assertEquals(
            ZonedDateTime.of(2026, 5, 3, 0, 30, 0, 0, zone).toInstant().toEpochMilli(),
            result.endTimestamp
        )
    }

    @Test
    fun computeScheduleWindow_equalStartAndEndReturnsNull() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 5, 1, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertNull(LockStateManager.computeScheduleWindow(12, 0, 12, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(0, 0, 0, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(23, 59, 23, 59, now, zone))
    }

    @Test
    fun computeScheduleWindow_invalidHourOrMinuteReturnsNull() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 5, 1, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertNull(LockStateManager.computeScheduleWindow(-1, 0, 12, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(24, 0, 12, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, -1, 12, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, 60, 12, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, 0, -1, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, 0, 24, 0, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, 0, 12, -1, now, zone))
        assertNull(LockStateManager.computeScheduleWindow(10, 0, 12, 60, now, zone))
    }

    @Test
    fun classifySchedule_distinguishesPendingActiveAndExpired() {
        val start = 1_700_000_000_000L
        val end = start + 3_600_000L
        val schedule = ScheduledLock(
            startTimestamp = start,
            endTimestamp = end,
            startHour = 22,
            startMinute = 0,
            endHour = 23,
            endMinute = 0
        )

        assertEquals(ScheduleStatus.PENDING, LockStateManager.classifySchedule(schedule, start - 1L))
        assertEquals(ScheduleStatus.ACTIVE, LockStateManager.classifySchedule(schedule, start))
        assertEquals(ScheduleStatus.ACTIVE, LockStateManager.classifySchedule(schedule, start + 1_800_000L))
        assertEquals(ScheduleStatus.ACTIVE, LockStateManager.classifySchedule(schedule, end - 1L))
        assertEquals(ScheduleStatus.EXPIRED, LockStateManager.classifySchedule(schedule, end))
        assertEquals(ScheduleStatus.EXPIRED, LockStateManager.classifySchedule(schedule, end + 60_000L))

        val malformed = schedule.copy(endTimestamp = start)
        assertEquals(ScheduleStatus.EXPIRED, LockStateManager.classifySchedule(malformed, start - 1_000L))
    }
}
