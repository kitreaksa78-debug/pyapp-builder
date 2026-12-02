package com.example.poolaimassist

import android.content.Context
import android.content.Intent
import android.widget.Switch
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppBehaviorTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `F1 permission flow displays controls and error when overlay permission missing`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_grant_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_start_aim_assist").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_stop_aim_assist").assertIsDisplayed()
        composeRule.onNodeWithTag("service_status_card").assertIsDisplayed()

        // Clicking START AIM ASSIST without overlay permission shows clear error banner
        composeRule.onNodeWithTag("btn_start_aim_assist").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("error_banner").assertIsDisplayed()

        // Clicking TEST UPLOAD SCREENSHOT opens Upload & Verification Lab with both upload buttons
        composeRule.onNodeWithTag("btn_test_upload_image").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_pick_screenshot").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_browse_image").assertIsDisplayed()
    }

    @Test
    fun `F2 foreground service stop intent clears running state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OverlayServiceStateHolder.updateRunning(true)

        val controller = Robolectric.buildService(
            OverlayService::class.java,
            OverlayService.createStopIntent(context)
        ).create().startCommand(0, 0)

        assertFalse(OverlayServiceStateHolder.isRunning.value)
        assertEquals(ServiceState.IDLE, OverlayServiceStateHolder.telemetry.value.state)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
    }

    @Test
    fun `F3 menu drag clamping collapse expand auto-all and save restore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CalibrationStore(context)

        var savedSettings: AimAssistSettings? = null
        var dragDelta = 0 to 0
        var stopCalled = false

        val panel = ControlPanelView(
            context = context,
            initialSettings = AimAssistSettings().withAllFeatures(true),
            initialCollapsed = false,
            onSettingsChanged = {},
            onSaveClicked = { savedSettings = it; store.saveSettings(it) },
            onCalibrateClicked = {},
            onStopClicked = { stopCalled = true },
            onDragMoved = { dx, dy -> dragDelta = dx to dy },
            onCollapseChanged = {}
        )

        // Test boundary clamping
        val (cx, cy) = ControlPanelView.clampPosition(
            x = 2000,
            y = -50,
            viewWidth = 250,
            viewHeight = 320,
            screenWidth = 1080,
            screenHeight = 1920
        )
        assertEquals(830, cx)
        assertEquals(0, cy)

        // Test AUTO ALL off & individual toggle on
        panel.toggleAutoAll(false)
        assertFalse(panel.settings.autoAll)
        assertFalse(panel.settings.autoAim)
        assertFalse(panel.settings.cushionPrediction)

        val autoAimSwitch = panel.findViewWithTag<Switch>("switch_auto_aim")
        autoAimSwitch.isChecked = true
        assertTrue(panel.settings.autoAim)
        assertFalse(panel.settings.autoAll)

        // Test SAVE persists and collapses menu
        panel.saveButton.performClick()
        assertNotNull(savedSettings)
        assertTrue(panel.isCollapsed)

        val restored = store.loadSettings()
        assertTrue(restored.autoAim)
        assertFalse(restored.autoAll)

        // Test expand and STOP
        panel.setCollapsedState(false)
        assertFalse(panel.isCollapsed)
        panel.stopButton.performClick()
        assertTrue(stopCalled)
    }

    @Test
    fun `F4 calibration store prevents mixing stale calibration with changed table layout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CalibrationStore(context)
        val calibratedTable = RectBounds(100f, 100f, 900f, 500f)
        val pockets = listOf(
            Pt(100f, 100f), Pt(500f, 100f), Pt(900f, 100f),
            Pt(900f, 500f), Pt(500f, 500f), Pt(100f, 500f)
        )
        store.savePocketCalibration(pockets, 1080, 1920, calibratedTable)

        val matchingTable = DetectedTable(
            bounds = RectBounds(105f, 102f, 898f, 498f),
            feltColorArgb = 0, feltHue = 180f, feltSaturation = 0.8f, feltValue = 0.5f,
            confidence = 0.9f, isValid = true, aspectRatio = 2f
        )
        assertNotNull(store.loadValidCalibration(1080, 1920, matchingTable))

        val shiftedTable = matchingTable.copy(bounds = RectBounds(260f, 220f, 1020f, 610f))
        assertNull(store.loadValidCalibration(1080, 1920, shiftedTable))
    }
}
