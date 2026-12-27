package com.scanai.app.export

import com.scanai.app.data.model.DocumentBlock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordRichLayoutTest {

  @Test
  fun boardingPassMultiColumnAndColorsRenderValidOoxml() {
    val blocks =
      listOf(
        DocumentBlock(
          type = "TITLE",
          text = "Dinh / Van Quynh Mr",
          align = "LEFT",
          bold = true,
          fontSizePt = 18,
          textColor = "#8B1A2B",
        ),
        DocumentBlock(
          type = "TABLE",
          headers = listOf("CHUYẾN BAY", "GHẾ", "GIỜ LÊN MÁY BAY", "NHÓM", "CỬA"),
          rows = listOf(listOf("[#8B1A2B]**9G893**[/#]", "[#8B1A2B]**3J**[/#]", "[#8B1A2B]**23:00**[/#]", "[#8B1A2B]**5**[/#]", "[#8B1A2B]**Kiểm tra màn hình**[/#]")),
          borderless = true,
          borderColor = "8B1A2B",
          fontSizePt = 11,
        ),
        DocumentBlock(
          type = "MULTI_COLUMN",
          columns =
            listOf(
              listOf("[#8B1A2B]**Lưu ý**[/#]", "Hành khách vui lòng dành đủ thời gian..."),
              listOf("[#8B1A2B]**Khởi hành**[/#]", "Sun PhuQuoc Airways kính chúc..."),
              listOf("**HẠNG**", "[#8B1A2B]ECONOMY[/#]", "**MÃ ĐẶT CHỖ**", "[#8B1A2B]5OPGUR[/#]"),
            ),
          columnWidthsPct = listOf(37, 37, 26),
          columnAligns = listOf("LEFT", "LEFT", "LEFT"),
          columnBorderColors = listOf("", "", "8B1A2B"),
          fontSizePt = 10,
        ),
      )

    val xml = DocumentExporter.renderLayoutBlocksToWordXml(blocks, fontFamily = "Arial")

    // Verify maroon text color is emitted
    assertTrue("Expected maroon text color <w:color w:val=\"8B1A2B\"/>", xml.contains("<w:color w:val=\"8B1A2B\"/>"))
    // Verify inline color tags were stripped from visible text
    assertFalse("Inline [#8B1A2B] markup should not leak into XML text", xml.contains("[#8B1A2B]"))
    assertFalse("Inline [/#] markup should not leak into XML text", xml.contains("[/#]"))
    // Verify borderless flight info table has colored outer border and NO gray header fill
    assertTrue("Expected colored outer border on flight card", xml.contains("w:color=\"8B1A2B\""))
    assertFalse("Borderless table should not emit gray E2E8F0 header fill", xml.contains("w:fill=\"E2E8F0\""))
    // Verify 3-column layout has 3 side-by-side grid columns and right-side box border
    assertTrue("Expected 3rd column bordered box <w:tcBorders>", xml.contains("<w:tcBorders>"))
    assertTrue("Expected 5OPGUR in right column", xml.contains("5OPGUR"))
    assertTrue("Expected Lưu ý in left column", xml.contains("Lưu ý"))
  }
}
