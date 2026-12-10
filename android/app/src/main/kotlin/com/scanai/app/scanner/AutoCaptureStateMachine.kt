package com.scanai.app.scanner

import kotlin.math.abs
import kotlin.math.sqrt

enum class AutoCapturePhase {
  SEARCHING,
  HOLDING_STEADY,
  WAITING_FOR_NEXT_PAGE,
}

data class AutoCaptureDecision(
  val phase: AutoCapturePhase,
  val holdProgress: Float,
  val shouldCapture: Boolean,
  val hintText: String,
)

/**
 * Pure-Kotlin real-time Auto-Capture state machine for multi-page continuous scanning.
 *
 * Uses a tiny 16x16 luma grid (256 ints) sampled from CameraX ImageAnalysis frames:
 * 1. Verifies a bright, textured document region is present (ignores dark table / lens cover).
 * 2. Detects steady hold (~850ms) and triggers automatic capture.
 * 3. After each capture, enters WAITING_FOR_NEXT_PAGE until the user swaps the sheet (scene changes
 *    meaningfully from the captured page), preventing duplicate shots while NEVER exiting the camera.
 */
class AutoCaptureStateMachine(
  private val holdDurationMs: Long = 850L,
  private val postCaptureCooldownMs: Long = 1000L,
  private val maxSteadyDiff: Float = 7.5f,
  private val minSwapDiffFromCaptured: Float = 11.5f,
  private val minBrightMean: Float = 72f,
  private val minLumaStdDev: Float = 14f,
) {
  private var phase: AutoCapturePhase = AutoCapturePhase.SEARCHING
  private var prevGrid: IntArray? = null
  private var lastCapturedGrid: IntArray? = null
  private var steadyStartMs: Long = 0L
  private var lastCaptureMs: Long = 0L
  private var pageSwapDetected: Boolean = false

  fun reset() {
    phase = AutoCapturePhase.SEARCHING
    prevGrid = null
    lastCapturedGrid = null
    steadyStartMs = 0L
    lastCaptureMs = 0L
    pageSwapDetected = false
  }

  fun notifyManualCapture(nowMs: Long, currentGrid: IntArray? = null) {
    lastCaptureMs = nowMs
    lastCapturedGrid = currentGrid?.copyOf() ?: prevGrid?.copyOf()
    steadyStartMs = 0L
    pageSwapDetected = false
    phase = AutoCapturePhase.WAITING_FOR_NEXT_PAGE
  }

  fun onFrame(grid: IntArray, nowMs: Long, isCaptureBusy: Boolean): AutoCaptureDecision {
    if (grid.isEmpty()) {
      return AutoCaptureDecision(AutoCapturePhase.SEARCHING, 0f, false, "Đưa tài liệu vào khung hình")
    }
    if (isCaptureBusy) {
      steadyStartMs = 0L
      return AutoCaptureDecision(phase, 0f, false, "Đang lưu ảnh...")
    }

    val prev = prevGrid
    val frameDiff = if (prev != null && prev.size == grid.size) meanAbsDiff(prev, grid) else 99f
    prevGrid = grid.copyOf()

    // Check whether the frame actually looks like a document (sufficient brightness + ink/edge contrast)
    val (meanLuma, stdDev) = computeMeanAndStdDev(grid)
    val looksLikeDocument = meanLuma >= minBrightMean && stdDev >= minLumaStdDev

    if (phase == AutoCapturePhase.WAITING_FOR_NEXT_PAGE) {
      val elapsedSinceShot = nowMs - lastCaptureMs
      val capGrid = lastCapturedGrid
      val diffFromCaptured =
        if (capGrid != null && capGrid.size == grid.size) meanAbsDiff(capGrid, grid) else 99f

      if (diffFromCaptured >= minSwapDiffFromCaptured) {
        pageSwapDetected = true
      }

      if (elapsedSinceShot >= postCaptureCooldownMs && pageSwapDetected) {
        phase = AutoCapturePhase.SEARCHING
        steadyStartMs = 0L
      } else {
        return AutoCaptureDecision(
          phase = AutoCapturePhase.WAITING_FOR_NEXT_PAGE,
          holdProgress = 0f,
          shouldCapture = false,
          hintText = "Đổi sang tờ giấy tiếp theo...",
        )
      }
    }

    if (!looksLikeDocument) {
      phase = AutoCapturePhase.SEARCHING
      steadyStartMs = 0L
      return AutoCaptureDecision(
        phase = AutoCapturePhase.SEARCHING,
        holdProgress = 0f,
        shouldCapture = false,
        hintText = "Đưa trang tài liệu vào giữa khung",
      )
    }

    if (frameDiff <= maxSteadyDiff) {
      if (steadyStartMs == 0L) {
        steadyStartMs = nowMs
      }
      val heldMs = (nowMs - steadyStartMs).coerceAtLeast(0L)
      val progress = (heldMs.toFloat() / holdDurationMs.toFloat()).coerceIn(0f, 1f)
      if (heldMs >= holdDurationMs) {
        lastCaptureMs = nowMs
        lastCapturedGrid = grid.copyOf()
        steadyStartMs = 0L
        pageSwapDetected = false
        phase = AutoCapturePhase.WAITING_FOR_NEXT_PAGE
        return AutoCaptureDecision(
          phase = AutoCapturePhase.WAITING_FOR_NEXT_PAGE,
          holdProgress = 1f,
          shouldCapture = true,
          hintText = "Đang chụp tự động...",
        )
      }
      phase = AutoCapturePhase.HOLDING_STEADY
      return AutoCaptureDecision(
        phase = AutoCapturePhase.HOLDING_STEADY,
        holdProgress = progress,
        shouldCapture = false,
        hintText = "Giữ yên máy để tự động chụp...",
      )
    } else {
      phase = AutoCapturePhase.SEARCHING
      steadyStartMs = 0L
      return AutoCaptureDecision(
        phase = AutoCapturePhase.SEARCHING,
        holdProgress = 0f,
        shouldCapture = false,
        hintText = "Giữ chắc tay để tự động chụp",
      )
    }
  }

  companion object {
    fun meanAbsDiff(a: IntArray, b: IntArray): Float {
      val n = minOf(a.size, b.size)
      if (n == 0) return 0f
      var sum = 0L
      for (i in 0 until n) {
        sum += abs(a[i] - b[i])
      }
      return sum.toFloat() / n.toFloat()
    }

    fun computeMeanAndStdDev(grid: IntArray): Pair<Float, Float> {
      if (grid.isEmpty()) return 0f to 0f
      var sum = 0.0
      for (v in grid) sum += v
      val mean = sum / grid.size
      var sq = 0.0
      for (v in grid) {
        val d = v - mean
        sq += d * d
      }
      return mean.toFloat() to sqrt(sq / grid.size).toFloat()
    }
  }
}
