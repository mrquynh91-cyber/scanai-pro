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
}
