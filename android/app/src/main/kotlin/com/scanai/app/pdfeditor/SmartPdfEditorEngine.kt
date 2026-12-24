package com.scanai.app.pdfeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.scanai.app.export.PdfToolkit
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

enum class PdfTextColorPreset(val labelVi: String, val argb: Int) {
  BLACK("Đen", 0xFF000000.toInt()),
  SCAN_INK("Mực scan", 0xFF2B2B2B.toInt()),
  BLUE_PEN("Xanh bút bi", 0xFF1557B0.toInt()),
  RED_INK("Đỏ", 0xFFC62828.toInt()),
}

enum class PdfFontFamily(val labelVi: String) {
  SANS_CLASSIC("Arial"),
  SERIF("Times"),
  BE_VIETNAM("BeVN"),
  MONOSPACE("Mono"),
  ;

  fun next(): PdfFontFamily {
    val all = entries
    return all[(ordinal + 1) % all.size]
  }
}

data class DetectedWordBox(
  val text: String,
  val leftNorm: Float,
  val rightNorm: Float,
)

/**
 * Pixel-exact typography properties measured directly from the original PDF line bitmap before whiteout.
 */
data class SampledLineStyle(
  val fontFamily: PdfFontFamily,
  val fontSizeRatio: Float,
  val matchedScaleX: Float,
  val isBold: Boolean,
  val isItalic: Boolean = false,
  val textColorArgb: Int,
  val bgColorArgb: Int,
  val baselineOffsetNorm: Float?,
  val maxRightNorm: Float?,
  val inkRightNorm: Float? = null,
)

/**
 * An OCR-detected text line on a PDF page, stored in normalized page coordinates (0f..1f)
 * so preview touch mapping and PDF export coordinates match 100% identically at any zoom.
 */
data class DetectedTextLine(
  val id: String,
  val text: String,
  val leftNorm: Float,
  val topNorm: Float,
  val widthNorm: Float,
  val heightNorm: Float,
  val wordBoxes: List<DetectedWordBox> = emptyList(),
)

/**
 * A user edit overlay (replaced OCR text, freehand masked region, pure whiteout, or newly added text)
 * stored in normalized page coordinates (0f..1f) relative to the page dimensions.
 */
data class PdfTextOverlay(
  val id: String = UUID.randomUUID().toString(),
  val pageIndex: Int,
  val text: String,
  val originalText: String = "",
  val leftNorm: Float,
  val topNorm: Float,
  val widthNorm: Float,
  val heightNorm: Float,
  val fontSizeRatio: Float, // textSizePx / pageHeightPx
  val matchedScaleX: Float = 1f, // Horizontal width ratio matched to original PDF font (Arial/Calibri/Times)
  val isBold: Boolean = false,
  val isItalic: Boolean = false,
  val fontFamily: PdfFontFamily = PdfFontFamily.SANS_CLASSIC,
  val autoFitWidth: Boolean = true,
  val baselineOffsetNorm: Float? = null,
  val maxRightNorm: Float? = null,
  val inkRightNorm: Float? = null,
  val wordBoxes: List<DetectedWordBox> = emptyList(),
  val wasMoved: Boolean = false,
  val textColorArgb: Int = PdfTextColorPreset.SCAN_INK.argb,
  val sampledInkColorArgb: Int? = null,
  val fillBackground: Boolean = true,
  val bgColorArgb: Int = Color.WHITE,
  val isWhiteoutOnly: Boolean = false,
  val sourceOcrLineId: String? = null,
)

data class PdfEditorSession(
  val cachedPdfFile: File,
  val displayName: String,
  val pageCount: Int,
  val defaultFontFamily: PdfFontFamily = PdfFontFamily.SANS_CLASSIC,
)

data class RenderedPdfPage(
  val pageIndex: Int,
  val bitmap: Bitmap,
  val pdfWidthPts: Int,
  val pdfHeightPts: Int,
  val detectedLines: List<DetectedTextLine>,
)

data class PdfEditExportResult(
  val outputFile: File,
  val pageCount: Int,
  val totalEditsApplied: Int,
)

/**
 * Offline Smart PDF Editor Engine:
 * 1. High-resolution PDF page rendering via [PdfRenderer] (2.5x–3x print quality).
 * 2. Offline on-device OCR line detection via Google ML Kit Text Recognition.
 * 3. Smart Whiteout background color sampling from outer pixel ring (matches scanned gray paper).
 * 4. Exact coordinate math shared identically between zoomed Preview Canvas & [PdfDocument] vector export.
 */
object SmartPdfEditorEngine {

  private const val RENDER_SCALE = 2.75f
  private const val MAX_RENDER_DIM = 2250

  @Volatile private var cachedRegularTypeface: Typeface? = null
  @Volatile private var cachedBoldTypeface: Typeface? = null

  /**
   * Loads our bundled crisp Vietnamese print font (`Be Vietnam Pro`) from assets so diacritics
   * render identically and cleanly on both Preview Canvas and exported PDF (no system font bugs!).
   */
  fun ensureFontsLoaded(context: Context) {
    if (cachedRegularTypeface == null) {
      cachedRegularTypeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/BeVietnamPro-Regular.ttf") }
          .getOrNull()
    }
    if (cachedBoldTypeface == null) {
      cachedBoldTypeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/BeVietnamPro-Bold.ttf") }
          .getOrNull()
    }
  }

