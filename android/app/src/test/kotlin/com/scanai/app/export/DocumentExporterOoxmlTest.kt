package com.scanai.app.export

import com.scanai.app.data.model.AiAnalysisResult
import com.scanai.app.data.model.DocumentBlock
import com.scanai.app.data.model.DocumentLayout
import com.scanai.app.data.model.SlideData
import com.scanai.app.data.model.TableData
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentExporterOoxmlTest {

  private fun validateOoxmlArchive(bytes: ByteArray, requiredEntries: List<String>) {
    val entries = linkedMapOf<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        entries[entry.name] = zis.readBytes()
        zis.closeEntry()
        entry = zis.nextEntry
      }
    }

    requiredEntries.forEach { req ->
      assertTrue("Missing required OOXML entry: $req", entries.containsKey(req))
    }

    val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    val db = dbf.newDocumentBuilder()

    // Every XML / .rels part MUST start at byte 0 with "<?xml" and parse cleanly with zero errors!
    entries.forEach { (name, content) ->
      if (name.endsWith(".xml") || name.endsWith(".rels")) {
        val text = content.toString(Charsets.UTF_8)
        assertTrue(
          "OOXML entry '$name' has leading whitespace/BOM before <?xml! First 24 chars: '${text.take(24)}'",
          text.startsWith("<?xml "),
        )
        val doc = db.parse(ByteArrayInputStream(content))
        assertTrue("Parsed root element must exist in $name", doc.documentElement != null)
      }
    }

    // Verify every Override PartName in [Content_Types].xml exists in the ZIP archive
    val ctDoc = db.parse(ByteArrayInputStream(entries["[Content_Types].xml"]!!))
    val overrides = ctDoc.getElementsByTagNameNS("*", "Override")
    assertTrue("Expected at least 1 Override in [Content_Types].xml", overrides.length > 0)
    for (i in 0 until overrides.length) {
      val partName = overrides.item(i).attributes.getNamedItem("PartName").nodeValue.removePrefix("/")
      assertTrue("Content_Types Override '$partName' not found in ZIP!", entries.containsKey(partName))
    }
  }

  @Test
  fun docxArchiveIsStrictMicrosoftWordOoxmlWithTablesAndControlCharSanitization() {
    val nastyText = "ĐIỀU KIỆN BẢO HÀNH & SỬA CHỮA <Laptop> \"Lê Sơn\" \u0000\u000B\u000C\u001F — 100% chuẩn!"
    val bodyXml = buildString {
      append(DocumentExporter.docxParagraph("ĐIỀU KIỆN BẢO HÀNH LAPTOP CŨ", bold = true, sizeHalfPt = 32))
      append(DocumentExporter.docxParagraph(nastyText, bold = false, sizeHalfPt = 22))
      append(
        DocumentExporter.docxTable(
          headers = listOf("STT", "Tên hàng & Mã", "Thành tiền"),
          rows = listOf(
            listOf("1", "Bàn di chuột Logitech 18*20", "1.800.000đ"),
            listOf("2", "Sạc Dell <180W> & Cáp", "950.000đ"),
          ),
        )
      )
    }

    val out = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(out, bodyXml)

    validateOoxmlArchive(
      out.toByteArray(),
      requiredEntries =
        listOf(
          "[Content_Types].xml",
          "_rels/.rels",
          "docProps/core.xml",
          "docProps/app.xml",
          "word/_rels/document.xml.rels",
          "word/styles.xml",
          "word/settings.xml",
          "word/fontTable.xml",
          "word/document.xml",
        ),
    )
  }

  @Test
  fun xlsxArchiveIsStrictOoxml() {
    val out = ByteArrayOutputStream()
    DocumentExporter.writeTwoSheetXlsxToStream(
      out = out,
      sheet1Name = "DuLieuScan",
      sheet1Rows = listOf(
        listOf("Mã hàng", "Tên hàng & Ghi chú"),
        listOf("A01", "Laptop Dell <i7> \u000B 15.000.000"),
      ),
      sheet2Name = "KiemToanAI",
      sheet2Rows = listOf(listOf("Tổng kết", "ĐÚNG")),
    )
    validateOoxmlArchive(
      out.toByteArray(),
      requiredEntries =
        listOf(
          "[Content_Types].xml",
          "_rels/.rels",
          "xl/_rels/workbook.xml.rels",
          "xl/workbook.xml",
          "xl/styles.xml",
          "xl/worksheets/sheet1.xml",
          "xl/worksheets/sheet2.xml",
        ),
    )
  }

  @Test
  fun pptxArchiveIsStrictOoxmlWithZeroLeadingSpacesBeforeXmlDecl() {
    val out = ByteArrayOutputStream()
    DocumentExporter.writePptxToStream(
      out = out,
      slides = listOf(
        SlideData(
          title = "Báo cáo Scan AI & Kiểm lỗi",
          bullets = listOf("Mục 1 <chuẩn> \u0000", "Mục 2: Tổng = 1.800.000đ"),
        ),
        SlideData(
          title = "Trang 2",
          bullets = listOf("Hoàn tất"),
        ),
      ),
    )
    validateOoxmlArchive(
      out.toByteArray(),
      requiredEntries =
        listOf(
          "[Content_Types].xml",
          "_rels/.rels",
          "ppt/_rels/presentation.xml.rels",
          "ppt/presentation.xml",
          "ppt/slideMasters/slideMaster1.xml",
          "ppt/slideLayouts/slideLayout1.xml",
          "ppt/slides/slide1.xml",
          "ppt/slides/slide2.xml",
        ),
    )
  }

  @Test
  fun escapeXmlStripsIllegalControlCharsAndEscapesEntities() {
    val cleaned = DocumentExporter.escapeXml("A & B <C> \"D\" 'E'\u0000\u0007\u000B\u000C\u001F\r\nTiếng Việt")
    assertEquals("A &amp; B &lt;C&gt; &quot;D&quot; &apos;E&apos;\nTiếng Việt", cleaned)
  }

  @Test
  fun layoutPreservingWordExcelAndPowerPointGenerateStrictOoxmlWithTablesAndTwoColumns() {
    val layout =
      DocumentLayout(
        orientation = "LANDSCAPE",
        fontFamily = "Arial",
        blocks =
          listOf(
            DocumentBlock(
              type = "TWO_COLUMN",
              leftLines = listOf("VI TÍNH KHANG BÌNH", "212 Cộng Hòa, Tân Bình"),
              rightLines = listOf("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", "Độc lập - Tự do - Hạnh phúc"),
              leftAlign = "LEFT",
              rightAlign = "CENTER",
              bold = true,
              fontSizePt = 11,
            ),
            DocumentBlock(
              type = "TITLE",
              text = "HÓA ĐƠN BÁN HÀNG & PHIẾU BẢO HÀNH",
              align = "CENTER",
              bold = true,
              fontSizePt = 16,
            ),
            DocumentBlock(
              type = "TABLE",
              tableTitle = "Danh sách hàng hóa",
              headers = listOf("STT", "Mã Hàng", "Tên hàng", "SL", "Thành tiền"),
              rows =
                listOf(
                  listOf("1", "100926-CCDKM", "Chuột có dây KM-42", "1", "150000"),
                  listOf("2", "231026-LS019", "Laptop Dell Precision 7560", "1", "20950000"),
                  listOf("Tổng cộng", "", "", "2", "21,100,000 VNĐ"),
                ),
              columnWidthsPct = listOf(8, 22, 42, 8, 20),
              columnAligns = listOf("CENTER", "LEFT", "LEFT", "CENTER", "RIGHT"),
            ),
            DocumentBlock(
              type = "KEY_VALUE",
              label = "Tổng tiền hàng:",
              value = "21,100,000 VNĐ",
              bold = true,
              align = "RIGHT",
            ),
            DocumentBlock(type = "BULLET", text = "Xin Quý khách giữ phiếu để được bảo hành."),
          ),
      )

    // 1. Word (.docx) in Landscape Arial with borderless 2-column header & proportional table
    val wordBody = DocumentExporter.renderLayoutBlocksToWordXml(layout.blocks, layout.fontFamily, contentWidthDxa = 14570)
    val docxOut = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(docxOut, wordBody, landscape = true, fontFamily = layout.fontFamily)
    validateOoxmlArchive(
      docxOut.toByteArray(),
      requiredEntries = listOf("[Content_Types].xml", "word/document.xml", "word/styles.xml", "word/fontTable.xml"),
    )

    // 2. Excel (.xlsx) preserving full layout (merges, cols, styles, numeric cells, landscape setup)
    val xlsxOut = ByteArrayOutputStream()
    DocumentExporter.writeLayoutXlsxToStream(xlsxOut, layout)
    validateOoxmlArchive(
      xlsxOut.toByteArray(),
      requiredEntries = listOf("[Content_Types].xml", "xl/workbook.xml", "xl/styles.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"),
    )

    // 3. PowerPoint (.pptx) 16:9 widescreen with native <a:tbl> table slide & 2-column card slide
    val aiData = AiAnalysisResult(documentType = "Hóa đơn bán hàng", layout = layout)
    val slides = DocumentExporter.buildStructuredSlidesFromLayout(aiData, layout)
    assertTrue("Expected at least 3 slides (2-col, table, bullets), got ${slides.size}", slides.size >= 3)
    assertTrue("Expected native table slide", slides.any { it.table != null })
    assertTrue("Expected 2-column slide", slides.any { it.leftColumn.isNotEmpty() && it.rightColumn.isNotEmpty() })

    val pptxOut = ByteArrayOutputStream()
    DocumentExporter.writePptxToStream(pptxOut, slides, fontFamily = layout.fontFamily)
    validateOoxmlArchive(
      pptxOut.toByteArray(),
      requiredEntries = listOf("[Content_Types].xml", "ppt/presentation.xml", "ppt/slides/slide1.xml", "ppt/slides/slide2.xml", "ppt/slides/slide3.xml"),
    )
  }

  @Test
  fun parsePageSelectionSpecSupportsRangesUnderscoresAndLists() {
    assertEquals(listOf(0, 1), DocumentExporter.parsePageSelectionSpec("1-2", 4))
    assertEquals(listOf(0, 1), DocumentExporter.parsePageSelectionSpec("1_2", 4))
    assertEquals(listOf(0, 2, 3), DocumentExporter.parsePageSelectionSpec("1, 3-4", 4))
    assertEquals(listOf(0, 1, 2), DocumentExporter.parsePageSelectionSpec("3-1", 4))
    assertEquals(listOf(1, 3), DocumentExporter.parsePageSelectionSpec("2 4", 4))
    assertEquals(listOf(2, 3), DocumentExporter.parsePageSelectionSpec("3-9", 4))
    assertEquals("1-2", DocumentExporter.formatPageSelectionSummary(listOf(0, 1)))
    assertEquals("1, 3-4", DocumentExporter.formatPageSelectionSummary(listOf(0, 2, 3)))
  }

  @Test
  fun docxEmbedsInlineImageBlocksWithValidOoxmlDrawingAndMediaParts() {
    val blocks =
      listOf(
        DocumentBlock(
          type = "IMAGE",
          pageIndex = 0,
          bbox = listOf(15, 340, 145, 660),
          align = "CENTER",
          widthPercent = 45,
          caption = "Hình vẽ đề bài",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "A. 3 hình   B. 6 hình   C. 5 hình   D. 4 hình",
          align = "LEFT",
          bold = true,
        ),
      )
    val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val embedded = mutableListOf<DocumentExporter.DocxEmbeddedImage>()
    val bodyXml =
      DocumentExporter.renderLayoutBlocksToWordXml(
        blocks = blocks,
        fontFamily = "Times New Roman",
        contentWidthDxa = 9355,
        imageResolver = { Triple(fakePng, 320, 140) },
        embeddedImages = embedded,
      )
    assertEquals(1, embedded.size)
    assertTrue("Expected <w:drawing> in body XML", bodyXml.contains("<w:drawing>") && bodyXml.contains("r:embed=\"rIdImg1\""))

    val docxOut = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(docxOut, bodyXml, landscape = false, fontFamily = "Times New Roman", embeddedImages = embedded)
    val bytes = docxOut.toByteArray()
    validateOoxmlArchive(
      bytes,
      requiredEntries = listOf("[Content_Types].xml", "word/_rels/document.xml.rels", "word/document.xml", "word/media/image1.png"),
    )
  }
}
