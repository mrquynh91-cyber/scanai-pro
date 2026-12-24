package com.scanai.app.pdfeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPdfEditorMathTest {

  @Test
  fun smartBackgroundSamplerIgnoresDarkInkSpecksAndMatchesScannedPaper() {
    // Simulate outer border ring: 80% warm off-white scanned paper (236, 234, 228) + 20% dark table border/ink (25, 25, 25)
    val paperPixel = (0xFF shl 24) or (236 shl 16) or (234 shl 8) or 228
    val inkPixel = (0xFF shl 24) or (25 shl 16) or (25 shl 8) or 25
    val samples = List(80) { paperPixel } + List(20) { inkPixel }

    val bg = SmartPdfEditorEngine.computePaperColorFromRingSamples(samples)
    val r = (bg shr 16) and 0xFF
    val g = (bg shr 8) and 0xFF
    val b = bg and 0xFF

    assertEquals(236, r)
    assertEquals(234, g)
    assertEquals(228, b)
  }

  @Test
  fun screenTouchToPageNormMatchesZoomedAndPannedGraphicsLayerInverse() {
    val viewW = 1080f
    val viewH = 1800f
    val fitOffX = 40f
    val fitOffY = 150f
    val fitDrawW = 1000f
    val fitDrawH = 1500f

    val targetNx = 0.625f
    val targetNy = 0.340f
    val scale = 3.2f
    val panX = -145f
    val panY = 92f

    // Forward projection (same as Compose graphicsLayer centered at viewW/2, viewH/2)
    val unzoomedX = fitOffX + targetNx * fitDrawW
    val unzoomedY = fitOffY + targetNy * fitDrawH
    val cx = viewW * 0.5f
    val cy = viewH * 0.5f
    val screenX = (unzoomedX - cx) * scale + cx + panX
    val screenY = (unzoomedY - cy) * scale + cy + panY

    val (nx, ny) =
      SmartPdfEditorEngine.screenTouchToPageNorm(
        touchX = screenX,
        touchY = screenY,
        viewW = viewW,
        viewH = viewH,
        scale = scale,
        panX = panX,
        panY = panY,
        fitOffX = fitOffX,
        fitOffY = fitOffY,
        fitDrawW = fitDrawW,
        fitDrawH = fitDrawH,
      )

    assertEquals(targetNx, nx, 0.0005f)
    assertEquals(targetNy, ny, 0.0005f)
  }

  @Test
  fun editedFileNameAppendsSuffixCleanlyWithoutDuplication() {
    assertEquals("phieu_giao_hang_edited.pdf", SmartPdfEditorEngine.buildEditedFileName("phieu_giao_hang.pdf"))
    assertEquals("hop_dong_edited.pdf", SmartPdfEditorEngine.buildEditedFileName("hop_dong_edited.PDF"))
  }

  @Test
  fun fontSizeRatioEstimationStaysWithinSensibleBounds() {
    assertEquals(0.017f, SmartPdfEditorEngine.estimateFontSizeRatio(0.025f), 0.001f)
    assertTrue(SmartPdfEditorEngine.estimateFontSizeRatio(0.001f) >= 0.007f)
    assertTrue(SmartPdfEditorEngine.estimateFontSizeRatio(0.50f) <= 0.11f)
  }

  @Test
  fun autoFitFontMetricsPreventsOverflowBeyondCellWidth() {
    // Line measured 260px inside a 200px table cell -> must shrink cleanly to <= 200px!
    val (size, scaleX) = SmartPdfEditorEngine.computeFittedFontMetrics(20f, 260f, 200f)
    val effectiveRatio = (size / 20f) * scaleX
    assertTrue("Expected fitted width <= 200px, got ${260f * effectiveRatio}", 260f * effectiveRatio <= 201f)
    assertTrue("scaleX must remain readable (>= 0.90)", scaleX >= 0.899f)
  }

  @Test
  fun detectsDominantPdfFontFamilyFromEmbeddedBaseFontMetadata() {
    assertEquals(
      PdfFontFamily.SANS_CLASSIC,
      SmartPdfEditorEngine.detectDominantPdfFontFamilyFromMetadata("/BaseFont /ABCDEF+ArialMT /BaseFont /BCDEFG+Arial-BoldMT"),
    )
    assertEquals(
      PdfFontFamily.SERIF,
      SmartPdfEditorEngine.detectDominantPdfFontFamilyFromMetadata("/BaseFont /ABCDE1+TimesNewRomanPSMT /BaseFont /Times-Bold"),
    )
    assertEquals(
      PdfFontFamily.MONOSPACE,
      SmartPdfEditorEngine.detectDominantPdfFontFamilyFromMetadata("/BaseFont /CourierNewPSMT"),
    )
    assertEquals(
      PdfFontFamily.SANS_CLASSIC,
      SmartPdfEditorEngine.detectDominantPdfFontFamilyFromMetadata("scanned-image-only-pdf-no-basefont"),
    )
  }

  @Test
  fun inkColorSamplerMatchesOriginalCharcoalInkIgnoringAntiAliasHalo() {
    val charcoalInk = (0xFF shl 24) or (56 shl 16) or (56 shl 8) or 56
    val antiAliasFringe = (0xFF shl 24) or (175 shl 16) or (175 shl 8) or 175
    val samples = List(60) { charcoalInk } + List(40) { antiAliasFringe }

    val sampled = SmartPdfEditorEngine.computeInkColorFromSamples(samples)
    val r = (sampled shr 16) and 0xFF
    val g = (sampled shr 8) and 0xFF
    val b = sampled and 0xFF
    assertEquals(56, r)
    assertEquals(56, g)
    assertEquals(56, b)
  }

  @Test
  fun partialEditPlanPreservesOriginalLinePixelsWhenAppendingOrEditingTail() {
    val origLine = "Thí sinh trả lời từ câu 1 đến câu 20, mỗi câu hỏi thí sinh chỉ chọn một phương án."
    val base =
      PdfTextOverlay(
        pageIndex = 0,
        text = origLine,
        originalText = origLine,
        leftNorm = 0.06f,
        topNorm = 0.25f,
        widthNorm = 0.72f,
        heightNorm = 0.020f,
        fontSizeRatio = 0.014f,
        inkRightNorm = 0.778f,
        wordBoxes =
          listOf(
            DetectedWordBox("Thí", 0.060f, 0.095f),
            DetectedWordBox("sinh", 0.100f, 0.145f),
            DetectedWordBox("chọn", 0.560f, 0.610f),
            DetectedWordBox("phương", 0.650f, 0.720f),
            DetectedWordBox("án.", 0.726f, 0.778f),
          ),
      )

    // 1. Unchanged -> NoOp (zero whiteout, zero redraw!)
    val noOp = SmartPdfEditorEngine.computePartialEditPlan(base)
    assertTrue("Unchanged text must be NoOp", noOp is SmartPdfEditorEngine.PartialEditPlan.NoOp)

    // 2. Pure suffix append (" đúng") -> AppendOnly right at inkRightNorm (zero whiteout on original line!)
    val appended = SmartPdfEditorEngine.computePartialEditPlan(base.copy(text = "$origLine đúng"))
    assertTrue("Appending at end must use AppendOnly", appended is SmartPdfEditorEngine.PartialEditPlan.AppendOnly)
    val app = appended as SmartPdfEditorEngine.PartialEditPlan.AppendOnly
    assertEquals(0.778f, app.startXNorm, 0.001f)
    assertEquals(" đúng", app.drawText)

    // 3. Replacing only the trailing word while keeping leading words -> TailReplace
    val tailEdit =
      SmartPdfEditorEngine.computePartialEditPlan(
        base.copy(
          originalText = "Thí sinh chọn phương án.",
          text = "Thí sinh chọn đáp án đúng.",
        )
      )
    assertTrue("Editing trailing words must use TailReplace", tailEdit is SmartPdfEditorEngine.PartialEditPlan.TailReplace)
    val tr = tailEdit as SmartPdfEditorEngine.PartialEditPlan.TailReplace
    assertTrue("Whiteout must start strictly after 'chọn' (0.610)", tr.whiteoutLeftNorm > 0.610f)
    assertEquals(" đáp án đúng.", tr.drawText)

    // 4. Moved overlay -> FullReplace
    val moved = SmartPdfEditorEngine.computePartialEditPlan(base.copy(text = "$origLine đúng", wasMoved = true))
    assertTrue("Moved overlay must use FullReplace", moved is SmartPdfEditorEngine.PartialEditPlan.FullReplace)
  }

  @Test
  fun detectsLatexComputerModernAndVnrSerifPdfFonts() {
    val latexMeta = "/BaseFont /ABCDEF+VNR10 /BaseFont /GHIJKL+VNTI10 /BaseFont /MNOPQR+CMR10"
    assertEquals(
      PdfFontFamily.SERIF,
      SmartPdfEditorEngine.detectDominantPdfFontFamilyFromMetadata(latexMeta),
    )
  }

  @Test
  fun detectsItalicForwardSlantVsUprightStrokes() {
    val bw = 120
    val bh = 32
    val upright = BooleanArray(bw * bh)
    val italic = BooleanArray(bw * bh)

    // Draw 6 vertical upright stems (width 2px) vs 6 forward-slanted italic stems (~14 deg: dx = +0.25 * (bot - y))
    for (stem in 0 until 6) {
      val baseX = 12 + stem * 16
      for (y in 4..26) {
        for (t in 0..1) {
          upright[y * bw + (baseX + t)] = true
          val shift = ((26 - y) * 0.25f).toInt()
          italic[y * bw + (baseX + shift + t)] = true
        }
      }
    }

    assertTrue(
      "Expected upright strokes to NOT be classified as italic",
      !SmartPdfEditorEngine.detectItalicSlantFromInk(upright, bw, bh, 4, 26, 8, 112),
    )
    assertTrue(
      "Expected 14-degree forward-slanted strokes to be classified as italic",
      SmartPdfEditorEngine.detectItalicSlantFromInk(italic, bw, bh, 4, 26, 8, 115),
    )
  }
}
