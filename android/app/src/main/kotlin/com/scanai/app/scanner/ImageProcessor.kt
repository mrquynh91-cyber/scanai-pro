package com.scanai.app.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.scanai.app.data.model.ScanFilterMode
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ProcessedPageResult(
  val processedPath: String,
  val detectedCorners: List<NormPoint>,
  val straightenSummary: String,
)

/**
 * Wrapper around [LichAmDocScannerEngine] (ported from Lịch Âm VN v3.4.1 — OPPO Find X9 Grade).
 */
object ImageProcessor {

  suspend fun saveUriToCache(context: Context, uri: Uri): String =
    withContext(Dispatchers.IO) {
      val scanDir = File(context.cacheDir, "scans").apply { mkdirs() }
      val outFile = File(scanDir, "orig_${UUID.randomUUID()}.jpg")
      context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
      } ?: error("Không thể đọc ảnh từ URI: $uri")
      outFile.absolutePath
    }

  /**
   * Auto-detects the 4 paper corners using Lịch Âm VN's Otsu + Convex Hull + IRLS 4-Line detector,
   * then runs Homography + Illumination Normalization + 3x3 Unsharp Mask + RLSA 2D Straightening.
   */
  suspend fun autoDetectAndProcessPage(
    context: Context,
    originalPath: String,
    filterMode: ScanFilterMode = ScanFilterMode.COLOR_ENHANCED,
    dewarpEnabled: Boolean = true,
    strongDewarpEnabled: Boolean = false,
    removeShadowEnabled: Boolean = true,
    removeFingersEnabled: Boolean = true,
    sharpenTextEnabled: Boolean = true,
    skipAutoCrop: Boolean = false,
  ): ProcessedPageResult =
    withContext(Dispatchers.IO) {
      val bitmap = decodeSafeBitmap(originalPath, maxDim = 4200)
      try {
        val detected =
          if (skipAutoCrop) null
          else
            OnnxDocCornerDetector.detectCorners(context, bitmap)
              ?: LichAmDocScannerEngine.detectPaperCornersCV(bitmap)
        val validDetected = detected?.takeIf { it.confidence >= 0.45f }
        val useAutoCrop = validDetected != null
        val corners = validDetected?.corners ?: LichAmDocScannerEngine.DEFAULT_FULL_CORNERS
        val rendered =
          LichAmDocScannerEngine.renderWarpedDocument(
            srcBitmap = bitmap,
            cornersNorm = corners,
            opts =
              ScanRenderOptions(
                filterMode = filterMode,
                removeShadow = removeShadowEnabled,
                removeFingers = removeFingersEnabled,
                sharpenText = sharpenTextEnabled,
                straightenLines = dewarpEnabled,
                strongDewarp = strongDewarpEnabled,
                maxOutDim = 2800,
              ),
          )
        val outPath = saveBitmapToCache(context, rendered.bitmap)
        rendered.bitmap.recycle()

        val summary =
          buildStraightenSummary(
            autoCropped = useAutoCrop || skipAutoCrop,
            deskewDeg = rendered.deskewDeg,
            dewarpPx = rendered.dewarpPx,
            strongDewarp = strongDewarpEnabled,
            fingersRemoved = rendered.fingersRemoved,
          )
        ProcessedPageResult(
          processedPath = outPath,
          detectedCorners = corners,
          straightenSummary = summary,
        )
      } finally {
        bitmap.recycle()
      }
    }

  /**
   * Batch-aware auto-detect & render for continuous multi-page scans (N >= 3 pages):
   * 1. Runs fast lightweight corner detection (maxDim = 640) on every page.
   * 2. Computes stationary-camera consensus via [LichAmDocScannerEngine.computeBatchConsensusCorners].
   * 3. For any outlier page whose single-frame detector collapsed inward or missed, verifies the
   *    consensus quad directly on that page's pixels via [LichAmDocScannerEngine.verifyQuadHasWhitePaper]
   *    before rendering at full resolution (peak memory stays 1 full-res Bitmap at a time).
   */
  suspend fun autoDetectAndProcessBatch(
    context: Context,
    originalPaths: List<String>,
    filterMode: ScanFilterMode = ScanFilterMode.BLACK_AND_WHITE,
    dewarpEnabled: Boolean = true,
    strongDewarpEnabled: Boolean = false,
    removeShadowEnabled: Boolean = true,
    removeFingersEnabled: Boolean = true,
    sharpenTextEnabled: Boolean = true,
    skipAutoCrop: Boolean = false,
  ): List<ProcessedPageResult> =
    withContext(Dispatchers.IO) {
      if (originalPaths.size < 3 || skipAutoCrop) {
        return@withContext originalPaths.map { path ->
          autoDetectAndProcessPage(
            context = context,
            originalPath = path,
            filterMode = filterMode,
            dewarpEnabled = dewarpEnabled,
            strongDewarpEnabled = strongDewarpEnabled,
            removeShadowEnabled = removeShadowEnabled,
            removeFingersEnabled = removeFingersEnabled,
            sharpenTextEnabled = sharpenTextEnabled,
            skipAutoCrop = skipAutoCrop,
          )
        }
      }

      // Pass 1: Fast 640px corner detection across all pages to detect fixed-camera consensus
      val aiDetectedFlags = BooleanArray(originalPaths.size)
      val candidates =
        originalPaths.mapIndexed { idx, path ->
          val smallBmp = decodeSafeBitmap(path, maxDim = 640)
          try {
            val aiDetected = OnnxDocCornerDetector.detectCorners(context, smallBmp)
            if (aiDetected != null && aiDetected.confidence >= 0.55f) {
              aiDetectedFlags[idx] = true
            }
            val detected = aiDetected ?: LichAmDocScannerEngine.detectPaperCornersCV(smallBmp)
            val valid = detected?.takeIf { it.confidence >= 0.45f }
            if (valid != null) {
              BatchCornerCandidate(
                corners = valid.corners,
                areaRatio = valid.areaRatio,
                confidence = valid.confidence,
                autoDetected = true,
              )
            } else {
              BatchCornerCandidate(
                corners = LichAmDocScannerEngine.DEFAULT_FULL_CORNERS,
                areaRatio = 1f,
                confidence = 0f,
                autoDetected = false,
              )
            }
          } finally {
            smallBmp.recycle()
          }
        }

      val consensusProposals = LichAmDocScannerEngine.computeBatchConsensusCorners(candidates)

      // Pass 2: Full-resolution render (1 Bitmap in memory at a time)
      originalPaths.mapIndexed { idx, path ->
        val bitmap = decodeSafeBitmap(path, maxDim = 4400)
        try {
          val cand = candidates[idx]
          val proposal = if (aiDetectedFlags[idx]) null else consensusProposals[idx]
          val rescued =
            proposal != null && LichAmDocScannerEngine.verifyQuadHasWhitePaper(bitmap, proposal)
          val finalCorners = if (rescued && proposal != null) proposal else cand.corners
          val useAutoCrop = rescued || cand.autoDetected
          val rendered =
            LichAmDocScannerEngine.renderWarpedDocument(
              srcBitmap = bitmap,
              cornersNorm = finalCorners,
              opts =
                ScanRenderOptions(
                  filterMode = filterMode,
                  removeShadow = removeShadowEnabled,
                  removeFingers = removeFingersEnabled,
                  sharpenText = sharpenTextEnabled,
                  straightenLines = dewarpEnabled,
                  strongDewarp = strongDewarpEnabled,
                  maxOutDim = 2800,
                ),
            )
          val outPath = saveBitmapToCache(context, rendered.bitmap)
          rendered.bitmap.recycle()

          val summary =
            buildStraightenSummary(
              autoCropped = useAutoCrop,
              deskewDeg = rendered.deskewDeg,
              dewarpPx = rendered.dewarpPx,
              strongDewarp = strongDewarpEnabled,
              batchStabilized = rescued,
              fingersRemoved = rendered.fingersRemoved,
            )
          ProcessedPageResult(
            processedPath = outPath,
            detectedCorners = finalCorners,
            straightenSummary = summary,
          )
        } finally {
          bitmap.recycle()
        }
      }
    }

  /**
   * Re-renders an existing scanned page with explicit 4 corners, rotation, filters, and manual sliders.
   */
  suspend fun processPage(
    context: Context,
    originalPath: String,
    corners: List<NormPoint> = LichAmDocScannerEngine.DEFAULT_FULL_CORNERS,
    filterMode: ScanFilterMode = ScanFilterMode.COLOR_ENHANCED,
    rotationDegrees: Int = 0,
    dewarpEnabled: Boolean = true,
    strongDewarpEnabled: Boolean = false,
    removeShadowEnabled: Boolean = true,
    removeFingersEnabled: Boolean = true,
    sharpenTextEnabled: Boolean = true,
    manualDeg: Float = 0f,
    manualArch: Float = 0f,
    manualTiltTop: Float = 0f,
  ): ProcessedPageResult =
    withContext(Dispatchers.IO) {
      val srcBitmap = decodeSafeBitmap(originalPath, maxDim = 4400)
      try {
        val rendered =
          LichAmDocScannerEngine.renderWarpedDocument(
            srcBitmap = srcBitmap,
            cornersNorm = corners,
            opts =
              ScanRenderOptions(
                filterMode = filterMode,
                removeShadow = removeShadowEnabled,
                removeFingers = removeFingersEnabled,
                sharpenText = sharpenTextEnabled,
                straightenLines = dewarpEnabled,
                strongDewarp = strongDewarpEnabled,
                manualDeg = manualDeg,
                manualArch = manualArch,
                manualTiltTop = manualTiltTop,
                rotationDegrees = rotationDegrees,
                maxOutDim = 2800,
              ),
          )
        val outPath = saveBitmapToCache(context, rendered.bitmap)
        rendered.bitmap.recycle()

        ProcessedPageResult(
          processedPath = outPath,
          detectedCorners = corners,
          straightenSummary =
            buildStraightenSummary(
              autoCropped = LichAmDocScannerEngine.isPerspectiveCropApplied(corners),
              deskewDeg = rendered.deskewDeg,
              dewarpPx = rendered.dewarpPx,
              strongDewarp = strongDewarpEnabled,
              fingersRemoved = rendered.fingersRemoved,
            ),
        )
      } finally {
        srcBitmap.recycle()
      }
    }

  private fun buildStraightenSummary(
    autoCropped: Boolean,
    deskewDeg: Float,
    dewarpPx: Int,
    strongDewarp: Boolean,
    batchStabilized: Boolean = false,
    fingersRemoved: Boolean = false,
  ): String {
    val parts = buildList {
      when {
        batchStabilized -> add("Tự bắt 4 góc giấy (khớp khung bộ)")
        autoCropped -> add("Tự bắt 4 góc giấy")
        else -> add("Giữ toàn khung ảnh gốc")
      }
      if (fingersRemoved) add("Đã xóa ngón tay")
      if (abs(deskewDeg) >= 0.4f) add("Chỉnh nghiêng nhẹ ${deskewDeg}°")
      if (dewarpPx >= 6) {
        add(if (strongDewarp) "Làm phẳng mạnh ${dewarpPx}px" else "Làm phẳng nhẹ ${dewarpPx}px")
      }
    }
    return parts.joinToString(" • ")
  }

  /** Decodes a preview bitmap with EXIF rotation applied so UI corner handles match CV coordinates. */
  fun decodeDisplayBitmap(path: String, maxDim: Int = 1400): Bitmap? =
    runCatching { decodeSafeBitmap(path, maxDim = maxDim) }.getOrNull()

  private fun decodeSafeBitmap(path: String, maxDim: Int): Bitmap {
    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    var bmp = BitmapFactory.decodeFile(path, opts) ?: error("Không thể giải mã ảnh: $path")

    // Apply EXIF orientation (critical for raw Oppo/Samsung camera captures!)
    val exifDeg =
      runCatching {
          when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
          }
        }
        .getOrDefault(0f)

    if (exifDeg != 0f) {
      val m = Matrix().apply { postRotate(exifDeg) }
      val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
      if (rotated !== bmp) bmp.recycle()
      bmp = rotated
    }

    if (bmp.width <= maxDim && bmp.height <= maxDim) return bmp
    val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height)
    val scaled =
      Bitmap.createScaledBitmap(
        bmp,
        (bmp.width * scale).roundToInt(),
        (bmp.height * scale).roundToInt(),
        true,
      )
    if (scaled !== bmp) bmp.recycle()
    return scaled
  }

  private fun saveBitmapToCache(context: Context, bmp: Bitmap): String {
    val scanDir = File(context.cacheDir, "scans").apply { mkdirs() }
    val outFile = File(scanDir, "proc_${UUID.randomUUID()}.jpg")
    FileOutputStream(outFile).use { out ->
      bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
    }
    return outFile.absolutePath
  }
}
