package com.scanai.app.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.scanai.app.data.model.ScanFilterMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class NormPoint(val x: Float, val y: Float)

data class PaperDetectionResult(
  val corners: List<NormPoint>, // [TL, TR, BR, BL] normalized 0..1
  val confidence: Float,
  val areaRatio: Float,
)

data class BatchCornerCandidate(
  val corners: List<NormPoint>,
  val areaRatio: Float,
  val confidence: Float,
  val autoDetected: Boolean,
)

data class ScanRenderOptions(
  val filterMode: ScanFilterMode = ScanFilterMode.COLOR_ENHANCED,
  val removeShadow: Boolean = true,
  val removeFingers: Boolean = true,
  val sharpenText: Boolean = true,
  val straightenLines: Boolean = true,
  val strongDewarp: Boolean = false,
  val manualDeg: Float = 0f,
  val manualArch: Float = 0f,
  val manualTiltTop: Float = 0f,
  val rotationDegrees: Int = 0,
  val maxOutDim: Int = 1800,
)

data class ScanRenderOutput(
  val bitmap: Bitmap,
  val deskewDeg: Float,
  val dewarpPx: Int,
  val fingersRemoved: Boolean = false,
)

/**
 * Direct Native Kotlin port of Lịch Âm VN's AI Document Scanner Pro (v3.4.1 — OPPO Find X9 Grade):
 * 1. Pixel-Exact Local CV 4-Corner Detector (Paperness + Otsu + Morph Close/Open + Convex Hull + Max-Area Quad + IRLS Huber 4-Line Intersection)
 * 2. 3x3 Homography Perspective Warp (Bilinear)
 * 3. OPPO-Style Local Illumination Normalization ("Xóa bóng" shadow & color-cast removal)
 * 4. Fast 3x3 Unsharp Mask ("Tăng nét chữ" on luminance for razor-crisp Vietnamese accents)
 * 5. Exact 5 Scan Mode Tone Curves (Màu AI, Đen trắng, Độ xám, Tiết kiệm mực, Nguyên gốc)
 * 6. 2D Multi-Band RLSA Text-Line & Margin Straightening Engine (8-param Huber-IRLS 2D polynomial surface + manual fine tune)
 */
object LichAmDocScannerEngine {

  val DEFAULT_FULL_CORNERS =
    listOf(
      NormPoint(0.0f, 0.0f),
      NormPoint(1.0f, 0.0f),
      NormPoint(1.0f, 1.0f),
      NormPoint(0.0f, 1.0f),
    )

  private fun clampF(v: Float, lo: Float, hi: Float): Float = if (v < lo) lo else if (v > hi) hi else v
  private fun clampD(v: Double, lo: Double, hi: Double): Double = if (v < lo) lo else if (v > hi) hi else v
  private fun clampI(v: Int, lo: Int, hi: Int): Int = if (v < lo) lo else if (v > hi) hi else v

  /* ==================== 1. PIXEL-EXACT LOCAL CV PAPER DETECTOR ==================== */

  private fun otsuThreshold(vals: IntArray): Int {
    val hist = IntArray(256)
    val n = vals.size
    for (v in vals) hist[v and 0xFF]++
    var sum = 0.0
    for (i in 0..255) sum += i * hist[i]
    var sumB = 0.0
    var wB = 0.0
    var maxVar = -1.0
    var bestT = 128
    for (t in 0..255) {
      wB += hist[t]
      if (wB == 0.0) continue
      val wF = n - wB
      if (wF == 0.0) break
      sumB += t * hist[t]
      val mB = sumB / wB
      val mF = (sum - sumB) / wF
      val diff = mB - mF
      val between = wB * wF * diff * diff
      if (between > maxVar) {
        maxVar = between
        bestT = t
      }
    }
    return bestT
  }