  private fun resolveTypeface(fontFamily: PdfFontFamily, isBold: Boolean, isItalic: Boolean = false): Typeface {
    val style =
      when {
        isBold && isItalic -> Typeface.BOLD_ITALIC
        isBold -> Typeface.BOLD
        isItalic -> Typeface.ITALIC
        else -> Typeface.NORMAL
      }
    return when (fontFamily) {
      PdfFontFamily.SANS_CLASSIC -> Typeface.create(Typeface.SANS_SERIF, style)
      PdfFontFamily.SERIF -> Typeface.create(Typeface.SERIF, style)
      PdfFontFamily.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, style)
      PdfFontFamily.BE_VIETNAM -> {
        val base =
          if (isBold) (cachedBoldTypeface ?: Typeface.DEFAULT_BOLD)
          else (cachedRegularTypeface ?: Typeface.SANS_SERIF)
        if (isItalic) Typeface.create(base, style) else base
      }
    }
  }

  /**
   * Scans raw PDF bytes (first ~1.5 MB) for embedded `/BaseFont /...` declarations to identify
   * whether the original PDF uses classic sans-serif (Arial/Calibri/Helvetica), serif (Times New Roman),
   * geometric (Be Vietnam), or monospace (Courier) — preserving original document typography automatically!
   */
  fun detectDominantPdfFontFamily(pdfFile: File): PdfFontFamily {
    return runCatching {
      val maxRead = min(pdfFile.length(), 1_500_000L).toInt()
      if (maxRead <= 0) return@runCatching PdfFontFamily.SANS_CLASSIC
      val bytes = ByteArray(maxRead)
      pdfFile.inputStream().use { input ->
        var off = 0
        while (off < maxRead) {
          val n = input.read(bytes, off, maxRead - off)
          if (n <= 0) break
          off += n
        }
      }
      detectDominantPdfFontFamilyFromMetadata(String(bytes, Charsets.ISO_8859_1))
    }.getOrDefault(PdfFontFamily.SANS_CLASSIC)
  }

  internal fun detectDominantPdfFontFamilyFromMetadata(rawLatin1Text: String): PdfFontFamily {
    val regex = Regex("/BaseFont\\s*/(?:[A-Z]{6}\\+)?([A-Za-z0-9_,\\-]+)")
    var serifVotes = 0
    var sansVotes = 0
    var monoVotes = 0
    var beVnVotes = 0
    for (m in regex.findAll(rawLatin1Text)) {
      val name = m.groupValues[1].lowercase()
      when {
        name.contains("times") ||
          (name.contains("serif") && !name.contains("sans")) ||
          name.contains("georgia") ||
          name.contains("cambria") ||
          name.contains("garamond") ||
          name.contains("palatino") ||
          name.contains("minion") ||
          name.contains("cmr") ||
          name.contains("cmti") ||
          name.contains("cmbx") ||
          name.contains("cmsl") ||
          name.contains("vnr") ||
          name.contains("vnti") ||
          name.contains("vnbx") ||
          name.contains("vnsl") ||
          name.contains("lmroman") ||
          name.contains("computer") ||
          name.contains("nimbusrom") ||
          name.contains("charter") ||
          name.contains("utopia") ||
          name.contains("roman") ||
          name.contains("century") ||
          name.contains("book") -> serifVotes++
        name.contains("courier") || name.contains("consolas") || name.contains("mono") -> monoVotes++
        name.contains("bevietnam") || name.contains("montserrat") || name.contains("quicksand") -> beVnVotes++
        name.contains("arial") ||
          name.contains("helvetica") ||
          name.contains("calibri") ||
          name.contains("tahoma") ||
          name.contains("roboto") ||
          name.contains("segoe") ||
          name.contains("verdana") ||
          name.contains("sans") ||
          name.contains("inter") -> sansVotes++
      }
    }
    val maxVotes = max(max(serifVotes, sansVotes), max(monoVotes, beVnVotes))
    if (maxVotes == 0) return PdfFontFamily.SANS_CLASSIC
    return when (maxVotes) {
      sansVotes -> PdfFontFamily.SANS_CLASSIC
      serifVotes -> PdfFontFamily.SERIF
      beVnVotes -> PdfFontFamily.BE_VIETNAM
      else -> PdfFontFamily.MONOSPACE
    }
  }

  suspend fun openPdfSession(context: Context, uri: Uri): PdfEditorSession =
    withContext(Dispatchers.IO) {
      val dir = File(context.cacheDir, "pdf_editor").apply { mkdirs() }
      val displayName = PdfToolkit.getUriDisplayName(context, uri)
      val cached = File(dir, "edit_${System.currentTimeMillis()}.pdf")
      context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(cached).use { output -> input.copyTo(output) }
      } ?: error("Không thể đọc file PDF đã chọn.")

      val count =
        ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
          PdfRenderer(pfd).use { it.pageCount }
        }
      if (count <= 0) error("File PDF không có trang nào hợp lệ.")

      val dominantFont = detectDominantPdfFontFamily(cached)
      PdfEditorSession(
        cachedPdfFile = cached,
        displayName = displayName,
        pageCount = count,
        defaultFontFamily = dominantFont,
      )
    }

  suspend fun openPdfSessionFromFile(file: File): PdfEditorSession =
    withContext(Dispatchers.IO) {
      if (!file.exists() || file.length() <= 0L) error("File PDF không tồn tại.")
      val count =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
          PdfRenderer(pfd).use { it.pageCount }
        }
      if (count <= 0) error("File PDF không có trang nào hợp lệ.")
      val dominantFont = detectDominantPdfFontFamily(file)
      PdfEditorSession(
        cachedPdfFile = file,
        displayName = file.name,
        pageCount = count,
        defaultFontFamily = dominantFont,
      )
    }

  /**
   * Renders a single page at 2.5x–3x high resolution and runs offline ML Kit OCR to extract
   * every text line with normalized 0..1 bounding boxes.
   */
  suspend fun renderAndAnalyzePage(
    pdfFile: File,
    pageIndex: Int,
  ): RenderedPdfPage =
    withContext(Dispatchers.IO) {
      val (bmp, pdfW, pdfH) = renderPageBitmap(pdfFile, pageIndex)
      val lines = detectTextLinesOffline(bmp)
      RenderedPdfPage(
        pageIndex = pageIndex,
        bitmap = bmp,
        pdfWidthPts = pdfW,
        pdfHeightPts = pdfH,
        detectedLines = lines,
      )
    }

  private fun renderPageBitmap(pdfFile: File, pageIndex: Int): Triple<Bitmap, Int, Int> {
    return ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
      PdfRenderer(pfd).use { renderer ->
        val safeIdx = pageIndex.coerceIn(0, max(0, renderer.pageCount - 1))
        renderer.openPage(safeIdx).use { page ->
          val pdfW = max(1, page.width)
          val pdfH = max(1, page.height)
          val desiredW = (pdfW * RENDER_SCALE).roundToInt()
          val desiredH = (pdfH * RENDER_SCALE).roundToInt()
          val capScale = min(1f, MAX_RENDER_DIM.toFloat() / max(desiredW, desiredH))
          val bmpW = max(480, (desiredW * capScale).roundToInt())
          val bmpH = max(480, (desiredH * capScale).roundToInt())

          val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
          val canvas = Canvas(bmp)
          canvas.drawColor(Color.WHITE)
          page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
          Triple(bmp, pdfW, pdfH)
        }
      }
    }
  }

  private suspend fun detectTextLinesOffline(bitmap: Bitmap): List<DetectedTextLine> {
    var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
    return try {
      val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
      recognizer = client
      val visionText =
        suspendCancellableCoroutine { cont ->
          client
            .process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
            .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
        }
      val w = bitmap.width.toFloat().coerceAtLeast(1f)
      val h = bitmap.height.toFloat().coerceAtLeast(1f)
      val lines = ArrayList<DetectedTextLine>()
      for (block in visionText.textBlocks) {
        for (line in block.lines) {
          val box = line.boundingBox ?: continue
          val left = (box.left / w).coerceIn(0f, 0.995f)
          val top = (box.top / h).coerceIn(0f, 0.995f)
          val right = (box.right / w).coerceIn(left + 0.005f, 1f)
          val bottom = (box.bottom / h).coerceIn(top + 0.004f, 1f)
          val widthNorm = right - left
          val heightNorm = bottom - top
          if (widthNorm < 0.006f || heightNorm < 0.004f) continue
          val wordBoxes =
            line.elements.mapNotNull { el ->
              val eb = el.boundingBox ?: return@mapNotNull null
              val elText = el.text.trim()
              if (elText.isEmpty()) return@mapNotNull null
              val elL = (eb.left / w).coerceIn(0f, 0.995f)
              val elR = (eb.right / w).coerceIn(elL + 0.002f, 1f)
              DetectedWordBox(text = elText, leftNorm = elL, rightNorm = elR)
            }
          lines.add(
            DetectedTextLine(
              id = UUID.randomUUID().toString(),
              text = line.text.trim(),
              leftNorm = left,
              topNorm = top,
              widthNorm = widthNorm,
              heightNorm = heightNorm,
              wordBoxes = wordBoxes,
            )
          )
        }
      }
      lines
    } catch (_: Throwable) {
      // Never block opening a PDF if OCR fails; user can still use Freehand Box / Add Text
      emptyList()
    } finally {
      runCatching { recognizer?.close() }
    }
  }

  /**
   * Smart Whiteout background sampler: samples an outer pixel ring around [leftNorm, topNorm, widthNorm, heightNorm]
   * and picks the 75th-percentile brightest paper color so dark ink specks/table borders touching the box
   * are ignored, matching scanned off-white/gray paper seamlessly!
   */
  fun sampleSmartBackgroundColor(
    bitmap: Bitmap,
    leftNorm: Float,
    topNorm: Float,
    widthNorm: Float,
    heightNorm: Float,
  ): Int {
    val w = bitmap.width
    val h = bitmap.height
    if (w < 8 || h < 8) return Color.WHITE

    val x0 = (leftNorm * w).roundToInt().coerceIn(0, w - 1)
    val y0 = (topNorm * h).roundToInt().coerceIn(0, h - 1)
    val x1 = ((leftNorm + widthNorm) * w).roundToInt().coerceIn(x0 + 1, w)
    val y1 = ((topNorm + heightNorm) * h).roundToInt().coerceIn(y0 + 1, h)

    val ring = max(3, min(10, ((y1 - y0) * 0.25f).roundToInt()))
    val rx0 = (x0 - ring).coerceAtLeast(0)
    val ry0 = (y0 - ring).coerceAtLeast(0)
    val rx1 = (x1 + ring).coerceAtMost(w - 1)
    val ry1 = (y1 + ring).coerceAtMost(h - 1)

    val samples = ArrayList<Int>(160)
    val stepX = max(1, (rx1 - rx0) / 30)
    val stepY = max(1, (ry1 - ry0) / 14)

    // Top & bottom outer border strips
    var x = rx0
    while (x <= rx1) {
      samples.add(bitmap.getPixel(x, ry0))
      if (y0 > 1) samples.add(bitmap.getPixel(x, (y0 - 2).coerceAtLeast(0)))
      samples.add(bitmap.getPixel(x, ry1))
      if (y1 < h - 2) samples.add(bitmap.getPixel(x, (y1 + 1).coerceAtMost(h - 1)))
      x += stepX
    }
    // Left & right outer border strips
    var y = ry0
    while (y <= ry1) {
      samples.add(bitmap.getPixel(rx0, y))
      samples.add(bitmap.getPixel(rx1, y))
      y += stepY
    }

    return computePaperColorFromRingSamples(samples)
  }

  /**
   * Pure-math paper color estimator from border ring ARGB samples (unit-testable on JVM!).
   * Selects the 75th percentile by luminance so stray dark ink / table lines are ignored.
   */
  internal fun computePaperColorFromRingSamples(argbSamples: List<Int>): Int {
    if (argbSamples.isEmpty()) return Color.WHITE
    val sortedByLuma =
      argbSamples.sortedBy { c ->
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        r * 299 + g * 587 + b * 114
      }
    val lo = ((sortedByLuma.size * 0.62).toInt()).coerceIn(0, sortedByLuma.lastIndex)
    val hi = ((sortedByLuma.size * 0.90).toInt()).coerceIn(lo, sortedByLuma.lastIndex)
    var sumR = 0
    var sumG = 0
    var sumB = 0
    var cnt = 0
    for (i in lo..hi) {
      val c = sortedByLuma[i]
      sumR += (c shr 16) and 0xFF
      sumG += (c shr 8) and 0xFF
      sumB += c and 0xFF
      cnt++
    }
    if (cnt == 0) return Color.WHITE
    return (0xFF shl 24) or ((sumR / cnt) shl 16) or ((sumG / cnt) shl 8) or (sumB / cnt)
  }

  /**
   * Pure-math ink color estimator from dark foreground pixels inside a text bounding box.
   * Selects the 18th–42nd percentile darkest ink pixels so anti-aliased gray fringes are ignored
   * while matching the true ink tone of the original PDF (e.g. charcoal #383838 or crisp #000000).
   */
  internal fun computeInkColorFromSamples(inkArgbSamples: List<Int>): Int {
    if (inkArgbSamples.isEmpty()) return PdfTextColorPreset.SCAN_INK.argb
    val sortedByLuma =
      inkArgbSamples.sortedBy { c ->
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        r * 299 + g * 587 + b * 114
      }
    val lo = ((sortedByLuma.size * 0.18).toInt()).coerceIn(0, sortedByLuma.lastIndex)
    val hi = ((sortedByLuma.size * 0.42).toInt()).coerceIn(lo, sortedByLuma.lastIndex)
    var sumR = 0
    var sumG = 0
    var sumB = 0
    var cnt = 0
    for (i in lo..hi) {
      val c = sortedByLuma[i]
      sumR += (c shr 16) and 0xFF
      sumG += (c shr 8) and 0xFF
      sumB += c and 0xFF
      cnt++
    }
    if (cnt == 0) return PdfTextColorPreset.SCAN_INK.argb
    return (0xFF shl 24) or ((sumR / cnt) shl 16) or ((sumG / cnt) shl 8) or (sumB / cnt)
  }

  /**
   * Measures the EXACT visual typography of an original OCR-detected text line directly from the
   * high-resolution page bitmap BEFORE whiteout covers it:
   * - Exact paper background color & exact original ink color
   * - Exact tight glyph ink height, width & vertical baseline position
   * - Auto-detected Bold vs Regular stroke thickness
   * - Pixel-matched `fontSizeRatio` and `matchedScaleX` via `Paint.getTextBounds(originalText)`
   * - Table cell right border (`maxRightNorm`) so editing to a slightly longer string keeps 100% of
   *   the original font size without shrinking unless it actually reaches the next column line!
   */
  fun sampleOriginalTextStyle(
    bitmap: Bitmap,
    line: DetectedTextLine,
    defaultFontFamily: PdfFontFamily = PdfFontFamily.SANS_CLASSIC,
  ): SampledLineStyle {
    val bgColor =
      sampleSmartBackgroundColor(bitmap, line.leftNorm, line.topNorm, line.widthNorm, line.heightNorm)
    val w = bitmap.width
    val h = bitmap.height
    val fallbackSizeRatio = estimateFontSizeRatio(line.heightNorm)
    if (w < 16 || h < 16 || line.text.isBlank()) {
      return SampledLineStyle(
        fontFamily = defaultFontFamily,
        fontSizeRatio = fallbackSizeRatio,
        matchedScaleX = 1f,
        isBold = false,
        textColorArgb = PdfTextColorPreset.SCAN_INK.argb,
        bgColorArgb = bgColor,
        baselineOffsetNorm = null,
        maxRightNorm = null,
      )
    }

    val bgR = (bgColor shr 16) and 0xFF
    val bgG = (bgColor shr 8) and 0xFF
    val bgB = bgColor and 0xFF
    val bgLuma = (bgR * 299 + bgG * 587 + bgB * 114) / 1000
    val inkLumaCutoff = (bgLuma - 34).coerceIn(30, 210)

    val x0 = (line.leftNorm * w).roundToInt().coerceIn(0, w - 1)
    val y0 = (line.topNorm * h).roundToInt().coerceIn(0, h - 1)
    val x1 = ((line.leftNorm + line.widthNorm) * w).roundToInt().coerceIn(x0 + 1, w)
    val y1 = ((line.topNorm + line.heightNorm) * h).roundToInt().coerceIn(y0 + 1, h)
    val bw = x1 - x0
    val bh = y1 - y0
    if (bw < 4 || bh < 4) {
      return SampledLineStyle(
        fontFamily = defaultFontFamily,
        fontSizeRatio = fallbackSizeRatio,
        matchedScaleX = 1f,
        isBold = false,
        textColorArgb = PdfTextColorPreset.SCAN_INK.argb,
        bgColorArgb = bgColor,
        baselineOffsetNorm = null,
        maxRightNorm = null,
      )
    }

    val pixels = IntArray(bw * bh)
    bitmap.getPixels(pixels, 0, bw, x0, y0, bw, bh)

    val inkSamples = ArrayList<Int>(bw * bh / 4)
    val rowInkCount = IntArray(bh)
    val colInkCount = IntArray(bw)
    val isInk = BooleanArray(bw * bh)

    for (ry in 0 until bh) {
      val rowOff = ry * bw
      for (rx in 0 until bw) {
        val c = pixels[rowOff + rx]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        val luma = (r * 299 + g * 587 + b * 114) / 1000
        if (luma <= inkLumaCutoff) {
          isInk[rowOff + rx] = true
          rowInkCount[ry]++
          colInkCount[rx]++
          inkSamples.add(c)
        }
      }
    }

    val sampledInkColor = computeInkColorFromSamples(inkSamples)

    // Tight vertical & horizontal ink bounds (ignore isolated 1px speckles or edge table border lines)
    val minRowInk = max(2, bw / 80)
    // Skip any full-width horizontal table border touching the extreme top/bottom row (> 80% dark)
    val maxRowInk = (bw * 0.80f).roundToInt().coerceAtLeast(minRowInk + 2)
    var inkTop = 0
    while (inkTop < bh && (rowInkCount[inkTop] < minRowInk || rowInkCount[inkTop] > maxRowInk)) inkTop++
    var inkBottom = bh - 1
    while (inkBottom > inkTop && (rowInkCount[inkBottom] < minRowInk || rowInkCount[inkBottom] > maxRowInk)) inkBottom--

    val maxColInk = (bh * 0.85f).roundToInt().coerceAtLeast(3)
    var inkLeft = 0
    while (inkLeft < bw && (colInkCount[inkLeft] < 1 || colInkCount[inkLeft] > maxColInk)) inkLeft++
    var inkRight = bw - 1
    while (inkRight > inkLeft && (colInkCount[inkRight] < 1 || colInkCount[inkRight] > maxColInk)) inkRight--

    val inkHeightPx = (inkBottom - inkTop + 1).toFloat()
    val inkWidthPx = (inkRight - inkLeft + 1).toFloat()

    // Detect Bold vs Regular via median horizontal ink stroke width across the middle 60% of glyph height
    var isBold = false
    if (inkHeightPx >= 11f && inkWidthPx >= 16f) {
      val runLengths = ArrayList<Int>(128)
      val scanY0 = (inkTop + inkHeightPx * 0.20f).roundToInt().coerceIn(0, bh - 1)
      val scanY1 = (inkTop + inkHeightPx * 0.80f).roundToInt().coerceIn(scanY0, bh - 1)
      for (ry in scanY0..scanY1) {
        val rowOff = ry * bw
        var run = 0
        for (rx in inkLeft..inkRight) {
          if (isInk[rowOff + rx]) {
            run++
          } else if (run > 0) {
            if (run <= inkHeightPx * 0.45f) runLengths.add(run)
            run = 0
          }
        }
        if (run in 1..(inkHeightPx * 0.45f).toInt()) runLengths.add(run)
      }
      if (runLengths.size >= 8) {
        runLengths.sort()
        val medianStroke = runLengths[runLengths.size / 2].toFloat()
        val strokeRatio = medianStroke / inkHeightPx
        isBold = strokeRatio >= 0.125f
      }
    }

    // Detect Italic forward slant (~11°–17°) by correlating upper-band vs lower-band ink positions
    val isItalic = detectItalicSlantFromInk(isInk, bw, bh, inkTop, inkBottom, inkLeft, inkRight)
    val inkRightNorm = ((x0 + inkRight + 1).toFloat() / w.toFloat()).coerceIn(line.leftNorm + 0.005f, 1f)

    // Match exact font size & horizontal width ratio against the actual original glyph ink pixels!
    var matchedSizeRatio = fallbackSizeRatio
    var matchedScaleX = 1f
    var baselineOffsetNorm: Float? = null

    if (inkHeightPx >= 6f && inkHeightPx <= bh * 1.15f) {
      val refSize = 100f
      val refPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
          typeface = resolveTypeface(defaultFontFamily, isBold, isItalic)
          textSize = refSize
          textScaleX = 1f
          if (defaultFontFamily == PdfFontFamily.BE_VIETNAM && isItalic) textSkewX = -0.22f
        }
      val refBounds = Rect()
      refPaint.getTextBounds(line.text, 0, line.text.length, refBounds)
      val refH = refBounds.height().toFloat()
      if (refH >= 12f) {
        val exactTextSizePx = (refSize * (inkHeightPx / refH)).coerceIn(bh * 0.62f, bh * 1.30f)
        matchedSizeRatio = (exactTextSizePx / h.toFloat()).coerceIn(0.007f, 0.11f)

        val measuredRefW = refPaint.measureText(line.text)
        val measuredAtSizeW = measuredRefW * (exactTextSizePx / refSize)
        if (measuredAtSizeW >= 12f && inkWidthPx >= 12f) {
          matchedScaleX = (inkWidthPx / measuredAtSizeW).coerceIn(0.86f, 1.16f)
        }

        // Exact baseline position so drawn glyphs align vertically 1:1 with original text!
        val baselineInBoxPx = inkTop - refBounds.top * (exactTextSizePx / refSize)
        baselineOffsetNorm = (baselineInBoxPx / h.toFloat())
      }
    }

    // Scan right from x1 to locate the table cell's right vertical border (so slightly longer edits
    // keep 100% of the original font size instead of shrinking inside the old tight OCR box!)
    val maxRightNorm = detectCellRightBorderNorm(bitmap, x1, y0 + inkTop, y0 + inkBottom, inkLumaCutoff)

    return SampledLineStyle(
      fontFamily = defaultFontFamily,
      fontSizeRatio = matchedSizeRatio,
      matchedScaleX = matchedScaleX,
      isBold = isBold,
      isItalic = isItalic,
      textColorArgb = sampledInkColor,
      bgColorArgb = bgColor,
      baselineOffsetNorm = baselineOffsetNorm,
      maxRightNorm = maxRightNorm,
      inkRightNorm = inkRightNorm,
    )
  }

  /**
   * Pure-JVM forward-slant detector for Italic vs Upright glyphs:
   * Correlates ink pixels in the upper glyph band against pixels [dy] rows lower across horizontal
   * shifts `dx`. Italic text slanted ~11°–17° right peaks sharply at `dx >= 1` (`dx/dy >= 0.12`),
   * whereas upright text peaks at `dx = 0`.
   */
  internal fun detectItalicSlantFromInk(
    isInk: BooleanArray,
    bw: Int,
    bh: Int,
    inkTop: Int,
    inkBottom: Int,
    inkLeft: Int,
    inkRight: Int,
  ): Boolean {
    val inkH = inkBottom - inkTop + 1
    val inkW = inkRight - inkLeft + 1
    if (inkH < 12 || inkW < 18 || isInk.size < bw * bh) return false

    val dy = (inkH * 0.40f).roundToInt().coerceIn(4, max(4, inkH / 2))
    val yStart = (inkTop + inkH * 0.20f).roundToInt().coerceIn(0, bh - dy - 1)
    val yEnd = (inkTop + inkH * 0.44f).roundToInt().coerceIn(yStart, bh - dy - 1)

    fun overlapForDx(dx: Int): Int {
      var hits = 0
      for (y in yStart..yEnd) {
        val topRow = y * bw
        val botRow = (y + dy) * bw
        for (x in inkLeft..inkRight) {
          val tx = x + dx
          if (tx in 0 until bw && isInk[botRow + x] && isInk[topRow + tx]) {
            hits++
          }
        }
      }
      return hits
    }

    val zeroHits = overlapForDx(0)
    var bestPosDx = 0
    var bestPosHits = 0
    val maxDx = (dy * 0.45f).roundToInt().coerceIn(2, 6)
    for (dx in 1..maxDx) {
      if (dx.toFloat() / dy.toFloat() < 0.12f) continue
      val hVal = overlapForDx(dx)
      if (hVal > bestPosHits) {
        bestPosHits = hVal
        bestPosDx = dx
      }
    }
    if (bestPosDx <= 0 || bestPosHits < 18) return false
    val negHits = overlapForDx(-bestPosDx)
    return bestPosHits > zeroHits * 1.15f && bestPosHits > negHits * 1.20f
  }

  private fun detectCellRightBorderNorm(
    bitmap: Bitmap,
    startX: Int,
    bandTop: Int,
    bandBottom: Int,
    inkLumaCutoff: Int,
  ): Float {
    val w = bitmap.width
    val h = bitmap.height
    val limitX = (w * 0.975f).roundToInt().coerceAtMost(w - 1)
    val yLo = (bandTop - 4).coerceIn(0, h - 1)
    val yHi = (bandBottom + 4).coerceIn(yLo + 1, h - 1)
    val bandH = (yHi - yLo + 1).coerceAtLeast(1)
    val borderMinDark = (bandH * 0.68f).roundToInt().coerceAtLeast(3)

    // Skip small 4px buffer right after existing text before scanning for next column line
    var x = (startX + 6).coerceAtMost(limitX)
    while (x < limitX) {
      var darkCnt = 0
      var y = yLo
      while (y <= yHi) {
        val c = bitmap.getPixel(x, y)
        val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        if (luma <= inkLumaCutoff) darkCnt++
        y += 2
      }
      if (darkCnt * 2 >= borderMinDark) {
        return ((x - 4).coerceAtLeast(startX).toFloat() / w.toFloat()).coerceIn(0.05f, 0.975f)
      }
      x += 2
    }
    return 0.975f
  }

  /**
   * Auto-estimates normalized font size ratio (textSizePx / pageHeightPx) matching real printed
   * Vietnamese text height inside an ML Kit OCR boundingBox (avoids oversized overflowing text).
   */
  internal fun estimateFontSizeRatio(boxHeightNorm: Float): Float =
    (boxHeightNorm * 0.68f).coerceIn(0.007f, 0.11f)

  /**
   * Computes fitted (textSizePx, textScaleX) so a line of measured width [measuredWidthPx]
   * stays cleanly inside [availableWidthPx] without spilling across table borders or page edges.
   */
  internal fun computeFittedFontMetrics(
    baseTextSizePx: Float,
    measuredWidthPx: Float,
    availableWidthPx: Float,
  ): Pair<Float, Float> {
    if (measuredWidthPx <= 0f || availableWidthPx <= 0f || measuredWidthPx <= availableWidthPx) {
      return baseTextSizePx to 1f
    }
    val ratio = availableWidthPx / measuredWidthPx
    // Gently condense width down to 0.90x first, then reduce font size cleanly so glyph shapes stay crisp
    return if (ratio >= 0.90f) {
      baseTextSizePx to ratio
    } else {
      val fittedSize = (baseTextSizePx * (ratio / 0.90f)).coerceAtLeast(5.5f)
      fittedSize to 0.90f
    }
  }

  /**
   * Builds the clean `_edited.pdf` output filename from any original display name.
   */
  internal fun buildEditedFileName(originalDisplayName: String): String {
    val cleanBase =
      originalDisplayName
        .trim()
        .removeSuffix(".pdf")
        .removeSuffix(".PDF")
        .replace(Regex("[^A-Za-z0-9._\\-\\p{L} ]"), "_")
        .trim()
        .ifBlank { "ScanAI_Document" }
    val baseNoDup = cleanBase.removeSuffix("_edited")
    return "${baseNoDup}_edited.pdf"
  }

  /**
   * Converts a screen-space touch position (tx, ty) inside a zoomable viewport of size (viewW, viewH)
   * with zoom [scale] and translation ([panX], [panY]) pivoted at viewport center into normalized
   * page coordinates (nx, ny) in [0f..1f] relative to the fitted page rect (offX, offY, drawW, drawH).
   */
  internal fun screenTouchToPageNorm(
    touchX: Float,
    touchY: Float,
    viewW: Float,
    viewH: Float,
    scale: Float,
    panX: Float,
    panY: Float,
    fitOffX: Float,
    fitOffY: Float,
    fitDrawW: Float,
    fitDrawH: Float,
  ): Pair<Float, Float> {
    val safeScale = if (scale < 0.1f) 1f else scale
    val cx = viewW * 0.5f
    val cy = viewH * 0.5f
    val unzoomedX = (touchX - cx - panX) / safeScale + cx
    val unzoomedY = (touchY - cy - panY) / safeScale + cy
    val nx = (unzoomedX - fitOffX) / fitDrawW.coerceAtLeast(1f)
    val ny = (unzoomedY - fitOffY) / fitDrawH.coerceAtLeast(1f)
    return nx to ny
  }

  internal sealed interface PartialEditPlan {
    data object NoOp : PartialEditPlan
    data class AppendOnly(val startXNorm: Float, val drawText: String) : PartialEditPlan
    data class TailReplace(val whiteoutLeftNorm: Float, val drawText: String) : PartialEditPlan
    data object FullReplace : PartialEditPlan
  }

  /**
   * Preserves 100% of untouched original PDF glyph pixels when the user only appends text at the
   * end of an OCR line or edits only the trailing words — eliminating font shifts & OCR typos on
   * the untouched prefix!
   */
  internal fun computePartialEditPlan(overlay: PdfTextOverlay): PartialEditPlan {
    if (
      overlay.isWhiteoutOnly ||
        overlay.originalText.isEmpty() ||
        overlay.wasMoved ||
        !overlay.fillBackground ||
        overlay.text.contains('\n')
    ) {
      return PartialEditPlan.FullReplace
    }
    if (overlay.text == overlay.originalText) {
      return PartialEditPlan.NoOp
    }
    if (overlay.text.startsWith(overlay.originalText) && overlay.text.length > overlay.originalText.length) {
      val suffix = overlay.text.substring(overlay.originalText.length)
      val startX = overlay.inkRightNorm ?: (overlay.leftNorm + overlay.widthNorm)
      return PartialEditPlan.AppendOnly(startXNorm = startX, drawText = suffix)
    }
    if (overlay.wordBoxes.size >= 2) {
      var cursor = 0
      var matchedCount = 0
      val newText = overlay.text
      while (matchedCount < overlay.wordBoxes.size) {
        val beforeSpaces = cursor
        while (cursor < newText.length && newText[cursor].isWhitespace()) cursor++
        val word = overlay.wordBoxes[matchedCount].text
        if (
          cursor + word.length <= newText.length &&
            newText.regionMatches(cursor, word, 0, word.length) &&
            (cursor + word.length == newText.length || newText[cursor + word.length].isWhitespace())
        ) {
          cursor += word.length
          matchedCount++
        } else {
          cursor = beforeSpaces
          break
        }
      }
      if (matchedCount >= 1 && matchedCount < overlay.wordBoxes.size) {
        val lastBox = overlay.wordBoxes[matchedCount - 1]
        val tail = newText.substring(cursor)
        val whiteoutLeft =
          (lastBox.rightNorm + 0.0015f).coerceAtMost(overlay.leftNorm + overlay.widthNorm)
        return PartialEditPlan.TailReplace(whiteoutLeftNorm = whiteoutLeft, drawText = tail)
      }
    }
    return PartialEditPlan.FullReplace
  }

  /**
   * Draws a single [PdfTextOverlay] onto ANY Android [Canvas] (both live Preview Canvas AND
   * exported [PdfDocument.Page.canvas]) using identical normalized geometry so Preview & PDF match 100%!
   */
  fun drawOverlayOnCanvas(
    canvas: Canvas,
    overlay: PdfTextOverlay,
    pageLeftPx: Float,
    pageTopPx: Float,
    pageWidthPx: Float,
    pageHeightPx: Float,
  ) {
    val plan = computePartialEditPlan(overlay)
    if (plan is PartialEditPlan.NoOp) return

    val boxLeft = pageLeftPx + overlay.leftNorm * pageWidthPx
    val boxTop = pageTopPx + overlay.topNorm * pageHeightPx
    val boxRight = boxLeft + overlay.widthNorm * pageWidthPx
    val boxBottom = boxTop + overlay.heightNorm * pageHeightPx

    val (drawStartX, textToDraw, shouldWhiteout, whiteoutLeftPx) =
      when (plan) {
        is PartialEditPlan.AppendOnly -> {
          val startX = pageLeftPx + plan.startXNorm * pageWidthPx
          QuadDrawSpec(startX, plan.drawText, false, startX)
        }
        is PartialEditPlan.TailReplace -> {
          val startX = pageLeftPx + plan.whiteoutLeftNorm * pageWidthPx
          QuadDrawSpec(startX, plan.drawText, true, startX)
        }
        else -> QuadDrawSpec(boxLeft, overlay.text, overlay.fillBackground, boxLeft)
      }

    if (shouldWhiteout) {
      // Slightly wider horizontal pad on FullReplace masks italic overhangs (e.g. capital 'T') cleanly
      val padY = max(1.4f, pageHeightPx * 0.0018f)
      val padLeft = if (plan is PartialEditPlan.FullReplace) max(2.2f, pageHeightPx * 0.0028f) else 0.5f
      val padRight = max(2.2f, pageHeightPx * 0.0028f)
      val bgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.FILL
          color = overlay.bgColorArgb
        }
      canvas.drawRect(
        RectF(whiteoutLeftPx - padLeft, boxTop - padY, boxRight + padRight, boxBottom + padY),
        bgPaint,
      )
    }

    if (!overlay.isWhiteoutOnly && textToDraw.isNotEmpty()) {
      val baseTextSize = (overlay.fontSizeRatio * pageHeightPx).coerceAtLeast(5.5f)
      val baseScaleX = overlay.matchedScaleX.coerceIn(0.80f, 1.20f)
      val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
          color = overlay.textColorArgb
          typeface = resolveTypeface(overlay.fontFamily, overlay.isBold, overlay.isItalic)
          textSize = baseTextSize
          textScaleX = baseScaleX
          if (overlay.fontFamily == PdfFontFamily.BE_VIETNAM && overlay.isItalic) {
            textSkewX = -0.22f
          }
        }
      val lines = textToDraw.split("\n")
      val boxWidth = (boxRight - drawStartX).coerceAtLeast(12f)
      val maxLineRightBound = (pageLeftPx + pageWidthPx * 0.975f - drawStartX).coerceAtLeast(boxWidth)
      val cellAvailWidth =
        overlay.maxRightNorm?.let { maxR ->
          (pageLeftPx + maxR * pageWidthPx - drawStartX).coerceAtLeast(boxWidth)
        } ?: maxLineRightBound
      val targetAvailWidth = if (overlay.autoFitWidth) cellAvailWidth else maxLineRightBound

      val longestLineWidth = lines.maxOfOrNull { textPaint.measureText(it) } ?: 0f
      if (longestLineWidth > targetAvailWidth) {
        val (fittedSize, fittedScaleRatio) =
          computeFittedFontMetrics(baseTextSize, longestLineWidth, targetAvailWidth)
        textPaint.textSize = fittedSize
        textPaint.textScaleX = (baseScaleX * fittedScaleRatio).coerceIn(0.76f, 1.20f)
      }

      val fm = textPaint.fontMetrics
      val lineHeight = (fm.descent - fm.ascent) * 1.12f
      val boxHeight = boxBottom - boxTop
      val baselineY =
        if (lines.size == 1 && overlay.baselineOffsetNorm != null) {
          boxTop + overlay.baselineOffsetNorm * pageHeightPx
        } else if (lines.size == 1) {
          boxTop + (boxHeight - (fm.descent - fm.ascent)) * 0.5f - fm.ascent
        } else {
          boxTop - fm.ascent
        }
      lines.forEachIndexed { idx, line ->
        canvas.drawText(line, drawStartX, baselineY + idx * lineHeight, textPaint)
      }
    }
  }

  private data class QuadDrawSpec(
    val drawStartX: Float,
    val textToDraw: String,
    val shouldWhiteout: Boolean,
    val whiteoutLeftPx: Float,
  )

  /**
   * Exports the entire multi-page PDF with all edits applied:
   * - Preserves original high-resolution page bitmap (100% of stamps, signatures, tables, layout).
   * - Draws Smart Whiteout masks + sharp vector text overlays directly onto each [PdfDocument] page.
   */
  suspend fun exportEditedPdf(
    context: Context,
    session: PdfEditorSession,
    overlaysByPage: Map<Int, List<PdfTextOverlay>>,
  ): PdfEditExportResult =
    withContext(Dispatchers.IO) {
      ensureFontsLoaded(context)
      val exportDir = File(context.filesDir, "exports").apply { mkdirs() }
      val baseName = buildEditedFileName(session.displayName)
      var outFile = File(exportDir, baseName)
      if (outFile.exists()) {
        val stem = baseName.removeSuffix(".pdf")
        outFile = File(exportDir, "${stem}_${System.currentTimeMillis() % 10000}.pdf")
      }

      val pdfDoc = PdfDocument()
      var totalEdits = 0

      try {
        ParcelFileDescriptor.open(session.cachedPdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
          PdfRenderer(pfd).use { renderer ->
            val count = renderer.pageCount
            for (i in 0 until count) {
              val (pageBmp, pdfW, pdfH) =
                renderer.openPage(i).use { page ->
                  val pw = max(1, page.width)
                  val ph = max(1, page.height)
                  val desiredW = (pw * RENDER_SCALE).roundToInt()
                  val desiredH = (ph * RENDER_SCALE).roundToInt()
                  val capScale = min(1f, MAX_RENDER_DIM.toFloat() / max(desiredW, desiredH))
                  val bw = max(480, (desiredW * capScale).roundToInt())
                  val bh = max(480, (desiredH * capScale).roundToInt())
                  val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                  Canvas(bmp).drawColor(Color.WHITE)
                  page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                  Triple(bmp, pw, ph)
                }

              try {
                // Keep exact original PDF page size (in points) for crisp print/share compatibility;
                // draw high-res bitmap into the page rect and overlay sharp vector text on top!
                val pageInfo = PdfDocument.PageInfo.Builder(pdfW, pdfH, i + 1).create()
                val outPage = pdfDoc.startPage(pageInfo)
                val canvas = outPage.canvas
                canvas.drawBitmap(
                  pageBmp,
                  null,
                  Rect(0, 0, pdfW, pdfH),
                  Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
                )

                val pageEdits = overlaysByPage[i].orEmpty()
                pageEdits.forEach { overlay ->
                  drawOverlayOnCanvas(
                    canvas = canvas,
                    overlay = overlay,
                    pageLeftPx = 0f,
                    pageTopPx = 0f,
                    pageWidthPx = pdfW.toFloat(),
                    pageHeightPx = pdfH.toFloat(),
                  )
                  totalEdits++
                }
                pdfDoc.finishPage(outPage)
              } finally {
                pageBmp.recycle()
              }
            }
          }
        }

        FileOutputStream(outFile).use { pdfDoc.writeTo(it) }
      } finally {
        pdfDoc.close()
      }

      PdfEditExportResult(
        outputFile = outFile,
        pageCount = session.pageCount,
        totalEditsApplied = totalEdits,
      )
    }
}
