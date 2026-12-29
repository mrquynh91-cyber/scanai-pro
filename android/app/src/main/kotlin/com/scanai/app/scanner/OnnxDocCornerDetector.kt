package com.scanai.app.scanner

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * On-device Deep Learning Document 4-Corner Detector powered by DocAligner
 * (PP-LCNet100 + BiFPN 4-corner heatmap regressor, Apache 2.0) running via ONNX Runtime Android.
 *
 * Works across all real-world surfaces and angles (wood-grain tables, white desks, diagonal shots,
 * folded corners, ID cards/passports, hands/feet in frame) without brittle color heuristics.
 */
object OnnxDocCornerDetector {
  private const val TAG = "OnnxDocCornerDetector"
  private const val MODEL_ASSET_PATH = "models/docaligner_lcnet100.onnx"
  private const val INPUT_SIZE = 256
  private const val HEATMAP_THRESHOLD = 0.30f

  private val lock = Any()
  @Volatile private var ortEnv: OrtEnvironment? = null
  @Volatile private var ortSession: OrtSession? = null
  @Volatile private var inputName: String = "img"
  @Volatile private var initAttempted = false

  fun isSessionReady(): Boolean = ortSession != null

  private fun ensureSession(context: Context): OrtSession? {
    ortSession?.let { return it }
    if (initAttempted) return null
    synchronized(lock) {
      ortSession?.let { return it }
      if (initAttempted) return null
      initAttempted = true
      return try {
        val env = OrtEnvironment.getEnvironment()
        val modelBytes = context.applicationContext.assets.open(MODEL_ASSET_PATH).use { it.readBytes() }
        val opts =
          OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
          }
        val session = env.createSession(modelBytes, opts)
        ortEnv = env
        inputName = session.inputNames.firstOrNull() ?: "img"
        ortSession = session
        Log.i(TAG, "Initialized DocAligner ONNX session (input=$inputName, outputs=${session.outputNames})")
        session
      } catch (t: Throwable) {
        Log.w(TAG, "Unable to initialize DocAligner ONNX session: ${t.message}")
        null
      }
    }
  }

  /**
   * Runs DocAligner deep-learning inference on a full-resolution or preview [Bitmap].
   * Returns null if no document with 4 confident corners is found or if the model is unavailable.
   */
  fun detectCorners(context: Context, bitmap: Bitmap): PaperDetectionResult? {
    val session = ensureSession(context) ?: return null
    val env = ortEnv ?: return null
    val srcW = bitmap.width
    val srcH = bitmap.height
    if (srcW < 32 || srcH < 32) return null

    val scaled =
      if (srcW == INPUT_SIZE && srcH == INPUT_SIZE) bitmap
      else Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
    return try {
      val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
      scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
      runInferenceOn256Pixels(env, session, pixels, srcW, srcH)
    } catch (t: Throwable) {
      Log.w(TAG, "ONNX inference failed on Bitmap: ${t.message}")
      null
    } finally {
      if (scaled !== bitmap) scaled.recycle()
    }
  }

  /**
   * Runs DocAligner deep-learning inference directly on a downsampled ARGB pixel array
   * (zero Bitmap allocation — ideal for live CameraX ImageAnalysis frames).
   */
  fun detectCornersFromPixels(
    context: Context,
    pixels: IntArray,
    srcW: Int,
    srcH: Int,
  ): PaperDetectionResult? {
    val session = ensureSession(context) ?: return null
    val env = ortEnv ?: return null
    if (srcW < 32 || srcH < 32 || pixels.size < srcW * srcH) return null

    val resized =
      if (srcW == INPUT_SIZE && srcH == INPUT_SIZE) {
        pixels
      } else {
        bilinearResizeArgb(pixels, srcW, srcH, INPUT_SIZE, INPUT_SIZE)
      }
    return try {
      runInferenceOn256Pixels(env, session, resized, srcW, srcH)
    } catch (t: Throwable) {
      Log.w(TAG, "ONNX inference failed on pixels: ${t.message}")
      null
    }
  }

  private fun runInferenceOn256Pixels(
    env: OrtEnvironment,
    session: OrtSession,
    pixels256: IntArray,
    origW: Int,
    origH: Int,
  ): PaperDetectionResult? {
    val plane = INPUT_SIZE * INPUT_SIZE
    val floatData = FloatArray(3 * plane)
    val inv255 = 1f / 255f
    // DocAligner official preprocessing: BGR channel order (OpenCV imread convention), [0..1] float32
    for (i in 0 until plane) {
      val c = pixels256[i]
      val r = ((c shr 16) and 0xFF) * inv255
      val g = ((c shr 8) and 0xFF) * inv255
      val b = (c and 0xFF) * inv255
      floatData[i] = b
      floatData[plane + i] = g
      floatData[2 * plane + i] = r
    }

    val shape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
    OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape).use { inputTensor ->
      session.run(mapOf(inputName to inputTensor)).use { result ->
        val outTensor = result[0] as? OnnxTensor ?: return null
        val outShape = outTensor.info.shape
        if (outShape.size != 4 || outShape[1] < 4L) return null
        val hmH = outShape[2].toInt()
        val hmW = outShape[3].toInt()
        if (hmH < 8 || hmW < 8) return null
        val buf = outTensor.floatBuffer
        val need = 4 * hmH * hmW
        if (buf.remaining() < need) return null
        val hmArr = FloatArray(need)
        buf.get(hmArr, 0, need)
        return extractCornersFromHeatmaps(
          heatmaps = hmArr,
          hmW = hmW,
          hmH = hmH,
          imgW = origW,
          imgH = origH,
          threshold = HEATMAP_THRESHOLD,
        )
      }
    }
  }

  private fun bilinearResizeArgb(
    src: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
  ): IntArray {
    val dst = IntArray(dstW * dstH)
    val scaleX = srcW.toFloat() / dstW.toFloat()
    val scaleY = srcH.toFloat() / dstH.toFloat()
    for (y in 0 until dstH) {
      val sy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
      val y0 = sy.toInt()
      val y1 = min(srcH - 1, y0 + 1)
      val fy = sy - y0
      val row0 = y0 * srcW
      val row1 = y1 * srcW
      val outRow = y * dstW
      for (x in 0 until dstW) {
        val sx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
        val x0 = sx.toInt()
        val x1 = min(srcW - 1, x0 + 1)
        val fx = sx - x0
        val c00 = src[row0 + x0]
        val c10 = src[row0 + x1]
        val c01 = src[row1 + x0]
        val c11 = src[row1 + x1]
        val w00 = (1f - fx) * (1f - fy)
        val w10 = fx * (1f - fy)
        val w01 = (1f - fx) * fy
        val w11 = fx * fy
        val r = (((c00 shr 16) and 0xFF) * w00 + ((c10 shr 16) and 0xFF) * w10 + ((c01 shr 16) and 0xFF) * w01 + ((c11 shr 16) and 0xFF) * w11).toInt()
        val g = (((c00 shr 8) and 0xFF) * w00 + ((c10 shr 8) and 0xFF) * w10 + ((c01 shr 8) and 0xFF) * w01 + ((c11 shr 8) and 0xFF) * w11).toInt()
        val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 + (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11).toInt()
        dst[outRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }
    return dst
  }

  /**
   * Extracts 4 ordered document corners [TL, TR, BR, BL] from DocAligner's 4-channel heatmap tensor.
   * For each channel, finds the largest 8-connected blob above [threshold] and computes its
   * probability-weighted sub-pixel centroid.
   */
  internal fun extractCornersFromHeatmaps(
    heatmaps: FloatArray,
    hmW: Int,
    hmH: Int,
    imgW: Int,
    imgH: Int,
    threshold: Float = HEATMAP_THRESHOLD,
  ): PaperDetectionResult? {
    val plane = hmW * hmH
    if (plane < 64 || heatmaps.size < 4 * plane) return null

    val rawPts = ArrayList<NormPoint>(4)
    val visited = ByteArray(plane)
    val queue = IntArray(plane)
    var sumPeak = 0f
    var minPeak = 1f

    for (ch in 0 until 4) {
      val base = ch * plane
      visited.fill(0)
      var bestArea = 0
      var bestPeak = 0f
      var bestCx = 0f
      var bestCy = 0f

      for (idx in 0 until plane) {
        if (visited[idx].toInt() != 0 || heatmaps[base + idx] < threshold) continue
        var qh = 0
        var qt = 0
        visited[idx] = 1
        queue[qt++] = idx
        var area = 0
        var peak = 0f
        var sumW = 0.0
        var sumWX = 0.0
        var sumWY = 0.0

        while (qh < qt) {
          val cur = queue[qh++]
          val cy = cur / hmW
          val cx = cur - cy * hmW
          val v = heatmaps[base + cur]
          area++
          if (v > peak) peak = v
          val w = v.toDouble()
          sumW += w
          sumWX += w * cx
          sumWY += w * cy

          for (dy in -1..1) {
            val ny = cy + dy
            if (ny !in 0 until hmH) continue
            val nRow = ny * hmW
            for (dx in -1..1) {
              if (dx == 0 && dy == 0) continue
              val nx = cx + dx
              if (nx !in 0 until hmW) continue
              val nIdx = nRow + nx
              if (visited[nIdx].toInt() == 0 && heatmaps[base + nIdx] >= threshold) {
                visited[nIdx] = 1
                queue[qt++] = nIdx
              }
            }
          }
        }

        if (area > bestArea || (area == bestArea && peak > bestPeak)) {
          bestArea = area
          bestPeak = peak
          if (sumW > 1e-6) {
            bestCx = ((sumWX / sumW + 0.5) / hmW).toFloat().coerceIn(0f, 1f)
            bestCy = ((sumWY / sumW + 0.5) / hmH).toFloat().coerceIn(0f, 1f)
          }
        }
      }

      if (bestArea == 0 || bestPeak < threshold) return null
      sumPeak += bestPeak
      if (bestPeak < minPeak) minPeak = bestPeak
      rawPts.add(NormPoint(bestCx, bestCy))
    }

    if (minPeak < 0.35f) return null
    val avgPeak = sumPeak * 0.25f
    if (avgPeak < 0.45f) return null

    // Order clockwise starting from TL
    val cx = rawPts.sumOf { it.x.toDouble() } * 0.25
    val cy = rawPts.sumOf { it.y.toDouble() } * 0.25
    val sorted = rawPts.sortedBy { atan2(it.y - cy, it.x - cx) }
    var tlIdx = 0
    var bestSum = Float.POSITIVE_INFINITY
    for (i in 0 until 4) {
      val s = sorted[i].x + sorted[i].y
      if (s < bestSum) {
        bestSum = s
        tlIdx = i
      }
    }
    var ordered = (0 until 4).map { i -> sorted[(tlIdx + i) % 4] }
    val cross =
      (ordered[1].x - ordered[0].x) * (ordered[2].y - ordered[0].y) -
        (ordered[1].y - ordered[0].y) * (ordered[2].x - ordered[0].x)
    if (cross < 0f) {
      ordered = listOf(ordered[0], ordered[3], ordered[2], ordered[1])
    }

    var area2 = 0.0
    for (i in 0 until 4) {
      val j = (i + 1) % 4
      area2 += ordered[i].x.toDouble() * ordered[j].y.toDouble() - ordered[j].x.toDouble() * ordered[i].y.toDouble()
    }
    val areaRatio = (abs(area2) * 0.5).toFloat().coerceIn(0f, 0.99f)
    if (areaRatio < 0.08f) return null

    if (!LichAmDocScannerEngine.isSafeAutoCropQuad(ordered, max(1, imgW), max(1, imgH), areaRatio)) {
      return null
    }

    return PaperDetectionResult(
      corners = ordered,
      confidence = avgPeak.coerceIn(0.45f, 0.99f),
      areaRatio = areaRatio,
    )
  }
}
