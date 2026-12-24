package com.scanai.app.export

import com.scanai.app.data.model.DocumentBlock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordMathOmmlConverterTest {

  private fun parseXmlStrictly(xml: String) {
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
  }

  @Test
  fun convertsCanThoMathExamFormulasToValidEditableOmmlXml() {
    val examBlocks =
      listOf(
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 1.** Hàm số \$y = \\frac{1}{4}x^2\$ có đồ thị là hình vẽ nào dưới đây?",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 6.** Cho tứ giác \$ABCD\$ nội tiếp đường tròn và \$\\widehat{ABC} = 45^{\\circ}\$. Số đo của \$\\widehat{ADC}\$ bằng",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 8.** Giá trị của biểu thức \$\\frac{\\sqrt{125}-2\\sqrt{5}}{\\sqrt{45}}\$ bằng",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 13.** Gọi \$x_1, x_2\$ là hai nghiệm của phương trình \$x^2 + 4x - 1 = 0\$. Giá trị của \$x_1 + x_2 + x_1 x_2\$ bằng",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 14.** Nghiệm của bất phương trình \$3x - 6 < 0\$ là: A. \$x < -2\$. B. \$x < 2\$. C. \$x > 2\$.",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "**Câu 15.** Thể tích hình cầu bán kính \$9\\text{ cm}\$ là \$972\\pi\\text{ cm}^3\$.",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Hệ phương trình: \$\\begin{cases} x + y = 8 \\\\ 11x + 9y = 84 \\end{cases} \\Leftrightarrow \\begin{cases} x = 6 \\\\ y = 2 \\end{cases}\$.",
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Ta có \$S_{ACO} = \\frac{1}{2} \\cdot R \\cdot \\sqrt{4R^2 - R^2} = \\frac{\\sqrt{3}R^2}{2}\$ và \$\\left(\\frac{MD}{AD}\\right)\$.",
        ),
        DocumentBlock(
          type = "TABLE",
          headers = listOf("x", "-2", "-1", "0", "1", "2"),
          rows = listOf(listOf("y = -\\frac{3}{2}x^2", "-6", "-1,5", "0", "-1,5", "-6")),
        ),
        DocumentBlock(
          type = "PARAGRAPH",
          text = "Chọn đáp án",
          align = "JUSTIFY",
        ),
      )

    val bodyXml = DocumentExporter.renderLayoutBlocksToWordXml(examBlocks)

    // Verify NO raw LaTeX tokens leak into Word text
    assertFalse("Raw \\frac must not appear in Word XML", bodyXml.contains("\\frac"))
    assertFalse("Raw \\sqrt must not appear in Word XML", bodyXml.contains("\\sqrt"))
    assertFalse("Raw \\widehat must not appear in Word XML", bodyXml.contains("\\widehat"))
    assertFalse("Raw \\begin{cases} must not appear in Word XML", bodyXml.contains("\\begin{cases}"))
    assertFalse("Raw \\Leftrightarrow must not appear in Word XML", bodyXml.contains("\\Leftrightarrow"))
    assertFalse("Raw \\circ must not appear in Word XML", bodyXml.contains("\\circ"))
    assertFalse("Raw \\text{ must not appear in Word XML", bodyXml.contains("\\text{"))

    // Verify native OMML structures are emitted
    assertTrue("Expected native <m:oMath>", bodyXml.contains("<m:oMath>"))
    assertTrue("Expected native OMML fraction <m:f>", bodyXml.contains("<m:f><m:num>"))
    assertTrue("Expected native OMML square root <m:rad>", bodyXml.contains("<m:rad>"))
    assertTrue("Expected native OMML superscript <m:sSup>", bodyXml.contains("<m:sSup>"))
    assertTrue("Expected native OMML subscript <m:sSub>", bodyXml.contains("<m:sSub>"))
    assertTrue("Expected native OMML widehat accent <m:acc>", bodyXml.contains("<m:acc>"))
    assertTrue("Expected native OMML cases brace + equation array <m:eqArr>", bodyXml.contains("<m:eqArr>"))
    assertTrue("Expected clean degree symbol 45°", bodyXml.contains("45"))
    assertTrue("Expected Unicode ⇔ symbol", bodyXml.contains("⇔"))
    assertTrue("Expected Unicode π symbol", bodyXml.contains("π"))

    // Verify short line "Chọn đáp án" downgraded from JUSTIFY ("both") to "left"
    assertFalse(
      "Short line 'Chọn đáp án' must not use full justify",
      bodyXml.contains("<w:jc w:val=\"both\"/></w:pPr><w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"Times New Roman\" w:cs=\"Times New Roman\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr><w:t xml:space=\"preserve\">Chọn đáp án"),
    )

    // Build full .docx zip and validate EVERY XML entry strictly with namespace-aware XML parser!
    val baos = ByteArrayOutputStream()
    DocumentExporter.writeDocxToStream(baos, bodyXml)
    val entries = mutableMapOf<String, String>()
    ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
      var e = zis.nextEntry
      while (e != null) {
        if (e.name.endsWith(".xml") || e.name.endsWith(".rels")) {
          entries[e.name] = zis.readBytes().toString(Charsets.UTF_8)
        }
        e = zis.nextEntry
      }
    }
    assertTrue("word/document.xml must declare OMML math namespace", entries["word/document.xml"]!!.contains(WordMathOmmlConverter.MATH_NS))
    assertTrue("word/settings.xml must configure Cambria Math", entries["word/settings.xml"]!!.contains("Cambria Math"))
    assertTrue("word/fontTable.xml must include Cambria Math", entries["word/fontTable.xml"]!!.contains("Cambria Math"))
    entries.forEach { (name, xml) ->
      try {
        parseXmlStrictly(xml)
      } catch (ex: Exception) {
        throw AssertionError("Invalid XML in $name: ${ex.message}\n$xml", ex)
      }
    }
  }

  @Test
  fun preservesLiteralEscapedDollarAndCurrencyWithoutClosingDollar() {
    val segs = WordMathOmmlConverter.splitTextAndMath("Giá là \\\$100 và \$x^2 + 1 = 0\$ hoặc \$500.")
    assertTrue(segs.any { it is WordMathOmmlConverter.Segment.PlainText && it.text.contains("\$100") })
    assertTrue(segs.any { it is WordMathOmmlConverter.Segment.MathExpr && it.latex == "x^2 + 1 = 0" })
    assertTrue(segs.any { it is WordMathOmmlConverter.Segment.PlainText && it.text.contains("\$500.") })
  }
}
