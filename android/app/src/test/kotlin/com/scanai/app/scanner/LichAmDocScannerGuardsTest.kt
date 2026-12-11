package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LichAmDocScannerGuardsTest {

  @Test
  fun deskewIsStrictlyBlockedAfterPerspectiveTransform() {
    val lines = listOf(1.5, 1.6, 1.4, 1.5, 1.7, 1.5)
    val deg =
      LichAmDocScannerEngine.computeSafeMedianDeskewDeg(
        lineAnglesDeg = lines,
        perspectiveApplied = true,
      )
    assertEquals(0f, deg, 0.001f)
  }

  @Test
  fun deskewRejectsLargeTiltLikeNinePointFourDegrees() {
    val slanted = listOf(9.4, 9.2, 9.5, 9.1, 9.6, 9.3)
    val deg =
      LichAmDocScannerEngine.computeSafeMedianDeskewDeg(
        lineAnglesDeg = slanted,
        perspectiveApplied = false,
      )
    assertEquals(0f, deg, 0.001f)
  }

  @Test
  fun deskewUsesMedianOfHorizontalLinesAndIgnoresDiagonalOutliers() {
    val lines = listOf(1.8, 1.7, 1.9, 1.8, 1.6, 1.8, -14.5, 22.0)
    val deg =
      LichAmDocScannerEngine.computeSafeMedianDeskewDeg(
        lineAnglesDeg = lines,
        perspectiveApplied = false,
      )
    assertEquals(1.8f, deg, 0.05f)
  }

  @Test
  fun autoCropRejectsTinyInnerBoxBelow16PercentArea() {
    val tinyBox =
      listOf(
        NormPoint(0.35f, 0.35f),
        NormPoint(0.65f, 0.35f),
        NormPoint(0.65f, 0.55f),
        NormPoint(0.35f, 0.55f),
      )
    assertFalse(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = tinyBox,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.06f,
      )
    )
  }

  @Test
  fun autoCropAcceptsLandscapeA5EmsReceiptInPortraitFrame() {
    // Matches real EMS A5 receipt in portrait camera mode (~29% of frame area, rotated 20°)
    val emsReceipt =
      listOf(
        NormPoint(0.08f, 0.39f),
        NormPoint(0.75f, 0.27f),
        NormPoint(0.93f, 0.61f),
        NormPoint(0.17f, 0.78f),
      )
    assertTrue(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = emsReceipt,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.29f,
      )
    )
  }

  @Test
  fun autoCropAccepts42DegreeRotatedEmsReceiptOnSilverLaptop() {
    // Matches real 42°-rotated EMS receipt on metallic Dell laptop (~28% area, bboxFill ~0.51)
    val rotated42 =
      listOf(
        NormPoint(0.07f, 0.52f),
        NormPoint(0.58f, 0.21f),
        NormPoint(0.94f, 0.45f),
        NormPoint(0.43f, 0.85f),
      )
    assertTrue(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = rotated42,
        imgW = 1000,
        imgH = 1330,
        blobAreaRatio = 0.28f,
      )
    )
  }

  @Test
  fun autoCropRejectsSevereTrapezoidDistortion() {
    val extremeTrap =
      listOf(
        NormPoint(0.30f, 0.08f),
        NormPoint(0.68f, 0.08f),
        NormPoint(0.95f, 0.92f),
        NormPoint(0.05f, 0.92f),
      )
    assertFalse(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = extremeTrap,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.56f,
      )
    )
  }

  @Test
  fun autoCropAcceptsCleanDocumentQuadAbove40PercentArea() {
    val cleanPaper =
      listOf(
        NormPoint(0.10f, 0.06f),
        NormPoint(0.89f, 0.08f),
        NormPoint(0.91f, 0.94f),
        NormPoint(0.09f, 0.93f),
      )
    assertTrue(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = cleanPaper,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.68f,
      )
    )
  }

  @Test
  fun dewarpSkipsMostlyFlatPaperInDefaultMode() {
    val (shouldApply, capPx) =
      LichAmDocScannerEngine.evaluateDewarpDecision(
        measuredArchPx = 4.2,
        tracedLongLines = 8,
        varianceReductionRatio = 0.55,
        imgHeight = 1800,
        strongDewarp = false,
      )
    assertFalse(shouldApply)
    assertTrue(capPx <= 28.0)
  }

  @Test
  fun dewarpActivatesWithReasonableCapForGenuinelyCurvedPage() {
    val (applyDefault, capDefault) =
      LichAmDocScannerEngine.evaluateDewarpDecision(
        measuredArchPx = 15.0,
        tracedLongLines = 7,
        varianceReductionRatio = 0.50,
        imgHeight = 1800,
        strongDewarp = false,
      )
    assertTrue(applyDefault)
    assertTrue(capDefault <= 28.0)

    val (applyStrong, capStrong) =
      LichAmDocScannerEngine.evaluateDewarpDecision(
        measuredArchPx = 8.0,
        tracedLongLines = 5,
        varianceReductionRatio = 0.72,
        imgHeight = 1800,
        strongDewarp = true,
      )
    assertTrue(applyStrong)
    assertTrue(capStrong <= 64.0)
  }

  @Test
  fun autoCropAcceptsCloseupPaperWithDarkTopCornerWedges() {
    val closeupWithTopWedges =
      listOf(
        NormPoint(0.05f, 0.04f),
        NormPoint(0.95f, 0.06f),
        NormPoint(0.99f, 0.99f),
        NormPoint(0.01f, 0.99f),
      )
    assertTrue(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = closeupWithTopWedges,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.92f,
      )
    )
  }

  @Test
  fun labGammaPreservesFaintSmallTextAndRedStampWhileWhiteningPurePaper() {
    // 1. Faint small text in glared left area (L_norm = 208) MUST stay dark & readable (NOT wiped to 255!)
    val faintTextL =
      LichAmDocScannerEngine.enhanceLabLightness(208f, com.scanai.app.data.model.ScanFilterMode.COLOR_ENHANCED)
    assertTrue("Faint text must be darkened by gamma 1.42 (< 200), got $faintTextL", faintTextL < 200f)

    // 2. Truly bright paper (L_norm = 248 -> L_gamma >= 242) snaps cleanly to pure white 255
    val brightPaperL =
      LichAmDocScannerEngine.enhanceLabLightness(248f, com.scanai.app.data.model.ScanFilterMode.COLOR_ENHANCED)
    assertEquals(255f, brightPaperL, 0.01f)

    // 3. Red company stamp on paper (RGB 190,110,110 on bgL 205) stays vivid crimson (+22% saturation)
    val stamp = (0xFF shl 24) or (190 shl 16) or (110 shl 8) or 110
    val outStamp =
      LichAmDocScannerEngine.applyLabTonePixel(stamp, 205f, com.scanai.app.data.model.ScanFilterMode.COLOR_ENHANCED)
    val sr = (outStamp shr 16) and 0xFF
    val sg = (outStamp shr 8) and 0xFF
    val sb = outStamp and 0xFF
    assertTrue("Expected vivid red stamp preserved in LAB (R=$sr, G=$sg, B=$sb)", sr - sg >= 65 && sr - sb >= 65)
  }

  @Test
  fun zhang3dAspectRatioRecoversTrueA5PortraitFromForeshortenedTrapezoid() {
    // Real obliquely photographed portrait A5 EMS receipt (topW=392, botW=587, sideH~620 -> naive W/H=0.934!)
    val tiltedTrapezoid =
      listOf(
        doubleArrayOf(210.0, 210.0), // TL
        doubleArrayOf(602.0, 210.0), // TR
        doubleArrayOf(700.0, 825.0), // BR
        doubleArrayOf(113.0, 825.0), // BL
      )
    val recovered = LichAmDocScannerEngine.estimateTruePerspectiveAspectRatio(tiltedTrapezoid, 810, 1080)
    // True ISO A5 portrait aspect ratio is ~0.707; Zhang 3D must un-squish naive 0.934 down near 0.60..0.78!
    assertTrue("Expected Zhang 3D ratio near A5 portrait (0.60..0.78), got $recovered", recovered in 0.60..0.78)
  }

  @Test
  fun houghQuadDetectorIsolatesMainReceiptWhenAdjacentWhitePaperTouchesCorner() {
    // Reproduce exact user scenario: 240x320 blue desk (score=20, luma=135),
    // main white EMS receipt at x=75..195, y=80..235 (score=245, luma=248),
    // PLUS a second white sheet overlapping bottom-left x=15..80, y=185..310 (touching at x=75..80!)
    val w = 240
    val h = 320
    val score = IntArray(w * h) { 20 }
    val luma = FloatArray(w * h) { 135f }

    // Draw second touching white paper on bottom-left
    for (y in 185..310) {
      for (x in 15..80) {
        score[y * w + x] = 240
        luma[y * w + x] = 245f
      }
    }
    // Draw subtle dark shadow seam along left edge of main receipt where papers touch
    for (y in 185..235) {
      for (x in 74..76) {
        score[y * w + x] = 95
        luma[y * w + x] = 140f
      }
    }
    // Draw main EMS receipt (76..196, 80..235)
    for (y in 80..235) {
      for (x in 76..196) {
        score[y * w + x] = 245
        luma[y * w + x] = 248f
      }
    }

    val result = LichAmDocScannerEngine.detectPaperCornersHough(score, luma, w, h)
    assertTrue("Expected Hough fallback to detect main receipt despite touching paper", result != null)
    val corners = result!!.corners
    assertEquals(4, corners.size)
    // Check TL ≈ (76/240=0.317, 80/320=0.250) and BR ≈ (196/240=0.817, 235/320=0.734)
    assertTrue("TL.x=${corners[0].x} should be near 0.317 (not dragged left to 0.06!)", corners[0].x in 0.27f..0.36f)
    assertTrue("TL.y=${corners[0].y} should be near 0.250", corners[0].y in 0.21f..0.29f)
    assertTrue("BR.x=${corners[2].x} should be near 0.817", corners[2].x in 0.77f..0.86f)
    assertTrue("BR.y=${corners[2].y} should be near 0.734 (not dragged down to 0.97!)", corners[2].y in 0.69f..0.78f)
  }

  @Test
  fun autoCropAcceptsWideAngleSmallerA5EmsSlipAt8PercentArea() {
    // Reproduces exact Page 1 screenshot ratio: 0.416W x 0.197H = 8.2% of wide 4:3 frame
    val smallerA5Slip =
      listOf(
        NormPoint(0.32f, 0.37f),
        NormPoint(0.74f, 0.37f),
        NormPoint(0.74f, 0.57f),
        NormPoint(0.32f, 0.57f),
      )
    assertTrue(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = smallerA5Slip,
        imgW = 1200,
        imgH = 1600,
        blobAreaRatio = 0.082f,
      )
    )
  }
}
