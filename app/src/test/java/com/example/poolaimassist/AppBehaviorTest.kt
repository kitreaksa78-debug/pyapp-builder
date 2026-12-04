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
    fun `F3 menu drag clamping collapse expand two modes and save restore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CalibrationStore(context)

        var savedSettings: AimAssistSettings? = null
        var dragDelta = 0 to 0
        var stopCalled = false

        val panel = ControlPanelView(
            context = context,
            initialSettings = AimAssistSettings(whiteAimLineMode = true, localContactMode = true),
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

        // Verify ONLY the two requested mode switches exist in floating panel
        val whiteAimSwitch = panel.findViewWithTag<Switch>("switch_white_aim_line_mode")
        val localContactSwitch = panel.findViewWithTag<Switch>("switch_local_contact_mode")
        assertNotNull(whiteAimSwitch)
        assertNotNull(localContactSwitch)
        assertNull(panel.findViewWithTag<Switch>("switch_ball_detection"))
        assertNull(panel.findViewWithTag<Switch>("switch_auto_all"))

        localContactSwitch.isChecked = false
        assertTrue(panel.settings.whiteAimLineMode)
        assertFalse(panel.settings.localContactMode)

        // Test SAVE persists and collapses menu
        panel.saveButton.performClick()
        assertNotNull(savedSettings)
        assertTrue(panel.isCollapsed)

        val restored = store.loadSettings()
        assertTrue(restored.whiteAimLineMode)
        assertFalse(restored.localContactMode)

        // Test expand and STOP
        panel.setCollapsedState(false)
        assertFalse(panel.isCollapsed)
        panel.stopButton.performClick()
        assertTrue(stopCalled)
    }

    @Test
    fun `F4 calibration store defaults to 1600x720 preset and saves custom 4-corner layout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CalibrationStore(context)
        store.resetToPhone1600x720Preset()

        val defaultCorners = store.loadTableCorners()
        assertEquals(1600, defaultCorners.referenceWidth)
        assertEquals(720, defaultCorners.referenceHeight)
        assertEquals(319f, defaultCorners.p1TopLeft.x, 0.5f)
        assertEquals(150f, defaultCorners.p1TopLeft.y, 0.5f)
        assertEquals(1329f, defaultCorners.p4TopRight.x, 0.5f)
        assertEquals(157f, defaultCorners.p4TopRight.y, 0.5f)

        val custom = TableCorners(
            p1TopLeft = Pt(310f, 145f),
            p2BottomLeft = Pt(312f, 670f),
            p3BottomRight = Pt(1310f, 672f),
            p4TopRight = Pt(1320f, 150f),
            referenceWidth = 1600,
            referenceHeight = 720
        )
        store.saveTableCorners(custom)
        assertTrue(store.hasCustomCorners())
        val loaded = store.loadTableCorners()
        assertEquals(310f, loaded.p1TopLeft.x, 0.5f)
        assertEquals(1310f, loaded.p3BottomRight.x, 0.5f)

        store.resetToPhone1600x720Preset()
        assertFalse(store.hasCustomCorners())
        assertEquals(319f, store.loadTableCorners().p1TopLeft.x, 0.5f)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun `F5 landscape 1600x720 metrics resolve landscape dimensions and clamp menu`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val metrics = DisplayMetricsHelper.resolve(context, wm)
        assertTrue("Expected landscape width > height, got ${metrics.width}x${metrics.height}", metrics.width > metrics.height)

        val (cx, cy) = ControlPanelView.clampPosition(
            x = 1550,
            y = 700,
            viewWidth = 500,
            viewHeight = 480,
            screenWidth = 1600,
            screenHeight = 720
        )
        assertEquals(1100, cx)
        assertEquals(240, cy)
    }

    @Test
    fun `F6 gemini diagnose button telemetry summary and diagnostic popup copy flow`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var diagnoseClicked = false

        val panel = ControlPanelView(
            context = context,
            initialSettings = AimAssistSettings(),
            initialCollapsed = false,
            onSettingsChanged = {},
            onSaveClicked = {},
            onCalibrateClicked = {},
            onStopClicked = {},
            onDragMoved = { _, _ -> },
            onCollapseChanged = {},
            onDiagnoseClicked = { diagnoseClicked = true }
        )

        panel.diagnoseButton.performClick()
        assertTrue(diagnoseClicked)
        assertTrue(panel.isCollapsed)

        val telemetry = GeminiScreenDiagnostics.buildTelemetrySummary(
            result = null,
            settings = AimAssistSettings(),
            sourceLabel = "Test Scene"
        )
        assertTrue(telemetry.contains("Test Scene"))

        var closeClicked = false
        val popup = AiDiagnosticOverlayView(
            context = context,
            onRescanClicked = {},
            onCloseClicked = { closeClicked = true },
            onDragMoved = { _, _ -> }
        )
        val sampleState = DiagnosticReportState.Success(
            sourceLabel = "Test",
            timestampMs = 1000L,
            reportText = "App មានបញ្ហា៖ គន្លងលោតខុសមុំ\nមកពី៖ រង្វង់តុខុសទីតាំង 12px",
            telemetrySummary = telemetry,
            modelUsed = "gemini-4-hydrogen"
        )
        popup.renderState(sampleState)
        val copyBtn = popup.findViewWithTag<android.widget.Button>("btn_overlay_copy_report")
        val closeBtn = popup.findViewWithTag<android.widget.Button>("btn_overlay_close_diag")
        assertNotNull(copyBtn)
        assertTrue(copyBtn.isEnabled)
        copyBtn.performClick()
        closeBtn.performClick()
        assertTrue(closeClicked)
    }

    @Test
    fun `F7 user gemini api key persistence ui controls and rest parser work cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CalibrationStore(context)
        store.clearUserGeminiApiKey()
        assertEquals("", store.loadUserGeminiApiKey())

        store.saveUserGeminiApiKey("  test-user-key-123  ")
        assertEquals("test-user-key-123", store.loadUserGeminiApiKey())
        store.clearUserGeminiApiKey()
        assertEquals("", store.loadUserGeminiApiKey())

        val sampleJson = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "text": "App មានបញ្ហា៖ តុមិនត្រួតស៊ី\nមកពី៖ រន្ធខៀវខុស 10px" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = GeminiScreenDiagnostics.parseGeminiRestResponseText(sampleJson)
        assertTrue(parsed.contains("App មានបញ្ហា"))
        assertTrue(parsed.contains("មកពី"))

        assertEquals("gemini-3.5-flash-lite", GeminiScreenDiagnostics.PRIMARY_DIRECT_MODEL)
        assertEquals("gemini-4-hydrogen", GeminiScreenDiagnostics.FALLBACK_DIRECT_MODEL)
        assertFalse(GeminiScreenDiagnostics.PRIMARY_DIRECT_MODEL.contains("2.5"))
        assertFalse(GeminiScreenDiagnostics.FALLBACK_DIRECT_MODEL.contains("2.5"))

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_gemini_api_key").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("input_gemini_api_key").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_save_gemini_key").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_clear_gemini_key").performScrollTo().assertIsDisplayed()
    }
}
