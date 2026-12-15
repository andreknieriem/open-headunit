package com.andrerinas.openheadunit.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherProjectionResumePolicyTest {

    @Test
    fun `non-launcher always resumes active projection when not in foreground or PiP`() {
        assertTrue(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = false,
                projectionForeground = false,
                isDefaultLauncher = false,
                userMovedToHome = false,
                coveredByOtherApp = false
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = false,
                isPiPActive = false,
                projectionForeground = false,
                isDefaultLauncher = false,
                userMovedToHome = false,
                coveredByOtherApp = true
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = true,
                projectionForeground = false,
                isDefaultLauncher = false,
                userMovedToHome = false,
                coveredByOtherApp = true
            )
        )
    }

    @Test
    fun `default launcher passes straight back to projection after a foreign app covered it`() {
        assertTrue(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = false,
                isChangingConfigurations = false,
                isPiPActive = false,
                userMovedToHome = false,
                mainActivityForeground = false
            )
        )
        assertTrue(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = false,
                projectionForeground = false,
                isDefaultLauncher = true,
                userMovedToHome = false,
                coveredByOtherApp = true
            )
        )
    }

    @Test
    fun `default launcher stays on home when user moved projection to background or pressed home directly`() {
        // Explicit "Move to background" / "Return to app home": onStop must not mark covered.
        assertFalse(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = false,
                isChangingConfigurations = false,
                isPiPActive = false,
                userMovedToHome = true,
                mainActivityForeground = false
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = false,
                projectionForeground = false,
                isDefaultLauncher = true,
                userMovedToHome = true,
                coveredByOtherApp = true
            )
        )

        // Direct HOME press from projection: MainActivity resumes before projection onStop.
        assertFalse(
            LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = false,
                projectionForeground = false,
                isDefaultLauncher = true,
                userMovedToHome = false,
                coveredByOtherApp = false
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = false,
                isChangingConfigurations = false,
                isPiPActive = false,
                userMovedToHome = false,
                mainActivityForeground = true
            )
        )
    }

    @Test
    fun `onStop does not mark covered when finishing, changing config, or in PiP`() {
        assertFalse(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = true,
                isChangingConfigurations = false,
                isPiPActive = false,
                userMovedToHome = false,
                mainActivityForeground = false
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = false,
                isChangingConfigurations = true,
                isPiPActive = false,
                userMovedToHome = false,
                mainActivityForeground = false
            )
        )
        assertFalse(
            LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = false,
                isChangingConfigurations = false,
                isPiPActive = true,
                userMovedToHome = false,
                mainActivityForeground = false
            )
        )
    }
}
