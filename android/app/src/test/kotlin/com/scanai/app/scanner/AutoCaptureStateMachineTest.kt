package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureStateMachineTest {

  private fun makeDocGrid(base: Int, stripe: Int): IntArray {
    return IntArray(256) { idx ->
      if ((idx / 16) % 2 == 0) base else stripe
    }
  }

  @Test
  fun autoCapture_triggersMultiplePagesContinuouslyWithoutDuplicates() {
    val sm = AutoCaptureStateMachine(
      holdDurationMs = 800L,
      postCaptureCooldownMs = 1000L,
      maxSteadyDiff = 7.5f,
      minSwapDiffFromCaptured = 15.0f,
    )

    val page1 = makeDocGrid(base = 220, stripe = 130)
    val page2 = makeDocGrid(base = 170, stripe = 90)
    val darkDesk = IntArray(256) { 30 }

    // Dark featureless frame must not trigger
    assertFalse(sm.onFrame(darkDesk, 100L, false).shouldCapture)
    assertFalse(sm.onFrame(darkDesk, 1200L, false).shouldCapture)

    // Hold steady on Page 1 -> first steady frame at 2400ms, triggers Shot 1 after 800ms (3250ms)
    assertFalse(sm.onFrame(page1, 2000L, false).shouldCapture)
    val mid = sm.onFrame(page1, 2400L, false)
    assertEquals(AutoCapturePhase.HOLDING_STEADY, mid.phase)
    assertFalse(mid.shouldCapture)

    val shot1 = sm.onFrame(page1, 3250L, false)
    assertTrue("Expected Page 1 auto-capture", shot1.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, shot1.phase)

    // Holding on the SAME Page 1 must NEVER fire duplicate shots
    assertFalse(sm.onFrame(page1, 3500L, false).shouldCapture)
    assertFalse(sm.onFrame(page1, 4500L, false).shouldCapture)
    assertFalse(sm.onFrame(page1, 6000L, false).shouldCapture)

    // Swap to Page 2 -> unlocks WAITING_FOR_NEXT_PAGE -> steady hold -> triggers Shot 2!
    val swapFrame = sm.onFrame(page2, 6200L, false)
    assertFalse(swapFrame.shouldCapture)
    assertEquals(AutoCapturePhase.SEARCHING, swapFrame.phase)

    assertFalse(sm.onFrame(page2, 6400L, false).shouldCapture)
    val shot2 = sm.onFrame(page2, 7300L, false)
    assertTrue("Expected Page 2 auto-capture", shot2.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, shot2.phase)

    // Swap back to Page 3 (page1 pattern) -> triggers Shot 3 continuously!
    assertFalse(sm.onFrame(page1, 8600L, false).shouldCapture)
    assertFalse(sm.onFrame(page1, 8800L, false).shouldCapture)
    val shot3 = sm.onFrame(page1, 9700L, false)
    assertTrue("Expected Page 3 auto-capture", shot3.shouldCapture)
  }

  @Test
  fun manualCapture_preventsImmediateAutoDuplicate() {
    val sm = AutoCaptureStateMachine(holdDurationMs = 800L, postCaptureCooldownMs = 1000L)
    val page1 = makeDocGrid(base = 215, stripe = 125)

    sm.onFrame(page1, 1000L, false)
    sm.notifyManualCapture(1200L, page1)

    val afterManual = sm.onFrame(page1, 2500L, false)
    assertFalse(afterManual.shouldCapture)
    assertEquals(AutoCapturePhase.WAITING_FOR_NEXT_PAGE, afterManual.phase)
  }
}
