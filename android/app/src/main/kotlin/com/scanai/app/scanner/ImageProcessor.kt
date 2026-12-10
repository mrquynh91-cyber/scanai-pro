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
    sharpenTextEnabled: Boolean = true,
    skipAutoCrop: Boolean = false,
  ): ProcessedPageResult =
    withContext(Dispatchers.IO) {
      val bitmap = decodeSafeBitmap(originalPath, maxDim = 2400)
      try {
        val detected = if (skipAutoCrop) null else LichAmDocScannerEngine.detectPaperCornersCV(bitmap)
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
                sharpenText = sharpenTextEnabled,
                straightenLines = dewarpEnabled,
                strongDewarp = strongDewarpEnabled,
                maxOutDim = 1800,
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
    sharpenTextEnabled: Boolean = true,
    manualDeg: Float = 0f,
    manualArch: Float = 0f,
    manualTiltTop: Float = 0f,
  ): ProcessedPageResult =
    withContext(Dispatchers.IO) {
      val srcBitmap = decodeSafeBitmap(originalPath, maxDim = 2400)
      try {
        val rendered =
          LichAmDocScannerEngine.renderWarpedDocument(
            srcBitmap = srcBitmap,
            cornersNorm = corners,
            opts =
              ScanRenderOptions(
                filterMode = filterMode,
                removeShadow = removeShadowEnabled,
                sharpenText = sharpenTextEnabled,
                straightenLines = dewarpEnabled,
                strongDewarp = strongDewarpEnabled,
                manualDeg = manualDeg,
                manualArch = manualArch,
                manualTiltTop = manualTiltTop,
                maxOutDim = 1800,
              ),
          )
        var finalBmp = rendered.bitmap
        if (rotationDegrees % 360 != 0) {
          val mat = Matrix().apply { postRotate((rotationDegrees % 360).toFloat()) }
          val rotated = Bitmap.createBitmap(finalBmp, 0, 0, finalBmp.width, finalBmp.height, mat, true)
          if (rotated !== finalBmp) finalBmp.recycle()
          finalBmp = rotated
        }
        val outPath = saveBitmapToCache(context, finalBmp)
        finalBmp.recycle()

        ProcessedPageResult(
          processedPath = outPath,
          detectedCorners = corners,
          straightenSummary =
            buildStraightenSummary(
              autoCropped = LichAmDocScannerEngine.isPerspectiveCropApplied(corners),
              deskewDeg = rendered.deskewDeg,
              dewarpPx = rendered.dewarpPx,
              strongDewarp = strongDewarpEnabled,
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
  ): String {
    val parts = buildList {
      if (autoCropped) add("Tự bắt 4 góc giấy") else add("Giữ toàn khung ảnh gốc")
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
      bmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
    }
    return outFile.absolutePath
  }
}
