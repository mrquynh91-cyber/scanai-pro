package com.scanai.app.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.text.Normalizer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class PageContentFingerprint(
  val wordTokens: Set<String>,
  val codeTokens: Set<String>,
  val longCodeTokens: Set<String>,
  val charCount: Int,
)

data class PageOcrAnalysis(
  val fingerprint: PageContentFingerprint,
  /**
   * Clockwise degrees needed to make the page upright:
   * - 0: already upright
   * - 180: upside-down (ngược đầu / ngược mặt giấy)
   * - 90 or 270: sideways rotated
   */
  val orientationFixDegrees: Int = 0,
)

data class DuplicateMatchResult(
  val isDuplicate: Boolean,
  val similarity: Float,
)

/**
 * Offline ML Kit OCR content fingerprinter, duplicate-page detector, and upside-down/sideways
 * orientation detector.
 *
 * Key design guarantees:
 * 1. Accurately FLAGS duplicate prose/warranty sheets (e.g. 300+ word Vietnamese text with minor
 *    OCR typos on small phone numbers like Page 15 vs Page 16) AND duplicate EMS receipts.
 * 2. Does NOT false-alarm on two DIFFERENT receipts that share the same template & sender (e.g.
 *    two different EMS slips with different tracking codes/recipients/COD amounts).
 * 3. Detects upside-down (180°) and sideways (90°/270°) pages offline using ML Kit line baseline
 *    angles + upright vs 180° readability comparison!
 */
object DuplicatePageDetector {

  private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
  private val NON_ALNUM_REGEX = Regex("[^A-Z0-9]+")

  /**
   * Pure-Kotlin tokenizer (fully testable on JVM without Android runtime).
   */
  fun fingerprintFromText(rawText: String): PageContentFingerprint {
    if (rawText.isBlank()) {
      return PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0)
    }
    val decomposed = Normalizer.normalize(rawText, Normalizer.Form.NFD)
    val asciiUpper =
      DIACRITICS_REGEX.replace(decomposed, "")
        .replace('Đ', 'D')
        .replace('đ', 'D')
        .uppercase()
    val rawTokens = NON_ALNUM_REGEX.split(asciiUpper).filter { it.isNotBlank() }

    val words = HashSet<String>(rawTokens.size)
    val codes = HashSet<String>()
    val longCodes = HashSet<String>()
    var charCount = 0

    for (tok in rawTokens) {
      charCount += tok.length
      val digitCount = tok.count { it.isDigit() }
      if (tok.length >= 3) {
        words.add(tok)
      }
      if (digitCount >= 3) {
        codes.add(tok)
      }
      if (tok.length >= 6 && digitCount >= 4) {
        longCodes.add(tok)
      }
    }

    // Also join consecutive 3-digit currency/weight groups (e.g. "28,667,246" -> "28667246")
    val compactNumbers =
      Regex("\\d{1,3}(?:[.,]\\d{3})+").findAll(asciiUpper).map { m ->
        m.value.replace(".", "").replace(",", "")
      }
    for (num in compactNumbers) {
      if (num.length >= 4) {
        words.add(num)
        codes.add(num)
        if (num.length >= 6) longCodes.add(num)
      }
    }

