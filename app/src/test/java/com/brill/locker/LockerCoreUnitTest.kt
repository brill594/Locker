package com.brill.locker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    // --- LockViewModel.calculateRemainingSeconds tests ---

    @Test
    fun calculateRemainingSeconds_exactMinutesShowsFullMinute() {
        val now = 1_700_000_000_000L
        assertEquals(600L, LockViewModel.calculateRemainingSeconds(now + 600_000L, now))
        assertEquals(60L, LockViewModel.calculateRemainingSeconds(now + 60_000L, now))
    }

    @Test
    fun calculateRemainingSeconds_roundsUpPartialSeconds() {
        val now = 1_700_000_000_000L
        // 599.001s -> displays 10:00 (600s)
        assertEquals(600L, LockViewModel.calculateRemainingSeconds(now + 599_001L, now))
        // 599.000s -> displays 09:59 (599s)
        assertEquals(599L, LockViewModel.calculateRemainingSeconds(now + 599_000L, now))
        // Last second (1ms..1000ms) -> displays 00:01 (1s), never stuck on 00:00
        assertEquals(1L, LockViewModel.calculateRemainingSeconds(now + 1_000L, now))
        assertEquals(1L, LockViewModel.calculateRemainingSeconds(now + 500L, now))
        assertEquals(1L, LockViewModel.calculateRemainingSeconds(now + 1L, now))
    }

    @Test
    fun calculateRemainingSeconds_expiredReturnsZero() {
        val now = 1_700_000_000_000L
        assertEquals(0L, LockViewModel.calculateRemainingSeconds(now, now))
        assertEquals(0L, LockViewModel.calculateRemainingSeconds(now - 1L, now))
        assertEquals(0L, LockViewModel.calculateRemainingSeconds(now - 60_000L, now))
    }

    @Test
    fun calculateRemainingSeconds_handlesLongDurationsWithoutOverflow() {
        val now = 1_700_000_000_000L
        val fortyDaysMinutes = 40 * 24 * 60
        val unlockTimestamp = now + fortyDaysMinutes * 60_000L
        assertEquals(fortyDaysMinutes * 60L, LockViewModel.calculateRemainingSeconds(unlockTimestamp, now))
    }

    // --- LockViewModel.isLockTimestampActive tests ---

    @Test
    fun isLockTimestampActive_returnsTrueOnlyWhenInFuture() {
        val now = 1_700_000_000_000L
        assertTrue(LockViewModel.isLockTimestampActive(now + 1L, now))
        assertTrue(LockViewModel.isLockTimestampActive(now + 600_000L, now))
        assertFalse(LockViewModel.isLockTimestampActive(now, now))
        assertFalse(LockViewModel.isLockTimestampActive(now - 1L, now))
        assertFalse(LockViewModel.isLockTimestampActive(0L, now))
    }

    // --- AccessibilityBlocker.isAllowedSystemUiClass tests ---

    @Test
    fun isAllowedSystemUiClass_allowsPowerKeyguardVolumeAndBlocksShade() {
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.globalactions.GlobalActionsDialogLite"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.volume.VolumeDialogImpl"))
        assertTrue(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.biometrics.BiometricPrompt"))

        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass("com.android.systemui.shade.NotificationShadeWindowView"))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass("android.widget.FrameLayout"))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass(""))
        assertFalse(AccessibilityBlocker.isAllowedSystemUiClass(null))
    }
}
