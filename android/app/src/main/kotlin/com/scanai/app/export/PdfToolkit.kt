package com.scanai.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class PdfCompressionLevel(val labelVi: String, val maxWidthPx: Int, val jpegQuality: Int) {
  ZALO_LITE("Siêu nhẹ (Gửi Zalo)", 820, 48),
  BALANCED("Cân bằng (Gửi Email)", 1180, 68),
}

data class PdfToolOutcome(
  val outputFile: File,
  val summary: String,
  val originalBytes: Long? = null,
  val outputBytes: Long = outputFile.length(),
)

object PdfToolkit {

  private fun exportDir(context: Context): File =
    File(context.filesDir, "exports").apply { mkdirs() }

  private fun stampedPdf(context: Context, prefix: String): File {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return File(exportDir(context), "${prefix}_$stamp.pdf")
  }

  fun getUriFileSize(context: Context, uri: Uri): Long {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
          if (c.moveToFirst()) c.getLong(0) else 0L
        } ?: 0L
      }
      .getOrDefault(0L)
  }

  fun getUriDisplayName(context: Context, uri: Uri): String {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
          ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }
      .getOrNull() ?: "document.pdf"
  }

  fun getPdfPageCount(context: Context, uri: Uri): Int {
    val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return 0
    return pfd.use { d -> PdfRenderer(d).use { it.pageCount } }
  }

  /**
   * Parses expressions like "1-3, 5, 7-8" (1-based) into sorted unique 0-based page indices.
   */
  fun parsePageRange(spec: String, totalPages: Int): List<Int> {
    if (totalPages <= 0) return emptyList()
    val indices = linkedSetOf<Int>()
    spec
      .split(",", ";")
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .forEach { part ->
        if (part.contains("-")) {
          val bounds = part.split("-").mapNotNull { it.trim().toIntOrNull() }
          if (bounds.size == 2) {
            val start = bounds[0].coerceIn(1, totalPages)
            val end = bounds[1].coerceIn(1, totalPages)
            val range = if (start <= end) start..end else end..start
            for (p in range) indices.add(p - 1)
          }
        } else {
          part.toIntOrNull()?.let { p ->
            if (p in 1..totalPages) indices.add(p - 1)
          }
        }
      }
    return indices.toList()
  }

  /**
   * Merges multiple PDF files into one combined PDF.
   */
  suspend fun mergePdfs(context: Context, uris: List<Uri>): PdfToolOutcome =
    withContext(Dispatchers.IO) {
      if (uris.size < 2) error("Hãy chọn ít nhất 2 file PDF để ghép.")
      val outFile = stampedPdf(context, "GhepPDF")
      val outPdf = PdfDocument()
      var totalWritten = 0
      var totalOrigBytes = 0L

      uris.forEach { uri ->
        totalOrigBytes += getUriFileSize(context, uri)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@forEach
        pfd.use { descriptor ->
          PdfRenderer(descriptor).use { renderer ->
            for (i in 0 until renderer.pageCount) {
              renderer.openPage(i).use { page ->
                totalWritten++
                renderPageIntoPdf(outPdf, page, totalWritten, maxWidth = 1400, jpegQuality = 82)
              }
            }
          }
        }
      }

      if (totalWritten == 0) {
        outPdf.close()
        error("Không đọc được trang nào từ các file PDF đã chọn.")
      }

      FileOutputStream(outFile).use { outPdf.writeTo(it) }
      outPdf.close()

      PdfToolOutcome(
        outputFile = outFile,
        summary = "Đã ghép ${uris.size} file PDF ($totalWritten trang) thành ${outFile.name}",
        originalBytes = totalOrigBytes.takeIf { it > 0L },
        outputBytes = outFile.length(),
      )
    }

  /**
   * Splits selected pages (e.g., "1-3, 5") from a PDF into a new PDF.
   */
  suspend fun splitPdf(context: Context, uri: Uri, pageRangeSpec: String): PdfToolOutcome =
    withContext(Dispatchers.IO) {
      val outFile = stampedPdf(context, "TachPDF")
      val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Không mở được file PDF.")
      val outPdf = PdfDocument()
      var written = 0

      pfd.use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
          val total = renderer.pageCount
          val selected = parsePageRange(pageRangeSpec, total)
          if (selected.isEmpty()) {
            outPdf.close()
            error("Khoảng trang không hợp lệ (file có $total trang). Ví dụ nhập: 1-3, 5")
          }
          selected.forEach { idx ->
            renderer.openPage(idx).use { page ->
              written++
              renderPageIntoPdf(outPdf, page, written, maxWidth = 1400, jpegQuality = 84)
            }
          }
        }
      }

      FileOutputStream(outFile).use { outPdf.writeTo(it) }
      outPdf.close()

      PdfToolOutcome(
        outputFile = outFile,
        summary = "Đã tách $written trang ($pageRangeSpec) thành ${outFile.name}",
        originalBytes = getUriFileSize(context, uri).takeIf { it > 0L },
        outputBytes = outFile.length(),
      )
    }

  /**
   * Compresses a PDF by downsampling pages and applying JPEG recompression for fast Zalo/Email sharing.
   */
  suspend fun compressPdf(
    context: Context,
    uri: Uri,
    level: PdfCompressionLevel,
  ): PdfToolOutcome =
    withContext(Dispatchers.IO) {
      val origBytes = getUriFileSize(context, uri)
      val outFile = stampedPdf(context, "NenPDF")
      val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Không mở được file PDF.")
      val outPdf = PdfDocument()
      var written = 0

      pfd.use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
          for (i in 0 until renderer.pageCount) {
            renderer.openPage(i).use { page ->
              written++
              renderPageIntoPdf(
                outPdf = outPdf,
                page = page,
                outPageNumber = written,
                maxWidth = level.maxWidthPx,
                jpegQuality = level.jpegQuality,
              )
            }
          }
        }
      }

      if (written == 0) {
        outPdf.close()
        error("File PDF trống.")
      }

      FileOutputStream(outFile).use { outPdf.writeTo(it) }
      outPdf.close()

      val outBytes = outFile.length()
      val sizeMsg =
        if (origBytes > 0L) {
          "${formatSize(origBytes)} → ${formatSize(outBytes)}"
        } else {
          formatSize(outBytes)
        }

      PdfToolOutcome(
        outputFile = outFile,
        summary = "Đã nén $written trang (${level.labelVi}): $sizeMsg",
        originalBytes = origBytes.takeIf { it > 0L },
        outputBytes = outBytes,
      )
    }

  private fun renderPageIntoPdf(
    outPdf: PdfDocument,
    page: PdfRenderer.Page,
    outPageNumber: Int,
    maxWidth: Int,
    jpegQuality: Int,
  ) {
    val scale = minOf(maxWidth.toFloat() / maxOf(page.width, 1), 2.0f)
    val bmpW = (page.width * scale).toInt().coerceAtLeast(400)
    val bmpH = (page.height * scale).toInt().coerceAtLeast(400)

    val rendered = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val rCanvas = Canvas(rendered)
    rCanvas.drawColor(Color.WHITE)
    page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

    // Recompress through JPEG to drastically reduce embedded PDF stream size
    val baos = ByteArrayOutputStream()
    rendered.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
    rendered.recycle()
    val jpegBytes = baos.toByteArray()
    val compressedBmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)

    val pageInfo = PdfDocument.PageInfo.Builder(page.width, page.height, outPageNumber).create()
    val pdfPage = outPdf.startPage(pageInfo)
    pdfPage.canvas.drawColor(Color.WHITE)
    if (compressedBmp != null) {
      pdfPage.canvas.drawBitmap(compressedBmp, null, Rect(0, 0, page.width, page.height), null)
      compressedBmp.recycle()
    }
    outPdf.finishPage(pdfPage)
  }

  fun formatSize(bytes: Long): String {
    return when {
      bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
      bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
      else -> "$bytes B"
    }
  }
}
