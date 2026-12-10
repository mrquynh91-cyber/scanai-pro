package com.scanai.app.export

import com.scanai.app.data.model.SlideData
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
}
