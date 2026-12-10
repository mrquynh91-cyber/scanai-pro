package com.scanai.app.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.scanai.app.data.model.ScanFilterMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class NormPoint(val x: Float, val y: Float)

data class PaperDetectionResult(
  val corners: List<NormPoint>, // [TL, TR, BR, BL] normalized 0..1
  val confidence: Float,
  val areaRatio: Float,
)

data class ScanRenderOptions(
  val filterMode: ScanFilterMode = ScanFilterMode.COLOR_ENHANCED,
  val removeShadow: Boolean = true,
  val sharpenText: Boolean = true,
  val straightenLines: Boolean = true,
  val strongDewarp: Boolean = false,
  val manualDeg: Float = 0f,
  val manualArch: Float = 0f,
  val manualTiltTop: Float = 0f,
  val maxOutDim: Int = 1800,
)

data class ScanRenderOutput(
  val bitmap: Bitmap,
  val deskewDeg: Float,
  val dewarpPx: Int,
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

  private fun fitRobustLine(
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
    val weights = DoubleArray(pts.size) { 1.0 }
    var line = doubleArrayOf(0.0, 1.0, 0.0)
    repeat(5) {
      var wSum = 0.0
      var mx = 0.0
      var my = 0.0
      for (i in pts.indices) {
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
      for (i in pts.indices) {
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
      for (i in pts.indices) {
        val r = abs(a * pts[i][0] + b * pts[i][1] + c)
        weights[i] = if (r <= 1.8) 1.0 else 1.8 / r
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
    if (blobAreaRatio < 0.40f || blobAreaRatio > 0.97f) return false

    val pxPts = corners.map { doubleArrayOf(it.x.toDouble() * imgW, it.y.toDouble() * imgH) }
    val qAreaRatio = quadArea(pxPts) / (imgW.toDouble() * imgH.toDouble())
    if (qAreaRatio < 0.40 || qAreaRatio > 0.98) return false

    // If the paper already fills nearly the entire frame, keep full frame so edge text is never clipped.
    val maxCornerInset =
      (0 until 4).maxOf { i ->
        hypot(corners[i].x - DEFAULT_FULL_CORNERS[i].x, corners[i].y - DEFAULT_FULL_CORNERS[i].y)
      }
    if (qAreaRatio >= 0.93 && maxCornerInset <= 0.045f) return false

    val topW = hypot(pxPts[1][0] - pxPts[0][0], pxPts[1][1] - pxPts[0][1])
    val botW = hypot(pxPts[2][0] - pxPts[3][0], pxPts[2][1] - pxPts[3][1])
    val leftH = hypot(pxPts[3][0] - pxPts[0][0], pxPts[3][1] - pxPts[0][1])
    val rightH = hypot(pxPts[2][0] - pxPts[1][0], pxPts[2][1] - pxPts[1][1])

    if (min(topW, botW) < imgW * 0.30 || min(leftH, rightH) < imgH * 0.30) return false

    // Reject extreme trapezoid distortion (prevents warped cuts from partial shadows/creases)
    val widthSymmetry = min(topW, botW) / max(1.0, max(topW, botW))
    val heightSymmetry = min(leftH, rightH) / max(1.0, max(leftH, rightH))
    if (widthSymmetry < 0.65 || heightSymmetry < 0.65) return false

    // Check all 4 interior corner angles in pixel space (must be roughly rectangular: 62°..118°)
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
      if (angleDeg < 62.0 || angleDeg > 118.0) return false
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

    // 1. Estimate background median RGB from outer 5% frame
    val brR = ArrayList<Int>(w * h / 5)
    val brG = ArrayList<Int>(w * h / 5)
    val brB = ArrayList<Int>(w * h / 5)
    val bw = max(4, (w * 0.05f).roundToInt())
    val bh = max(4, (h * 0.05f).roundToInt())
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        if (x < bw || x >= w - bw || y < bh || y >= h - bh) {
          val c = px[row + x]
          brR.add((c shr 16) and 0xFF)
          brG.add((c shr 8) and 0xFF)
          brB.add(c and 0xFF)
        }
      }
    }
    fun medianOf(list: ArrayList<Int>): Int {
      if (list.isEmpty()) return 0
      list.sort()
      return list[list.size / 2]
    }
    val bgR = medianOf(brR)
    val bgG = medianOf(brG)
    val bgB = medianOf(brB)
    val bgLuma = 0.299 * bgR + 0.587 * bgG + 0.114 * bgB
    val bgSat = max(bgR, max(bgG, bgB)) - min(bgR, min(bgG, bgB))

    // 2. Compute "Paperness" channel (0..255)
    val score = IntArray(w * h)
    for (p in 0 until w * h) {
      val c = px[p]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      val luma = 0.299 * r + 0.587 * g + 0.114 * b
      val sat = max(r, max(g, b)) - min(r, min(g, b))
      val dr = (r - bgR).toDouble()
      val dg = (g - bgG).toDouble()
      val db = (b - bgB).toDouble()
      val bgDist = sqrt(dr * dr + dg * dg + db * db)
      val satBonus = if (bgSat > 32) (255 - sat) * 0.42 else (255 - sat) * 0.22
      val distBonus = min(255.0, bgDist * 1.15) * if (bgSat > 28 || bgLuma < 170) 0.52 else 0.35
      val v = (luma * 0.48 + satBonus + distBonus - 58.0).toInt()
      score[p] = clampI(v, 0, 255)
    }

    // 3. Otsu + Large Morphological Close + Interior Hole Fill (erases inner tables, text, stamps & creases)
    val th = clampI(otsuThreshold(score), 72, 215)
    var mask = ByteArray(w * h) { p -> if (score[p] >= th) 1 else 0 }
    val closeRad = clampI((min(w, h) * 0.036f).roundToInt(), 6, 12)
    mask = morphBinary(mask, w, h, closeRad, true)
    mask = morphBinary(mask, w, h, closeRad, false)
    mask = fillInteriorHoles(mask, w, h)
    mask = morphBinary(mask, w, h, 2, false)
    mask = morphBinary(mask, w, h, 2, true)

    // 4. Connected components: pick largest paper blob near center
    val labels = IntArray(w * h)
    val queue = IntArray(w * h)
    var bestLabel = 0
    var bestScore = 0.0
    var bestArea = 0
    var nextLabel = 1

    for (y in 0 until h) {
      for (x in 0 until w) {
        val start = y * w + x
        if (mask[start].toInt() != 1 || labels[start] != 0) continue
        val lbl = nextLabel++
        var qh = 0
        var qt = 0
        queue[qt++] = start
        labels[start] = lbl
        var area = 0
        var sumX = 0.0
        var sumY = 0.0
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        while (qh < qt) {
          val cur = queue[qh++]
          val cy = cur / w
          val cx = cur - cy * w
          area++
          sumX += cx
          sumY += cy
          if (cx < minX) minX = cx
          if (cx > maxX) maxX = cx
          if (cy < minY) minY = cy
          if (cy > maxY) maxY = cy
          if (cx > 0 && mask[cur - 1].toInt() == 1 && labels[cur - 1] == 0) {
            labels[cur - 1] = lbl
            queue[qt++] = cur - 1
          }
          if (cx + 1 < w && mask[cur + 1].toInt() == 1 && labels[cur + 1] == 0) {
            labels[cur + 1] = lbl
            queue[qt++] = cur + 1
          }
          if (cy > 0 && mask[cur - w].toInt() == 1 && labels[cur - w] == 0) {
            labels[cur - w] = lbl
            queue[qt++] = cur - w
          }
          if (cy + 1 < h && mask[cur + w].toInt() == 1 && labels[cur + w] == 0) {
            labels[cur + w] = lbl
            queue[qt++] = cur + w
          }
        }
        val areaRatio = area.toDouble() / (w * h)
        if (areaRatio < 0.40 || areaRatio > 0.97) continue
        val mx = sumX / area / w
        val my = sumY / area / h
        val centerDist = hypot(mx - 0.5, my - 0.5)
        val bboxFill = area.toDouble() / max(1, (maxX - minX + 1) * (maxY - minY + 1))
        if (bboxFill < 0.55) continue
        val compScore = areaRatio * (1.25 - centerDist) * bboxFill
        if (compScore > bestScore) {
          bestScore = compScore
          bestLabel = lbl
          bestArea = area
        }
      }
    }
    if (bestLabel == 0) return null

    // 5. Outer contour pixels
    val boundary = ArrayList<DoubleArray>(w * 4)
    for (y in 1 until h - 1) {
      val row = y * w
      for (x in 1 until w - 1) {
        val idx = row + x
        if (labels[idx] != bestLabel) continue
        if (
          labels[idx - 1] != bestLabel ||
            labels[idx + 1] != bestLabel ||
            labels[idx - w] != bestLabel ||
            labels[idx + w] != bestLabel
        ) {
          boundary.add(doubleArrayOf(x.toDouble(), y.toDouble()))
        }
      }
    }
    for (x in 0 until w) {
      if (labels[x] == bestLabel) boundary.add(doubleArrayOf(x.toDouble(), 0.0))
      if (labels[(h - 1) * w + x] == bestLabel) boundary.add(doubleArrayOf(x.toDouble(), (h - 1).toDouble()))
    }
    for (y in 1 until h - 1) {
      if (labels[y * w] == bestLabel) boundary.add(doubleArrayOf(0.0, y.toDouble()))
      if (labels[y * w + (w - 1)] == bestLabel) boundary.add(doubleArrayOf((w - 1).toDouble(), y.toDouble()))
    }
    if (boundary.size < 30) return null

    // 6. Convex hull -> Max-area 4-corner quad
    val hull = convexHull(boundary)
    val initQuad = maxAreaQuadFromHull(hull) ?: return null
    val qArea = quadArea(initQuad)
    val rectangularity = bestArea.toDouble() / max(1.0, qArea)
    if (rectangularity < 0.68 || rectangularity > 1.25) return null

    // 7. Robust 4-Edge IRLS Line Fitting + Exact Intersection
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

    val lines =
      Array(4) { s -> fitRobustLine(sideBuckets[s], initQuad[s], initQuad[(s + 1) % 4]) }
    val refined =
      listOf(
        intersectLines(lines[3], lines[0]),
        intersectLines(lines[0], lines[1]),
        intersectLines(lines[1], lines[2]),
        intersectLines(lines[2], lines[3]),
      )

    var finalPx = initQuad
    if (
      refined.all { p ->
        p != null &&
          p[0].isFinite() &&
          p[1].isFinite() &&
          p[0] >= -w * 0.05 &&
          p[0] <= w * 1.05 &&
          p[1] >= -h * 0.05 &&
          p[1] <= h * 1.05
      }
    ) {
      val nonNullRefined = refined.map { it!! }
      val rArea = quadArea(nonNullRefined)
      if (rArea > qArea * 0.8 && rArea < qArea * 1.25) {
        finalPx = orderCornersTLTRBRBL(nonNullRefined)
      }
    }

    // 8. Convert to normalized [0..1] with border-safe gentle trim (never clip text near frame edges!)
    val rawNorm =
      finalPx.map { p ->
        val nx = clampF((p[0] / w).toFloat(), 0f, 1f)
        val ny = clampF((p[1] / h).toFloat(), 0f, 1f)
        NormPoint(
          if (nx <= 0.025f) 0f else if (nx >= 0.975f) 1f else nx,
          if (ny <= 0.025f) 0f else if (ny >= 0.975f) 1f else ny,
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

    val areaRatio = (bestArea.toDouble() / (w * h)).toFloat()
    if (!isSafeAutoCropQuad(trimmed, w, h, areaRatio)) {
      return null
    }
    val contrastSignal = clampF(((bgSat * 0.5 + abs(220.0 - bgLuma) * 0.6) / 100.0).toFloat(), 0.35f, 1.0f)
    val confidence = clampF((rectangularity * 0.65 + contrastSignal * 0.35).toFloat(), 0f, 1f)

    return PaperDetectionResult(corners = trimmed, confidence = confidence, areaRatio = areaRatio)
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

  private class IlluminationMap(
    val gw: Int,
    val gh: Int,
    val r: FloatArray,
    val g: FloatArray,
    val b: FloatArray,
  )

  private fun buildIlluminationMap(pixels: IntArray, w: Int, h: Int): IlluminationMap {
    // Tighter grid (~220 cells on long side) tracks sharp paper fold creases (15–35px wide)
    // while still easily bridging 2–6px text strokes so ink never bleaches out.
    val step = max(4, (max(w, h) / 220f).roundToInt())
    val gw = max(16, (w + step - 1) / step)
    val gh = max(16, (h + step - 1) / step)
    val bgR = FloatArray(gw * gh)
    val bgG = FloatArray(gw * gh)
    val bgB = FloatArray(gw * gh)

    for (gy in 0 until gh) {
      val y0 = gy * step
      val y1 = min(h, y0 + step)
      for (gx in 0 until gw) {
        val x0 = gx * step
        val x1 = min(w, x0 + step)
        var mr = 0
        var mg = 0
        var mb = 0
        var y = y0
        while (y < y1) {
          val row = y * w
          var x = x0
          while (x < x1) {
            val c = pixels[row + x]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (r > mr) mr = r
            if (g > mg) mg = g
            if (b > mb) mb = b
            x += 2
          }
          y += 2
        }
        val gi = gy * gw + gx
        bgR[gi] = mr.toFloat()
        bgG[gi] = mg.toFloat()
        bgB[gi] = mb.toFloat()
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

    // Dual-scale OPPO crease-erasing illumination map:
    // - Fine scale (dilate 2 + blur 2) tracks sharp paper fold shadows & creases cleanly
    // - Macro scale (dilate 4 + blur 5) prevents hollowing out thick headers/stamps
    // Blending heavily toward fine scale (78% fine + 22% macro) wipes 100% of gray crease smudges!
    fun dualScaleBg(src: FloatArray): FloatArray {
      val fine = blur1D(dilate1D(src, 2), 2)
      val macro = blur1D(blur1D(dilate1D(src, 4), 4), 3)
      return FloatArray(gw * gh) { i -> fine[i] * 0.78f + macro[i] * 0.22f }
    }

    return IlluminationMap(gw, gh, dualScaleBg(bgR), dualScaleBg(bgG), dualScaleBg(bgB))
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

    var outW = max(240, max(topW, botW).roundToInt())
    var outH = max(240, max(leftH, rightH).roundToInt())
    val scale = min(1.0, opts.maxOutDim.toDouble() / max(outW, outH))
    outW = max(200, (outW * scale).roundToInt())
    outH = max(200, (outH * scale).roundToInt())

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

    // Pass 1: Perspective Homography Warp with Bilinear Interpolation
    for (y in 0 until outH) {
      val h1y = H[1] * y + H[2]
      val h4y = H[4] * y + H[5]
      val h7y = H[7] * y + H[8]
      val rowOff = y * outW
      for (x in 0 until outW) {
        val denom = H[6] * x + h7y
        val sx = (H[0] * x + h1y) / denom
        val sy = (H[3] * x + h4y) / denom
        if (sx < 0.0 || sy < 0.0 || sx >= sw - 1 || sy >= sh - 1) {
          dPixels[rowOff + x] = white
          continue
        }
        val x0 = sx.toInt()
        val y0 = sy.toInt()
        val fx = (sx - x0).toFloat()
        val fy = (sy - y0).toFloat()
        val i00 = y0 * sw + x0
        val c00 = sPixels[i00]
        val c10 = sPixels[i00 + 1]
        val c01 = sPixels[i00 + sw]
        val c11 = sPixels[i00 + sw + 1]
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
        dPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }

    // Pass 2: OPPO-style Local Illumination Normalization ("Xóa bóng" + color-cast removal)
    val shouldNormalize = opts.removeShadow && opts.filterMode != ScanFilterMode.ORIGINAL
    if (shouldNormalize) {
      val illum = buildIlluminationMap(dPixels, outW, outH)
      val gw = illum.gw
      val gh = illum.gh
      val iR = illum.r
      val iG = illum.g
      val iB = illum.b
      val sxScale = (gw - 1).toFloat() / max(1, outW - 1)
      val syScale = (gh - 1).toFloat() / max(1, outH - 1)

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
          val c00 = r0 + gx0
          val c10 = r0 + gx1
          val c01 = r1 + gx0
          val c11 = r1 + gx1

          val br = max(45f, iR[c00] * w00 + iR[c10] * w10 + iR[c01] * w01 + iR[c11] * w11)
          val bg = max(45f, iG[c00] * w00 + iG[c10] * w10 + iG[c01] * w01 + iG[c11] * w11)
          val bb = max(45f, iB[c00] * w00 + iB[c10] * w10 + iB[c01] * w01 + iB[c11] * w11)

          val c = dPixels[rowOff + x]
          val nr = clampI((((c shr 16) and 0xFF) / br * 255f).toInt(), 0, 255)
          val ng = clampI((((c shr 8) and 0xFF) / bg * 255f).toInt(), 0, 255)
          val nb = clampI(((c and 0xFF) / bb * 255f).toInt(), 0, 255)
          dPixels[rowOff + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
      }
    }

    // Pass 3: Fast 3x3 Unsharp Mask ("Tăng cường văn bản") on Luminance for laser-crisp Vietnamese accents
    if (opts.sharpenText && opts.filterMode != ScanFilterMode.ORIGINAL) {
      val lumaBuf = FloatArray(outW * outH) { p ->
        val c = dPixels[p]
        0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
      }
      val amt = if (opts.filterMode == ScanFilterMode.BLACK_AND_WHITE) 0.85f else 0.62f
      for (y in 1 until outH - 1) {
        val row = y * outW
        for (x in 1 until outW - 1) {
          val p = row + x
          val center = lumaBuf[p]
          val avg =
            (lumaBuf[p - outW - 1] +
              lumaBuf[p - outW] +
              lumaBuf[p - outW + 1] +
              lumaBuf[p - 1] +
              center +
              lumaBuf[p + 1] +
              lumaBuf[p + outW - 1] +
              lumaBuf[p + outW] +
              lumaBuf[p + outW + 1]) / 9f
          val delta = (center - avg) * amt
          if (abs(delta) > 2.2f) {
            val c = dPixels[p]
            val nr = clampI((((c shr 16) and 0xFF) + delta).toInt(), 0, 255)
            val ng = clampI((((c shr 8) and 0xFF) + delta).toInt(), 0, 255)
            val nb = clampI(((c and 0xFF) + delta).toInt(), 0, 255)
            dPixels[p] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
          }
        }
      }
    }

    // Pass 4: OPPO Find X9 Pro Tone Curve (pure snow-white #FFFFFF background,
    // zero gray crease residue, razor-crisp black ink, vivid preserved red stamps & signatures)
    if (opts.filterMode != ScanFilterMode.ORIGINAL) {
      for (p in dPixels.indices) {
        dPixels[p] = applyOppoTonePixel(dPixels[p], opts.filterMode)
      }
    }

    var outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    outBmp.setPixels(dPixels, 0, outW, 0, 0, outW, outH)

    // Pass 5: Safe Deskew (skipped after PerspectiveTransform; <= 3° median text-line otherwise)
    //         & Thresholded Curvature Dewarping (conservative default + opt-in Strong Dewarp)
    var appliedDeskew = 0f
    var appliedDewarpPx = 0
    val perspectiveApplied = isPerspectiveCropApplied(corners)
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

    return ScanRenderOutput(bitmap = outBmp, deskewDeg = appliedDeskew, dewarpPx = appliedDewarpPx)
  }

  /**
   * OPPO Find X9 Pro pixel tone curve:
   * - Neutral light paper / crease shadows (luma >= 200, sat < 28) snap cleanly to pure #FFFFFF.
   * - Neutral text & table lines get crisp laser-black contrast with smooth anti-aliased edges.
   * - Colored stamps (red company seal) & blue pen signatures retain vivid color on pure white.
   */
  internal fun applyOppoTonePixel(argb: Int, mode: ScanFilterMode): Int {
    if (mode == ScanFilterMode.ORIGINAL) return argb
    var r = ((argb shr 16) and 0xFF).toFloat()
    var g = ((argb shr 8) and 0xFF).toFloat()
    var b = (argb and 0xFF).toFloat()
    val luma = 0.299f * r + 0.587f * g + 0.114f * b
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val sat = mx - mn

    when (mode) {
      ScanFilterMode.COLOR_ENHANCED -> {
        if (luma >= 202f && sat < 28f) {
          // Pure snow-white paper floor: eliminates residual gray paper creases 100%
          r = 255f
          g = 255f
          b = 255f
        } else if (luma >= 224f && sat < 42f) {
          // Faint tinted paper highlight near colored stamp -> crisp white
          r = 255f
          g = 255f
          b = 255f
        } else if (sat < 26f) {
          // Neutral black/gray text, table lines & dark handwritten signature -> deep crisp ink
          val t =
            when {
              luma <= 108f -> clampF(luma * 0.28f, 0f, 34f)
              else -> {
                val norm = (luma - 108f) / (202f - 108f) // 0..1
                // Smooth steep S-curve: darkens faint ink strokes while cleaning background halo
                val curved = norm * norm * (3f - 2f * norm)
                clampF(30f + curved * 225f, 0f, 255f)
              }
            }
          r = t
          g = t
          b = t
        } else {
          // Colored ink (red stamp, blue pen, color logo): deepen slightly & boost vividness
          val targetLuma =
            if (luma > 185f) clampF((luma - 185f) * 1.45f + 185f, 0f, 255f)
            else clampF(luma * 0.90f, 0f, 255f)
          val boost = 1.38f
          r = clampF(targetLuma + (r - luma) * boost, 0f, 255f)
          g = clampF(targetLuma + (g - luma) * boost, 0f, 255f)
          b = clampF(targetLuma + (b - luma) * boost, 0f, 255f)
        }
      }
      ScanFilterMode.BLACK_AND_WHITE -> {
        val v =
          when {
            luma >= 194f -> 255f
            luma <= 116f -> 10f
            else -> {
              val norm = (luma - 116f) / (194f - 116f)
              val curved = norm * norm * (3f - 2f * norm)
              clampF(10f + curved * 245f, 0f, 255f)
            }
          }
        r = v
        g = v
        b = v
      }
      ScanFilterMode.GRAYSCALE -> {
        val v = if (luma >= 210f) 255f else clampF((luma - 128f) * 1.42f + 128f, 0f, 255f)
        r = v
        g = v
        b = v
      }
      ScanFilterMode.INK_SAVER -> {
        val v = if (luma >= 198f) 255f else clampF(56f + (luma / 198f) * 190f, 52f, 255f)
        r = v
        g = v
        b = v
      }
      ScanFilterMode.ORIGINAL -> Unit
    }
    return (0xFF shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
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

      // 2. Thresholded Pure-Curvature Dewarp (zero linear tilt; skipped on flat documents)
      if (lineArchAmplitudes.isNotEmpty() && archSamples.size >= 40) {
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
