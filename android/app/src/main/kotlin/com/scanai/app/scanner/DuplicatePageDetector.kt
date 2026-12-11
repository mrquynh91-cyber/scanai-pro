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

data class DuplicateMatchResult(
  val isDuplicate: Boolean,
  val similarity: Float,
)

/**
 * Offline ML Kit OCR content fingerprinter & duplicate-page detector.
 *
 * Key design guarantee:
 * - Correctly FLAGS scanning the exact same receipt/contract twice (even if slightly rotated, shifted,
 *   or with minor OCR character noise) -> similarity ~85-99%.
 * - Does NOT false-alarm on two DIFFERENT receipts that share the same template & sender (e.g., two
 *   different EMS shipping slips for different recipients/tracking codes/COD amounts), because
 *   distinctive numeric & tracking-code tokens are compared separately from boilerplate form labels!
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

    // Also join consecutive 3-digit currency/weight groups (e.g. "28,667,246" -> ["28","667","246"] -> "28667246")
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
    val hasNumericForms = a.codeTokens.size >= 2 && b.codeTokens.size >= 2
    val codeDice = if (hasNumericForms) diceCoefficient(a.codeTokens, b.codeTokens) else wordDice

    val hasLongCodes = a.longCodeTokens.isNotEmpty() && b.longCodeTokens.isNotEmpty()
    val sharedLongCodes =
      if (hasLongCodes) a.longCodeTokens.count { it in b.longCodeTokens } else 0

    // Two different receipts of the same template (e.g. different EMS tracking codes & COD amounts)
    // share boilerplate words (~55-68%) but have ZERO matching distinctive long codes and low codeDice!
    if (hasLongCodes && sharedLongCodes == 0 && codeDice < 0.55f) {
      return DuplicateMatchResult(false, (wordDice * 0.4f + codeDice * 0.6f))
    }

    val combinedSim =
      if (hasNumericForms) (wordDice * 0.45f + codeDice * 0.55f) else wordDice

    val isDup =
      when {
        // Strong match on distinctive tracking/invoice codes + matching text
        hasLongCodes && sharedLongCodes >= 1 && wordDice >= 0.66f && codeDice >= 0.62f -> true
        // Numeric form without long codes (e.g. short receipt/bill)
        hasNumericForms && ((wordDice >= 0.76f && codeDice >= 0.72f) || (wordDice >= 0.68f && codeDice >= 0.82f)) -> true
        // Prose / contract / letter page with few numbers
        !hasNumericForms && wordDice >= 0.80f -> true
        else -> false
      }

    return DuplicateMatchResult(isDuplicate = isDup, similarity = combinedSim.coerceIn(0f, 1f))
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
   * Runs offline Google ML Kit Text Recognition on [filePath] and extracts a [PageContentFingerprint].
   * Automatically handles EXIF orientation and retries at 90° if a sideways receipt yields little text.
   */
  suspend fun extractFingerprint(filePath: String): PageContentFingerprint =
    withContext(Dispatchers.IO) {
      val file = File(filePath)
      if (!file.exists()) return@withContext PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0)
      val bitmap = decodeForOcr(file) ?: return@withContext PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0)
      val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
      try {
        val text0 = runMlKitOcr(client, bitmap, 0)
        var fp = fingerprintFromText(text0)
        // Sideways landscape receipts (like 90°-rotated EMS slips) sometimes read much better at 90°/270°
        if (fp.charCount < 35) {
          val text90 = runMlKitOcr(client, bitmap, 90)
          val fp90 = fingerprintFromText(text90)
          if (fp90.charCount > fp.charCount) fp = fp90
        }
        if (fp.charCount < 35) {
          val text270 = runMlKitOcr(client, bitmap, 270)
          val fp270 = fingerprintFromText(text270)
          if (fp270.charCount > fp.charCount) fp = fp270
        }
        fp
      } catch (_: Exception) {
        PageContentFingerprint(emptySet(), emptySet(), emptySet(), 0)
      } finally {
        runCatching { client.close() }
        bitmap.recycle()
      }
    }

  private suspend fun runMlKitOcr(
    client: com.google.mlkit.vision.text.TextRecognizer,
    bitmap: Bitmap,
    rotationDegrees: Int,
  ): String =
    suspendCancellableCoroutine { cont ->
      client
        .process(InputImage.fromBitmap(bitmap, rotationDegrees))
        .addOnSuccessListener { visionText -> if (cont.isActive) cont.resume(visionText.text) }
        .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
    }

  private fun decodeForOcr(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val maxDim = max(bounds.outWidth, bounds.outHeight)
    while (maxDim / (sample * 2) >= 1200) sample *= 2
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
