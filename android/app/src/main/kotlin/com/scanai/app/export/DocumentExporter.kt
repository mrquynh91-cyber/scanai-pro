package com.scanai.app.export

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.scanai.app.data.model.AiAnalysisResult
import com.scanai.app.data.model.AiWorkspaceMode
import com.scanai.app.data.model.BilingualTranslationResult
import com.scanai.app.data.model.ContractReviewResult
import com.scanai.app.data.model.DocumentBlock
import com.scanai.app.data.model.DocumentLayout
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.ScannedPage
import com.scanai.app.data.model.SlideData
import com.scanai.app.data.model.TableData
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DocumentExporter {

  private fun exportDir(context: Context): File =
    File(context.filesDir, "exports").apply { mkdirs() }

  private fun timestampName(prefix: String, ext: String): String {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return "${prefix}_$stamp.$ext"
  }

  /**
   * Parses flexible Vietnamese/user page selection strings like "1-2", "1_2", "1, 3-5", "2 4"
   * into sorted, distinct 0-based page indices within [0, totalPages - 1].
   */
  fun parsePageSelectionSpec(spec: String, totalPages: Int): List<Int> {
    if (totalPages <= 0 || spec.isBlank()) return emptyList()
    val result = sortedSetOf<Int>()
    val tokens = spec.trim().split(Regex("[,;\\s]+")).filter { it.isNotBlank() }
    for (token in tokens) {
      val rangeParts = token.split(Regex("[-_–—]+")).filter { it.isNotBlank() }
      when (rangeParts.size) {
        1 -> {
          val p = rangeParts[0].toIntOrNull()
          if (p != null && p in 1..totalPages) result.add(p - 1)
        }
        2 -> {
          val a = rangeParts[0].toIntOrNull()
          val b = rangeParts[1].toIntOrNull()
          if (a != null && b != null) {
            val lo = min(a, b).coerceIn(1, totalPages)
            val hi = max(a, b).coerceIn(1, totalPages)
            for (p in lo..hi) result.add(p - 1)
          }
        }
      }
    }
    return result.toList()
  }

  /** Formats 0-based sorted indices into a compact 1-based range string (e.g. [0,1,3] -> "1-2, 4"). */
  fun formatPageSelectionSummary(indices: List<Int>): String {
    if (indices.isEmpty()) return ""
    val sorted = indices.distinct().sorted().map { it + 1 }
    val parts = mutableListOf<String>()
    var start = sorted[0]
    var prev = sorted[0]
    for (i in 1 until sorted.size) {
      val cur = sorted[i]
      if (cur == prev + 1) {
        prev = cur
      } else {
        parts.add(if (start == prev) "$start" else "$start-$prev")
        start = cur
        prev = cur
      }
    }
    parts.add(if (start == prev) "$start" else "$start-$prev")
    return parts.joinToString(", ")
  }

  private fun sanitizeCustomFileName(raw: String?, ext: String): String? {
    val cleaned =
      raw
        ?.trim()
        ?.replace(Regex("[\\\\/:*?\"<>|]+"), "_")
        ?.replace(Regex("\\s+"), "_")
        ?.trim('_', '.')
        .orEmpty()
    if (cleaned.isBlank()) return null
    val suffix = ".$ext"
    return if (cleaned.endsWith(suffix, ignoreCase = true)) cleaned else "$cleaned$suffix"
  }

  private fun sanitizeCustomPdfName(raw: String?): String? = sanitizeCustomFileName(raw, "pdf")

  suspend fun export(
    context: Context,
    format: ExportFormat,
    mode: AiWorkspaceMode,
    pages: List<ScannedPage>,
    aiResult: AiAnalysisResult?,
    contractResult: ContractReviewResult?,
    translationResult: BilingualTranslationResult?,
    useCorrectedText: Boolean,
    customPdfFileName: String? = null,
    pdfFilePrefix: String = "ScanAI_PDF_Scan",
  ): File =
    withContext(Dispatchers.IO) {
      when (format) {
        ExportFormat.PDF -> {
          if (pages.isNotEmpty() && mode == AiWorkspaceMode.AUDIT) {
            exportImagePdf(context, pages, customPdfFileName, pdfFilePrefix)
          } else if (mode == AiWorkspaceMode.CONTRACT && contractResult != null) {
            exportTextPdf(context, "ScanAI_SoiHopDong", buildContractPlainReport(contractResult))
          } else if (mode == AiWorkspaceMode.TRANSLATE && translationResult != null) {
            exportTextPdf(context, "ScanAI_DichSongNgu", buildTranslationPlainReport(translationResult))
          } else if (pages.isNotEmpty()) {
            exportImagePdf(context, pages, customPdfFileName, pdfFilePrefix)
          } else {
            val fallbackText = aiResult?.correctedText?.ifBlank { aiResult.extractedText }.orEmpty()
            exportTextPdf(context, "ScanAI_PDF_ScanAI", fallbackText.ifBlank { "Không có nội dung" })
          }
        }
        ExportFormat.EXCEL -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractXlsx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationXlsx(context, translationResult)
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.FAST_WORD, AiWorkspaceMode.VECTOR_PDF ->
              exportAuditXlsx(context, aiResult, pages)
          }
        }
        ExportFormat.WORD -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractDocx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationDocx(context, translationResult)
            AiWorkspaceMode.FAST_WORD ->
              exportAuditDocx(context, aiResult, pages, useCorrectedText = false, filePrefix = "ScanAI_Word_Nhanh")
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.VECTOR_PDF ->
              exportAuditDocx(
                context = context,
                aiResult = aiResult,
                pages = pages,
                useCorrectedText = useCorrectedText,
                filePrefix = if (useCorrectedText) "ScanAI_Word_ScanAI_DaSua" else "ScanAI_Word_ScanAI_NguyenGoc",
              )
          }
        }
        ExportFormat.POWERPOINT -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractPptx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationPptx(context, translationResult)
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.FAST_WORD, AiWorkspaceMode.VECTOR_PDF ->
              exportAuditPptx(context, aiResult, useCorrectedText)
          }
        }
      }
    }

  fun shareOrOpenFile(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val shareIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    context.startActivity(
      Intent.createChooser(shareIntent, "Chia sẻ hoặc mở file ${file.name}")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
  }

  internal fun buildMeetingDocxBodyXml(meeting: MeetingAnalysisResult): String = buildString {
    val contentWidthDxa = 10186
    append(docxParagraph("BIÊN BẢN CUỘC HỌP AI", bold = true, sizeHalfPt = 32, align = "CENTER"))
    append(docxParagraph(meeting.meetingTitle, bold = true, sizeHalfPt = 26, align = "CENTER", spaceAfter = 100))
    if (meeting.summary.isNotBlank()) {
      append(docxParagraph(meeting.summary, false, 22, align = "JUSTIFY", spaceAfter = 120))
    }
    append(
      docxParagraph(
        "1. SƠ ĐỒ CẤU TRÚC CUỘC HỌP: ${meeting.structureMap.centralTopic.ifBlank { meeting.meetingTitle }}",
        bold = true,
        sizeHalfPt = 24,
        spaceBefore = 80,
      )
    )
    meeting.structureMap.branches.forEachIndexed { i, b ->
      append(docxParagraph("${i + 1}. ${b.topic} (${b.owner.ifBlank { "Nhóm" }})", bold = true, sizeHalfPt = 22, spaceBefore = 60))
      b.subPoints.forEach { sp -> append(docxParagraph("   • $sp", false, 21, spaceAfter = 35)) }
    }
    if (meeting.keyDecisions.isNotEmpty()) {
      append(docxParagraph("2. QUYẾT ĐỊNH CHÍNH", bold = true, sizeHalfPt = 24, spaceBefore = 120))
      meeting.keyDecisions.forEach { append(docxParagraph("• $it", false, 21, spaceAfter = 40)) }
    }
    if (meeting.actionItems.isNotEmpty()) {
      append(docxParagraph("3. DANH SÁCH ĐẦU VIỆC (ACTION ITEMS)", bold = true, sizeHalfPt = 24, spaceBefore = 120, spaceAfter = 60))
      append(
        docxTable(
          headers = listOf("STT", "Đầu việc cần làm", "Người phụ trách", "Hạn chót"),
          rows = meeting.actionItems.mapIndexed { idx, a ->
            listOf("${idx + 1}", a.task, a.owner.ifBlank { "—" }, a.deadline.ifBlank { "—" })
          },
          columnWidthsPct = listOf(8, 52, 22, 18),
          columnAligns = listOf("CENTER", "LEFT", "LEFT", "CENTER"),
          fontFamily = "Times New Roman",
          tableWidthDxa = contentWidthDxa,
          fillColor = "1D4ED8",
          sizeHalfPt = 20,
        )
      )
    }
    append(docxParagraph("4. NỘI DUNG GHI CHÉP CHI TIẾT (TRANSCRIPT)", bold = true, sizeHalfPt = 24, spaceBefore = 140))
    meeting.transcript.lines().forEach { line -> append(docxParagraph(line, false, 21, spaceAfter = 40)) }
  }

  suspend fun exportMeeting(
    context: Context,
    format: ExportFormat,
    meeting: MeetingAnalysisResult,
  ): File =
    withContext(Dispatchers.IO) {
      when (format) {
        ExportFormat.PDF -> exportTextPdf(context, "ScanAI_BienBanHop", buildMeetingPlainReport(meeting))
        ExportFormat.WORD -> {
          val paragraphs = buildMeetingDocxBodyXml(meeting)
          writeDocx(context, "ScanAI_BienBanHop", paragraphs)
        }
        ExportFormat.EXCEL -> {
          val sheet1 = buildList<List<String>> {
            add(listOf("Cuộc họp", meeting.meetingTitle))
            add(listOf("Tóm tắt", meeting.summary))
            add(emptyList())
            add(listOf("Đầu việc (Action Item)", "Người phụ trách", "Hạn chót"))
            meeting.actionItems.forEach { a -> add(listOf(a.task, a.owner, a.deadline)) }
          }
          val sheet2 = buildList<List<String>> {
            add(listOf("Chủ đề trung tâm", meeting.structureMap.centralTopic))
            add(emptyList())
            add(listOf("Nhánh chủ đề", "Người/Nhóm liên quan", "Các ý chính"))
            meeting.structureMap.branches.forEach { b ->
              add(listOf(b.topic, b.owner, b.subPoints.joinToString("; ")))
            }
          }
          writeTwoSheetXlsx(context, "ScanAI_BienBanHop", "DauViecHop", sheet1, "SoDoCauTruc", sheet2)
        }
        ExportFormat.POWERPOINT -> {
          val slides = buildList {
            add(SlideData(title = meeting.meetingTitle, bullets = listOf(meeting.summary) + meeting.keyDecisions))
            meeting.structureMap.branches.forEach { b ->
              add(SlideData(title = "${b.topic} (${b.owner.ifBlank { "Chung" }})", bullets = b.subPoints))
            }
            if (meeting.actionItems.isNotEmpty()) {
              add(
                SlideData(
                  title = "Action Items & Phân công",
                  bullets = meeting.actionItems.map { "${it.task} — ${it.owner} (${it.deadline})" },
                )
              )
            }
          }
          writePptx(context, "ScanAI_BienBanHop", slides)
        }
      }
    }

  private fun buildMeetingPlainReport(m: MeetingAnalysisResult): String = buildString {
    appendLine("BIÊN BẢN CUỘC HỌP AI: ${m.meetingTitle}")
    appendLine("Tóm tắt: ${m.summary}")
    appendLine()
    appendLine("1. SƠ ĐỒ CẤU TRÚC: ${m.structureMap.centralTopic}")
    m.structureMap.branches.forEachIndexed { idx, b ->
      appendLine("  ${idx + 1}. ${b.topic} [${b.owner}]")
      b.subPoints.forEach { sp -> appendLine("     - $sp") }
    }
    if (m.keyDecisions.isNotEmpty()) {
      appendLine()
      appendLine("2. QUYẾT ĐỊNH ĐÃ CHỐT")
      m.keyDecisions.forEach { appendLine("- $it") }
    }
    if (m.actionItems.isNotEmpty()) {
      appendLine()
      appendLine("3. ĐẦU VIỆC CẦN LÀM")
      m.actionItems.forEach { appendLine("- ${it.task} | Phụ trách: ${it.owner} | Hạn: ${it.deadline}") }
    }
    appendLine()
    appendLine("4. BẢN GHI CHI TIẾT (TRANSCRIPT)")
    appendLine(m.transcript)
  }

  // -------------------- 1. PDF --------------------
  private fun exportImagePdf(
    context: Context,
    pages: List<ScannedPage>,
    customFileName: String? = null,
    filePrefix: String = "ScanAI",
  ): File {
    val fileName = sanitizeCustomPdfName(customFileName) ?: timestampName(filePrefix, "pdf")
    val outFile = File(exportDir(context), fileName)
    val pdf = PdfDocument()
    val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    pages.forEachIndexed { index, page ->
      val bmp = BitmapFactory.decodeFile(page.processedPath) ?: return@forEachIndexed
      val isLandscape = bmp.width > bmp.height
      // 240 DPI HD A4 (1980 x 2800) — preserves razor-sharp 6-7pt dense landscape table digits!
      val pageW = if (isLandscape) 2800 else 1980
      val pageH = if (isLandscape) 1980 else 2800

      val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
      val pdfPage = pdf.startPage(pageInfo)
      val canvas = pdfPage.canvas
      canvas.drawColor(Color.WHITE)

      val margin = 20
      val availW = pageW - margin * 2
      val availH = pageH - margin * 2
      val scale = minOf(availW.toFloat() / bmp.width, availH.toFloat() / bmp.height)
      val drawW = (bmp.width * scale).toInt()
      val drawH = (bmp.height * scale).toInt()
      val left = (pageW - drawW) / 2
      val top = (pageH - drawH) / 2

      canvas.drawBitmap(bmp, null, Rect(left, top, left + drawW, top + drawH), drawPaint)
      pdf.finishPage(pdfPage)
      bmp.recycle()
    }

    FileOutputStream(outFile).use { pdf.writeTo(it) }
    pdf.close()
    return outFile
  }

  private fun exportTextPdf(context: Context, prefix: String, content: String): File {
    val outFile = File(exportDir(context), timestampName(prefix, "pdf"))
    val pdf = PdfDocument()
    val pageW = 595
    val pageH = 842
    val margin = 40
    val contentW = pageW - margin * 2
    val maxY = pageH - margin

    val textPaint =
      TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = 11f
      }

    val fullLayout =
      StaticLayout.Builder.obtain(content, 0, content.length, textPaint, contentW)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(4f, 1.0f)
        .build()

    var currentLine = 0
    var pageNum = 1
    while (currentLine < fullLayout.lineCount) {
      val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
      val page = pdf.startPage(pageInfo)
      val canvas = page.canvas
      canvas.drawColor(Color.WHITE)

      var y = margin.toFloat()
      while (currentLine < fullLayout.lineCount) {
        val lineHeight =
          (fullLayout.getLineBottom(currentLine) - fullLayout.getLineTop(currentLine)).toFloat()
        if (y + lineHeight > maxY && y > margin.toFloat()) break
        val start = fullLayout.getLineStart(currentLine)
        val end = fullLayout.getLineEnd(currentLine)
        val lineStr = content.substring(start, end).trimEnd('\n', '\r')
        canvas.drawText(lineStr, margin.toFloat(), y - fullLayout.getLineAscent(currentLine), textPaint)
        y += lineHeight
        currentLine++
      }
      pdf.finishPage(page)
      pageNum++
    }

    FileOutputStream(outFile).use { pdf.writeTo(it) }
    pdf.close()
    return outFile
  }

  private fun buildContractPlainReport(c: ContractReviewResult): String = buildString {
    appendLine("BÁO CÁO SOI HỢP ĐỒNG AI: ${c.contractTitle}")
    appendLine("Mức độ rủi ro tổng thể: ${c.overallRiskLevel}")
    if (c.parties.isNotEmpty()) appendLine("Các bên tham gia: ${c.parties.joinToString("; ")}")
    appendLine()
    appendLine("1. TÓM TẮT ĐIỀU KHOẢN CHÍNH")
    appendLine(c.executiveSummary)
    c.keyClauses.forEach { clause ->
      appendLine("- [${clause.sectionRef}] ${clause.title}: ${clause.summary}")
    }
    appendLine()
    appendLine("2. CẢNH BÁO ĐIỀU KHOẢN BẤT LỢI (${c.riskAlerts.size})")
    c.riskAlerts.forEachIndexed { idx, risk ->
      appendLine("${idx + 1}. [${risk.severity}] ${risk.category}")
      appendLine("   Trích dẫn: \"${risk.clauseQuote}\"")
      appendLine("   Rủi ro: ${risk.riskExplanation}")
      appendLine("   Đề xuất sửa: ${risk.suggestedRevision}")
    }
    if (c.negotiationTips.isNotEmpty()) {
      appendLine()
      appendLine("3. GỢI Ý THƯƠNG LƯỢNG TRƯỚC KHI KÝ")
      c.negotiationTips.forEach { appendLine("- $it") }
    }
  }

  private fun buildTranslationPlainReport(t: BilingualTranslationResult): String = buildString {
    appendLine("DỊCH TÀI LIỆU SONG NGỮ: ${t.documentTitle}")
    appendLine("${t.detectedSourceLanguage} -> ${t.targetLanguage}")
    appendLine("Tóm tắt: ${t.summary}")
    appendLine()
    appendLine("=== ĐỐI CHIẾU TỪNG ĐOẠN ===")
    t.segments.forEach { seg ->
      if (seg.section.isNotBlank()) appendLine("[${seg.section}]")
      appendLine("Gốc: ${seg.sourceText}")
      appendLine("Dịch: ${seg.translatedText}")
      if (seg.terminologyNotes.isNotBlank()) appendLine("Ghi chú: ${seg.terminologyNotes}")
      appendLine()
    }
    appendLine("=== TOÀN VĂN BẢN DỊCH ===")
    appendLine(t.fullTranslatedText)
  }

  // -------------------- LAYOUT RESOLVER (WORD / EXCEL / POWERPOINT) --------------------
  internal fun resolveNormalizedFont(rawFont: String): String {
    val low = rawFont.trim().lowercase()
    return when {
      low.contains("arial") || low.contains("helvetica") || low.contains("sans") -> "Arial"
      low.contains("calibri") -> "Calibri"
      low.contains("times") || low.contains("serif") -> "Times New Roman"
      else -> "Times New Roman"
    }
  }

  private fun isPageImageLandscape(page: ScannedPage?): Boolean {
    val path = page?.processedPath?.ifBlank { page.originalPath } ?: return false
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, opts)
    return opts.outWidth > 0 && opts.outHeight > 0 && opts.outWidth > opts.outHeight * 1.08f
  }

  private fun detectLandscapeFromPages(pages: List<ScannedPage>): Boolean {
    return isPageImageLandscape(pages.firstOrNull())
  }

  internal fun resolveWordPageSizeDxa(page: ScannedPage?, landscapeFallback: Boolean): Triple<Int, Int, Boolean> {
    if (page != null && page.pageWidthPt > 100 && page.pageHeightPt > 100) {
      // Preserve exact physical PDF page size (A3 = 23820x16840 dxa, A4 = 11906x16838 dxa, Letter, etc.)
      val wDxa = (page.pageWidthPt * 20).coerceIn(7200, 31680)
      val hDxa = (page.pageHeightPt * 20).coerceIn(7200, 31680)
      return Triple(wDxa, hDxa, wDxa > hDxa)
    }
    return if (landscapeFallback) Triple(16838, 11906, true) else Triple(11906, 16838, false)
  }

  internal fun buildWordSectPrXml(
    landscape: Boolean,
    nextPageBreak: Boolean = false,
    pageWidthDxa: Int? = null,
    pageHeightDxa: Int? = null,
  ): String {
    val typeXml = if (nextPageBreak) "<w:type w:val=\"nextPage\"/>" else ""
    val w = pageWidthDxa ?: if (landscape) 16838 else 11906
    val h = pageHeightDxa ?: if (landscape) 11906 else 16838
    val orientAttr = if (w > h || landscape) " w:orient=\"landscape\"" else ""
    return """<w:sectPr>$typeXml<w:pgSz w:w="$w" w:h="$h"$orientAttr/><w:pgMar w:top="540" w:right="860" w:bottom="540" w:left="860" w:header="400" w:footer="400" w:gutter="0"/></w:sectPr>"""
  }

  internal fun resolveDocumentLayout(
    data: AiAnalysisResult,
    pages: List<ScannedPage> = emptyList(),
    useCorrectedText: Boolean = true,
  ): DocumentLayout {
    val isLandscape =
      data.layout.orientation.equals("LANDSCAPE", ignoreCase = true) ||
        detectLandscapeFromPages(pages)
    val fontFamily =
      if (data.layout.fontFamily.isNotBlank()) resolveNormalizedFont(data.layout.fontFamily)
      else if (data.tables.isNotEmpty()) "Arial"
      else "Times New Roman"

    // Preserve full structured layout (tables, 2-column headers/signatures, barcodes, page breaks)
    // for BOTH "Word đã sửa AI" and "Word nguyên gốc"!
    // Only fall back to plain `extractedText` if there are no rich structured blocks AND the text
    // was substantially rewritten (legacy text-only case). When keeping structured blocks with
    // `useCorrectedText = false`, revert any exact AI spelling suggestions back to original OCR.
    val sameOriginalAndCorrected =
      data.correctedText.isBlank() || data.extractedText.trim() == data.correctedText.trim()
    val hasRichStructuredBlocks =
      data.layout.blocks.any { b ->
        b.type.uppercase() in setOf("TABLE", "TWO_COLUMN", "MULTI_COLUMN", "IMAGE", "PAGE_BREAK")
      }
    if ((useCorrectedText || sameOriginalAndCorrected || hasRichStructuredBlocks) && data.layout.blocks.isNotEmpty()) {
      val finalBlocks =
        if (!useCorrectedText && data.auditReport.punctuationAndSpellingIssues.isNotEmpty()) {
          val revertPairs =
            data.auditReport.punctuationAndSpellingIssues
              .mapNotNull { issue ->
                val orig = issue.original.trim()
                val sugg = issue.suggested.trim()
                if (orig.isNotEmpty() && sugg.isNotEmpty() && orig != sugg) sugg to orig else null
              }
          if (revertPairs.isEmpty()) {
            data.layout.blocks
          } else {
            fun revertText(s: String): String {
              var out = s
              revertPairs.forEach { (sugg, orig) ->
                if (out.contains(sugg)) out = out.replace(sugg, orig)
              }
              return out
            }
            data.layout.blocks.map { b ->
              b.copy(
                text = revertText(b.text),
                leftLines = b.leftLines.map(::revertText),
                rightLines = b.rightLines.map(::revertText),
                rows = b.rows.map { row -> row.map(::revertText) },
              )
            }
          }
        } else {
          data.layout.blocks
        }
      return DocumentLayout(
        orientation = if (isLandscape) "LANDSCAPE" else "PORTRAIT",
        fontFamily = fontFamily,
        blocks = finalBlocks,
      )
    }

    // Smart fallback when Gemini didn't populate layout.blocks (e.g. legacy result or text-only):
    // Automatically detects uppercase titles, numbered headings, bullets, Key: Value lines & tables!
    val bodyText =
      if (useCorrectedText && data.correctedText.isNotBlank()) data.correctedText
      else data.extractedText
    val inferred = ArrayList<DocumentBlock>()
    val lines = bodyText.lines()
    lines.forEachIndexed { idx, raw ->
      val line = raw.trim()
      if (line.isEmpty()) return@forEachIndexed
      val letters = line.filter { it.isLetter() }
      val isAllCaps = letters.length >= 4 && letters.all { it.isUpperCase() }
      val colonIdx = line.indexOf(':')
      when {
        isAllCaps && idx <= 3 && line.length <= 80 ->
          inferred.add(DocumentBlock(type = "TITLE", text = line, align = "CENTER", bold = true, fontSizePt = 15))
        isAllCaps && line.length <= 75 ->
          inferred.add(DocumentBlock(type = "HEADING", text = line, align = "LEFT", bold = true, fontSizePt = 12))
        Regex("^(?:Điều|Mục|Phần|[IVX]+\\.|\\d+\\.)\\s+.+").matches(line) && line.length <= 90 ->
          inferred.add(DocumentBlock(type = "HEADING", text = line, align = "LEFT", bold = true, fontSizePt = 12))
        line.startsWith("- ") || line.startsWith("• ") || line.startsWith("* ") ->
          inferred.add(DocumentBlock(type = "BULLET", text = line.drop(2).trim(), align = "LEFT", fontSizePt = 11))
        colonIdx in 2..36 && colonIdx < line.lastIndex ->
          inferred.add(
            DocumentBlock(
              type = "KEY_VALUE",
              label = line.substring(0, colonIdx + 1).trim(),
              value = line.substring(colonIdx + 1).trim(),
              bold = line.contains("Tổng", ignoreCase = true) || line.contains("COD", ignoreCase = true),
              fontSizePt = 11,
            )
          )
        else ->
          inferred.add(DocumentBlock(type = "PARAGRAPH", text = line, align = "LEFT", fontSizePt = 11))
      }
    }
    data.tables.forEach { t ->
      inferred.add(
        DocumentBlock(
          type = "TABLE",
          tableTitle = t.title,
          headers = t.headers,
          rows = t.rows,
          columnWidthsPct = t.columnWidthsPct,
          columnAligns = t.columnAligns,
        )
      )
    }
    return DocumentLayout(
      orientation = if (isLandscape) "LANDSCAPE" else "PORTRAIT",
      fontFamily = fontFamily,
      blocks = inferred,
    )
  }

  // -------------------- 2. EXCEL (.xlsx) --------------------
  private data class XlsxCellSpec(
    val text: String,
    val styleIdx: Int,
    val numericValue: String? = null,
  )

  private data class XlsxRowSpec(
    val cells: List<XlsxCellSpec>,
    val heightPt: Double? = null,
  )

  private data class XlsxSheetSpec(
    val name: String,
    val rows: List<XlsxRowSpec>,
    val colWidths: List<Double>,
    val merges: List<String> = emptyList(),
    val landscape: Boolean = false,
  )

  private val PURE_NUMBER_REGEX = Regex("^-?(?:0|[1-9]\\d{0,11})(?:\\.\\d{1,4})?$")

  private fun detectNumericString(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 14) return null
    return if (PURE_NUMBER_REGEX.matches(trimmed)) trimmed else null
  }

  private fun looksRightAlignedValue(raw: String): Boolean {
    val t = raw.trim()
    if (t.isEmpty()) return false
    if (detectNumericString(t) != null) return true
    return Regex("^-?[\\d.,\\s]+(?:đ|d|vnđ|vnd|usd|%|g|kg)?$", RegexOption.IGNORE_CASE).matches(t)
  }

  private fun exportAuditXlsx(
    context: Context,
    aiResult: AiAnalysisResult?,
    pages: List<ScannedPage> = emptyList(),
  ): File {
    val data = aiResult ?: AiAnalysisResult(extractedText = "Chưa có dữ liệu AI")
    val layout = resolveDocumentLayout(data, pages, useCorrectedText = true)
    val sheet1 = buildLayoutSheetSpec("NoiDungGoc", layout)
    val sheet2Rows = buildList<List<String>> {
      add(listOf("Trạng thái tổng quan", data.auditReport.overallStatus))
      add(listOf("Tóm tắt", data.auditReport.summary))
      add(emptyList())
      add(listOf("KIỂM TRA PHÉP TÍNH", "Biểu thức", "Trên giấy", "Đúng phải là", "Kết luận", "Giải thích"))
      data.auditReport.mathChecks.forEach { m ->
        add(
          listOf(
            if (m.isCorrect) "ĐÚNG" else "SAI",
            m.expression,
            m.foundResult,
            m.expectedResult,
            if (m.isCorrect) "Khớp" else "Lệch số liệu",
            m.explanation,
          )
        )
      }
      add(emptyList())
      add(listOf("KIỂM TRA DẤU CÂU & CHÍNH TẢ", "Vị trí", "Bản gốc", "Đề xuất sửa", "Lý do"))
      data.auditReport.punctuationAndSpellingIssues.forEach { issue ->
        add(listOf(issue.severity, issue.location, issue.original, issue.suggested, issue.reason))
      }
    }
    val sheet2 = buildStyledSimpleSheet("KiemToanAI", sheet2Rows, landscape = true)
    val outFile = File(exportDir(context), timestampName("ScanAI_Excel_ScanAI", "xlsx"))
    FileOutputStream(outFile).use { fos ->
      writeStyledXlsxToStream(fos, listOf(sheet1, sheet2), fontFamily = layout.fontFamily)
    }
    return outFile
  }

  private fun buildLayoutSheetSpec(sheetName: String, layout: DocumentLayout): XlsxSheetSpec {
    // Determine total columns needed across all tables (minimum 2 so TWO_COLUMN & KEY_VALUE align nicely)
    val maxTableCols =
      layout.blocks
        .filter { it.type.equals("TABLE", ignoreCase = true) }
        .maxOfOrNull { b -> max(b.headers.size, b.rows.maxOfOrNull { it.size } ?: 0) }
        ?.coerceAtLeast(2) ?: 2
    val totalCols = maxTableCols.coerceIn(2, 14)

    val rows = ArrayList<XlsxRowSpec>()
    val merges = ArrayList<String>()
    val maxCharPerCol = DoubleArray(totalCols) { 12.0 }

    fun addMergedRow(text: String, styleIdx: Int, estHeightPt: Double? = null) {
      val rNum = rows.size + 1
      val cells = MutableList(totalCols) { idx ->
        if (idx == 0) XlsxCellSpec(text, styleIdx) else XlsxCellSpec("", styleIdx)
      }
      val lines = max(1, text.lines().sumOf { max(1, ceil(it.length / 72.0).toInt()) })
      val h = estHeightPt ?: (lines * 18.0 + 6.0)
      rows.add(XlsxRowSpec(cells, heightPt = h))
      if (totalCols > 1) {
        merges.add("A$rNum:${columnLetter(totalCols - 1)}$rNum")
      }
    }

    layout.blocks.forEach { block ->
      when (block.type.uppercase()) {
        "TITLE" -> {
          if (block.text.isNotBlank()) addMergedRow(block.text, styleIdx = 1, estHeightPt = 28.0)
        }
        "HEADING", "SUBHEADING" -> {
          if (block.text.isNotBlank()) addMergedRow(block.text, styleIdx = 2, estHeightPt = 22.0)
        }
        "TWO_COLUMN" -> {
          val splitCol = max(1, totalCols / 2)
          val lineCount = max(block.leftLines.size, block.rightLines.size)
          for (i in 0 until lineCount) {
            val leftTxt = block.leftLines.getOrNull(i).orEmpty()
            val rightTxt = block.rightLines.getOrNull(i).orEmpty()
            val rNum = rows.size + 1
            val leftStyle = if (block.leftAlign.equals("CENTER", true)) 11 else if (block.bold) 2 else 0
            val rightStyle =
              when {
                block.rightAlign.equals("CENTER", true) -> 11
                block.rightAlign.equals("RIGHT", true) -> 10
                block.bold -> 2
                else -> 0
              }
            val cells = MutableList(totalCols) { c ->
              when (c) {
                0 -> XlsxCellSpec(leftTxt, leftStyle)
                splitCol -> XlsxCellSpec(rightTxt, rightStyle)
                else -> XlsxCellSpec("", if (c < splitCol) leftStyle else rightStyle)
              }
            }
            rows.add(XlsxRowSpec(cells, heightPt = 20.0))
            if (splitCol > 1) merges.add("A$rNum:${columnLetter(splitCol - 1)}$rNum")
            if (totalCols - 1 > splitCol) merges.add("${columnLetter(splitCol)}$rNum:${columnLetter(totalCols - 1)}$rNum")
          }
          rows.add(XlsxRowSpec(emptyList(), heightPt = 10.0))
        }
        "KEY_VALUE" -> {
          val rNum = rows.size + 1
          val isTotal =
            block.bold ||
              block.label.contains("Tổng", ignoreCase = true) ||
              block.label.contains("COD", ignoreCase = true)
          val lblStyle = if (isTotal) 7 else 2
          val valStyle =
            if (isTotal) {
              if (looksRightAlignedValue(block.value)) 8 else 7
            } else if (looksRightAlignedValue(block.value)) {
              6
            } else {
              4
            }
          val cells = MutableList(totalCols) { c ->
            when (c) {
              0 -> XlsxCellSpec(block.label, lblStyle)
              1 -> XlsxCellSpec(block.value, valStyle, numericValue = detectNumericString(block.value))
              else -> XlsxCellSpec("", valStyle)
            }
          }
          maxCharPerCol[0] = max(maxCharPerCol[0], min(32.0, block.label.length + 4.0))
          rows.add(XlsxRowSpec(cells, heightPt = 21.0))
          if (totalCols > 2) merges.add("B$rNum:${columnLetter(totalCols - 1)}$rNum")
        }
        "TABLE" -> {
          if (block.tableTitle.isNotBlank()) {
            addMergedRow(block.tableTitle, styleIdx = 2, estHeightPt = 22.0)
          }
          val tblCols = max(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
          if (block.headers.isNotEmpty()) {
            val hCells = (0 until tblCols).map { c ->
              val txt = block.headers.getOrNull(c).orEmpty()
              if (c < totalCols) maxCharPerCol[c] = max(maxCharPerCol[c], min(38.0, txt.length + 5.0))
              XlsxCellSpec(txt, styleIdx = 3)
            }
            rows.add(XlsxRowSpec(hCells, heightPt = 24.0))
          }
          block.rows.forEach { r ->
            val firstCell = r.firstOrNull().orEmpty()
            val isSummaryRow =
              firstCell.contains("Tổng", ignoreCase = true) ||
                firstCell.contains("Cộng", ignoreCase = true) ||
                firstCell.contains("Total", ignoreCase = true)
            var maxLinesInRow = 1
            val rCells = (0 until tblCols).map { c ->
              val txt = r.getOrNull(c).orEmpty()
              val colAlign = block.columnAligns.getOrNull(c)?.uppercase().orEmpty()
              val isRight = colAlign == "RIGHT" || (colAlign.isEmpty() && looksRightAlignedValue(txt))
              val isCenter = colAlign == "CENTER"
              val style =
                when {
                  isSummaryRow && isRight -> 8
                  isSummaryRow -> 7
                  isRight -> 6
                  isCenter -> 5
                  else -> 4
                }
              val approxW =
                if (c < block.columnWidthsPct.size && block.columnWidthsPct[c] > 0) {
                  (block.columnWidthsPct[c] * 1.15).coerceIn(10.0, 48.0)
                } else {
                  min(42.0, max(12.0, txt.length + 4.0))
                }
              if (c < totalCols) maxCharPerCol[c] = max(maxCharPerCol[c], approxW)
              val wrapped = max(1, txt.lines().sumOf { max(1, ceil(it.length / max(10.0, approxW - 2.0)).toInt()) })
              if (wrapped > maxLinesInRow) maxLinesInRow = wrapped
              XlsxCellSpec(txt, styleIdx = style, numericValue = detectNumericString(txt))
            }
            rows.add(XlsxRowSpec(rCells, heightPt = max(20.0, maxLinesInRow * 16.5 + 6.0)))
          }
          rows.add(XlsxRowSpec(emptyList(), heightPt = 10.0))
        }
        "BULLET" -> {
          if (block.text.isNotBlank()) addMergedRow("• ${block.text}", styleIdx = 0)
        }
        "PARAGRAPH" -> {
          if (block.text.isNotBlank()) {
            val st =
              when {
                block.align.equals("CENTER", true) && block.bold -> 11
                block.align.equals("RIGHT", true) -> 10
                block.italic -> 9
                block.bold -> 2
                else -> 0
              }
            addMergedRow(block.text, styleIdx = st)
          }
        }
        "DIVIDER", "PAGE_BREAK" -> {
          rows.add(XlsxRowSpec(emptyList(), heightPt = 12.0))
        }
      }
    }

    if (rows.isEmpty()) {
      rows.add(XlsxRowSpec(listOf(XlsxCellSpec("Không có dữ liệu", 0))))
    }

    return XlsxSheetSpec(
      name = sheetName,
      rows = rows,
      colWidths = maxCharPerCol.map { it.coerceIn(11.0, 48.0) },
      merges = merges,
      landscape = layout.orientation.equals("LANDSCAPE", ignoreCase = true) || totalCols >= 5,
    )
  }

  private fun buildStyledSimpleSheet(
    sheetName: String,
    rawRows: List<List<String>>,
    landscape: Boolean = false,
  ): XlsxSheetSpec {
    val maxCols = rawRows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
    val widths = DoubleArray(maxCols) { 14.0 }
    val styledRows =
      rawRows.mapIndexed { idx, r ->
        val isHeader = idx == 0 || (r.size >= 3 && r.first().all { !it.isLowerCase() } && r.first().length >= 3)
        val cells =
          r.mapIndexed { c, v ->
            if (c < maxCols) widths[c] = max(widths[c], min(44.0, v.length + 5.0))
            val st =
              when {
                isHeader -> 3
                looksRightAlignedValue(v) -> 6
                else -> 4
              }
            XlsxCellSpec(v, st, numericValue = detectNumericString(v))
          }
        XlsxRowSpec(cells, heightPt = if (isHeader) 24.0 else 20.0)
      }
    return XlsxSheetSpec(
      name = sheetName,
      rows = styledRows,
      colWidths = widths.map { it.coerceIn(12.0, 44.0) },
      landscape = landscape || maxCols >= 5,
    )
  }

  private fun exportContractXlsx(context: Context, contract: ContractReviewResult?): File {
    val c = contract ?: error("Chưa có kết quả Soi Hợp đồng.")
    val sheet1Rows = buildList<List<String>> {
      add(listOf("Tên hợp đồng", c.contractTitle))
      add(listOf("Mức độ rủi ro", c.overallRiskLevel))
      add(listOf("Các bên tham gia", c.parties.joinToString("; ")))
      add(listOf("Tóm tắt chung", c.executiveSummary))
      add(emptyList())
      add(listOf("Mức độ", "Nhóm điều khoản", "Trích dẫn gốc", "Giải thích rủi ro", "Đề xuất chỉnh sửa"))
      c.riskAlerts.forEach { r ->
        add(listOf(r.severity, r.category, r.clauseQuote, r.riskExplanation, r.suggestedRevision))
      }
    }
    val sheet2Rows = buildList<List<String>> {
      add(listOf("Mục/Điều", "Tên điều khoản", "Nội dung tóm tắt"))
      c.keyClauses.forEach { k -> add(listOf(k.sectionRef, k.title, k.summary)) }
      add(emptyList())
      add(listOf("GỢI Ý THƯƠNG LƯỢNG"))
      c.negotiationTips.forEach { add(listOf(it)) }
    }
    return writeTwoSheetXlsx(context, "SoiHopDong", "CanhBaoRuiRo", sheet1Rows, "DieuKhoanChinh", sheet2Rows)
  }

  private fun exportTranslationXlsx(context: Context, translation: BilingualTranslationResult?): File {
    val t = translation ?: error("Chưa có kết quả Dịch Song ngữ.")
    val sheet1Rows = buildList<List<String>> {
      add(listOf("Tiêu đề", t.documentTitle))
      add(listOf("Chiều dịch", "${t.detectedSourceLanguage} -> ${t.targetLanguage}"))
      add(emptyList())
      add(listOf("Mục", "Văn bản gốc", "Bản dịch giữ nguyên ý", "Ghi chú thuật ngữ"))
      t.segments.forEach { seg ->
        add(listOf(seg.section, seg.sourceText, seg.translatedText, seg.terminologyNotes))
      }
    }
    val sheet2Rows = buildList<List<String>> {
      add(listOf("Toàn văn bản dịch"))
      t.fullTranslatedText.lines().forEach { line ->
        if (line.isNotBlank()) add(listOf(line))
      }
    }
    return writeTwoSheetXlsx(context, "DichSongNgu", "DoiChieuSongNgu", sheet1Rows, "ToanVanBanDich", sheet2Rows)
  }

  private fun writeTwoSheetXlsx(
    context: Context,
    filePrefix: String,
    sheet1Name: String,
    sheet1Rows: List<List<String>>,
    sheet2Name: String,
    sheet2Rows: List<List<String>>,
  ): File {
    val outFile = File(exportDir(context), timestampName(filePrefix, "xlsx"))
    FileOutputStream(outFile).use { fos ->
      writeTwoSheetXlsxToStream(fos, sheet1Name, sheet1Rows, sheet2Name, sheet2Rows)
    }
    return outFile
  }

  internal fun writeTwoSheetXlsxToStream(
    out: java.io.OutputStream,
    sheet1Name: String,
    sheet1Rows: List<List<String>>,
    sheet2Name: String,
    sheet2Rows: List<List<String>>,
  ) {
    val s1 = buildStyledSimpleSheet(sheet1Name, sheet1Rows)
    val s2 = buildStyledSimpleSheet(sheet2Name, sheet2Rows)
    writeStyledXlsxToStream(out, listOf(s1, s2), fontFamily = "Arial")
  }

  internal fun writeLayoutXlsxToStream(
    out: java.io.OutputStream,
    layout: DocumentLayout,
    sheet1Name: String = "NoiDungGoc",
    sheet2Name: String = "KiemToanAI",
    sheet2Rows: List<List<String>> = emptyList(),
  ) {
    val s1 = buildLayoutSheetSpec(sheet1Name, layout)
    val s2 = buildStyledSimpleSheet(sheet2Name, sheet2Rows.ifEmpty { listOf(listOf("Trạng thái", "Hoàn tất")) }, landscape = true)
    writeStyledXlsxToStream(out, listOf(s1, s2), fontFamily = layout.fontFamily)
  }

  private fun writeStyledXlsxToStream(
    out: java.io.OutputStream,
    sheets: List<XlsxSheetSpec>,
    fontFamily: String = "Arial",
  ) {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val safeSheets = sheets.ifEmpty { listOf(XlsxSheetSpec("Sheet1", emptyList(), listOf(18.0))) }
    ZipOutputStream(out).use { zip ->
      val sheetOverrides =
        safeSheets.indices.joinToString("\n") { i ->
          """  <Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
      zip.putXml(
        "[Content_Types].xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
$sheetOverrides
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>""",
      )
      zip.putXml(
        "_rels/.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""",
      )
      val sheetRels =
        safeSheets.indices.joinToString("\n") { i ->
          """  <Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>"""
        }
      val styleRelId = "rId${safeSheets.size + 1}"
      zip.putXml(
        "xl/_rels/workbook.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
$sheetRels
  <Relationship Id="$styleRelId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""",
      )
      val sheetTags =
        safeSheets.mapIndexed { i, sh ->
          val cleanName = sh.name.replace(Regex("[\\\\/*?:\\[\\]]"), "").take(31).ifBlank { "Sheet${i + 1}" }
          """    <sheet name="${escapeXml(cleanName)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>"""
        }.joinToString("\n")
      zip.putXml(
        "xl/workbook.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
$sheetTags
  </sheets>
</workbook>""",
      )
      zip.putXml(
        "xl/styles.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="4">
    <font><sz val="11"/><name val="$safeFont"/></font>
    <font><b/><sz val="11"/><name val="$safeFont"/></font>
    <font><b/><sz val="14"/><color rgb="FF0F172A"/><name val="$safeFont"/></font>
    <font><i/><sz val="10"/><color rgb="FF475569"/><name val="$safeFont"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDCE6F1"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF1F5F9"/><bgColor indexed="64"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FF64748B"/></left>
      <right style="thin"><color rgb="FF64748B"/></right>
      <top style="thin"><color rgb="FF64748B"/></top>
      <bottom style="thin"><color rgb="FF64748B"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="12">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="1" fillId="3" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="1" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="1" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment horizontal="right" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
  </cellXfs>
</styleSheet>""",
      )
      safeSheets.forEachIndexed { idx, spec ->
        zip.putXml("xl/worksheets/sheet${idx + 1}.xml", buildStyledWorksheetXml(spec))
      }
    }
  }

  private fun buildStyledWorksheetXml(spec: XlsxSheetSpec): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
    sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
    sb.append("""<sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>""")
    if (spec.colWidths.isNotEmpty()) {
      sb.append("<cols>")
      spec.colWidths.forEachIndexed { i, w ->
        val colIdx = i + 1
        val wFmt = String.format(Locale.US, "%.2f", w.coerceIn(10.0, 50.0))
        sb.append("""<col min="$colIdx" max="$colIdx" width="$wFmt" customWidth="1"/>""")
      }
      sb.append("</cols>")
    }
    sb.append("<sheetData>")
    spec.rows.forEachIndexed { rIdx, row ->
      val rowNum = rIdx + 1
      val htAttr =
        row.heightPt?.let { h ->
          """ ht="${String.format(Locale.US, "%.1f", h.coerceIn(14.0, 140.0))}" customHeight="1""""
        }.orEmpty()
      sb.append("""<row r="$rowNum"$htAttr>""")
      row.cells.forEachIndexed { cIdx, cell ->
        val colRef = columnLetter(cIdx) + rowNum
        if (cell.numericValue != null) {
          sb.append("""<c r="$colRef" s="${cell.styleIdx}" t="n"><v>${cell.numericValue}</v></c>""")
        } else {
          sb.append("""<c r="$colRef" s="${cell.styleIdx}" t="inlineStr"><is><t xml:space="preserve">${escapeXml(cell.text)}</t></is></c>""")
        }
      }
      sb.append("</row>")
    }
    sb.append("</sheetData>")
    if (spec.merges.isNotEmpty()) {
      sb.append("""<mergeCells count="${spec.merges.size}">""")
      spec.merges.forEach { ref -> sb.append("""<mergeCell ref="$ref"/>""") }
      sb.append("</mergeCells>")
    }
    val orient = if (spec.landscape) "landscape" else "portrait"
    sb.append("""<pageSetup paperSize="9" orientation="$orient" fitToWidth="1" fitToHeight="0"/>""")
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun columnLetter(index: Int): String {
    var i = index
    val sb = StringBuilder()
    while (i >= 0) {
      sb.append(('A' + (i % 26)))
      i = (i / 26) - 1
    }
    return sb.reverse().toString()
  }

  // -------------------- 3. WORD (.docx) --------------------
  internal data class DocxEmbeddedImage(
    val rId: String,
    val mediaName: String,
    val pngBytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
  )

  /**
   * Pure-Kotlin pixel filter for official stamps (red) & handwritten signatures (blue/purple):
   * When a cropped signature box contains colored ink (>= 0.2% colored pixels), erases neutral
   * black/gray printed text (e.g. duplicated "KT. BỘ TRƯỞNG", "Trần Văn Thuấn", clipped body lines)
   * while preserving 100% of the red stamp & blue signature strokes with a 2px anti-alias halo.
   * Returns a tight crop bounds [minX, minY, maxX, maxY] and mutates [pixels] in-place, or null
   * if the crop is monochrome (B&W scan) so the original crop is preserved untouched.
   */
  internal fun isolateColoredStampPixels(pixels: IntArray, width: Int, height: Int): IntArray? {
    val total = width * height
    if (total <= 0 || pixels.size < total) return null
    val colored = BooleanArray(total)
    var coloredCount = 0
    for (i in 0 until total) {
      val c = pixels[i]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      val maxC = max(r, max(g, b))
      val minC = min(r, min(g, b))
      val chroma = maxC - minC
      // Explicit true-color hue check (red/crimson stamp, blue/navy/indigo/violet pen, or green stamp).
      // Completely rejects warm yellow/cream scanned paper AND yellowish anti-alias fringes around
      // black printed text or black-ink signatures so monochrome signatures stay 100% unbroken!
      val isRedInk = r - g >= 26 && r - b >= 30
      val isBlueVioletInk = b - r >= 22 && b - g >= 12
      val isGreenInk = g - r >= 24 && g - b >= 24
      if ((isRedInk || isBlueVioletInk || isGreenInk) && chroma >= 22 && minC < 225) {
        colored[i] = true
        coloredCount++
      }
    }
    // A real stamp/signature covers 0.2%..45% of the expanded box; >45% means tinted paper background!
    if (coloredCount < max(25, (total * 0.002f).toInt()) || coloredCount > (total * 0.45f).toInt()) return null

    // 3px dilation halo so anti-aliased edges and thin dark-blue pen strokes stay 100% continuous
    val keep = BooleanArray(total)
    var minX = width
    var minY = height
    var maxX = -1
    var maxY = -1
    for (y in 0 until height) {
      val rowOff = y * width
      for (x in 0 until width) {
        if (!colored[rowOff + x]) continue
        val y0 = max(0, y - 3)
        val y1 = min(height - 1, y + 3)
        val x0 = max(0, x - 3)
        val x1 = min(width - 1, x + 3)
        for (ny in y0..y1) {
          val nOff = ny * width
          for (nx in x0..x1) {
            keep[nOff + nx] = true
          }
        }
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
      }
    }
    if (maxX <= minX || maxY <= minY) return null

    for (i in 0 until total) {
      if (!keep[i]) {
        pixels[i] = 0xFFFFFFFF.toInt()
      }
    }
    val pad = 6
    return intArrayOf(
      (minX - pad).coerceAtLeast(0),
      (minY - pad).coerceAtLeast(0),
      (maxX + pad).coerceAtMost(width - 1),
      (maxY + pad).coerceAtMost(height - 1),
    )
  }

  private fun cropPageRegionToPng(
    pages: List<ScannedPage>,
    pageIndex: Int,
    bbox: List<Int>,
    isolateColoredStamp: Boolean = false,
  ): Triple<ByteArray, Int, Int>? {
    if (pages.isEmpty() || bbox.size != 4) return null
    val page = pages.getOrNull(pageIndex.coerceIn(0, pages.lastIndex)) ?: return null
    val path = page.processedPath.ifBlank { page.originalPath }
    val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
    try {
      val bw = bmp.width
      val bh = bmp.height
      if (bw < 32 || bh < 32) return null
      val yMinNorm = min(bbox[0], bbox[2]).coerceIn(0, 1000)
      val xMinNorm = min(bbox[1], bbox[3]).coerceIn(0, 1000)
      val yMaxNorm = max(bbox[0], bbox[2]).coerceIn(0, 1000)
      val xMaxNorm = max(bbox[1], bbox[3]).coerceIn(0, 1000)
      if (yMaxNorm - yMinNorm < 12 || xMaxNorm - xMinNorm < 12) return null

      // Use tight 0.8% padding for signatures/stamps & compact barcodes (height < 22% of page)
      // so crops NEVER bleed into adjacent printed lines (e.g. "PHIẾU XUẤT KHO", "Người bán hàng").
      // Keep 2.5% padding for larger technical diagrams/figures so callout labels stay intact.
      val isCompactElement = isolateColoredStamp || (yMaxNorm - yMinNorm) < 220
      val padX = (bw * if (isCompactElement) 0.008f else 0.025f).roundToInt()
      val padY = (bh * if (isCompactElement) 0.008f else 0.022f).roundToInt()
      val x0 = ((xMinNorm / 1000f) * bw - padX).roundToInt().coerceIn(0, bw - 2)
      val y0 = ((yMinNorm / 1000f) * bh - padY).roundToInt().coerceIn(0, bh - 2)
      val x1 = ((xMaxNorm / 1000f) * bw + padX).roundToInt().coerceIn(x0 + 1, bw)
      val y1 = ((yMaxNorm / 1000f) * bh + padY).roundToInt().coerceIn(y0 + 1, bh)
      val cropW = x1 - x0
      val cropH = y1 - y0
      if (cropW < 16 || cropH < 16) return null

      var isolatedBmp: android.graphics.Bitmap? = null
      if (isolateColoredStamp) {
        // Gemini often boxes only the round red stamp and stops short of a long blue signature
        // flourish extending toward the page edge. Since isolateColoredStampPixels erases all
        // black printed text and auto-trims tightly to colored ink, safely search to the full
        // right/left margin of the column!
        val expPadX = (bw * 0.14f).roundToInt()
        val expPadY = (bh * 0.06f).roundToInt()
        val rawEx0 = ((xMinNorm / 1000f) * bw - expPadX).roundToInt()
        val rawEx1 = ((xMaxNorm / 1000f) * bw + expPadX).roundToInt()
        val isRightHalf = xMinNorm >= 380
        val isLeftHalf = xMaxNorm <= 620
        val ex0 = (if (isLeftHalf) min(rawEx0, (bw * 0.02f).roundToInt()) else rawEx0).coerceIn(0, bw - 2)
        val ex1 = (if (isRightHalf) max(rawEx1, (bw * 0.98f).roundToInt()) else rawEx1).coerceIn(ex0 + 1, bw)
        val ey0 = ((yMinNorm / 1000f) * bh - expPadY).roundToInt().coerceIn(0, bh - 2)
        val ey1 = ((yMaxNorm / 1000f) * bh + expPadY).roundToInt().coerceIn(ey0 + 1, bh)
        val ew = ex1 - ex0
        val eh = ey1 - ey0
        if (ew >= 16 && eh >= 16) {
          val expanded = android.graphics.Bitmap.createBitmap(bmp, ex0, ey0, ew, eh)
          try {
            val pixels = IntArray(ew * eh)
            expanded.getPixels(pixels, 0, ew, 0, 0, ew, eh)
            val tight = isolateColoredStampPixels(pixels, ew, eh)
            if (tight != null) {
              val tw = tight[2] - tight[0] + 1
              val th = tight[3] - tight[1] + 1
              if (tw >= 16 && th >= 16) {
                val cleaned = android.graphics.Bitmap.createBitmap(ew, eh, android.graphics.Bitmap.Config.ARGB_8888)
                cleaned.setPixels(pixels, 0, ew, 0, 0, ew, eh)
                isolatedBmp = android.graphics.Bitmap.createBitmap(cleaned, tight[0], tight[1], tw, th)
                cleaned.recycle()
              }
            }
          } finally {
            if (expanded !== bmp) expanded.recycle()
          }
        }
      }

      val rawFinal = isolatedBmp ?: android.graphics.Bitmap.createBitmap(bmp, x0, y0, cropW, cropH)
      // When cropping a black-ink signature or barcode (no colored stamp isolated), whiten any
      // yellowish/gray scanned paper background to pure #FFFFFF, reject empty white boxes,
      // and auto-strip detached thin printed label lines ("Người bán hàng", "Đinh Văn Quynh")
      // above/below monochrome signatures!
      val finalBmp =
        if (isolatedBmp == null && (isolateColoredStamp || (yMaxNorm - yMinNorm) < 220)) {
          val w = rawFinal.width
          val h = rawFinal.height
          val px = IntArray(w * h)
          rawFinal.getPixels(px, 0, w, 0, 0, w, h)
          var inkCount = 0
          val rowInk = IntArray(h)
          for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
              val i = rowOff + x
              val c = px[i]
              val r = (c shr 16) and 0xFF
              val g = (c shr 8) and 0xFF
              val b = c and 0xFF
              val luma = (r * 77 + g * 150 + b * 29) shr 8
              val maxC = max(r, max(g, b))
              val minC = min(r, min(g, b))
              val sat = maxC - minC
              if (luma >= 180 && sat < 85) {
                px[i] = 0xFFFFFFFF.toInt()
              } else if (luma >= 152 && sat < 75) {
                val t = (luma - 152) / 28f
                val nr = (r + (255 - r) * t).roundToInt().coerceIn(0, 255)
                val ng = (g + (255 - g) * t).roundToInt().coerceIn(0, 255)
                val nb = (b + (255 - b) * t).roundToInt().coerceIn(0, 255)
                px[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
              } else {
                inkCount++
                rowInk[y]++
              }
            }
          }
          // Reject completely blank/empty signature placeholders (< 0.25% ink)
          if (inkCount < max(20, (w * h * 0.0025f).toInt())) {
            if (rawFinal !== bmp) rawFinal.recycle()
            return null
          }
          val whitened = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
          whitened.setPixels(px, 0, w, 0, 0, w, h)
          if (rawFinal !== bmp) rawFinal.recycle()

          // For monochrome signatures AND compact barcode strips (height < 22% of page),
          // split into vertical ink bands separated by >= 5 pure-white rows.
          // If neighboring printed lines ("PHIẾU XUẤT KHO KIÊM", "Khách hàng:", "Người bán hàng",
          // "Đinh Văn Quynh") leaked into the top/bottom of Gemini's bbox, keep ONLY the tallest
          // main band (the barcode bars or handwritten signature flourish)!
          val shouldAutoTrimBands = isolateColoredStamp || (yMaxNorm - yMinNorm) < 220
          if (shouldAutoTrimBands && h >= 36) {
            val bands = mutableListOf<IntArray>()
            var bStart = -1
            var whiteGap = 0
            val minRowInk = max(2, (w * 0.004f).toInt())
            for (y in 0 until h) {
              if (rowInk[y] >= minRowInk) {
                if (bStart < 0) bStart = y
                whiteGap = 0
              } else if (bStart >= 0) {
                whiteGap++
                if (whiteGap >= 5) {
                  bands.add(intArrayOf(bStart, y - whiteGap))
                  bStart = -1
                  whiteGap = 0
                }
              }
            }
            if (bStart >= 0) bands.add(intArrayOf(bStart, h - 1))
            if (bands.size >= 2) {
              val tallest = bands.maxByOrNull { it[1] - it[0] }!!
              val tallestH = tallest[1] - tallest[0] + 1
              if (tallestH >= (h * 0.28f).toInt() && tallestH < (h * 0.88f).toInt()) {
                val ty0 = (tallest[0] - 4).coerceAtLeast(0)
                val ty1 = (tallest[1] + 4).coerceAtMost(h - 1)
                val trimmed = android.graphics.Bitmap.createBitmap(whitened, 0, ty0, w, ty1 - ty0 + 1)
                whitened.recycle()
                trimmed
              } else {
                whitened
              }
            } else {
              whitened
            }
          } else {
            whitened
          }
        } else {
          rawFinal
        }
      try {
        val baos = java.io.ByteArrayOutputStream()
        finalBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
        return Triple(baos.toByteArray(), finalBmp.width, finalBmp.height)
      } finally {
        if (finalBmp !== bmp) finalBmp.recycle()
      }
    } finally {
      bmp.recycle()
    }
  }

  /**
   * Direct Image-to-Word (.docx) export without requiring Gemini AI OCR!
   * Ideal for personal ID cards (CCCD, Driver's License, Passport) or Original-mode scans:
   * - If exporting 2 landscape cards (e.g. front + back of CCCD), neatly places BOTH cards
   *   centered on 1 single A4 Word page (~66% width each) ready for printing or sharing!
   * - Otherwise places each scanned page cleanly at 94% printable width with page breaks.
   */
  suspend fun exportImageDocx(
    context: Context,
    pages: List<ScannedPage>,
    customFileName: String? = null,
    filePrefix: String = "ScanAI",
  ): File =
    withContext(Dispatchers.IO) {
      val contentWidthDxa = 9355
      val contentWidthEmu = contentWidthDxa.toLong() * 635L
      val embeddedImages = mutableListOf<DocxEmbeddedImage>()
      val decodedList =
        pages.mapNotNull { page ->
          val path = page.processedPath.ifBlank { page.originalPath }
          val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return@mapNotNull null
          try {
            val w = bmp.width
            val h = bmp.height
            val baos = java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
            Triple(baos.toByteArray(), w, h)
          } finally {
            bmp.recycle()
          }
        }

      val isTwoSidedIdCard =
        decodedList.size == 2 && decodedList.all { (_, w, h) -> w > h * 1.25 }

      val bodyXml = buildString {
        if (decodedList.isEmpty()) {
          append(docxParagraph("Không có ảnh scan để xuất Word.", bold = false, sizeHalfPt = 22))
        } else {
          decodedList.forEachIndexed { idx, (pngBytes, imgW, imgH) ->
            val imgNum = idx + 1
            val rId = "rIdImg$imgNum"
            val mediaName = "image$imgNum.png"
            embeddedImages.add(DocxEmbeddedImage(rId, mediaName, pngBytes, imgW, imgH))

            val widthPct = if (isTwoSidedIdCard) 68 else 94
            var widthEmu = (contentWidthEmu * widthPct) / 100L
            var heightEmu =
              (widthEmu.toDouble() * imgH.toDouble() / max(1, imgW).toDouble()).toLong().coerceAtLeast(180_000L)
            val maxHeightEmu = if (isTwoSidedIdCard) 3_800_000L else 8_600_000L
            if (heightEmu > maxHeightEmu) {
              val ratio = maxHeightEmu.toDouble() / heightEmu.toDouble()
              heightEmu = maxHeightEmu
              widthEmu = (widthEmu.toDouble() * ratio).toLong().coerceAtLeast(360_000L)
            }
            append(
              docxImageParagraph(
                rId = rId,
                docPrId = imgNum,
                name = mediaName,
                widthEmu = widthEmu,
                heightEmu = heightEmu,
                align = "CENTER",
              )
            )
            if (idx < decodedList.lastIndex) {
              if (isTwoSidedIdCard) {
                append(docxParagraph("", bold = false, sizeHalfPt = 16, spaceAfter = 180))
              } else {
                append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>\n")
              }
            }
          }
        }
      }

      val effectivePrefix = if (filePrefix == "ScanAI") "ScanAI_Word_Anh" else filePrefix
      val fileName = sanitizeCustomFileName(customFileName, "docx") ?: timestampName(effectivePrefix, "docx")
      val outFile = File(exportDir(context), fileName)
      FileOutputStream(outFile).use { fos ->
        writeDocxToStream(
          out = fos,
          bodyContentXml = bodyXml,
          landscape = false,
          fontFamily = "Times New Roman",
          embeddedImages = embeddedImages,
        )
      }
      outFile
    }

  private fun exportAuditDocx(
    context: Context,
    aiResult: AiAnalysisResult?,
    pages: List<ScannedPage> = emptyList(),
    useCorrectedText: Boolean = true,
    filePrefix: String = if (useCorrectedText) "ScanAI_Word_ScanAI_DaSua" else "ScanAI_Word_ScanAI_NguyenGoc",
  ): File {
    val data = aiResult ?: AiAnalysisResult(extractedText = "Chưa có dữ liệu AI")
    val layout = resolveDocumentLayout(data, pages, useCorrectedText)
    val fontFamily = layout.fontFamily
    val embeddedImages = mutableListOf<DocxEmbeddedImage>()
    val defaultLandscape = layout.orientation.equals("LANDSCAPE", ignoreCase = true)

    // Split layout.blocks into per-page sections separated by PAGE_BREAK so Portrait and Landscape
    // pages inside the SAME document each get their own native Word page orientation!
    val rawSections = mutableListOf<List<DocumentBlock>>()
    var currentSec = mutableListOf<DocumentBlock>()
    layout.blocks.forEach { block ->
      if (block.type.equals("PAGE_BREAK", ignoreCase = true)) {
        if (currentSec.isNotEmpty()) {
          rawSections.add(currentSec)
          currentSec = mutableListOf()
        }
      } else {
        currentSec.add(block)
      }
    }
    if (currentSec.isNotEmpty()) rawSections.add(currentSec)
    if (rawSections.isEmpty()) rawSections.add(emptyList())

    val sectionPageSpecs =
      rawSections.mapIndexed { secIdx, secBlocks ->
        val pageIdx =
          secBlocks.firstOrNull { it.pageIndex in pages.indices }?.pageIndex
            ?: secIdx.takeIf { it in pages.indices }
        val page = pageIdx?.let { pages[it] }
        val imgLandscape = if (page != null) isPageImageLandscape(page) else false
        val hasWideTable =
          secBlocks.any { b ->
            b.type.equals("TABLE", ignoreCase = true) &&
              max(b.headers.size, b.rows.maxOfOrNull { it.size } ?: 0) >= 8
          }
        val singlePageDefault = rawSections.size == 1 && defaultLandscape
        val landscapeFallback = imgLandscape || hasWideTable || singlePageDefault
        resolveWordPageSizeDxa(page, landscapeFallback)
      }

    val hasAuditNotes =
      useCorrectedText &&
        (data.auditReport.mathChecks.isNotEmpty() || data.auditReport.punctuationAndSpellingIssues.isNotEmpty())

    val bodyXml = buildString {
      rawSections.forEachIndexed { secIdx, secBlocks ->
        val (pgW, pgH, secLandscape) = sectionPageSpecs[secIdx]
        val secContentWidthDxa = (pgW - 1720).coerceAtLeast(7200)
        val blockImageResolver: (DocumentBlock) -> Triple<ByteArray, Int, Int>? = { block ->
          cropPageRegionToPng(
            pages = pages,
            pageIndex = block.pageIndex,
            bbox = block.bbox,
            isolateColoredStamp = block.type.equals("STAMP", ignoreCase = true),
          )
        }
        val spreadXml =
          if (secLandscape) {
            tryRenderLandscapeBookletSpread(
              secBlocks = secBlocks,
              fontFamily = fontFamily,
              totalWidthDxa = secContentWidthDxa,
              pageHeightDxa = pgH,
              imageResolver = blockImageResolver,
              embeddedImages = embeddedImages,
            )
          } else {
            null
          }
        if (spreadXml != null) {
          append(spreadXml)
        } else {
          append(
            renderLayoutBlocksToWordXml(
              blocks = secBlocks,
              fontFamily = fontFamily,
              contentWidthDxa = secContentWidthDxa,
              imageResolver = blockImageResolver,
              embeddedImages = embeddedImages,
            )
          )
        }
        if (secIdx < rawSections.lastIndex) {
          val (nextW, nextH, nextLandscape) = sectionPageSpecs[secIdx + 1]
          if (pgW != nextW || pgH != nextH || secLandscape != nextLandscape) {
            // Native Word section break to switch paper size (A3/A4) or Portrait <-> Landscape cleanly!
            append("<w:p><w:pPr>${buildWordSectPrXml(landscape = secLandscape, nextPageBreak = true, pageWidthDxa = pgW, pageHeightDxa = pgH)}</w:pPr></w:p>\n")
          } else {
            append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>\n")
          }
        }
      }

      // Keep Pages 1..N 100% pure replica of original document; only append AI Audit on a clean
      // separate A4 Portrait appendix page when exporting the AI-corrected version and findings exist.
      if (hasAuditNotes) {
        val (lastW, lastH, lastSecLandscape) = sectionPageSpecs.lastOrNull() ?: Triple(11906, 16838, defaultLandscape)
        if (lastSecLandscape || lastW != 11906 || lastH != 16838) {
          append("<w:p><w:pPr>${buildWordSectPrXml(landscape = lastSecLandscape, nextPageBreak = true, pageWidthDxa = lastW, pageHeightDxa = lastH)}</w:pPr></w:p>\n")
        } else {
          append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>\n")
        }
        val appendixWidthDxa = 10186
        append(docxParagraph("PHỤ LỤC: BÁO CÁO KIỂM TRA AI (${data.auditReport.overallStatus})", bold = true, sizeHalfPt = 26, align = "CENTER", fontFamily = fontFamily))
        if (data.auditReport.summary.isNotBlank()) {
          append(docxParagraph(data.auditReport.summary, bold = false, sizeHalfPt = 21, fontFamily = fontFamily))
        }
        if (data.auditReport.mathChecks.isNotEmpty()) {
          append(docxParagraph("1. Kiểm tra phép tính", bold = true, sizeHalfPt = 22, fontFamily = fontFamily, spaceBefore = 120))
          append(
            docxTable(
              headers = listOf("Kết quả", "Biểu thức", "Trên giấy", "Đúng phải là", "Giải thích"),
              rows = data.auditReport.mathChecks.map { m ->
                listOf(if (m.isCorrect) "ĐÚNG" else "SAI", m.expression, m.foundResult, m.expectedResult, m.explanation)
              },
              columnWidthsPct = listOf(12, 26, 16, 16, 30),
              columnAligns = listOf("CENTER", "LEFT", "RIGHT", "RIGHT", "LEFT"),
              fontFamily = fontFamily,
              tableWidthDxa = appendixWidthDxa,
            )
          )
        }
        if (data.auditReport.punctuationAndSpellingIssues.isNotEmpty()) {
          append(docxParagraph("2. Kiểm tra dấu câu & chính tả", bold = true, sizeHalfPt = 22, fontFamily = fontFamily, spaceBefore = 140))
          append(
            docxTable(
              headers = listOf("Mức độ", "Vị trí", "Bản gốc", "Đề xuất sửa", "Lý do"),
              rows = data.auditReport.punctuationAndSpellingIssues.map { i ->
                listOf(i.severity, i.location, i.original, i.suggested, i.reason)
              },
              columnWidthsPct = listOf(12, 16, 24, 24, 24),
              columnAligns = listOf("CENTER", "LEFT", "LEFT", "LEFT", "LEFT"),
              fontFamily = fontFamily,
              tableWidthDxa = appendixWidthDxa,
            )
          )
        }
      }
    }
    val (finalW, finalH, finalSectionLandscape) =
      if (hasAuditNotes) Triple(11906, 16838, false)
      else (sectionPageSpecs.lastOrNull() ?: resolveWordPageSizeDxa(pages.lastOrNull(), defaultLandscape))
    return writeDocx(
      context = context,
      prefix = filePrefix,
      paragraphsXml = bodyXml,
      landscape = finalSectionLandscape,
      fontFamily = fontFamily,
      embeddedImages = embeddedImages,
      pageWidthDxa = finalW,
      pageHeightDxa = finalH,
    )
  }

  /**
   * Detects Landscape 2-page Booklet Spreads (e.g. Company Profile / Hồ sơ năng lực):
   * - Case 1: Twin 3..6-column tables (Left half + Right half) -> side-by-side on 1 Landscape page!
   * - Case 2: Left 3..6-column table + Right Title/Heading & Photo(s) -> side-by-side on 1 Landscape page!
   */
  internal fun tryRenderLandscapeBookletSpread(
    secBlocks: List<DocumentBlock>,
    fontFamily: String,
    totalWidthDxa: Int,
    pageHeightDxa: Int = 11906,
    imageResolver: (DocumentBlock) -> Triple<ByteArray, Int, Int>?,
    embeddedImages: MutableList<DocxEmbeddedImage>,
  ): String? {
    if (secBlocks.isEmpty() || totalWidthDxa < 14000) return null
    val isA3OrLarger = totalWidthDxa >= 20000
    val mediumTables =
      secBlocks.filter { b ->
        b.type.equals("TABLE", ignoreCase = true) &&
          max(b.headers.size, b.rows.maxOfOrNull { it.size } ?: 0) in 3..6
      }
    val mediumMultiCols =
      secBlocks.filter { b ->
        b.type.equals("MULTI_COLUMN", ignoreCase = true) && b.columns.size in 3..6
      }

    // Case 1: Single tall 3..6-col table (>= 14 data rows) on an A3 Landscape sheet with no images
    // (e.g. Gemini merged left table STT 22..32 and right table STT 33..42 into one 21-row table).
    // Automatically split into 2 balanced side-by-side tables on the SAME A3 Landscape page!
    val singleTallA3Table =
      if (isA3OrLarger && mediumTables.size == 1 && secBlocks.size == 1 && mediumTables[0].rows.size >= 14) {
        mediumTables[0]
      } else {
        null
      }

    val nonTables =
      secBlocks.filterNot { b ->
        b.type.equals("TABLE", ignoreCase = true) ||
          (mediumTables.isEmpty() && b.type.equals("MULTI_COLUMN", ignoreCase = true) && b.columns.size in 3..6)
      }
    val isTwinTables = mediumTables.size == 2 && nonTables.isEmpty()
    val leftPrimaryBlock: DocumentBlock? =
      when {
        singleTallA3Table != null -> singleTallA3Table
        mediumTables.size == 1 -> mediumTables[0]
        mediumTables.isEmpty() && mediumMultiCols.size == 1 -> mediumMultiCols[0]
        else -> null
      }
    val isTablePlusImages =
      singleTallA3Table == null &&
        !isTwinTables &&
        leftPrimaryBlock != null &&
        nonTables.any { it.type.equals("IMAGE", ignoreCase = true) }

    if (singleTallA3Table == null && !isTwinTables && !isTablePlusImages) return null

    val gapDxa = if (isA3OrLarger) 480 else 318
    val halfW = (totalWidthDxa - gapDxa) / 2
    val spreadTablePt = if (isA3OrLarger) 9 else 7

    val compactLeft: List<DocumentBlock>
    val compactRight: List<DocumentBlock>
    if (singleTallA3Table != null) {
      val splitAt = (singleTallA3Table.rows.size + 1) / 2
      compactLeft = listOf(singleTallA3Table.copy(rows = singleTallA3Table.rows.take(splitAt), fontSizePt = spreadTablePt))
      compactRight = listOf(singleTallA3Table.copy(rows = singleTallA3Table.rows.drop(splitAt), fontSizePt = spreadTablePt))
    } else if (isTwinTables) {
      compactLeft = listOf(mediumTables[0].copy(fontSizePt = spreadTablePt))
      compactRight = listOf(mediumTables[1].copy(fontSizePt = spreadTablePt))
    } else {
      compactLeft = listOf(leftPrimaryBlock!!.copy(fontSizePt = spreadTablePt))
      // Merge multiple split/clipped right-half IMAGE blocks (e.g. a 2x2 grid of contract photos
      // that Gemini sliced horizontally or clipped at x=800) into ONE clean unified IMAGE covering
      // the full right half so NOTHING is clipped and Page 2 never overflows onto Page 3!
      val rightImages = nonTables.filter { it.type.equals("IMAGE", ignoreCase = true) && it.bbox.size == 4 }
      val rightTextBlocks = nonTables.filterNot { it.type.equals("IMAGE", ignoreCase = true) }
      val mergedRightImages =
        if (rightImages.isNotEmpty() && rightImages.all { min(it.bbox[1], it.bbox[3]) >= 420 }) {
          val uYMin = rightImages.minOf { min(it.bbox[0], it.bbox[2]) }
          val uYMax = rightImages.maxOf { max(it.bbox[0], it.bbox[2]) }
          val uXMin = rightImages.minOf { min(it.bbox[1], it.bbox[3]) }.coerceAtMost(530)
          val uXMax = rightImages.maxOf { max(it.bbox[1], it.bbox[3]) }.coerceAtLeast(975)
          listOf(
            rightImages.first().copy(
              bbox = listOf(uYMin, uXMin, uYMax, uXMax),
              widthPercent = 96,
              align = "CENTER",
            )
          )
        } else {
          val imgPct = if (rightImages.size >= 2) 86 else 96
          rightImages.map { it.copy(widthPercent = imgPct) }
        }
      compactRight = rightTextBlocks + mergedRightImages
    }
    // Scale max image height cleanly to actual page height leaving room for titles above
    // (~8.3 in on A3 Landscape, ~4.8 in on A4 Landscape) so right column NEVER overflows to Page 3!
    val spreadMaxImgHeightEmu = ((pageHeightDxa - 3600).coerceAtLeast(5600).toLong() * 635L)
    val leftXml =
      renderLayoutBlocksToWordXml(
        blocks = compactLeft,
        fontFamily = fontFamily,
        contentWidthDxa = halfW,
        imageResolver = imageResolver,
        embeddedImages = embeddedImages,
        maxImageHeightEmuOverride = spreadMaxImgHeightEmu,
      )
    val rightXml =
      renderLayoutBlocksToWordXml(
        blocks = compactRight,
        fontFamily = fontFamily,
        contentWidthDxa = halfW,
        imageResolver = imageResolver,
        embeddedImages = embeddedImages,
        maxImageHeightEmuOverride = spreadMaxImgHeightEmu,
      )
    val trailingP = "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr></w:p>\n"
    return buildString {
      append("<w:tbl><w:tblPr>")
      append("<w:tblW w:w=\"$totalWidthDxa\" w:type=\"dxa\"/>")
      append("<w:tblBorders>")
      append("<w:top w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:left w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:bottom w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:right w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:insideH w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:insideV w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("</w:tblBorders>")
      append("<w:tblCellMar><w:top w:w=\"0\" w:type=\"dxa\"/><w:left w:w=\"0\" w:type=\"dxa\"/><w:bottom w:w=\"0\" w:type=\"dxa\"/><w:right w:w=\"0\" w:type=\"dxa\"/></w:tblCellMar>")
      append("</w:tblPr>")
      append("<w:tblGrid><w:gridCol w:w=\"$halfW\"/><w:gridCol w:w=\"$gapDxa\"/><w:gridCol w:w=\"$halfW\"/></w:tblGrid>")
      append("<w:tr>")
      append("<w:tc><w:tcPr><w:tcW w:w=\"$halfW\" w:type=\"dxa\"/><w:vAlign w:val=\"top\"/></w:tcPr>$leftXml$trailingP</w:tc>")
      append("<w:tc><w:tcPr><w:tcW w:w=\"$gapDxa\" w:type=\"dxa\"/></w:tcPr>$trailingP</w:tc>")
      append("<w:tc><w:tcPr><w:tcW w:w=\"$halfW\" w:type=\"dxa\"/><w:vAlign w:val=\"top\"/></w:tcPr>$rightXml$trailingP</w:tc>")
      append("</w:tr></w:tbl>\n")
    }
  }

  internal fun renderLayoutBlocksToWordXml(
    blocks: List<DocumentBlock>,
    fontFamily: String = "Times New Roman",
    contentWidthDxa: Int = 9355,
    imageResolver: ((DocumentBlock) -> Triple<ByteArray, Int, Int>?)? = null,
    embeddedImages: MutableList<DocxEmbeddedImage>? = null,
    maxImageHeightEmuOverride: Long? = null,
  ): String {
    if (blocks.isEmpty()) {
      return docxParagraph("Không có nội dung", bold = false, sizeHalfPt = 22, fontFamily = fontFamily)
    }
    return buildString {
      var lastEmittedTable = false
      blocks.forEach { block ->
        val szHalf = (block.fontSizePt.coerceIn(8, 36)) * 2
        // Skip standalone page-number paragraphs ("2", "3", ..., "9") from multi-page PDF headers
        if (
          (block.type.equals("PARAGRAPH", ignoreCase = true) || block.type.equals("HEADING", ignoreCase = true)) &&
            Regex("^\\d{1,3}$").matches(block.text.trim())
        ) {
          return@forEach
        }
        val isTableBlock =
          block.type.equals("TWO_COLUMN", ignoreCase = true) ||
            block.type.equals("MULTI_COLUMN", ignoreCase = true) ||
            (block.type.equals("TABLE", ignoreCase = true) && block.tableTitle.isBlank())
        // OOXML rule: two consecutive <w:tbl> elements without a <w:p> between them get merged
        // into ONE single table by Microsoft Word (causing borderless TWO_COLUMN headers to inherit
        // borders from the data TABLE right below!). Always separate consecutive tables with a thin <w:p>.
        if (isTableBlock && lastEmittedTable) {
          append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"40\"/></w:pPr></w:p>\n")
        }
        when (block.type.uppercase()) {
          "TITLE" -> {
            if (block.text.isNotBlank()) {
              append(
                docxParagraph(
                  text = block.text,
                  bold = true,
                  sizeHalfPt = max(26, szHalf),
                  align = block.align.ifBlank { "CENTER" },
                  italic = block.italic,
                  underline = block.underline,
                  fontFamily = fontFamily,
                  spaceBefore = 120,
                  spaceAfter = 120,
                  textColor = block.textColor,
                  borderColor = block.borderColor,
                  fillColor = block.fillColor,
                )
              )
            }
          }
          "HEADING" -> {
            if (block.text.isNotBlank()) {
              append(
                docxParagraph(
                  text = block.text,
                  bold = true,
                  sizeHalfPt = max(22, szHalf),
                  align = block.align.ifBlank { "LEFT" },
                  italic = block.italic,
                  underline = block.underline,
                  fontFamily = fontFamily,
                  spaceBefore = 140,
                  spaceAfter = 60,
                  textColor = block.textColor,
                  borderColor = block.borderColor,
                  fillColor = block.fillColor,
                )
              )
            }
          }
          "SUBHEADING" -> {
            if (block.text.isNotBlank()) {
              append(
                docxParagraph(
                  text = block.text,
                  bold = block.bold || true,
                  sizeHalfPt = max(20, szHalf),
                  align = block.align.ifBlank { "LEFT" },
                  italic = block.italic,
                  underline = block.underline,
                  fontFamily = fontFamily,
                  spaceBefore = 80,
                  spaceAfter = 40,
                  textColor = block.textColor,
                  borderColor = block.borderColor,
                  fillColor = block.fillColor,
                )
              )
            }
          }
          "TWO_COLUMN" -> {
            val colWidthDxa = contentWidthDxa / 2
            val leftImgXml =
              resolveColumnImageXml(
                bbox = block.leftImageBbox,
                pageIndex = block.pageIndex,
                align = block.leftAlign.ifBlank { "CENTER" },
                colWidthDxa = colWidthDxa,
                imageResolver = imageResolver,
                embeddedImages = embeddedImages,
                isSignatureStamp = block.leftLines.isNotEmpty(),
              )
            val rightImgXml =
              resolveColumnImageXml(
                bbox = block.rightImageBbox,
                pageIndex = block.pageIndex,
                align = block.rightAlign.ifBlank { "CENTER" },
                colWidthDxa = colWidthDxa,
                imageResolver = imageResolver,
                embeddedImages = embeddedImages,
                isSignatureStamp = block.rightLines.isNotEmpty(),
              )
            append(
              docxTwoColumn(
                leftLines = block.leftLines,
                rightLines = block.rightLines,
                leftAlign = block.leftAlign,
                rightAlign = block.rightAlign,
                bold = block.bold,
                italic = block.italic,
                sizeHalfPt = szHalf,
                fontFamily = fontFamily,
                tableWidthDxa = contentWidthDxa,
                leftImageXml = leftImgXml,
                rightImageXml = rightImgXml,
                textColor = block.textColor,
                borderColor = block.borderColor,
                fillColor = block.fillColor,
                columnWidthsPct = block.columnWidthsPct,
              )
            )
          }
          "MULTI_COLUMN" -> {
            val colCount = max(block.columns.size, block.columnImageBboxes.size).coerceIn(1, 5)
            val colWidths = computeProportionalColumnWidths(colCount, block.columnWidthsPct, contentWidthDxa)
            val colImages =
              List(colCount) { idx ->
                val bbox = block.columnImageBboxes.getOrNull(idx).orEmpty()
                val align = block.columnAligns.getOrNull(idx).orEmpty().ifBlank { "LEFT" }
                resolveColumnImageXml(
                  bbox = bbox,
                  pageIndex = block.pageIndex,
                  align = align,
                  colWidthDxa = colWidths[idx],
                  imageResolver = imageResolver,
                  embeddedImages = embeddedImages,
                  isSignatureStamp = false,
                )
              }
            append(
              docxMultiColumn(
                columns = List(colCount) { idx -> block.columns.getOrNull(idx).orEmpty() },
                columnWidthsDxa = colWidths,
                columnAligns = block.columnAligns,
                columnImagesXml = colImages,
                columnBorderColors = block.columnBorderColors,
                bold = block.bold,
                italic = block.italic,
                sizeHalfPt = szHalf,
                fontFamily = fontFamily,
                tableWidthDxa = contentWidthDxa,
                textColor = block.textColor,
                borderColor = block.borderColor,
                fillColor = block.fillColor,
              )
            )
          }
          "KEY_VALUE" -> {
            append(
              docxKeyValueParagraph(
                label = block.label,
                value = block.value,
                valueBold = block.bold,
                align = block.align,
                sizeHalfPt = szHalf,
                fontFamily = fontFamily,
                textColor = block.textColor,
              )
            )
          }
          "TABLE" -> {
            if (block.tableTitle.isNotBlank()) {
              append(
                docxParagraph(
                  text = block.tableTitle,
                  bold = true,
                  sizeHalfPt = 22,
                  align = "LEFT",
                  fontFamily = fontFamily,
                  spaceBefore = 100,
                  spaceAfter = 40,
                  textColor = block.textColor,
                )
              )
            }
            val tableColCount = max(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0)
            val tableSizeHalfPt =
              when {
                tableColCount >= 10 -> 15 // 7.5pt for ultra-wide 10-12 column landscape tables (EMS-COD)
                tableColCount >= 8 -> 16 // 8pt for wide 8-9 column tables so numbers/dates never wrap mid-word
                tableColCount >= 6 -> 18 // 9pt for medium-wide tables
                block.fontSizePt != 11 -> szHalf
                else -> 19 // 9.5pt compact default for standard invoice/warranty tables
              }
            append(
              docxTable(
                headers = block.headers,
                rows = block.rows,
                columnWidthsPct = block.columnWidthsPct,
                columnAligns = block.columnAligns,
                fontFamily = fontFamily,
                tableWidthDxa = contentWidthDxa,
                borderless = block.borderless,
                borderColor = block.borderColor,
                fillColor = block.fillColor,
                textColor = block.textColor,
                sizeHalfPt = tableSizeHalfPt,
              )
            )
          }
          "BULLET" -> {
            if (block.text.isNotBlank()) {
              val trimmedBullet = block.text.trim()
              val alreadyPrefixed =
                trimmedBullet.startsWith("•") ||
                  trimmedBullet.startsWith("-") ||
                  trimmedBullet.startsWith("+") ||
                  trimmedBullet.startsWith("*") ||
                  Regex("^[a-zA-Z0-9]{1,3}[).]\\s+").containsMatchIn(trimmedBullet)
              append(
                docxParagraph(
                  text = if (alreadyPrefixed) trimmedBullet else "• $trimmedBullet",
                  bold = block.bold,
                  sizeHalfPt = szHalf,
                  align = block.align.ifBlank { "LEFT" },
                  italic = block.italic,
                  underline = block.underline,
                  fontFamily = fontFamily,
                  indentLeftDxa = 280,
                  spaceAfter = 35,
                  textColor = block.textColor,
                )
              )
            }
          }
          "IMAGE" -> {
            val resolved = imageResolver?.invoke(block)
            if (resolved != null && embeddedImages != null) {
              val (pngBytes, cropW, cropH) = resolved
              val imgIdx = embeddedImages.size + 1
              val rId = "rIdImg$imgIdx"
              val mediaName = "image$imgIdx.png"
              embeddedImages.add(DocxEmbeddedImage(rId, mediaName, pngBytes, cropW, cropH))

              val contentWidthEmu = contentWidthDxa.toLong() * 635L
              val bboxHeightNorm =
                if (block.bbox.size == 4) abs(block.bbox[2] - block.bbox[0]) else 300
              val isCompactStrip = bboxHeightNorm < 180
              val bboxWidthPct =
                if (block.bbox.size == 4) {
                  ((max(block.bbox[1], block.bbox[3]) - min(block.bbox[1], block.bbox[3])) / 10).coerceIn(20, 95)
                } else {
                  60
                }
              val rawEffectivePct =
                if (block.widthPercent in 15..98) block.widthPercent else bboxWidthPct
              val effectivePct =
                if (isCompactStrip) min(rawEffectivePct, 36) else rawEffectivePct
              var widthEmu = (contentWidthEmu * effectivePct) / 100L
              var heightEmu =
                (widthEmu.toDouble() * cropH.toDouble() / max(1, cropW).toDouble()).toLong().coerceAtLeast(180_000L)
              val maxHeightEmu =
                when {
                  isCompactStrip -> 660_000L
                  maxImageHeightEmuOverride != null -> maxImageHeightEmuOverride
                  contentWidthDxa <= 7600 -> 5_100_000L
                  else -> 6_800_000L
                }
              if (heightEmu > maxHeightEmu) {
                val ratio = maxHeightEmu.toDouble() / heightEmu.toDouble()
                heightEmu = maxHeightEmu
                widthEmu = (widthEmu.toDouble() * ratio).toLong().coerceAtLeast(360_000L)
              }
              append(
                docxImageParagraph(
                  rId = rId,
                  docPrId = imgIdx,
                  name = mediaName,
                  widthEmu = widthEmu,
                  heightEmu = heightEmu,
                  align = block.align.ifBlank { "CENTER" },
                )
              )
              if (block.caption.isNotBlank()) {
                append(
                  docxParagraph(
                    text = block.caption,
                    bold = false,
                    sizeHalfPt = 20,
                    align = block.align.ifBlank { "CENTER" },
                    italic = true,
                    fontFamily = fontFamily,
                    spaceBefore = 20,
                    spaceAfter = 45,
                  )
                )
              }
            }
          }
          "DIVIDER" -> {
            append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"4\" w:color=\"94A3B8\"/></w:pBdr><w:spacing w:before=\"60\" w:after=\"80\"/></w:pPr></w:p>\n")
          }
          "PAGE_BREAK" -> {
            append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>\n")
          }
          else -> {
            if (block.text.isNotBlank()) {
              val tocMatch = tocLeaderRegex.matchEntire(block.text.trim())
              if (tocMatch != null) {
                val tocTitle = tocMatch.groupValues[1].trim()
                val tocPage = tocMatch.groupValues[2].trim()
                val isSubItem =
                  !block.bold &&
                    !tocTitle.startsWith("Chapter", ignoreCase = true) &&
                    !tocTitle.startsWith("Chương", ignoreCase = true) &&
                    !tocTitle.startsWith("Phần", ignoreCase = true)
                append(
                  docxTocLeaderParagraph(
                    title = tocTitle,
                    pageNum = tocPage,
                    bold = block.bold,
                    sizeHalfPt = szHalf,
                    fontFamily = fontFamily,
                    tabStopDxa = contentWidthDxa,
                    indentLeftDxa = if (isSubItem) 360 else 0,
                  )
                )
              } else {
                append(
                  docxParagraph(
                    text = block.text,
                    bold = block.bold,
                    sizeHalfPt = szHalf,
                    align = block.align.ifBlank { "LEFT" },
                    italic = block.italic,
                    underline = block.underline,
                    fontFamily = fontFamily,
                    spaceAfter = 45,
                    firstLineIndentDxa = if (block.firstLineIndent) 567 else 0,
                    textColor = block.textColor,
                    borderColor = block.borderColor,
                    fillColor = block.fillColor,
                  )
                )
              }
            }
          }
        }
        lastEmittedTable =
          block.type.equals("TWO_COLUMN", ignoreCase = true) ||
            block.type.equals("MULTI_COLUMN", ignoreCase = true) ||
            block.type.equals("TABLE", ignoreCase = true)
      }
    }
  }

  private fun exportContractDocx(context: Context, contract: ContractReviewResult?): File {
    val c = contract ?: error("Chưa có kết quả Soi Hợp đồng.")
    val paragraphs = buildString {
      append(docxParagraph("BÁO CÁO SOI HỢP ĐỒNG AI", bold = true, sizeHalfPt = 32))
      append(docxParagraph("${c.contractTitle} — Rủi ro tổng thể: ${c.overallRiskLevel}", bold = true, sizeHalfPt = 24))
      if (c.parties.isNotEmpty()) {
        append(docxParagraph("Các bên tham gia: ${c.parties.joinToString("; ")}", false, 22))
      }
      append(docxParagraph("", false, 20))
      append(docxParagraph("1. TÓM TẮT ĐIỀU KHOẢN CHÍNH", bold = true, sizeHalfPt = 26))
      append(docxParagraph(c.executiveSummary, false, 22))
      c.keyClauses.forEach { clause ->
        append(docxParagraph("• [${clause.sectionRef}] ${clause.title}: ${clause.summary}", false, 21))
      }
      append(docxParagraph("", false, 20))
      append(docxParagraph("2. CẢNH BÁO ĐIỀU KHOẢN BẤT LỢI (${c.riskAlerts.size})", bold = true, sizeHalfPt = 26))
      c.riskAlerts.forEachIndexed { idx, r ->
        append(docxParagraph("${idx + 1}. [${r.severity}] ${r.category}", bold = true, sizeHalfPt = 22))
        append(docxParagraph("   Trích dẫn: \"${r.clauseQuote}\"", false, 20))
        append(docxParagraph("   Rủi ro: ${r.riskExplanation}", false, 20))
        append(docxParagraph("   Đề xuất chỉnh sửa: ${r.suggestedRevision}", false, 20))
      }
      if (c.negotiationTips.isNotEmpty()) {
        append(docxParagraph("", false, 20))
        append(docxParagraph("3. GỢI Ý THƯƠNG LƯỢNG", bold = true, sizeHalfPt = 26))
        c.negotiationTips.forEach { tip -> append(docxParagraph("• $tip", false, 21)) }
      }
    }
    return writeDocx(context, "ScanAI_SoiHopDong", paragraphs)
  }

  private fun exportTranslationDocx(context: Context, translation: BilingualTranslationResult?): File {
    val t = translation ?: error("Chưa có kết quả Dịch Song ngữ.")
    val paragraphs = buildString {
      append(docxParagraph(t.documentTitle, bold = true, sizeHalfPt = 32))
      append(docxParagraph("Bản dịch song ngữ (${t.detectedSourceLanguage} → ${t.targetLanguage})", bold = true, sizeHalfPt = 22))
      if (t.summary.isNotBlank()) append(docxParagraph("Tóm tắt: ${t.summary}", false, 21))
      append(docxParagraph("", false, 20))
      append(docxParagraph("1. ĐỐI CHIẾU SONG NGỮ TỪNG ĐOẠN", bold = true, sizeHalfPt = 26))
      t.segments.forEach { seg ->
        if (seg.section.isNotBlank()) append(docxParagraph(seg.section, bold = true, sizeHalfPt = 22))
        append(docxParagraph("[Gốc] ${seg.sourceText}", false, 21))
        append(docxParagraph("[Dịch] ${seg.translatedText}", false, 21))
        if (seg.terminologyNotes.isNotBlank()) {
          append(docxParagraph("Ghi chú thuật ngữ: ${seg.terminologyNotes}", false, 19))
        }
        append(docxParagraph("", false, 16))
      }
      append(docxParagraph("2. TOÀN VĂN BẢN DỊCH HOÀN CHỈNH", bold = true, sizeHalfPt = 26))
      t.fullTranslatedText.lines().forEach { line ->
        append(docxParagraph(line, false, 22))
      }
    }
    return writeDocx(context, "ScanAI_DichSongNgu", paragraphs)
  }

  private fun writeDocx(
    context: Context,
    prefix: String,
    paragraphsXml: String,
    landscape: Boolean = false,
    fontFamily: String = "Times New Roman",
    embeddedImages: List<DocxEmbeddedImage> = emptyList(),
    pageWidthDxa: Int? = null,
    pageHeightDxa: Int? = null,
  ): File {
    val outFile = File(exportDir(context), timestampName(prefix, "docx"))
    FileOutputStream(outFile).use { fos ->
      writeDocxToStream(
        fos,
        paragraphsXml,
        landscape = landscape,
        fontFamily = fontFamily,
        embeddedImages = embeddedImages,
        pageWidthDxa = pageWidthDxa,
        pageHeightDxa = pageHeightDxa,
      )
    }
    return outFile
  }

  /**
   * Builds a 100% standards-compliant Office Open XML (.docx) archive verified against
   * Microsoft Word Desktop (Word 2016 / 2019 / 2021 / Microsoft 365), Google Docs & WPS Office:
   * - Preserves original paper size (A3/A4/Letter) & orientation (Portrait/Landscape), font family,
   *   two-column headers/signatures, alignments, bold/italic/underline, proportional native tables, and inline figures.
   */
  internal fun writeDocxToStream(
    out: java.io.OutputStream,
    bodyContentXml: String,
    landscape: Boolean = false,
    fontFamily: String = "Times New Roman",
    embeddedImages: List<DocxEmbeddedImage> = emptyList(),
    pageWidthDxa: Int? = null,
    pageHeightDxa: Int? = null,
  ) {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
      timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(Date())

    ZipOutputStream(out).use { zip ->
      val pngContentType =
        if (embeddedImages.isNotEmpty()) "\n  <Default Extension=\"png\" ContentType=\"image/png\"/>" else ""
      zip.putXml(
        "[Content_Types].xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>$pngContentType
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
  <Override PartName="/word/settings.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml"/>
  <Override PartName="/word/fontTable.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.fontTable+xml"/>
  <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
  <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
</Types>""",
      )

      zip.putXml(
        "_rels/.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
</Relationships>""",
      )

      zip.putXml(
        "docProps/core.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <dc:title>ScanAI Pro Document</dc:title>
  <dc:creator>ScanAI Pro</dc:creator>
  <cp:lastModifiedBy>ScanAI Pro</cp:lastModifiedBy>
  <dcterms:created xsi:type="dcterms:W3CDTF">$isoNow</dcterms:created>
  <dcterms:modified xsi:type="dcterms:W3CDTF">$isoNow</dcterms:modified>
</cp:coreProperties>""",
      )

      zip.putXml(
        "docProps/app.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">
  <Application>ScanAI Pro</Application>
</Properties>""",
      )

      val imageRelsXml = buildString {
        embeddedImages.forEach { img ->
          append("\n  <Relationship Id=\"${img.rId}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/${img.mediaName}\"/>")
        }
      }
      zip.putXml(
        "word/_rels/document.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings" Target="settings.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/fontTable" Target="fontTable.xml"/>$imageRelsXml
</Relationships>""",
      )

      zip.putXml(
        "word/styles.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:docDefaults>
    <w:rPrDefault>
      <w:rPr>
        <w:rFonts w:ascii="$safeFont" w:hAnsi="$safeFont" w:eastAsia="$safeFont" w:cs="$safeFont"/>
        <w:sz w:val="26"/>
        <w:szCs w:val="26"/>
        <w:lang w:val="vi-VN"/>
      </w:rPr>
    </w:rPrDefault>
    <w:pPrDefault>
      <w:pPr>
        <w:spacing w:after="60" w:line="252" w:lineRule="auto"/>
      </w:pPr>
    </w:pPrDefault>
  </w:docDefaults>
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:qFormat/>
  </w:style>
</w:styles>""",
      )

      zip.putXml(
        "word/settings.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:settings xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:m="${WordMathOmmlConverter.MATH_NS}">
  <w:zoom w:percent="100"/>
  <w:defaultTabStop w:val="720"/>
  <m:mathPr>
    <m:mathFont m:val="Cambria Math"/>
    <m:brkBin m:val="before"/>
    <m:brkBinSub m:val="--"/>
    <m:smallFrac m:val="0"/>
    <m:dispDef/>
    <m:lMargin m:val="0"/>
    <m:rMargin m:val="0"/>
    <m:defJc m:val="centerGroup"/>
    <m:wrapIndent m:val="1440"/>
    <m:intLim m:val="subSup"/>
    <m:naryLim m:val="undOvr"/>
  </m:mathPr>
  <w:compat>
    <w:compatSetting w:name="compatibilityMode" w:uri="http://schemas.microsoft.com/office/word" w:val="15"/>
  </w:compat>
</w:settings>""",
      )

      zip.putXml(
        "word/fontTable.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:fonts xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:font w:name="Times New Roman">
    <w:charset w:val="A3"/>
    <w:family w:val="roman"/>
    <w:pitch w:val="variable"/>
  </w:font>
  <w:font w:name="Cambria Math">
    <w:charset w:val="00"/>
    <w:family w:val="roman"/>
    <w:pitch w:val="variable"/>
  </w:font>
  <w:font w:name="Arial">
    <w:charset w:val="A3"/>
    <w:family w:val="swiss"/>
    <w:pitch w:val="variable"/>
  </w:font>
  <w:font w:name="Calibri">
    <w:charset w:val="A3"/>
    <w:family w:val="swiss"/>
    <w:pitch w:val="variable"/>
  </w:font>
</w:fonts>""",
      )

      val sectPr =
        buildWordSectPrXml(
          landscape = landscape,
          nextPageBreak = false,
          pageWidthDxa = pageWidthDxa,
          pageHeightDxa = pageHeightDxa,
        )

      val documentXml = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("\n")
        append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:m="${WordMathOmmlConverter.MATH_NS}">""")
        append("\n<w:body>\n")
        append(bodyContentXml)
        append("\n$sectPr\n")
        append("</w:body>\n</w:document>")
      }
      zip.putXml("word/document.xml", documentXml)

      embeddedImages.forEach { img ->
        zip.putNextEntry(ZipEntry("word/media/${img.mediaName}"))
        zip.write(img.pngBytes)
        zip.closeEntry()
      }
    }
  }

  private fun docxImageParagraph(
    rId: String,
    docPrId: Int,
    name: String,
    widthEmu: Long,
    heightEmu: Long,
    align: String = "CENTER",
    spaceBefore: Int = 80,
    spaceAfter: Int = 80,
  ): String {
    val jc = wordAlignVal(align)
    val safeName = escapeXml(name)
    return """<w:p><w:pPr><w:jc w:val="$jc"/><w:spacing w:before="$spaceBefore" w:after="$spaceAfter"/></w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$widthEmu" cy="$heightEmu"/><wp:effectExtent l="0" t="0" r="0" b="0"/><wp:docPr id="$docPrId" name="$safeName"/><wp:cNvGraphicFramePr><a:graphicFrameLocks xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:nvPicPr><pic:cNvPr id="$docPrId" name="$safeName"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="$rId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$widthEmu" cy="$heightEmu"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>""" + "\n"
  }

  private fun wordAlignVal(align: String): String =
    when (align.trim().uppercase()) {
      "CENTER" -> "center"
      "RIGHT" -> "right"
      "JUSTIFY", "BOTH" -> "both"
      else -> "left"
    }

  internal data class InlineTextRun(
    val text: String,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
  )

  private val inlineFormatRegex =
    Regex("""\*\*\*\s*(.+?)\s*\*\*\*|\*\*\s*(.+?)\s*\*\*|(?<!\*)\*(?!\s)(.+?)(?<!\s)\*(?!\*)""")

  /** Parses lightweight inline Markdown (`***bold italic***`, `**bold**`, `*italic*`) into OOXML runs. */
  internal fun parseInlineFormattedRuns(
    text: String,
    baseBold: Boolean,
    baseItalic: Boolean,
    baseUnderline: Boolean,
  ): List<InlineTextRun> {
    if (!text.contains('*')) {
      return listOf(InlineTextRun(text, baseBold, baseItalic, baseUnderline))
    }
    val out = ArrayList<InlineTextRun>()
    var cursor = 0
    for (m in inlineFormatRegex.findAll(text)) {
      if (m.range.first > cursor) {
        out.add(InlineTextRun(text.substring(cursor, m.range.first), baseBold, baseItalic, baseUnderline))
      }
      val boldItalic = m.groups[1]?.value
      val boldOnly = m.groups[2]?.value
      val italicOnly = m.groups[3]?.value
      when {
        boldItalic != null -> out.add(InlineTextRun(boldItalic, true, true, baseUnderline))
        boldOnly != null -> out.add(InlineTextRun(boldOnly, true, baseItalic, baseUnderline))
        italicOnly != null -> out.add(InlineTextRun(italicOnly, baseBold, true, baseUnderline))
      }
      cursor = m.range.last + 1
    }
    if (cursor < text.length) {
      out.add(InlineTextRun(text.substring(cursor), baseBold, baseItalic, baseUnderline))
    }
    return if (out.isEmpty()) listOf(InlineTextRun(text, baseBold, baseItalic, baseUnderline)) else out
  }

  private val tocLeaderRegex = Regex("""^(.+?)\s*\.{5,}\s*(\d{1,4})$""")

  private val tableImagePlaceholderRegex =
    Regex("""^\[(?:image|icon|ảnh|hình|logo|picture)\]$""", RegexOption.IGNORE_CASE)

  /** Renders a clean single-line Word Table of Contents entry with a native right-aligned dotted tab stop. */
  internal fun docxTocLeaderParagraph(
    title: String,
    pageNum: String,
    bold: Boolean,
    sizeHalfPt: Int,
    fontFamily: String = "Times New Roman",
    tabStopDxa: Int = 9355,
    indentLeftDxa: Int = 0,
  ): String {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val bTag = if (bold) "<w:b/><w:bCs/>" else ""
    val indTag = if (indentLeftDxa > 0) "<w:ind w:left=\"$indentLeftDxa\"/>" else ""
    val rPr = "<w:rPr><w:rFonts w:ascii=\"$safeFont\" w:hAnsi=\"$safeFont\" w:eastAsia=\"$safeFont\" w:cs=\"$safeFont\"/>$bTag<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr>"
    return "<w:p><w:pPr><w:tabs><w:tab w:val=\"right\" w:leader=\"dot\" w:pos=\"$tabStopDxa\"/></w:tabs><w:spacing w:before=\"0\" w:after=\"40\"/>$indTag</w:pPr>" +
      "<w:r>$rPr<w:t xml:space=\"preserve\">${escapeXml(title)}</w:t></w:r>" +
      "<w:r>$rPr<w:tab/></w:r>" +
      "<w:r>$rPr<w:t>${escapeXml(pageNum)}</w:t></w:r></w:p>\n"
  }

  private val hexColorRegex = Regex("""^#?([0-9A-Fa-f]{6})$""")
  private val inlineColorSpanRegex = Regex("""\[#([0-9A-Fa-f]{6})\](.*?)\[/#\]""", RegexOption.DOT_MATCHES_ALL)

  private fun normalizeHexColor(raw: String): String? =
    hexColorRegex.matchEntire(raw.trim())?.groupValues?.getOrNull(1)?.uppercase()

  private fun splitInlineColorSpans(text: String, defaultColor: String?): List<Pair<String, String?>> {
    if (!text.contains("[#")) return listOf(text to defaultColor)
    val out = mutableListOf<Pair<String, String?>>()
    var cursor = 0
    for (m in inlineColorSpanRegex.findAll(text)) {
      if (m.range.first > cursor) {
        out.add(text.substring(cursor, m.range.first) to defaultColor)
      }
      out.add(m.groupValues[2] to m.groupValues[1].uppercase())
      cursor = m.range.last + 1
    }
    if (cursor < text.length) {
      out.add(text.substring(cursor) to defaultColor)
    }
    return if (out.isEmpty()) listOf(text to defaultColor) else out
  }

  internal fun docxParagraph(
    text: String,
    bold: Boolean,
    sizeHalfPt: Int,
    align: String = "LEFT",
    italic: Boolean = false,
    underline: Boolean = false,
    fontFamily: String = "Times New Roman",
    spaceBefore: Int = 0,
    spaceAfter: Int = 80,
    indentLeftDxa: Int = 0,
    firstLineIndentDxa: Int = 0,
    textColor: String = "",
    borderColor: String = "",
    fillColor: String = "",
  ): String {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val baseColor = normalizeHexColor(textColor)
    val bdrColor = normalizeHexColor(borderColor)
    val bgColor = normalizeHexColor(fillColor)
    val trimmedForAlign = text.trim()
    val rawJcVal = wordAlignVal(align)
    // Prevent short lines (e.g. "Chọn đáp án", "Lời giải.") from stretching across the full page width
    val jcVal =
      if (
        rawJcVal == "both" &&
          (trimmedForAlign.length < 48 || trimmedForAlign.split(Regex("\\s+")).size <= 5)
      ) {
        "left"
      } else {
        rawJcVal
      }
    val indTag =
      when {
        indentLeftDxa > 0 && firstLineIndentDxa > 0 ->
          "<w:ind w:left=\"$indentLeftDxa\" w:firstLine=\"$firstLineIndentDxa\"/>"
        indentLeftDxa > 0 -> "<w:ind w:left=\"$indentLeftDxa\"/>"
        firstLineIndentDxa > 0 -> "<w:ind w:firstLine=\"$firstLineIndentDxa\"/>"
        else -> ""
      }
    val pBdrTag =
      if (bdrColor != null) {
        "<w:pBdr>" +
          "<w:top w:val=\"single\" w:sz=\"8\" w:space=\"4\" w:color=\"$bdrColor\"/>" +
          "<w:left w:val=\"single\" w:sz=\"8\" w:space=\"6\" w:color=\"$bdrColor\"/>" +
          "<w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"4\" w:color=\"$bdrColor\"/>" +
          "<w:right w:val=\"single\" w:sz=\"8\" w:space=\"6\" w:color=\"$bdrColor\"/>" +
          "</w:pBdr>"
      } else {
        ""
      }
    val pShdTag = if (bgColor != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$bgColor\"/>" else ""
    val segments = WordMathOmmlConverter.splitTextAndMath(text)
    val isStandaloneDisplayMath =
      segments.size == 1 && (segments[0] as? WordMathOmmlConverter.Segment.MathExpr)?.display == true
    val runsXml = buildString {
      if (segments.isEmpty()) {
        val bTag = if (bold) "<w:b/><w:bCs/>" else ""
        val iTag = if (italic) "<w:i/><w:iCs/>" else ""
        val uTag = if (underline) "<w:u w:val=\"single\"/>" else ""
        val cTag = if (baseColor != null) "<w:color w:val=\"$baseColor\"/>" else ""
        append(
          "<w:r><w:rPr><w:rFonts w:ascii=\"$safeFont\" w:hAnsi=\"$safeFont\" w:eastAsia=\"$safeFont\" w:cs=\"$safeFont\"/>$bTag$iTag$uTag$cTag<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\"></w:t></w:r>"
        )
      } else {
        segments.forEach { seg ->
          when (seg) {
            is WordMathOmmlConverter.Segment.PlainText -> {
              splitInlineColorSpans(seg.text, baseColor).forEach { (spanText, spanColor) ->
                val runs = parseInlineFormattedRuns(spanText, bold, italic, underline)
                runs.forEach { r ->
                  val bTag = if (r.bold) "<w:b/><w:bCs/>" else ""
                  val iTag = if (r.italic) "<w:i/><w:iCs/>" else ""
                  val uTag = if (r.underline) "<w:u w:val=\"single\"/>" else ""
                  val cTag = if (spanColor != null) "<w:color w:val=\"$spanColor\"/>" else ""
                  val clean = escapeXml(r.text)
                  append(
                    "<w:r><w:rPr><w:rFonts w:ascii=\"$safeFont\" w:hAnsi=\"$safeFont\" w:eastAsia=\"$safeFont\" w:cs=\"$safeFont\"/>$bTag$iTag$uTag$cTag<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\">$clean</w:t></w:r>"
                  )
                }
              }
            }
            is WordMathOmmlConverter.Segment.MathExpr -> {
              val omath = WordMathOmmlConverter.latexToOmml(seg.latex, sizeHalfPt = sizeHalfPt, bold = bold)
              if (isStandaloneDisplayMath) {
                append("<m:oMathPara>$omath</m:oMathPara>")
              } else {
                append(omath)
              }
            }
          }
        }
      }
    }
    return "<w:p><w:pPr>$pBdrTag$pShdTag<w:spacing w:before=\"$spaceBefore\" w:after=\"$spaceAfter\"/>$indTag<w:jc w:val=\"$jcVal\"/></w:pPr>$runsXml</w:p>\n"
  }

  private fun docxKeyValueParagraph(
    label: String,
    value: String,
    valueBold: Boolean,
    align: String,
    sizeHalfPt: Int,
    fontFamily: String,
    textColor: String = "",
  ): String {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val jcVal = wordAlignVal(align)
    val valBTag = if (valueBold) "<w:b/><w:bCs/>" else ""
    val cTag = normalizeHexColor(textColor)?.let { "<w:color w:val=\"$it\"/>" }.orEmpty()
    val lblClean = escapeXml(label.trimEnd() + if (value.isNotBlank()) " " else "")
    val valClean = escapeXml(value)
    return "<w:p><w:pPr><w:spacing w:before=\"20\" w:after=\"60\"/><w:jc w:val=\"$jcVal\"/></w:pPr>" +
      "<w:r><w:rPr><w:rFonts w:ascii=\"$safeFont\" w:hAnsi=\"$safeFont\" w:cs=\"$safeFont\"/><w:b/><w:bCs/><w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\">$lblClean</w:t></w:r>" +
      "<w:r><w:rPr><w:rFonts w:ascii=\"$safeFont\" w:hAnsi=\"$safeFont\" w:cs=\"$safeFont\"/>$valBTag$cTag<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\">$valClean</w:t></w:r></w:p>\n"
  }

  private fun resolveColumnImageXml(
    bbox: List<Int>,
    pageIndex: Int,
    align: String,
    colWidthDxa: Int,
    imageResolver: ((DocumentBlock) -> Triple<ByteArray, Int, Int>?)?,
    embeddedImages: MutableList<DocxEmbeddedImage>?,
    isSignatureStamp: Boolean = true,
  ): String? {
    if (bbox.size != 4 || imageResolver == null || embeddedImages == null) return null
    val syntheticBlock =
      DocumentBlock(
        type = if (isSignatureStamp) "STAMP" else "IMAGE",
        pageIndex = pageIndex,
        bbox = bbox,
        align = align,
      )
    val resolved = imageResolver.invoke(syntheticBlock) ?: return null
    val (pngBytes, cropW, cropH) = resolved
    val imgIdx = embeddedImages.size + 1
    val rId = "rIdImg$imgIdx"
    val mediaName = "image$imgIdx.png"
    embeddedImages.add(DocxEmbeddedImage(rId, mediaName, pngBytes, cropW, cropH))

    val colWidthEmu = (colWidthDxa - 80).coerceAtLeast(1800).toLong() * 635L
    // Size from the ACTUAL isolated stamp+signature aspect ratio (not Gemini's tight circle bbox)
    // so a combined 36mm official round stamp + handwritten signature renders at true Decree 30 scale!
    val aspect = cropW.toDouble() / max(1, cropH).toDouble()
    val colPct =
      when {
        aspect >= 1.35 -> 72
        aspect >= 1.15 -> 60
        else -> 48
      }
    var widthEmu = (colWidthEmu * colPct) / 100L
    var heightEmu = (widthEmu.toDouble() * cropH.toDouble() / max(1, cropW).toDouble()).toLong().coerceAtLeast(180_000L)
    val maxHeightEmu = 960_000L // ~1.05 inches max inside signature cell so signatures never spill onto page 2!
    if (heightEmu > maxHeightEmu) {
      val ratio = maxHeightEmu.toDouble() / heightEmu.toDouble()
      heightEmu = maxHeightEmu
      widthEmu = (widthEmu.toDouble() * ratio).toLong().coerceAtLeast(360_000L)
    }
    return docxImageParagraph(
      rId = rId,
      docPrId = imgIdx,
      name = mediaName,
      widthEmu = widthEmu,
      heightEmu = heightEmu,
      align = align,
      spaceBefore = 0,
      spaceAfter = 0,
    )
  }

  private fun isStampPlaceholderLine(line: String): Boolean {
    val t = line.trim().lowercase()
    return t == "[image]" || t == "[stamp]" || t == "(đóng dấu)" || t == "(ký, đóng dấu)" || t == "(ký tên, đóng dấu)"
  }

  private fun appendTwoColumnCellContent(
    sb: StringBuilder,
    lines: List<String>,
    align: String,
    bold: Boolean,
    italic: Boolean,
    sizeHalfPt: Int,
    fontFamily: String,
    imageXml: String?,
    textColor: String = "",
  ) {
    if (lines.isEmpty() && imageXml == null) {
      sb.append(docxParagraph("", false, sizeHalfPt, align, fontFamily = fontFamily, spaceAfter = 20))
      return
    }
    val hasExplicitPlaceholder = imageXml != null && lines.any { isStampPlaceholderLine(it) }
    // If there is a stamp/signature image without an explicit placeholder and >=2 lines
    // (e.g. ["KT. BỘ TRƯỞNG", "THỨ TRƯỞNG", "Trần Văn Thuấn"]), insert image right before the last line (signer name).
    val autoInsertBeforeIdx =
      if (imageXml != null && !hasExplicitPlaceholder && lines.size >= 2) lines.lastIndex else -1
    var imageInserted = false

    lines.forEachIndexed { i, rawLine ->
      if (imageXml != null && isStampPlaceholderLine(rawLine)) {
        if (!imageInserted) {
          sb.append(imageXml)
          imageInserted = true
        }
        return@forEachIndexed
      }
      if (i == autoInsertBeforeIdx && !imageInserted && imageXml != null) {
        sb.append(imageXml)
        imageInserted = true
      }
      val trimmed = rawLine.trim()
      val isRecipientHeader = trimmed.startsWith("Nơi nhận", ignoreCase = true)
      val isRecipientItem = trimmed.startsWith("-") || trimmed.startsWith("•") || trimmed.startsWith("Lưu:")
      val isAllCapsLine = trimmed.any { it.isLetter() } && trimmed.all { !it.isLowerCase() }
      val lineBold =
        when {
          isRecipientHeader -> true
          isRecipientItem -> false
          isAllCapsLine -> true
          imageXml != null && i == lines.lastIndex -> true // Signer's full name under stamp
          else -> bold
        }
      val lineItalic = if (isRecipientHeader) true else italic
      val lineSizeHalfPt = if (isRecipientHeader || isRecipientItem) min(sizeHalfPt, 20) else sizeHalfPt
      val lineSpaceAfter = if (imageXml != null && i < lines.lastIndex) 10 else 30
      sb.append(
        docxParagraph(
          text = rawLine,
          bold = lineBold,
          sizeHalfPt = lineSizeHalfPt,
          align = align,
          italic = lineItalic,
          fontFamily = fontFamily,
          spaceAfter = lineSpaceAfter,
          textColor = textColor,
        )
      )
    }
    if (imageXml != null && !imageInserted) {
      sb.append(imageXml)
    }
  }

  private fun docxTwoColumn(
    leftLines: List<String>,
    rightLines: List<String>,
    leftAlign: String,
    rightAlign: String,
    bold: Boolean,
    italic: Boolean,
    sizeHalfPt: Int,
    fontFamily: String,
    tableWidthDxa: Int,
    leftImageXml: String? = null,
    rightImageXml: String? = null,
    textColor: String = "",
    borderColor: String = "",
    fillColor: String = "",
    columnWidthsPct: List<Int> = emptyList(),
  ): String {
    val widths = computeProportionalColumnWidths(2, columnWidthsPct, tableWidthDxa)
    val halfW = widths[0]
    val rightW = widths[1]
    val bdrHex = normalizeHexColor(borderColor)
    val bgHex = normalizeHexColor(fillColor)
    val shdTag = if (bgHex != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$bgHex\"/>" else ""
    val outerBdr =
      if (bdrHex != null) {
        "<w:top w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
          "<w:left w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
          "<w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
          "<w:right w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>"
      } else {
        "<w:top w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:left w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:bottom w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:right w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>"
      }
    val padH = if (bdrHex != null) 120 else 40
    val padV = if (bdrHex != null) 80 else 20
    return buildString {
      append("<w:tbl>")
      append("<w:tblPr>")
      append("<w:tblW w:w=\"$tableWidthDxa\" w:type=\"dxa\"/>")
      append("<w:tblBorders>$outerBdr")
      append("<w:insideH w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:insideV w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("</w:tblBorders>")
      append("<w:tblCellMar><w:top w:w=\"$padV\" w:type=\"dxa\"/><w:left w:w=\"$padH\" w:type=\"dxa\"/><w:bottom w:w=\"$padV\" w:type=\"dxa\"/><w:right w:w=\"$padH\" w:type=\"dxa\"/></w:tblCellMar>")
      append("</w:tblPr>")
      append("<w:tblGrid><w:gridCol w:w=\"$halfW\"/><w:gridCol w:w=\"$rightW\"/></w:tblGrid>")
      append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
      append("<w:tc><w:tcPr><w:tcW w:w=\"$halfW\" w:type=\"dxa\"/>$shdTag<w:vAlign w:val=\"top\"/></w:tcPr>")
      appendTwoColumnCellContent(this, leftLines, leftAlign, bold, italic, sizeHalfPt, fontFamily, leftImageXml, textColor)
      append("</w:tc>")
      append("<w:tc><w:tcPr><w:tcW w:w=\"$rightW\" w:type=\"dxa\"/>$shdTag<w:vAlign w:val=\"top\"/></w:tcPr>")
      appendTwoColumnCellContent(this, rightLines, rightAlign, bold, italic, sizeHalfPt, fontFamily, rightImageXml, textColor)
      append("</w:tc></w:tr></w:tbl>\n")
    }
  }

  private fun docxMultiColumn(
    columns: List<List<String>>,
    columnWidthsDxa: List<Int>,
    columnAligns: List<String>,
    columnImagesXml: List<String?>,
    columnBorderColors: List<String>,
    bold: Boolean,
    italic: Boolean,
    sizeHalfPt: Int,
    fontFamily: String,
    tableWidthDxa: Int,
    textColor: String = "",
    borderColor: String = "",
    fillColor: String = "",
  ): String {
    if (columns.isEmpty()) return ""
    val outerBdrHex = normalizeHexColor(borderColor)
    val bgHex = normalizeHexColor(fillColor)
    val shdTag = if (bgHex != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$bgHex\"/>" else ""
    val outerBdr =
      if (outerBdrHex != null) {
        "<w:top w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$outerBdrHex\"/>" +
          "<w:left w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$outerBdrHex\"/>" +
          "<w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$outerBdrHex\"/>" +
          "<w:right w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$outerBdrHex\"/>"
      } else {
        "<w:top w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:left w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:bottom w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
          "<w:right w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>"
      }
    return buildString {
      append("<w:tbl>")
      append("<w:tblPr>")
      append("<w:tblW w:w=\"$tableWidthDxa\" w:type=\"dxa\"/>")
      append("<w:tblBorders>$outerBdr")
      append("<w:insideH w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("<w:insideV w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      append("</w:tblBorders>")
      append("<w:tblCellMar><w:top w:w=\"36\" w:type=\"dxa\"/><w:left w:w=\"75\" w:type=\"dxa\"/><w:bottom w:w=\"36\" w:type=\"dxa\"/><w:right w:w=\"75\" w:type=\"dxa\"/></w:tblCellMar>")
      append("</w:tblPr>")
      append("<w:tblGrid>")
      columnWidthsDxa.forEach { w -> append("<w:gridCol w:w=\"$w\"/>") }
      append("</w:tblGrid>")
      append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
      columns.forEachIndexed { idx, lines ->
        val w = columnWidthsDxa[idx]
        val align = columnAligns.getOrNull(idx).orEmpty().ifBlank { "LEFT" }
        val colBdrHex = normalizeHexColor(columnBorderColors.getOrNull(idx).orEmpty())
        val tcBorders =
          if (colBdrHex != null) {
            "<w:tcBorders>" +
              "<w:top w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$colBdrHex\"/>" +
              "<w:left w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$colBdrHex\"/>" +
              "<w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$colBdrHex\"/>" +
              "<w:right w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$colBdrHex\"/>" +
              "</w:tcBorders>"
          } else {
            ""
          }
        append("<w:tc><w:tcPr><w:tcW w:w=\"$w\" w:type=\"dxa\"/>$tcBorders$shdTag<w:vAlign w:val=\"top\"/></w:tcPr>")
        val imgXml = columnImagesXml.getOrNull(idx)
        if (imgXml != null) {
          append(imgXml)
        }
        if (lines.isEmpty() && imgXml == null) {
          append(docxParagraph("", false, sizeHalfPt, align, fontFamily = fontFamily, spaceAfter = 20))
        } else {
          lines.forEach { line ->
            append(
              docxParagraph(
                text = line,
                bold = bold,
                sizeHalfPt = sizeHalfPt,
                align = align,
                italic = italic,
                fontFamily = fontFamily,
                spaceAfter = 40,
                textColor = textColor,
              )
            )
          }
        }
        append("</w:tc>")
      }
      append("</w:tr></w:tbl>\n")
    }
  }

  private fun computeProportionalColumnWidths(colCount: Int, widthsPct: List<Int>, totalWidth: Int): List<Int> {
    if (colCount <= 0) return emptyList()
    val validPct = widthsPct.size == colCount && widthsPct.all { it > 0 }
    if (!validPct) {
      val each = totalWidth / colCount
      return List(colCount) { i -> if (i == colCount - 1) totalWidth - each * (colCount - 1) else each }
    }
    val sum = widthsPct.sum().coerceAtLeast(1)
    val out = MutableList(colCount) { i -> max(totalWidth / 15, (totalWidth.toLong() * widthsPct[i] / sum).toInt()) }
    val diff = totalWidth - out.sum()
    out[out.lastIndex] = (out.last() + diff).coerceAtLeast(totalWidth / 15)
    return out
  }

  internal fun docxTable(
    headers: List<String>,
    rows: List<List<String>>,
    columnWidthsPct: List<Int> = emptyList(),
    columnAligns: List<String> = emptyList(),
    fontFamily: String = "Times New Roman",
    tableWidthDxa: Int = 9355,
    borderless: Boolean = false,
    borderColor: String = "",
    fillColor: String = "",
    textColor: String = "",
    sizeHalfPt: Int = 20,
  ): String {
    val allRows = buildList {
      if (headers.isNotEmpty()) add(headers to true)
      rows.forEach { add(it to false) }
    }
    if (allRows.isEmpty()) return ""
    val colCount = allRows.maxOf { it.first.size }.coerceAtLeast(1)
    val colWidths = computeProportionalColumnWidths(colCount, columnWidthsPct, tableWidthDxa)
    val bdrHex = normalizeHexColor(borderColor)
    val bgHex = normalizeHexColor(fillColor)

    return buildString {
      append("<w:tbl>")
      append("<w:tblPr>")
      append("<w:tblW w:w=\"$tableWidthDxa\" w:type=\"dxa\"/>")
      append("<w:tblBorders>")
      if (borderless) {
        val outer =
          if (bdrHex != null) {
            "<w:top w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
              "<w:left w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
              "<w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>" +
              "<w:right w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"$bdrHex\"/>"
          } else {
            "<w:top w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
              "<w:left w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
              "<w:bottom w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>" +
              "<w:right w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>"
          }
        append(outer)
        append("<w:insideH w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
        append("<w:insideV w:val=\"none\" w:sz=\"0\" w:space=\"0\" w:color=\"auto\"/>")
      } else {
        val outerColor = bdrHex ?: "475569"
        val innerColor = bdrHex ?: "94A3B8"
        append("<w:top w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"$outerColor\"/>")
        append("<w:left w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"$outerColor\"/>")
        append("<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"$outerColor\"/>")
        append("<w:right w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"$outerColor\"/>")
        append("<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"$innerColor\"/>")
        append("<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"$innerColor\"/>")
      }
      append("</w:tblBorders>")
      val cellPadV = if (tableWidthDxa <= 7600 || colCount >= 7 || allRows.size >= 10) 18 else 36
      val cellPadH = if (tableWidthDxa <= 7600) 36 else if (colCount >= 10) 32 else if (colCount >= 7) 45 else 75
      append("<w:tblCellMar><w:top w:w=\"$cellPadV\" w:type=\"dxa\"/><w:left w:w=\"$cellPadH\" w:type=\"dxa\"/><w:bottom w:w=\"$cellPadV\" w:type=\"dxa\"/><w:right w:w=\"$cellPadH\" w:type=\"dxa\"/></w:tblCellMar>")
      append("</w:tblPr>")
      append("<w:tblGrid>")
      colWidths.forEach { w -> append("<w:gridCol w:w=\"$w\"/>") }
      append("</w:tblGrid>")
      allRows.forEach { (cells, isHeader) ->
        val firstCell = cells.firstOrNull().orEmpty()
        val isSummaryRow =
          !isHeader && (firstCell.contains("Tổng", ignoreCase = true) || firstCell.contains("Cộng", ignoreCase = true))
        val trPr = if (isHeader) "<w:trPr><w:cantSplit/><w:tblHeader/></w:trPr>" else "<w:trPr><w:cantSplit/></w:trPr>"
        append("<w:tr>$trPr")
        for (c in 0 until colCount) {
          val rawCellText = cells.getOrNull(c).orEmpty()
          val cellText = if (tableImagePlaceholderRegex.matches(rawCellText.trim())) "" else rawCellText
          val w = colWidths[c]
          val isDarkBg =
            bgHex != null &&
              run {
                val rgb = bgHex.toIntOrNull(16) ?: 0xFFFFFF
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                ((r * 77 + g * 150 + b * 29) shr 8) < 150
              }
          val shd =
            when {
              bgHex != null && headers.isNotEmpty() && !borderless ->
                if (isHeader) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$bgHex\"/>"
                else if (isSummaryRow) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F8FAFC\"/>"
                else ""
              bgHex != null -> "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$bgHex\"/>"
              borderless -> ""
              isHeader -> "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"E2E8F0\"/>"
              isSummaryRow -> "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F8FAFC\"/>"
              else -> ""
            }
          val align =
            when {
              c < columnAligns.size && columnAligns[c].isNotBlank() -> columnAligns[c]
              isHeader -> if (borderless) "LEFT" else "CENTER"
              looksRightAlignedValue(cellText) -> "RIGHT"
              else -> "LEFT"
            }
          val cellTextColor =
            when {
              isHeader && isDarkBg && !borderless -> "FFFFFF"
              isHeader && borderless -> ""
              else -> textColor
            }
          append("<w:tc><w:tcPr><w:tcW w:w=\"$w\" w:type=\"dxa\"/>$shd<w:vAlign w:val=\"center\"/></w:tcPr>")
          append(
            docxParagraph(
              text = cellText,
              bold = isHeader || isSummaryRow,
              sizeHalfPt = sizeHalfPt,
              align = align,
              fontFamily = fontFamily,
              spaceAfter = 20,
              textColor = cellTextColor,
            )
          )
          append("</w:tc>")
        }
        append("</w:tr>")
      }
      append("</w:tbl>\n")
    }
  }

  // -------------------- 4. POWERPOINT (.pptx) --------------------
  private fun exportAuditPptx(
    context: Context,
    aiResult: AiAnalysisResult?,
    useCorrectedText: Boolean,
  ): File {
    val data = aiResult ?: AiAnalysisResult(extractedText = "Chưa có dữ liệu AI")
    val layout = resolveDocumentLayout(data, emptyList(), useCorrectedText)
    val slides = buildStructuredSlidesFromLayout(data, layout)
    return writePptx(context, "ScanAI_PPT_ScanAI", slides, fontFamily = layout.fontFamily)
  }

  internal fun buildStructuredSlidesFromLayout(
    data: AiAnalysisResult,
    layout: DocumentLayout,
  ): List<SlideData> {
    if (layout.blocks.isEmpty()) {
      return data.slides.ifEmpty {
        listOf(SlideData(title = data.documentType, bullets = listOf("Không có nội dung")))
      }
    }
    val out = ArrayList<SlideData>()
    var docTitle = data.documentType
    var currentTitle = data.documentType
    var currentSubtitle = ""
    val pendingBullets = ArrayList<String>()

    fun flushBullets() {
      if (pendingBullets.isEmpty()) return
      val chunks = pendingBullets.chunked(7)
      chunks.forEachIndexed { idx, chunk ->
        val t = if (chunks.size > 1) "$currentTitle (${idx + 1}/${chunks.size})" else currentTitle
        out.add(SlideData(title = t, subtitle = currentSubtitle, bullets = chunk))
      }
      pendingBullets.clear()
      currentSubtitle = ""
    }

    layout.blocks.forEach { block ->
      when (block.type.uppercase()) {
        "TITLE" -> {
          flushBullets()
          if (block.text.isNotBlank()) {
            docTitle = block.text
            currentTitle = block.text
          }
        }
        "HEADING" -> {
          flushBullets()
          if (block.text.isNotBlank()) {
            currentTitle = block.text
          }
        }
        "SUBHEADING" -> {
          if (block.text.isNotBlank()) {
            if (pendingBullets.isEmpty()) currentSubtitle = block.text
            else pendingBullets.add(block.text)
          }
        }
        "TWO_COLUMN" -> {
          flushBullets()
          if (block.leftLines.isNotEmpty() || block.rightLines.isNotEmpty()) {
            out.add(
              SlideData(
                title = currentTitle,
                subtitle = docTitle.takeIf { it != currentTitle }.orEmpty(),
                leftColumn = block.leftLines,
                rightColumn = block.rightLines,
              )
            )
          }
        }
        "KEY_VALUE" -> {
          val line = "${block.label} ${block.value}".trim()
          if (line.isNotBlank()) pendingBullets.add(line)
        }
        "TABLE" -> {
          flushBullets()
          val tblTitle = block.tableTitle.ifBlank { currentTitle }
          val maxRowsPerSlide = 8
          if (block.rows.isEmpty() && block.headers.isNotEmpty()) {
            out.add(
              SlideData(
                title = tblTitle,
                table = TableData(tblTitle, block.headers, emptyList(), block.columnWidthsPct, block.columnAligns),
              )
            )
          } else {
            val rowChunks = block.rows.chunked(maxRowsPerSlide)
            rowChunks.forEachIndexed { idx, rChunk ->
              val t = if (rowChunks.size > 1) "$tblTitle (${idx + 1}/${rowChunks.size})" else tblTitle
              out.add(
                SlideData(
                  title = t,
                  subtitle = docTitle.takeIf { it != tblTitle }.orEmpty(),
                  table = TableData(tblTitle, block.headers, rChunk, block.columnWidthsPct, block.columnAligns),
                )
              )
            }
          }
        }
        "BULLET", "PARAGRAPH" -> {
          if (block.text.isNotBlank()) pendingBullets.add(block.text)
        }
        "PAGE_BREAK" -> {
          flushBullets()
        }
      }
    }
    flushBullets()
    return out.ifEmpty { data.slides.ifEmpty { listOf(SlideData(title = docTitle, bullets = listOf("Không có nội dung"))) } }
  }

  private fun exportContractPptx(context: Context, contract: ContractReviewResult?): File {
    val c = contract ?: error("Chưa có kết quả Soi Hợp đồng.")
    val slides = buildList {
      add(
        SlideData(
          title = c.contractTitle,
          bullets = listOf(
            "Mức rủi ro tổng thể: ${c.overallRiskLevel}",
            "Các bên: ${c.parties.joinToString("; ")}",
            c.executiveSummary,
          ),
        )
      )
      if (c.keyClauses.isNotEmpty()) {
        add(
          SlideData(
            title = "Điều khoản chính",
            bullets = c.keyClauses.take(6).map { "[${it.sectionRef}] ${it.title}: ${it.summary}" },
          )
        )
      }
      if (c.riskAlerts.isNotEmpty()) {
        c.riskAlerts.chunked(3).forEachIndexed { idx, chunk ->
          add(
            SlideData(
              title = "Cảnh báo rủi ro (${idx + 1})",
              bullets = chunk.map { "[${it.severity}] ${it.category}: ${it.riskExplanation} -> Đề xuất: ${it.suggestedRevision}" },
            )
          )
        }
      }
      if (c.negotiationTips.isNotEmpty()) {
        add(SlideData(title = "Gợi ý thương lượng trước khi ký", bullets = c.negotiationTips))
      }
    }
    return writePptx(context, "ScanAI_SoiHopDong", slides)
  }

  private fun exportTranslationPptx(context: Context, translation: BilingualTranslationResult?): File {
    val t = translation ?: error("Chưa có kết quả Dịch Song ngữ.")
    val slides = buildList {
      add(
        SlideData(
          title = t.documentTitle,
          bullets = listOf(
            "Dịch song ngữ: ${t.detectedSourceLanguage} -> ${t.targetLanguage}",
            t.summary,
          ),
        )
      )
      t.segments.chunked(2).forEachIndexed { idx, chunk ->
        add(
          SlideData(
            title = "Nội dung song ngữ (${idx + 1})",
            bullets = chunk.flatMap { seg ->
              listOf("Gốc: ${seg.sourceText.take(220)}", "Dịch: ${seg.translatedText.take(220)}")
            },
          )
        )
      }
    }
    return writePptx(context, "ScanAI_DichSongNgu", slides)
  }

  private fun writePptx(
    context: Context,
    prefix: String,
    slides: List<SlideData>,
    fontFamily: String = "Arial",
  ): File {
    val outFile = File(exportDir(context), timestampName(prefix, "pptx"))
    FileOutputStream(outFile).use { fos -> writePptxToStream(fos, slides, fontFamily = fontFamily) }
    return outFile
  }

  /**
   * Builds a modern 16:9 widescreen Office Open XML (.pptx) presentation with:
   * - Clean executive header bar, typography matching the original document font, and slide numbers.
   * - Native editable PowerPoint tables (<p:graphicFrame><a:tbl>) when slides include tables!
   * - Clean side-by-side two-column layout cards when slides include TWO_COLUMN data!
   */
  internal fun writePptxToStream(
    out: java.io.OutputStream,
    slides: List<SlideData>,
    fontFamily: String = "Arial",
  ) {
    val safeFont = escapeXml(resolveNormalizedFont(fontFamily))
    val effectiveSlides = slides.ifEmpty { listOf(SlideData(title = "Scan AI", bullets = listOf("Không có nội dung"))) }
    val slideW = 12192000 // Widescreen 16:9 (13.333 in)
    val slideH = 6858000  // 7.5 in

    ZipOutputStream(out).use { zip ->
      val slideOverrides =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """  <Override PartName="/ppt/slides/slide${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>"""
        }
      zip.putXml(
        "[Content_Types].xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
$slideOverrides
</Types>""",
      )
      zip.putXml(
        "_rels/.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
</Relationships>""",
      )

      val slideRels =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """  <Relationship Id="rId${idx + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide${idx + 1}.xml"/>"""
        }
      zip.putXml(
        "ppt/_rels/presentation.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
$slideRels
</Relationships>""",
      )

      val sldIdLst =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """    <p:sldId id="${256 + idx}" r:id="rId${idx + 2}"/>"""
        }
      zip.putXml(
        "ppt/presentation.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
  <p:sldIdLst>
$sldIdLst
  </p:sldIdLst>
  <p:sldSz cx="$slideW" cy="$slideH"/>
  <p:notesSz cx="6858000" cy="9144000"/>
</p:presentation>""",
      )

      zip.putXml(
        "ppt/slideMasters/_rels/slideMaster1.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
</Relationships>""",
      )
      zip.putXml(
        "ppt/slideMasters/slideMaster1.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
</p:sldMaster>""",
      )
      zip.putXml(
        "ppt/slideLayouts/_rels/slideLayout1.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
</Relationships>""",
      )
      zip.putXml(
        "ppt/slideLayouts/slideLayout1.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank">
  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
</p:sldLayout>""",
      )

      effectiveSlides.forEachIndexed { idx, slide ->
        zip.putXml(
          "ppt/slides/_rels/slide${idx + 1}.xml.rels",
          """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
</Relationships>""",
        )

        val bodyElementXml = buildString {
          if (slide.table != null) {
            append(buildPptxTableGraphicFrame(slide.table, safeFont, shapeId = 5))
          } else if (slide.leftColumn.isNotEmpty() || slide.rightColumn.isNotEmpty()) {
            val leftParas =
              slide.leftColumn.joinToString("") { line ->
                """<a:p><a:pPr algn="l"/><a:r><a:rPr lang="vi-VN" sz="1600"><a:solidFill><a:srgbClr val="1E293B"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>${escapeXml(line)}</a:t></a:r></a:p>"""
              }.ifEmpty { """<a:p><a:endParaRPr lang="vi-VN"/></a:p>""" }
            val rightParas =
              slide.rightColumn.joinToString("") { line ->
                """<a:p><a:pPr algn="l"/><a:r><a:rPr lang="vi-VN" sz="1600"><a:solidFill><a:srgbClr val="1E293B"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>${escapeXml(line)}</a:t></a:r></a:p>"""
              }.ifEmpty { """<a:p><a:endParaRPr lang="vi-VN"/></a:p>""" }
            // Left card
            append("""<p:sp><p:nvSpPr><p:cNvPr id="5" name="LeftCol"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>""")
            append("""<p:spPr><a:xfrm><a:off x="457200" y="1371600"/><a:ext cx="5486400" cy="4800000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="F8FAFC"/></a:solidFill><a:ln w="12700"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:ln></p:spPr>""")
            append("""<p:txBody><a:bodyPr wrap="square" lIns="152400" tIns="152400" rIns="152400" bIns="152400"/><a:lstStyle/>$leftParas</p:txBody></p:sp>""")
            // Right card
            append("""<p:sp><p:nvSpPr><p:cNvPr id="6" name="RightCol"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>""")
            append("""<p:spPr><a:xfrm><a:off x="6248400" y="1371600"/><a:ext cx="5486400" cy="4800000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="F8FAFC"/></a:solidFill><a:ln w="12700"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:ln></p:spPr>""")
            append("""<p:txBody><a:bodyPr wrap="square" lIns="152400" tIns="152400" rIns="152400" bIns="152400"/><a:lstStyle/>$rightParas</p:txBody></p:sp>""")
          } else {
            val bulletParas =
              slide.bullets.joinToString("") { b ->
                """<a:p><a:pPr marL="228600" indent="-228600"><a:spcAft><a:spcPts val="800"/></a:spcAft></a:pPr><a:r><a:rPr lang="vi-VN" sz="1700"><a:solidFill><a:srgbClr val="1E293B"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>• ${escapeXml(b)}</a:t></a:r></a:p>"""
              }.ifEmpty { """<a:p><a:endParaRPr lang="vi-VN"/></a:p>""" }
            append("""<p:sp><p:nvSpPr><p:cNvPr id="5" name="Content"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>""")
            append("""<p:spPr><a:xfrm><a:off x="457200" y="1371600"/><a:ext cx="11277600" cy="4937760"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>""")
            append("""<p:txBody><a:bodyPr wrap="square"/><a:lstStyle/>$bulletParas</p:txBody></p:sp>""")
          }
        }

        val subtitlePara =
          if (slide.subtitle.isNotBlank()) {
            """<a:p><a:r><a:rPr lang="vi-VN" sz="1300" i="1"><a:solidFill><a:srgbClr val="64748B"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>${escapeXml(slide.subtitle)}</a:t></a:r></a:p>"""
          } else {
            ""
          }

        zip.putXml(
          "ppt/slides/slide${idx + 1}.xml",
          """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld>
    <p:spTree>
      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
      <p:grpSpPr/>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="2" name="TopAccent"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$slideW" cy="114300"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="1E3A8A"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr>
      </p:sp>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="3" name="Title"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="457200" y="228600"/><a:ext cx="11277600" cy="960000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
        <p:txBody><a:bodyPr wrap="square"/><a:lstStyle/><a:p><a:r><a:rPr lang="vi-VN" sz="2400" b="1"><a:solidFill><a:srgbClr val="0F172A"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>${escapeXml(slide.title)}</a:t></a:r></a:p>$subtitlePara</p:txBody>
      </p:sp>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="4" name="Rule"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="457200" y="1219200"/><a:ext cx="11277600" cy="19050"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr>
      </p:sp>
      $bodyElementXml
      <p:sp>
        <p:nvSpPr><p:cNvPr id="9" name="Footer"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="9600000" y="6400000"/><a:ext cx="2134800" cy="300000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
        <p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:pPr algn="r"/><a:r><a:rPr lang="vi-VN" sz="1000"><a:solidFill><a:srgbClr val="94A3B8"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>ScanAI Pro • ${idx + 1}/${effectiveSlides.size}</a:t></a:r></a:p></p:txBody>
      </p:sp>
    </p:spTree>
  </p:cSld>
</p:sld>""",
        )
      }
    }
  }

  private fun buildPptxTableGraphicFrame(table: TableData, safeFont: String, shapeId: Int): String {
    val allRows = buildList {
      if (table.headers.isNotEmpty()) add(table.headers to true)
      table.rows.forEach { add(it to false) }
    }
    if (allRows.isEmpty()) return ""
    val colCount = allRows.maxOf { it.first.size }.coerceAtLeast(1)
    val tableW = 11277600 // 12.33 in wide inside 16:9 slide
    val colWidths = computeProportionalColumnWidths(colCount, table.columnWidthsPct, tableW)
    val rowH = (4800000 / allRows.size.coerceAtLeast(1)).coerceIn(360000, 620000)
    val totalH = rowH * allRows.size

    return buildString {
      append("<p:graphicFrame>")
      append("""<p:nvGraphicFramePr><p:cNvPr id="$shapeId" name="Table"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>""")
      append("""<p:xfrm><a:off x="457200" y="1371600"/><a:ext cx="$tableW" cy="$totalH"/></p:xfrm>""")
      append("""<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl>""")
      append("""<a:tblPr firstRow="1" bandRow="1"/>""")
      append("<a:tblGrid>")
      colWidths.forEach { w -> append("""<a:gridCol w="$w"/>""") }
      append("</a:tblGrid>")
      allRows.forEachIndexed { rIdx, (cells, isHeader) ->
        append("""<a:tr h="$rowH">""")
        for (c in 0 until colCount) {
          val txt = cells.getOrNull(c).orEmpty()
          val fillHex =
            when {
              isHeader -> "1E3A8A"
              rIdx % 2 == 0 -> "F8FAFC"
              else -> "FFFFFF"
            }
          val textHex = if (isHeader) "FFFFFF" else "0F172A"
          val boldAttr = if (isHeader) """ b="1"""" else ""
          val fontSz = if (colCount >= 6) 1100 else 1300
          val algn =
            when {
              isHeader -> "ctr"
              c < table.columnAligns.size && table.columnAligns[c].equals("CENTER", true) -> "ctr"
              c < table.columnAligns.size && table.columnAligns[c].equals("RIGHT", true) -> "r"
              looksRightAlignedValue(txt) -> "r"
              else -> "l"
            }
          append("<a:tc>")
          append("""<a:txBody><a:bodyPr wrap="square" anchor="ctr"/><a:lstStyle/><a:p><a:pPr algn="$algn"/><a:r><a:rPr lang="vi-VN" sz="$fontSz"$boldAttr><a:solidFill><a:srgbClr val="$textHex"/></a:solidFill><a:latin typeface="$safeFont"/></a:rPr><a:t>${escapeXml(txt)}</a:t></a:r></a:p></a:txBody>""")
          append("""<a:tcPr marL="72000" marR="72000" marT="45720" marB="45720" anchor="ctr">""")
          append("""<a:lnL w="9525"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:lnL>""")
          append("""<a:lnR w="9525"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:lnR>""")
          append("""<a:lnT w="9525"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:lnT>""")
          append("""<a:lnB w="9525"><a:solidFill><a:srgbClr val="CBD5E1"/></a:solidFill></a:lnB>""")
          append("""<a:solidFill><a:srgbClr val="$fillHex"/></a:solidFill>""")
          append("</a:tcPr></a:tc>")
        }
        append("</a:tr>")
      }
      append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>")
    }
  }

  private fun ZipOutputStream.putXml(entryName: String, xmlContent: String) {
    putNextEntry(ZipEntry(entryName))
    // CRITICAL: XML 1.0 forbids ANY leading whitespace before <?xml declaration!
    // Multi-line Kotlin string interpolation with .trimIndent() can leave spaces before <?xml.
    val cleanXml = xmlContent.trimStart()
    write(cleanXml.toByteArray(Charsets.UTF_8))
    closeEntry()
  }

  internal fun escapeXml(input: String): String {
    val sb = StringBuilder(input.length + 16)
    for (ch in input) {
      val code = ch.code
      // Strip illegal XML 1.0 control characters (keep TAB 0x09, LF 0x0A, CR 0x0D)
      val isValidXml10 =
        code == 0x09 ||
          code == 0x0A ||
          code == 0x0D ||
          (code in 0x20..0xD7FF) ||
          (code in 0xE000..0xFFFD)
      if (!isValidXml10) continue
      when (ch) {
        '&' -> sb.append("&amp;")
        '<' -> sb.append("&lt;")
        '>' -> sb.append("&gt;")
        '"' -> sb.append("&quot;")
        '\'' -> sb.append("&apos;")
        '\r' -> Unit
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }
}
