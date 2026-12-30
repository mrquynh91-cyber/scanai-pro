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

  @Test
  fun resolveDocumentLayoutHonorsOriginalOcrToggleAndAvoidsDoubleBullets() {
    val aiResult =
      AiAnalysisResult(
        extractedText = "a) Phạm vi hành nghề gốc\nb) Quyết định gốc",
        correctedText = "a) Phạm vi hành nghề đã sửa\nb) Quyết định đã sửa",
        layout =
          DocumentLayout(
            orientation = "PORTRAIT",
            fontFamily = "Times New Roman",
            blocks =
              listOf(
                DocumentBlock(type = "BULLET", text = "a) Phạm vi hành nghề đã sửa"),
                DocumentBlock(type = "BULLET", text = "b) Quyết định đã sửa"),
              ),
          ),
      )

    // 1. When user selects "Bản gốc OCR" (useCorrectedText = false), MUST use extractedText, NOT AI-corrected blocks!
    val origLayout = DocumentExporter.resolveDocumentLayout(aiResult, emptyList(), useCorrectedText = false)
    val origCombined = origLayout.blocks.joinToString("\n") { it.text }
    assertTrue("Expected original OCR text in layout, got: $origCombined", origCombined.contains("Phạm vi hành nghề gốc"))
    assertTrue("Must not leak AI-corrected text when useCorrectedText=false", !origCombined.contains("đã sửa"))

    // 2. When rendering BULLET blocks already prefixed with "a)", must NOT prepend extra "• "
    val xml = DocumentExporter.renderLayoutBlocksToWordXml(aiResult.layout.blocks)
    assertTrue("Should keep 'a) Phạm vi...' without prepending '• '", xml.contains("a) Phạm vi hành nghề đã sửa") && !xml.contains("• a)"))
  }

  @Test
  fun mergeChunkResultsRemapsImagePageIndexAndInsertsSmartPageBreaks() {
    // 1. Mid-sentence flowing continuation (e.g. multi-page circular): NO hard PAGE_BREAK
    val flow1 =
      AiAnalysisResult(
        documentType = "Công văn",
        extractedText = "Trang 1-2 gốc",
        correctedText = "Trang 1-2 sửa",
        layout =
          DocumentLayout(
            blocks = listOf(DocumentBlock(type = "PARAGRAPH", text = "Nội dung câu đang dở")),
          ),
      )
    val flow2 =
      AiAnalysisResult(
        documentType = "Công văn",
        extractedText = "Trang 3-4 gốc",
        correctedText = "Trang 3-4 sửa",
        layout =
          DocumentLayout(
            blocks =
              listOf(
                DocumentBlock(type = "PARAGRAPH", text = "tiếp nối sang trang sau."),
                DocumentBlock(type = "IMAGE", pageIndex = 1, bbox = listOf(10, 10, 200, 200)),
              ),
          ),
      )
    val mergedFlow = com.scanai.app.data.remote.ScanAiApiClient.mergeChunkResults(listOf(0 to flow1, 2 to flow2))
    assertTrue(mergedFlow.extractedText.contains("Trang 1-2 gốc") && mergedFlow.extractedText.contains("Trang 3-4 gốc"))
    assertTrue("Mid-sentence flowing continuation must NOT inject PAGE_BREAK", mergedFlow.layout.blocks.none { it.type == "PAGE_BREAK" })
    val imgBlock = mergedFlow.layout.blocks.first { it.type == "IMAGE" }
    assertEquals("Chunk-2 relative pageIndex 1 with offset 2 must map to page 3", 3, imgBlock.pageIndex)

    // 2. Independent invoice/form pages (signature -> new TITLE): MUST inject PAGE_BREAK
    val inv1 =
      AiAnalysisResult(
        layout = DocumentLayout(blocks = listOf(DocumentBlock(type = "TWO_COLUMN", rightLines = listOf("Người bán hàng")))),
      )
    val inv2 =
      AiAnalysisResult(
        layout = DocumentLayout(blocks = listOf(DocumentBlock(type = "TITLE", text = "PHIẾU XUẤT KHO"))),
      )
    val mergedInvoices = com.scanai.app.data.remote.ScanAiApiClient.mergeChunkResults(listOf(0 to inv1, 1 to inv2))
    assertTrue("Independent invoice pages MUST inject PAGE_BREAK between pages", mergedInvoices.layout.blocks.any { it.type == "PAGE_BREAK" })
  }

  @Test
  fun fastWordFlattensBlocksLocallyAndProducesValidEditableDocx() {
    val blocks =
      listOf(
        DocumentBlock(
          type = "TWO_COLUMN",
          leftLines = listOf("BỘ Y TẾ"),
          rightLines = listOf("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", "Độc lập - Tự do - Hạnh phúc"),
        ),
        DocumentBlock(type = "HEADING", text = "1. Việc xác định phạm vi hành nghề", bold = true),
        DocumentBlock(type = "PARAGRAPH", text = "a) Phạm vi hành nghề trên giấy phép hành nghề;"),
        DocumentBlock(
          type = "TABLE",
          headers = listOf("STT", "Nội dung"),
          rows = listOf(listOf("1", "Vướng mắc Thông tư 32")),
          columnWidthsPct = listOf(20, 80),
          columnAligns = listOf("CENTER", "LEFT"),
        ),
      )
    val plain = com.scanai.app.data.remote.ScanAiApiClient.flattenBlocksToPlainText(blocks)
    assertTrue(plain.contains("BỘ Y TẾ") && plain.contains("Vướng mắc Thông tư 32"))

    val xml = DocumentExporter.renderLayoutBlocksToWordXml(blocks, fontFamily = "Times New Roman")
    val out = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(out, xml, landscape = false, fontFamily = "Times New Roman")
    validateOoxmlArchive(
      out.toByteArray(),
      requiredEntries = listOf("[Content_Types].xml", "word/document.xml"),
    )
  }

  @Test
  fun twoColumnSignatureEmbedsStampImageAndParagraphSupportsFirstLineIndent() {
    val blocks =
      listOf(
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Trên đây là ý kiến của Bộ Y tế để Bảo hiểm Xã hội Việt Nam được biết và thực hiện.",
          align = "JUSTIFY",
          firstLineIndent = true,
          fontSizePt = 12,
        ),
        DocumentBlock(
          type = "TWO_COLUMN",
          leftLines = listOf("Nơi nhận:", "- Như trên;", "- Lưu: VT, KCB."),
          rightLines = listOf("KT. BỘ TRƯỞNG", "THỨ TRƯỞNG", "(Đóng dấu)", "Trần Văn Thuấn"),
          leftAlign = "LEFT",
          rightAlign = "CENTER",
          pageIndex = 0,
          rightImageBbox = listOf(600, 500, 740, 780),
        ),
      )
    val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val embedded = mutableListOf<DocumentExporter.DocxEmbeddedImage>()
    val xml =
      DocumentExporter.renderLayoutBlocksToWordXml(
        blocks = blocks,
        fontFamily = "Times New Roman",
        contentWidthDxa = 9355,
        imageResolver = { Triple(fakePng, 280, 140) },
        embeddedImages = embedded,
      )
    assertEquals(1, embedded.size)
    assertTrue("Expected firstLine indent 567 dxa", xml.contains("w:firstLine=\"567\""))
    assertTrue("Expected embedded stamp drawing in right column", xml.contains("<w:drawing>") && xml.contains("rIdImg1"))
    assertTrue("Must replace '(Đóng dấu)' placeholder with actual stamp image", !xml.contains("(Đóng dấu)"))
    assertTrue("Must keep signer name after stamp", xml.indexOf("<w:drawing>") < xml.indexOf("Trần Văn Thuấn"))

    val out = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(out, xml, landscape = false, fontFamily = "Times New Roman", embeddedImages = embedded)
    validateOoxmlArchive(
      out.toByteArray(),
      requiredEntries = listOf("[Content_Types].xml", "word/document.xml", "word/media/image1.png"),
    )
  }

  @Test
  fun inlineMarkdownBoldItalicRunsAndColorStampIsolationWorkCleanly() {
    val xml =
      DocumentExporter.docxParagraph(
        text = "***Trả lời:*** Theo điều 7, *\"Người hành nghề là điều dưỡng viên\"* và **2 * 3 = 6**.",
        bold = false,
        sizeHalfPt = 26,
        align = "JUSTIFY",
        fontFamily = "Times New Roman",
      )
    assertTrue("Expected bold+italic run for Trả lời:", xml.contains("<w:b/><w:bCs/><w:i/><w:iCs/>") && xml.contains("Trả lời:"))
    assertTrue("Expected italic run for quoted clause", xml.contains("<w:i/><w:iCs/>") && xml.contains("Người hành nghề là điều dưỡng viên"))
    assertTrue("Expected bold run keeping literal 2 * 3 = 6", xml.contains("2 * 3 = 6"))
    assertTrue("Must not leak raw markdown asterisks", !xml.contains("***") && !xml.contains("**"))

    // Test color-smart stamp/signature isolation: 40x40 image with black text at top (y=2..5)
    // and red stamp + blue signature in center (x=15..25, y=15..25)
    val w = 40
    val h = 40
    val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
    for (x in 5..35) {
      pixels[3 * w + x] = 0xFF1A1A1A.toInt() // Neutral black printed text ("KT. BỘ TRƯỞNG")
    }
    for (y in 16..24) {
      for (x in 16..24) {
        pixels[y * w + x] = if (x < 20) 0xFFDC2626.toInt() else 0xFF1D4ED8.toInt() // Red stamp + blue signature
      }
    }
    val tight = DocumentExporter.isolateColoredStampPixels(pixels, w, h)
    assertTrue("Expected tight bounds around colored stamp/signature", tight != null)
    // Top black text row must be erased to pure white!
    assertEquals(0xFFFFFFFF.toInt(), pixels[3 * w + 10])
    // Red stamp & blue signature pixels must remain intact!
    assertEquals(0xFFDC2626.toInt(), pixels[20 * w + 18])
    assertEquals(0xFF1D4ED8.toInt(), pixels[20 * w + 22])
    assertTrue("Tight crop yMin should skip top black text row", tight!![1] >= 8)
  }

  @Test
  fun tocDottedLeaderUsesNativeWordTabStopAndTableStripsImagePlaceholders() {
    val blocks =
      listOf(
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Chapter 1: Set up your Precision 7680........................................ 5",
          bold = true,
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Dimensions and weight....................................................... 13",
          bold = false,
        ),
        DocumentBlock(
          type = "TABLE",
          headers = listOf("Resources", "Description"),
          rows = listOf(listOf("[Image]", "Dell Product Registration")),
        ),
      )
    val xml = DocumentExporter.renderLayoutBlocksToWordXml(blocks, fontFamily = "Arial", contentWidthDxa = 9355)
    assertTrue("Expected native Word right-aligned dotted tab stop", xml.contains("w:leader=\"dot\"") && xml.contains("<w:tab/>"))
    assertTrue("Must not emit raw long dot strings that wrap in Word", !xml.contains("........"))
    assertTrue("Must strip literal [Image] placeholder in table cells", !xml.contains("[Image]") && xml.contains("Dell Product Registration"))

    // Adjacent TWO_COLUMN followed by TABLE must have a separating <w:p> so Word never merges them!
    val invoiceXml =
      DocumentExporter.renderLayoutBlocksToWordXml(
        listOf(
          DocumentBlock(type = "TWO_COLUMN", leftLines = listOf("Tên khách hàng: A"), rightLines = listOf("STT: AO 97390")),
          DocumentBlock(type = "TABLE", headers = listOf("STT", "Tên hàng", "Đơn giá"), rows = listOf(listOf("1", "Keyboard", "275.000,00"))),
        ),
        fontFamily = "Arial",
        contentWidthDxa = 14570,
      )
    assertTrue("Expected spacer <w:p> between adjacent TWO_COLUMN and TABLE", invoiceXml.contains("</w:tbl>\n<w:p>") && !invoiceXml.contains("</w:tbl>\n<w:tbl>"))
  }

  @Test
  fun a3LandscapePdfPreservesA3SizeAndMergesSplitRightHalfImages() {
    val a3Page =
      com.scanai.app.data.model.ScannedPage(
        id = "p1",
        originalPath = "",
        processedPath = "",
        pageWidthPt = 1191,
        pageHeightPt = 842,
      )
    val (wDxa, hDxa, isLand) = DocumentExporter.resolveWordPageSizeDxa(a3Page, landscapeFallback = false)
    assertEquals(23820, wDxa)
    assertEquals(16840, hDxa)
    assertTrue(isLand)

    val capturedBboxes = mutableListOf<List<Int>>()
    val embedded = mutableListOf<DocumentExporter.DocxEmbeddedImage>()
    val spreadBlocks =
      listOf(
        DocumentBlock(
          type = "TABLE",
          headers = listOf("STT", "Năm", "Hạng mục", "Tên công trình", "Giá trị"),
          rows = listOf(listOf("43", "2021", "Kèo thép", "Cheng Chia Wood", "4.225.700.000 VNĐ")),
          fillColor = "0B6CB8",
        ),
        DocumentBlock(type = "TITLE", text = "CÁC HỢP ĐỒNG TIÊU BIỂU"),
        DocumentBlock(type = "IMAGE", pageIndex = 1, bbox = listOf(140, 540, 520, 820)),
        DocumentBlock(type = "IMAGE", pageIndex = 1, bbox = listOf(500, 540, 940, 820)),
      )
    val spreadXml =
      DocumentExporter.tryRenderLandscapeBookletSpread(
        secBlocks = spreadBlocks,
        fontFamily = "Arial",
        totalWidthDxa = wDxa - 1720,
        pageHeightDxa = hDxa,
        imageResolver = { b ->
          capturedBboxes.add(b.bbox)
          Triple(byteArrayOf(1, 2, 3), 800, 1000)
        },
        embeddedImages = embedded,
      )
    assertTrue("Expected non-null A3 spread XML", spreadXml != null)
    assertEquals("Two split right-half images must merge into 1 unified uncut image", 1, capturedBboxes.size)
    assertEquals("Merged bbox must span full right half up to x>=975 without clipping", listOf(140, 530, 940, 975), capturedBboxes[0])
    assertTrue("Header fill color 0B6CB8 must be preserved", spreadXml!!.contains("w:fill=\"0B6CB8\""))
  }
}
