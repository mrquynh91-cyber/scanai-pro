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
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.MeetingAnalysisResult
import com.scanai.app.data.model.ScannedPage
import com.scanai.app.data.model.SlideData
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

  suspend fun export(
    context: Context,
    format: ExportFormat,
    mode: AiWorkspaceMode,
    pages: List<ScannedPage>,
    aiResult: AiAnalysisResult?,
    contractResult: ContractReviewResult?,
    translationResult: BilingualTranslationResult?,
    useCorrectedText: Boolean,
  ): File =
    withContext(Dispatchers.IO) {
      when (format) {
        ExportFormat.PDF -> {
          if (pages.isNotEmpty() && mode == AiWorkspaceMode.AUDIT) {
            exportImagePdf(context, pages)
          } else if (mode == AiWorkspaceMode.CONTRACT && contractResult != null) {
            exportTextPdf(context, "SoiHopDong", buildContractPlainReport(contractResult))
          } else if (mode == AiWorkspaceMode.TRANSLATE && translationResult != null) {
            exportTextPdf(context, "DichSongNgu", buildTranslationPlainReport(translationResult))
          } else if (pages.isNotEmpty()) {
            exportImagePdf(context, pages)
          } else {
            val fallbackText = aiResult?.correctedText?.ifBlank { aiResult.extractedText }.orEmpty()
            exportTextPdf(context, "ScanAI", fallbackText.ifBlank { "Không có nội dung" })
          }
        }
        ExportFormat.EXCEL -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractXlsx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationXlsx(context, translationResult)
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.VECTOR_PDF -> exportAuditXlsx(context, aiResult)
          }
        }
        ExportFormat.WORD -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractDocx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationDocx(context, translationResult)
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.VECTOR_PDF -> exportAuditDocx(context, aiResult, useCorrectedText)
          }
        }
        ExportFormat.POWERPOINT -> {
          when (mode) {
            AiWorkspaceMode.CONTRACT -> exportContractPptx(context, contractResult)
            AiWorkspaceMode.TRANSLATE -> exportTranslationPptx(context, translationResult)
            AiWorkspaceMode.AUDIT, AiWorkspaceMode.VECTOR_PDF -> exportAuditPptx(context, aiResult, useCorrectedText)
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

  suspend fun exportMeeting(
    context: Context,
    format: ExportFormat,
    meeting: MeetingAnalysisResult,
  ): File =
    withContext(Dispatchers.IO) {
      when (format) {
        ExportFormat.PDF -> exportTextPdf(context, "BienBanHop", buildMeetingPlainReport(meeting))
        ExportFormat.WORD -> {
          val paragraphs = buildString {
            append(docxParagraph("BIÊN BẢN CUỘC HỌP AI", bold = true, sizeHalfPt = 32))
            append(docxParagraph(meeting.meetingTitle, bold = true, sizeHalfPt = 26))
            append(docxParagraph(meeting.summary, false, 22))
            append(docxParagraph("", false, 20))
            append(docxParagraph("1. SƠ ĐỒ CẤU TRÚC CUỘC HỌP: ${meeting.structureMap.centralTopic}", bold = true, sizeHalfPt = 24))
            meeting.structureMap.branches.forEachIndexed { i, b ->
              append(docxParagraph("${i + 1}. ${b.topic} (${b.owner.ifBlank { "Nhóm" }})", bold = true, sizeHalfPt = 22))
              b.subPoints.forEach { sp -> append(docxParagraph("   • $sp", false, 20)) }
            }
            if (meeting.keyDecisions.isNotEmpty()) {
              append(docxParagraph("", false, 20))
              append(docxParagraph("2. QUYẾT ĐỊNH CHÍNH", bold = true, sizeHalfPt = 24))
              meeting.keyDecisions.forEach { append(docxParagraph("• $it", false, 21)) }
            }
            if (meeting.actionItems.isNotEmpty()) {
              append(docxParagraph("", false, 20))
              append(docxParagraph("3. DANH SÁCH ĐẦU VIỆC", bold = true, sizeHalfPt = 24))
              meeting.actionItems.forEach { a ->
                append(docxParagraph("• ${a.task} | Phụ trách: ${a.owner} | Hạn: ${a.deadline}", false, 21))
              }
            }
            append(docxParagraph("", false, 20))
            append(docxParagraph("4. NỘI DUNG GHI CHÉP CHI TIẾT (TRANSCRIPT)", bold = true, sizeHalfPt = 24))
            meeting.transcript.lines().forEach { line -> append(docxParagraph(line, false, 20)) }
          }
          writeDocx(context, "BienBanHop", paragraphs)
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
          writeTwoSheetXlsx(context, "BienBanHop", "DauViecHop", sheet1, "SoDoCauTruc", sheet2)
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
          writePptx(context, "BienBanHop", slides)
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
  private fun exportImagePdf(context: Context, pages: List<ScannedPage>): File {
    val outFile = File(exportDir(context), timestampName("ScanAI", "pdf"))
    val pdf = PdfDocument()
    val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    pages.forEachIndexed { index, page ->
      val bmp = BitmapFactory.decodeFile(page.processedPath) ?: return@forEachIndexed
      val isLandscape = bmp.width > bmp.height
      val pageW = if (isLandscape) 1754 else 1240
      val pageH = if (isLandscape) 1240 else 1754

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

  // -------------------- 2. EXCEL (.xlsx) --------------------
  private fun exportAuditXlsx(context: Context, aiResult: AiAnalysisResult?): File {
    val data = aiResult ?: AiAnalysisResult(extractedText = "Chưa có dữ liệu AI")
    val sheet1Rows = buildList<List<String>> {
      if (data.tables.isNotEmpty()) {
        data.tables.forEach { table ->
          add(listOf(table.title))
          if (table.headers.isNotEmpty()) add(table.headers)
          addAll(table.rows)
          add(emptyList())
        }
      } else {
        add(listOf("Nội dung văn bản scan"))
        data.correctedText.ifBlank { data.extractedText }.lines().forEach { line ->
          if (line.isNotBlank()) add(listOf(line))
        }
      }
    }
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
    return writeTwoSheetXlsx(context, "ScanAI", "DuLieuScan", sheet1Rows, "KiemToanAI", sheet2Rows)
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
    ZipOutputStream(out).use { zip ->
      zip.putXml(
        "[Content_Types].xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
          <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
        </Types>
        """.trimIndent(),
      )
      zip.putXml(
        "_rels/.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
        """.trimIndent(),
      )
      zip.putXml(
        "xl/_rels/workbook.xml.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
          <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
        """.trimIndent(),
      )
      zip.putXml(
        "xl/workbook.xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>
            <sheet name="${escapeXml(sheet1Name)}" sheetId="1" r:id="rId1"/>
            <sheet name="${escapeXml(sheet2Name)}" sheetId="2" r:id="rId2"/>
          </sheets>
        </workbook>
        """.trimIndent(),
      )
      zip.putXml(
        "xl/styles.xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
          <fills count="2">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
          </fills>
          <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
          <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
          <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
        </styleSheet>
        """.trimIndent(),
      )
      zip.putXml("xl/worksheets/sheet1.xml", buildWorksheetXml(sheet1Rows))
      zip.putXml("xl/worksheets/sheet2.xml", buildWorksheetXml(sheet2Rows))
    }
  }

  private fun buildWorksheetXml(rows: List<List<String>>): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
    sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
    rows.forEachIndexed { rIdx, row ->
      val rowNum = rIdx + 1
      sb.append("""<row r="$rowNum">""")
      row.forEachIndexed { cIdx, cellVal ->
        val colRef = columnLetter(cIdx) + rowNum
        sb.append("""<c r="$colRef" t="inlineStr"><is><t xml:space="preserve">${escapeXml(cellVal)}</t></is></c>""")
      }
      sb.append("</row>")
    }
    sb.append("</sheetData></worksheet>")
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
  private fun exportAuditDocx(
    context: Context,
    aiResult: AiAnalysisResult?,
    useCorrectedText: Boolean,
  ): File {
    val data = aiResult ?: AiAnalysisResult(extractedText = "Chưa có dữ liệu AI")
    val bodyText =
      if (useCorrectedText && data.correctedText.isNotBlank()) data.correctedText
      else data.extractedText

    val paragraphs = buildString {
      append(docxParagraph(data.documentType, bold = true, sizeHalfPt = 32))
      append(docxParagraph("Trạng thái kiểm tra AI: ${data.auditReport.overallStatus}", bold = true, sizeHalfPt = 22))
      append(docxParagraph("", bold = false, sizeHalfPt = 22))
      bodyText.lines().forEach { line -> append(docxParagraph(line, bold = false, sizeHalfPt = 22)) }
      if (data.tables.isNotEmpty()) {
        data.tables.forEach { table ->
          append(docxParagraph("", bold = false, sizeHalfPt = 20))
          if (table.title.isNotBlank()) {
            append(docxParagraph(table.title, bold = true, sizeHalfPt = 24))
          }
          append(docxTable(table.headers, table.rows))
        }
      }
      if (data.auditReport.mathChecks.isNotEmpty() || data.auditReport.punctuationAndSpellingIssues.isNotEmpty()) {
        append(docxParagraph("", bold = false, sizeHalfPt = 22))
        append(docxParagraph("BÁO CÁO KIỂM TRA AI", bold = true, sizeHalfPt = 26))
        data.auditReport.mathChecks.forEach { m ->
          val tag = if (m.isCorrect) "[ĐÚNG]" else "[SAI]"
          append(docxParagraph("$tag ${m.expression} = ${m.foundResult} (Chuẩn: ${m.expectedResult}) - ${m.explanation}", false, 20))
        }
        data.auditReport.punctuationAndSpellingIssues.forEach { issue ->
          append(docxParagraph("[${issue.severity}] ${issue.location}: '${issue.original}' -> '${issue.suggested}' (${issue.reason})", false, 20))
        }
      }
    }
    return writeDocx(context, "ScanAI", paragraphs)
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
    return writeDocx(context, "SoiHopDong", paragraphs)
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
    return writeDocx(context, "DichSongNgu", paragraphs)
  }

  private fun writeDocx(context: Context, prefix: String, paragraphsXml: String): File {
    val outFile = File(exportDir(context), timestampName(prefix, "docx"))
    FileOutputStream(outFile).use { fos ->
      writeDocxToStream(fos, paragraphsXml)
    }
    return outFile
  }

  /**
   * Builds a 100% standards-compliant Office Open XML (.docx) archive verified against
   * Microsoft Word Desktop (Word 2016 / 2019 / 2021 / Microsoft 365), Google Docs & WPS Office:
   * - Includes [Content_Types].xml, _rels/.rels, word/_rels/document.xml.rels, word/document.xml,
   *   word/styles.xml, word/settings.xml, word/fontTable.xml, docProps/core.xml, docProps/app.xml.
   * - Zero leading whitespace before <?xml declaration on every part.
   * - Clean A4 page margins & Times New Roman / Calibri Vietnamese Unicode font runs.
   */
  internal fun writeDocxToStream(out: java.io.OutputStream, bodyContentXml: String) {
    val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
      timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(Date())

    ZipOutputStream(out).use { zip ->
      zip.putXml(
        "[Content_Types].xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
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

      zip.putXml(
        "word/_rels/document.xml.rels",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings" Target="settings.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/fontTable" Target="fontTable.xml"/>
</Relationships>""",
      )

      zip.putXml(
        "word/styles.xml",
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:docDefaults>
    <w:rPrDefault>
      <w:rPr>
        <w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:cs="Times New Roman"/>
        <w:sz w:val="22"/>
        <w:szCs w:val="22"/>
        <w:lang w:val="vi-VN"/>
      </w:rPr>
    </w:rPrDefault>
    <w:pPrDefault>
      <w:pPr>
        <w:spacing w:after="100" w:line="276" w:lineRule="auto"/>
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
<w:settings xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:zoom w:percent="100"/>
  <w:defaultTabStop w:val="720"/>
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
  <w:font w:name="Calibri">
    <w:charset w:val="A3"/>
    <w:family w:val="swiss"/>
    <w:pitch w:val="variable"/>
  </w:font>
</w:fonts>""",
      )

      val documentXml = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("\n")
        append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("\n<w:body>\n")
        append(bodyContentXml)
        append("\n<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1417\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>\n")
        append("</w:body>\n</w:document>")
      }
      zip.putXml("word/document.xml", documentXml)
    }
  }

  internal fun docxParagraph(text: String, bold: Boolean, sizeHalfPt: Int): String {
    val bTag = if (bold) "<w:b/><w:bCs/>" else ""
    val clean = escapeXml(text)
    return "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:cs=\"Times New Roman\"/>$bTag<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\">$clean</w:t></w:r></w:p>\n"
  }

  internal fun docxTable(headers: List<String>, rows: List<List<String>>): String {
    val allRows = buildList {
      if (headers.isNotEmpty()) add(headers to true)
      rows.forEach { add(it to false) }
    }
    if (allRows.isEmpty()) return ""
    val colCount = allRows.maxOf { it.first.size }.coerceAtLeast(1)
    val colWidthDxa = (9355 / colCount).coerceAtLeast(800)

    return buildString {
      append("<w:tbl>")
      append("<w:tblPr>")
      append("<w:tblW w:w=\"9355\" w:type=\"dxa\"/>")
      append("<w:tblBorders>")
      append("<w:top w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"333333\"/>")
      append("<w:left w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"333333\"/>")
      append("<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"333333\"/>")
      append("<w:right w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"333333\"/>")
      append("<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"666666\"/>")
      append("<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"666666\"/>")
      append("</w:tblBorders>")
      append("</w:tblPr>")
      append("<w:tblGrid>")
      repeat(colCount) { append("<w:gridCol w:w=\"$colWidthDxa\"/>") }
      append("</w:tblGrid>")
      allRows.forEach { (cells, isHeader) ->
        append("<w:tr>")
        for (c in 0 until colCount) {
          val cellText = cells.getOrNull(c).orEmpty()
          val shd = if (isHeader) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"EFEFEF\"/>" else ""
          append("<w:tc><w:tcPr><w:tcW w:w=\"$colWidthDxa\" w:type=\"dxa\"/>$shd</w:tcPr>")
          append(docxParagraph(cellText, bold = isHeader, sizeHalfPt = 20))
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
    val slides =
      if (data.slides.isNotEmpty()) {
        data.slides
      } else {
        val text = if (useCorrectedText && data.correctedText.isNotBlank()) data.correctedText else data.extractedText
        val lines = text.lines().filter { it.isNotBlank() }
        val chunks = lines.chunked(6).ifEmpty { listOf(listOf("Nội dung scan")) }
        chunks.mapIndexed { idx, chunk ->
          SlideData(title = "${data.documentType} (${idx + 1}/${chunks.size})", bullets = chunk)
        }
      }
    return writePptx(context, "ScanAI", slides)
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
    return writePptx(context, "SoiHopDong", slides)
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
    return writePptx(context, "DichSongNgu", slides)
  }

  private fun writePptx(context: Context, prefix: String, slides: List<SlideData>): File {
    val outFile = File(exportDir(context), timestampName(prefix, "pptx"))
    FileOutputStream(outFile).use { fos -> writePptxToStream(fos, slides) }
    return outFile
  }

  internal fun writePptxToStream(out: java.io.OutputStream, slides: List<SlideData>) {
    val effectiveSlides = slides.ifEmpty { listOf(SlideData(title = "Scan AI", bullets = listOf("Không có nội dung"))) }

    ZipOutputStream(out).use { zip ->
      val slideOverrides =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """<Override PartName="/ppt/slides/slide${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>"""
        }
      zip.putXml(
        "[Content_Types].xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
          <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
          <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
          $slideOverrides
        </Types>
        """.trimIndent(),
      )
      zip.putXml(
        "_rels/.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
        </Relationships>
        """.trimIndent(),
      )

      val slideRels =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """<Relationship Id="rId${idx + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide${idx + 1}.xml"/>"""
        }
      zip.putXml(
        "ppt/_rels/presentation.xml.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
          $slideRels
        </Relationships>
        """.trimIndent(),
      )

      val sldIdLst =
        effectiveSlides.indices.joinToString("\n") { idx ->
          """<p:sldId id="${256 + idx}" r:id="rId${idx + 2}"/>"""
        }
      zip.putXml(
        "ppt/presentation.xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
          <p:sldIdLst>$sldIdLst</p:sldIdLst>
          <p:sldSz cx="9144000" cy="6858000" type="screen4x3"/>
          <p:notesSz cx="6858000" cy="9144000"/>
        </p:presentation>
        """.trimIndent(),
      )

      zip.putXml(
        "ppt/slideMasters/_rels/slideMaster1.xml.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
        </Relationships>
        """.trimIndent(),
      )
      zip.putXml(
        "ppt/slideMasters/slideMaster1.xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                     xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                     xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
          <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
          <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
        </p:sldMaster>
        """.trimIndent(),
      )
      zip.putXml(
        "ppt/slideLayouts/_rels/slideLayout1.xml.rels",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
        </Relationships>
        """.trimIndent(),
      )
      zip.putXml(
        "ppt/slideLayouts/slideLayout1.xml",
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                     xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                     xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank">
          <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
        </p:sldLayout>
        """.trimIndent(),
      )

      effectiveSlides.forEachIndexed { idx, slide ->
        zip.putXml(
          "ppt/slides/_rels/slide${idx + 1}.xml.rels",
          """
          <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
          <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
          </Relationships>
          """.trimIndent(),
        )
        val bulletParas =
          slide.bullets.joinToString("\n") { b ->
            """<a:p><a:r><a:rPr lang="vi-VN" sz="1800"/><a:t>• ${escapeXml(b)}</a:t></a:r></a:p>"""
          }
        zip.putXml(
          "ppt/slides/slide${idx + 1}.xml",
          """
          <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
          <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                 xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                 xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
            <p:cSld>
              <p:spTree>
                <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                <p:grpSpPr/>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="457200" y="365760"/><a:ext cx="8229600" cy="914400"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
                  <p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="vi-VN" sz="3000" b="1"/><a:t>${escapeXml(slide.title)}</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="3" name="Content"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="457200" y="1463040"/><a:ext cx="8229600" cy="4937760"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
                  <p:txBody><a:bodyPr wrap="square"/><a:lstStyle/>$bulletParas</p:txBody>
                </p:sp>
              </p:spTree>
            </p:cSld>
          </p:sld>
          """.trimIndent(),
        )
      }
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