  private fun morphBinary(mask: ByteArray, w: Int, h: Int, radius: Int, dilate: Boolean): ByteArray {
    val tmp = ByteArray(w * h)
    val out = ByteArray(w * h)
    val target: Byte = if (dilate) 1 else 0
    val fallback: Byte = if (dilate) 0 else 1

    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var value = fallback
        val x0 = max(0, x - radius)
        val x1 = min(w - 1, x + radius)
        for (xx in x0..x1) {
          if (mask[row + xx] == target) {
            value = target
            break
          }
        }
        tmp[row + x] = value
      }
    }
    for (y in 0 until h) {
      val y0 = max(0, y - radius)
      val y1 = min(h - 1, y + radius)
      for (x in 0 until w) {
        var value = fallback
        for (yy in y0..y1) {
          if (tmp[yy * w + x] == target) {
            value = target
            break
          }
        }
        out[y * w + x] = value
      }
    }
    return out
  }

  private fun convexHull(points: List<DoubleArray>): List<DoubleArray> {
    if (points.size <= 3) return points.toList()
    val pts =
      points.sortedWith { a, b ->
        val dx = a[0].compareTo(b[0])
        if (dx != 0) dx else a[1].compareTo(b[1])
      }
    fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray): Double =
      (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    val lower = ArrayList<DoubleArray>(pts.size)
    for (p in pts) {
      while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0) {
        lower.removeAt(lower.lastIndex)
      }
      lower.add(p)
    }
    val upper = ArrayList<DoubleArray>(pts.size)
    for (i in pts.lastIndex downTo 0) {
      val p = pts[i]
      while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0) {
        upper.removeAt(upper.lastIndex)
      }
      upper.add(p)
    }
    if (lower.isNotEmpty()) lower.removeAt(lower.lastIndex)
    if (upper.isNotEmpty()) upper.removeAt(upper.lastIndex)
    lower.addAll(upper)
    return lower
  }

  private fun quadArea(q: List<DoubleArray>): Double {
    var s = 0.0
    for (i in 0 until 4) {
      val j = (i + 1) % 4
      s += q[i][0] * q[j][1] - q[j][0] * q[i][1]
    }
    return abs(s) * 0.5
  }

  private fun orderCornersTLTRBRBL(pts: List<DoubleArray>): List<DoubleArray> {
    val cx = pts.sumOf { it[0] } / 4.0
    val cy = pts.sumOf { it[1] } / 4.0
    val sorted = pts.sortedBy { atan2(it[1] - cy, it[0] - cx) }
    var tlIdx = 0
    var bestSum = Double.POSITIVE_INFINITY
    for (i in 0 until 4) {
      val s = sorted[i][0] + sorted[i][1]
      if (s < bestSum) {
        bestSum = s
        tlIdx = i
      }
    }
    val out = (0 until 4).map { i -> sorted[(tlIdx + i) % 4] }
    val cross =
      (out[1][0] - out[0][0]) * (out[2][1] - out[0][1]) -
        (out[1][1] - out[0][1]) * (out[2][0] - out[0][0])
    return if (cross < 0.0) listOf(out[0], out[3], out[2], out[1]) else out
  }

  private fun maxAreaQuadFromHull(hull: List<DoubleArray>): List<DoubleArray>? {
    val m = hull.size
    if (m < 4) return null
    fun pickBest(fn: (DoubleArray) -> Double): Int {
      var bi = 0
      var bv = Double.NEGATIVE_INFINITY
      for (i in 0 until m) {
        val v = fn(hull[i])
        if (v > bv) {
          bv = v
          bi = i
        }
      }
      return bi
    }

    val idx =
      intArrayOf(
        pickBest { p -> -p[0] - p[1] },
        pickBest { p -> p[0] - p[1] },
        pickBest { p -> p[0] + p[1] },
        pickBest { p -> -p[0] + p[1] },
      )

    var improved = true
    var iter = 0
    while (improved && iter < 12) {
      improved = false
      iter++
      for (k in 0 until 4) {
        var bestI = idx[k]
        var bestA = quadArea(listOf(hull[idx[0]], hull[idx[1]], hull[idx[2]], hull[idx[3]]))
        for (i in 0 until m) {
          if (i == idx[(k + 1) % 4] || i == idx[(k + 2) % 4] || i == idx[(k + 3) % 4]) continue
          val cand = idx.copyOf()
          cand[k] = i
          val a = quadArea(listOf(hull[cand[0]], hull[cand[1]], hull[cand[2]], hull[cand[3]]))
          if (a > bestA + 1e-4) {
            bestA = a
            bestI = i
            improved = true
          }
        }
        idx[k] = bestI
      }
    }
    return orderCornersTLTRBRBL(idx.map { hull[it] })
  }

  private fun pointSegDistAndT(
    px: Double,
    py: Double,
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
  ): Pair<Double, Double> {
    val dx = bx - ax
    val dy = by - ay
    val len2 = (dx * dx + dy * dy).let { if (it < 1e-9) 1e-9 else it }
    val t = ((px - ax) * dx + (py - ay) * dy) / len2
    val tc = clampD(t, 0.0, 1.0)
    val cx = ax + tc * dx
    val cy = ay + tc * dy
    return hypot(px - cx, py - cy) to t
  }

  internal fun fitRobustLine(
    pts: List<DoubleArray>,
    fallbackA: DoubleArray,
    fallbackB: DoubleArray,
  ): DoubleArray {
    if (pts.size < 6) {
      val dx = fallbackB[0] - fallbackA[0]
      val dy = fallbackB[1] - fallbackA[1]
      val len = hypot(dx, dy).let { if (it < 1e-9) 1.0 else it }
      val a = -dy / len
      val b = dx / len
      return doubleArrayOf(a, b, -(a * fallbackA[0] + b * fallbackA[1]))
    }
    val n = pts.size
    val weights = DoubleArray(n) { 1.0 }

    // Deterministic RANSAC-style consensus initialization so a 25-35% folded/dog-eared corner
    // or shadow notch on one end of the edge NEVER tilts the initial line fit!
    if (n >= 10) {
      val sampleCnt = min(10, n)
      val sampleIdx = IntArray(sampleCnt) { k -> ((k.toLong() * (n - 1)) / max(1, sampleCnt - 1)).toInt() }
      var bestA = 0.0
      var bestB = 1.0
      var bestC = 0.0
      var bestScore = Double.NEGATIVE_INFINITY
      for (si in 0 until sampleCnt) {
        val p1 = pts[sampleIdx[si]]
        for (sj in si + 1 until sampleCnt) {
          val p2 = pts[sampleIdx[sj]]
          val dx = p2[0] - p1[0]
          val dy = p2[1] - p1[1]
          val len = hypot(dx, dy)
          if (len < 6.0) continue
          val ca = -dy / len
          val cb = dx / len
          val cc = -(ca * p1[0] + cb * p1[1])
          var score = 0.0
          for (k in 0 until n) {
            val r = abs(ca * pts[k][0] + cb * pts[k][1] + cc)
            if (r <= 2.5) {
              score += 1.0 - (r / 5.0)
            }
          }
          if (score > bestScore) {
            bestScore = score
            bestA = ca
            bestB = cb
            bestC = cc
          }
        }
      }
      if (bestScore >= max(4.0, n * 0.35)) {
        for (i in 0 until n) {
          val r = abs(bestA * pts[i][0] + bestB * pts[i][1] + bestC)
          weights[i] =
            when {
              r <= 2.0 -> 1.0
              r <= 5.0 -> (2.0 / r) * (2.0 / r)
              else -> 0.01
            }
        }
      }
    }

    var line = doubleArrayOf(0.0, 1.0, 0.0)
    repeat(5) {
      var wSum = 0.0
      var mx = 0.0
      var my = 0.0
      for (i in 0 until n) {
        val w = weights[i]
        wSum += w
        mx += w * pts[i][0]
        my += w * pts[i][1]
      }
      if (wSum < 1e-6) return@repeat
      mx /= wSum
      my /= wSum
      var sxx = 0.0
      var sxy = 0.0
      var syy = 0.0
      for (i in 0 until n) {
        val w = weights[i]
        val dx = pts[i][0] - mx
        val dy = pts[i][1] - my
        sxx += w * dx * dx
        sxy += w * dx * dy
        syy += w * dy * dy
      }
      val theta = 0.5 * atan2(2.0 * sxy, sxx - syy)
      val a = -sin(theta)
      val b = cos(theta)
      val c = -(a * mx + b * my)
      line = doubleArrayOf(a, b, c)
      for (i in 0 until n) {
        val r = abs(a * pts[i][0] + b * pts[i][1] + c)
        // Redescending Cauchy weight so large dog-ear outliers cannot pull the straight edge
        val u = r / 2.0
        weights[i] = 1.0 / (1.0 + u * u)
      }
    }
    return line
  }

  private fun intersectLines(l1: DoubleArray, l2: DoubleArray): DoubleArray? {
    val det = l1[0] * l2[1] - l2[0] * l1[1]
    if (abs(det) < 1e-6) return null
    val x = (l1[1] * l2[2] - l2[1] * l1[2]) / det
    val y = (l2[0] * l1[2] - l1[0] * l2[2]) / det
    return doubleArrayOf(x, y)
  }

  private fun fillInteriorHoles(mask: ByteArray, w: Int, h: Int): ByteArray {
    val exterior = ByteArray(w * h)
    val queue = IntArray(w * h)
    var qh = 0
    var qt = 0

    fun enqueueIfZero(idx: Int) {
      if (mask[idx].toInt() == 0 && exterior[idx].toInt() == 0) {
        exterior[idx] = 1
        queue[qt++] = idx
      }
    }

    for (x in 0 until w) {
      enqueueIfZero(x)
      enqueueIfZero((h - 1) * w + x)
    }
    for (y in 1 until h - 1) {
      enqueueIfZero(y * w)
      enqueueIfZero(y * w + (w - 1))
    }

    while (qh < qt) {
      val cur = queue[qh++]
      val cy = cur / w
      val cx = cur - cy * w
      if (cx > 0) enqueueIfZero(cur - 1)
      if (cx + 1 < w) enqueueIfZero(cur + 1)
      if (cy > 0) enqueueIfZero(cur - w)
      if (cy + 1 < h) enqueueIfZero(cur + w)
    }

    return ByteArray(w * h) { i -> if (exterior[i].toInt() == 1) 0 else 1 }
  }

  /**
   * Returns true if [corners] differ meaningfully from full-frame [DEFAULT_FULL_CORNERS],
   * meaning a perspective warp will be applied.
   */
  internal fun isPerspectiveCropApplied(corners: List<NormPoint>): Boolean {
    if (corners.size != 4) return false
    for (i in 0 until 4) {
      val d = hypot(corners[i].x - DEFAULT_FULL_CORNERS[i].x, corners[i].y - DEFAULT_FULL_CORNERS[i].y)
      if (d > 0.015f) return true
    }
    return false
  }

  /**
   * Safety guard for auto-detected 4-corner quads:
   * - Rejects quads covering < 40% of the image (prevents locking onto an inner table box).
   * - Rejects severe trapezoid distortion or extreme corner angles (< 62° or > 118°).
   * - Skips cropping if the paper already fills >= 93% of the frame with near-full corners.
   */
  internal fun isSafeAutoCropQuad(
    corners: List<NormPoint>,
    imgW: Int,
    imgH: Int,
    blobAreaRatio: Float,
  ): Boolean {
    if (corners.size != 4 || imgW <= 0 || imgH <= 0) return false
    // Landscape A5 receipts / small bills / ID cards (CCCD) shot in portrait mode can cover ~6.5-35% of the frame!
    if (blobAreaRatio < 0.065f || blobAreaRatio > 0.99f) return false

    val pxPts = corners.map { doubleArrayOf(it.x.toDouble() * imgW, it.y.toDouble() * imgH) }
    val qAreaRatio = quadArea(pxPts) / (imgW.toDouble() * imgH.toDouble())
    if (qAreaRatio < 0.065 || qAreaRatio > 1.05) return false

    // Allow slightly out-of-frame virtual corners (up to ±14%) for diagonal ("chụp chéo") sheets,
    // while ensuring at least 2 corners and the quad centroid stay firmly inside the frame.
    if (corners.any { it.x !in -0.15f..1.15f || it.y !in -0.15f..1.15f }) return false
    if (corners.count { it.x in -0.02f..1.02f && it.y in -0.02f..1.02f } < 2) return false
    val qCx = corners.sumOf { it.x.toDouble() } * 0.25
    val qCy = corners.sumOf { it.y.toDouble() } * 0.25
    if (qCx !in 0.10..0.90 || qCy !in 0.10..0.90) return false

    // Skip cropping ONLY if all 4 corners are already practically flush with the full frame
    // (<= 1.5% inset). Close-up sheets with visible dark top/side triangles (> 1.5% inset)
    // MUST still be cropped & squared up!
    val maxCornerInset =
      (0 until 4).maxOf { i ->
        hypot(corners[i].x - DEFAULT_FULL_CORNERS[i].x, corners[i].y - DEFAULT_FULL_CORNERS[i].y)
      }
    if (maxCornerInset <= 0.015f) return false

    val topW = hypot(pxPts[1][0] - pxPts[0][0], pxPts[1][1] - pxPts[0][1])
    val botW = hypot(pxPts[2][0] - pxPts[3][0], pxPts[2][1] - pxPts[3][1])
    val leftH = hypot(pxPts[3][0] - pxPts[0][0], pxPts[3][1] - pxPts[0][1])
    val rightH = hypot(pxPts[2][0] - pxPts[1][0], pxPts[2][1] - pxPts[1][1])

    if (min(topW, botW) < imgW * 0.18 || min(leftH, rightH) < imgH * 0.10) return false

    // Reject extreme trapezoid distortion (prevents warped cuts from partial shadows/creases)
    val widthSymmetry = min(topW, botW) / max(1.0, max(topW, botW))
    val heightSymmetry = min(leftH, rightH) / max(1.0, max(leftH, rightH))
    if (widthSymmetry < 0.62 || heightSymmetry < 0.62) return false

    // Check all 4 interior corner angles in pixel space (must be roughly rectangular: 58°..122°)
    for (i in 0 until 4) {
      val prev = pxPts[(i + 3) % 4]
      val curr = pxPts[i]
      val next = pxPts[(i + 1) % 4]
      val v1x = prev[0] - curr[0]
      val v1y = prev[1] - curr[1]
      val v2x = next[0] - curr[0]
      val v2y = next[1] - curr[1]
      val len1 = hypot(v1x, v1y)
      val len2 = hypot(v2x, v2y)
      if (len1 < 1.0 || len2 < 1.0) return false
      val cosA = clampD((v1x * v2x + v1y * v2y) / (len1 * len2), -1.0, 1.0)
      val angleDeg = kotlin.math.acos(cosA) * 180.0 / PI
      if (angleDeg < 58.0 || angleDeg > 122.0) return false
    }

    return true
  }

  /**
   * Computes a safe auto-deskew angle (degrees) from median slopes of horizontal text lines.
   * Returns 0f if perspective warp was already applied, consensus is weak, or angle exceeds ±3.0°.
   */
  internal fun computeSafeMedianDeskewDeg(
    lineAnglesDeg: List<Double>,
    perspectiveApplied: Boolean,
    maxAutoDeg: Double = 3.0,
  ): Float {
    if (perspectiveApplied) return 0f
    val horizontalOnly = lineAnglesDeg.filter { abs(it) <= 8.0 }.sorted()
    if (horizontalOnly.size < 5) return 0f

    val median = horizontalOnly[horizontalOnly.size ushr 1]
    if (abs(median) < 0.4 || abs(median) > maxAutoDeg) return 0f

    val inliers = horizontalOnly.count { abs(it - median) <= 1.2 }
    if (inliers.toDouble() / horizontalOnly.size < 0.65) return 0f

    return (median * 10.0).roundToInt() / 10f
  }

  /**
   * Detects exact 4 paper corners on colored tables, wooden desks, or dark backgrounds.
   * Uses Otsu + large Morphological Close + interior hole filling so inner tables/text/creases
   * never split the paper contour, plus strict >= 40% area & geometry fallback guards.
   */
  fun detectPaperCornersCV(source: Bitmap): PaperDetectionResult? {
    val sw = source.width
    val sh = source.height
    if (sw < 80 || sh < 80) return null

    val maxSide = 320f
    val sc = min(1f, maxSide / max(sw, sh))
    val w = max(80, (sw * sc).roundToInt())
    val h = max(80, (sh * sc).roundToInt())

    val small = Bitmap.createScaledBitmap(source, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    if (small !== source) small.recycle()
    return detectPaperCornersFromPixels(px, w, h)
  }

  internal fun detectPaperCornersFromPixels(
    px: IntArray,
    w: Int,
    h: Int,
  ): PaperDetectionResult? =
    detectPaperCornersFromPixelsInternal(px, w, h, allowLetterboxTrim = true)

  private fun detectPaperCornersFromPixelsInternal(
    px: IntArray,
    w: Int,
    h: Int,
    allowLetterboxTrim: Boolean,
  ): PaperDetectionResult? {
    if (w < 40 || h < 40 || px.size < w * h) return null

    // 0. Trim solid-black camera-UI / screenshot letterbox bars before corner detection
    //    so screenshots of a camera viewfinder crop straight onto the document/card inside.
    if (allowLetterboxTrim) {
      fun isNearBlack(c: Int): Boolean =
        ((c shr 16) and 0xFF) < 18 && ((c shr 8) and 0xFF) < 18 && (c and 0xFF) < 18

      var yTop = 0
      while (yTop < h / 2) {
        var blk = 0
        val row = yTop * w
        for (x in 0 until w) if (isNearBlack(px[row + x])) blk++
        if (blk.toDouble() / w >= 0.92) yTop++ else break
      }
      var yBot = h - 1
      while (yBot > h / 2) {
        var blk = 0
        val row = yBot * w
        for (x in 0 until w) if (isNearBlack(px[row + x])) blk++
        if (blk.toDouble() / w >= 0.92) yBot-- else break
      }
      var xLeft = 0
      val rowSpan = max(1, yBot - yTop + 1)
      while (xLeft < w / 2) {
        var blk = 0
        for (y in yTop..yBot) if (isNearBlack(px[y * w + xLeft])) blk++
        if (blk.toDouble() / rowSpan >= 0.92) xLeft++ else break
      }
      var xRight = w - 1
      while (xRight > w / 2) {
        var blk = 0
        for (y in yTop..yBot) if (isNearBlack(px[y * w + xRight])) blk++
        if (blk.toDouble() / rowSpan >= 0.92) xRight-- else break
      }
      val subW = xRight - xLeft + 1
      val subH = yBot - yTop + 1
      val subAreaFrac = (subW.toDouble() * subH) / (w.toDouble() * h)
      if (subW >= 60 && subH >= 60 && subAreaFrac in 0.30..0.86) {
        val subPx = IntArray(subW * subH)
        for (sy in 0 until subH) {
          System.arraycopy(px, (yTop + sy) * w + xLeft, subPx, sy * subW, subW)
        }
        val subRes = detectPaperCornersFromPixelsInternal(subPx, subW, subH, allowLetterboxTrim = false)
        if (subRes != null) {
          val remapped =
            subRes.corners.map { p ->
              NormPoint(
                clampF((xLeft + p.x * subW) / w, 0f, 1f),
                clampF((yTop + p.y * subH) / h, 0f, 1f),
              )
            }
          return PaperDetectionResult(
            corners = remapped,
            confidence = subRes.confidence,
            areaRatio = clampF((subRes.areaRatio * subAreaFrac).toFloat(), 0f, 0.99f),
          )
        }
      }
    }

    // 1. Precompute luminance, saturation & 3x3 local range BEFORE border check
    //    so light speckled/crackled tables (bgLuma > 148, bgSat < 32) are distinguished
    //    from smooth already-cropped white documents!
    val totalPx = w * h
    val lumaArr = FloatArray(totalPx)
    val satArr = IntArray(totalPx)
    for (p in 0 until totalPx) {
      val c = px[p]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      lumaArr[p] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      satArr[p] = max(r, max(g, b)) - min(r, min(g, b))
    }
    val localRange = computeLocalLumaRange3x3(lumaArr, w, h)

    // 2. Estimate dark/desk background RGB using 20th-percentile of outer 6% frame.
    //    Using 20th percentile (instead of median) ensures that even when paper touches 3 edges
    //    and only 2 top corners show dark desk, background is still accurately detected as dark!
    val brR = ArrayList<Int>(w * h / 4)
    val brG = ArrayList<Int>(w * h / 4)
    val brB = ArrayList<Int>(w * h / 4)
    val bw = max(4, (w * 0.06f).roundToInt())
    val bh = max(4, (h * 0.06f).roundToInt())
    var borderTexCnt = 0
    var borderTexTot = 0
    for (y in 0 until h) {
      val row = y * w
      val notRimY = y > 0 && y < h - 1
      for (x in 0 until w) {
        if (x < bw || x >= w - bw || y < bh || y >= h - bh) {
          val p = row + x
          val c = px[p]
          brR.add((c shr 16) and 0xFF)
          brG.add((c shr 8) and 0xFF)
          brB.add(c and 0xFF)
          if (notRimY && x > 0 && x < w - 1) {
            borderTexTot++
            if (localRange[p] >= 12f) borderTexCnt++
          }
        }
      }
    }
    fun percentileOf(list: ArrayList<Int>, q: Double): Int {
      if (list.isEmpty()) return 0
      list.sort()
      val idx = clampI((list.size * q).toInt(), 0, list.lastIndex)
      return list[idx]
    }
    val bgR = percentileOf(brR, 0.20)
    val bgG = percentileOf(brG, 0.20)
    val bgB = percentileOf(brB, 0.20)
    val bgLuma = 0.299 * bgR + 0.587 * bgG + 0.114 * bgB
    val bgSat = max(bgR, max(bgG, bgB)) - min(bgR, min(bgG, bgB))
    val borderTexturedFrac = if (borderTexTot > 0) borderTexCnt.toDouble() / borderTexTot else 0.0

    // Sample center 50%x50% smooth neutral pixels to estimate true white paper luminance
    val cMinX = (w * 0.25f).roundToInt()
    val cMaxX = (w * 0.75f).roundToInt()
    val cMinY = (h * 0.25f).roundToInt()
    val cMaxY = (h * 0.75f).roundToInt()
    val smoothCenterLumas = ArrayList<Int>((cMaxX - cMinX) * (cMaxY - cMinY) / 2 + 16)
    val allCenterLumas = ArrayList<Int>((cMaxX - cMinX) * (cMaxY - cMinY) / 2 + 16)
    for (y in cMinY until cMaxY) {
      val row = y * w
      for (x in cMinX until cMaxX) {
        val p = row + x
        val lv = lumaArr[p].roundToInt()
        allCenterLumas.add(lv)
        if (localRange[p] <= 14f && satArr[p] <= 22) {
          smoothCenterLumas.add(lv)
        }
      }
    }
    val centerWhiteLuma =
      if (smoothCenterLumas.size >= 16) {
        percentileOf(smoothCenterLumas, 0.80).toDouble()
      } else {
        percentileOf(allCenterLumas, 0.85).toDouble()
      }

    // Guard against double-cropping an ALREADY-cropped smooth white document (e.g. from ML Kit or tight photo):
    // Only return null if the outer frame is light neutral AND smooth AND matches the center white paper!
    val isLightTexturedBorder = bgLuma >= 115.0 && bgSat < 32 && borderTexturedFrac >= 0.18
    val hasBrightPaperOverLightBg = bgLuma >= 120.0 && bgSat < 32 && (centerWhiteLuma - bgLuma) >= 26.0
    if (bgLuma > 148.0 && bgSat < 32 && !isLightTexturedBorder && !hasBrightPaperOverLightBg) return null

    // 3. Compute Brightness-Gated "Paperness" channel (0..255):
    //    White paper is BOTH bright (high luma) AND low-saturation.
    //    When sitting over a light neutral table, adapt brightFloor/brightSpan relative to bgLuma & centerWhiteLuma.
    //    Also check if the center 40%x40% contains ANY colored paper (blue/cyan, yellow, pink,
    //    green, kraft brown, old yellowed paper) so we automatically run a color-agnostic pass!
    val brightFloor =
      if (hasBrightPaperOverLightBg) {
        clampD(bgLuma + (centerWhiteLuma - bgLuma) * 0.34, 105.0, min(198.0, centerWhiteLuma - 22.0))
      } else {
        105.0
      }
    val brightSpan =
      if (hasBrightPaperOverLightBg) {
        clampD((centerWhiteLuma - brightFloor) * 0.65, 22.0, 55.0)
      } else {
        55.0
      }
    val score = IntArray(totalPx)
    val cx0 = (w * 0.30f).roundToInt()
    val cx1 = (w * 0.70f).roundToInt()
    val cy0 = (h * 0.30f).roundToInt()
    val cy1 = (h * 0.70f).roundToInt()
    var centerTotal = 0
    var centerColored = 0
    for (y in 0 until h) {
      val row = y * w
      val inCy = y in cy0 until cy1
      for (x in 0 until w) {
        val p = row + x
        val luma = lumaArr[p].toDouble()
        val sat = satArr[p]
        val brightGate = clampD((luma - brightFloor) / brightSpan, 0.0, 1.0)
        // Strict neutral-white selectivity: pure/slightly-warm white paper (sat <= 10..16) keeps full
        // brightness score, while pastel blue/colored folders & desks (sat >= 22) drop sharply so
        // Stage-1 NEVER merges a surrounding plastic folder flap into TL=(0,0)!
        // (Genuinely colored papers/cards with sat >= 24 in center are handled by computeColorPaperScore.)
        val satPenalty = clampD(1.0 - max(0.0, sat - 10.0) / 26.0, 0.0, 1.0)
        val v = (luma * brightGate * (0.10 + 0.90 * satPenalty)).toInt()
        score[p] = clampI(v, 0, 255)
        if (inCy && x in cx0 until cx1) {
          centerTotal++
          if (luma >= 108.0 && sat >= 24) {
            centerColored++
          }
        }
      }
    }

    if (isLightTexturedBorder) {
      suppressBorderConnectedTexturedBackground(score, lumaArr, satArr, localRange, w, h, centerWhiteLuma)
    }

    val centerColoredFrac = if (centerTotal > 0) centerColored.toDouble() / centerTotal else 0.0
    val neutralResult = detectPaperCornersFromScore(score, lumaArr, w, h, bgLuma, bgSat)

    var bestResult: PaperDetectionResult? = neutralResult
    var bestScoreArr: IntArray = score
    var bestIsNeutralWhiteDoc = neutralResult != null && centerColoredFrac < 0.22
    if (neutralResult == null || centerColoredFrac >= 0.25) {
      val colorScore = computeColorPaperScore(px, w, h, bgR, bgG, bgB)
      if (colorScore != null) {
        val colorResult = detectPaperCornersFromScore(colorScore, lumaArr, w, h, bgLuma, bgSat)
        if (colorResult != null) {
          val neutralBorderTouches =
            neutralResult?.corners?.count { p ->
              p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
            } ?: 0
          val colorBorderTouches =
            colorResult.corners.count { p ->
              p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
            }
          val preferColor =
            neutralResult == null ||
              (centerColoredFrac >= 0.25 &&
                ((neutralBorderTouches >= 2 && colorBorderTouches == 0 && colorResult.confidence >= 0.72f) ||
                  colorResult.areaRatio > neutralResult.areaRatio * 1.20f ||
                  (colorResult.areaRatio >= neutralResult.areaRatio * 0.90f &&
                    colorResult.confidence >= neutralResult.confidence - 0.05f)))
          if (preferColor) {
            bestResult = colorResult
            bestScoreArr = colorScore
            bestIsNeutralWhiteDoc = false
          }
        }
      }
    }

    // Stage-3: 3D RGB-Gradient Polar-Hough Card Detector for multi-color ID cards (CCCD, GPLX,
    // BHYT, Passport, Business Cards) held in hand or placed over bright tile floors where
    // brightness/single-color segmentation merges the hand or floor into the card!
    val curBest = bestResult
    fun countCornerPins(pts: List<NormPoint>): Int =
      pts.count { p ->
        (p.x <= 0.015f || p.x >= 0.985f) && (p.y <= 0.015f || p.y >= 0.985f)
      }
    val curBorderTouches =
      curBest?.corners?.count { p ->
        p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
      } ?: 4
    val curCornerPins = curBest?.corners?.let { countCornerPins(it) } ?: 4
    val curSkinFrac = if (curBest != null) estimateQuadSkinFraction(px, w, h, curBest.corners) else 1.0
    val isWhiteDocument = curBest != null && centerColoredFrac < 0.18 && curSkinFrac <= 0.15
    val isSmallLowConfSlice = curBest != null && curBest.areaRatio < 0.35f && curBest.confidence < 0.85f
    if (
      curBest == null ||
        curBorderTouches >= 2 ||
        curSkinFrac > 0.20 ||
        centerColoredFrac >= 0.25 ||
        isSmallLowConfSlice
    ) {
      val rgbCard = detectCardCornersRgbHough(px, lumaArr, w, h)
      if (rgbCard != null) {
        val rgbBorderTouches =
          rgbCard.corners.count { p ->
            p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
          }
        val rgbCornerPins = countCornerPins(rgbCard.corners)
        val rgbSkinFrac = estimateQuadSkinFraction(px, w, h, rgbCard.corners)
        fun maxAngleErrDeg(pts: List<NormPoint>): Double {
          var worst = 0.0
          for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val cur = pts[i]
            val next = pts[(i + 1) % 4]
            val v1x = (prev.x - cur.x) * w.toDouble()
            val v1y = (prev.y - cur.y) * h.toDouble()
            val v2x = (next.x - cur.x) * w.toDouble()
            val v2y = (next.y - cur.y) * h.toDouble()
            val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
            if (denom > 1e-3) {
              val cosA = clampD((v1x * v2x + v1y * v2y) / denom, -1.0, 1.0)
              val deg = Math.toDegrees(kotlin.math.acos(cosA))
              worst = max(worst, abs(deg - 90.0))
            }
          }
          return worst
        }
        val rgbBeatsCurrent =
          when {
            curBest == null -> true
            curSkinFrac > 0.20 ->
              rgbSkinFrac < curSkinFrac - 0.05 && rgbCornerPins <= curCornerPins
            centerColoredFrac >= 0.25 ->
              (curCornerPins > rgbCornerPins && rgbCard.confidence >= 0.88f && rgbSkinFrac <= 0.18) ||
                (curBorderTouches >= 2 && rgbBorderTouches < curBorderTouches && rgbCornerPins <= curCornerPins) ||
                (rgbBorderTouches == 0 &&
                  rgbSkinFrac <= 0.18 &&
                  rgbCard.areaRatio >= curBest.areaRatio * 1.22f &&
                  rgbCard.confidence >= 0.85f) ||
                (curBorderTouches == 0 &&
                  rgbBorderTouches == 0 &&
                  rgbSkinFrac <= 0.18 &&
                  rgbCard.confidence >= 0.90f &&
                  rgbCard.areaRatio in (curBest.areaRatio * 0.78f)..(curBest.areaRatio * 1.40f) &&
                  maxAngleErrDeg(curBest.corners) > maxAngleErrDeg(rgbCard.corners) + 4.0) ||
                (rgbBorderTouches <= curBorderTouches &&
                  rgbCornerPins <= curCornerPins &&
                  rgbCard.confidence >= curBest.confidence + 0.03f)
            isWhiteDocument ->
              (rgbCard.areaRatio >= curBest.areaRatio * 1.65f &&
                curBest.areaRatio < 0.35f &&
                curBest.confidence < 0.85f &&
                rgbCard.confidence >= 0.90f &&
                rgbCornerPins == 0) ||
                (rgbCard.areaRatio >= curBest.areaRatio * 0.75f &&
                  rgbCard.confidence >= curBest.confidence &&
                  rgbBorderTouches < curBorderTouches &&
                  rgbCornerPins <= curCornerPins)
            else ->
              rgbCard.areaRatio >= curBest.areaRatio * 0.75f &&
                rgbCard.confidence >= curBest.confidence &&
                rgbBorderTouches < curBorderTouches &&
                rgbCornerPins <= curCornerPins
          }
        if (rgbBeatsCurrent) {
          return finalizeDetectedResult(rgbCard, w, h, docScore = null, lumaArr = lumaArr, isNeutralWhiteDoc = false)
        }
      }
    }
    return bestResult?.let {
      finalizeDetectedResult(it, w, h, docScore = bestScoreArr, lumaArr = lumaArr, isNeutralWhiteDoc = bestIsNeutralWhiteDoc)
    }
  }

  internal fun computeLocalLumaRange3x3(lumaArr: FloatArray, w: Int, h: Int): FloatArray {
    val out = FloatArray(w * h)
    for (y in 0 until h) {
      val y0 = max(0, y - 1)
      val y1 = min(h - 1, y + 1)
      val outRow = y * w
      for (x in 0 until w) {
        val x0 = max(0, x - 1)
        val x1 = min(w - 1, x + 1)
        var mn = 255f
        var mx = 0f
        for (ny in y0..y1) {
          val nRow = ny * w
          for (nx in x0..x1) {
            val v = lumaArr[nRow + nx]
            if (v < mn) mn = v
            if (v > mx) mx = v
          }
        }
        out[outRow + x] = mx - mn
      }
    }
    return out
  }

  /**
   * Floods border-connected high-texture / rough background regions (e.g. speckled granite,
   * crackled gray laminate, woven fabric) while treating smooth bright-white paper margins as
   * an impermeable barrier so interior printed text is never invaded.
   */
  internal fun suppressBorderConnectedTexturedBackground(
    score: IntArray,
    lumaArr: FloatArray,
    satArr: IntArray,
    localRange: FloatArray,
    w: Int,
    h: Int,
    centerWhiteLuma: Double,
  ): Boolean {
    val total = w * h
    if (w < 16 || h < 16 || score.size < total || lumaArr.size < total || satArr.size < total || localRange.size < total) {
      return false
    }

    val isHighRange = ByteArray(total) { i -> if (localRange[i] >= 12f) 1 else 0 }
    val texDensity = IntArray(total)
    for (y in 0 until h) {
      val y0 = max(0, y - 2)
      val y1 = min(h - 1, y + 2)
      val outRow = y * w
      for (x in 0 until w) {
        val x0 = max(0, x - 2)
        val x1 = min(w - 1, x + 2)
        var cnt = 0
        for (ny in y0..y1) {
          val nRow = ny * w
          for (nx in x0..x1) {
            cnt += isHighRange[nRow + nx].toInt()
          }
        }
        texDensity[outRow + x] = cnt
      }
    }

    val smoothPaperFloor = clampD(centerWhiteLuma - 34.0, 145.0, 205.0)
    val bgDarkFloor = min(130.0, centerWhiteLuma - 45.0)

    val smoothBarrier = ByteArray(total)
    val bgRough = ByteArray(total)
    for (p in 0 until total) {
      val lv = lumaArr[p].toDouble()
      if (lv >= smoothPaperFloor && satArr[p] <= 20 && localRange[p] <= 10f) {
        smoothBarrier[p] = 1
      }
      if (texDensity[p] >= 7 || lv < bgDarkFloor) {
        bgRough[p] = 1
      }
    }

    val visited = ByteArray(total)
    val queue = IntArray(total)
    var qh = 0
    var qt = 0

    for (y in 0 until h) {
      val borderY = y <= 1 || y >= h - 2
      val row = y * w
      for (x in 0 until w) {
        if (!borderY && x > 1 && x < w - 2) continue
        val p = row + x
        if (visited[p].toInt() != 0 || smoothBarrier[p].toInt() != 0) continue
        if (bgRough[p].toInt() != 0 || localRange[p] >= 12f || lumaArr[p] < smoothPaperFloor) {
          visited[p] = 1
          queue[qt++] = p
        }
      }
    }
    if (qt == 0) return false

    while (qh < qt) {
      val cur = queue[qh++]
      val cy = cur / w
      val cx = cur - cy * w
      if (cx > 0) {
        val n = cur - 1
        if (visited[n].toInt() == 0 && smoothBarrier[n].toInt() == 0 &&
          (bgRough[n].toInt() != 0 || lumaArr[n] < smoothPaperFloor || satArr[n] > 22)
        ) {
          visited[n] = 1
          queue[qt++] = n
        }
      }
      if (cx + 1 < w) {
        val n = cur + 1
        if (visited[n].toInt() == 0 && smoothBarrier[n].toInt() == 0 &&
          (bgRough[n].toInt() != 0 || lumaArr[n] < smoothPaperFloor || satArr[n] > 22)
        ) {
          visited[n] = 1
          queue[qt++] = n
        }
      }
      if (cy > 0) {
        val n = cur - w
        if (visited[n].toInt() == 0 && smoothBarrier[n].toInt() == 0 &&
          (bgRough[n].toInt() != 0 || lumaArr[n] < smoothPaperFloor || satArr[n] > 22)
        ) {
          visited[n] = 1
          queue[qt++] = n
        }
      }
      if (cy + 1 < h) {
        val n = cur + w
        if (visited[n].toInt() == 0 && smoothBarrier[n].toInt() == 0 &&
          (bgRough[n].toInt() != 0 || lumaArr[n] < smoothPaperFloor || satArr[n] > 22)
        ) {
          visited[n] = 1
          queue[qt++] = n
        }
      }
    }

    val floodedFrac = qt.toDouble() / total
    if (floodedFrac !in 0.03..0.78) return false

    val cMinX = (w * 0.25f).roundToInt()
    val cMaxX = (w * 0.75f).roundToInt()
    val cMinY = (h * 0.25f).roundToInt()
    val cMaxY = (h * 0.75f).roundToInt()
    var centerTotal = 0
    var centerUnflooded = 0
    for (y in cMinY until cMaxY) {
      val row = y * w
      for (x in cMinX until cMaxX) {
        centerTotal++
        if (visited[row + x].toInt() == 0) centerUnflooded++
      }
    }
    val centerUnfloodedFrac = if (centerTotal > 0) centerUnflooded.toDouble() / centerTotal else 0.0
    if (centerUnfloodedFrac < 0.45) return false

    for (i in 0 until qt) {
      val p = queue[i]
      if (score[p] > 18) score[p] = 18
    }
    return true
  }

  private fun finalizeDetectedResult(
    res: PaperDetectionResult,
    w: Int,
    h: Int,
    docScore: IntArray? = null,
    lumaArr: FloatArray? = null,
    isNeutralWhiteDoc: Boolean = false,
  ): PaperDetectionResult {
    var cur = repairDogEaredCorner(res.corners, w, h)
    if (docScore != null && docScore.size >= w * h) {
      val brightSeed = ByteArray(w * h) { i -> if (docScore[i] >= 130) 1 else 0 }
      val paperOrInkMask = fillInteriorHoles(morphBinary(brightSeed, w, h, 2, true), w, h)
      cur = repairOutwardRogueCorner(cur, docScore, paperOrInkMask, w, h)
      if (isNeutralWhiteDoc && lumaArr != null && lumaArr.size >= w * h) {
        cur = expandEdgesSlicingWhitePaper(cur, docScore, paperOrInkMask, lumaArr, w, h)
      }
    }
    if (cur === res.corners) return res
    val repPx = cur.map { doubleArrayOf((it.x * w).toDouble(), (it.y * h).toDouble()) }
    val newAreaRatio = clampF((quadArea(repPx) / max(1.0, w.toDouble() * h.toDouble())).toFloat(), 0f, 0.99f)
    return PaperDetectionResult(corners = cur, confidence = res.confidence, areaRatio = newAreaRatio)
  }

  /**
   * Computes dual-depth inward paper purity for each of the 4 edges [TL->TR, TR->BR, BR->BL, BL->TL].
   * Sampling at TWO inward depths (~2.0% and ~4.2% of min(w, h), capped proportionally to opposite-edge
   * distance) catches thin bright desk rims separated from the real document by a gap of desk pixels.
   */
  internal fun computeEdgeInnerPurities(
    ordered: List<DoubleArray>,
    score: IntArray,
    paperOrInkMask: ByteArray,
    w: Int,
    h: Int,
  ): DoubleArray {
    val purities = DoubleArray(4) { 0.0 }
    if (ordered.size != 4 || w <= 0 || h <= 0) return purities
    val mx = ordered.sumOf { it[0] } * 0.25
    val my = ordered.sumOf { it[1] } * 0.25
    val minDim = min(w, h).toDouble()
    val samples = 12
    for (k in 0 until 4) {
      val a = ordered[k]
      val b = ordered[(k + 1) % 4]
      val oppA = ordered[(k + 2) % 4]
      val oppB = ordered[(k + 3) % 4]
      val midX = (a[0] + b[0]) * 0.5
      val midY = (a[1] + b[1]) * 0.5
      val oppMidX = (oppA[0] + oppB[0]) * 0.5
      val oppMidY = (oppA[1] + oppB[1]) * 0.5
      val oppDist = max(1.0, hypot(oppMidX - midX, oppMidY - midY))
      val dx = b[0] - a[0]
      val dy = b[1] - a[1]
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * (midX - mx) + ny * (midY - my) < 0.0) {
        nx = -nx
        ny = -ny
      }
      val d1 = min(max(2.5, minDim * 0.020), oppDist * 0.08)
      val d2 = min(max(5.0, minDim * 0.042), oppDist * 0.16)
      var ok = 0
      var inFrameSamples = 0
      for (si in 0 until samples) {
        val t = 0.10 + 0.80 * si / (samples - 1)
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        if (ex !in 0.0..(w - 1.0) || ey !in 0.0..(h - 1.0)) continue
        val x1 = (ex - nx * d1).roundToInt()
        val y1 = (ey - ny * d1).roundToInt()
        val x2 = (ex - nx * d2).roundToInt()
        val y2 = (ey - ny * d2).roundToInt()
        if (x1 !in 0 until w || y1 !in 0 until h || x2 !in 0 until w || y2 !in 0 until h) continue
        inFrameSamples++
        val i1 = y1 * w + x1
        val i2 = y2 * w + x2
        val ok1 = paperOrInkMask[i1].toInt() == 1 || score[i1] >= 120
        val ok2 = paperOrInkMask[i2].toInt() == 1 || score[i2] >= 120
        if (ok1 && ok2) ok++
      }
      purities[k] = if (inFrameSamples >= 4) ok.toDouble() / inFrameSamples else 0.0
    }
    return purities
  }

  /**
   * Repairs a single corner snapped OUTWARD onto a bright background edge / silver desk rim across
   * a gap of non-paper desk pixels. Uses parallelogram completion from the 3 clean corners, strictly
   * requiring: (a) opposite corner is a true right angle (<= 7.5° error), (b) moving inward strictly
   * improves incident-edge paper purity by >= 0.12 (to >= 0.80), and (c) angle error drops sharply.
   */
  internal fun repairOutwardRogueCorner(
    corners: List<NormPoint>,
    score: IntArray,
    paperOrInkMask: ByteArray,
    imgW: Int,
    imgH: Int,
  ): List<NormPoint> {
    if (corners.size != 4 || imgW <= 0 || imgH <= 0 || score.size < imgW * imgH || paperOrInkMask.size < imgW * imgH) {
      return corners
    }
    val w = imgW.toDouble()
    val h = imgH.toDouble()

    fun vertexAnglesDeg(pts: List<NormPoint>): DoubleArray =
      DoubleArray(4) { i ->
        val prev = pts[(i + 3) % 4]
        val cur = pts[i]
        val next = pts[(i + 1) % 4]
        val v1x = (prev.x - cur.x) * w
        val v1y = (prev.y - cur.y) * h
        val v2x = (next.x - cur.x) * w
        val v2y = (next.y - cur.y) * h
        val len = max(1e-6, hypot(v1x, v1y) * hypot(v2x, v2y))
        Math.toDegrees(acos(((v1x * v2x + v1y * v2y) / len).coerceIn(-1.0, 1.0)))
      }

    fun toPx(pts: List<NormPoint>): List<DoubleArray> = pts.map { doubleArrayOf(it.x * w, it.y * h) }

    val origAngles = vertexAnglesDeg(corners)
    val origMaxErr = origAngles.maxOf { abs(it - 90.0) }
    if (origMaxErr <= 7.5) return corners

    val origPx = toPx(corners)
    val origArea = quadArea(origPx)
    if (origArea <= 1.0) return corners
    val origPurities = computeEdgeInnerPurities(origPx, score, paperOrInkMask, imgW, imgH)

    val cx = corners.sumOf { it.x.toDouble() } * 0.25 * w
    val cy = corners.sumOf { it.y.toDouble() } * 0.25 * h
    val diagPx =
      max(
        hypot((corners[2].x - corners[0].x) * w, (corners[2].y - corners[0].y) * h),
        hypot((corners[3].x - corners[1].x) * w, (corners[3].y - corners[1].y) * h),
      )

    var bestCandidate: List<NormPoint>? = null
    var bestImprovement = 0.0

    for (i in 0 until 4) {
      val oppIdx = (i + 2) % 4
      if (abs(origAngles[oppIdx] - 90.0) > 7.5) continue

      val prevEdge = (i + 3) % 4
      val nextEdge = i
      val oldMinIncidentPurity = min(origPurities[prevEdge], origPurities[nextEdge])
      if (oldMinIncidentPurity >= 0.78) continue

      val prev = corners[(i + 3) % 4]
      val cur = corners[i]
      val next = corners[(i + 1) % 4]
      val opp = corners[oppIdx]

      val expX = prev.x + next.x - opp.x
      val expY = prev.y + next.y - opp.y
      if (expX !in -0.14f..1.14f || expY !in -0.14f..1.14f) continue

      val shiftPx = hypot((expX - cur.x) * w, (expY - cur.y) * h)
      if (shiftPx < diagPx * 0.035) continue

      // Must pull the outward rogue corner INWARD toward the quad centroid
      val oldDist = hypot(cur.x * w - cx, cur.y * h - cy)
      val newDist = hypot(expX * w - cx, expY * h - cy)
      if (newDist >= oldDist) continue

      val candidate = corners.toMutableList()
      candidate[i] = NormPoint(expX, expY)
      val candPx = toPx(candidate)
      val newArea = quadArea(candPx)
      val areaRatio = newArea / origArea
      if (areaRatio !in 0.68..0.96) continue

      val newMaxErr = vertexAnglesDeg(candidate).maxOf { abs(it - 90.0) }
      if (newMaxErr > 6.0 || newMaxErr >= origMaxErr - 4.0) continue

      val candPurities = computeEdgeInnerPurities(candPx, score, paperOrInkMask, imgW, imgH)
      val newMinIncidentPurity = min(candPurities[prevEdge], candPurities[nextEdge])
      if (newMinIncidentPurity < oldMinIncidentPurity + 0.12 || newMinIncidentPurity < 0.80) continue

      val improvement = origMaxErr - newMaxErr
      if (improvement > bestImprovement) {
        bestImprovement = improvement
        bestCandidate = candidate
      }
    }
    return bestCandidate ?: corners
  }

  /**
   * Expands any interior edge of a detected white-paper quad outward to the actual paper-to-desk
   * cliff when the edge itself cuts straight across continuous neutral white paper (e.g. a slightly
   * shaded bottom margin clipped upward on stacked sheets).
   */
  private fun expandEdgesSlicingWhitePaper(
    corners: List<NormPoint>,
    score: IntArray,
    paperOrInkMask: ByteArray,
    lumaArr: FloatArray,
    w: Int,
    h: Int,
  ): List<NormPoint> {
    if (corners.size != 4 || w < 40 || h < 40) return corners
    val pts = corners.map { doubleArrayOf(it.x.toDouble() * w, it.y.toDouble() * h) }
    val mx = pts.sumOf { it[0] } * 0.25
    val my = pts.sumOf { it[1] } * 0.25
    val minDim = min(w, h).toDouble()
    val maxStep = clampI((minDim * 0.14).roundToInt(), 8, 36)

    fun maxCornerAngleErr(q: List<DoubleArray>): Double {
      var worst = 0.0
      for (i in 0 until 4) {
        val prev = q[(i + 3) % 4]
        val cur = q[i]
        val next = q[(i + 1) % 4]
        val v1x = prev[0] - cur[0]
        val v1y = prev[1] - cur[1]
        val v2x = next[0] - cur[0]
        val v2y = next[1] - cur[1]
        val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
        if (denom > 1e-3) {
          val cosA = clampD((v1x * v2x + v1y * v2y) / denom, -1.0, 1.0)
          worst = max(worst, abs(Math.toDegrees(acos(cosA)) - 90.0))
        }
      }
      return worst
    }

    val origMaxAngleErr = maxCornerAngleErr(pts)
    val lines =
      Array(4) { k ->
        fitRobustLine(emptyList(), pts[k], pts[(k + 1) % 4])
      }
    var anyExpanded = false

    val dIn = max(3.0, minDim * 0.030)
    val dOut1 = max(2.5, minDim * 0.025)
    val dOut2 = max(5.0, minDim * 0.055)

    for (k in 0 until 4) {
      val a = pts[k]
      val b = pts[(k + 1) % 4]
      val isBorderEdge =
        (a[0] <= 3.0 && b[0] <= 3.0) ||
          (a[0] >= w - 4.0 && b[0] >= w - 4.0) ||
          (a[1] <= 3.0 && b[1] <= 3.0) ||
          (a[1] >= h - 4.0 && b[1] >= h - 4.0)
      if (isBorderEdge) continue

      val dx = b[0] - a[0]
      val dy = b[1] - a[1]
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
        nx = -nx
        ny = -ny
      }

      // Check whether the edge itself and just outside it remain continuous neutral white paper
      val checkN = 10
      var onOk = 0
      var outTotal = 0
      var outOk = 0
      var inLumaSum = 0.0
      var inLumaCnt = 0
      var outLumaSum = 0.0
      var outLumaCnt = 0
      for (si in 0 until checkN) {
        val t = 0.12 + 0.76 * si / (checkN - 1)
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        val eIdx = clampI(ey.roundToInt(), 0, h - 1) * w + clampI(ex.roundToInt(), 0, w - 1)
        if (score[eIdx] >= 120) onOk++
        val ix = clampI((ex - nx * dIn).roundToInt(), 0, w - 1)
        val iy = clampI((ey - ny * dIn).roundToInt(), 0, h - 1)
        val iIdx = iy * w + ix
        if (score[iIdx] >= 125) {
          inLumaSum += lumaArr[iIdx]
          inLumaCnt++
        }
        for (d in doubleArrayOf(dOut1, dOut2)) {
          val ox = (ex + nx * d).roundToInt()
          val oy = (ey + ny * d).roundToInt()
          if (ox in 0 until w && oy in 0 until h) {
            outTotal++
            val oIdx = oy * w + ox
            if (score[oIdx] >= 135) {
              outOk++
              outLumaSum += lumaArr[oIdx]
              outLumaCnt++
            }
          }
        }
      }
      val onFrac = onOk.toDouble() / checkN
      val outFrac = if (outTotal > 0) outOk.toDouble() / outTotal else 0.0
      val lumaClose =
        inLumaCnt >= 4 && outLumaCnt >= 6 && abs(inLumaSum / inLumaCnt - outLumaSum / outLumaCnt) <= 26.0
      if (onFrac < 0.75 || outFrac < 0.82 || !lumaClose) continue

      // March outward from d = 0..maxStep to locate the true paper-to-desk cliff (2 consecutive < 110)
      val cliffPts = ArrayList<DoubleArray>(14)
      val marchN = 14
      for (si in 0 until marchN) {
        val t = 0.12 + 0.76 * si / (marchN - 1)
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        var foundStep = -1
        for (d in 1 until maxStep) {
          val x1 = (ex + nx * d).roundToInt()
          val y1 = (ey + ny * d).roundToInt()
          val x2 = (ex + nx * (d + 1)).roundToInt()
          val y2 = (ey + ny * (d + 1)).roundToInt()
          if (x1 !in 0 until w || y1 !in 0 until h || x2 !in 0 until w || y2 !in 0 until h) break
          if (score[y1 * w + x1] < 110 && score[y2 * w + x2] < 110) {
            foundStep = d
            break
          }
        }
        if (foundStep >= 2) {
          cliffPts.add(doubleArrayOf(ex + nx * (foundStep - 0.5), ey + ny * (foundStep - 0.5)))
        }
      }
      if (cliffPts.size >= 9) {
        lines[k] = fitRobustLine(cliffPts, a, b)
        anyExpanded = true
      }
    }
    if (!anyExpanded) return corners

    val expanded =
      listOf(
        intersectLines(lines[3], lines[0]),
        intersectLines(lines[0], lines[1]),
        intersectLines(lines[1], lines[2]),
        intersectLines(lines[2], lines[3]),
      )
    if (
      expanded.any { p ->
        p == null || !p[0].isFinite() || !p[1].isFinite() || p[0] < -2.0 || p[0] > w + 2.0 || p[1] < -2.0 || p[1] > h + 2.0
      }
    ) {
      return corners
    }
    val orderedPx = orderCornersTLTRBRBL(expanded.map { it!! })
    val normPts =
      orderedPx.map { p ->
        NormPoint(clampF((p[0] / w).toFloat(), 0f, 1f), clampF((p[1] / h).toFloat(), 0f, 1f))
      }
    val newAreaRatio = (quadArea(orderedPx) / max(1.0, w.toDouble() * h.toDouble())).toFloat()
    if (!isSafeAutoCropQuad(normPts, w, h, newAreaRatio)) return corners
    val newMaxAngleErr = maxCornerAngleErr(orderedPx)
    if (newMaxAngleErr > max(origMaxAngleErr + 2.0, 8.5)) return corners
    val newMinPurity = computeEdgeInnerPurities(orderedPx, score, paperOrInkMask, w, h).minOrNull() ?: 0.0
    if (newMinPurity < 0.82) return corners
    return normPts
  }

  /**
   * Repairs a single folded / dog-eared corner (e.g. stapled top-right sheet corner tilted away
   * or a thumb/shadow denting one corner inward) using parallelogram completion from the 3 clean
   * corners. Strictly requires the opposite corner to be a true right angle (<= 7.5° error) so
   * genuine 3D tilted trapezoids are NEVER distorted.
   */
  internal fun repairDogEaredCorner(
    corners: List<NormPoint>,
    imgW: Int,
    imgH: Int,
  ): List<NormPoint> {
    if (corners.size != 4 || imgW <= 0 || imgH <= 0) return corners
    val w = imgW.toDouble()
    val h = imgH.toDouble()

    fun vertexAnglesDeg(pts: List<NormPoint>): DoubleArray =
      DoubleArray(4) { i ->
        val prev = pts[(i + 3) % 4]
        val cur = pts[i]
        val next = pts[(i + 1) % 4]
        val v1x = (prev.x - cur.x) * w
        val v1y = (prev.y - cur.y) * h
        val v2x = (next.x - cur.x) * w
        val v2y = (next.y - cur.y) * h
        val len = max(1e-6, hypot(v1x, v1y) * hypot(v2x, v2y))
        Math.toDegrees(acos(((v1x * v2x + v1y * v2y) / len).coerceIn(-1.0, 1.0)))
      }

    fun areaPx(pts: List<NormPoint>): Double =
      quadArea(pts.map { doubleArrayOf(it.x * w, it.y * h) })

    val origAngles = vertexAnglesDeg(corners)
    val origMaxErr = origAngles.maxOf { abs(it - 90.0) }
    if (origMaxErr <= 7.5) return corners

    val origArea = areaPx(corners)
    if (origArea <= 1.0) return corners

    val cx = corners.sumOf { it.x.toDouble() } * 0.25 * w
    val cy = corners.sumOf { it.y.toDouble() } * 0.25 * h
    val diagPx =
      max(
        hypot((corners[2].x - corners[0].x) * w, (corners[2].y - corners[0].y) * h),
        hypot((corners[3].x - corners[1].x) * w, (corners[3].y - corners[1].y) * h),
      )

    var bestCandidate: List<NormPoint>? = null
    var bestImprovement = 0.0

    for (i in 0 until 4) {
      val oppIdx = (i + 2) % 4
      // Opposite corner must be a clean right angle — rules out real 3D perspective trapezoids!
      if (abs(origAngles[oppIdx] - 90.0) > 7.5) continue

      val prev = corners[(i + 3) % 4]
      val cur = corners[i]
      val next = corners[(i + 1) % 4]
      val opp = corners[oppIdx]

      val expX = prev.x + next.x - opp.x
      val expY = prev.y + next.y - opp.y
      if (expX !in -0.14f..1.14f || expY !in -0.14f..1.14f) continue

      val shiftPx = hypot((expX - cur.x) * w, (expY - cur.y) * h)
      if (shiftPx < diagPx * 0.035) continue

      // Must push the dented/folded corner OUTWARD away from the quad centroid
      val oldDist = hypot(cur.x * w - cx, cur.y * h - cy)
      val newDist = hypot(expX * w - cx, expY * h - cy)
      if (newDist <= oldDist) continue

      val candidate = corners.toMutableList()
      candidate[i] = NormPoint(expX, expY)

      val newArea = areaPx(candidate)
      val areaRatio = newArea / origArea
      if (areaRatio !in 1.03..1.35) continue

      val newMaxErr = vertexAnglesDeg(candidate).maxOf { abs(it - 90.0) }
      if (newMaxErr > 6.0 || newMaxErr >= origMaxErr - 4.0) continue

      val improvement = origMaxErr - newMaxErr
      if (improvement > bestImprovement) {
        bestImprovement = improvement
        bestCandidate = candidate
      }
    }
    return bestCandidate ?: corners
  }

  private fun isWarmSkinRgb(r: Int, g: Int, b: Int): Boolean =
    r > g && g > b && (r - b) >= 42 && (r - g) in 16..82 && g * 2 >= r && r in 80..230

  private fun estimateQuadSkinFraction(
    px: IntArray,
    w: Int,
    h: Int,
    corners: List<NormPoint>,
  ): Double {
    if (corners.size != 4) return 0.0
    var skinCnt = 0
    val gridN = 8
    for (ui in 0 until gridN) {
      val u = 0.08 + 0.84 * ui / (gridN - 1)
      for (vi in 0 until gridN) {
        val v = 0.08 + 0.84 * vi / (gridN - 1)
        val qx =
          (1 - u) * (1 - v) * corners[0].x +
            u * (1 - v) * corners[1].x +
            u * v * corners[2].x +
            (1 - u) * v * corners[3].x
        val qy =
          (1 - u) * (1 - v) * corners[0].y +
            u * (1 - v) * corners[1].y +
            u * v * corners[2].y +
            (1 - u) * v * corners[3].y
        val ix = clampI((qx * w).roundToInt(), 0, w - 1)
        val iy = clampI((qy * h).roundToInt(), 0, h - 1)
        val c = px[iy * w + ix]
        if (isWarmSkinRgb((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) skinCnt++
      }
    }
    return skinCnt.toDouble() / (gridN * gridN)
  }

  /**
   * 3D RGB-Gradient Polar-Hough Card Detector:
   * Finds multi-color rectangular cards (CCCD, CMND, GPLX, BHYT, Passport, Business Card)
   * directly from their 4 straight RGB color-contrast edges — immune to bright white tile floors
   * AND human hands holding the card!
   */
  internal fun detectCardCornersRgbHough(
    px: IntArray,
    lumaArr: FloatArray,
    w: Int,
    h: Int,
  ): PaperDetectionResult? {
    if (w < 48 || h < 48 || px.size < w * h || lumaArr.size < w * h) return null

    // 1. 3x3 box-blurred R, G, B planes to suppress fine texture while preserving crisp card edges
    val rB = FloatArray(w * h)
    val gB = FloatArray(w * h)
    val bB = FloatArray(w * h)
    for (y in 0 until h) {
      val ym = max(0, y - 1) * w
      val y0 = y * w
      val yp = min(h - 1, y + 1) * w
      for (x in 0 until w) {
        val xm = max(0, x - 1)
        val xp = min(w - 1, x + 1)
        var sr = 0
        var sg = 0
        var sb = 0
        val idxs = intArrayOf(ym + xm, ym + x, ym + xp, y0 + xm, y0 + x, y0 + xp, yp + xm, yp + x, yp + xp)
        for (i in idxs) {
          val c = px[i]
          sr += (c shr 16) and 0xFF
          sg += (c shr 8) and 0xFF
          sb += c and 0xFF
        }
        val outI = y0 + x
        rB[outI] = sr / 9f
        gB[outI] = sg / 9f
        bB[outI] = sb / 9f
      }
    }

    // 2. 3D RGB gradient magnitude & dominant-channel orientation
    val innerW = w - 2
    val innerH = h - 2
    val mags = FloatArray(innerW * innerH)
    val gxs = FloatArray(innerW * innerH)
    val gys = FloatArray(innerW * innerH)
    for (y in 1 until h - 1) {
      val row = y * w
      val outRow = (y - 1) * innerW
      for (x in 1 until w - 1) {
        val gxR = rB[row + x + 1] - rB[row + x - 1]
        val gyR = rB[(y + 1) * w + x] - rB[(y - 1) * w + x]
        val gxG = gB[row + x + 1] - gB[row + x - 1]
        val gyG = gB[(y + 1) * w + x] - gB[(y - 1) * w + x]
        val gxB = bB[row + x + 1] - bB[row + x - 1]
        val gyB = bB[(y + 1) * w + x] - bB[(y - 1) * w + x]
        val mR = gxR * gxR + gyR * gyR
        val mG = gxG * gxG + gyG * gyG
        val mB = gxB * gxB + gyB * gyB
        val mag = sqrt((mR + mG + mB).toDouble()).toFloat()
        val idx = outRow + (x - 1)
        mags[idx] = mag
        when {
          mB >= mR && mB >= mG -> {
            gxs[idx] = gxB
            gys[idx] = gyB
          }
          mG >= mR -> {
            gxs[idx] = gxG
            gys[idx] = gyG
          }
          else -> {
            gxs[idx] = gxR
            gys[idx] = gyR
          }
        }
      }
    }

    val sortedMags = mags.copyOf().apply { sort() }
    val p88 = sortedMags[clampI((sortedMags.size * 0.88).toInt(), 0, sortedMags.lastIndex)]
    val thMag = clampF(p88, 22f, 48f)

    // 3. Gradient-oriented Polar Hough voting
    val diag = hypot(w.toDouble(), h.toDouble()).toInt() + 2
    val rhoStep = 2
    val numRho = (2 * diag) / rhoStep + 1
    val acc = FloatArray(180 * numRho)
    val cosT = DoubleArray(180) { a -> cos(Math.toRadians(a.toDouble())) }
    val sinT = DoubleArray(180) { a -> sin(Math.toRadians(a.toDouble())) }

    for (iy in 0 until innerH) {
      val y = iy + 1
      val row = iy * innerW
      for (ix in 0 until innerW) {
        val idx = row + ix
        val m = mags[idx]
        if (m < thMag) continue
        val x = ix + 1
        var deg = Math.toDegrees(atan2(gys[idx].toDouble(), gxs[idx].toDouble())) % 180.0
        if (deg < 0.0) deg += 180.0
        val ai0 = deg.roundToInt() % 180
        val wgt = min(m, 160f) / 160f
        for (da in -2..2) {
          val ai = (ai0 + da + 180) % 180
          val rho = x * cosT[ai] + y * sinT[ai]
          val ri = ((rho + diag) / rhoStep).roundToInt()
          if (ri in 0 until numRho) {
            val kW = if (da == 0) 1.0f else if (abs(da) == 1) 0.7f else 0.4f
            acc[ai * numRho + ri] += wgt * kW
          }
        }
      }
    }

    data class RgbHoughLine(
      val votes: Float,
      val angleDeg: Int,
      val rho: Double,
      val isFrameBorder: Boolean = false,
    )
    val peaks = ArrayList<RgbHoughLine>(48)
    val accWork = acc.copyOf()
    repeat(44) {
      var bestIdx = -1
      var bestVal = 7.5f
      for (i in accWork.indices) {
        if (accWork[i] > bestVal) {
          bestVal = accWork[i]
          bestIdx = i
        }
      }
      if (bestIdx < 0) return@repeat
      val ai = bestIdx / numRho
      val ri = bestIdx - ai * numRho
      val rho = (ri * rhoStep - diag).toDouble()
      peaks.add(RgbHoughLine(bestVal, ai, rho))
      for (da in -4..4) {
        val rawA = ai + da
        val a2 = (rawA + 180) % 180
        val rCenter =
          if (rawA < 0 || rawA >= 180) ((-rho + diag) / rhoStep).roundToInt() else ri
        val rLo = max(0, rCenter - 3)
        val rHi = min(numRho - 1, rCenter + 3)
        val rowOff = a2 * numRho
        for (rIdx in rLo..rHi) accWork[rowOff + rIdx] = 0f
      }
    }
    if (peaks.size < 2) return null
    // Add synthetic frame-border lines so close-up ID cards touching left/right (or top/bottom)
    // frame edges can still form clean 4-corner quads instead of returning null!
    peaks.add(RgbHoughLine(0f, 0, 1.0, isFrameBorder = true))
    peaks.add(RgbHoughLine(0f, 0, (w - 2).toDouble(), isFrameBorder = true))
    peaks.add(RgbHoughLine(0f, 90, 1.0, isFrameBorder = true))
    peaks.add(RgbHoughLine(0f, 90, (h - 2).toDouble(), isFrameBorder = true))

    fun angDiff(a1: Int, a2: Int): Int {
      val d = abs(a1 - a2) % 180
      return min(d, 180 - d)
    }

    fun intersectPolar(l1: RgbHoughLine, l2: RgbHoughLine): DoubleArray? {
      val c1 = cosT[l1.angleDeg]
      val s1 = sinT[l1.angleDeg]
      val c2 = cosT[l2.angleDeg]
      val s2 = sinT[l2.angleDeg]
      val det = c1 * s2 - c2 * s1
      if (abs(det) < 0.25) return null
      val x = (l1.rho * s2 - l2.rho * s1) / det
      val y = (c1 * l2.rho - c2 * l1.rho) / det
      return doubleArrayOf(x, y)
    }

    data class LinePair(val i: Int, val j: Int, val angleDeg: Int)
    val minSep = min(w, h) * 0.10
    val pairs = ArrayList<LinePair>()
    for (i in peaks.indices) {
      for (j in i + 1 until peaks.size) {
        val l1 = peaks[i]
        val l2 = peaks[j]
        if (angDiff(l1.angleDeg, l2.angleDeg) <= 12) {
          val dot = cosT[l1.angleDeg] * cosT[l2.angleDeg] + sinT[l1.angleDeg] * sinT[l2.angleDeg]
          val r2Eff = if (dot < 0.0) -l2.rho else l2.rho
          if (abs(l1.rho - r2Eff) >= minSep) {
            pairs.add(LinePair(i, j, if (l1.votes >= l2.votes) l1.angleDeg else l2.angleDeg))
          }
        }
      }
    }
    if (pairs.size < 2) return null

    var bestScore = -1e9
    var bestOrderedPx: List<DoubleArray>? = null
    var bestAreaRatio = 0f
    var bestConfidence = 0f
    val cxImg = w * 0.5
    val cyImg = h * 0.5

    for (p1 in pairs.indices) {
      for (p2 in p1 + 1 until pairs.size) {
        val pair1 = pairs[p1]
        val pair2 = pairs[p2]
        if (abs(angDiff(pair1.angleDeg, pair2.angleDeg) - 90) > 16) continue

        val borderLineCount =
          (if (peaks[pair1.i].isFrameBorder) 1 else 0) +
            (if (peaks[pair1.j].isFrameBorder) 1 else 0) +
            (if (peaks[pair2.i].isFrameBorder) 1 else 0) +
            (if (peaks[pair2.j].isFrameBorder) 1 else 0)
        if (borderLineCount > 2) continue
        val p1HasBorder = peaks[pair1.i].isFrameBorder || peaks[pair1.j].isFrameBorder
        val p2HasBorder = peaks[pair2.i].isFrameBorder || peaks[pair2.j].isFrameBorder
        if (p1HasBorder && p2HasBorder) continue

        val c0 = intersectPolar(peaks[pair1.i], peaks[pair2.i]) ?: continue
        val c1 = intersectPolar(peaks[pair1.i], peaks[pair2.j]) ?: continue
        val c2 = intersectPolar(peaks[pair1.j], peaks[pair2.j]) ?: continue
        val c3 = intersectPolar(peaks[pair1.j], peaks[pair2.i]) ?: continue
        val rawPts = listOf(c0, c1, c2, c3)
        if (rawPts.any { !it[0].isFinite() || !it[1].isFinite() || it[0] < -6.0 || it[0] > w + 6.0 || it[1] < -6.0 || it[1] > h + 6.0 }) {
          continue
        }

        val ordered = orderCornersTLTRBRBL(rawPts)
        val area = quadArea(ordered)
        val ar = area / (w.toDouble() * h.toDouble())
        if (ar < 0.065 || ar > 0.78) continue

        val normPts =
          ordered.map { p ->
            NormPoint(clampF((p[0] / w).toFloat(), 0f, 1f), clampF((p[1] / h).toFloat(), 0f, 1f))
          }
        if (!isSafeAutoCropQuad(normPts, w, h, ar.toFloat())) continue

        // Require all non-border edges (>= 2) to have strong RGB color step & crisp boundary gradient
        val mx = ordered.sumOf { it[0] } * 0.25
        val my = ordered.sumOf { it[1] } * 0.25
        var minEdgeRgbDiff = Double.POSITIVE_INFINITY
        var sumEdgeRgbDiff = 0.0
        var minEdgeGrad = Double.POSITIVE_INFINITY
        var edgeInSkinCnt = 0
        var borderEdgeCount = 0
        var borderEdgeInvalid = false
        for (k in 0 until 4) {
          val a = ordered[k]
          val b = ordered[(k + 1) % 4]
          val dx = b[0] - a[0]
          val dy = b[1] - a[1]
          val elen = max(1.0, hypot(dx, dy))
          var nx = dy / elen
          var ny = -dx / elen
          if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
            nx = -nx
            ny = -ny
          }
          val isBorderEdge =
            (a[0] <= 4.0 && b[0] <= 4.0) ||
              (a[0] >= w - 5.0 && b[0] >= w - 5.0) ||
              (a[1] <= 4.0 && b[1] <= 4.0) ||
              (a[1] >= h - 5.0 && b[1] >= h - 5.0)
          if (isBorderEdge) {
            borderEdgeCount++
            var bDark = 0
            var bSkin = 0
            var bLumaSum = 0.0
            val bSamples = 12
            for (si in 0 until bSamples) {
              val t = 0.12 + 0.76 * si / (bSamples - 1)
              val ex = a[0] + t * dx
              val ey = a[1] + t * dy
              val ix = clampI((ex - nx * 4.0).roundToInt(), 0, w - 1)
              val iy = clampI((ey - ny * 4.0).roundToInt(), 0, h - 1)
              val idxIn = iy * w + ix
              val rr = rB[idxIn]
              val gg = gB[idxIn]
              val bb = bB[idxIn]
              val bLuma = 0.299 * rr + 0.587 * gg + 0.114 * bb
              bLumaSum += bLuma
              if (bLuma < 92.0) bDark++
              if (isWarmSkinRgb(rr.toInt(), gg.toInt(), bb.toInt())) {
                bSkin++
                edgeInSkinCnt++
              }
            }
            if (bDark > 4 || bSkin > 3 || (bLumaSum / bSamples) < 105.0) {
              borderEdgeInvalid = true
              break
            }
            continue
          }
          var rgbDiffSum = 0.0
          var gradSum = 0.0
          val samples = 12
          for (si in 0 until samples) {
            val t = 0.12 + 0.76 * si / (samples - 1)
            val ex = a[0] + t * dx
            val ey = a[1] + t * dy
            val ix1 = clampI((ex - nx * 4.0).roundToInt(), 0, w - 1)
            val iy1 = clampI((ey - ny * 4.0).roundToInt(), 0, h - 1)
            val ix2 = clampI((ex + nx * 6.0).roundToInt(), 0, w - 1)
            val iy2 = clampI((ey + ny * 6.0).roundToInt(), 0, h - 1)
            val i1 = iy1 * w + ix1
            val i2 = iy2 * w + ix2
            if (isWarmSkinRgb(rB[i1].toInt(), gB[i1].toInt(), bB[i1].toInt())) edgeInSkinCnt++
            rgbDiffSum +=
              hypot(
                (rB[i1] - rB[i2]).toDouble(),
                hypot((gB[i1] - gB[i2]).toDouble(), (bB[i1] - bB[i2]).toDouble()),
              )
            val gxPos = clampI(ex.roundToInt() - 1, 0, innerW - 1)
            val gyPos = clampI(ey.roundToInt() - 1, 0, innerH - 1)
            gradSum += mags[gyPos * innerW + gxPos]
          }
          val avgRgbDiff = rgbDiffSum / samples
          val avgGrad = gradSum / samples
          sumEdgeRgbDiff += avgRgbDiff
          if (avgRgbDiff < minEdgeRgbDiff) minEdgeRgbDiff = avgRgbDiff
          if (avgGrad < minEdgeGrad) minEdgeGrad = avgGrad
        }
        if (borderEdgeInvalid) continue
        val nonBorderEdges = 4 - borderEdgeCount
        if (nonBorderEdges < 2 || minEdgeRgbDiff < 36.0 || minEdgeGrad < 26.0) continue

        // Reject candidate edges that slice straight through the middle of a continuous white paper sheet
        // (e.g. blank gap between a text block and signature/footer on an A4 document).
        // Colored ID cards (CCCD/GPLX) have higher saturation or darker hand/desk outside so remain unaffected.
        var slicesWhitePaper = false
        for (k in 0 until 4) {
          val a = ordered[k]
          val b = ordered[(k + 1) % 4]
          val isBorderEdge =
            (a[0] <= 4.0 && b[0] <= 4.0) ||
              (a[0] >= w - 5.0 && b[0] >= w - 5.0) ||
              (a[1] <= 4.0 && b[1] <= 4.0) ||
              (a[1] >= h - 5.0 && b[1] >= h - 5.0)
          if (isBorderEdge) continue
          val dx = b[0] - a[0]
          val dy = b[1] - a[1]
          val elen = max(1.0, hypot(dx, dy))
          var nx = dy / elen
          var ny = -dx / elen
          if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
            nx = -nx
            ny = -ny
          }
          var inCnt = 0
          var inWhiteCnt = 0
          var inLumaSum = 0.0
          var outCnt = 0
          var outWhiteCnt = 0
          var outLumaSum = 0.0
          val cSamples = 6
          for (si in 0 until cSamples) {
            val t = 0.15 + 0.70 * si / (cSamples - 1)
            val ex = a[0] + t * dx
            val ey = a[1] + t * dy
            val ix = clampI((ex - nx * 6.0).roundToInt(), 0, w - 1)
            val iy = clampI((ey - ny * 6.0).roundToInt(), 0, h - 1)
            val inIdx = iy * w + ix
            val ir = rB[inIdx]
            val ig = gB[inIdx]
            val ib = bB[inIdx]
            val inLuma = 0.299 * ir + 0.587 * ig + 0.114 * ib
            val inSat = max(ir, max(ig, ib)) - min(ir, min(ig, ib))
            inCnt++
            inLumaSum += inLuma
            if (inLuma >= 150.0 && inSat <= 20f) inWhiteCnt++

            for (dOut in doubleArrayOf(10.0, 18.0)) {
              val ox = (ex + nx * dOut).roundToInt()
              val oy = (ey + ny * dOut).roundToInt()
              if (ox in 0 until w && oy in 0 until h) {
                val outIdx = oy * w + ox
                val orr = rB[outIdx]
                val og = gB[outIdx]
                val ob = bB[outIdx]
                val outLuma = 0.299 * orr + 0.587 * og + 0.114 * ob
                val outSat = max(orr, max(og, ob)) - min(orr, min(og, ob))
                outCnt++
                outLumaSum += outLuma
                if (outLuma >= 145.0 && outSat <= 22f) outWhiteCnt++
              }
            }
          }
          if (
            inCnt >= 6 &&
              outCnt >= 12 &&
              inWhiteCnt >= 4 &&
              outWhiteCnt >= 9 &&
              abs(inLumaSum / inCnt - outLumaSum / outCnt) <= 30.0
          ) {
            slicesWhitePaper = true
            break
          }
        }
        if (slicesWhitePaper) continue

        // Interior content check: must have real document/card detail (rejects blank tile floor!)
        // and low warm-skin fraction (rejects hand-merged boxes!)
        var inLumaSum = 0.0
        var inLumaSq = 0.0
        var inSkinCnt = 0
        val gridN = 8
        for (ui in 0 until gridN) {
          val u = 0.08 + 0.84 * ui / (gridN - 1)
          for (vi in 0 until gridN) {
            val v = 0.08 + 0.84 * vi / (gridN - 1)
            val qx =
              (1 - u) * (1 - v) * ordered[0][0] +
                u * (1 - v) * ordered[1][0] +
                u * v * ordered[2][0] +
                (1 - u) * v * ordered[3][0]
            val qy =
              (1 - u) * (1 - v) * ordered[0][1] +
                u * (1 - v) * ordered[1][1] +
                u * v * ordered[2][1] +
                (1 - u) * v * ordered[3][1]
            val ix = clampI(qx.roundToInt(), 0, w - 1)
            val iy = clampI(qy.roundToInt(), 0, h - 1)
            val idx = iy * w + ix
            val lv = lumaArr[idx].toDouble()
            inLumaSum += lv
            inLumaSq += lv * lv
            val c = px[idx]
            if (isWarmSkinRgb((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) inSkinCnt++
          }
        }
        val nGrid = gridN * gridN
        val meanL = inLumaSum / nGrid
        val stdL = sqrt(max(0.0, inLumaSq / nGrid - meanL * meanL))
        val skinFrac = inSkinCnt.toDouble() / nGrid
        if (meanL < 95.0 || stdL < 16.0 || skinFrac > 0.25) continue

        val centerDist = hypot((mx - cxImg) / w, (my - cyImg) / h)
        if (centerDist > 0.36) continue

        // Penalize parallelogram shear & asymmetric trapezoid distortion (prevents mixing wavy clear
        // plastic lamination pouch edges with the crisp factory-cut inner card border!)
        val topW = hypot(ordered[1][0] - ordered[0][0], ordered[1][1] - ordered[0][1])
        val botW = hypot(ordered[2][0] - ordered[3][0], ordered[2][1] - ordered[3][1])
        val leftH = hypot(ordered[3][0] - ordered[0][0], ordered[3][1] - ordered[0][1])
        val rightH = hypot(ordered[2][0] - ordered[1][0], ordered[2][1] - ordered[1][1])
        val minSym = min(min(topW, botW) / max(1.0, max(topW, botW)), min(leftH, rightH) / max(1.0, max(leftH, rightH)))
        var maxAngleErrDeg = 0.0
        for (k in 0 until 4) {
          val prev = ordered[(k + 3) % 4]
          val curr = ordered[k]
          val next = ordered[(k + 1) % 4]
          val v1x = prev[0] - curr[0]
          val v1y = prev[1] - curr[1]
          val v2x = next[0] - curr[0]
          val v2y = next[1] - curr[1]
          val l1 = max(1.0, hypot(v1x, v1y))
          val l2 = max(1.0, hypot(v2x, v2y))
          val cosA = clampD((v1x * v2x + v1y * v2y) / (l1 * l2), -1.0, 1.0)
          val err = abs(kotlin.math.acos(cosA) * 180.0 / PI - 90.0)
          if (err > maxAngleErrDeg) maxAngleErrDeg = err
        }

        val edgeInSkinFrac = edgeInSkinCnt.toDouble() / 48.0
        val qScore =
          (sumEdgeRgbDiff / (nonBorderEdges * 140.0)) * 2.6 +
            (minEdgeRgbDiff / 120.0) * 1.8 +
            min(1.0, minEdgeGrad / 75.0) * 1.2 +
            min(1.0, stdL / 32.0) * 0.9 +
            min(ar, 0.55) * 1.8 -
            borderEdgeCount * 0.15 -
            skinFrac * 2.5 -
            edgeInSkinFrac * 4.5 -
            centerDist * 1.6 -
            (maxAngleErrDeg / 10.0) * 1.05 -
            (1.0 - minSym) * 1.4

        if (qScore > bestScore) {
          bestScore = qScore
          bestOrderedPx = ordered
          bestAreaRatio = clampF(ar.toFloat(), 0f, 0.99f)
          bestConfidence =
            clampF(
              (0.76 + min(0.20, (minEdgeRgbDiff - 36.0) / 280.0)).toFloat(),
              0.76f,
              0.96f,
            )
        }
      }
    }

    val rawWinner = bestOrderedPx ?: return null
    // Sub-pixel Huber-IRLS refinement along the 4 edges using peak 3D RGB gradient locations:
    // Eliminates Polar-Hough's ±1° / ±2px quantization skew so warped cards are razor-straight!
    val refinedPx = refineQuadEdgesByGradient(rawWinner, px, mags, innerW, innerH, w, h)
    val refinedNorm =
      refinedPx.map { p ->
        NormPoint(clampF((p[0] / w).toFloat(), 0f, 1f), clampF((p[1] / h).toFloat(), 0f, 1f))
      }
    // Use exact sub-pixel refined corners (0% outward expansion) so rounded card corners held
    // in hand NEVER pull in triangular wedges of skin/background at the top-left / top-right!
    val chosen = refinedNorm
    if (!isSafeAutoCropQuad(chosen, w, h, bestAreaRatio)) {
      val fallbackNorm =
        rawWinner.map { p ->
          NormPoint(clampF((p[0] / w).toFloat(), 0f, 1f), clampF((p[1] / h).toFloat(), 0f, 1f))
        }
      return PaperDetectionResult(corners = fallbackNorm, confidence = bestConfidence, areaRatio = bestAreaRatio)
    }
    return PaperDetectionResult(corners = chosen, confidence = bestConfidence, areaRatio = bestAreaRatio)
  }

  /**
   * Refines 4 Hough quad edges to sub-pixel precision by searching along each edge normal for the
   * exact local gradient peak while rejecting peaks whose interior side is still bare palm/finger
   * skin (`isWarmSkinRgb`), fitting 4 Huber-IRLS lines, and intersecting them.
   */
  private fun refineQuadEdgesByGradient(
    quad: List<DoubleArray>,
    px: IntArray,
    mags: FloatArray,
    innerW: Int,
    innerH: Int,
    w: Int,
    h: Int,
  ): List<DoubleArray> {
    val mx = quad.sumOf { it[0] } * 0.25
    val my = quad.sumOf { it[1] } * 0.25
    val lines = Array(4) { DoubleArray(3) }
    val samples = 28
    fun isPixelWarmSkin(fx: Double, fy: Double): Boolean {
      val ix = fx.roundToInt().coerceIn(0, w - 1)
      val iy = fy.roundToInt().coerceIn(0, h - 1)
      val c = px[iy * w + ix]
      return isWarmSkinRgb((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
    }
    for (k in 0 until 4) {
      val a = quad[k]
      val b = quad[(k + 1) % 4]
      val isBorderEdge =
        (a[0] <= 4.0 && b[0] <= 4.0) ||
          (a[0] >= w - 5.0 && b[0] >= w - 5.0) ||
          (a[1] <= 4.0 && b[1] <= 4.0) ||
          (a[1] >= h - 5.0 && b[1] >= h - 5.0)
      if (isBorderEdge) {
        lines[k] = fitRobustLine(emptyList(), a, b)
        continue
      }
      val dx = b[0] - a[0]
      val dy = b[1] - a[1]
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
        nx = -nx
        ny = -ny
      }
      val peakPts = ArrayList<DoubleArray>(samples)
      for (si in 0 until samples) {
        // Sample strictly along the straight central 68% of each edge (avoiding rounded card corners!)
        val t = 0.16 + 0.68 * si / (samples - 1)
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        // ONLY check warm skin (NEVER luma < 78, which would falsely treat black text near the
        // bottom border as dark background and cut off text!). Keep inward search bounded to -6px.
        val minD = if (isPixelWarmSkin(ex - nx * 2.0, ey - ny * 2.0)) -6 else -3
        var bestD = 0
        var bestWeightedM = -1f
        var bestRawM = -1f
        for (d in minD..3) {
          val gx = (ex + nx * d).roundToInt() - 1
          val gy = (ey + ny * d).roundToInt() - 1
          if (gx in 0 until innerW && gy in 0 until innerH) {
            val m = mags[gy * innerW + gx]
            val insideIsSkin = isPixelWarmSkin(ex + nx * (d - 2.0), ey + ny * (d - 2.0))
            val skinPenalty = if (insideIsSkin) 0.12f else 1.0f
            val distPenalty = 1f - 0.08f * abs(d)
            val weighted = m * distPenalty * skinPenalty
            if (weighted > bestWeightedM) {
              bestWeightedM = weighted
              bestRawM = m
              bestD = d
            }
          }
        }
        if (bestRawM >= 18f) {
          // Parabolic sub-pixel interpolation around peak bestD
          var subD = bestD.toDouble()
          if (bestD in (minD + 1)..2) {
            val gxL = (ex + nx * (bestD - 1)).roundToInt() - 1
            val gyL = (ey + ny * (bestD - 1)).roundToInt() - 1
            val gxR = (ex + nx * (bestD + 1)).roundToInt() - 1
            val gyR = (ey + ny * (bestD + 1)).roundToInt() - 1
            if (gxL in 0 until innerW && gyL in 0 until innerH && gxR in 0 until innerW && gyR in 0 until innerH) {
              val mL = mags[gyL * innerW + gxL].toDouble()
              val mC = bestRawM.toDouble()
              val mR = mags[gyR * innerW + gxR].toDouble()
              val denom = (mL - 2.0 * mC + mR)
              if (abs(denom) > 1e-3) {
                subD += clampD(0.5 * (mL - mR) / denom, -0.5, 0.5)
              }
            }
          }
          peakPts.add(doubleArrayOf(ex + nx * subD, ey + ny * subD))
        }
      }
      lines[k] = fitRobustLine(peakPts, a, b)
    }

    val refined =
      listOf(
        intersectLines(lines[3], lines[0]),
        intersectLines(lines[0], lines[1]),
        intersectLines(lines[1], lines[2]),
        intersectLines(lines[2], lines[3]),
      )
    val marginX = max(4.0, w * 0.14)
    val marginY = max(4.0, h * 0.14)
    if (
      refined.any { p ->
        p == null || !p[0].isFinite() || !p[1].isFinite() || p[0] < -marginX || p[0] > w + marginX || p[1] < -marginY || p[1] > h + marginY
      } ||
        refined.count { p -> p != null && p[0] in -4.0..(w + 4.0) && p[1] in -4.0..(h + 4.0) } < 2
    ) {
      return quad
    }
    val nonNull = orderCornersTLTRBRBL(refined.map { it!! })
    val origArea = quadArea(quad)
    val refArea = quadArea(nonNull)
    if (refArea !in (origArea * 0.88)..(origArea * 1.12)) return quad

    // Guard: never accept a refinement that makes corner angles MORE skewed than the raw Hough quad!
    fun maxCornerAngleErr(q: List<DoubleArray>): Double {
      var worst = 0.0
      for (i in 0 until 4) {
        val prev = q[(i + 3) % 4]
        val cur = q[i]
        val next = q[(i + 1) % 4]
        val v1x = prev[0] - cur[0]
        val v1y = prev[1] - cur[1]
        val v2x = next[0] - cur[0]
        val v2y = next[1] - cur[1]
        val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
        if (denom > 1e-3) {
          val cosA = clampD((v1x * v2x + v1y * v2y) / denom, -1.0, 1.0)
          val deg = Math.toDegrees(kotlin.math.acos(cosA))
          worst = max(worst, abs(deg - 90.0))
        }
      }
      return worst
    }
    val refSkew = maxCornerAngleErr(nonNull)
    return if (refSkew <= 12.0) nonNull else quad
  }

  /**
   * Universal color-agnostic paper & multi-color ID card scorer supporting ALL paper/card colors
   * (CCCD cyan + yellow-green + portrait, driver's license, blue/yellow/pink/green/kraft receipts)
   * on any contrasting hand, desk, or floor.
   *
   * Auto-learns up to 3 bright color anchors across the center left/mid/right zones (rejecting
   * background/hand outliers > 95 RGB distance from the center anchor) so multi-color cards like
   * Vietnamese CCCD keep BOTH their cyan outer borders AND yellow-green center intact while
   * fillInteriorHoles preserves the portrait photo and red Quốc Huy!
   */
  internal fun computeColorPaperScore(
    px: IntArray,
    w: Int,
    h: Int,
    bgR: Int,
    bgG: Int,
    bgB: Int,
  ): IntArray? {
    fun sampleBrightMedianRgb(x0Frac: Float, x1Frac: Float, y0Frac: Float, y1Frac: Float): Triple<Int, Int, Int>? {
      val x0 = (w * x0Frac).roundToInt().coerceIn(0, w - 1)
      val x1 = (w * x1Frac).roundToInt().coerceIn(x0 + 1, w)
      val y0 = (h * y0Frac).roundToInt().coerceIn(0, h - 1)
      val y1 = (h * y1Frac).roundToInt().coerceIn(y0 + 1, h)
      val lumas = ArrayList<Int>((x1 - x0) * (y1 - y0))
      for (y in y0 until y1) {
        val row = y * w
        for (x in x0 until x1) {
          val c = px[row + x]
          val r = (c shr 16) and 0xFF
          val g = (c shr 8) and 0xFF
          val b = c and 0xFF
          lumas.add((0.299 * r + 0.587 * g + 0.114 * b).roundToInt())
        }
      }
      if (lumas.isEmpty()) return null
      val sortedL = lumas.sorted()
      val lumaCut = sortedL[clampI((sortedL.size * 0.45).toInt(), 0, sortedL.lastIndex)]
      val rs = ArrayList<Int>()
      val gs = ArrayList<Int>()
      val bs = ArrayList<Int>()
      for (y in y0 until y1) {
        val row = y * w
        for (x in x0 until x1) {
          val c = px[row + x]
          val r = (c shr 16) and 0xFF
          val g = (c shr 8) and 0xFF
          val b = c and 0xFF
          if ((0.299 * r + 0.587 * g + 0.114 * b).roundToInt() >= lumaCut) {
            rs.add(r)
            gs.add(g)
            bs.add(b)
          }
        }
      }
      if (rs.isEmpty()) return null
      rs.sort()
      gs.sort()
      bs.sort()
      return Triple(rs[rs.size ushr 1], gs[gs.size ushr 1], bs[bs.size ushr 1])
    }

    val centerAnchor = sampleBrightMedianRgb(0.36f, 0.64f, 0.36f, 0.64f) ?: return null
    val (docR, docG, docB) = centerAnchor
    val docLuma = 0.299 * docR + 0.587 * docG + 0.114 * docB
    val docBgDist = hypot((docR - bgR).toDouble(), hypot((docG - bgG).toDouble(), (docB - bgB).toDouble()))
    if (docLuma < 100.0 || docBgDist < 34.0) return null

    val anchors = mutableListOf(centerAnchor)
    for (zone in listOf(0.20f to 0.36f, 0.64f to 0.80f)) {
      val cand = sampleBrightMedianRgb(zone.first, zone.second, 0.40f, 0.60f) ?: continue
      val (cr, cg, cb) = cand
      val cLuma = 0.299 * cr + 0.587 * cg + 0.114 * cb
      val dCenter = hypot((cr - docR).toDouble(), hypot((cg - docG).toDouble(), (cb - docB).toDouble()))
      val dBg = hypot((cr - bgR).toDouble(), hypot((cg - bgG).toDouble(), (cb - bgB).toDouble()))
      if (cLuma >= 110.0 && dCenter <= 95.0 && dBg >= 34.0) {
        anchors.add(cand)
      }
    }

    val out = IntArray(w * h)
    for (p in 0 until w * h) {
      val c = px[p]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      val luma = 0.299 * r + 0.587 * g + 0.114 * b
      var dDoc = Double.POSITIVE_INFINITY
      for (a in anchors) {
        val d = hypot((r - a.first).toDouble(), hypot((g - a.second).toDouble(), (b - a.third).toDouble()))
        if (d < dDoc) dDoc = d
      }
      val dBg = hypot((r - bgR).toDouble(), hypot((g - bgG).toDouble(), (b - bgB).toDouble()))
      // Close to any learned card/sheet color anchor AND distinct from outer background
      val docSim = clampD(1.0 - max(0.0, dDoc - 36.0) / 62.0, 0.0, 1.0)
      val bgSep = clampD((dBg - 22.0) / 36.0, 0.0, 1.0)
      val brightGate = clampD((luma - 72.0) / 48.0, 0.0, 1.0)
      val v = (240.0 * docSim * bgSep * brightGate).toInt()
      out[p] = clampI(v, 0, 255)
    }
    return out
  }

  internal fun computePastelPapernessScore(
    px: IntArray,
    w: Int,
    h: Int,
    bgR: Int,
    bgG: Int,
    bgB: Int,
  ): IntArray = computeColorPaperScore(px, w, h, bgR, bgG, bgB) ?: IntArray(w * h)

  internal fun detectPaperCornersFromScore(
    score: IntArray,
    lumaArr: FloatArray,
    w: Int,
    h: Int,
    bgLuma: Double,
    bgSat: Int,
  ): PaperDetectionResult? {
    // 3. Multi-Threshold 20px-Padded Paper Segmentation (handles dark desks, blue tables,
    //    bright silver metallic laptops, pastel colored receipts, AND 45°-rotated A5 receipts!):
    //    Single Otsu can split between black bezel & silver laptop; testing [Otsu, p55, p70, p80]
    //    and ranking candidate quads by rectangularity + bright-paper uniformity + exterior-ring contrast
    //    guarantees locking onto the TRUE white document on every surface!
    val scoreSorted = score.copyOf().apply { sort() }
    fun scorePercentile(q: Double): Int = scoreSorted[clampI((scoreSorted.size * q).toInt(), 0, scoreSorted.lastIndex)]
    val otsuTh = clampI(otsuThreshold(score), 82, 210)
    val thresholds =
      listOf(
          otsuTh,
          clampI(scorePercentile(0.55), 125, 225),
          clampI(scorePercentile(0.70), 150, 235),
          clampI(scorePercentile(0.80), 175, 244),
        )
        .distinct()
        .sorted()

    val pad = 20
    val pw = w + pad * 2
    val ph = h + pad * 2
    val closeRad = clampI((min(w, h) * 0.022f).roundToInt(), 2, 7)
    val labels = IntArray(pw * ph)
    val queue = IntArray(pw * ph)

    // 5x5 dilated "paper or ink on paper" mask (+ interior hole fill so enclosed portrait photos
    // or stamps inside CCCD/ID cards never penalize edge purity, while open blue/dark desk
    // triangles inside a merged L-shape or rim bridge remain 0!).
    val brightSeed = ByteArray(w * h) { i -> if (score[i] >= 130) 1 else 0 }
    val paperOrInkMask = morphBinary(brightSeed, w, h, 2, true)
    val filledPaperOrInkMask = fillInteriorHoles(paperOrInkMask, w, h)

    var bestCandScore = -1.0
    var bestFinalPadded: List<DoubleArray>? = null
    var bestCandArea = 0
    var bestCandRect = 0.0
    var bestCandMinEdgePurity = 0.0

    for (th in thresholds) {
      var mask = ByteArray(pw * ph)
      for (y in 0 until h) {
        val srcRow = y * w
        val dstRow = (y + pad) * pw + pad
        for (x in 0 until w) {
          if (score[srcRow + x] >= th) mask[dstRow + x] = 1
        }
      }
      mask = morphBinary(mask, pw, ph, closeRad, true)
      mask = morphBinary(mask, pw, ph, closeRad, false)
      mask = fillInteriorHoles(mask, pw, ph)
      mask = morphBinary(mask, pw, ph, 2, false)
      mask = morphBinary(mask, pw, ph, 2, true)

      labels.fill(0)
      var nextLabel = 1

      for (y in 0 until ph) {
        for (x in 0 until pw) {
          val start = y * pw + x
          if (mask[start].toInt() != 1 || labels[start] != 0) continue
          val lbl = nextLabel++
          var qh = 0
          var qt = 0
          queue[qt++] = start
          labels[start] = lbl
          var area = 0
          var sumX = 0.0
          var sumY = 0.0
          var minX = pw
          var maxX = 0
          var minY = ph
          var maxY = 0
          var inLumaSum = 0.0
          var inScoreSum = 0.0
          var inBrightCnt = 0
          var inTotalCnt = 0

          while (qh < qt) {
            val cur = queue[qh++]
            val cy = cur / pw
            val cx = cur - cy * pw
            area++
            sumX += cx
            sumY += cy
            if (cx < minX) minX = cx
            if (cx > maxX) maxX = cx
            if (cy < minY) minY = cy
            if (cy > maxY) maxY = cy
            if ((area and 3) == 0) {
              val ox = cx - pad
              val oy = cy - pad
              if (ox in 0 until w && oy in 0 until h) {
                val pIdx = oy * w + ox
                val lv = lumaArr[pIdx]
                inLumaSum += lv
                inScoreSum += score[pIdx]
                if (lv >= 150f) inBrightCnt++
                inTotalCnt++
              }
            }
            if (cx > 0 && mask[cur - 1].toInt() == 1 && labels[cur - 1] == 0) {
              labels[cur - 1] = lbl
              queue[qt++] = cur - 1
            }
            if (cx + 1 < pw && mask[cur + 1].toInt() == 1 && labels[cur + 1] == 0) {
              labels[cur + 1] = lbl
              queue[qt++] = cur + 1
            }
            if (cy > 0 && mask[cur - pw].toInt() == 1 && labels[cur - pw] == 0) {
              labels[cur - pw] = lbl
              queue[qt++] = cur - pw
            }
            if (cy + 1 < ph && mask[cur + pw].toInt() == 1 && labels[cur + pw] == 0) {
              labels[cur + pw] = lbl
              queue[qt++] = cur + pw
            }
          }

          val areaRatio = area.toDouble() / (w * h)
          if (areaRatio < 0.065 || areaRatio > 0.99) continue
          val bboxFill = area.toDouble() / max(1, (maxX - minX + 1) * (maxY - minY + 1))
          // A 45°-rotated A5 rectangle has bboxFill ~ 0.48 -> allow down to 0.34 and validate true rotated quad!
          if (bboxFill < 0.34 || inTotalCnt < 16) continue

          // Extract outer boundary pixels of this component
          val boundary = ArrayList<DoubleArray>((maxX - minX + maxY - minY) * 2)
          for (by in max(1, minY)..min(ph - 2, maxY)) {
            val row = by * pw
            for (bx in max(1, minX)..min(pw - 2, maxX)) {
              val idx = row + bx
              if (labels[idx] != lbl) continue
              if (
                labels[idx - 1] != lbl ||
                  labels[idx + 1] != lbl ||
                  labels[idx - pw] != lbl ||
                  labels[idx + pw] != lbl
              ) {
                boundary.add(doubleArrayOf(bx.toDouble(), by.toDouble()))
              }
            }
          }
          if (boundary.size < 30) continue

          val hull = convexHull(boundary)
          val initQuad = maxAreaQuadFromHull(hull) ?: continue
          val qArea = quadArea(initQuad)
          val rectangularity = area.toDouble() / max(1.0, qArea)
          if (rectangularity < 0.72 || rectangularity > 1.22) continue

          // Measure interior brightness uniformity vs immediate 7px exterior ring around the blob
          val meanIn = inLumaSum / inTotalCnt
          val meanInScore = inScoreSum / inTotalCnt
          val brightFrac = inBrightCnt.toDouble() / inTotalCnt
          val cxm = sumX / area
          val cym = sumY / area
          var outLumaSum = 0.0
          var outScoreSum = 0.0
          var outCnt = 0
          var bi = 0
          while (bi < boundary.size) {
            val bp = boundary[bi]
            val vx = bp[0] - cxm
            val vy = bp[1] - cym
            val vlen = max(1.0, hypot(vx, vy))
            val ox = (bp[0] + vx / vlen * 7.0).roundToInt() - pad
            val oy = (bp[1] + vy / vlen * 7.0).roundToInt() - pad
            if (ox in 0 until w && oy in 0 until h) {
              val oIdx = oy * w + ox
              outLumaSum += lumaArr[oIdx]
              outScoreSum += score[oIdx]
              outCnt++
            }
            bi += 2
          }
          val meanOut = if (outCnt > 0) outLumaSum / outCnt else bgLuma
          val meanOutScore = if (outCnt > 0) outScoreSum / outCnt else 0.0
          val contrast = max(0.0, meanIn - meanOut)
          val scoreContrast = max(0.0, meanInScore - meanOutScore)
          val effContrast = max(contrast, scoreContrast * 0.65)
          if (contrast < 28.0 && scoreContrast < 60.0 && bgSat < 32) continue

          // Refine 4 edges via Huber-IRLS line fitting
          val sideBuckets = Array(4) { ArrayList<DoubleArray>() }
          val maxSnapDist = max(6.0, min(w, h) * 0.055)
          for (pt in boundary) {
            var bestSide = -1
            var bestD = maxSnapDist
            var bestT = 0.0
            for (s in 0 until 4) {
              val a = initQuad[s]
              val b = initQuad[(s + 1) % 4]
              val (dist, t) = pointSegDistAndT(pt[0], pt[1], a[0], a[1], b[0], b[1])
              if (dist < bestD) {
                bestD = dist
                bestSide = s
                bestT = t
              }
            }
            if (bestSide >= 0 && bestT in 0.09..0.91) {
              sideBuckets[bestSide].add(pt)
            }
          }
          val lines = Array(4) { s -> fitRobustLine(sideBuckets[s], initQuad[s], initQuad[(s + 1) % 4]) }
          val refined =
            listOf(
              intersectLines(lines[3], lines[0]),
              intersectLines(lines[0], lines[1]),
              intersectLines(lines[1], lines[2]),
              intersectLines(lines[2], lines[3]),
            )
          var candidatePadded = initQuad
          if (
            refined.all { p ->
              p != null &&
                p[0].isFinite() &&
                p[1].isFinite() &&
                p[0] >= pad - w * 0.14 &&
                p[0] <= pad + w * 1.14 &&
                p[1] >= pad - h * 0.14 &&
                p[1] <= pad + h * 1.14
            } &&
              refined.count { p ->
                p != null && p[0] >= pad - 4.0 && p[0] <= pad + w + 4.0 && p[1] >= pad - 4.0 && p[1] <= pad + h + 4.0
              } >= 2
          ) {
            val nonNullRefined = refined.map { it!! }
            val rArea = quadArea(nonNullRefined)
            if (rArea > qArea * 0.78 && rArea < qArea * 1.38) {
              candidatePadded = orderCornersTLTRBRBL(nonNullRefined)
            }
          }

          // Validate geometry AND strict quad-interior white-paper purity!
          // Prevents a merged L-shaped blob (e.g. flipped stapled page + main sheet) from enclosing
          // large blue/dark desk triangles inside the 4-corner quad!
          val testNorm =
            candidatePadded.map { p ->
              val nx = ((p[0] - pad) / w).toFloat()
              val ny = ((p[1] - pad) / h).toFloat()
              NormPoint(
                if (nx in -0.012f..0.012f) 0f else if (nx in 0.988f..1.012f) 1f else clampF(nx, -0.14f, 1.14f),
                if (ny in -0.012f..0.012f) 0f else if (ny in 0.988f..1.012f) 1f else clampF(ny, -0.14f, 1.14f),
              )
            }
          if (!isSafeAutoCropQuad(testNorm, w, h, clampF(areaRatio.toFloat(), 0f, 0.99f))) continue

          var qInPaperOrInk = 0
          var qInRawBright = 0
          var inFrameGrid = 0
          val qGridN = 8
          for (ui in 0 until qGridN) {
            val u = 0.08 + 0.84 * ui / (qGridN - 1)
            for (vi in 0 until qGridN) {
              val v = 0.08 + 0.84 * vi / (qGridN - 1)
              val qx =
                (1 - u) * (1 - v) * (candidatePadded[0][0] - pad) +
                  u * (1 - v) * (candidatePadded[1][0] - pad) +
                  u * v * (candidatePadded[2][0] - pad) +
                  (1 - u) * v * (candidatePadded[3][0] - pad)
              val qy =
                (1 - u) * (1 - v) * (candidatePadded[0][1] - pad) +
                  u * (1 - v) * (candidatePadded[1][1] - pad) +
                  u * v * (candidatePadded[2][1] - pad) +
                  (1 - u) * v * (candidatePadded[3][1] - pad)
              val ix = qx.roundToInt()
              val iy = qy.roundToInt()
              if (ix !in 0 until w || iy !in 0 until h) continue
              inFrameGrid++
              val pIdx = iy * w + ix
              if (paperOrInkMask[pIdx].toInt() == 1) qInPaperOrInk++
              if (score[pIdx] >= 125) qInRawBright++
            }
          }
          if (inFrameGrid < 40) continue
          val quadPurity = qInPaperOrInk.toDouble() / inFrameGrid
          val quadRawBright = qInRawBright.toDouble() / inFrameGrid
          if (quadPurity < 0.78 || quadRawBright < 0.45) continue

          // Reject Stage-1 high-threshold sub-blobs (e.g. p70/p80) that cut straight through the
          // middle of a continuous slightly-shaded white A4 sheet (both near and deep past an edge
          // remain identical-brightness white paper!).
          val unpaddedPts = candidatePadded.map { doubleArrayOf(it[0] - pad, it[1] - pad) }
          val edgePurities = computeEdgeInnerPurities(unpaddedPts, score, filledPaperOrInkMask, w, h)
          val sortedPurities = edgePurities.sortedArray()
          val minEdgePurity = sortedPurities[0]
          if (minEdgePurity < 0.50 || (minEdgePurity < 0.66 && sortedPurities[1] < 0.78)) continue
          if (quadSlicesContinuousPaper(unpaddedPts, score, paperOrInkMask, lumaArr, w, h)) continue

          val rectQuality = max(0.2, 1.0 - abs(1.0 - rectangularity))
          val borderTouches =
            candidatePadded.count { p ->
              p[0] <= pad + 4.0 || p[0] >= pad + w - 4.0 || p[1] <= pad + 4.0 || p[1] >= pad + h - 4.0
            }
          val borderPenalty = 1.0 - 0.16 * borderTouches
          val centerDist = hypot((cxm - pad) / w - 0.5, (cym - pad) / h - 0.5)
          val candScore =
            (rectQuality * rectQuality) *
              (quadPurity * quadPurity) *
              (0.40 + 0.60 * minEdgePurity) *
              (brightFrac * brightFrac) *
              ((meanIn / 255.0) * (meanIn / 255.0)) *
              min(1.3, effContrast / 80.0) *
              (1.2 - centerDist) *
              borderPenalty *
              (0.50 + 0.50 * min(1.0, areaRatio / 0.80))

          if (candScore > bestCandScore) {
            bestCandScore = candScore
            bestFinalPadded = candidatePadded
            bestCandArea = area
            bestCandRect = rectangularity * quadPurity
            bestCandMinEdgePurity = minEdgePurity
          }
        }
      }
    }

    // Always evaluate Stage-2 Polar-Hough 4-edge detector too!
    // When two documents are stacked or a stapled page is flipped back, Stage-2 isolates the TOP
    // document's exact 4 unbroken straight edges (with ink/text inside and zero border clips),
    // cleanly beating any merged Stage-1 contour!
    val houghResult = detectPaperCornersHough(score, lumaArr, w, h)
    val finalPadded = bestFinalPadded
    if (finalPadded == null) {
      return houghResult
    }
    if (houghResult != null) {
      val s1AreaRatio = bestCandArea.toFloat() / (w * h)
      val s1Norm =
        finalPadded.map { p ->
          val nx = ((p[0] - pad) / w).toFloat()
          val ny = ((p[1] - pad) / h).toFloat()
          NormPoint(
            if (nx in -0.012f..0.012f) 0f else if (nx in 0.988f..1.012f) 1f else clampF(nx, -0.14f, 1.14f),
            if (ny in -0.012f..0.012f) 0f else if (ny in 0.988f..1.012f) 1f else clampF(ny, -0.14f, 1.14f),
          )
        }
      fun countEdgeClamps(pts: List<NormPoint>): Int =
        pts.sumOf { p ->
          (if (p.x <= 0.015f || p.x >= 0.985f) 1 else 0) +
            (if (p.y <= 0.015f || p.y >= 0.985f) 1 else 0)
        }
      fun countCornerPins(pts: List<NormPoint>): Int =
        pts.count { p ->
          (p.x <= 0.015f || p.x >= 0.985f) && (p.y <= 0.015f || p.y >= 0.985f)
        }
      val s1BorderTouches =
        s1Norm.count { p ->
          p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
        }
      val houghBorderTouches =
        houghResult.corners.count { p ->
          p.x <= 0.015f || p.x >= 0.985f || p.y <= 0.015f || p.y >= 0.985f
        }
      val s1EdgeClamps = countEdgeClamps(s1Norm)
      val houghEdgeClamps = countEdgeClamps(houghResult.corners)
      val s1CornerPins = countCornerPins(s1Norm)
      val houghCornerPins = countCornerPins(houghResult.corners)
      val s1HasMoreBorderBleed =
        s1CornerPins > houghCornerPins ||
          s1EdgeClamps > houghEdgeClamps ||
          s1BorderTouches > houghBorderTouches
      // Guard: if Stage-1 already isolated a clean solid rectangular sheet (bestCandRect >= 0.86),
      // NEVER let Stage-2 Hough slice off a smaller sub-rectangle (e.g. snapping onto an internal
      // vertical table divider inside an EMS form) — unless Stage-1 bled onto an image corner or
      // more frame borders than Hough while Hough still keeps >= 55% of Stage-1's area!
      // Also never let Stage-2 collapse a non-corner-pinned full-page Stage-1 sheet (>= 45% area,
      // rect >= 0.78, e.g. with a small thumb notch) down to a tiny < 50% sub-slice!
      val houghIsSmallerSubcropOfCleanS1 =
        (bestCandRect >= 0.86 &&
          ((!s1HasMoreBorderBleed && houghResult.areaRatio < s1AreaRatio * 0.82f) ||
            houghResult.areaRatio < s1AreaRatio * 0.55f)) ||
          (s1AreaRatio >= 0.45f &&
            bestCandRect >= 0.78 &&
            s1CornerPins == 0 &&
            houghResult.areaRatio < s1AreaRatio * 0.50f)
      fun maxCornerAngleErr(pts: List<NormPoint>): Double {
        var worst = 0.0
        for (i in 0 until 4) {
          val prev = pts[(i + 3) % 4]
          val cur = pts[i]
          val next = pts[(i + 1) % 4]
          val v1x = (prev.x - cur.x) * w.toDouble()
          val v1y = (prev.y - cur.y) * h.toDouble()
          val v2x = (next.x - cur.x) * w.toDouble()
          val v2y = (next.y - cur.y) * h.toDouble()
          val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
          if (denom > 1e-3) {
            val cosA = clampD((v1x * v2x + v1y * v2y) / denom, -1.0, 1.0)
            worst = max(worst, abs(Math.toDegrees(kotlin.math.acos(cosA)) - 90.0))
          }
        }
        return worst
      }
      val s1Skew = maxCornerAngleErr(s1Norm)
      val houghSkew = maxCornerAngleErr(houghResult.corners)
      val houghMoreSkewedThanCleanS1 =
        !s1HasMoreBorderBleed && bestCandRect >= 0.80 && houghSkew > s1Skew + 4.5
      val s1CleanUnclipped =
        s1BorderTouches == 0 &&
          s1CornerPins == 0 &&
          bestCandRect >= 0.84 &&
          bestCandMinEdgePurity >= 0.80 &&
          s1Skew <= 8.0
      val houghWorseThanCleanS1 =
        s1CleanUnclipped && (houghResult.areaRatio < s1AreaRatio * 0.92f || houghSkew > s1Skew + 2.5)
      // Prefer Stage-2 Hough when Stage-1 merged multiple papers/folder flaps (s1HasMoreBorderBleed
      // or bestCandRect < 0.88), OR Hough has clearly higher confidence (and is not more skewed!).
      val houghCleaner =
        !houghIsSmallerSubcropOfCleanS1 &&
          !houghMoreSkewedThanCleanS1 &&
          !houghWorseThanCleanS1 &&
          ((s1CornerPins > houghCornerPins && houghResult.confidence >= 0.76f) ||
            (s1HasMoreBorderBleed && houghResult.confidence >= 0.80f) ||
            bestCandRect < 0.88 ||
            houghResult.confidence >= bestCandRect.toFloat() + 0.06f)
      if (houghCleaner) {
        return houghResult
      }
    }

    // 4. Subtract 20px padding -> convert to normalized [0..1] + clean inward trim on interior edges
    //    so dark corner wedges at the top/sides are 100% eliminated without clipping edge text!
    val rawNorm =
      finalPadded.map { p ->
        val nx = ((p[0] - pad) / w).toFloat()
        val ny = ((p[1] - pad) / h).toFloat()
        NormPoint(
          if (nx in -0.012f..0.012f) 0f else if (nx in 0.988f..1.012f) 1f else clampF(nx, -0.14f, 1.14f),
          if (ny in -0.012f..0.012f) 0f else if (ny in 0.988f..1.012f) 1f else clampF(ny, -0.14f, 1.14f),
        )
      }
    val cx = rawNorm.sumOf { it.x.toDouble() }.toFloat() / 4f
    val cy = rawNorm.sumOf { it.y.toDouble() }.toFloat() / 4f
    val trimmed =
      rawNorm.map { p ->
        val tx =
          if (p.x <= 0.001f || p.x >= 0.999f) p.x else clampF(p.x + (cx - p.x) * 0.004f, 0.001f, 0.999f)
        val ty =
          if (p.y <= 0.001f || p.y >= 0.999f) p.y else clampF(p.y + (cy - p.y) * 0.004f, 0.001f, 0.999f)
        NormPoint(tx, ty)
      }

    val areaRatio = clampF((bestCandArea.toDouble() / (w * h)).toFloat(), 0f, 0.99f)
    if (!isSafeAutoCropQuad(trimmed, w, h, areaRatio)) {
      return detectPaperCornersHough(score, lumaArr, w, h)
    }
    val contrastSignal = clampF(((bgSat * 0.5 + abs(220.0 - bgLuma) * 0.6) / 100.0).toFloat(), 0.35f, 1.0f)
    val confidence = clampF((bestCandRect * 0.65 + contrastSignal * 0.35).toFloat(), 0f, 1f)

    return PaperDetectionResult(corners = trimmed, confidence = confidence, areaRatio = areaRatio)
  }

  /**
   * Returns true if any edge of [ordered] (in unpadded pixel coords) slices directly through the
   * middle of a continuous white/neutral paper region (i.e. both 10..18px and 28..44px beyond that
   * edge remain >= 86% / >= 80% matching-luminance paper).
   */
  private fun quadSlicesContinuousPaper(
    ordered: List<DoubleArray>,
    score: IntArray,
    paperOrInkMask: ByteArray,
    lumaArr: FloatArray,
    w: Int,
    h: Int,
  ): Boolean {
    if (ordered.size != 4) return false
    val mx = ordered.sumOf { it[0] } * 0.25
    val my = ordered.sumOf { it[1] } * 0.25
    val minDim = min(w, h).toDouble()
    val dIn = max(3.0, minDim * 0.032)
    val nearDists = doubleArrayOf(max(3.0, minDim * 0.028), max(6.0, minDim * 0.055))
    val deepDists = doubleArrayOf(max(14.0, minDim * 0.11), max(22.0, minDim * 0.18))
    for (k in 0 until 4) {
      val a = ordered[k]
      val b = ordered[(k + 1) % 4]
      val dx = b[0] - a[0]
      val dy = b[1] - a[1]
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
        nx = -nx
        ny = -ny
      }
      var nearCnt = 0
      var nearWhite = 0
      var deepCnt = 0
      var deepWhite = 0
      var onEdgePaper = 0
      var inScoreSum = 0.0
      var nearOutScoreSum = 0.0
      var inL = 0.0
      var inWC = 0
      var outL = 0.0
      var outWC = 0
      var deepL = 0.0
      var deepWC = 0
      for (si in 0 until 8) {
        val t = 0.14 + 0.72 * si / 7.0
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        val eIdx = clampI(ey.roundToInt(), 0, h - 1) * w + clampI(ex.roundToInt(), 0, w - 1)
        if (score[eIdx] >= 120) onEdgePaper++
        val ix = clampI((ex - nx * dIn).roundToInt(), 0, w - 1)
        val iy = clampI((ey - ny * dIn).roundToInt(), 0, h - 1)
        val iIdx = iy * w + ix
        inScoreSum += score[iIdx]
        if (score[iIdx] >= 125) {
          inL += lumaArr[iIdx]
          inWC++
        }
        for (d in nearDists) {
          val ox = (ex + nx * d).roundToInt()
          val oy = (ey + ny * d).roundToInt()
          if (ox in 0 until w && oy in 0 until h) {
            val oIdx = oy * w + ox
            nearCnt++
            nearOutScoreSum += score[oIdx]
            if (paperOrInkMask[oIdx].toInt() == 1 || score[oIdx] >= 125) {
              nearWhite++
            }
            if (score[oIdx] >= 125) {
              outL += lumaArr[oIdx]
              outWC++
            }
          }
        }
        for (d in deepDists) {
          val ox = (ex + nx * d).roundToInt()
          val oy = (ey + ny * d).roundToInt()
          if (ox in 0 until w && oy in 0 until h) {
            val oIdx = oy * w + ox
            deepCnt++
            if (paperOrInkMask[oIdx].toInt() == 1 || score[oIdx] >= 125) {
              deepWhite++
            }
            if (score[oIdx] >= 125) {
              deepL += lumaArr[oIdx]
              deepWC++
            }
          }
        }
      }
      if (nearCnt >= 8 && inWC >= 4 && outWC >= 5) {
        val nearFrac = nearWhite.toDouble() / nearCnt
        val dNear = abs(inL / inWC - outL / outWC)
        val onEdgePaperFrac = onEdgePaper.toDouble() / 8.0
        val edgeContrast = (inScoreSum / 8.0) - (nearOutScoreSum / nearCnt)
        if (nearFrac >= 0.86 && onEdgePaperFrac >= 0.75 && dNear <= 22.0 && edgeContrast < 36.0 && outWC >= 6) {
          return true
        }
        if (deepCnt >= 8 && deepWC >= 5) {
          val deepFrac = deepWhite.toDouble() / deepCnt
          val dDeep = abs(inL / inWC - deepL / deepWC)
          if (nearFrac >= 0.82 && deepFrac >= 0.78 && dNear <= 28.0 && dDeep <= 32.0) {
            return true
          }
        }
      }
    }
    return false
  }

  /**
   * Stage-2 Polar-Hough 4-Edge Quad Detector (handles touching/overlapping adjacent white papers,
   * cluttered desks, cards, cables, and rotated receipts where connected-component blobs merge
   * into an L-shape!).
   *
   * Uses gradient-oriented polar Hough voting on the combined paperness + luma-seam gradient,
   * intersects roughly-perpendicular parallel line pairs, and ranks candidate quads by interior
   * white-paper uniformity, 4-edge outward contrast, and center proximity.
   */
  internal fun detectPaperCornersHough(
    score: IntArray,
    lumaArr: FloatArray,
    w: Int,
    h: Int,
  ): PaperDetectionResult? {
    if (w < 40 || h < 40 || score.size < w * h || lumaArr.size < w * h) return null

    // 0. 5x5 dilated paper-or-ink mask so dense black text/barcodes/QR inside small receipts
    //    always count as valid document interior while blue/dark desk triangles still fail!
    val brightSeed = ByteArray(w * h) { i -> if (score[i] >= 130) 1 else 0 }
    val paperOrInkMask = morphBinary(brightSeed, w, h, 2, true)
    val filledPaperOrInkMask = fillInteriorHoles(paperOrInkMask, w, h)

    // 1. Light 3x3 box blur on score & luma to suppress inner text strokes while keeping outer paper edges
    val sBlur = FloatArray(w * h)
    val lBlur = FloatArray(w * h)
    for (y in 0 until h) {
      val ym = max(0, y - 1) * w
      val y0 = y * w
      val yp = min(h - 1, y + 1) * w
      for (x in 0 until w) {
        val xm = max(0, x - 1)
        val xp = min(w - 1, x + 1)
        sBlur[y0 + x] =
          (score[ym + xm] + score[ym + x] + score[ym + xp] +
            score[y0 + xm] + score[y0 + x] + score[y0 + xp] +
            score[yp + xm] + score[yp + x] + score[yp + xp]) / 9f
        lBlur[y0 + x] =
          (lumaArr[ym + xm] + lumaArr[ym + x] + lumaArr[ym + xp] +
            lumaArr[y0 + xm] + lumaArr[y0 + x] + lumaArr[y0 + xp] +
            lumaArr[yp + xm] + lumaArr[yp + x] + lumaArr[yp + xp]) / 9f
      }
    }

    // 2. Gradient magnitude & orientation (combining paperness edge + luma shadow seam between touching papers)
    val innerW = w - 2
    val innerH = h - 2
    val mags = FloatArray(innerW * innerH)
    val gxs = FloatArray(innerW * innerH)
    val gys = FloatArray(innerW * innerH)
    for (y in 1 until h - 1) {
      val row = y * w
      val outRow = (y - 1) * innerW
      for (x in 1 until w - 1) {
        val gxS = sBlur[row + x + 1] - sBlur[row + x - 1]
        val gyS = sBlur[(y + 1) * w + x] - sBlur[(y - 1) * w + x]
        val magS = hypot(gxS.toDouble(), gyS.toDouble()).toFloat()

        val gxL = lBlur[row + x + 1] - lBlur[row + x - 1]
        val gyL = lBlur[(y + 1) * w + x] - lBlur[(y - 1) * w + x]
        val magL = hypot(gxL.toDouble(), gyL.toDouble()).toFloat()
        // Gate luma seam gradients to regions touching paper (prevents wood-grain table lines from stealing Hough peaks!)
        val nearPaper =
          sBlur[row + x - 1] >= 90f ||
            sBlur[row + x + 1] >= 90f ||
            sBlur[(y - 1) * w + x] >= 90f ||
            sBlur[(y + 1) * w + x] >= 90f
        val effMagL = if (nearPaper) magL else 0f

        val idx = outRow + (x - 1)
        if (magS >= effMagL * 0.8f) {
          gxs[idx] = gxS
          gys[idx] = gyS
        } else {
          gxs[idx] = gxL
          gys[idx] = gyL
        }
        mags[idx] = max(magS, effMagL * 0.75f)
      }
    }

    val sortedMags = mags.copyOf().apply { sort() }
    val p88 = sortedMags[clampI((sortedMags.size * 0.88).toInt(), 0, sortedMags.lastIndex)]
    // Cap upper gradient threshold at 48 so noisy desk glare/hands never drown out real paper seams
    val thMag = clampF(p88, 22f, 48f)

    // 3. Gradient-oriented Polar Hough voting: x*cos(a) + y*sin(a) = rho
    val diag = hypot(w.toDouble(), h.toDouble()).toInt() + 2
    val rhoStep = 2
    val numRho = (2 * diag) / rhoStep + 1
    val acc = FloatArray(180 * numRho)
    val cosT = DoubleArray(180) { a -> cos(Math.toRadians(a.toDouble())) }
    val sinT = DoubleArray(180) { a -> sin(Math.toRadians(a.toDouble())) }

    for (iy in 0 until innerH) {
      val y = iy + 1
      val row = iy * innerW
      for (ix in 0 until innerW) {
        val idx = row + ix
        val m = mags[idx]
        if (m < thMag) continue
        val x = ix + 1
        var deg = Math.toDegrees(atan2(gys[idx].toDouble(), gxs[idx].toDouble())) % 180.0
        if (deg < 0.0) deg += 180.0
        val ai0 = deg.roundToInt() % 180
        val wgt = min(m, 120f) / 120f
        for (da in -2..2) {
          val ai = (ai0 + da + 180) % 180
          val rho = x * cosT[ai] + y * sinT[ai]
          val ri = ((rho + diag) / rhoStep).roundToInt()
          if (ri in 0 until numRho) {
            val kW = if (da == 0) 1.0f else if (abs(da) == 1) 0.7f else 0.4f
            acc[ai * numRho + ri] += wgt * kW
          }
        }
      }
    }

    // 4. Extract up to 36 distinct Hough lines with tight NMS (±4°, ±6px) so a strong tilted table
    //    border or adjacent flipped-back sheet edge NEVER obliterates the nearby EMS receipt edge!
    data class HoughLine(val votes: Float, val angleDeg: Int, val rho: Double)
    val peaks = ArrayList<HoughLine>(36)
    val accWork = acc.copyOf()
    repeat(36) {
      var bestIdx = -1
      var bestVal = 12f
      for (i in accWork.indices) {
        if (accWork[i] > bestVal) {
          bestVal = accWork[i]
          bestIdx = i
        }
      }
      if (bestIdx < 0) return@repeat
      val ai = bestIdx / numRho
      val ri = bestIdx - ai * numRho
      val rho = (ri * rhoStep - diag).toDouble()
      peaks.add(HoughLine(bestVal, ai, rho))

      for (da in -4..4) {
        val rawA = ai + da
        val a2 = (rawA + 180) % 180
        val rCenter =
          if (rawA < 0 || rawA >= 180) ((-rho + diag) / rhoStep).roundToInt() else ri
        val rLo = max(0, rCenter - 3)
        val rHi = min(numRho - 1, rCenter + 3)
        val rowOff = a2 * numRho
        for (rIdx in rLo..rHi) accWork[rowOff + rIdx] = 0f
      }
    }
    if (peaks.size < 4) return null

    fun angDiff(a1: Int, a2: Int): Int {
      val d = abs(a1 - a2) % 180
      return min(d, 180 - d)
    }

    fun intersectPolar(l1: HoughLine, l2: HoughLine): DoubleArray? {
      val c1 = cosT[l1.angleDeg]
      val s1 = sinT[l1.angleDeg]
      val c2 = cosT[l2.angleDeg]
      val s2 = sinT[l2.angleDeg]
      val det = c1 * s2 - c2 * s1
      if (abs(det) < 0.25) return null
      val x = (l1.rho * s2 - l2.rho * s1) / det
      val y = (c1 * l2.rho - c2 * l1.rho) / det
      return doubleArrayOf(x, y)
    }

    // 5. Pair near-parallel opposite lines separated by >= 14% of min(w, h)
    data class LinePair(val i: Int, val j: Int, val angleDeg: Int)
    val minSep = min(w, h) * 0.14
    val pairs = ArrayList<LinePair>()
    for (i in peaks.indices) {
      for (j in i + 1 until peaks.size) {
        val l1 = peaks[i]
        val l2 = peaks[j]
        if (angDiff(l1.angleDeg, l2.angleDeg) <= 14) {
          val dot = cosT[l1.angleDeg] * cosT[l2.angleDeg] + sinT[l1.angleDeg] * sinT[l2.angleDeg]
          val r2Eff = if (dot < 0.0) -l2.rho else l2.rho
          if (abs(l1.rho - r2Eff) >= minSep) {
            pairs.add(LinePair(i, j, if (l1.votes >= l2.votes) l1.angleDeg else l2.angleDeg))
          }
        }
      }
    }
    if (pairs.size < 2) return null

    // 6. Intersect roughly-perpendicular pairs & score candidate quads
    var bestScore = -1e9
    var bestOrderedPx: List<DoubleArray>? = null
    var bestCorners: List<NormPoint>? = null
    var bestAreaRatio = 0f
    var bestConfidence = 0f
    val cxImg = w * 0.5
    val cyImg = h * 0.5
    val minDim = min(w, h).toDouble()
    val nearDists = doubleArrayOf(max(3.0, minDim * 0.028), max(6.0, minDim * 0.055))
    val deepDists = doubleArrayOf(max(14.0, minDim * 0.11), max(22.0, minDim * 0.18))

    for (p1 in pairs.indices) {
      for (p2 in p1 + 1 until pairs.size) {
        val pair1 = pairs[p1]
        val pair2 = pairs[p2]
        if (abs(angDiff(pair1.angleDeg, pair2.angleDeg) - 90) > 22) continue

        val l1a = peaks[pair1.i]
        val l1b = peaks[pair1.j]
        val l2a = peaks[pair2.i]
        val l2b = peaks[pair2.j]

        val c0 = intersectPolar(l1a, l2a) ?: continue
        val c1 = intersectPolar(l1a, l2b) ?: continue
        val c2 = intersectPolar(l1b, l2b) ?: continue
        val c3 = intersectPolar(l1b, l2a) ?: continue
        val rawPts = listOf(c0, c1, c2, c3)
        val marginX = max(6.0, w * 0.14)
        val marginY = max(6.0, h * 0.14)
        if (rawPts.any { !it[0].isFinite() || !it[1].isFinite() || it[0] < -marginX || it[0] > w + marginX || it[1] < -marginY || it[1] > h + marginY }) {
          continue
        }
        if (rawPts.count { it[0] in -4.0..(w + 4.0) && it[1] in -4.0..(h + 4.0) } < 2) continue

        val ordered = orderCornersTLTRBRBL(rawPts)
        val area = quadArea(ordered)
        val ar = area / (w.toDouble() * h.toDouble())
        if (ar < 0.065 || ar > 1.05) continue

        val normPts =
          ordered.map { p ->
            val nx = (p[0] / w).toFloat()
            val ny = (p[1] / h).toFloat()
            NormPoint(
              if (nx in -0.012f..0.012f) 0f else if (nx in 0.988f..1.012f) 1f else clampF(nx, -0.14f, 1.14f),
              if (ny in -0.012f..0.012f) 0f else if (ny in 0.988f..1.012f) 1f else clampF(ny, -0.14f, 1.14f),
            )
          }
        if (!isSafeAutoCropQuad(normPts, w, h, clampF(ar.toFloat(), 0f, 0.99f))) continue

        // Interior 10x10 bilinear grid paper-or-ink purity + ink/text richness check
        var inSum = 0.0
        var inBright = 0
        var inPaperOrInk = 0
        var inLumaSum = 0.0
        var inLumaSqSum = 0.0
        var inFrameGrid = 0
        val gridN = 10
        for (ui in 0 until gridN) {
          val u = 0.08 + 0.84 * ui / (gridN - 1)
          for (vi in 0 until gridN) {
            val v = 0.08 + 0.84 * vi / (gridN - 1)
            val px =
              (1 - u) * (1 - v) * ordered[0][0] +
                u * (1 - v) * ordered[1][0] +
                u * v * ordered[2][0] +
                (1 - u) * v * ordered[3][0]
            val py =
              (1 - u) * (1 - v) * ordered[0][1] +
                u * (1 - v) * ordered[1][1] +
                u * v * ordered[2][1] +
                (1 - u) * v * ordered[3][1]
            val ix = px.roundToInt()
            val iy = py.roundToInt()
            if (ix !in 0 until w || iy !in 0 until h) continue
            inFrameGrid++
            val pIdx = iy * w + ix
            val sv = score[pIdx]
            val lv = lumaArr[pIdx].toDouble()
            inSum += sv
            inLumaSum += lv
            inLumaSqSum += lv * lv
            if (sv >= 130) inBright++
            if (paperOrInkMask[pIdx].toInt() == 1) inPaperOrInk++
          }
        }
        if (inFrameGrid < 64) continue
        val rawBrightFrac = inBright.toDouble() / inFrameGrid
        val brightFrac = inPaperOrInk.toDouble() / inFrameGrid
        if (brightFrac < 0.78 || rawBrightFrac < 0.45) continue
        val meanInScore = inSum / inFrameGrid
        val meanInLuma = inLumaSum / inFrameGrid
        val inLumaStd = sqrt(max(0.0, inLumaSqSum / inFrameGrid - meanInLuma * meanInLuma))

        val edgePurities = computeEdgeInnerPurities(ordered, score, filledPaperOrInkMask, w, h)
        val sortedPurities = edgePurities.sortedArray()
        val minEdgePurity = sortedPurities[0]
        if (minEdgePurity < 0.50 || (minEdgePurity < 0.66 && sortedPurities[1] < 0.78)) continue

        // 4-edge inward white paper, outward desk contrast, AND physical shadow-seam edge support
        val mx = ordered.sumOf { it[0] } * 0.25
        val my = ordered.sumOf { it[1] } * 0.25
        val edgeContrasts = DoubleArray(4)
        val edgeSeamGrads = DoubleArray(4)
        var interiorSliceCount = 0
        var hardInteriorWhiteSlice = false
        for (k in 0 until 4) {
          val a = ordered[k]
          val b = ordered[(k + 1) % 4]
          val dx = b[0] - a[0]
          val dy = b[1] - a[1]
          val elen = max(1.0, hypot(dx, dy))
          var nx = dy / elen
          var ny = -dx / elen
          if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
            nx = -nx
            ny = -ny
          }
          var inEdgeSum = 0.0
          var inEdgeCnt = 0
          var outEdgeSum = 0.0
          var outEdgeCnt = 0
          var seamGradSum = 0.0
          val samples = 12
          for (si in 0 until samples) {
            val t = 0.12 + 0.76 * si / (samples - 1)
            val ex = a[0] + t * dx
            val ey = a[1] + t * dy
            if (ex !in 1.0..(w - 2.0) || ey !in 1.0..(h - 2.0)) continue
            val ix1 = clampI((ex - nx * 4.0).roundToInt(), 0, w - 1)
            val iy1 = clampI((ey - ny * 4.0).roundToInt(), 0, h - 1)
            inEdgeSum += score[iy1 * w + ix1]
            inEdgeCnt++
            val ix2 = (ex + nx * 6.0).roundToInt()
            val iy2 = (ey + ny * 6.0).roundToInt()
            if (ix2 in 0 until w && iy2 in 0 until h) {
              outEdgeSum += score[iy2 * w + ix2]
              outEdgeCnt++
            }
            // Measure physical edge gradient right on the boundary (catches shadow seam of top stacked sheet!)
            val gxPos = clampI(ex.roundToInt() - 1, 0, innerW - 1)
            val gyPos = clampI(ey.roundToInt() - 1, 0, innerH - 1)
            seamGradSum += mags[gyPos * innerW + gxPos]
          }
          val meanInE = if (inEdgeCnt > 0) inEdgeSum / inEdgeCnt else 0.0
          val meanOutE = if (outEdgeCnt > 0) outEdgeSum / outEdgeCnt else 0.0
          edgeContrasts[k] = max(0.0, meanInE - meanOutE)
          edgeSeamGrads[k] = if (inEdgeCnt > 0) seamGradSum / inEdgeCnt else 0.0

          // Internal table/column border detector:
          // If an edge has moderate/low outward contrast (edgeContrast < 95), verify whether the
          // SAME white sheet continues past this edge — either immediately (nearDists) OR past a
          // shaded printed table header row (deepDists). Printed horizontal/vertical table borders
          // inside forms fail this check cleanly, whereas adjacent/misaligned stacked sheets do not!
          if (edgeContrasts[k] < 95.0) {
            var outBandCnt = 0
            var outBandPaper = 0
            var deepCnt = 0
            var deepPaper = 0
            var inWhiteLumaSum = 0.0
            var inWhiteCnt = 0
            var outWhiteLumaSum = 0.0
            var outWhiteCnt = 0
            var deepWhiteLumaSum = 0.0
            var deepWhiteCnt = 0
            val bandSamples = 8
            val dInBand = max(3.0, minDim * 0.032)
            for (si in 0 until bandSamples) {
              val t = 0.14 + 0.72 * si / (bandSamples - 1)
              val ex = a[0] + t * dx
              val ey = a[1] + t * dy
              val inX = clampI((ex - nx * dInBand).roundToInt(), 0, w - 1)
              val inY = clampI((ey - ny * dInBand).roundToInt(), 0, h - 1)
              val inPIdx = inY * w + inX
              if (score[inPIdx] >= 130) {
                inWhiteLumaSum += lumaArr[inPIdx]
                inWhiteCnt++
              }
              for (dOut in nearDists) {
                val ox = (ex + nx * dOut).roundToInt()
                val oy = (ey + ny * dOut).roundToInt()
                if (ox in 0 until w && oy in 0 until h) {
                  val oIdx = oy * w + ox
                  outBandCnt++
                  if (paperOrInkMask[oIdx].toInt() == 1 || score[oIdx] >= 125) outBandPaper++
                  if (score[oIdx] >= 130) {
                    outWhiteLumaSum += lumaArr[oIdx]
                    outWhiteCnt++
                  }
                }
              }
              for (dDeep in deepDists) {
                val ox = (ex + nx * dDeep).roundToInt()
                val oy = (ey + ny * dDeep).roundToInt()
                if (ox in 0 until w && oy in 0 until h) {
                  val oIdx = oy * w + ox
                  deepCnt++
                  if (paperOrInkMask[oIdx].toInt() == 1 || score[oIdx] >= 125) deepPaper++
                  if (score[oIdx] >= 130) {
                    deepWhiteLumaSum += lumaArr[oIdx]
                    deepWhiteCnt++
                  }
                }
              }
            }
            var flankCnt = 0
            var flankDark = 0
            for (tFlank in doubleArrayOf(-0.10, 1.10)) {
              for (dOut in nearDists) {
                val fx = (a[0] + tFlank * dx + nx * dOut).roundToInt()
                val fy = (a[1] + tFlank * dy + ny * dOut).roundToInt()
                if (fx in 0 until w && fy in 0 until h) {
                  flankCnt++
                  if (score[fy * w + fx] < 120) flankDark++
                }
              }
            }
            val nearOutPaperFrac = if (outBandCnt > 0) outBandPaper.toDouble() / outBandCnt else 0.0
            val deepOutPaperFrac = if (deepCnt > 0) deepPaper.toDouble() / deepCnt else 0.0
            val flankDarkFrac = if (flankCnt > 0) flankDark.toDouble() / flankCnt else 0.0
            val lumaMatch =
              if (inWhiteCnt > 0 && outWhiteCnt > 0) {
                abs(inWhiteLumaSum / inWhiteCnt - outWhiteLumaSum / outWhiteCnt) <= 24.0
              } else {
                true
              }
            val deepLumaMatch =
              if (inWhiteCnt > 0 && deepWhiteCnt > 0) {
                abs(inWhiteLumaSum / inWhiteCnt - deepWhiteLumaSum / deepWhiteCnt) <= 28.0
              } else {
                true
              }
            val flankConfirmsSameSheet =
              (flankCnt > 0 && flankDarkFrac >= 0.50) || (flankCnt == 0 && nearOutPaperFrac >= 0.88)
            val nearContinuation =
              outBandCnt >= 8 && nearOutPaperFrac >= 0.78 && flankConfirmsSameSheet && lumaMatch
            val deepContinuation =
              deepCnt >= 8 && deepOutPaperFrac >= 0.80 && flankConfirmsSameSheet && deepLumaMatch
            val overwhelminglySameSheet =
              outBandCnt >= 8 &&
                deepCnt >= 8 &&
                nearOutPaperFrac >= 0.86 &&
                deepOutPaperFrac >= 0.80 &&
                lumaMatch &&
                deepLumaMatch &&
                edgeContrasts[k] < 95.0
            if (nearContinuation || deepContinuation || overwhelminglySameSheet) {
              interiorSliceCount++
              // Printed black table borders inside a sheet must NOT earn paper-seam credit
              edgeSeamGrads[k] = 0.0
              if (overwhelminglySameSheet) hardInteriorWhiteSlice = true
            }
          }
        }
        if (hardInteriorWhiteSlice) continue
        val sortedEc = edgeContrasts.sortedArray()
        val minSeamGrad = edgeSeamGrads.minOrNull() ?: 0.0
        // Accept either:
        // (a) >= 3 edges border desk/table (normal or 1-side touching/stapled sheet), OR
        // (b) 2 edges border desk/table AND all 4 edges have a crisp shadow seam (top sheet stacked on another paper!)
        val hasValidBoundary =
          sortedEc[1] >= 40.0 || (sortedEc[2] >= 50.0 && minSeamGrad >= 16.0)
        if (!hasValidBoundary) continue

        val borderClips =
          normPts.count { p -> p.x <= 0.005f || p.x >= 0.995f || p.y <= 0.005f || p.y >= 0.995f }
        // Ink/text bonus rewards real printed document over a blank flipped-back cover sheet!
        val inkBonus = min(1.0, inLumaStd / 28.0) * 0.85
        // Seam bonus rewards the TOP sheet (crisp shadow seam on all 4 sides) over an occluded bottom sheet!
        val seamBonus = min(1.0, minSeamGrad / 45.0) * 0.75
        val topW = hypot(ordered[1][0] - ordered[0][0], ordered[1][1] - ordered[0][1])
        val botW = hypot(ordered[2][0] - ordered[3][0], ordered[2][1] - ordered[3][1])
        val leftH = hypot(ordered[3][0] - ordered[0][0], ordered[3][1] - ordered[0][1])
        val rightH = hypot(ordered[2][0] - ordered[1][0], ordered[2][1] - ordered[1][1])
        val minSym =
          min(
            min(topW, botW) / max(1.0, max(topW, botW)),
            min(leftH, rightH) / max(1.0, max(leftH, rightH)),
          )
        var maxAngleErrDeg = 0.0
        for (k in 0 until 4) {
          val prev = ordered[(k + 3) % 4]
          val curr = ordered[k]
          val next = ordered[(k + 1) % 4]
          val v1x = prev[0] - curr[0]
          val v1y = prev[1] - curr[1]
          val v2x = next[0] - curr[0]
          val v2y = next[1] - curr[1]
          val l1 = max(1.0, hypot(v1x, v1y))
          val l2 = max(1.0, hypot(v2x, v2y))
          val cosA = clampD((v1x * v2x + v1y * v2y) / (l1 * l2), -1.0, 1.0)
          val err = abs(kotlin.math.acos(cosA) * 180.0 / PI - 90.0)
          if (err > maxAngleErrDeg) maxAngleErrDeg = err
        }
        val centerDist = hypot((mx - cxImg) / w, (my - cyImg) / h)
        val qScore =
          brightFrac * 3.0 +
            minEdgePurity * 1.4 -
            max(0.0, 0.88 - minEdgePurity) * 4.5 +
            (meanInScore / 255.0) * 1.5 +
            (edgeContrasts.sum() / (4.0 * 220.0)) * 2.1 +
            (sortedEc[0] / 220.0) * 0.7 +
            min(ar, 0.82) * 1.10 +
            inkBonus +
            seamBonus -
            interiorSliceCount * 2.8 -
            borderClips * 0.25 -
            centerDist * 0.85 -
            (maxAngleErrDeg / 10.0) * 1.10 -
            (1.0 - minSym) * 1.25

        if (qScore > bestScore) {
          bestScore = qScore
          bestOrderedPx = ordered
          val cxN = normPts.sumOf { it.x.toDouble() }.toFloat() / 4f
          val cyN = normPts.sumOf { it.y.toDouble() }.toFloat() / 4f
          bestCorners =
            normPts.map { p ->
              val tx =
                if (p.x <= 0.001f || p.x >= 0.999f) p.x else clampF(p.x + (cxN - p.x) * 0.004f, 0.001f, 0.999f)
              val ty =
                if (p.y <= 0.001f || p.y >= 0.999f) p.y else clampF(p.y + (cyN - p.y) * 0.004f, 0.001f, 0.999f)
              NormPoint(tx, ty)
            }
          bestAreaRatio = clampF(ar.toFloat(), 0f, 0.99f)
          bestConfidence = clampF((brightFrac * 0.6 + min(1.0, edgeContrasts.average() / 160.0) * 0.4).toFloat(), 0.72f, 0.98f)
        }
      }
    }

    val rawWinner = bestOrderedPx ?: return null
    val refinedPx = refinePaperQuadEdgesByScore(rawWinner, sBlur, mags, innerW, innerH, w, h)
    val refinedNorm =
      refinedPx.map { p ->
        val nx = (p[0] / w).toFloat()
        val ny = (p[1] / h).toFloat()
        NormPoint(
          if (nx in -0.012f..0.012f) 0f else if (nx in 0.988f..1.012f) 1f else clampF(nx, -0.14f, 1.14f),
          if (ny in -0.012f..0.012f) 0f else if (ny in 0.988f..1.012f) 1f else clampF(ny, -0.14f, 1.14f),
        )
      }
    val refAreaRatio = clampF((quadArea(refinedPx) / max(1.0, w.toDouble() * h.toDouble())).toFloat(), 0f, 0.99f)
    if (refinedPx !== rawWinner && isSafeAutoCropQuad(refinedNorm, w, h, refAreaRatio)) {
      return PaperDetectionResult(corners = refinedNorm, confidence = bestConfidence, areaRatio = refAreaRatio)
    }
    val chosen = bestCorners ?: return null
    if (!isSafeAutoCropQuad(chosen, w, h, bestAreaRatio)) return null
    return PaperDetectionResult(corners = chosen, confidence = bestConfidence, areaRatio = bestAreaRatio)
  }

  /**
   * Sub-pixel Huber-IRLS refinement along each non-border edge of a winning Polar-Hough paper quad
   * using peak gradient magnitudes where the interior side is bright paper (sBlur >= 110) and the
   * exterior side drops meaningfully (sBlur < interior - 20). Eliminates ±1° / ±2px quantization skew.
   */
  private fun refinePaperQuadEdgesByScore(
    quad: List<DoubleArray>,
    sBlur: FloatArray,
    mags: FloatArray,
    innerW: Int,
    innerH: Int,
    w: Int,
    h: Int,
  ): List<DoubleArray> {
    if (quad.size != 4) return quad
    val mx = quad.sumOf { it[0] } * 0.25
    val my = quad.sumOf { it[1] } * 0.25
    val lines = Array(4) { DoubleArray(3) }
    val samples = 24
    for (k in 0 until 4) {
      val a = quad[k]
      val b = quad[(k + 1) % 4]
      val isBorderEdge =
        (a[0] <= 4.0 && b[0] <= 4.0) ||
          (a[0] >= w - 5.0 && b[0] >= w - 5.0) ||
          (a[1] <= 4.0 && b[1] <= 4.0) ||
          (a[1] >= h - 5.0 && b[1] >= h - 5.0)
      if (isBorderEdge) {
        lines[k] = fitRobustLine(emptyList(), a, b)
        continue
      }
      val dx = b[0] - a[0]
      val dy = b[1] - a[1]
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * ((a[0] + b[0]) * 0.5 - mx) + ny * ((a[1] + b[1]) * 0.5 - my) < 0.0) {
        nx = -nx
        ny = -ny
      }
      val peakPts = ArrayList<DoubleArray>(samples)
      for (si in 0 until samples) {
        val t = 0.14 + 0.72 * si / (samples - 1)
        val ex = a[0] + t * dx
        val ey = a[1] + t * dy
        if (ex !in 1.0..(w - 2.0) || ey !in 1.0..(h - 2.0)) continue
        var bestD = 0
        var bestWeightedM = -1f
        var bestRawM = -1f
        for (d in -3..4) {
          val gx = (ex + nx * d).roundToInt() - 1
          val gy = (ey + ny * d).roundToInt() - 1
          if (gx !in 0 until innerW || gy !in 0 until innerH) continue
          val ix = clampI((ex + nx * (d - 2.0)).roundToInt(), 0, w - 1)
          val iy = clampI((ey + ny * (d - 2.0)).roundToInt(), 0, h - 1)
          val ox = clampI((ex + nx * (d + 2.0)).roundToInt(), 0, w - 1)
          val oy = clampI((ey + ny * (d + 2.0)).roundToInt(), 0, h - 1)
          val inVal = sBlur[iy * w + ix]
          val outVal = sBlur[oy * w + ox]
          if (inVal < 110f || outVal >= inVal - 20f) continue
          val m = mags[gy * innerW + gx]
          val weighted = m * (1f - 0.06f * abs(d))
          if (weighted > bestWeightedM) {
            bestWeightedM = weighted
            bestRawM = m
            bestD = d
          }
        }
        if (bestRawM >= 18f) {
          var subD = bestD.toDouble()
          if (bestD in -2..3) {
            val gxL = (ex + nx * (bestD - 1)).roundToInt() - 1
            val gyL = (ey + ny * (bestD - 1)).roundToInt() - 1
            val gxR = (ex + nx * (bestD + 1)).roundToInt() - 1
            val gyR = (ey + ny * (bestD + 1)).roundToInt() - 1
            if (gxL in 0 until innerW && gyL in 0 until innerH && gxR in 0 until innerW && gyR in 0 until innerH) {
              val mL = mags[gyL * innerW + gxL].toDouble()
              val mC = bestRawM.toDouble()
              val mR = mags[gyR * innerW + gxR].toDouble()
              val denom = mL - 2.0 * mC + mR
              if (abs(denom) > 1e-3) {
                subD += clampD(0.5 * (mL - mR) / denom, -0.5, 0.5)
              }
            }
          }
          peakPts.add(doubleArrayOf(ex + nx * subD, ey + ny * subD))
        }
      }
      lines[k] = fitRobustLine(peakPts, a, b)
    }

    val refined =
      listOf(
        intersectLines(lines[3], lines[0]),
        intersectLines(lines[0], lines[1]),
        intersectLines(lines[1], lines[2]),
        intersectLines(lines[2], lines[3]),
      )
    val marginX = max(4.0, w * 0.14)
    val marginY = max(4.0, h * 0.14)
    if (
      refined.any { p ->
        p == null || !p[0].isFinite() || !p[1].isFinite() || p[0] < -marginX || p[0] > w + marginX || p[1] < -marginY || p[1] > h + marginY
      } ||
        refined.count { p -> p != null && p[0] in -4.0..(w + 4.0) && p[1] in -4.0..(h + 4.0) } < 2
    ) {
      return quad
    }
    val nonNull = orderCornersTLTRBRBL(refined.map { it!! })
    val origArea = quadArea(quad)
    val refArea = quadArea(nonNull)
    if (refArea !in (origArea * 0.90)..(origArea * 1.12)) return quad

    fun maxCornerAngleErr(q: List<DoubleArray>): Double {
      var worst = 0.0
      for (i in 0 until 4) {
        val prev = q[(i + 3) % 4]
        val cur = q[i]
        val next = q[(i + 1) % 4]
        val v1x = prev[0] - cur[0]
        val v1y = prev[1] - cur[1]
        val v2x = next[0] - cur[0]
        val v2y = next[1] - cur[1]
        val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
        if (denom > 1e-3) {
          val cosA = clampD((v1x * v2x + v1y * v2y) / denom, -1.0, 1.0)
          worst = max(worst, abs(Math.toDegrees(acos(cosA)) - 90.0))
        }
      }
      return worst
    }
    val rawSkew = maxCornerAngleErr(quad)
    val refSkew = maxCornerAngleErr(nonNull)
    return if (refSkew <= rawSkew + 1.5 || refSkew <= 8.0) nonNull else quad
  }

  /**
   * Fixed-camera multi-page batch stabilizer:
   * When scanning N >= 3 pages from a stationary camera (just flipping pages of a stack), if a
   * clear majority (>= max(2, ceil(50%))) of pages agree on the exact same document frame within
   * ±8.5% per corner, returns the median consensus quad as a rescue proposal for any outlier page
   * whose single-frame detector collapsed onto an internal table line or failed.
   *
   * Returns a list of the same size as [candidates]: `null` at index `i` means keep page `i`'s own
   * detection; non-null means propose rescuing page `i` with those consensus corners (after
   * pixel-level white-paper verification via [verifyQuadHasWhitePaper]).
   */
  internal fun computeBatchConsensusCorners(
    candidates: List<BatchCornerCandidate>,
  ): List<List<NormPoint>?> {
    val n = candidates.size
    if (n < 3) return List(n) { null }

    val validIndices =
      candidates.indices.filter { i ->
        val c = candidates[i]
        c.autoDetected && c.corners.size == 4 && c.areaRatio >= 0.08f
      }
    val minClusterSize = max(2, kotlin.math.ceil(n * 0.50).toInt())
    if (validIndices.size < minClusterSize) return List(n) { null }

    fun maxCornerDist(a: List<NormPoint>, b: List<NormPoint>): Float {
      var m = 0f
      for (k in 0 until 4) {
        val d = hypot(a[k].x - b[k].x, a[k].y - b[k].y)
        if (d > m) m = d
      }
      return m
    }

    var bestCluster: List<Int> = emptyList()
    var bestClusterScore = -1.0
    for (seedIdx in validIndices) {
      val seed = candidates[seedIdx]
      val cluster =
        validIndices.filter { j ->
          val other = candidates[j]
          val areaSim =
            min(seed.areaRatio, other.areaRatio) / max(1e-4f, max(seed.areaRatio, other.areaRatio))
          maxCornerDist(seed.corners, other.corners) <= 0.085f && areaSim >= 0.80f
        }
      if (cluster.size >= minClusterSize) {
        val meanArea = cluster.map { candidates[it].areaRatio.toDouble() }.average()
        val meanConf = cluster.map { candidates[it].confidence.toDouble() }.average()
        val clusterScore = cluster.size * 10.0 + meanArea * 3.0 + meanConf
        if (clusterScore > bestClusterScore) {
          bestClusterScore = clusterScore
          bestCluster = cluster
        }
      }
    }
    if (bestCluster.size < minClusterSize) return List(n) { null }

    fun medianFloat(vals: List<Float>): Float {
      val s = vals.sorted()
      val mid = s.size ushr 1
      return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) * 0.5f
    }

    val consensusCorners =
      (0 until 4).map { k ->
        NormPoint(
          x = medianFloat(bestCluster.map { candidates[it].corners[k].x }),
          y = medianFloat(bestCluster.map { candidates[it].corners[k].y }),
        )
      }
    val consensusArea = medianFloat(bestCluster.map { candidates[it].areaRatio })

    return candidates.indices.map { i ->
      val c = candidates[i]
      val isConsistent =
        c.autoDetected &&
          c.corners.size == 4 &&
          maxCornerDist(c.corners, consensusCorners) <= 0.085f &&
          c.areaRatio >= consensusArea * 0.82f &&
          c.areaRatio <= consensusArea * 1.22f
      val isCleanShiftedFullPage =
        c.autoDetected &&
          c.corners.size == 4 &&
          c.confidence >= 0.72f &&
          c.areaRatio >= consensusArea * 0.86f &&
          c.areaRatio <= consensusArea * 1.22f
      if (isConsistent || isCleanShiftedFullPage) null else consensusCorners
    }
  }

  /**
   * Pixel-level verification that a proposed [corners] quad genuinely encloses a bright white
   * document on [source] (prevents batch consensus from overriding a page where the user moved
   * the camera or swapped to a smaller/differently oriented sheet).
   */
  fun verifyQuadHasWhitePaper(source: Bitmap, corners: List<NormPoint>): Boolean {
    if (corners.size != 4 || source.width < 60 || source.height < 60) return false
    val maxSide = 320f
    val sc = min(1f, maxSide / max(source.width, source.height))
    val w = max(60, (source.width * sc).roundToInt())
    val h = max(60, (source.height * sc).roundToInt())
    val small = Bitmap.createScaledBitmap(source, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    if (small !== source) small.recycle()
    return verifyQuadHasWhitePaperFromPixels(px, w, h, corners)
  }

  internal fun verifyQuadHasWhitePaperFromPixels(
    px: IntArray,
    w: Int,
    h: Int,
    corners: List<NormPoint>,
  ): Boolean {
    if (corners.size != 4 || w < 60 || h < 60 || px.size < w * h) return false

    val totalPx = w * h
    val lumaArr = FloatArray(totalPx)
    val satArr = IntArray(totalPx)
    for (p in 0 until totalPx) {
      val c = px[p]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      lumaArr[p] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      satArr[p] = max(r, max(g, b)) - min(r, min(g, b))
    }
    val localRange = computeLocalLumaRange3x3(lumaArr, w, h)

    val brR = ArrayList<Int>(totalPx / 4)
    val brG = ArrayList<Int>(totalPx / 4)
    val brB = ArrayList<Int>(totalPx / 4)
    val bw = max(4, (w * 0.06f).roundToInt())
    val bh = max(4, (h * 0.06f).roundToInt())
    var borderTexCnt = 0
    var borderTexTot = 0
    for (y in 0 until h) {
      val row = y * w
      val notRimY = y > 0 && y < h - 1
      for (x in 0 until w) {
        if (x < bw || x >= w - bw || y < bh || y >= h - bh) {
          val p = row + x
          val c = px[p]
          brR.add((c shr 16) and 0xFF)
          brG.add((c shr 8) and 0xFF)
          brB.add(c and 0xFF)
          if (notRimY && x > 0 && x < w - 1) {
            borderTexTot++
            if (localRange[p] >= 12f) borderTexCnt++
          }
        }
      }
    }
    fun percentileOf(list: ArrayList<Int>, q: Double): Int {
      if (list.isEmpty()) return 0
      list.sort()
      return list[clampI((list.size * q).toInt(), 0, list.lastIndex)]
    }
    val bgR = percentileOf(brR, 0.20)
    val bgG = percentileOf(brG, 0.20)
    val bgB = percentileOf(brB, 0.20)
    val bgLuma = 0.299 * bgR + 0.587 * bgG + 0.114 * bgB
    val bgSat = max(bgR, max(bgG, bgB)) - min(bgR, min(bgG, bgB))
    val borderTexturedFrac = if (borderTexTot > 0) borderTexCnt.toDouble() / borderTexTot else 0.0

    val cMinX = (w * 0.25f).roundToInt()
    val cMaxX = (w * 0.75f).roundToInt()
    val cMinY = (h * 0.25f).roundToInt()
    val cMaxY = (h * 0.75f).roundToInt()
    val smoothCenterLumas = ArrayList<Int>((cMaxX - cMinX) * (cMaxY - cMinY) / 2 + 16)
    val allCenterLumas = ArrayList<Int>((cMaxX - cMinX) * (cMaxY - cMinY) / 2 + 16)
    val ccX0 = (w * 0.30f).roundToInt()
    val ccX1 = (w * 0.70f).roundToInt()
    val ccY0 = (h * 0.30f).roundToInt()
    val ccY1 = (h * 0.70f).roundToInt()
    var centerTot = 0
    var centerColored = 0
    for (y in cMinY until cMaxY) {
      val row = y * w
      val inCcY = y in ccY0 until ccY1
      for (x in cMinX until cMaxX) {
        val p = row + x
        val lv = lumaArr[p].roundToInt()
        allCenterLumas.add(lv)
        if (localRange[p] <= 14f && satArr[p] <= 22) smoothCenterLumas.add(lv)
        if (inCcY && x in ccX0 until ccX1) {
          centerTot++
          if (lumaArr[p] >= 108f && satArr[p] >= 24) centerColored++
        }
      }
    }
    val centerWhiteLuma =
      if (smoothCenterLumas.size >= 16) percentileOf(smoothCenterLumas, 0.80).toDouble()
      else percentileOf(allCenterLumas, 0.85).toDouble()
    val centerColoredFrac = if (centerTot > 0) centerColored.toDouble() / centerTot else 0.0

    val score = IntArray(totalPx)
    if (centerColoredFrac < 0.22) {
      // White document verification: penalize warm wood saturation & adapt floor over light tables
      val hasBrightPaperOverLightBg = bgLuma >= 120.0 && bgSat < 32 && (centerWhiteLuma - bgLuma) >= 26.0
      val brightFloor =
        if (hasBrightPaperOverLightBg) {
          clampD(bgLuma + (centerWhiteLuma - bgLuma) * 0.34, 105.0, min(198.0, centerWhiteLuma - 22.0))
        } else {
          105.0
        }
      val brightSpan =
        if (hasBrightPaperOverLightBg) {
          clampD((centerWhiteLuma - brightFloor) * 0.65, 22.0, 55.0)
        } else {
          55.0
        }
      for (p in 0 until totalPx) {
        val luma = lumaArr[p].toDouble()
        val sat = satArr[p]
        val brightGate = clampD((luma - brightFloor) / brightSpan, 0.0, 1.0)
        val satPenalty = clampD(1.0 - max(0.0, sat - 10.0) / 26.0, 0.0, 1.0)
        score[p] = clampI((luma * brightGate * (0.10 + 0.90 * satPenalty)).toInt(), 0, 255)
      }
      if (bgLuma >= 115.0 && bgSat < 32 && borderTexturedFrac >= 0.18) {
        suppressBorderConnectedTexturedBackground(score, lumaArr, satArr, localRange, w, h, centerWhiteLuma)
      }
    } else {
      // Color-agnostic brightness score for genuinely colored paper / ID cards
      for (p in 0 until totalPx) {
        val luma = lumaArr[p].toDouble()
        val brightGate = clampD((luma - 95.0) / 50.0, 0.0, 1.0)
        score[p] = clampI((luma * brightGate).toInt(), 0, 255)
      }
    }

    val brightSeed = ByteArray(totalPx) { i -> if (score[i] >= 125) 1 else 0 }
    val paperOrInkMask = morphBinary(brightSeed, w, h, 2, true)

    var paperOrInkCnt = 0
    var rawBrightCnt = 0
    val gridN = 10
    for (ui in 0 until gridN) {
      val u = 0.06 + 0.88 * ui / (gridN - 1)
      for (vi in 0 until gridN) {
        val v = 0.06 + 0.88 * vi / (gridN - 1)
        val qx =
          (1 - u) * (1 - v) * corners[0].x +
            u * (1 - v) * corners[1].x +
            u * v * corners[2].x +
            (1 - u) * v * corners[3].x
        val qy =
          (1 - u) * (1 - v) * corners[0].y +
            u * (1 - v) * corners[1].y +
            u * v * corners[2].y +
            (1 - u) * v * corners[3].y
        val ix = clampI((qx * w).roundToInt(), 0, w - 1)
        val iy = clampI((qy * h).roundToInt(), 0, h - 1)
        val idx = iy * w + ix
        if (paperOrInkMask[idx].toInt() == 1) paperOrInkCnt++
        if (score[idx] >= 125) rawBrightCnt++
      }
    }
    val total = gridN * gridN
    if (paperOrInkCnt.toFloat() / total < 0.78f || rawBrightCnt.toFloat() / total < 0.45f) {
      return false
    }

    // Also verify all 4 inner edge strips (6% inside each edge) actually sit on paper, not desk!
    val edgeSamples = 8
    var validEdges = 0
    for (k in 0 until 4) {
      val a = corners[k]
      val b = corners[(k + 1) % 4]
      val oppA = corners[(k + 3) % 4]
      val oppB = corners[(k + 2) % 4]
      var ok = 0
      for (si in 0 until edgeSamples) {
        val t = 0.12 + 0.76 * si / (edgeSamples - 1)
        val ex = a.x + t * (b.x - a.x)
        val ey = a.y + t * (b.y - a.y)
        val ox = oppA.x + t * (oppB.x - oppA.x)
        val oy = oppA.y + t * (oppB.y - oppA.y)
        val sx = ex + 0.06 * (ox - ex)
        val sy = ey + 0.06 * (oy - ey)
        val ix = clampI((sx * w).roundToInt(), 0, w - 1)
        val iy = clampI((sy * h).roundToInt(), 0, h - 1)
        if (paperOrInkMask[iy * w + ix].toInt() == 1 || score[iy * w + ix] >= 120) ok++
      }
      if (ok.toFloat() / edgeSamples >= 0.75f) validEdges++
    }
    if (validEdges < 3) return false

    // 4-inner-corner-pocket check: diagonal sheets under a straight consensus quad fail cleanly
    // (0/4 corners on paper), while aligned sheets even with 1 dog-eared corner pass (3..4/4).
    val cornerProbes =
      arrayOf(
        arrayOf(0.09 to 0.09, 0.13 to 0.13), // TL
        arrayOf(0.91 to 0.09, 0.87 to 0.13), // TR
        arrayOf(0.91 to 0.91, 0.87 to 0.87), // BR
        arrayOf(0.09 to 0.91, 0.13 to 0.87), // BL
      )
    var validCorners = 0
    for (probes in cornerProbes) {
      var cornerOk = false
      for ((u, v) in probes) {
        val qx =
          (1 - u) * (1 - v) * corners[0].x +
            u * (1 - v) * corners[1].x +
            u * v * corners[2].x +
            (1 - u) * v * corners[3].x
        val qy =
          (1 - u) * (1 - v) * corners[0].y +
            u * (1 - v) * corners[1].y +
            u * v * corners[2].y +
            (1 - u) * v * corners[3].y
        val ix = (qx * w).roundToInt()
        val iy = (qy * h).roundToInt()
        if (ix in 0 until w && iy in 0 until h) {
          val idx = iy * w + ix
          if (paperOrInkMask[idx].toInt() == 1 || score[idx] >= 125) {
            cornerOk = true
            break
          }
        }
      }
      if (cornerOk) validCorners++
    }
    if (validCorners < 3) return false

    // Outward continuous-paper slice guard: refuse to stamp a consensus quad that cuts straight
    // across continuous smooth white paper on a shifted/tilted page!
    val mxPx = corners.sumOf { it.x.toDouble() } * 0.25 * w
    val myPx = corners.sumOf { it.y.toDouble() } * 0.25 * h
    val minDim = min(w, h).toDouble()
    val dOut1 = minDim * 0.045
    val dOut2 = minDim * 0.080
    val dIn = minDim * 0.050
    for (k in 0 until 4) {
      val a = corners[k]
      val b = corners[(k + 1) % 4]
      val isBorderEdge =
        (a.x <= 0.02f && b.x <= 0.02f) ||
          (a.x >= 0.98f && b.x >= 0.98f) ||
          (a.y <= 0.02f && b.y <= 0.02f) ||
          (a.y >= 0.98f && b.y >= 0.98f)
      if (isBorderEdge) continue

      val ax = a.x.toDouble() * w
      val ay = a.y.toDouble() * h
      val bx = b.x.toDouble() * w
      val by = b.y.toDouble() * h
      val dx = bx - ax
      val dy = by - ay
      val elen = max(1.0, hypot(dx, dy))
      var nx = dy / elen
      var ny = -dx / elen
      if (nx * ((ax + bx) * 0.5 - mxPx) + ny * ((ay + by) * 0.5 - myPx) < 0.0) {
        nx = -nx
        ny = -ny
      }
      var outTotal = 0
      var outSmoothPaper = 0
      var outLumaSum = 0.0
      var outLumaCnt = 0
      var inLumaSum = 0.0
      var inCnt = 0
      for (si in 0 until 8) {
        val t = 0.14 + 0.72 * si / 7.0
        val ex = ax + t * dx
        val ey = ay + t * dy
        val ix = clampI((ex - nx * dIn).roundToInt(), 0, w - 1)
        val iy = clampI((ey - ny * dIn).roundToInt(), 0, h - 1)
        val inIdx = iy * w + ix
        if (score[inIdx] >= 125) {
          inLumaSum += lumaArr[inIdx]
          inCnt++
        }
        for (dOut in doubleArrayOf(dOut1, dOut2)) {
          val ox = (ex + nx * dOut).roundToInt()
          val oy = (ey + ny * dOut).roundToInt()
          if (ox in 0 until w && oy in 0 until h) {
            outTotal++
            val oIdx = oy * w + ox
            if (score[oIdx] >= 135 && localRange[oIdx] <= 16f) {
              outSmoothPaper++
              outLumaSum += lumaArr[oIdx]
              outLumaCnt++
            }
          }
        }
      }
      if (
        outTotal >= 10 &&
          outSmoothPaper.toDouble() / outTotal >= 0.80 &&
          inCnt >= 4 &&
          outLumaCnt >= 6 &&
          abs(inLumaSum / inCnt - outLumaSum / outLumaCnt) <= 24.0
      ) {
        return false
      }
    }
    return true
  }

  /* ==================== 2. 3x3 HOMOGRAPHY & OPPO-GRADE ENHANCEMENT ==================== */

  private fun computeHomography(dstPts: List<DoubleArray>, srcPts: List<DoubleArray>): DoubleArray {
    val A = Array(8) { DoubleArray(8) }
    val b = DoubleArray(8)
    for (i in 0 until 4) {
      val x = dstPts[i][0]
      val y = dstPts[i][1]
      val u = srcPts[i][0]
      val v = srcPts[i][1]
      A[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y)
      b[i * 2] = u
      A[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y)
      b[i * 2 + 1] = v
    }
    val n = 8
    for (col in 0 until n) {
      var maxRow = col
      for (row in col + 1 until n) {
        if (abs(A[row][col]) > abs(A[maxRow][col])) maxRow = row
      }
      val tmpR = A[col]
      A[col] = A[maxRow]
      A[maxRow] = tmpR
      val tmpB = b[col]
      b[col] = b[maxRow]
      b[maxRow] = tmpB
      val piv = if (abs(A[col][col]) < 1e-12) 1e-12 else A[col][col]
      for (row in col + 1 until n) {
        val f = A[row][col] / piv
        for (k in col until n) A[row][k] -= f * A[col][k]
        b[row] -= f * b[col]
      }
    }
    val h = DoubleArray(9)
    h[8] = 1.0
    for (i in n - 1 downTo 0) {
      var sum = b[i]
      for (k in i + 1 until n) sum -= A[i][k] * h[k]
      h[i] = sum / if (abs(A[i][i]) < 1e-12) 1e-12 else A[i][i]
    }
    return h
  }

  /* ==================== 2. CIE LAB ILLUMINATION & GAMMA 1.42 RESTORATION ==================== */

  private val srgbToLinearLut =
    FloatArray(256) { i ->
      val v = i / 255.0
      (if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)).toFloat()
    }

  private val labCbrtLut =
    FloatArray(4097) { i ->
      val t = i / 4096.0 * 1.05
      (if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116.0).toFloat()
    }

  private val linearToSrgbLut =
    IntArray(4097) { i ->
      val v = i / 4096.0
      val s = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1.0 / 2.4) - 0.055
      clampI((s * 255.0).roundToInt(), 0, 255)
    }

  private fun fastLabF(t: Float): Float {
    if (t <= 0f) return (16.0 / 116.0).toFloat()
    if (t >= 1.05f) return cbrt(t.toDouble()).toFloat()
    return labCbrtLut[(t / 1.05f * 4096f).toInt()]
  }

  private fun fastLinearToSrgb(v: Float): Int {
    if (v <= 0f) return 0
    if (v >= 1f) return 255
    return linearToSrgbLut[(v * 4096f).toInt()]
  }

  /**
   * Computes an adaptive brightness lift for BLACK_AND_WHITE mode when a card or shaded document
   * (e.g. metallic back of Vietnamese CCCD) has a darker normalized median luminance (< 215).
   * Prevents dark/shaded cards from collapsing into solid black while leaving white paper untouched (1.0f).
   */
  internal fun computeAdaptiveBwGain(medianLNorm: Float): Float {
    if (medianLNorm >= 215f) return 1.0f
    return clampF(232f / max(85f, medianLNorm), 1.0f, 1.85f)
  }

  /**
   * LAB L-channel Gamma (1.42) + Gentle High White Floor (>= 242 -> 255) with smooth curve.
   * Darkens faint/glared-out small text instead of blowing it out to white!
   */
  internal fun enhanceLabLightness(lNorm: Float, mode: ScanFilterMode): Float {
    val lClamped = clampF(lNorm, 0f, 255f)
    // 1. Gamma correction (gamma = 1.50) restores faint gray strokes & makes printed ink crisp jet-black
    val lGamma = 255f * (lClamped / 255f).pow(1.50f)

    return when (mode) {
      ScanFilterMode.COLOR_ENHANCED -> {
        // 2. Smooth white floor (>= 240 -> 255, smooth transition 222..240) wipes residual paper grain
        //    after Morphological Closing while keeping all small/faint text strokes (< 222) dark & sharp!
        when {
          lGamma >= 240f -> 255f
          lGamma > 222f -> {
            val t = (lGamma - 222f) / 18f
            val smooth = t * t * (3f - 2f * t)
            lGamma + (255f - lGamma) * smooth
          }
          else -> lGamma
        }
      }
      ScanFilterMode.BLACK_AND_WHITE -> {
        // Direct linear ramp on lClamped (bypasses pow(1.50) mid-dark compression so tiny
        // 6-7pt digits keep open interior counters while thin crossbars stay legible!):
        when {
          lClamped >= 224f -> 255f
          lClamped <= 115f -> 10f
          else -> {
            val t = (lClamped - 115f) / 109f
            10f + t * 245f
          }
        }
      }
      ScanFilterMode.GRAYSCALE -> {
        when {
          lGamma >= 242f -> 255f
          lGamma > 224f -> {
            val t = (lGamma - 224f) / 18f
            lGamma + (255f - lGamma) * (t * t * (3f - 2f * t))
          }
          else -> lGamma
        }
      }
      ScanFilterMode.INK_SAVER -> {
        if (lGamma >= 236f) 255f else clampF(56f + (lGamma / 236f) * 194f, 52f, 255f)
      }
      ScanFilterMode.ORIGINAL -> lClamped
    }
  }

  /**
   * Single-pixel LAB-space transform helper (also unit-tested for faint text & red stamp fidelity).
   */
  internal fun applyLabTonePixel(argb: Int, bgL: Float, mode: ScanFilterMode): Int {
    if (mode == ScanFilterMode.ORIGINAL) return argb
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF

    val lr = srgbToLinearLut[r]
    val lg = srgbToLinearLut[g]
    val lb = srgbToLinearLut[b]

    val x = (0.4124564f * lr + 0.3575761f * lg + 0.1804375f * lb) / 0.95047f
    val y = 0.2126729f * lr + 0.7151522f * lg + 0.0721750f * lb
    val z = (0.0193339f * lr + 0.1191920f * lg + 0.9503041f * lb) / 1.08883f

    val fx = fastLabF(x)
    val fy = fastLabF(y)
    val fz = fastLabF(z)

    val l255 = clampF((116f * fy - 16f) * 2.55f, 0f, 255f)
    val aLab = 500f * (fx - fy)
    val bLab = 200f * (fy - fz)

    val lNormBase = if (bgL > 1f) clampF(l255 / max(36f, bgL) * 255f, 0f, 255f) else l255
    // In B&W mode, darken red titles/official stamps (high positive aLab) so red text on
    // laminated cards (Đăng ký xe, CCCD, Hóa đơn đỏ) prints razor-sharp black instead of washing out!
    val lNorm =
      if (mode == ScanFilterMode.BLACK_AND_WHITE && aLab > 16f) {
        clampF(lNormBase - (aLab - 16f) * 1.15f, 0f, 255f)
      } else {
        lNormBase
      }
    val lOut = enhanceLabLightness(lNorm, mode)

    return labToArgb(lOut, aLab, bLab, mode)
  }

  private fun labToArgb(l255: Float, aLab: Float, bLab: Float, mode: ScanFilterMode): Int {
    val chroma = hypot(aLab, bLab)
    val (aOut, bOut) =
      when (mode) {
        ScanFilterMode.COLOR_ENHANCED -> {
          if (l255 >= 244f && chroma < 9f) {
            0f to 0f // Keep bright paper pure neutral #FFFFFF
          } else {
            // Boost Saturation +25% in LAB so red company stamps & blue ink stay rich & vivid
            (aLab * 1.25f) to (bLab * 1.25f)
          }
        }
        ScanFilterMode.BLACK_AND_WHITE,
        ScanFilterMode.GRAYSCALE,
        ScanFilterMode.INK_SAVER -> 0f to 0f
        ScanFilterMode.ORIGINAL -> aLab to bLab
      }

    val l100 = clampF(l255 / 2.55f, 0f, 100f)
    val fy = (l100 + 16f) / 116f
    val fx = aOut / 500f + fy
    val fz = fy - bOut / 200f

    fun invF(t: Float): Float {
      val t3 = t * t * t
      return if (t3 > 0.008856f) t3 else (t - 16f / 116f) / 7.787f
    }

    val x = invF(fx) * 0.95047f
    val y = invF(fy)
    val z = invF(fz) * 1.08883f

    val rr = 3.2404542f * x - 1.5371385f * y - 0.4985314f * z
    val gg = -0.9692660f * x + 1.8760108f * y + 0.0415560f * z
    val bb = 0.0556434f * x - 0.2040259f * y + 1.0572252f * z

    return (0xFF shl 24) or
      (fastLinearToSrgb(rr) shl 16) or
      (fastLinearToSrgb(gg) shl 8) or
      fastLinearToSrgb(bb)
  }

  private class LumaBackgroundMap(
    val gw: Int,
    val gh: Int,
    val l: FloatArray,
  )

  private fun buildLabLBackgroundMap(labL: FloatArray, w: Int, h: Int): LumaBackgroundMap {
    // High-resolution grid (~360 cells on long side) + TRUE Morphological Closing (Dilate -> Erode):
    // - Dilate bridges thin dark text strokes (2–6px) so text NEVER bleaches out
    // - Erode pulls the bright side of sharp fold creases right back to the crease line so
    //   95%+ of gray paper fold shadows vanish to pure snow-white #FFFFFF (OPPO Find X9 grade)!
    val step = max(2, (max(w, h) / 360f).roundToInt())
    val gw = max(24, (w + step - 1) / step)
    val gh = max(24, (h + step - 1) / step)
    val bgL = FloatArray(gw * gh)

    for (gy in 0 until gh) {
      val y0 = gy * step
      val y1 = min(h, y0 + step)
      for (gx in 0 until gw) {
        val x0 = gx * step
        val x1 = min(w, x0 + step)
        // Brighter-half mean (mean of pixels >= cell mean): ignores dark text ink strokes
        // while smoothing out LCD screen moire bright spikes so moire never creates dark bands!
        var sumAll = 0f
        var cntAll = 0
        var y = y0
        while (y < y1) {
          val row = y * w
          var x = x0
          while (x < x1) {
            sumAll += labL[row + x]
            cntAll++
            x += 1
          }
          y += 1
        }
        val cellMean = if (cntAll > 0) sumAll / cntAll else 0f
        var sumHi = 0f
        var cntHi = 0
        y = y0
        while (y < y1) {
          val row = y * w
          var x = x0
          while (x < x1) {
            val lv = labL[row + x]
            if (lv >= cellMean) {
              sumHi += lv
              cntHi++
            }
            x += 1
          }
          y += 1
        }
        bgL[gy * gw + gx] = if (cntHi > 0) sumHi / cntHi else cellMean
      }
    }

    fun dilate1D(src: FloatArray, rad: Int): FloatArray {
      val tmp = FloatArray(gw * gh)
      val dst = FloatArray(gw * gh)
      for (y in 0 until gh) {
        val row = y * gw
        for (x in 0 until gw) {
          var m = 0f
          val a = max(0, x - rad)
          val b = min(gw - 1, x + rad)
          for (k in a..b) if (src[row + k] > m) m = src[row + k]
          tmp[row + x] = m
        }
      }
      for (y in 0 until gh) {
        val a = max(0, y - rad)
        val b = min(gh - 1, y + rad)
        for (x in 0 until gw) {
          var m = 0f
          for (k in a..b) if (tmp[k * gw + x] > m) m = tmp[k * gw + x]
          dst[y * gw + x] = m
        }
      }
      return dst
    }

    fun erode1D(src: FloatArray, rad: Int): FloatArray {
      val tmp = FloatArray(gw * gh)
      val dst = FloatArray(gw * gh)
      for (y in 0 until gh) {
        val row = y * gw
        for (x in 0 until gw) {
          var m = 255f
          val a = max(0, x - rad)
          val b = min(gw - 1, x + rad)
          for (k in a..b) if (src[row + k] < m) m = src[row + k]
          tmp[row + x] = m
        }
      }
      for (y in 0 until gh) {
        val a = max(0, y - rad)
        val b = min(gh - 1, y + rad)
        for (x in 0 until gw) {
          var m = 255f
          for (k in a..b) if (tmp[k * gw + x] < m) m = tmp[k * gw + x]
          dst[y * gw + x] = m
        }
      }
      return dst
    }

    fun blur1D(src: FloatArray, rad: Int): FloatArray {
      val tmp = FloatArray(gw * gh)
      val dst = FloatArray(gw * gh)
      for (y in 0 until gh) {
        val row = y * gw
        for (x in 0 until gw) {
          var s = 0f
          var cnt = 0
          val a = max(0, x - rad)
          val b = min(gw - 1, x + rad)
          for (k in a..b) {
            s += src[row + k]
            cnt++
          }
          tmp[row + x] = s / cnt
        }
      }
      for (y in 0 until gh) {
        val a = max(0, y - rad)
        val b = min(gh - 1, y + rad)
        for (x in 0 until gw) {
          var s = 0f
          var cnt = 0
          for (k in a..b) {
            s += tmp[k * gw + x]
            cnt++
          }
          dst[y * gw + x] = s / cnt
        }
      }
      return dst
    }

    // Morphological Closing (rad=3 on ~360px grid ≈ 15px at 1800px) + gentle 2px smoothing:
    // Tighter closing tracks plastic lamination glare on vehicle registration/CCCD cards accurately!
    val closed = blur1D(erode1D(dilate1D(bgL, 3), 3), 2)
    return LumaBackgroundMap(gw, gh, closed)
  }

  /**
   * Zhang & He (Microsoft Research) closed-form 3D projective rectangle aspect-ratio recovery.
   * When a document is photographed at an oblique pitch angle (strong trapezoid foreshortening),
   * naive 2D edge lengths (max(topW, botW) / max(leftH, rightH)) squish the sheet toward a square.
   * This recovers the TRUE physical width/height ratio (e.g. exact 1:1.414 A4/A5 proportions &
   * perfectly round stamp circles) from the 4 corners [TL, TR, BR, BL] in pixel coordinates!
   */
  internal fun estimateTruePerspectiveAspectRatio(
    srcPts: List<DoubleArray>,
    imgW: Int,
    imgH: Int,
  ): Double {
    val topW = hypot(srcPts[1][0] - srcPts[0][0], srcPts[1][1] - srcPts[0][1])
    val botW = hypot(srcPts[2][0] - srcPts[3][0], srcPts[2][1] - srcPts[3][1])
    val leftH = hypot(srcPts[3][0] - srcPts[0][0], srcPts[3][1] - srcPts[0][1])
    val rightH = hypot(srcPts[2][0] - srcPts[1][0], srcPts[2][1] - srcPts[1][1])
    val avgW = (topW + botW) * 0.5
    val avgH = (leftH + rightH) * 0.5
    val fallback2D = (avgW / max(1.0, avgH)).coerceIn(0.35, 2.85)

    // If perspective foreshortening is negligible (camera nearly perpendicular overhead), 2D ratio is exact
    val wAsym = abs(topW - botW) / max(1.0, max(topW, botW))
    val hAsym = abs(leftH - rightH) / max(1.0, max(leftH, rightH))
    val maxAsym = max(wAsym, hAsym)
    if (maxAsym < 0.04) {
      return fallback2D
    }

    // Reject single-corner asymmetric skew (e.g. dog-eared corner / dent) where one corner is > 10°
    // off 90° while its opposite corner is clean (<= 6.5° off 90°) — impossible for a planar
    // rectangle under true 3D perspective, and would cause Zhang's formula to blow up into a square!
    val cornerAngles =
      DoubleArray(4) { i ->
        val prev = srcPts[(i + 3) % 4]
        val cur = srcPts[i]
        val next = srcPts[(i + 1) % 4]
        val v1x = prev[0] - cur[0]
        val v1y = prev[1] - cur[1]
        val v2x = next[0] - cur[0]
        val v2y = next[1] - cur[1]
        val len = max(1e-6, hypot(v1x, v1y) * hypot(v2x, v2y))
        Math.toDegrees(acos(((v1x * v2x + v1y * v2y) / len).coerceIn(-1.0, 1.0)))
      }
    for (i in 0 until 4) {
      if (abs(cornerAngles[i] - 90.0) > 10.0 && abs(cornerAngles[(i + 2) % 4] - 90.0) <= 6.5) {
        return fallback2D
      }
    }

    val u0 = imgW * 0.5
    val v0 = imgH * 0.5
    // m1=TL, m2=TR, m3=BL, m4=BR centered at image principal point
    val m1 = doubleArrayOf(srcPts[0][0] - u0, srcPts[0][1] - v0, 1.0)
    val m2 = doubleArrayOf(srcPts[1][0] - u0, srcPts[1][1] - v0, 1.0)
    val m3 = doubleArrayOf(srcPts[3][0] - u0, srcPts[3][1] - v0, 1.0)
    val m4 = doubleArrayOf(srcPts[2][0] - u0, srcPts[2][1] - v0, 1.0)

    fun cross3(a: DoubleArray, b: DoubleArray): DoubleArray =
      doubleArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
      )
    fun dot3(a: DoubleArray, b: DoubleArray): Double = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    val m1xm4 = cross3(m1, m4)
    val m2xm4 = cross3(m2, m4)
    val m3xm4 = cross3(m3, m4)
    val d2 = dot3(m2xm4, m3)
    val d3 = dot3(m3xm4, m2)
    if (abs(d2) < 1e-9 || abs(d3) < 1e-9) return fallback2D

    val k2 = dot3(m1xm4, m3) / d2
    val k3 = dot3(m1xm4, m2) / d3
    val n2 = doubleArrayOf(k2 * m2[0] - m1[0], k2 * m2[1] - m1[1], k2 * m2[2] - m1[2])
    val n3 = doubleArrayOf(k3 * m3[0] - m1[0], k3 * m3[1] - m1[1], k3 * m3[2] - m1[2])

    val longEdge = max(imgW, imgH).toDouble()
    val fPrior = 0.85 * longEdge // Typical 24mm-equivalent smartphone main lens
    val denom = n2[2] * n3[2]
    val f2 =
      if (abs(denom) > 1e-6) {
        val f2Est = -(n2[0] * n3[0] + n2[1] * n3[1]) / denom
        if (f2Est > 0.0 && f2Est.isFinite()) {
          clampD(f2Est, (0.55 * longEdge) * (0.55 * longEdge), (1.80 * longEdge) * (1.80 * longEdge))
        } else {
          fPrior * fPrior
        }
      } else {
        fPrior * fPrior
      }

    val numSq = n2[0] * n2[0] + n2[1] * n2[1] + f2 * n2[2] * n2[2]
    val denSq = n3[0] * n3[0] + n3[1] * n3[1] + f2 * n3[2] * n3[2]
    if (numSq <= 1e-9 || denSq <= 1e-9) return fallback2D

    val zhangRatio = sqrt(numSq / denSq)
    if (!zhangRatio.isFinite()) return fallback2D
    val maxFactor = (1.0 + 2.2 * maxAsym).coerceAtMost(1.55)
    val bounded = zhangRatio.coerceIn(fallback2D / maxFactor, fallback2D * maxFactor)
    return clampD(bounded, 0.38, 2.65)
  }

  /**
   * Computes HD warped output dimensions from physical 3D edge lengths and true aspect ratio.
   * - Downscales captures larger than [maxOutDim] to fit cleanly within memory/PDF budgets.
   * - Gently supersamples moderate-resolution dense pages (900..2399px long side, e.g. A4 tables
   *   shot at arm's length) up to min([maxOutDim], 2400), capped at 1.60x so tiny 6-7pt digits keep
   *   open interior counters without over-blowing tiny < 900px clips.
   */
  internal fun computeHdWarpOutputSize(
    baseW: Double,
    baseH: Double,
    trueAspect: Double,
    maxOutDim: Int,
  ): Pair<Int, Int> {
    var rawW: Double
    var rawH: Double
    if (trueAspect >= 1.0) {
      rawW = max(baseW, baseH * trueAspect)
      rawH = rawW / trueAspect
    } else {
      rawH = max(baseH, baseW / trueAspect)
      rawW = rawH * trueAspect
    }
    rawW = max(240.0, rawW)
    rawH = max(240.0, rawH)

    val longSide = max(rawW, rawH)
    val targetCap = min(maxOutDim, 2400)
    val scale =
      when {
        longSide > maxOutDim -> maxOutDim.toDouble() / longSide
        longSide >= 900.0 && longSide < targetCap -> min(1.60, targetCap.toDouble() / longSide)
        else -> 1.0
      }
    val outW = max(200, (rawW * scale).roundToInt())
    val outH = max(200, (rawH * scale).roundToInt())
    return outW to outH
  }

  /**
   * Full 5-Pass Document Restoration matching Lịch Âm VN v3.4.1 (OPPO Find X9 AI-Grade).
   */
  fun renderWarpedDocument(
    srcBitmap: Bitmap,
    cornersNorm: List<NormPoint>,
    opts: ScanRenderOptions = ScanRenderOptions(),
  ): ScanRenderOutput {
    val sw = srcBitmap.width
    val sh = srcBitmap.height
    val corners = if (cornersNorm.size == 4) cornersNorm else DEFAULT_FULL_CORNERS
    val srcPts = corners.map { doubleArrayOf((it.x * sw).toDouble(), (it.y * sh).toDouble()) }

    val topW = hypot(srcPts[1][0] - srcPts[0][0], srcPts[1][1] - srcPts[0][1])
    val botW = hypot(srcPts[2][0] - srcPts[3][0], srcPts[2][1] - srcPts[3][1])
    val leftH = hypot(srcPts[3][0] - srcPts[0][0], srcPts[3][1] - srcPts[0][1])
    val rightH = hypot(srcPts[2][0] - srcPts[1][0], srcPts[2][1] - srcPts[1][1])

    // Recover TRUE 3D physical paper aspect ratio (fixes foreshortened/squished output on angled shots!)
    val trueAspect = estimateTruePerspectiveAspectRatio(srcPts, sw, sh)
    val baseW = max(topW, botW)
    val baseH = max(leftH, rightH)
    val (outW, outH) = computeHdWarpOutputSize(baseW, baseH, trueAspect, opts.maxOutDim)

    val sPixels = IntArray(sw * sh)
    srcBitmap.getPixels(sPixels, 0, sw, 0, 0, sw, sh)
    val dPixels = IntArray(outW * outH)

    val dstPts =
      listOf(
        doubleArrayOf(0.0, 0.0),
        doubleArrayOf((outW - 1).toDouble(), 0.0),
        doubleArrayOf((outW - 1).toDouble(), (outH - 1).toDouble()),
        doubleArrayOf(0.0, (outH - 1).toDouble()),
      )
    val H = computeHomography(dstPts, srcPts)
    val white = 0xFFFFFFFF.toInt()

    // Pass 1: Perspective Homography Warp with Catmull-Rom 4x4 Bicubic Interpolation
    // (preserves razor-crisp 1px-thin strokes & open digit holes during perspective deskew!)
    val maxSx = sw - 1
    val maxSy = sh - 1
    for (y in 0 until outH) {
      val h1y = H[1] * y + H[2]
      val h4y = H[4] * y + H[5]
      val h7y = H[7] * y + H[8]
      val rowOff = y * outW
      for (x in 0 until outW) {
        val denom = H[6] * x + h7y
        val sx = (H[0] * x + h1y) / denom
        val sy = (H[3] * x + h4y) / denom
        if (sx < 0.0 || sy < 0.0 || sx >= maxSx || sy >= maxSy) {
          dPixels[rowOff + x] = white
          continue
        }
        val x0 = sx.toInt()
        val y0 = sy.toInt()
        val fx = (sx - x0).toFloat()
        val fy = (sy - y0).toFloat()
        val fx2 = fx * fx
        val fx3 = fx2 * fx
        val fy2 = fy * fy
        val fy3 = fy2 * fy

        val wx0 = -0.5f * fx + fx2 - 0.5f * fx3
        val wx1 = 1f - 2.5f * fx2 + 1.5f * fx3
        val wx2 = 0.5f * fx + 2f * fx2 - 1.5f * fx3
        val wx3 = -0.5f * fx2 + 0.5f * fx3

        val wy0 = -0.5f * fy + fy2 - 0.5f * fy3
        val wy1 = 1f - 2.5f * fy2 + 1.5f * fy3
        val wy2 = 0.5f * fy + 2f * fy2 - 1.5f * fy3
        val wy3 = -0.5f * fy2 + 0.5f * fy3

        val xm1 = if (x0 > 0) x0 - 1 else 0
        val xp1 = if (x0 + 1 <= maxSx) x0 + 1 else maxSx
        val xp2 = if (x0 + 2 <= maxSx) x0 + 2 else maxSx

        val ym1 = if (y0 > 0) y0 - 1 else 0
        val yp1 = if (y0 + 1 <= maxSy) y0 + 1 else maxSy
        val yp2 = if (y0 + 2 <= maxSy) y0 + 2 else maxSy

        var sumR = 0f
        var sumG = 0f
        var sumB = 0f

        for (ry in 0 until 4) {
          val rowIdx =
            when (ry) {
              0 -> ym1
              1 -> y0
              2 -> yp1
              else -> yp2
            } * sw
          val wy =
            when (ry) {
              0 -> wy0
              1 -> wy1
              2 -> wy2
              else -> wy3
            }
          val p0 = sPixels[rowIdx + xm1]
          val p1 = sPixels[rowIdx + x0]
          val p2 = sPixels[rowIdx + xp1]
          val p3 = sPixels[rowIdx + xp2]

          val rowR =
            ((p0 shr 16) and 0xFF) * wx0 +
              ((p1 shr 16) and 0xFF) * wx1 +
              ((p2 shr 16) and 0xFF) * wx2 +
              ((p3 shr 16) and 0xFF) * wx3
          val rowG =
            ((p0 shr 8) and 0xFF) * wx0 +
              ((p1 shr 8) and 0xFF) * wx1 +
              ((p2 shr 8) and 0xFF) * wx2 +
              ((p3 shr 8) and 0xFF) * wx3
          val rowB =
            (p0 and 0xFF) * wx0 +
              (p1 and 0xFF) * wx1 +
              (p2 and 0xFF) * wx2 +
              (p3 and 0xFF) * wx3

          sumR += rowR * wy
          sumG += rowG * wy
          sumB += rowB * wy
        }

        val r = sumR.toInt().coerceIn(0, 255)
        val g = sumG.toInt().coerceIn(0, 255)
        val b = sumB.toInt().coerceIn(0, 255)
        dPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }

    // Pass 1b: Automatic border finger/thumb removal (works on ORIGINAL and all enhanced filter modes!)
    val fingersRemoved = if (opts.removeFingers) removeBorderFingersInPlace(dPixels, outW, outH) else false

    // Pass 2 + 3 + 4 (CIE LAB Pipeline — ZERO washed-out small text, vivid red stamps!):
    // 1. Convert RGB -> CIE LAB (keeps red stamp chrominance a*/b* completely untouched!)
    // 2. Divide L / bgL * 255 -> Gamma 1.42 -> Smooth high white floor (>= 242 -> 255)
    // 3. Light 3x3 Unsharp Mask directly on L (crisp text & table lines, zero color halo)
    // 4. Boost LAB Saturation +22% and convert back to RGB
    if (opts.filterMode != ScanFilterMode.ORIGINAL) {
      val totalPx = outW * outH
      val labL = FloatArray(totalPx)
      val labA = FloatArray(totalPx)
      val labB = FloatArray(totalPx)

      for (p in 0 until totalPx) {
        val c = dPixels[p]
        val lr = srgbToLinearLut[(c shr 16) and 0xFF]
        val lg = srgbToLinearLut[(c shr 8) and 0xFF]
        val lb = srgbToLinearLut[c and 0xFF]
        val x = (0.4124564f * lr + 0.3575761f * lg + 0.1804375f * lb) / 0.95047f
        val y = 0.2126729f * lr + 0.7151522f * lg + 0.0721750f * lb
        val z = (0.0193339f * lr + 0.1191920f * lg + 0.9503041f * lb) / 1.08883f
        val fx = fastLabF(x)
        val fy = fastLabF(y)
        val fz = fastLabF(z)
        labL[p] = clampF((116f * fy - 16f) * 2.55f, 0f, 255f)
        labA[p] = 500f * (fx - fy)
        labB[p] = 200f * (fy - fz)
      }

      if (opts.removeShadow) {
        val bgMap = buildLabLBackgroundMap(labL, outW, outH)
        val gw = bgMap.gw
        val gh = bgMap.gh
        val iL = bgMap.l
        val sxScale = (gw - 1).toFloat() / max(1, outW - 1)
        val syScale = (gh - 1).toFloat() / max(1, outH - 1)

        val lNormBuf = if (opts.filterMode == ScanFilterMode.BLACK_AND_WHITE) FloatArray(totalPx) else null
        for (y in 0 until outH) {
          val fyFull = y * syScale
          val gy0 = fyFull.toInt()
          val gy1 = min(gh - 1, gy0 + 1)
          val wy = fyFull - gy0
          val r0 = gy0 * gw
          val r1 = gy1 * gw
          val rowOff = y * outW
          for (x in 0 until outW) {
            val fxFull = x * sxScale
            val gx0 = fxFull.toInt()
            val gx1 = min(gw - 1, gx0 + 1)
            val wx = fxFull - gx0
            val w00 = (1f - wx) * (1f - wy)
            val w10 = wx * (1f - wy)
            val w01 = (1f - wx) * wy
            val w11 = wx * wy
            val bg =
              max(
                36f,
                iL[r0 + gx0] * w00 + iL[r0 + gx1] * w10 + iL[r1 + gx0] * w01 + iL[r1 + gx1] * w11,
              )
            val idx = rowOff + x
            val lNorm = clampF(labL[idx] / bg * 255f, 0f, 255f)
            if (lNormBuf != null) {
              lNormBuf[idx] = lNorm
            } else {
              labL[idx] = enhanceLabLightness(lNorm, opts.filterMode)
            }
          }
        }
        if (lNormBuf != null) {
          val hist = IntArray(256)
          var sampleCnt = 0
          var p = 0
          while (p < totalPx) {
            hist[clampI(lNormBuf[p].toInt(), 0, 255)]++
            sampleCnt++
            p += 4
          }
          var acc = 0
          var medBin = 235
          val half = sampleCnt ushr 1
          for (b in 0..255) {
            acc += hist[b]
            if (acc >= half) {
              medBin = b
              break
            }
          }
          val bwGain = computeAdaptiveBwGain(medBin.toFloat())
          // Gentle halo-free pre-tone 3x3 micro-contrast pass BEFORE B&W linear ramp:
          // separates 1px white interior gaps inside tiny 6-7pt digits (0, 8, 6, 9) without
          // overshooting thin horizontal crossbars (H, A, E) above 224!
          val preSharpBuf =
            if (opts.sharpenText) {
              val out = lNormBuf.copyOf()
              for (y in 1 until outH - 1) {
                val row = y * outW
                for (x in 1 until outW - 1) {
                  val idx = row + x
                  val c = lNormBuf[idx]
                  if (c >= 238f) continue
                  val avg =
                    (lNormBuf[idx - outW - 1] +
                      lNormBuf[idx - outW] +
                      lNormBuf[idx - outW + 1] +
                      lNormBuf[idx - 1] +
                      c +
                      lNormBuf[idx + 1] +
                      lNormBuf[idx + outW - 1] +
                      lNormBuf[idx + outW] +
                      lNormBuf[idx + outW + 1]) / 9f
                  val rawDelta = c - avg
                  val gain = if (rawDelta < 0f) 0.28f else 0.22f
                  val delta = clampF(rawDelta * gain, -16f, 12f)
                  if (abs(delta) > 1.8f) {
                    out[idx] =
                      if (delta > 0f && c < 220f) min(218f, c + delta)
                      else clampF(c + delta, 0f, 255f)
                  }
                }
              }
              out
            } else {
              lNormBuf
            }
          for (idx in 0 until totalPx) {
            var lifted = clampF(preSharpBuf[idx] * bwGain, 0f, 255f)
            // Preserve red titles, official seals & red signatures (aLab > 16) crisply in B&W mode!
            val aVal = labA[idx]
            if (aVal > 16f) {
              lifted = clampF(lifted - (aVal - 16f) * 1.15f, 0f, 255f)
            }
            labL[idx] = enhanceLabLightness(lifted, ScanFilterMode.BLACK_AND_WHITE)
          }
        }
      } else {
        for (p in 0 until totalPx) {
          labL[p] = enhanceLabLightness(labL[p], opts.filterMode)
        }
      }

      // Light 3x3 Unsharp Mask directly on L channel for razor-sharp small text & table lines
      val finalL =
        if (opts.sharpenText) {
          val sharpened = labL.copyOf()
          val isBw = opts.filterMode == ScanFilterMode.BLACK_AND_WHITE
          val amt = if (isBw) 0.12f else 0.60f
          for (y in 1 until outH - 1) {
            val row = y * outW
            for (x in 1 until outW - 1) {
              val p = row + x
              val center = labL[p]
              // Never sharpen bright paper background (prevents amplifying LCD moire ripples or paper grain!)
              // In B&W mode also skip jet-black ink cores so strokes never ring white halos into adjacent lines.
              if (if (isBw) (center <= 25f || center >= 214f) else center >= 218f) continue
              val avg =
                (labL[p - outW - 1] +
                  labL[p - outW] +
                  labL[p - outW + 1] +
                  labL[p - 1] +
                  center +
                  labL[p + 1] +
                  labL[p + outW - 1] +
                  labL[p + outW] +
                  labL[p + outW + 1]) / 9f
              val delta = (center - avg) * amt
              if (abs(delta) > 2.2f) {
                sharpened[p] = clampF(center + delta, 0f, 255f)
              }
            }
          }
          sharpened
        } else {
          labL
        }

      // Pass 4b: Border-connected black edge strip, curled corner wedge & grainy desk corner cleaner
      // Wipes dark desk borders/wedges clinging to the outer margin or curled corners to pure #FFFFFF
      // without ever touching interior text, tables, barcodes, or red stamps!
      cleanBlackScanBorders(finalL, labA, labB, outW, outH)

      for (p in 0 until totalPx) {
        dPixels[p] = labToArgb(finalL[p], labA[p], labB[p], opts.filterMode)
      }
    }

    var outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    outBmp.setPixels(dPixels, 0, outW, 0, 0, outW, outH)

    // Apply exact 90/180/270° rotation BEFORE Pass 5 (deskew + curvature dewarp) so horizontal
    // text-line tracing and arch dewarping ALWAYS run on the upright page instead of sideways columns!
    val normRot = ((opts.rotationDegrees % 360) + 360) % 360
    if (normRot != 0) {
      val rotMat = android.graphics.Matrix().apply { postRotate(normRot.toFloat()) }
      val rotated = Bitmap.createBitmap(outBmp, 0, 0, outBmp.width, outBmp.height, rotMat, false)
      if (rotated !== outBmp) outBmp.recycle()
      outBmp = rotated
    }

    // Pass 5: Safe Deskew & Thresholded Curvature Dewarping (conservative default + opt-in Strong Dewarp)
    // When the user explicitly rotated a sideways landscape page 90°/270° upright, allow gentle
    // median text-line deskew (<= 3.0°) to level residual corner-detection slant on landscape tables.
    var appliedDeskew = 0f
    var appliedDewarpPx = 0
    val perspectiveApplied =
      if (normRot == 90 || normRot == 270) false else isPerspectiveCropApplied(corners)
    val hasManualAdj =
      abs(opts.manualDeg) >= 0.05f || abs(opts.manualArch) >= 0.5f || abs(opts.manualTiltTop) >= 0.5f
    val runAuto = opts.straightenLines && opts.filterMode != ScanFilterMode.ORIGINAL
    if (runAuto || hasManualAdj) {
      val (straightBmp, deskew, dewarp) =
        straightenTextLines(
          source = outBmp,
          autoStraighten = runAuto,
          perspectiveApplied = perspectiveApplied,
          strongDewarp = opts.strongDewarp,
          manualDeg = opts.manualDeg,
          manualArch = opts.manualArch,
          manualTiltTop = opts.manualTiltTop,
        )
      if (straightBmp !== outBmp) {
        outBmp.recycle()
        outBmp = straightBmp
      }
      appliedDeskew = deskew
      appliedDewarpPx = dewarp
    }

    return ScanRenderOutput(
      bitmap = outBmp,
      deskewDeg = appliedDeskew,
      dewarpPx = appliedDewarpPx,
      fingersRemoved = fingersRemoved,
    )
  }

  /* ==================== 1b. BORDER FINGER / THUMB ERASER ("Xóa ngón tay") ==================== */

  internal fun isFingerSkinPixel(r: Int, g: Int, b: Int): Boolean {
    val y = 0.299 * r + 0.587 * g + 0.114 * b
    if (y < 45.0 || y > 238.0) return false
    val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
    val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
    if (cb < 75.0 || cb > 125.0 || cr < 133.0 || cr > 172.0) return false
    if (!(r > g && g >= b - 4 && (r - b) >= 16)) return false
    // Strictly reject vivid red company stamps / seals
    if (r - g > 78 && g < 105 && b < 105) return false
    return true
  }

  private fun isNailOrSkinEdgePixel(r: Int, g: Int, b: Int): Boolean {
    if (isFingerSkinPixel(r, g, b)) return true
    val y = 0.299 * r + 0.587 * g + 0.114 * b
    val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
    val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
    val sat = max(r, max(g, b)) - min(r, min(g, b))
    // Glossy white/pink fingernail or warm shadow rim touching skin
    return (y in 110.0..246.0 && cb in 100.0..130.0 && cr in 127.0..146.0 && r >= b) ||
      (y in 55.0..165.0 && sat <= 42 && r >= b - 2)
  }

  /**
   * Automatically detects and seamlessly erases human fingers/thumbs holding the outer border
   * of scanned white paper documents (including glossy fingernails and contact shadow rims).
   *
   * Safety guarantees:
   * - Requires border contact, area 0.2%..16%, skin-seed purity >= 35%, max reach <= 38%.
   * - Requires the surrounding 5..12px perimeter ring to be >= 55% bright neutral paper
   *   (100% protects CCCD/ID cards, colored cards, interior portraits, and full-bleed photos).
   * - Strictly rejects vivid red company stamps and preserves sharp black text in the feather rim.
   */
  internal fun removeBorderFingersInPlace(pixels: IntArray, w: Int, h: Int): Boolean {
    if (w < 60 || h < 60 || pixels.size < w * h) return false

    val maxSide = 360f
    val sc = min(1f, maxSide / max(w, h))
    val gw = max(60, (w * sc).roundToInt())
    val gh = max(60, (h * sc).roundToInt())
    val gSize = gw * gh
    val smallPx = IntArray(gSize)
    for (gy in 0 until gh) {
      val sy = clampI((gy * h) / gh, 0, h - 1)
      val srcRow = sy * w
      val dstRow = gy * gw
      for (gx in 0 until gw) {
        val sx = clampI((gx * w) / gw, 0, w - 1)
        smallPx[dstRow + gx] = pixels[srcRow + sx]
      }
    }

    // 1. Skin seed detection (fast exit if no skin present)
    val seed = ByteArray(gSize)
    var totalSeeds = 0
    for (i in 0 until gSize) {
      val c = smallPx[i]
      if (isFingerSkinPixel((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) {
        seed[i] = 1
        totalSeeds++
      }
    }
    if (totalSeeds < 12) return false

    // 2. Bounded BFS from skin seeds into glossy fingernails & warm shadow rims
    val mask = seed.copyOf()
    val dist = IntArray(gSize) { -1 }
    val queue = IntArray(gSize)
    var qh = 0
    var qt = 0
    for (i in 0 until gSize) {
      if (seed[i].toInt() == 1) {
        dist[i] = 0
        queue[qt++] = i
      }
    }
    val maxGrow = max(4, (min(gw, gh) * 0.035f).roundToInt())
    while (qh < qt) {
      val cur = queue[qh++]
      val d = dist[cur]
      if (d >= maxGrow) continue
      val cy = cur / gw
      val cx = cur - cy * gw
      if (cx > 0 && dist[cur - 1] < 0) {
        val c = smallPx[cur - 1]
        if (isNailOrSkinEdgePixel((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) {
          dist[cur - 1] = d + 1
          mask[cur - 1] = 1
          queue[qt++] = cur - 1
        }
      }
      if (cx + 1 < gw && dist[cur + 1] < 0) {
        val c = smallPx[cur + 1]
        if (isNailOrSkinEdgePixel((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) {
          dist[cur + 1] = d + 1
          mask[cur + 1] = 1
          queue[qt++] = cur + 1
        }
      }
      if (cy > 0 && dist[cur - gw] < 0) {
        val c = smallPx[cur - gw]
        if (isNailOrSkinEdgePixel((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) {
          dist[cur - gw] = d + 1
          mask[cur - gw] = 1
          queue[qt++] = cur - gw
        }
      }
      if (cy + 1 < gh && dist[cur + gw] < 0) {
        val c = smallPx[cur + gw]
        if (isNailOrSkinEdgePixel((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)) {
          dist[cur + gw] = d + 1
          mask[cur + gw] = 1
          queue[qt++] = cur + gw
        }
      }
    }

    // 3. Connected components touching border + bright neutral paper perimeter ring check
    val labels = IntArray(gSize)
    val eraseAlpha = FloatArray(gSize)
    val fillRgb = IntArray(gSize)
    val hasFill = ByteArray(gSize)
    val dilRad = clampI((min(gw, gh) * 0.014f).roundToInt(), 3, 5)
    var nextLbl = 1
    var erasedAny = false

    for (start in 0 until gSize) {
      if (mask[start].toInt() != 1 || labels[start] != 0) continue
      val lbl = nextLbl++
      qh = 0
      qt = 0
      queue[qt++] = start
      labels[start] = lbl
      var minX = gw
      var maxX = 0
      var minY = gh
      var maxY = 0
      var area = 0
      var seedCnt = 0

      while (qh < qt) {
        val cur = queue[qh++]
        val cy = cur / gw
        val cx = cur - cy * gw
        area++
        if (seed[cur].toInt() == 1) seedCnt++
        if (cx < minX) minX = cx
        if (cx > maxX) maxX = cx
        if (cy < minY) minY = cy
        if (cy > maxY) maxY = cy
        if (cx > 0 && mask[cur - 1].toInt() == 1 && labels[cur - 1] == 0) {
          labels[cur - 1] = lbl
          queue[qt++] = cur - 1
        }
        if (cx + 1 < gw && mask[cur + 1].toInt() == 1 && labels[cur + 1] == 0) {
          labels[cur + 1] = lbl
          queue[qt++] = cur + 1
        }
        if (cy > 0 && mask[cur - gw].toInt() == 1 && labels[cur - gw] == 0) {
          labels[cur - gw] = lbl
          queue[qt++] = cur - gw
        }
        if (cy + 1 < gh && mask[cur + gw].toInt() == 1 && labels[cur + gw] == 0) {
          labels[cur + gw] = lbl
          queue[qt++] = cur + gw
        }
      }

      val touchesBorder = minX <= 3 || maxX >= gw - 4 || minY <= 3 || maxY >= gh - 4
      if (!touchesBorder) continue
      val areaFrac = area.toDouble() / gSize
      if (areaFrac < 0.002 || areaFrac > 0.16) continue
      if (seedCnt.toDouble() / max(1, area) < 0.35) continue
      val reachX =
        when {
          minX <= 3 -> maxX.toDouble() / gw
          maxX >= gw - 4 -> (gw - minX).toDouble() / gw
          else -> 0.0
        }
      val reachY =
        when {
          minY <= 3 -> maxY.toDouble() / gh
          maxY >= gh - 4 -> (gh - minY).toDouble() / gh
          else -> 0.0
        }
      if (max(reachX, reachY) > 0.38) continue

      // Perimeter ring check (5..12px outside component on working grid)
      var ringTot = 0
      var ringWhite = 0
      var sumR = 0L
      var sumG = 0L
      var sumB = 0L
      val yLo = max(0, minY - 12)
      val yHi = min(gh - 1, maxY + 12)
      val xLo = max(0, minX - 12)
      val xHi = min(gw - 1, maxX + 12)
      for (ry in yLo..yHi) {
        val row = ry * gw
        for (rx in xLo..xHi) {
          val idx = row + rx
          if (labels[idx] == lbl) continue
          var tooClose = false
          var dy = -4
          while (dy <= 4 && !tooClose) {
            val ny = ry + dy
            if (ny in 0 until gh) {
              var dx = -4
              while (dx <= 4 && !tooClose) {
                val nx = rx + dx
                if (nx in 0 until gw && labels[ny * gw + nx] == lbl) tooClose = true
                dx += 2
              }
            }
            dy += 2
          }
          if (tooClose) continue
          var nearOuter = false
          dy = -12
          while (dy <= 12 && !nearOuter) {
            val ny = ry + dy
            if (ny in 0 until gh) {
              var dx = -12
              while (dx <= 12 && !nearOuter) {
                val nx = rx + dx
                if (nx in 0 until gw && labels[ny * gw + nx] == lbl) nearOuter = true
                dx += 4
              }
            }
            dy += 4
          }
          if (!nearOuter) continue
          val c = smallPx[idx]
          val r = (c shr 16) and 0xFF
          val g = (c shr 8) and 0xFF
          val b = c and 0xFF
          val luma = 0.299 * r + 0.587 * g + 0.114 * b
          val sat = max(r, max(g, b)) - min(r, min(g, b))
          ringTot++
          if (luma >= 148.0 && sat <= 24) {
            ringWhite++
            sumR += r
            sumG += g
            sumB += b
          }
        }
      }
      if (ringTot < 16 || ringWhite == 0 || ringWhite.toDouble() / ringTot < 0.55) continue

      val fR = (sumR / ringWhite).toInt().coerceIn(0, 255)
      val fG = (sumG / ringWhite).toInt().coerceIn(0, 255)
      val fB = (sumB / ringWhite).toInt().coerceIn(0, 255)
      val packedFill = (0xFF shl 24) or (fR shl 16) or (fG shl 8) or fB
      erasedAny = true

      val dYLo = max(0, minY - dilRad)
      val dYHi = min(gh - 1, maxY + dilRad)
      val dXLo = max(0, minX - dilRad)
      val dXHi = min(gw - 1, maxX + dilRad)
      for (dy in dYLo..dYHi) {
        val row = dy * gw
        for (dx in dXLo..dXHi) {
          var hit = false
          var oy = -dilRad
          while (oy <= dilRad && !hit) {
            val ny = dy + oy
            if (ny in 0 until gh) {
              var ox = -dilRad
              while (ox <= dilRad && !hit) {
                val nx = dx + ox
                if (nx in 0 until gw && labels[ny * gw + nx] == lbl) hit = true
                ox++
              }
            }
            oy++
          }
          if (hit) {
            val outIdx = row + dx
            eraseAlpha[outIdx] = 1f
            fillRgb[outIdx] = packedFill
            hasFill[outIdx] = 1
          }
        }
      }
    }
    if (!erasedAny) return false

    // 4. Light 3x3 box blur on eraseAlpha for smooth feathered blending
    val blurAlpha = FloatArray(gSize)
    for (gy in 0 until gh) {
      val ym = max(0, gy - 1) * gw
      val y0 = gy * gw
      val yp = min(gh - 1, gy + 1) * gw
      for (gx in 0 until gw) {
        val xm = max(0, gx - 1)
        val xp = min(gw - 1, gx + 1)
        blurAlpha[y0 + gx] =
          (eraseAlpha[ym + xm] + eraseAlpha[ym + gx] + eraseAlpha[ym + xp] +
            eraseAlpha[y0 + xm] + eraseAlpha[y0 + gx] + eraseAlpha[y0 + xp] +
            eraseAlpha[yp + xm] + eraseAlpha[yp + gx] + eraseAlpha[yp + xp]) / 9f
      }
    }

    // 5. Bilinear upsample & blend onto full-resolution pixels (preserving dark printed ink on feather edge)
    for (y in 0 until h) {
      val fyFull = (y.toFloat() / max(1, h - 1)) * (gh - 1)
      val y0 = fyFull.toInt().coerceIn(0, gh - 1)
      val y1 = min(gh - 1, y0 + 1)
      val fy = fyFull - y0
      val rowOff = y * w
      for (x in 0 until w) {
        val fxFull = (x.toFloat() / max(1, w - 1)) * (gw - 1)
        val x0 = fxFull.toInt().coerceIn(0, gw - 1)
        val x1 = min(gw - 1, x0 + 1)
        val fx = fxFull - x0
        val a00 = blurAlpha[y0 * gw + x0]
        val a10 = blurAlpha[y0 * gw + x1]
        val a01 = blurAlpha[y1 * gw + x0]
        val a11 = blurAlpha[y1 * gw + x1]
        val alpha =
          a00 * (1f - fx) * (1f - fy) +
            a10 * fx * (1f - fy) +
            a01 * (1f - fx) * fy +
            a11 * fx * fy
        if (alpha <= 0.01f) continue

        val pxIdx = rowOff + x
        val orig = pixels[pxIdx]
        val orR = (orig shr 16) and 0xFF
        val orG = (orig shr 8) and 0xFF
        val orB = orig and 0xFF
        if (alpha < 0.85f) {
          val luma = 0.299 * orR + 0.587 * orG + 0.114 * orB
          val sat = max(orR, max(orG, orB)) - min(orR, min(orG, orB))
          if (luma < 90.0 && sat < 20) continue
        }

        // Lookup local paper fill color from nearest stamped cell
        var fCol = 0
        var found = false
        val baseG = y0 * gw + x0
        if (hasFill[baseG].toInt() == 1) {
          fCol = fillRgb[baseG]
          found = true
        } else {
          var oy = -2
          while (oy <= 2 && !found) {
            val ny = y0 + oy
            if (ny in 0 until gh) {
              var ox = -2
              while (ox <= 2 && !found) {
                val nx = x0 + ox
                if (nx in 0 until gw && hasFill[ny * gw + nx].toInt() == 1) {
                  fCol = fillRgb[ny * gw + nx]
                  found = true
                }
                ox++
              }
            }
            oy++
          }
        }
        if (!found) continue
        val fR = (fCol shr 16) and 0xFF
        val fG = (fCol shr 8) and 0xFF
        val fB = fCol and 0xFF
        val inv = 1f - alpha
        val nR = (orR * inv + fR * alpha).roundToInt().coerceIn(0, 255)
        val nG = (orG * inv + fG * alpha).roundToInt().coerceIn(0, 255)
        val nB = (orB * inv + fB * alpha).roundToInt().coerceIn(0, 255)
        pixels[pxIdx] = (0xFF shl 24) or (nR shl 16) or (nG shl 8) or nB
      }
    }
    return true
  }

  /**
   * Post-warp border-connected black-rim, curled corner wedge & grainy desk corner eraser.
   *
   * Operates on a 4x4 superpixel grid (~2-5ms at 1800px) so salt-and-pepper grainy desk corners
   * merge into solid border-connected blobs while remaining cleanly separated from printed text
   * by the white paper margin.
   *
   * Safety guarantees:
   * - Restricted strictly to the outer 5.5% edge band + 24% triangular corner pockets.
   * - Interior-leak guard: if a border-touching component extends deeply past the safe margin zone
   *   into the document interior (e.g. a real table border or dense dark graphic touching the frame),
   *   it is NOT erased beyond the outermost 1% hairline rim.
   * - Wipes both luminance (`finalL = 255f`) and chroma (`labA = 0f, labB = 0f`) so both B&W and
   *   Color Enhanced modes produce clean snow-white `#FFFFFF` page margins.
   */
  internal fun cleanBlackScanBorders(
    finalL: FloatArray,
    labA: FloatArray?,
    labB: FloatArray?,
    w: Int,
    h: Int,
  ): Int {
    if (w < 64 || h < 64 || finalL.size < w * h) return 0

    val cs = 4
    val gw = (w + cs - 1) / cs
    val gh = (h + cs - 1) / cs
    val totalCells = gw * gh
    val darkCell = ByteArray(totalCells)
    val softGrayCell = ByteArray(totalCells)

    for (gy in 0 until gh) {
      val y0 = gy * cs
      val y1 = min(h, y0 + cs)
      val cRow = gy * gw
      for (gx in 0 until gw) {
        val x0 = gx * cs
        val x1 = min(w, x0 + cs)
        var darkCnt = 0
        var veryDarkCnt = 0
        var lSum = 0f
        var pCnt = 0
        var y = y0
        while (y < y1) {
          val row = y * w
          var x = x0
          while (x < x1) {
            val lv = finalL[row + x]
            lSum += lv
            pCnt++
            if (lv < 236f) darkCnt++
            if (lv < 200f) veryDarkCnt++
            x++
          }
          y++
        }
        val cellIdx = cRow + gx
        if (darkCnt >= 2 || veryDarkCnt >= 1) {
          darkCell[cellIdx] = 1
        }
        if (pCnt > 0 && lSum / pCnt < 246f) {
          softGrayCell[cellIdx] = 1
        }
      }
    }

    val invGw = 1f / max(1, gw - 1)
    val invGh = 1f / max(1, gh - 1)

    fun inCornerPocket(gx: Int, gy: Int): Boolean {
      val dX = min(gx, gw - 1 - gx) * invGw
      val dY = min(gy, gh - 1 - gy) * invGh
      return (dX / 0.30f + dY / 0.30f) <= 1.0f
    }

    fun inSafeZone(gx: Int, gy: Int): Boolean {
      val dX = min(gx, gw - 1 - gx) * invGw
      val dY = min(gy, gh - 1 - gy) * invGh
      if (dX <= 0.055f || dY <= 0.055f) return true
      return (dX / 0.30f + dY / 0.30f) <= 1.0f
    }

    fun inTightSafeZone(gx: Int, gy: Int): Boolean {
      val dX = min(gx, gw - 1 - gx) * invGw
      val dY = min(gy, gh - 1 - gy) * invGh
      if (dX <= 0.045f || dY <= 0.045f) return true
      return (dX / 0.24f + dY / 0.24f) <= 1.0f
    }

    fun inOuterRim(gx: Int, gy: Int): Boolean {
      val dX = min(gx, gw - 1 - gx) * invGw
      val dY = min(gy, gh - 1 - gy) * invGh
      return dX <= 0.010f || dY <= 0.010f
    }

    fun isDenseWoodGrainCell(gx: Int, gy: Int): Boolean {
      var cnt = 0
      for (oy in -1..1) {
        val ny = gy + oy
        if (ny !in 0 until gh) continue
        val row = ny * gw
        for (ox in -1..1) {
          val nx = gx + ox
          if (nx in 0 until gw && darkCell[row + nx].toInt() != 0) cnt++
        }
      }
      return cnt >= 3
    }

    val visited = ByteArray(totalCells)
    val eraseMask = ByteArray(totalCells)
    val queue = IntArray(totalCells)
    val compCells = IntArray(totalCells)

    fun processSeed(sx: Int, sy: Int) {
      val start = sy * gw + sx
      if (darkCell[start].toInt() == 0 || visited[start].toInt() != 0) return

      var qh = 0
      var qt = 0
      var compSize = 0
      var touchedOuterBorder = false
      var leakCells = 0

      visited[start] = 1
      queue[qt++] = start

      while (qh < qt) {
        val cur = queue[qh++]
        compCells[compSize++] = cur
        val cy = cur / gw
        val cx = cur - cy * gw
        if (cx == 0 || cx == gw - 1 || cy == 0 || cy == gh - 1) {
          touchedOuterBorder = true
        }
        val curInCorner = inCornerPocket(cx, cy)
        val rad = if (curInCorner) 2 else 1
        for (dy in -rad..rad) {
          val ny = cy + dy
          if (ny !in 0 until gh) continue
          val nRow = ny * gw
          for (dx in -rad..rad) {
            if (dx == 0 && dy == 0) continue
            val nx = cx + dx
            if (nx !in 0 until gw) continue
            val nIdx = nRow + nx
            if (darkCell[nIdx].toInt() == 0) continue
            val isDirect = abs(dx) <= 1 && abs(dy) <= 1
            if (isDirect) {
              if (inSafeZone(nx, ny)) {
                if (visited[nIdx].toInt() == 0) {
                  visited[nIdx] = 1
                  queue[qt++] = nIdx
                }
              } else {
                leakCells++
              }
            } else {
              // 1-cell white-streak bridge ONLY inside corner pockets for striped wood-grain tables
              if (visited[nIdx].toInt() == 0 && inCornerPocket(nx, ny) && isDenseWoodGrainCell(nx, ny)) {
                visited[nIdx] = 1
                queue[qt++] = nIdx
              }
            }
          }
        }
      }

      // If seed only touched the 2nd ring (gx=1/gw-2) without touching the outer 0-edge, require >= 4 cells
      if (!touchedOuterBorder && compSize < 4) return

      when {
        leakCells == 0 -> {
          // 100% isolated from interior content by white paper -> safe to wipe completely
          for (i in 0 until compSize) eraseMask[compCells[i]] = 1
        }
        (leakCells <= 3 && compSize >= 16) || (leakCells <= 6 && compSize >= 40) -> {
          // Large dark border wedge barely grazed a tiny crease speck -> wipe tight margin zone
          for (i in 0 until compSize) {
            val c = compCells[i]
            val cy = c / gw
            val cx = c - cy * gw
            if (inTightSafeZone(cx, cy)) eraseMask[c] = 1
          }
        }
        else -> {
          // Extends significantly into interior (possible real table/graphic) -> wipe outer 1% rim only
          for (i in 0 until compSize) {
            val c = compCells[i]
            val cy = c / gw
            val cx = c - cy * gw
            if (inOuterRim(cx, cy)) eraseMask[c] = 1
          }
        }
      }
    }

    // Seed along the outer 2-cell perimeter (covers 0..7px, catching dark borders even past 1-3px warp OOB)
    for (gx in 0 until gw) {
      processSeed(gx, 0)
      if (gh > 1) processSeed(gx, 1)
      if (gh > 2) processSeed(gx, gh - 2)
      processSeed(gx, gh - 1)
    }
    for (gy in 1 until gh - 1) {
      processSeed(0, gy)
      if (gw > 1) processSeed(1, gy)
      if (gw > 2) processSeed(gw - 2, gy)
      processSeed(gw - 1, gy)
    }

    // 1-cell soft gray fringe cleanup right next to erased border wedges (eliminates gray shadow halo)
    val fringeMask = eraseMask.copyOf()
    for (gy in 0 until gh) {
      val row = gy * gw
      for (gx in 0 until gw) {
        val idx = row + gx
        if (eraseMask[idx].toInt() != 0 || softGrayCell[idx].toInt() == 0 || !inSafeZone(gx, gy)) continue
        val touchesErased =
          (gx > 0 && eraseMask[idx - 1].toInt() != 0) ||
            (gx + 1 < gw && eraseMask[idx + 1].toInt() != 0) ||
            (gy > 0 && eraseMask[idx - gw].toInt() != 0) ||
            (gy + 1 < gh && eraseMask[idx + gw].toInt() != 0)
        if (!touchesErased) continue
        var touchesInteriorDark = false
        for (dy in -1..1) {
          val ny = gy + dy
          if (ny !in 0 until gh) continue
          for (dx in -1..1) {
            val nx = gx + dx
            if (nx !in 0 until gw) continue
            if (!inSafeZone(nx, ny) && darkCell[ny * gw + nx].toInt() != 0) {
              touchesInteriorDark = true
            }
          }
        }
        if (!touchesInteriorDark) fringeMask[idx] = 1
      }
    }

    var erasedPixels = 0
    for (gy in 0 until gh) {
      val y0 = gy * cs
      val y1 = min(h, y0 + cs)
      val cRow = gy * gw
      for (gx in 0 until gw) {
        if (fringeMask[cRow + gx].toInt() == 0) continue
        val x0 = gx * cs
        val x1 = min(w, x0 + cs)
        var y = y0
        while (y < y1) {
          val row = y * w
          var x = x0
          while (x < x1) {
            val p = row + x
            if (finalL[p] < 254.5f) {
              finalL[p] = 255f
              labA?.set(p, 0f)
              labB?.set(p, 0f)
              erasedPixels++
            }
            x++
          }
          y++
        }
      }
    }

    // Final 2px warp-boundary hairline sweep
    for (x in 0 until w) {
      for (y in intArrayOf(0, 1, h - 2, h - 1)) {
        val p = y * w + x
        if (finalL[p] < 200f) {
          finalL[p] = 255f
          labA?.set(p, 0f)
          labB?.set(p, 0f)
          erasedPixels++
        }
      }
    }
    for (y in 2 until h - 2) {
      for (x in intArrayOf(0, 1, w - 2, w - 1)) {
        val p = y * w + x
        if (finalL[p] < 200f) {
          finalL[p] = 255f
          labA?.set(p, 0f)
          labB?.set(p, 0f)
          erasedPixels++
        }
      }
    }

    return erasedPixels
  }

  /* ==================== 3. RLSA 2D TEXT-LINE & MARGIN STRAIGHTENING ENGINE ==================== */

  private data class BasisSample(val u: Double, val v: Double, val value: Double, val w: Double = 1.0)

  private fun solveLinearSystem(A: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
    val n = b.size
    val M = Array(n) { r -> DoubleArray(n + 1) { c -> if (c < n) A[r][c] else b[r] } }
    for (col in 0 until n) {
      var mr = col
      for (r in col + 1 until n) {
        if (abs(M[r][col]) > abs(M[mr][col])) mr = r
      }
      val tmp = M[col]
      M[col] = M[mr]
      M[mr] = tmp
      val piv = M[col][col]
      if (abs(piv) < 1e-10) return null
      for (r in col + 1 until n) {
        val f = M[r][col] / piv
        for (k in col..n) M[r][k] -= f * M[col][k]
      }
    }
    val x = DoubleArray(n)
    for (i in n - 1 downTo 0) {
      var s = M[i][n]
      for (k in i + 1 until n) s -= M[i][k] * x[k]
      x[i] = s / M[i][i]
    }
    return x
  }

  private fun fitHuberBasis(
    samples: List<BasisSample>,
    basisFn: (BasisSample) -> DoubleArray,
    numParams: Int,
    ridge: Double = 1e-4,
    huberDelta: Double = 3.5,
  ): DoubleArray? {
    if (samples.size < numParams + 4) return null
    val weights = DoubleArray(samples.size) { 1.0 }
    var coef = DoubleArray(numParams)
    val phis = samples.map(basisFn)

    repeat(4) {
      val ATA = Array(numParams) { DoubleArray(numParams) }
      val ATb = DoubleArray(numParams)
      for (i in samples.indices) {
        val w = weights[i] * samples[i].w
        val phi = phis[i]
        val y = samples[i].value
        for (r in 0 until numParams) {
          val wpr = w * phi[r]
          ATb[r] += wpr * y
          for (c in r until numParams) ATA[r][c] += wpr * phi[c]
        }
      }
      for (r in 0 until numParams) {
        ATA[r][r] += ridge
        for (c in 0 until r) ATA[r][c] = ATA[c][r]
      }
      val sol = solveLinearSystem(ATA, ATb) ?: return null
      coef = sol
      for (i in samples.indices) {
        val phi = phis[i]
        var pred = 0.0
        for (k in 0 until numParams) pred += coef[k] * phi[k]
        val err = abs(samples[i].value - pred)
        weights[i] = if (err <= huberDelta) 1.0 else huberDelta / err
      }
    }
    return coef
  }

  /** Pure curvature basis (zero linear u tilt so dewarp can NEVER introduce false skew). */
  private fun archBasis(s: BasisSample): DoubleArray {
    val u = s.u
    val u2 = u * u
    val u3 = u2 * u
    val v = s.v
    val v2 = v * v
    return doubleArrayOf(u2, u3, u2 * v, u3 * v, u2 * v2)
  }

  /**
   * Computes allowed vertical dewarp displacement cap and whether curvature is strong enough to activate.
   * Prevents flat/nearly-flat documents from ever being distorted.
   */
  internal fun evaluateDewarpDecision(
    measuredArchPx: Double,
    tracedLongLines: Int,
    varianceReductionRatio: Double,
    imgHeight: Int,
    strongDewarp: Boolean,
  ): Pair<Boolean, Double> {
    val minLines = if (strongDewarp) 4 else 6
    val minArchPx = if (strongDewarp) 5.0 else 10.0
    val maxResidualRatio = if (strongDewarp) 0.80 else 0.65
    val maxAllowedDy =
      if (strongDewarp) min(64.0, imgHeight * 0.045) else min(28.0, imgHeight * 0.022)

    val shouldApply =
      tracedLongLines >= minLines &&
        measuredArchPx >= minArchPx &&
        varianceReductionRatio <= maxResidualRatio
    return shouldApply to maxAllowedDy
  }

  private fun straightenTextLines(
    source: Bitmap,
    autoStraighten: Boolean,
    perspectiveApplied: Boolean,
    strongDewarp: Boolean,
    manualDeg: Float,
    manualArch: Float,
    manualTiltTop: Float,
  ): Triple<Bitmap, Float, Int> {
    val w = source.width
    val h = source.height
    if (w < 180 || h < 180) return Triple(source, 0f, 0)

    var appliedDeskew = 0f
    var appliedDewarpPx = 0
    var archCoef = DoubleArray(5)
    var dxLeftCoef: DoubleArray? = null
    var dxRightCoef: DoubleArray? = null
    var marginSpanMinX = w * 0.12
    var marginSpanMaxX = w * 0.88
    var maxDyLimit = if (strongDewarp) min(64.0, h * 0.045) else min(28.0, h * 0.022)

    if (autoStraighten) {
      val sc = min(1.0, 760.0 / w)
      val dw = max(240, (w * sc).roundToInt())
      val dh = max(240, (h * sc).roundToInt())
      val invScX = w.toDouble() / dw
      val invScY = h.toDouble() / dh

      val tmpBmp = Bitmap.createScaledBitmap(source, dw, dh, true)
      val px = IntArray(dw * dh)
      tmpBmp.getPixels(px, 0, dw, 0, 0, dw, dh)
      if (tmpBmp !== source) tmpBmp.recycle()

      val xPad = (dw * 0.03).roundToInt()
      val yPad = (dh * 0.025).roundToInt()
      val bin = ByteArray(dw * dh)
      for (y in yPad until dh - yPad) {
        val row = y * dw
        for (x in xPad until dw - xPad) {
          val c = px[row + x]
          val luma = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
          if (luma < 188.0) bin[row + x] = 1
        }
      }

      // Horizontal RLSA bridges inter-character & inter-word gaps (<= 2.4% width)
      val maxGap = max(8, (dw * 0.024).roundToInt())
      val rlsa = bin.copyOf()
      for (y in yPad until dh - yPad) {
        val row = y * dw
        var lastOne = -1
        for (x in xPad until dw - xPad) {
          if (bin[row + x].toInt() == 1) {
            if (lastOne >= 0 && x - lastOne <= maxGap) {
              for (k in lastOne + 1 until x) rlsa[row + k] = 1
            }
            lastOne = x
          }
        }
      }
      // Bridge 1px vertical gaps inside Vietnamese diacritics without merging lines
      val rlsa2 = rlsa.copyOf()
      for (y in yPad + 1 until dh - yPad - 1) {
        val row = y * dw
        for (x in xPad until dw - xPad) {
          if (rlsa[row + x].toInt() == 0 && rlsa[row - dw + x].toInt() == 1 && rlsa[row + dw + x].toInt() == 1) {
            rlsa2[row + x] = 1
          }
        }
      }

      val visited = ByteArray(dw * dh)
      val queue = IntArray(dw * dh)
      val minLineW = (dw * 0.24).roundToInt()
      val minCurveLineW = (dw * 0.34).roundToInt()
      val maxMedThick = max(8, (dh * 0.024).roundToInt())
      val maxBboxH = (dh * 0.065).roundToInt()

      val colMinY = IntArray(dw)
      val colMaxY = IntArray(dw)
      val lineAnglesDeg = ArrayList<Double>(64)
      val lineArchAmplitudes = ArrayList<Double>(64)
      val archSamples = ArrayList<BasisSample>(1500)
      val bodyLeftPts = ArrayList<BasisSample>(100)
      val bodyRightPts = ArrayList<BasisSample>(100)
      var tracedCurveLines = 0

      for (y in yPad until dh - yPad) {
        val row = y * dw
        for (x in xPad until dw - xPad) {
          val start = row + x
          if (rlsa2[start].toInt() != 1 || visited[start].toInt() == 1) continue

          var qh = 0
          var qt = 0
          queue[qt++] = start
          visited[start] = 1
          var minX = x
          var maxX = x
          var minY = y
          var maxY = y

          while (qh < qt) {
            val cur = queue[qh++]
            val cy = cur / dw
            val cx = cur - cy * dw
            if (cx < minX) minX = cx
            if (cx > maxX) maxX = cx
            if (cy < minY) minY = cy
            if (cy > maxY) maxY = cy
            if (cx > 0 && rlsa2[cur - 1].toInt() == 1 && visited[cur - 1].toInt() == 0) {
              visited[cur - 1] = 1
              queue[qt++] = cur - 1
            }
            if (cx + 1 < dw && rlsa2[cur + 1].toInt() == 1 && visited[cur + 1].toInt() == 0) {
              visited[cur + 1] = 1
              queue[qt++] = cur + 1
            }
            if (cy > 0 && rlsa2[cur - dw].toInt() == 1 && visited[cur - dw].toInt() == 0) {
              visited[cur - dw] = 1
              queue[qt++] = cur - dw
            }
            if (cy + 1 < dh && rlsa2[cur + dw].toInt() == 1 && visited[cur + dw].toInt() == 0) {
              visited[cur + dw] = 1
              queue[qt++] = cur + dw
            }
          }

          val bw = maxX - minX + 1
          val bh = maxY - minY + 1
          if (bw < minLineW || bh < 3 || bh > maxBboxH) continue

          for (cx in minX..maxX) {
            colMinY[cx] = 32767
            colMaxY[cx] = -1
          }
          for (i in 0 until qt) {
            val cur = queue[i]
            val cy = cur / dw
            val cx = cur - cy * dw
            if (cy < colMinY[cx]) colMinY[cx] = cy
            if (cy > colMaxY[cx]) colMaxY[cx] = cy
          }

          val thicks = ArrayList<Int>(bw / 2 + 1)
          var cx = minX
          while (cx <= maxX) {
            if (colMaxY[cx] >= colMinY[cx]) thicks.add(colMaxY[cx] - colMinY[cx] + 1)
            cx += 2
          }
          if (thicks.size < 12) continue
          thicks.sort()
          val medThick = thicks[thicks.size ushr 1]
          if (medThick < 2 || medThick > maxMedThick) continue

          val rawXs = ArrayList<Int>(bw / 4 + 1)
          val rawYs = ArrayList<Double>(bw / 4 + 1)
          val maxColThick = max(medThick * 2.0, medThick + 5.0)
          cx = minX + 2
          while (cx <= maxX - 2) {
            val t = colMaxY[cx] - colMinY[cx] + 1
            if (t >= 2 && t <= maxColThick) {
              rawXs.add(cx)
              rawYs.add((colMinY[cx] + colMaxY[cx]) * 0.5)
            }
            cx += 4
          }
          if (rawXs.size < 8) continue

          // 5-point moving median along ribbon
          val smYs = DoubleArray(rawYs.size)
          val win = DoubleArray(5)
          for (i in rawYs.indices) {
            val a = max(0, i - 2)
            val b = min(rawYs.lastIndex, i + 2)
            var wc = 0
            for (k in a..b) win[wc++] = rawYs[k]
            win.sort(0, wc)
            smYs[i] = win[wc ushr 1]
          }

          // Fit linear trend y = intercept + slope * x to separate line tilt from pure curvature
          var sumX = 0.0
          var sumY = 0.0
          for (i in rawXs.indices) {
            sumX += rawXs[i]
            sumY += smYs[i]
          }
          val meanX = sumX / rawXs.size
          val meanY = sumY / rawXs.size
          var sxx = 0.0
          var sxy = 0.0
          for (i in rawXs.indices) {
            val dx = rawXs[i] - meanX
            sxx += dx * dx
            sxy += dx * (smYs[i] - meanY)
          }
          if (sxx < 1.0) continue
          val slope = sxy / sxx
          val angleDeg = atan2(slope * invScY, invScX) * 180.0 / PI

          // Ignore diagonal lines, creases, and slanted shadows (> 8°)
          if (abs(angleDeg) > 8.0) continue
          lineAnglesDeg.add(angleDeg)

          // Measure pure detrended curvature only on long horizontal text lines (>= 34% width)
          if (bw >= minCurveLineW) {
            val vNorm = meanY / dh - 0.5
            val lineWeight = min(2.5, bw.toDouble() / (dw * 0.55))
            var minRes = Double.POSITIVE_INFINITY
            var maxRes = Double.NEGATIVE_INFINITY
            val detrended = DoubleArray(rawXs.size)
            for (i in rawXs.indices) {
              val linearY = meanY + slope * (rawXs[i] - meanX)
              val resFullPx = (smYs[i] - linearY) * invScY
              detrended[i] = resFullPx
              if (resFullPx < minRes) minRes = resFullPx
              if (resFullPx > maxRes) maxRes = resFullPx
            }
            val archSpanPx = maxRes - minRes
            if (archSpanPx <= h * 0.06) {
              lineArchAmplitudes.add(archSpanPx)
              for (i in rawXs.indices) {
                val uNorm = rawXs[i].toDouble() / dw - 0.5
                archSamples.add(BasisSample(u = uNorm, v = vNorm, value = detrended[i], w = lineWeight))
              }
              tracedCurveLines++
            }
          }

          if (strongDewarp && bw >= dw * 0.55) {
            val vNorm = meanY / dh - 0.5
            bodyLeftPts.add(BasisSample(u = 0.0, v = vNorm, value = minX * invScX, w = 1.0))
            bodyRightPts.add(BasisSample(u = 0.0, v = vNorm, value = maxX * invScX, w = 1.0))
          }
        }
      }

      // 1. Safe Deskew: STRICTLY SKIPPED after PerspectiveTransform; <= 3.0° median text-line otherwise
      appliedDeskew =
        computeSafeMedianDeskewDeg(
          lineAnglesDeg = lineAnglesDeg,
          perspectiveApplied = perspectiveApplied,
          maxAutoDeg = 3.0,
        )

      // 2. Thresholded Pure-Curvature Dewarp: ONLY active when user explicitly enables
      // "Làm phẳng mạnh" (strongDewarp = true) for curved book spines. In default flat-sheet
      // mode, pure 4-corner Homography + safe linear deskew keeps table borders 100% straight
      // and NEVER bows landscape tables into U/V-shaped waves after 90°/270° rotation!
      if (strongDewarp && lineArchAmplitudes.isNotEmpty() && archSamples.size >= 40) {
        lineArchAmplitudes.sort()
        val medianArchPx = lineArchAmplitudes[lineArchAmplitudes.size ushr 1]
        val sol = fitHuberBasis(archSamples, ::archBasis, 5, ridge = 2e-3, huberDelta = 3.0)
        if (sol != null) {
          var sqBefore = 0.0
          var sqAfter = 0.0
          for (s in archSamples) {
            val phi = archBasis(s)
            var pred = 0.0
            for (k in 0 until 5) pred += sol[k] * phi[k]
            sqBefore += s.value * s.value
            val err = s.value - pred
            sqAfter += err * err
          }
          val reductionRatio = if (sqBefore > 1e-6) sqAfter / sqBefore else 1.0
          val (shouldApply, allowedCap) =
            evaluateDewarpDecision(
              measuredArchPx = medianArchPx,
              tracedLongLines = tracedCurveLines,
              varianceReductionRatio = reductionRatio,
              imgHeight = h,
              strongDewarp = strongDewarp,
            )
          maxDyLimit = allowedCap
          if (shouldApply) {
            archCoef = sol
          }
        }
      }

      // 3. Gentle margin straightening ONLY when user opts into "Làm phẳng mạnh"
      if (strongDewarp) {
        fun fitMarginCurve(pts: List<BasisSample>): DoubleArray? {
          if (pts.size < 6) return null
          val vals = pts.map { it.value }.sorted()
          val med = vals[vals.size ushr 1]
          val tol = w * 0.04
          val inliers = pts.filter { abs(it.value - med) <= tol }
          if (inliers.size < 5) return null
          return fitHuberBasis(
            inliers,
            { s -> doubleArrayOf(1.0, s.v, s.v * s.v) },
            3,
            ridge = 2e-3,
            huberDelta = 4.0,
          )
        }

        dxLeftCoef = fitMarginCurve(bodyLeftPts)
        dxRightCoef = fitMarginCurve(bodyRightPts)
        dxLeftCoef?.let { marginSpanMinX = it[0] }
        dxRightCoef?.let { marginSpanMaxX = it[0] }
        if (marginSpanMaxX - marginSpanMinX < w * 0.40) {
          dxLeftCoef = null
          dxRightCoef = null
        }
      }
    }

    var maxAbsDy = 0.0
    for (v in doubleArrayOf(-0.45, 0.0, 0.45)) {
      for (u in doubleArrayOf(-0.46, 0.46)) {
        val phi = archBasis(BasisSample(u, v, 0.0))
        var dy = 0.0
        for (k in 0 until 5) dy += archCoef[k] * phi[k]
        if (abs(dy) > maxAbsDy) maxAbsDy = abs(dy)
      }
    }
    var maxAbsDx = 0.0
    for (v in doubleArrayOf(-0.45, 0.45)) {
      dxLeftCoef?.let { maxAbsDx = max(maxAbsDx, abs(it[1] * v + it[2] * v * v)) }
      dxRightCoef?.let { maxAbsDx = max(maxAbsDx, abs(it[1] * v + it[2] * v * v)) }
    }

    var working = source
    val manualSpan = abs(manualArch) + abs(manualTiltTop)
    val minAutoDyTrigger = if (strongDewarp) 3.0 else 5.0
    if (maxAbsDy >= minAutoDyTrigger || (strongDewarp && maxAbsDx >= 3.0) || manualSpan >= 0.5f) {
      val clampedPeakDy = min(maxAbsDy, maxDyLimit)
      if (maxAbsDy >= minAutoDyTrigger) {
        appliedDewarpPx = (clampedPeakDy * 2.0).roundToInt()
      }
      val sp = IntArray(w * h)
      working.getPixels(sp, 0, w, 0, 0, w, h)
      val dp = IntArray(w * h)
      val maxDy = max(maxDyLimit, abs(manualArch).toDouble() + abs(manualTiltTop).toDouble() + 4.0)
      val maxDx = min(24.0, w * 0.020)
      val mSpan = max(1.0, marginSpanMaxX - marginSpanMinX)
      val white = 0xFFFFFFFF.toInt()

      val uArr = FloatArray(w)
      val u2Arr = FloatArray(w)
      val u3Arr = FloatArray(w)
      val mAlpha = FloatArray(w)
      for (x in 0 until w) {
        val u = x.toFloat() / w - 0.5f
        uArr[x] = u
        u2Arr[x] = u * u
        u3Arr[x] = u * u * u
        mAlpha[x] = clampF(((x - marginSpanMinX) / mSpan).toFloat(), -0.25f, 1.25f)
      }

      for (y in 0 until h) {
        val v = y.toDouble() / h - 0.5
        val v2 = v * v
        // Linear u term ONLY from explicit manualTiltTop slider (never from auto dewarp!)
        val c1 = (manualTiltTop * (-2.0 * v)).toFloat()
        val c2 = (archCoef[0] + archCoef[2] * v + archCoef[4] * v2 + manualArch * 4.0).toFloat()
        val c3 = (archCoef[1] + archCoef[3] * v).toFloat()

        val shiftL =
          dxLeftCoef?.let { clampD(it[1] * v + it[2] * v2, -maxDx, maxDx).toFloat() } ?: 0f
        val shiftR =
          dxRightCoef?.let { clampD(it[1] * v + it[2] * v2, -maxDx, maxDx).toFloat() } ?: 0f
        val useDx = strongDewarp && (abs(shiftL) > 0.5f || abs(shiftR) > 0.5f)
        val rowOut = y * w

        for (x in 0 until w) {
          val dy = clampF(c1 * uArr[x] + c2 * u2Arr[x] + c3 * u3Arr[x], -maxDy.toFloat(), maxDy.toFloat())
          val dx =
            if (useDx) {
              when {
                dxLeftCoef != null && dxRightCoef != null -> shiftL * (1f - mAlpha[x]) + shiftR * mAlpha[x]
                dxLeftCoef != null -> shiftL
                else -> shiftR
              }
            } else 0f

          val sx = x + dx
          val sy = y + dy
          if (sx < 0f || sy < 0f || sx >= w - 1 || sy >= h - 1) {
            dp[rowOut + x] = white
            continue
          }
          val x0 = sx.toInt()
          val y0 = sy.toInt()
          val fx = sx - x0
          val fy = sy - y0
          val i00 = y0 * w + x0
          val c00 = sp[i00]
          val c10 = sp[i00 + 1]
          val c01 = sp[i00 + w]
          val c11 = sp[i00 + w + 1]
          val w00 = (1f - fx) * (1f - fy)
          val w10 = fx * (1f - fy)
          val w01 = (1f - fx) * fy
          val w11 = fx * fy

          val r =
            (((c00 shr 16) and 0xFF) * w00 +
                ((c10 shr 16) and 0xFF) * w10 +
                ((c01 shr 16) and 0xFF) * w01 +
                ((c11 shr 16) and 0xFF) * w11)
              .toInt()
              .coerceIn(0, 255)
          val g =
            (((c00 shr 8) and 0xFF) * w00 +
                ((c10 shr 8) and 0xFF) * w10 +
                ((c01 shr 8) and 0xFF) * w01 +
                ((c11 shr 8) and 0xFF) * w11)
              .toInt()
              .coerceIn(0, 255)
          val b =
            ((c00 and 0xFF) * w00 +
                (c10 and 0xFF) * w10 +
                (c01 and 0xFF) * w01 +
                (c11 and 0xFF) * w11)
              .toInt()
              .coerceIn(0, 255)
          dp[rowOut + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
      }
      val warped = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      warped.setPixels(dp, 0, w, 0, 0, w, h)
      working = warped
    }

    // Apply validated safe auto-deskew (<= 3.0°, ONLY if no perspective warp) + explicit manual rotation
    val totalRotateDeg = -appliedDeskew + manualDeg
    if (abs(totalRotateDeg) >= 0.05f) {
      val rotBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(rotBmp)
      canvas.drawColor(Color.WHITE)
      val mat = Matrix().apply { postRotate(totalRotateDeg, w / 2f, h / 2f) }
      canvas.drawBitmap(working, mat, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
      if (working !== source) working.recycle()
      working = rotBmp
    }

    return Triple(working, appliedDeskew, appliedDewarpPx)
  }
}
