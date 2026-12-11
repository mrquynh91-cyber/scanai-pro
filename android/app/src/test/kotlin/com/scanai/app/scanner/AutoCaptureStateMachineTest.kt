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
    )
    assertFalse(sm.onFrame(blankWall, 3000L, false).shouldCapture)
    assertFalse(sm.onFrame(blankWall, 4200L, false).shouldCapture)
  }

  @Test
  fun samePageWithExposureShiftOrHandWaveNeverCapturesDuplicate() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val pageA = makePageA(0)
    val pageAEBrighter = makePageA(+22) // CameraX auto-exposure jump!
    val handMoving = AutoCaptureFrameMetrics(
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

    // Even if user's hand briefly passes across camera and uncovers the EXACT SAME Page 1,
    // NCC anti-duplicate lock must STILL block re-capturing Page 1!
    assertFalse(sm.onFrame(handMoving, 4800L, false).shouldCapture)
    assertFalse(sm.onFrame(handMoving, 5000L, false).shouldCapture)
    assertFalse(sm.onFrame(handMoving, 5200L, false).shouldCapture)
    val backOnSamePage = sm.onFrame(pageA, 5600L, false)
    assertFalse(backOnSamePage.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, backOnSamePage.phase)
    assertFalse(sm.onFrame(pageA, 6800L, false).shouldCapture)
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