    return PageContentFingerprint(
      wordTokens = words,
      codeTokens = codes,
      longCodeTokens = longCodes,
      charCount = charCount,
    )
  }

  /**
   * Pure-Kotlin similarity comparator between two page fingerprints.
   */
  fun compareFingerprints(
    a: PageContentFingerprint?,
    b: PageContentFingerprint?,
  ): DuplicateMatchResult {
    if (a == null || b == null) return DuplicateMatchResult(false, 0f)
    if (a.charCount < 20 || b.charCount < 20) return DuplicateMatchResult(false, 0f)
    if (a.wordTokens.size < 5 || b.wordTokens.size < 5) return DuplicateMatchResult(false, 0f)

    val wordDice = diceCoefficient(a.wordTokens, b.wordTokens)
    val minWords = minOf(a.wordTokens.size, b.wordTokens.size)
    val avgWords = (a.wordTokens.size + b.wordTokens.size) * 0.5f
    val avgCodes = (a.codeTokens.size + b.codeTokens.size) * 0.5f
    val codeDensity = if (avgWords > 0f) avgCodes / avgWords else 0f

    // Dense prose document (e.g. warranty terms, contracts, notices: >= 35 unique words with sparse numbers):
    // Small OCR typos on a hotline phone number must NEVER block flagging an identical prose page!
    val isDenseProseDocument = minWords >= 35 && codeDensity < 0.08f
    if (isDenseProseDocument) {
      return DuplicateMatchResult(
        isDuplicate = wordDice >= 0.72f,
        similarity = wordDice.coerceIn(0f, 1f),
      )
    }

    // Even if a document has numbers, if >= 80% of all words match across a substantial page (>= 25 words),
    // it is unambiguously the same page (two different EMS slips have wordDice ~0.55..0.67!).
    if (minWords >= 25 && wordDice >= 0.80f) {
      return DuplicateMatchResult(isDuplicate = true, similarity = wordDice.coerceIn(0f, 1f))
    }

    val hasNumericForms = a.codeTokens.size >= 2 && b.codeTokens.size >= 2
    val codeDice = if (hasNumericForms) diceCoefficient(a.codeTokens, b.codeTokens) else wordDice

    val hasLongCodes = a.longCodeTokens.isNotEmpty() && b.longCodeTokens.isNotEmpty()
    val sharedLongCodes =
      if (hasLongCodes) a.longCodeTokens.count { it in b.longCodeTokens } else 0

    // Two different receipts of the same template (e.g. different EMS tracking codes & COD amounts)
    // share boilerplate words (~55-68%) but have ZERO matching distinctive long codes and low codeDice!
    if (hasLongCodes && sharedLongCodes == 0 && codeDice < 0.55f && wordDice < 0.78f) {
      return DuplicateMatchResult(false, (wordDice * 0.4f + codeDice * 0.6f))
    }

    val combinedSim =
      if (hasNumericForms) (wordDice * 0.45f + codeDice * 0.55f) else wordDice

    val isDup =
      when {
        // Strong match on distinctive tracking/invoice codes + matching text
        hasLongCodes && sharedLongCodes >= 1 && wordDice >= 0.65f && codeDice >= 0.60f -> true
        // Numeric form without long codes (e.g. short receipt/bill)
        hasNumericForms && ((wordDice >= 0.74f && codeDice >= 0.70f) || (wordDice >= 0.66f && codeDice >= 0.80f)) -> true
        // Shorter prose / contract / letter page with few numbers
        !hasNumericForms && wordDice >= 0.76f -> true
        else -> false
      }

    return DuplicateMatchResult(isDuplicate = isDup, similarity = combinedSim.coerceIn(0f, 1f))
  }

  /**
   * Pure-Kotlin orientation classifier from ML Kit line `(angleDeg, textLength)` pairs.
   * Returns clockwise degrees needed to make the page upright: 0, 90, 180, or 270.
   */
  internal fun classifyOrientationFixFromLineAngles(
    weightedLineAngles: List<Pair<Float, Int>>,
  ): Int {
    if (weightedLineAngles.size < 3) return 0
    var w0 = 0
    var w90 = 0   // baseline points downward (+90°) -> needs 270° CW to fix
    var w180 = 0  // baseline upside-down (±180°) -> needs 180° to fix
    var w270 = 0  // baseline points upward (-90°) -> needs 90° CW to fix

    for ((rawAngle, weight) in weightedLineAngles) {
      val w = weight.coerceAtLeast(1)
      // Normalize angle into (-180..180]
      var a = rawAngle % 360f
      if (a > 180f) a -= 360f
      if (a <= -180f) a += 360f
      when {
        kotlin.math.abs(a) <= 35f -> w0 += w
        kotlin.math.abs(a) >= 145f -> w180 += w
        a in 55f..125f -> w90 += w
        a in -125f..-55f -> w270 += w
      }
    }
    val total = w0 + w90 + w180 + w270
    if (total < 24) return 0
    return when {
      w180 >= total * 0.60f -> 180
      w90 >= total * 0.65f -> 270
      w270 >= total * 0.65f -> 90
      else -> 0
    }
  }

  /**
   * Finds the earliest prior page index (0-based) whose content duplicates [target], or null if unique.
   */
  fun findDuplicateOfEarlierPage(
    target: PageContentFingerprint?,
    earlierFingerprints: List<PageContentFingerprint?>,
  ): Pair<Int, Float>? {
    if (target == null) return null
    var bestIdx = -1
    var bestSim = 0f
    for (i in earlierFingerprints.indices) {
      val res = compareFingerprints(target, earlierFingerprints[i])
      if (res.isDuplicate && res.similarity > bestSim) {
        bestSim = res.similarity
        bestIdx = i
      }
    }
    return if (bestIdx >= 0) bestIdx to bestSim else null
  }

  /**
   * Backward-compatible fingerprint extractor delegating to [analyzePageOcr].
   */
  suspend fun extractFingerprint(filePath: String): PageContentFingerprint =
    analyzePageOcr(filePath).fingerprint

  /**
   * Runs offline Google ML Kit Text Recognition on [filePath] and returns BOTH:
   * 1. [PageContentFingerprint] (reading upright orientation even if the scan was upside-down or sideways!)
   * 2. [orientationFixDegrees] (0, 90, 180, or 270 clockwise degrees needed to make the page upright).
   */
  suspend fun analyzePageOcr(filePath: String): PageOcrAnalysis =
    withContext(Dispatchers.IO) {
      val file = File(filePath)
      if (!file.exists()) {
        return@withContext PageOcrAnalysis(PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0), 0)
      }
      val bitmap = decodeForOcr(file)
        ?: return@withContext PageOcrAnalysis(PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0), 0)
      val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
      try {
        val vision0 = runMlKitVision(client, bitmap, 0)
        val fp0 = fingerprintFromText(vision0.text)
        val lineAngles0 = extractWeightedLineAngles(vision0)
        var fixDeg = classifyOrientationFixFromLineAngles(lineAngles0)
        var bestFp = fp0

        // If ML Kit read upside-down (±180°) OR struggled at 0° (few readable words), test 180° directly!
        // This guarantees catching upside-down scans like EMS Page 3 even when ML Kit drops chars at 0°!
        if (fixDeg == 180 || fp0.wordTokens.size < 14) {
          val vision180 = runMlKitVision(client, bitmap, 180)
          val fp180 = fingerprintFromText(vision180.text)
          if (fp180.wordTokens.size >= max(10, (fp0.wordTokens.size * 1.45f).toInt()) &&
            fp180.charCount >= max(45, (fp0.charCount * 1.35f).toInt())
          ) {
            fixDeg = 180
            bestFp = fp180
          } else if (fixDeg == 180 && fp180.charCount > bestFp.charCount) {
            bestFp = fp180
          }
        }

        // If still sparse text (< 10 words), also check sideways 90° and 270°
        if (bestFp.wordTokens.size < 10) {
          val vision90 = runMlKitVision(client, bitmap, 90)
          val fp90 = fingerprintFromText(vision90.text)
          val vision270 = runMlKitVision(client, bitmap, 270)
          val fp270 = fingerprintFromText(vision270.text)
          if (fp90.wordTokens.size >= fp270.wordTokens.size &&
            fp90.wordTokens.size >= max(10, (bestFp.wordTokens.size * 1.5f).toInt())
          ) {
            fixDeg = 90
            bestFp = fp90
          } else if (fp270.wordTokens.size >= max(10, (bestFp.wordTokens.size * 1.5f).toInt())) {
            fixDeg = 270
            bestFp = fp270
          }
        }

        PageOcrAnalysis(fingerprint = bestFp, orientationFixDegrees = fixDeg)
      } catch (_: Exception) {
        PageOcrAnalysis(PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0), 0)
      } finally {
        runCatching { client.close() }
        bitmap.recycle()
      }
    }

  private fun extractWeightedLineAngles(visionText: com.google.mlkit.vision.text.Text): List<Pair<Float, Int>> {
    val out = ArrayList<Pair<Float, Int>>()
    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val len = line.text.trim().length
        if (len >= 3) {
          out.add(line.angle to len)
        }
      }
    }
    return out
  }

  private suspend fun runMlKitVision(
    client: com.google.mlkit.vision.text.TextRecognizer,
    bitmap: Bitmap,
    rotationDegrees: Int,
  ): com.google.mlkit.vision.text.Text =
    suspendCancellableCoroutine { cont ->
      client
        .process(InputImage.fromBitmap(bitmap, rotationDegrees))
        .addOnSuccessListener { visionText -> if (cont.isActive) cont.resume(visionText) }
        .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
    }

  private fun decodeForOcr(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val maxDim = max(bounds.outWidth, bounds.outHeight)
    // Keep up to ~1800px so dense small-print A4 pages (e.g. 45-line warranty terms) read crisply!
    while (maxDim / (sample * 2) >= 1800) sample *= 2
    val raw =
      BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
      ) ?: return null
    val orientation =
      runCatching {
        ExifInterface(file.absolutePath)
          .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
      }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val rot =
      when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
      }
    if (rot == 0f) return raw
    val m = Matrix().apply { postRotate(rot) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
      if (it !== raw) raw.recycle()
    }
  }

  private fun diceCoefficient(a: Set<String>, b: Set<String>): Float {
    if (a.isEmpty() || b.isEmpty()) return 0f
    val (small, large) = if (a.size <= b.size) a to b else b to a
    var inter = 0
    for (tok in small) {
      if (tok in large) inter++
    }
    return (2f * inter) / (a.size + b.size)
  }
}
