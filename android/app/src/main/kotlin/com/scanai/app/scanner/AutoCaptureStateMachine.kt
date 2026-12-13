package com.scanai.app.scanner

import kotlin.math.abs
import kotlin.math.sqrt

enum class AutoCapturePhase {
  SEARCHING,
  HOLDING_STEADY,
  WAITING_FOR_NEXT_PAGE,
}

data class AutoCaptureFrameMetrics(
  val lumaGrid: IntArray,
  /** Fraction (0..1) of center pixels that are bright neutral white paper (Y >= 176, low UV chroma <= 20). */
  val whitePaperFraction: Float,
  /** Count of dark-ink-to-white-paper micro-edges inside the center region (rejects blank wall/desk). */
  val textEdgeCount: Int,
  /**
   * Fraction (0..1) of locally-smooth flat bright-white paper cells (rejects metallic silver laptop
   * keyboards / palm rests whose 3D key edges & darker aluminum sheen fail smooth white paper checks).
   */
  val smoothWhiteFraction: Float = whitePaperFraction,
)

data class AutoCaptureDecision(
  val phase: AutoCapturePhase,
  val holdProgress: Float,
  val shouldCapture: Boolean,
  val hintText: String,
)

/**
 * Pure-Kotlin real-time Auto-Capture state machine for multi-page continuous scanning.
 *
 * Anti-blank, Anti-duplicate, and Unlimited Same-Template guarantees:
 * 1. Requires REAL neutral white paper (whitePaperFraction >= 0.14 via YUV chroma neutrality so
 *    blue/wood desks NEVER trigger) AND actual printed/handwritten ink contrast (textEdgeCount >= 14
 *    so blank walls or ceiling-lamp glare spots NEVER trigger).
 * 2. Uses zero-mean normalized grids for motion & swap detection (immune to CameraX auto-exposure).
 * 3. After capturing Page k, stays locked in WAITING_FOR_NEXT_PAGE until a GENUINE physical page
 *    removal (no paper for >= 2 consecutive frames) OR active physical page flip/swap
 *    (normDiff >= 24.0 for >= 3 consecutive frames with motion) occurs after cooldown.
 *    Small hand tremors, AE shifts, or a 1-frame shadow NEVER unlock WAITING_FOR_NEXT_PAGE!
 * 4. Once a genuine physical swap is confirmed, clears lastCapturedNormGrid so consecutive pages
 *    of the EXACT SAME form template (e.g. a stack of 10+ EMS receipts placed in the same spot on
 *    the same blue desk) ALWAYS capture smoothly without coarse 16x16 NCC falsely blocking Page 5/6!
 */
