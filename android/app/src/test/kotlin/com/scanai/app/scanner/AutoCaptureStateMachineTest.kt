package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureStateMachineTest {

  private fun makePageA(brightnessOffset: Int = 0): AutoCaptureFrameMetrics {
    // Horizontal striped header + left-column ink layout
    val grid = IntArray(256) { idx ->
      val y = idx / 16
      val x = idx % 16
      val base = if (y in 2..4 || (x < 7 && y % 2 == 0)) 115 else 225
      (base + brightnessOffset).coerceIn(0, 255)
    }
    return AutoCaptureFrameMetrics(grid, whitePaperFraction = 0.55f, textEdgeCount = 85)
  }

  private fun makePageB(): AutoCaptureFrameMetrics {
    // Completely different page layout: vertical right-side block + bottom signature rows
    val grid = IntArray(256) { idx ->
      val y = idx / 16
      val x = idx % 16
      if (x in 10..13 || y in 11..13) 105 else 230
    }
    return AutoCaptureFrameMetrics(grid, whitePaperFraction = 0.52f, textEdgeCount = 72)
  }

  @Test
  fun emptyBlueDeskAndBlankWallNeverTriggerAutoCapture() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L)

    // 1. Empty blue desk with overhead ceiling lamp glare (has luma contrast, but 0% neutral white paper & 0 text edges!)
    val blueDeskWithGlare = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if (idx % 17 == 0) 210 else 95 },
      whitePaperFraction = 0.02f,
      textEdgeCount = 2,
    )
    assertFalse(sm.onFrame(blueDeskWithGlare, 1000L, false).shouldCapture)
    assertFalse(sm.onFrame(blueDeskWithGlare, 1500L, false).shouldCapture)
    assertFalse(sm.onFrame(blueDeskWithGlare, 2600L, false).shouldCapture)

    // 2. Blank white wall (high whitePaperFraction, but 0 text edges!)
    val blankWall = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { 220 },
      whitePaperFraction = 0.98f,
      textEdgeCount = 0,
      smoothWhiteFraction = 0.95f,
    )
    assertFalse(sm.onFrame(blankWall, 3000L, false).shouldCapture)
    assertFalse(sm.onFrame(blankWall, 4200L, false).shouldCapture)

    // 3. Silver/gray Dell laptop keyboard (measured real metrics: whiteFrac=0.058, smoothWhite=0.011, edges=33)
    val laptopKeyboard = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if ((idx / 16 + idx % 16) % 2 == 0) 148 else 92 },
      whitePaperFraction = 0.058f,
      textEdgeCount = 33,
      smoothWhiteFraction = 0.011f,
    )
    assertFalse(sm.onFrame(laptopKeyboard, 5000L, false).shouldCapture)
    assertFalse(sm.onFrame(laptopKeyboard, 5500L, false).shouldCapture)
    assertFalse(sm.onFrame(laptopKeyboard, 6600L, false).shouldCapture)
  }

  @Test
  fun samePageWithExposureShiftOrBriefShadowNeverCapturesDuplicate() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val pageA = makePageA(0)
    val pageAEBrighter = makePageA(+22) // CameraX auto-exposure jump!
    val briefShadow = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if (idx % 3 == 0) 60 else 140 },
      whitePaperFraction = 0.05f,
      textEdgeCount = 4,
    )

    // Capture Page 1 once
    assertFalse(sm.onFrame(pageA, 1000L, false).shouldCapture)
    assertFalse(sm.onFrame(pageA, 1200L, false).shouldCapture)
    assertTrue("Page 1 must auto-capture once", sm.onFrame(pageA, 2100L, false).shouldCapture)

    // Auto-exposure brightness shift on the SAME Page 1 must NEVER trigger duplicate!
    assertFalse(sm.onFrame(pageAEBrighter, 2400L, false).shouldCapture)
    assertFalse(sm.onFrame(pageAEBrighter, 3500L, false).shouldCapture)
    assertFalse(sm.onFrame(pageAEBrighter, 4600L, false).shouldCapture)

    // A brief 1-frame shadow / hand edge passing across camera must NOT unlock WAITING_FOR_NEXT_PAGE!
    assertFalse(sm.onFrame(briefShadow, 4800L, false).shouldCapture)
    val backOnSamePage = sm.onFrame(pageA, 5000L, false)
    assertFalse(backOnSamePage.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, backOnSamePage.phase)
    assertFalse(sm.onFrame(pageA, 6200L, false).shouldCapture)
  }

  @Test
  fun sixConsecutiveIdenticalTemplateEmsReceiptsInSameDeskSpotAllCaptureCleanly() {
    // Reproduces exact bug from user clip 2.mp4:
    // Scanning 6 consecutive EMS receipts (same white rectangle silhouette on same blue desk!)
    // Pages 1->2->3->4->5->6 MUST ALL capture without coarse 16x16 NCC blocking Page 5 & Page 6!
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val emsTemplate = makePageA(0) // identical coarse 16x16 white-on-blue silhouette
    val emptyBlueDesk = AutoCaptureFrameMetrics(IntArray(256) { 88 }, whitePaperFraction = 0.01f, textEdgeCount = 1)
    val flipMotionFrame1 = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if (idx % 16 < 8) 215 else 95 },
      whitePaperFraction = 0.35f,
      textEdgeCount = 24,
    )
    val flipMotionFrame2 = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if (idx / 16 < 8) 90 else 210 },
      whitePaperFraction = 0.32f,
      textEdgeCount = 20,
    )
    val flipMotionFrame3 = AutoCaptureFrameMetrics(
      lumaGrid = IntArray(256) { idx -> if ((idx / 16 + idx % 16) % 2 == 0) 100 else 220 },
      whitePaperFraction = 0.30f,
      textEdgeCount = 28,
    )

    var now = 1000L
    var capturedCount = 0

    for (pageIdx in 1..6) {
      // Settle current EMS receipt in the exact same spot
      assertFalse("Page $pageIdx initial settle", sm.onFrame(emsTemplate, now, false).shouldCapture)
      now += 150L
      assertFalse("Page $pageIdx steady start", sm.onFrame(emsTemplate, now, false).shouldCapture)
      now += 900L
      val shot = sm.onFrame(emsTemplate, now, false)
      assertTrue("Page $pageIdx MUST auto-capture (failed on page $pageIdx!)", shot.shouldCapture)
      capturedCount++

      if (pageIdx < 6) {
        if (pageIdx % 2 == 1) {
          // Odd transitions: lift old EMS sheet off blue desk (bare desk visible for 2 frames), then place next EMS sheet
          now += 400L
          assertFalse(sm.onFrame(emptyBlueDesk, now, false).shouldCapture)
          now += 300L
          assertFalse(sm.onFrame(emptyBlueDesk, now, false).shouldCapture)
          now += 500L // past cooldown
          assertFalse(sm.onFrame(emptyBlueDesk, now, false).shouldCapture)
        } else {
          // Even transitions: flip stapled page in-place (paper stays in frame, active flip motion for 3 frames!)
          now += 350L
          assertFalse(sm.onFrame(flipMotionFrame1, now, false).shouldCapture)
          now += 350L
          assertFalse(sm.onFrame(flipMotionFrame2, now, false).shouldCapture)
          now += 450L
          assertFalse(sm.onFrame(flipMotionFrame3, now, false).shouldCapture)
        }
        now += 200L
      }
    }

    assertEquals("All 6 consecutive same-template EMS receipts must capture", 6, capturedCount)

    // Holding on Page 6 afterwards without swapping must NOT capture a 7th duplicate!
    now += 1500L
    assertFalse(sm.onFrame(emsTemplate, now, false).shouldCapture)
    now += 1200L
    assertFalse(sm.onFrame(emsTemplate, now, false).shouldCapture)
  }

  @Test
  fun realPageSwapCapturesPage1ThenPage2CleanlyOnceEach() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val page1 = makePageA()
    val page2 = makePageB()
    val emptyDesk = AutoCaptureFrameMetrics(IntArray(256) { 90 }, whitePaperFraction = 0.0f, textEdgeCount = 0)

    // Page 1 steady hold -> captures once
    assertFalse(sm.onFrame(page1, 1000L, false).shouldCapture)
    assertFalse(sm.onFrame(page1, 1200L, false).shouldCapture)
    assertTrue("Expected Page 1 auto-capture", sm.onFrame(page1, 2100L, false).shouldCapture)

    // User lifts Page 1 (empty desk visible) and puts down Page 2
    assertFalse(sm.onFrame(emptyDesk, 2500L, false).shouldCapture)
    assertFalse(sm.onFrame(emptyDesk, 2800L, false).shouldCapture)
    assertFalse(sm.onFrame(page2, 3300L, false).shouldCapture) // unlocks WAITING_FOR_NEXT_PAGE -> SEARCHING
    assertFalse(sm.onFrame(page2, 3500L, false).shouldCapture) // first steady frame
    assertTrue("Expected Page 2 auto-capture", sm.onFrame(page2, 4400L, false).shouldCapture)

    // Holding on Page 2 afterwards must NOT duplicate Page 2
    assertFalse(sm.onFrame(page2, 5800L, false).shouldCapture)
    assertFalse(sm.onFrame(page2, 7000L, false).shouldCapture)
  }

  @Test
  fun manualCapturePreventsImmediateAutoDuplicate() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val page1 = makePageA()

    sm.onFrame(page1, 1000L, false)
    sm.notifyManualCapture(1200L, page1.lumaGrid)

    val afterManual = sm.onFrame(page1, 2500L, false)
    assertFalse(afterManual.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, afterManual.phase)
  }
}