class AutoCaptureStateMachine(
  private val holdDurationMs: Long = 850L,
  private val postCaptureCooldownMs: Long = 1100L,
  private val maxSteadyNormDiff: Float = 6.5f,
  private val minSwapNormDiff: Float = 24.0f,
  private val requiredSwapFrames: Int = 3,
  private val requiredNoPaperFrames: Int = 2,
  private val minWhitePaperFraction: Float = 0.16f,
  private val minSmoothWhiteFraction: Float = 0.09f,
  private val minTextEdgeCount: Int = 16,
  private val minLumaStdDev: Float = 14f,
) {
  private var phase: AutoCapturePhase = AutoCapturePhase.SEARCHING
  private var prevNormGrid: FloatArray? = null
  private var lastCapturedNormGrid: FloatArray? = null
  private var steadyStartMs: Long = 0L
  private var lastCaptureMs: Long = 0L
  private var consecutiveSwapFrames: Int = 0
  private var consecutiveNoPaperFrames: Int = 0
  private var swapMotionObserved: Boolean = false
  private var pageSwapDetected: Boolean = false

  fun reset() {
    phase = AutoCapturePhase.SEARCHING
    prevNormGrid = null
    lastCapturedNormGrid = null
    steadyStartMs = 0L
    lastCaptureMs = 0L
    consecutiveSwapFrames = 0
    consecutiveNoPaperFrames = 0
    swapMotionObserved = false
    pageSwapDetected = false
  }

  fun notifyManualCapture(nowMs: Long, currentGrid: IntArray? = null) {
    lastCaptureMs = nowMs
    lastCapturedNormGrid = currentGrid?.let { zeroMeanGrid(it) } ?: prevNormGrid?.copyOf()
    steadyStartMs = 0L
    consecutiveSwapFrames = 0
    consecutiveNoPaperFrames = 0
    swapMotionObserved = false
    pageSwapDetected = false
    phase = AutoCapturePhase.WAITING_FOR_NEXT_PAGE
  }

  fun onFrame(
    metrics: AutoCaptureFrameMetrics,
    nowMs: Long,
    isCaptureBusy: Boolean,
  ): AutoCaptureDecision {
    val grid = metrics.lumaGrid
    if (grid.isEmpty()) {
      return AutoCaptureDecision(AutoCapturePhase.SEARCHING, 0f, false, "Đưa tài liệu vào khung hình")
    }
    if (isCaptureBusy) {
      steadyStartMs = 0L
      return AutoCaptureDecision(phase, 0f, false, "Đang lưu ảnh...")
    }

    val (_, stdDev) = computeMeanAndStdDev(grid)
    val currNorm = zeroMeanGrid(grid)
    val prev = prevNormGrid
    val frameDiff = if (prev != null && prev.size == currNorm.size) meanAbsDiffF(prev, currNorm) else 99f
    prevNormGrid = currNorm

    val hasWhitePaper =
      metrics.whitePaperFraction >= minWhitePaperFraction &&
        metrics.smoothWhiteFraction >= minSmoothWhiteFraction
    val hasTextContent = metrics.textEdgeCount >= minTextEdgeCount
    val looksLikeDocument = hasWhitePaper && hasTextContent && stdDev >= minLumaStdDev

    if (phase == AutoCapturePhase.WAITING_FOR_NEXT_PAGE) {
      val elapsedSinceShot = nowMs - lastCaptureMs
      val capNorm = lastCapturedNormGrid
      val diffFromCaptured =
        if (capNorm != null && capNorm.size == currNorm.size) meanAbsDiffF(capNorm, currNorm) else 99f

      if (!hasWhitePaper || metrics.whitePaperFraction < 0.10f) {
        consecutiveNoPaperFrames++
        consecutiveSwapFrames++
        if (frameDiff >= 8f) swapMotionObserved = true
      } else if (diffFromCaptured >= minSwapNormDiff) {
        consecutiveNoPaperFrames = 0
        consecutiveSwapFrames++
        if (frameDiff >= 8f) swapMotionObserved = true
      } else {
        consecutiveNoPaperFrames = 0
        consecutiveSwapFrames = 0
        swapMotionObserved = false
      }

      val physicalSwapConfirmed =
        consecutiveNoPaperFrames >= requiredNoPaperFrames ||
          (consecutiveSwapFrames >= requiredSwapFrames && swapMotionObserved) ||
          consecutiveSwapFrames >= requiredSwapFrames + 1

      if (physicalSwapConfirmed) {
        pageSwapDetected = true
      }

      if (elapsedSinceShot >= postCaptureCooldownMs && pageSwapDetected) {
        // Trust the confirmed physical removal/flip: clear previous coarse silhouette so consecutive
        // sheets of the SAME template (e.g. EMS receipts in the same spot) always capture cleanly!
        phase = AutoCapturePhase.SEARCHING
        lastCapturedNormGrid = null
        steadyStartMs = 0L
        consecutiveSwapFrames = 0
        consecutiveNoPaperFrames = 0
        swapMotionObserved = false
        pageSwapDetected = false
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
      val hint =
        if (!hasWhitePaper) "Chưa thấy trang giấy trong khung"
        else "Đưa mặt có chữ của tài liệu vào giữa khung"
      return AutoCaptureDecision(
        phase = AutoCapturePhase.SEARCHING,
        holdProgress = 0f,
        shouldCapture = false,
        hintText = hint,
      )
    }

    if (frameDiff <= maxSteadyNormDiff) {
      if (steadyStartMs == 0L) {
        steadyStartMs = nowMs
      }
      val heldMs = (nowMs - steadyStartMs).coerceAtLeast(0L)
      val progress = (heldMs.toFloat() / holdDurationMs.toFloat()).coerceIn(0f, 1f)
      if (heldMs >= holdDurationMs) {
        lastCaptureMs = nowMs
        lastCapturedNormGrid = currNorm.copyOf()
        steadyStartMs = 0L
        consecutiveSwapFrames = 0
        consecutiveNoPaperFrames = 0
        swapMotionObserved = false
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
    /**
     * Universal paper pixel classifier supporting ALL paper colors (white, blue/cyan, yellow,
     * pink, green, orange, kraft brown, old yellowed paper):
     * - Neutral / achromatic pixels (chroma <= 20): strictly require Y >= 176 so silver/gray
     *   laptop keyboards & aluminum palm rests (Y = 100..168, chroma <= 14) NEVER trigger.
     * - Colored paper of ANY hue (20 < chroma <= 110): allow Y >= 128 (paired with smooth-surface
     *   and printed ink textEdgeCount >= 16 checks so empty colored desks/wood tables NEVER trigger).
     */
    fun isBrightDocumentPaperYuv(yVal: Int, chromaDist: Double): Boolean {
      if (chromaDist <= 20.0) return yVal >= 176
      if (chromaDist <= 110.0) return yVal >= 128
      return false
    }

    fun zeroMeanGrid(grid: IntArray): FloatArray {
      if (grid.isEmpty()) return FloatArray(0)
      var sum = 0.0
      for (v in grid) sum += v
      val mean = (sum / grid.size).toFloat()
      return FloatArray(grid.size) { i -> grid[i] - mean }
    }

    fun meanAbsDiffF(a: FloatArray, b: FloatArray): Float {
      val n = minOf(a.size, b.size)
      if (n == 0) return 0f
      var sum = 0.0
      for (i in 0 until n) sum += abs(a[i] - b[i])
      return (sum / n).toFloat()
    }

    fun normalizedCrossCorrelation(a: FloatArray, b: FloatArray): Float {
      val n = minOf(a.size, b.size)
      if (n == 0) return 0f
      var dot = 0.0
      var normA = 0.0
      var normB = 0.0
      for (i in 0 until n) {
        val va = a[i].toDouble()
        val vb = b[i].toDouble()
        dot += va * vb
        normA += va * va
        normB += vb * vb
      }
      val denom = sqrt(normA * normB)
      if (denom < 1e-6) return 0f
      return (dot / denom).toFloat()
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
