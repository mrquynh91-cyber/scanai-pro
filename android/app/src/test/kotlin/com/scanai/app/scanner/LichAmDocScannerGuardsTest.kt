package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

  @Test
  fun houghDetectorLocksExactReceiptDespiteNearbyTiltedTableBorderAndFlippedTopLeftSheet() {
    // Reproduces exact 2/9, 5/9, 8/9, 9/9 failure mode:
    // - Blue desk (score=15, luma=75)
    // - Main EMS receipt with dense dark text/barcodes at x=58..180 (0.24..0.75), y=99..182 (0.31..0.57)
    // - Large flipped-back white sheet at top-left x=0..84, y=6..124 overlapping receipt TL corner!
    // - Bright tilted right table edge bar at x=190..215 (within ~12px of receipt right edge!)
    // Tight Hough NMS (±4°, ±6px) + paperOrInkPurity must lock EXACTLY onto the EMS receipt!
    val w = 240
    val h = 320
    val score = IntArray(w * h) { 15 }
    val luma = FloatArray(w * h) { 75f }

    // 1. Main EMS receipt (x=58..180, y=99..182) with dense black text/barcode rows
    for (y in 99..182) {
      for (x in 58..180) {
        val isInkRow = (y in 104..114 && x in 105..160 && (x % 3 == 0)) || (y % 7 == 0 && x in 66..172)
        score[y * w + x] = if (isInkRow) 55 else 210
        luma[y * w + x] = if (isInkRow) 95f else 215f
      }
    }
    // 2. Large flipped-back white sheet overlapping top-left (x=0..82, y=8..122, diagonal bottom-right)
    for (y in 8..122) {
      val maxX = if (y < 96) 82 else 82 - ((y - 96) * 26) / 26
      for (x in 0..maxX) {
        score[y * w + x] = 225
        luma[y * w + x] = 228f
      }
    }
    // 3. Strong tilted right table edge bar (full 320px height -> huge Hough votes right next to x=180!)
    for (y in 0 until h) {
      val edgeX = 186 + (y * 22) / h
      for (x in edgeX until w) {
        score[y * w + x] = 220
        luma[y * w + x] = 225f
      }
    }

    val result = LichAmDocScannerEngine.detectPaperCornersHough(score, luma, w, h)
    assertTrue("Expected Hough detector to lock onto EMS receipt (not return null!)", result != null)
    val c = result!!.corners
    assertEquals(4, c.size)
    assertTrue("TL.x=${c[0].x} should be near 0.24", c[0].x in 0.20f..0.28f)
    assertTrue("TR.x=${c[1].x} should be near 0.75 (NOT dragged right to table edge 0.85!)", c[1].x in 0.70f..0.79f)
    assertTrue("TL.y=${c[0].y} should be near 0.31", c[0].y in 0.27f..0.36f)
    assertTrue("BR.y=${c[2].y} should be near 0.57", c[2].y in 0.53f..0.61f)
  }

  @Test
  fun houghDetectorDoesNotSliceInternalVerticalTableBorderOnEmsSlip() {
    // Reproduces exact 8/12, 9/12, 12/12 failure mode:
    // Full-width landscape EMS receipt (x=4..234, y=78..240) on dark desk (score=10, luma=40),
    // with strong printed black internal vertical column borders at x=28 (outer table border)
    // and x=106 (center divider between Col 1 & Col 2) plus horizontal table lines!
    val w = 240
    val h = 320
    val score = IntArray(w * h) { 10 }
    val luma = FloatArray(w * h) { 40f }

    // 1. White EMS slip nearly spanning full width (x=4..234, y=78..240)
    for (y in 78..240) {
      for (x in 4..234) {
        score[y * w + x] = 235
        luma[y * w + x] = 238f
      }
    }
    // 2. Strong internal black vertical table lines (2px wide) at x=28..29 and x=106..107
    //    and x=166..167, plus horizontal dividers & barcode stripes
    for (y in 84..234) {
      for (vx in intArrayOf(28, 29, 106, 107, 166, 167)) {
        score[y * w + vx] = 20
        luma[y * w + vx] = 35f
      }
    }
    for (x in 28..228) {
      for (hy in intArrayOf(108, 134, 186, 232)) {
        score[hy * w + x] = 25
        luma[hy * w + x] = 40f
      }
    }
    // Barcode at top spanning across x=106 divider
    for (y in 84..102) {
      for (x in 60..176) {
        if (x % 3 == 0) {
          score[y * w + x] = 15
          luma[y * w + x] = 30f
        }
      }
    }

    val result = LichAmDocScannerEngine.detectPaperCornersHough(score, luma, w, h)
    assertTrue("Expected Hough detector to detect full EMS slip", result != null)
    val c = result!!.corners
    // Must lock onto the TRUE outer left edge (~0.017), NOT internal borders at 0.117 or 0.442!
    assertTrue("TL.x=${c[0].x} must stay on outer left paper edge (<= 0.06), not internal table line!", c[0].x <= 0.06f)
    assertTrue("TR.x=${c[1].x} must stay on outer right paper edge (>= 0.93)", c[1].x >= 0.93f)
    assertTrue("TL.y=${c[0].y} should be near 0.244", c[0].y in 0.20f..0.29f)
    assertTrue("BR.y=${c[2].y} should be near 0.750", c[2].y in 0.70f..0.79f)
  }

  @Test
  fun batchConsensusRescuesCollapsedOutlierPagesWhenCameraIsStationary() {
    val goodQuad =
      listOf(
        NormPoint(0.04f, 0.24f),
        NormPoint(0.96f, 0.24f),
        NormPoint(0.96f, 0.76f),
        NormPoint(0.04f, 0.76f),
      )
    val slicedHalfQuad =
      listOf(
        NormPoint(0.44f, 0.24f),
        NormPoint(0.96f, 0.24f),
        NormPoint(0.96f, 0.76f),
        NormPoint(0.44f, 0.76f),
      )
    val slicedMarginQuad =
      listOf(
        NormPoint(0.16f, 0.24f),
        NormPoint(0.96f, 0.24f),
        NormPoint(0.96f, 0.76f),
        NormPoint(0.16f, 0.76f),
      )

    // 12-page batch: 9 consistent full-width EMS pages + 3 collapsed outliers (pages 8, 9, 12 -> idx 7, 8, 11)
    val candidates =
      (0 until 12).map { i ->
        when (i) {
          7, 8 -> BatchCornerCandidate(slicedHalfQuad, areaRatio = 0.27f, confidence = 0.85f, autoDetected = true)
          11 -> BatchCornerCandidate(slicedMarginQuad, areaRatio = 0.41f, confidence = 0.86f, autoDetected = true)
          else -> {
            val jitter = (i % 3 - 1) * 0.008f
            val shifted = goodQuad.map { NormPoint((it.x + jitter).coerceIn(0f, 1f), it.y) }
            BatchCornerCandidate(shifted, areaRatio = 0.48f, confidence = 0.92f, autoDetected = true)
          }
        }
      }

    val proposals = LichAmDocScannerEngine.computeBatchConsensusCorners(candidates)
    assertEquals(12, proposals.size)
    // All 9 consistent pages stay untouched (null proposal)
    for (i in listOf(0, 1, 2, 3, 4, 5, 6, 9, 10)) {
      assertTrue("Consistent page $i should not be overridden", proposals[i] == null)
    }
    // Pages 8, 9, 12 (indices 7, 8, 11) get rescued with the full-width median consensus quad
    for (i in listOf(7, 8, 11)) {
      val rescued = proposals[i]
      assertTrue("Outlier page $i must receive consensus rescue quad", rescued != null)
      assertTrue("Rescued TL.x=${rescued!![0].x} should match consensus (~0.04)", rescued[0].x in 0.02f..0.06f)
      assertTrue("Rescued TR.x=${rescued[1].x} should match consensus (~0.96)", rescued[1].x in 0.94f..0.98f)
    }
  }

  @Test
  fun batchConsensusDoesNotOverrideWhenCameraMovedAcrossPages() {
    val candidates =
      listOf(
        BatchCornerCandidate(
          listOf(NormPoint(0.05f, 0.10f), NormPoint(0.95f, 0.10f), NormPoint(0.95f, 0.90f), NormPoint(0.05f, 0.90f)),
          areaRatio = 0.72f,
          confidence = 0.90f,
          autoDetected = true,
        ),
        BatchCornerCandidate(
          listOf(NormPoint(0.20f, 0.30f), NormPoint(0.80f, 0.30f), NormPoint(0.80f, 0.65f), NormPoint(0.20f, 0.65f)),
          areaRatio = 0.21f,
          confidence = 0.88f,
          autoDetected = true,
        ),
        BatchCornerCandidate(
          listOf(NormPoint(0.10f, 0.45f), NormPoint(0.90f, 0.45f), NormPoint(0.90f, 0.95f), NormPoint(0.10f, 0.95f)),
          areaRatio = 0.40f,
          confidence = 0.89f,
          autoDetected = true,
        ),
        BatchCornerCandidate(
          listOf(NormPoint(0.30f, 0.05f), NormPoint(0.75f, 0.05f), NormPoint(0.75f, 0.85f), NormPoint(0.30f, 0.85f)),
          areaRatio = 0.36f,
          confidence = 0.91f,
          autoDetected = true,
        ),
      )

    val proposals = LichAmDocScannerEngine.computeBatchConsensusCorners(candidates)
    assertTrue("No page should be overridden when there is no stationary-camera consensus", proposals.all { it == null })
  }

  @Test
  fun cleanBlackScanBordersWipesEdgeStripsAndGrainyCornerWedgesWhilePreservingTextAndQr() {
    val w = 400
    val h = 560
    val finalL = FloatArray(w * h) { 255f }
    val labA = FloatArray(w * h) { 0f }
    val labB = FloatArray(w * h) { 0f }

    // 1. Thick black borders along all 4 edges (reproducing user's WPS Office screenshots)
    for (y in 0..10) for (x in 0 until w) finalL[y * w + x] = 15f
    for (y in 542 until h) for (x in 0 until w) finalL[y * w + x] = 18f
    for (y in 0 until h) for (x in 0..8) finalL[y * w + x] = 12f
    for (y in 0 until h) for (x in 388 until w) finalL[y * w + x] = 16f

    // 2. Large top-right curled black wedge + salt-and-pepper grainy desk texture
    for (y in 0..92) {
      val startX = 320 + (y * 78) / 92
      for (x in startX until w) {
        val grainy = ((x + y) % 2 == 0)
        finalL[y * w + x] = if (x > startX + 8 || grainy) 25f else 175f
        labA[y * w + x] = -12f
        labB[y * w + x] = -18f
      }
    }

    // 3. Small semicircular punch/desk mark on mid-left edge
    for (y in 380..400) for (x in 0..11) finalL[y * w + x] = 20f

    // 4. Real interior printed text, top-right QR code (with white margin), and red stamp
    for (y in 90..98) for (x in 56..310) finalL[y * w + x] = 18f
    for (y in 120..156) for (x in 328..364) if ((x + y) % 3 == 0) finalL[y * w + x] = 15f
    for (y in 420..465) {
      for (x in 260..305) {
        finalL[y * w + x] = 120f
        labA[y * w + x] = 48f
      }
    }

    val erased = LichAmDocScannerEngine.cleanBlackScanBorders(finalL, labA, labB, w, h)
    assertTrue("Expected significant border pixels erased, got $erased", erased > 10_000)

    // Assert all black border strips, grainy top-right corner wedge & left smudge are snow-white #FFFFFF
    assertEquals(255f, finalL[4 * w + 200], 0.01f)
    assertEquals(255f, finalL[550 * w + 200], 0.01f)
    assertEquals(255f, finalL[280 * w + 4], 0.01f)
    assertEquals(255f, finalL[280 * w + 394], 0.01f)
    assertEquals(255f, finalL[24 * w + 372], 0.01f)
    assertEquals(0f, labA[24 * w + 372], 0.01f)
    assertEquals(255f, finalL[390 * w + 6], 0.01f)

    // Assert interior text, top-right QR code & red stamp are 100% preserved
    assertEquals(18f, finalL[94 * w + 180], 0.01f)
    assertEquals(15f, finalL[135 * w + 345], 0.01f)
    assertEquals(120f, finalL[440 * w + 280], 0.01f)
    assertEquals(48f, labA[440 * w + 280], 0.01f)
  }

  @Test
  fun cleanBlackScanBordersProtectsInteriorConnectedContentViaLeakGuard() {
    val w = 400
    val h = 560
    val finalL = FloatArray(w * h) { 255f }

    // Wide dark graphic / box touching x=0 and extending deeply to x=160 (well past 5.5% margin)
    for (y in 200..300) {
      for (x in 0..160) {
        finalL[y * w + x] = 30f
      }
    }

    LichAmDocScannerEngine.cleanBlackScanBorders(finalL, null, null, w, h)
    // Interior pixels of the real graphic (x=20..160) MUST remain intact (not wiped!)
    assertEquals(30f, finalL[250 * w + 20], 0.01f)
    assertEquals(30f, finalL[250 * w + 100], 0.01f)
  }

  @Test
  fun cleanBlackScanBordersWipesLargeStripedWoodGrainCornerWedgeWhilePreservingText() {
    val w = 400
    val h = 560
    val finalL = FloatArray(w * h) { 255f }

    // Large top-left dog-eared corner exposing striped wood-grain table (27% wide x 25% tall)
    // with 4px white gaps between dark wood-grain streaks (matches user's v1.2.70 Pages 2, 4, 8).
    val maxX = (w * 0.27f).toInt()
    val maxY = (h * 0.25f).toInt()
    for (y in 0..maxY) {
      val rowMaxX = ((1f - y.toFloat() / maxY) * maxX).toInt()
      for (x in 0..rowMaxX) {
        val streak = ((x + y) % 8) < 4
        if (streak) {
          finalL[y * w + x] = 45f
        }
      }
    }

    // Real printed header text in the interior right outside the corner pocket
    for (y in 180..188) {
      for (x in 60..320) {
        finalL[y * w + x] = 20f
      }
    }

    val erased = LichAmDocScannerEngine.cleanBlackScanBorders(finalL, null, null, w, h)
    assertTrue("Expected large wood-grain corner wedge to be wiped, got $erased", erased > 2000)

    // Entire striped corner wedge (near corner + mid-wedge + far tip) must be snow-white #FFFFFF
    assertEquals(255f, finalL[10 * w + 10], 0.01f)
    assertEquals(255f, finalL[40 * w + 40], 0.01f)
    assertEquals(255f, finalL[8 * w + 96], 0.01f)
    assertEquals(255f, finalL[112 * w + 8], 0.01f)

    // Real interior text must remain 100% intact
    assertEquals(20f, finalL[184 * w + 120], 0.01f)
  }

  @Test
  fun fitRobustLineIgnores30PercentDogEaredCornerOutliersOnTiltedEdge() {
    // True tilted paper edge: y = 40 + 0.20 * x for x in 70..200 (70% of points)
    // Plus 30% dog-eared folded-corner points for x in 10..68 deviating strongly downward by up to 45px
    val pts = ArrayList<DoubleArray>()
    for (x in 10..68 step 2) {
      val dogEarOffset = (70 - x) * 0.75
      pts.add(doubleArrayOf(x.toDouble(), 40.0 + 0.20 * x + dogEarOffset))
    }
    for (x in 70..200 step 2) {
      pts.add(doubleArrayOf(x.toDouble(), 40.0 + 0.20 * x))
    }

    val line = LichAmDocScannerEngine.fitRobustLine(pts, pts.first(), pts.last())
    // Check that extrapolated y at x=10 and x=200 matches true line y = 40 + 0.20*x within 1.5px!
    val yAt10 = -(line[0] * 10.0 + line[2]) / line[1]
    val yAt200 = -(line[0] * 200.0 + line[2]) / line[1]
    assertEquals(42.0, yAt10, 1.5)
    assertEquals(80.0, yAt200, 1.5)
  }

  @Test
  fun repairDogEaredCornerSupportsVirtualCornerOnDiagonalShot() {
    // Diagonal sheet where top-left dog-eared corner's true virtual intersection lies slightly
    // outside the frame (expX ≈ -0.04, expY ≈ 0.02) while opposite BR corner is ~90°
    val imgW = 600
    val imgH = 800
    // Clean parallelogram in pixel space: TL=(-24, 16), TR=(480, 136), BR=(360, 640), BL=(-144? wait)
    // Use in-frame BL=(80, 620), BR=(520, 730), TR=(595, 430) -> v1=(440, 110), v2=(75, -300), dot=33000-33000=0 (exact 90°!)
    // True TL = BL + TR - BR = (155, 320)? Let's place BL=(10, 480), BR=(450, 590), TR=(540, 230) -> v1=(440,110), v2=(90,-360), dot=39600-39600=0!
    // Wait: let's place BL=(20, 320), BR=(420, 420), TR=(520, 20) -> v1=(400,100), v2=(100,-400), dot=0!
    // True TL = (20+520-420, 320+20-420) = (120, -80) -> norm (0.20, -0.10) — slightly outside top edge!
    // Dented dog-eared TL pulled inward to (180, 40) -> norm (0.30, 0.05)
    val dented =
      listOf(
        NormPoint(0.30f, 0.05f),
        NormPoint(520f / imgW, 20f / imgH),
        NormPoint(420f / imgW, 420f / imgH),
        NormPoint(20f / imgW, 320f / imgH),
      )
    val repaired = LichAmDocScannerEngine.repairDogEaredCorner(dented, imgW, imgH)
    assertEquals(120f / imgW, repaired[0].x, 0.01f)
    assertEquals(-80f / imgH, repaired[0].y, 0.01f)
  }

  @Test
  fun onnxHeatmapExtractorLocatesDiagonalFourCornersWithSubpixelAccuracy() {
    val hmW = 64
    val hmH = 64
    val plane = hmW * hmH
    val heatmaps = FloatArray(4 * plane)
    // Tilted diagonal sheet corners in 64x64 heatmap space
    val targets =
      arrayOf(
        14 to 8, // TL
        54 to 16, // TR
        46 to 56, // BR
        6 to 48, // BL
      )
    for (ch in 0 until 4) {
      val (tx, ty) = targets[ch]
      val base = ch * plane
      for (dy in -2..2) {
        for (dx in -2..2) {
          val x = tx + dx
          val y = ty + dy
          val d2 = dx * dx + dy * dy
          val v = if (d2 == 0) 0.92f else if (d2 <= 2) 0.65f else 0.35f
          heatmaps[base + y * hmW + x] = v
        }
      }
    }

    val res = OnnxDocCornerDetector.extractCornersFromHeatmaps(heatmaps, hmW, hmH, imgW = 1000, imgH = 1400)
    assertNotNull("Expected valid 4-corner detection from ONNX heatmaps", res)
    assertEquals((14.5f / 64f), res!!.corners[0].x, 0.015f)
    assertEquals((8.5f / 64f), res.corners[0].y, 0.015f)
    assertEquals((54.5f / 64f), res.corners[1].x, 0.015f)
    assertEquals((16.5f / 64f), res.corners[1].y, 0.015f)
    assertEquals((46.5f / 64f), res.corners[2].x, 0.015f)
    assertEquals((56.5f / 64f), res.corners[2].y, 0.015f)
    assertEquals((6.5f / 64f), res.corners[3].x, 0.015f)
    assertEquals((48.5f / 64f), res.corners[3].y, 0.015f)
    assertTrue("Expected high AI confidence >= 0.85", res.confidence >= 0.85f)
  }

  @Test
  fun onnxHeatmapExtractorReturnsNullWhenCornerConfidenceIsLow() {
    val hmW = 64
    val hmH = 64
    val heatmaps = FloatArray(4 * hmW * hmH) { 0.12f }
    val res = OnnxDocCornerDetector.extractCornersFromHeatmaps(heatmaps, hmW, hmH, imgW = 1000, imgH = 1400)
    assertNull("Empty/low-confidence heatmap must return null (no false capture)", res)
  }

  @Test
  fun autoCaptureYuvAcceptsWhiteAndPastelBlueReceiptsWhileRejectingKeyboardAndDarkDesk() {
    // 1. Neutral white paper -> accepted
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 205, chromaDist = 8.0))
    // 2. Pastel light-blue/cyan invoice receipt (Y ~ 186, chroma ~ 41) -> accepted!
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 186, chromaDist = 41.0))
    // 3. Pastel light-pink/yellow receipt under mild shade (Y ~ 166, chroma ~ 35) -> accepted!
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 166, chromaDist = 35.0))
    // 4. Silver/gray laptop keyboard (Y = 148, low chroma = 9) -> strictly rejected!
    assertFalse(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 148, chromaDist = 9.0))
    // 5. Dark blue desk (Y = 115, chroma = 45) -> strictly rejected!
    assertFalse(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 115, chromaDist = 45.0))
  }

  @Test
  fun pastelPaperDetectorLocksOntoLightBlueCyanReceiptOverKeyboardAndFloor() {
    // Reproduces exact user screenshots: 240x320 dark laptop keyboard + wood floor (RGB 55,58,62),
    // with a light-blue/cyan A4 warranty receipt (RGB 135,205,222) at x=24..216, y=52..224
    // AND a small white laptop screen corner at top-left (x=0..85, y=0..38).
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    val luma = FloatArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            x in 24..216 && y in 52..224 -> {
              val isText = (y % 9 == 0 && x in 36..196)
              if (isText) Triple(45, 70, 82) else Triple(135, 205, 222)
            }
            x < 85 - y && y < 38 -> Triple(225, 232, 240) // white laptop screen corner
            else -> Triple(55, 58, 62) // dark keyboard / floor
          }
        px[y * w + x] = argb(r, g, b)
        luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      }
    }

    val pastelScore = LichAmDocScannerEngine.computePastelPapernessScore(px, w, h, bgR = 55, bgG = 58, bgB = 62)
    val result = LichAmDocScannerEngine.detectPaperCornersFromScore(pastelScore, luma, w, h, bgLuma = 58.0, bgSat = 7)
    assertTrue("Expected pastel detector to lock onto light-blue receipt", result != null)
    val c = result!!.corners
    assertEquals(4, c.size)
    assertTrue("TL.x=${c[0].x} should be near 0.10", c[0].x in 0.06f..0.15f)
    assertTrue("TR.x=${c[1].x} should be near 0.90", c[1].x in 0.85f..0.94f)
    assertTrue("TL.y=${c[0].y} should be near 0.16", c[0].y in 0.12f..0.21f)
    assertTrue("BR.y=${c[2].y} should be near 0.70", c[2].y in 0.65f..0.75f)
  }

  @Test
  fun universalColorPaperDetectorSupportsYellowPinkGreenAndKraftPaper() {
    val w = 240
    val h = 320
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    val paperColors =
      listOf(
        "deepYellow" to Triple(235, 210, 50),
        "pinkReceipt" to Triple(228, 138, 152),
        "greenForm" to Triple(132, 204, 148),
        "kraftBrown" to Triple(182, 150, 108),
        "dimCyan" to Triple(88, 165, 194),
      )

    for ((label, rgb) in paperColors) {
      val (pr, pg, pb) = rgb
      val px = IntArray(w * h)
      val luma = FloatArray(w * h)
      for (y in 0 until h) {
        for (x in 0 until w) {
          val (r, g, b) =
            if (x in 30..210 && y in 56..244) {
              val isText = (y % 10 == 0 && x in 42..198)
              if (isText) Triple(35, 35, 35) else Triple(pr, pg, pb)
            } else {
              Triple(48, 52, 58) // dark desk
            }
          px[y * w + x] = argb(r, g, b)
          luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
        }
      }
      val score = LichAmDocScannerEngine.computeColorPaperScore(px, w, h, bgR = 48, bgG = 52, bgB = 58)
      assertTrue("Expected color score for $label", score != null)
      val res = LichAmDocScannerEngine.detectPaperCornersFromScore(score!!, luma, w, h, bgLuma = 52.0, bgSat = 10)
      assertTrue("Expected 4-corner detection for $label paper", res != null)
      val c = res!!.corners
      assertTrue("$label TL.x=${c[0].x} near 0.125", c[0].x in 0.08f..0.18f)
      assertTrue("$label TR.x=${c[1].x} near 0.875", c[1].x in 0.82f..0.92f)
      assertTrue("$label TL.y=${c[0].y} near 0.175", c[0].y in 0.13f..0.23f)
      assertTrue("$label BR.y=${c[2].y} near 0.763", c[2].y in 0.71f..0.81f)
    }

    // Also verify YUV auto-capture accepts deep yellow/dim cyan/kraft while rejecting gray keyboard & dark desk
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 144, chromaDist = 52.0)) // dim cyan
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 198, chromaDist = 85.0)) // deep yellow
    assertTrue(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 152, chromaDist = 28.0)) // kraft brown
    assertFalse(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 155, chromaDist = 10.0)) // silver keyboard
    assertFalse(AutoCaptureStateMachine.isBrightDocumentPaperYuv(yVal = 110, chromaDist = 48.0)) // dark blue desk
  }

  @Test
  fun blackAndWhiteCurveEliminatesLcdMoireGrayBandsWhileKeepingTextJetBlack() {
    // Gray LCD moire ripple (lNorm = 224 -> lGamma = 210 >= 208) snaps cleanly to pure white 255!
    val moireBand =
      LichAmDocScannerEngine.enhanceLabLightness(224f, com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE)
    assertEquals(255f, moireBand, 0.01f)

    // Real printed text ink (lNorm = 115 -> lGamma = 77 <= 122) stays jet-black 10!
    val inkText =
      LichAmDocScannerEngine.enhanceLabLightness(115f, com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE)
    assertEquals(10f, inkText, 0.01f)
  }

  @Test
  fun multiColorCccdIdCardHeldInHandLocksFullFourCornersIncludingPortraitPhoto() {
    // Reproduces exact Vietnamese CCCD held in user's hand over white tile floor & jeans:
    // - 240x320 frame:
    //   - Top tile floor (y=0..95): light gray (186, 188, 192)
    //   - Hand/palm (x=0..225, y=96..235): warm skin (172, 114, 82)
    //   - Bottom jeans/chair (y=236..319): dark (88, 96, 112)
    //   - Full CCCD card at x=44..184 (0.183..0.767), y=124..180 (0.388..0.563):
    //     - Cyan left/right borders (x=44..72 and x=156..184): (118, 194, 202)
    //     - Yellow-green center (x=73..155): (186, 200, 166)
    //     - Dark portrait photo + red emblem inside left region (x=50..68, y=144..172)
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    val luma = FloatArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            x in 44..184 && y in 124..180 -> {
              when {
                x in 50..68 && y in 144..172 -> Triple(90, 82, 85) // portrait face/hair inside card
                x in 54..66 && y in 128..140 -> Triple(195, 55, 45) // red Quoc Huy
                x <= 72 || x >= 156 -> Triple(118, 194, 202) // cyan CCCD left/right borders
                else -> Triple(186, 200, 166) // yellow-green CCCD center
              }
            }
            y < 96 -> Triple(186, 188, 192) // bright tile floor at top
            y < 236 && x < 225 -> Triple(172, 114, 82) // warm skin-tone hand behind card
            else -> Triple(88, 96, 112) // dark jeans/chair at bottom
          }
        px[y * w + x] = argb(r, g, b)
        luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      }
    }

    val score = LichAmDocScannerEngine.computeColorPaperScore(px, w, h, bgR = 88, bgG = 96, bgB = 112)
    assertTrue("Expected multi-anchor color score for CCCD", score != null)
    val res = LichAmDocScannerEngine.detectPaperCornersFromScore(score!!, luma, w, h, bgLuma = 96.0, bgSat = 24)
    assertTrue("Expected 4-corner detection for full CCCD held in hand", res != null)
    val c = res!!.corners
    // Must lock onto FULL card including cyan left edge & portrait photo (~0.183), NOT sliced at 0.30!
    assertTrue("CCCD TL.x=${c[0].x} must keep left portrait side (<= 0.22)", c[0].x in 0.14f..0.22f)
    assertTrue("CCCD TR.x=${c[1].x} must keep right QR side (>= 0.72)", c[1].x in 0.72f..0.81f)
    assertTrue("CCCD TL.y=${c[0].y} near 0.388", c[0].y in 0.34f..0.43f)
    assertTrue("CCCD BR.y=${c[2].y} near 0.563", c[2].y in 0.52f..0.61f)
  }

  @Test
  fun rgbHoughCardDetectorIsolatesExactCccdFromRealMeasuredHandAndBrighterTileFloor() {
    // Uses EXACT RGB values sampled from the user's real CCCD photo:
    // - TileTop (y=0..108): (169,174,178) — BRIGHTER than the CCCD itself!
    // - Hand/palm (y=109..216): (129,84,63) / (110,62,40)
    // - Jeans (y=217..319): (81,90,107)
    // - CCCD card at x=44..184 (0.183..0.767), y=124..180 (0.388..0.563):
    //   - CardLeftCyan (65,154,168), CardCenter (158,141,125), CardRightCyan (113,160,176)
    //   - Plus portrait, Quoc Huy, and black text rows inside
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    val luma = FloatArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            x in 44..184 && y in 124..180 -> {
              when {
                x in 50..68 && y in 144..172 -> Triple(75, 70, 72)
                x in 54..66 && y in 128..140 -> Triple(190, 45, 40)
                y % 8 == 0 && x in 78..164 -> Triple(30, 35, 38)
                x <= 72 -> Triple(65, 154, 168)
                x >= 156 -> Triple(113, 160, 176)
                else -> Triple(158, 141, 125)
              }
            }
            y < 108 -> Triple(169, 174, 178) // brighter white tile floor
            y < 216 -> if (y < 160) Triple(129, 84, 63) else Triple(110, 62, 40) // real hand
            else -> Triple(81, 90, 107) // dark jeans
          }
        px[y * w + x] = argb(r, g, b)
        luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      }
    }

    val res = LichAmDocScannerEngine.detectCardCornersRgbHough(px, luma, w, h)
    assertTrue("Expected RGB-Hough card detector to isolate exact CCCD despite brighter tile floor & hand", res != null)
    val c = res!!.corners
    assertTrue("CCCD TL.x=${c[0].x} near 0.183", c[0].x in 0.14f..0.23f)
    assertTrue("CCCD TR.x=${c[1].x} near 0.767", c[1].x in 0.72f..0.81f)
    assertTrue("CCCD TL.y=${c[0].y} near 0.388", c[0].y in 0.34f..0.43f)
    assertTrue("CCCD BR.y=${c[2].y} near 0.563", c[2].y in 0.52f..0.61f)
  }

  @Test
  fun adaptiveBwGainPreventsDarkMetallicCccdBackFromTurningSolidBlack() {
    // Normal white document (median lNorm = 238) -> untouched gain = 1.0
    assertEquals(1.0f, LichAmDocScannerEngine.computeAdaptiveBwGain(238f), 0.001f)
    // Shaded/metallic CCCD back (median lNorm = 148) -> lifted cleanly (~1.57x) so background turns white
    val gain = LichAmDocScannerEngine.computeAdaptiveBwGain(148f)
    assertTrue("Expected adaptive gain ~1.57x for dark CCCD back, got $gain", gain in 1.45f..1.65f)
    val bgOut =
      LichAmDocScannerEngine.enhanceLabLightness(
        (148f * gain).coerceAtMost(255f),
        com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE,
      )
    val inkOut =
      LichAmDocScannerEngine.enhanceLabLightness(
        (55f * gain).coerceAtMost(255f),
        com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE,
      )
    assertEquals("CCCD back background should snap to pure white", 255f, bgOut, 0.01f)
    assertEquals("MRZ black text should stay jet-black", 10f, inkOut, 0.01f)
  }

  @Test
  fun blackAndWhitePreservesRedTitleAndStampOnLaminatedVehicleRegistration() {
    // Red printed title/stamp on laminated cyan vehicle registration card (RGB 210,80,78 on bgL 205)
    val redTitle = (0xFF shl 24) or (210 shl 16) or (80 shl 8) or 78
    val outRed =
      LichAmDocScannerEngine.applyLabTonePixel(
        redTitle,
        205f,
        com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE,
      )
    val outLuma = outRed and 0xFF
    assertTrue("Red title/stamp must stay crisp dark ink in B&W (< 80), got $outLuma", outLuma < 80)

    // Laminated cyan background (RGB 155,210,215 on bgL 205) snaps cleanly to pure white 255
    val cyanBg = (0xFF shl 24) or (155 shl 16) or (210 shl 8) or 215
    val outBg =
      LichAmDocScannerEngine.applyLabTonePixel(
        cyanBg,
        205f,
        com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE,
      )
    assertEquals("Laminated cyan card background should snap to pure white", 255, outBg and 0xFF)
  }

  @Test
  fun rgbHoughSubpixelRefinementLocksSquarelyOntoLaminatedVehicleCardWithoutSkew() {
    // 240x320 dark desk with a slightly tilted/skewed outer clear plastic lamination rim
    // surrounding a crisp cyan-green rectangular vehicle registration card at x=36..204, y=102..204
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    val luma = FloatArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            x in 36..204 && y in 102..204 -> {
              val isText = (y % 9 == 0 && x in 48..190) || (x in 110..150 && y in 140..176 && ((x + y) % 4 == 0))
              if (isText) Triple(40, 45, 50) else Triple(148, 206, 212)
            }
            // Slightly crooked outer clear plastic rim (glare gray-blue)
            x in (30 + (y - 96) / 18)..210 && y in 95..209 -> Triple(130, 145, 162)
            else -> Triple(42, 48, 56) // dark desk
          }
        px[y * w + x] = argb(r, g, b)
        luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      }
    }

    val res = LichAmDocScannerEngine.detectCardCornersRgbHough(px, luma, w, h)
    assertTrue("Expected sub-pixel RGB-Hough to detect laminated vehicle card", res != null)
    val c = res!!.corners
    // Check all 4 sides are straight & symmetric (not skewed parallelogram!)
    val topW = kotlin.math.hypot((c[1].x - c[0].x) * w, (c[1].y - c[0].y) * h)
    val botW = kotlin.math.hypot((c[2].x - c[3].x) * w, (c[2].y - c[3].y) * h)
    val leftH = kotlin.math.hypot((c[3].x - c[0].x) * w, (c[3].y - c[0].y) * h)
    val rightH = kotlin.math.hypot((c[2].x - c[1].x) * w, (c[2].y - c[1].y) * h)
    val wSym = kotlin.math.min(topW, botW) / kotlin.math.max(topW, botW)
    val hSym = kotlin.math.min(leftH, rightH) / kotlin.math.max(leftH, rightH)
    assertTrue("Width symmetry should be >= 0.94 (square, no skew), got $wSym", wSym >= 0.94)
    assertTrue("Height symmetry should be >= 0.94 (square, no skew), got $hSym", hSym >= 0.94)
    assertTrue("TL.x=${c[0].x} near 0.15", c[0].x in 0.11f..0.18f)
    assertTrue("TR.x=${c[1].x} near 0.85", c[1].x in 0.82f..0.89f)
  }

  @Test
  fun fullPipelineKeepsCompleteWhiteA4InBlueFolderWithYellowClipInsteadOfHalfPageSlice() {
    // Reproduces media_1798037174725_ef17f5ec.jpg: dark desk + light-blue folder flap at top-left
    // + full portrait white A4 sheet (x=28..226, y=34..312) with yellow left fastener (x=24..38, y=120..202),
    // dense black text in top half (y=52..170), and signature/QR in bottom half (y=190..300).
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            // Yellow fastener clip along left edge of paper
            x in 24..38 && y in 120..202 -> Triple(225, 190, 42)
            // Full white A4 sheet
            x in 28..226 && y in 34..312 -> {
              val topTextBlock = y in 52..170 && y % 9 in 0..2 && x in 46..204
              val bottomSigAndQr =
                (y in 192..232 && y % 10 in 0..2 && x in 140..204) ||
                  (x in 38..66 && y in 262..290 && ((x + y) % 4 == 0)) ||
                  (y in 292..302 && y % 5 == 0 && x in 38..148)
              if (topTextBlock || bottomSigAndQr) Triple(42, 42, 45) else Triple(205, 206, 208)
            }
            // Light-blue folder flap at top-left extending to edge
            x < 180 && y < 34 -> Triple(162, 169, 186)
            x < 28 && y < 312 -> Triple(138, 148, 172)
            // Dark desk background at top-right / outer border
            else -> Triple(52, 54, 58)
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected full-pipeline detector to detect white A4 document", res != null)
    val c = res!!.corners
    assertTrue("TL.x=${c[0].x} must NOT bleed into blue folder at 0.0 (>= 0.08)", c[0].x >= 0.08f)
    assertTrue("TL.y=${c[0].y} must NOT bleed into blue folder at 0.0 (0.06..0.16)", c[0].y in 0.06f..0.16f)
    assertTrue("BR.y=${c[2].y} must keep bottom half (>= 0.90), not slice at ~0.54!", c[2].y >= 0.90f)
    assertTrue("BL.y=${c[3].y} must keep bottom half (>= 0.90), not slice at ~0.54!", c[3].y >= 0.90f)
    assertTrue("areaRatio=${res.areaRatio} must be >= 0.58", res.areaRatio >= 0.58f)
  }

  @Test
  fun borderFingerEraserRemovesThumbHoldingLeftMarginWhilePreservingText() {
    val w = 240
    val h = 320
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    val px = IntArray(w * h) { argb(245, 245, 245) }

    // Skin thumb + glossy nail touching left border
    for (y in 195..270) {
      for (x in 0..42) {
        val isNail = x in 28..40 && y in 210..236
        px[y * w + x] = if (isNail) argb(222, 204, 194) else argb(175, 130, 95)
      }
    }
    // Black printed text nearby on page
    for (y in 100..260 step 14) {
      for (x in 60..200) {
        px[y * w + x] = argb(25, 25, 28)
      }
    }

    val removed = LichAmDocScannerEngine.removeBorderFingersInPlace(px, w, h)
    assertTrue("Expected thumb holding left margin to be detected and erased", removed)

    val thumbCenter = px[235 * w + 18]
    val thumbLuma = 0.299 * ((thumbCenter shr 16) and 0xFF) + 0.587 * ((thumbCenter shr 8) and 0xFF) + 0.114 * (thumbCenter and 0xFF)
    assertTrue("Thumb center should be filled bright neutral white (>= 225), got $thumbLuma", thumbLuma >= 225.0)

    val textPx = px[212 * w + 120]
    val textLuma = 0.299 * ((textPx shr 16) and 0xFF) + 0.587 * ((textPx shr 8) and 0xFF) + 0.114 * (textPx and 0xFF)
    assertTrue("Printed black text must remain crisp dark (< 60), got $textLuma", textLuma < 60.0)
  }

  @Test
  fun borderFingerEraserIgnoresInteriorPortraitAndColoredCccdCard() {
    val w = 240
    val h = 320
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    // Cyan CCCD card background
    val px = IntArray(w * h) { argb(118, 194, 202) }
    // Interior portrait skin face
    for (y in 120..180) {
      for (x in 24..60) {
        px[y * w + x] = argb(178, 132, 98)
      }
    }
    // Skin patch touching border of colored cyan card
    for (y in 220..260) {
      for (x in 0..32) {
        px[y * w + x] = argb(175, 130, 95)
      }
    }
    val before = px.copyOf()

    val removed = LichAmDocScannerEngine.removeBorderFingersInPlace(px, w, h)
    assertFalse("Must NOT erase portrait or border skin on colored CCCD card", removed)
    assertEquals(before[150 * w + 40], px[150 * w + 40])
    assertEquals(before[240 * w + 15], px[240 * w + 15])
  }

  @Test
  fun borderFingerEraserIgnoresVividRedStampAtPageEdge() {
    val w = 240
    val h = 320
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    val px = IntArray(w * h) { argb(248, 248, 248) }
    // Vivid red official stamp touching right edge
    for (y in 150..220) {
      for (x in 195 until w) {
        px[y * w + x] = argb(215, 40, 42)
      }
    }

    val removed = LichAmDocScannerEngine.removeBorderFingersInPlace(px, w, h)
    assertFalse("Must NOT erase vivid red company stamp at page edge", removed)
    val stampPx = px[185 * w + 220]
    val sr = (stampPx shr 16) and 0xFF
    val sg = (stampPx shr 8) and 0xFF
    assertTrue("Red stamp must remain vivid red (R=$sr, G=$sg)", sr - sg > 140)
  }

  @Test
  fun rgbHoughDetectsFullWidthCloseupCccdHeldInHandOverBrightTileFloor() {
    val w = 194
    val h = 320
    val px = IntArray(w * h)
    val luma = FloatArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            // Full-width close-up CCCD card spanning x=0..193, y=155..272
            y in 155..272 -> {
              when {
                x in 12..48 && y in 188..248 -> Triple(78, 72, 74) // portrait
                x in 16..42 && y in 162..182 -> Triple(192, 48, 42) // red emblem
                y % 9 == 0 && x in 58..162 -> Triple(28, 34, 38) // printed text
                x <= 52 || x >= 150 -> Triple(78, 168, 180) // cyan borders
                else -> Triple(162, 184, 152) // yellow-green center
              }
            }
            // Bright tile floor at top
            y < 118 -> Triple(182, 185, 188)
            // Warm hand behind card (above & below card edges)
            else -> Triple(142, 92, 68)
          }
        px[y * w + x] = argb(r, g, b)
        luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
      }
    }

    val rgbRes = LichAmDocScannerEngine.detectCardCornersRgbHough(px, luma, w, h)
    assertTrue("Expected RGB-Hough to detect full-width close-up CCCD", rgbRes != null)
    val rc = rgbRes!!.corners
    assertTrue("RGB-Hough TL.y=${rc[0].y} should cut out tile floor/hand (0.44..0.54)", rc[0].y in 0.44f..0.54f)
    assertTrue("RGB-Hough BL.y=${rc[3].y} should match bottom of card (0.80..0.90)", rc[3].y in 0.80f..0.90f)

    val fullRes = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected full pipeline to detect full-width close-up CCCD", fullRes != null)
    val fc = fullRes!!.corners
    assertTrue("Full pipeline TL.y=${fc[0].y} should cut out tile floor/hand (0.44..0.54)", fc[0].y in 0.44f..0.54f)
    assertTrue("Full pipeline BL.y=${fc[3].y} should match bottom of card (0.80..0.90)", fc[3].y in 0.80f..0.90f)
  }

  @Test
  fun fullPipelineDoesNotSliceWhiteA4AtShadedTableHeaderWhenThumbTouchesLeftMargin() {
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            // Warm thumb holding left margin of paper
            x in 0..38 && y in 220..280 -> Triple(168, 118, 86)
            // Full white A4 sheet
            x in 14..224 && y in 64..314 -> {
              when {
                // Shaded gray table header band around y=142..156
                x in 30..208 && y in 142..156 -> Triple(138, 140, 144)
                // Dark printed horizontal border above/below table header
                x in 30..208 && (y == 141 || y == 157 || y == 170) -> Triple(35, 35, 38)
                // Upper text lines
                x in 34..198 && y in 86..132 && y % 9 in 0..1 -> Triple(42, 42, 46)
                // Lower signature & footer lines
                x in 130..200 && y in 205..250 && y % 11 in 0..1 -> Triple(40, 42, 46)
                x in 42..180 && y in 292..306 && y % 6 == 0 -> Triple(45, 45, 48)
                else -> Triple(208, 210, 212)
              }
            }
            // Blue folder border on left/top
            x in 6..226 && y in 56..318 -> Triple(74, 102, 168)
            // Bright hospital tile floor background
            else -> Triple(160, 154, 142)
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected full pipeline to detect full A4 sheet", res != null)
    val c = res!!.corners
    assertTrue("BR.y=${c[2].y} must keep full A4 sheet (>= 0.90), not slice at table header ~0.44!", c[2].y >= 0.90f)
    assertTrue("areaRatio=${res.areaRatio} must be >= 0.55", res.areaRatio >= 0.55f)
  }

  @Test
  fun cccdHeldInHandOverBlueDeskWithLaptop_cropsExactCardNotDesk() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    // Case A: 4:3 viewfinder (287x320) reproducing 6/8 (blue desk + black laptop + palm holding CCCD)
    run {
      val w = 287
      val h = 320
      val px = IntArray(w * h)
      for (y in 0 until h) {
        for (x in 0 until w) {
          val (r, g, b) =
            when {
              // Interior CCCD card: x=56..206 (0.195..0.718), y=110..202 (0.344..0.631)
              x in 56..206 && y in 110..202 -> {
                when {
                  x in 64..92 && y in 134..186 -> Triple(82, 76, 78) // portrait
                  x in 68..86 && y in 116..130 -> Triple(192, 48, 42) // red emblem
                  y % 9 == 0 && x in 100..192 -> Triple(28, 34, 38) // printed text
                  x <= 92 || x >= 174 -> Triple(88, 178, 188) // cyan borders
                  else -> Triple(172, 192, 152) // yellow-green center
                }
              }
              // Black laptop bezel on right edge
              x >= 225 && y >= 115 -> Triple(18, 22, 26)
              // Palm/hand behind & below card
              x in 20..190 && y in 95..295 -> Triple(158, 118, 92)
              // Blue glossy desk background
              else -> Triple(8, 102, 178)
            }
          px[y * w + x] = argb(r, g, b)
        }
      }
      val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
      assertTrue("Expected viewfinder detector to lock onto interior CCCD", res != null)
      val c = res!!.corners
      assertTrue("Viewfinder TL.x=${c[0].x} should be in 0.14..0.28", c[0].x in 0.14f..0.28f)
      assertTrue("Viewfinder TR.x=${c[1].x} should be in 0.65..0.80", c[1].x in 0.65f..0.80f)
      assertTrue("Viewfinder areaRatio=${res.areaRatio} should be < 0.25", res.areaRatio < 0.25f)
    }

    // Case B: Tall camera screenshot with black top/bottom bars (149x320)
    run {
      val w = 149
      val h = 320
      val px = IntArray(w * h)
      val vfTop = 45
      val vfBot = 211
      for (y in 0 until h) {
        for (x in 0 until w) {
          val (r, g, b) =
            when {
              y < vfTop || y > vfBot -> Triple(0, 0, 0) // black camera UI bars
              x in 29..107 && y in 102..150 -> {
                when {
                  x in 33..48 && y in 114..142 -> Triple(82, 76, 78)
                  x in 35..44 && y in 106..112 -> Triple(192, 48, 42)
                  y % 5 == 0 && x in 52..100 -> Triple(28, 34, 38)
                  x <= 48 || x >= 90 -> Triple(88, 178, 188)
                  else -> Triple(172, 192, 152)
                }
              }
              x >= 117 && y >= 105 -> Triple(18, 22, 26)
              x in 10..98 && y in 95..200 -> Triple(158, 118, 92)
              else -> Triple(8, 102, 178)
            }
          px[y * w + x] = argb(r, g, b)
        }
      }
      val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
      assertTrue("Expected camera-screenshot detector to lock onto interior CCCD", res != null)
      val c = res!!.corners
      assertTrue("Screenshot TL.x=${c[0].x} should be in 0.14..0.28", c[0].x in 0.14f..0.28f)
      assertTrue("Screenshot TR.x=${c[1].x} should be in 0.65..0.80", c[1].x in 0.65f..0.80f)
      assertTrue("Screenshot areaRatio=${res.areaRatio} should be < 0.25", res.areaRatio < 0.25f)
    }
  }

  @Test
  fun closeUpFullWidthCccdTouchingLeftRightBorders_stillCropsTightly() {
    val w = 194
    val h = 320
    val px = IntArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            y in 174..294 -> {
              when {
                x in 12..48 && y in 204..266 -> Triple(78, 72, 74)
                x in 16..42 && y in 182..200 -> Triple(192, 48, 42)
                y % 9 == 0 && x in 58..162 -> Triple(28, 34, 38)
                x <= 52 || x >= 150 -> Triple(78, 168, 180)
                else -> Triple(162, 184, 152)
              }
            }
            y < 120 -> Triple(176, 179, 184) // bright tile floor above
            else -> Triple(142, 92, 68) // hand/finger above & below
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected full-width close-up CCCD to still be detected", res != null)
    val c = res!!.corners
    assertTrue("TL.x=${c[0].x} should be <= 0.04", c[0].x <= 0.04f)
    assertTrue("TR.x=${c[1].x} should be >= 0.96", c[1].x >= 0.96f)
    assertTrue("TL.y=${c[0].y} should be >= 0.45", c[0].y >= 0.45f)
  }

  @Test
  fun whiteA4SheetTouchingBottomWithRightBrochure_doesNotOvershootRightOrSliceHalf() {
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for (y in 0 until h) {
      for (x in 0 until w) {
        val (r, g, b) =
          when {
            // Left thumb touching margin
            x in 0..34 && y in 230..286 -> Triple(170, 122, 92)
            // White A4 sheet flush near bottom with right edge at x=206 (0.858)
            x in 14..206 && y in 66..316 -> {
              when {
                x in 30..190 && y in 148..162 -> Triple(142, 144, 148) // shaded table header
                x in 30..190 && (y == 147 || y == 163 || y == 176) -> Triple(34, 34, 38)
                x in 34..186 && y in 86..138 && y % 9 in 0..1 -> Triple(40, 40, 44)
                x in 118..188 && y in 204..260 && y % 10 in 0..2 -> Triple(38, 40, 44)
                x in 38..170 && y in 290..308 && y % 6 == 0 -> Triple(44, 44, 48)
                else -> Triple(208, 210, 212)
              }
            }
            // Right-side blue/green brochure ("SỔ KHÁM BỆNH")
            x in 214..239 && y in 108..148 -> Triple(48, 120, 165)
            // Beige tile floor on right
            x > 206 -> Triple(168, 158, 138)
            // Dark/colored folder edge on top-left
            else -> Triple(68, 92, 148)
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected white A4 touching bottom to be detected", res != null)
    val c = res!!.corners
    assertTrue("TR.x=${c[1].x} must exclude right brochure/floor (< 0.91)", c[1].x < 0.91f)
    assertTrue("BR.y=${c[2].y} must keep full A4 height (>= 0.92)", c[2].y >= 0.92f)
  }

  @Test
  fun rotatedWhiteEmsReceiptWithDeskGlareSpot_locksSquareWithoutShear() {
    val w = 240
    val h = 320
    val px = IntArray(w * h)
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    val cx = 120.0
    val cy = 148.0
    val rad = Math.toRadians(-35.0)
    val cosA = kotlin.math.cos(rad)
    val sinA = kotlin.math.sin(rad)
    val halfW = 84.0
    val halfH = 60.0

    for (y in 0 until h) {
      for (x in 0 until w) {
        val dx = x - cx
        val dy = y - cy
        val rx = dx * cosA + dy * sinA
        val ry = -dx * sinA + dy * cosA
        val inReceipt = kotlin.math.abs(rx) <= halfW && kotlin.math.abs(ry) <= halfH
        val glareSpot = kotlin.math.hypot(x - 196.0, y - 92.0) <= 9.0
        val (r, g, b) =
          when {
            inReceipt -> {
              val isBarcodeOrText =
                (ry in -48.0..-30.0 && rx in -30.0..48.0 && (rx.toInt() and 3) == 0) ||
                  (ry in -20.0..46.0 && kotlin.math.abs(ry.toInt() % 11) <= 1 && rx in -72.0..72.0)
              if (isBarcodeOrText) Triple(34, 38, 42) else Triple(228, 232, 236)
            }
            glareSpot -> Triple(248, 250, 252)
            else -> Triple(24, 98, 168) // glossy blue desk
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected rotated EMS receipt to be detected", res != null)
    val c = res!!.corners
    for (i in 0 until 4) {
      val prev = c[(i + 3) % 4]
      val cur = c[i]
      val next = c[(i + 1) % 4]
      val v1x = (prev.x - cur.x) * w.toDouble()
      val v1y = (prev.y - cur.y) * h.toDouble()
      val v2x = (next.x - cur.x) * w.toDouble()
      val v2y = (next.y - cur.y) * h.toDouble()
      val cosAng =
        ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
          .coerceIn(-1.0, 1.0)
      val angleDeg = Math.toDegrees(kotlin.math.acos(cosAng))
      assertTrue(
        "Corner $i angle=${"%.1f".format(angleDeg)}° must be within 83°..97° (no shear!)",
        angleDeg in 83.0..97.0,
      )
    }
  }

  @Test
  fun blackAndWhiteWideAntiAliasedRampPreservesTinyTextEdgeWithoutBlobbing() {
    val mode = com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE

    // Anti-aliased edge pixel of tiny 6-7pt table text (lNorm = 165 -> lGamma ≈ 132)
    // Previously collapsed to jet-black 10f (causing digits 0/8/6/9 to plug into blobs).
    val tinyTextEdge = LichAmDocScannerEngine.enhanceLabLightness(165f, mode)
    assertTrue(
      "Anti-aliased tiny text edge (lNorm=165) should stay mid-gray (75..155), got $tinyTextEdge",
      tinyTextEdge in 75f..155f,
    )

    // Ink core stays crisp jet-black 10
    val inkCore = LichAmDocScannerEngine.enhanceLabLightness(115f, mode)
    assertEquals(10f, inkCore, 0.01f)

    // White paper snaps cleanly to pure white 255
    val paperWhite = LichAmDocScannerEngine.enhanceLabLightness(224f, mode)
    assertEquals(255f, paperWhite, 0.01f)
  }

  @Test
  fun repairDogEaredCornerRestoresFoldedTopRightOnStapledA4() {
    val imgW = 900
    val imgH = 2000
    val dogEared =
      listOf(
        NormPoint(0.15f, 0.26f), // TL
        NormPoint(0.80f, 0.33f), // TR folded down/inward
        NormPoint(0.87f, 0.65f), // BR
        NormPoint(0.17f, 0.68f), // BL clean right-angle corner
      )

    val repaired = LichAmDocScannerEngine.repairDogEaredCorner(dogEared, imgW, imgH)
    assertTrue("Expected folded TR.y to be restored upward (<= 0.26), got ${repaired[1].y}", repaired[1].y <= 0.26f)
    assertEquals(dogEared[0].x, repaired[0].x, 0.001f)
    assertEquals(dogEared[2].x, repaired[2].x, 0.001f)
    assertEquals(dogEared[3].x, repaired[3].x, 0.001f)

    // Max vertex angle error must drop cleanly below 6°
    for (i in 0 until 4) {
      val prev = repaired[(i + 3) % 4]
      val cur = repaired[i]
      val next = repaired[(i + 1) % 4]
      val v1x = (prev.x - cur.x) * imgW.toDouble()
      val v1y = (prev.y - cur.y) * imgH.toDouble()
      val v2x = (next.x - cur.x) * imgW.toDouble()
      val v2y = (next.y - cur.y) * imgH.toDouble()
      val cosAng =
        ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
          .coerceIn(-1.0, 1.0)
      val errDeg = kotlin.math.abs(Math.toDegrees(kotlin.math.acos(cosAng)) - 90.0)
      assertTrue("Corner $i error=${"%.1f".format(errDeg)}° must be < 6°", errDeg < 6.0)
    }
  }

  @Test
  fun estimateTruePerspectiveAspectRatioDoesNotSquishDogEaredA4IntoSquare() {
    val imgW = 900
    val imgH = 2000
    // 1-corner asymmetric dog-eared A4 (opposite corner BL is clean right angle)
    val asymmetric =
      listOf(
        doubleArrayOf(0.15 * imgW, 0.26 * imgH), // TL
        doubleArrayOf(0.80 * imgW, 0.33 * imgH), // TR folded
        doubleArrayOf(0.87 * imgW, 0.65 * imgH), // BR
        doubleArrayOf(0.17 * imgW, 0.68 * imgH), // BL
      )
    val ratio = LichAmDocScannerEngine.estimateTruePerspectiveAspectRatio(asymmetric, imgW, imgH)
    assertTrue("Dog-eared portrait A4 must NOT blow up into a square (>= 0.95), got $ratio", ratio < 0.95)
  }

  @Test
  fun straightWhiteA4OnBlueDeskWithBrightRightSilverRim_locksSquareWithoutSnappingTopRightOutward() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for ((w, h) in listOf(108 to 240, 146 to 320)) {
      val px = IntArray(w * h)
      val xPaperL = (w * 0.13).toInt()
      val xPaperR = (w * 0.78).toInt()
      val yPaperT = (h * 0.27).toInt()
      val yPaperB = (h * 0.70).toInt()
      val xRimL = (w * 0.86).toInt()
      val xRimR = (w * 0.95).toInt()
      val glareX = w * 0.08
      val glareY = h * 0.42
      val glareR = kotlin.math.max(2.5, w * 0.028)

      for (y in 0 until h) {
        for (x in 0 until w) {
          val inPaper = x in xPaperL..xPaperR && y in yPaperT..yPaperB
          val inRim = x in xRimL..xRimR && y in (h * 0.10).toInt()..(h * 0.56).toInt()
          val inGlare = kotlin.math.hypot(x - glareX, y - glareY) <= glareR
          val (r, g, b) =
            when {
              inPaper -> {
                val isText =
                  (y in (yPaperT + (h * 0.04).toInt())..(yPaperB - (h * 0.06).toInt())) &&
                    (y % kotlin.math.max(5, h / 40) == 0) &&
                    x in (xPaperL + (w * 0.05).toInt())..(xPaperR - (w * 0.05).toInt())
                if (isText) Triple(38, 42, 46) else Triple(208, 212, 216)
              }
              inRim -> Triple(214, 218, 218) // bright neutral silver desk rim across blue gap
              inGlare -> Triple(250, 252, 254)
              else -> Triple(12, 74, 142) // saturated blue desk
            }
          px[y * w + x] = argb(r, g, b)
        }
      }

      val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
      assertTrue("Expected white A4 detection on ${w}x$h frame", res != null)
      val c = res!!.corners
      assertTrue("${w}x$h TR.x=${c[1].x} must stay on paper (0.72..0.82), not silver desk rim!", c[1].x in 0.72f..0.82f)
      assertTrue("${w}x$h BR.x=${c[2].x} must stay on paper (0.72..0.82)", c[2].x in 0.72f..0.82f)
      for (i in 0 until 4) {
        val prev = c[(i + 3) % 4]
        val cur = c[i]
        val next = c[(i + 1) % 4]
        val v1x = (prev.x - cur.x) * w.toDouble()
        val v1y = (prev.y - cur.y) * h.toDouble()
        val v2x = (next.x - cur.x) * w.toDouble()
        val v2y = (next.y - cur.y) * h.toDouble()
        val cosAng =
          ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
            .coerceIn(-1.0, 1.0)
        val angleDeg = Math.toDegrees(kotlin.math.acos(cosAng))
        assertTrue(
          "${w}x$h corner $i angle=${"%.1f".format(angleDeg)}° must be in 84°..96°",
          angleDeg in 84.0..96.0,
        )
      }
    }
  }

  @Test
  fun straightWhiteA4StackOnBlueDeskWithSlightlyShadedBottomMargin_doesNotClipBottomEdge() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    for ((w, h) in listOf(108 to 240, 146 to 320)) {
      val px = IntArray(w * h)
      val xPaperL = (w * 0.08).toInt()
      val xPaperR = (w * 0.93).toInt()
      val yPaperT = (h * 0.18).toInt()
      val yPaperB = (h * 0.72).toInt()
      val yShadeStart = (h * 0.65).toInt()
      val yStackEdge = (h * 0.708).toInt()

      for (y in 0 until h) {
        for (x in 0 until w) {
          val inPaper = x in xPaperL..xPaperR && y in yPaperT..yPaperB
          val glare1 = kotlin.math.hypot(x - w * 0.04, y - h * 0.39) <= kotlin.math.max(2.0, w * 0.025)
          val glare2 = kotlin.math.hypot(x - w * 0.50, y - h * 0.12) <= kotlin.math.max(2.0, w * 0.025)
          val (r, g, b) =
            when {
              inPaper && y >= yStackEdge -> Triple(158, 164, 172) // stack edge shadow band
              inPaper && y >= yShadeStart -> Triple(175, 180, 186) // slightly shaded clean bottom margin
              inPaper -> {
                val isText =
                  (y in (yPaperT + (h * 0.05).toInt())..(yShadeStart - (h * 0.03).toInt())) &&
                    (y % kotlin.math.max(6, h / 38) == 0) &&
                    x in (xPaperL + (w * 0.08).toInt())..(xPaperR - (w * 0.08).toInt())
                if (isText) Triple(40, 44, 48) else Triple(204, 208, 212)
              }
              glare1 || glare2 -> Triple(252, 252, 254)
              else -> Triple(8, 56, 108) // dark blue desk
            }
          px[y * w + x] = argb(r, g, b)
        }
      }

      val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
      assertTrue("Expected stacked A4 detection on ${w}x$h frame", res != null)
      val c = res!!.corners
      assertTrue(
        "${w}x$h BL.y=${c[3].y} must keep full bottom margin (0.695..0.745), not clip at ~0.65!",
        c[3].y in 0.695f..0.745f,
      )
      assertTrue(
        "${w}x$h BR.y=${c[2].y} must keep full bottom margin (0.695..0.745)",
        c[2].y in 0.695f..0.745f,
      )
      for (i in 0 until 4) {
        val prev = c[(i + 3) % 4]
        val cur = c[i]
        val next = c[(i + 1) % 4]
        val v1x = (prev.x - cur.x) * w.toDouble()
        val v1y = (prev.y - cur.y) * h.toDouble()
        val v2x = (next.x - cur.x) * w.toDouble()
        val v2y = (next.y - cur.y) * h.toDouble()
        val cosAng =
          ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
            .coerceIn(-1.0, 1.0)
        val angleDeg = Math.toDegrees(kotlin.math.acos(cosAng))
        assertTrue(
          "${w}x$h corner $i angle=${"%.1f".format(angleDeg)}° must be in 84°..96°",
          angleDeg in 84.0..96.0,
        )
      }
    }
  }

  @Test
  fun repairOutwardRogueCornerPullsDeskRimSnapBackWithoutDistortingTrue3dTrapezoid() {
    val w = 146
    val h = 320
    val score = IntArray(w * h) { 10 }
    val paperMask = ByteArray(w * h) { 0 }

    // True white A4 sheet at x=0.13..0.76, y=0.27..0.70
    for (y in (h * 0.27).toInt()..(h * 0.70).toInt()) {
      for (x in (w * 0.13).toInt()..(w * 0.76).toInt()) {
        score[y * w + x] = 220
        paperMask[y * w + x] = 1
      }
    }

    // Rogue TR corner snapped outward onto right desk rim at (0.92, 0.27)
    val snapped =
      listOf(
        NormPoint(0.13f, 0.27f), // TL
        NormPoint(0.92f, 0.27f), // TR snapped outward onto desk rim
        NormPoint(0.76f, 0.70f), // BR
        NormPoint(0.13f, 0.70f), // BL clean 90° corner
      )
    val repaired = LichAmDocScannerEngine.repairOutwardRogueCorner(snapped, score, paperMask, w, h)
    assertTrue("Expected outward TR.x to be pulled back near 0.76 (0.72..0.80), got ${repaired[1].x}", repaired[1].x in 0.72f..0.80f)
    assertEquals(snapped[0].x, repaired[0].x, 0.001f)
    assertEquals(snapped[2].x, repaired[2].x, 0.001f)
    assertEquals(snapped[3].x, repaired[3].x, 0.001f)

    // Genuine 3D perspective trapezoid (no 90° opposite corner) filled with paper MUST stay untouched
    val trap =
      listOf(
        NormPoint(0.24f, 0.22f),
        NormPoint(0.76f, 0.22f),
        NormPoint(0.90f, 0.74f),
        NormPoint(0.10f, 0.74f),
      )
    val trapScore = IntArray(w * h) { 220 }
    val trapMask = ByteArray(w * h) { 1 }
    val untouched = LichAmDocScannerEngine.repairOutwardRogueCorner(trap, trapScore, trapMask, w, h)
    assertEquals(trap, untouched)
  }

  @Test
  fun hdWarpOutputSizeSupersamplesModerateDenseTableTo2400WithoutOverblowingSmallClips() {
    // Page 2 dense landscape table (1791x1278) supersamples cleanly to 2400x1713
    val (p2W, p2H) =
      LichAmDocScannerEngine.computeHdWarpOutputSize(
        baseW = 1791.0,
        baseH = 1278.0,
        trueAspect = 1791.0 / 1278.0,
        maxOutDim = 2800,
      )
    assertEquals(2400, p2W)
    assertTrue("Expected Page 2 height in 1705..1720, got $p2H", p2H in 1705..1720)

    // Page 1 portrait A4 (977x1450) supersamples up to 1.60x cap (~2320px tall)
    val (p1W, p1H) =
      LichAmDocScannerEngine.computeHdWarpOutputSize(
        baseW = 977.0,
        baseH = 1450.0,
        trueAspect = 977.0 / 1450.0,
        maxOutDim = 2800,
      )
    assertTrue("Expected Page 1 height in 2280..2330 (<= 1.60x cap), got $p1H", p1H in 2280..2330)
    assertTrue("Expected Page 1 width proportional (~1563), got $p1W", p1W in 1530..1580)

    // Small < 900px clip must NOT be upscaled
    val (smallW, smallH) =
      LichAmDocScannerEngine.computeHdWarpOutputSize(
        baseW = 600.0,
        baseH = 400.0,
        trueAspect = 1.5,
        maxOutDim = 2800,
      )
    assertEquals(600, smallW)
    assertEquals(400, smallH)

    // Huge native capture stays capped at maxOutDim = 2800
    val (bigW, bigH) =
      LichAmDocScannerEngine.computeHdWarpOutputSize(
        baseW = 3600.0,
        baseH = 2500.0,
        trueAspect = 3600.0 / 2500.0,
        maxOutDim = 2800,
      )
    assertEquals(2800, bigW)
    assertTrue("Expected downscaled height ~1944, got $bigH", bigH in 1935..1955)
  }

  @Test
  fun blackAndWhitePureLinearRampPreservesThinFaintStrokesAndOpenDigitInteriors() {
    val mode = com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE

    // Faint thin 1px stroke (e.g. VIETCOMBANK / CN SAI GON, lNorm = 205f) MUST stay visible gray (<= 215f)
    val faintStroke = LichAmDocScannerEngine.enhanceLabLightness(205f, mode)
    assertTrue("Faint thin stroke (lNorm=205) must NOT bleach out to white (> 215), got $faintStroke", faintStroke <= 215f)

    // Tight interior gap inside 8/0 (lNorm = 138f) MUST stay open mid-dark gray (>= 45f, NOT crushed to 10f)
    val digitGap = LichAmDocScannerEngine.enhanceLabLightness(138f, mode)
    assertTrue("Tight digit gap (lNorm=138) must stay open (>= 45), got $digitGap", digitGap >= 45f)

    // Core ink and clean white paper still snap cleanly
    assertEquals(10f, LichAmDocScannerEngine.enhanceLabLightness(115f, mode), 0.01f)
    assertEquals(255f, LichAmDocScannerEngine.enhanceLabLightness(224f, mode), 0.01f)
  }

  @Test
  fun whiteA4OnLightGraySpeckledCrackledTable_straightAndTilted_locksAllFourCornersCleanly() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun crackleGray(x: Int, y: Int): Int {
      val h1 = ((x * 73856093) xor (y * 19349663)) and 0xFF
      val vein = (((x + y * 2) % 7 == 0) && (h1 and 3) != 0) || (((x * 3 - y) % 11 == 0) && h1 > 120)
      return when {
        vein -> 150 + (h1 % 10)
        h1 > 195 -> 208 + (h1 % 12)
        h1 < 50 -> 156 + (h1 % 10)
        else -> 182 + (h1 % 14)
      }
    }

    val w = 180
    val h = 240
    val cx = w * 0.5
    val cy = h * 0.5
    val halfW = w * 0.36
    val halfH = h * 0.34

    for (angleDeg in listOf(0.0, 14.0)) {
      val rad = Math.toRadians(angleDeg)
      val cosA = kotlin.math.cos(rad)
      val sinA = kotlin.math.sin(rad)
      val px = IntArray(w * h)

      for (y in 0 until h) {
        for (x in 0 until w) {
          val dx = x - cx
          val dy = y - cy
          val lx = dx * cosA + dy * sinA
          val ly = -dx * sinA + dy * cosA
          val inPaper = kotlin.math.abs(lx) <= halfW && kotlin.math.abs(ly) <= halfH
          val (r, g, b) =
            if (inPaper) {
              val inTextMargin =
                kotlin.math.abs(lx) <= halfW * 0.78 && kotlin.math.abs(ly) <= halfH * 0.80
              val isTextLine = inTextMargin && (kotlin.math.abs(ly.toInt()) % 8 == 0)
              if (isTextLine) Triple(38, 42, 46) else Triple(226, 228, 228)
            } else {
              val v = crackleGray(x, y)
              Triple(v, v, v + 2)
            }
          px[y * w + x] = argb(r, g, b)
        }
      }

      // Compute expected rotated corners in normalized [0..1] coords
      val expectedLocal =
        listOf(
          -halfW to -halfH,
          halfW to -halfH,
          halfW to halfH,
          -halfW to halfH,
        )
      val expectedNorm =
        expectedLocal.map { (lx, ly) ->
          val wx = cx + lx * cosA - ly * sinA
          val wy = cy + lx * sinA + ly * cosA
          NormPoint((wx / w).toFloat(), (wy / h).toFloat())
        }

      val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
      assertTrue("Expected white A4 detection on light crackled table (angle=${angleDeg}°)", res != null)
      val c = res!!.corners
      for (i in 0 until 4) {
        val dist = kotlin.math.hypot(c[i].x - expectedNorm[i].x, c[i].y - expectedNorm[i].y)
        assertTrue(
          "angle=${angleDeg}° corner $i got (${"%.3f".format(c[i].x)},${"%.3f".format(c[i].y)}) vs expected (${"%.3f".format(expectedNorm[i].x)},${"%.3f".format(expectedNorm[i].y)}), dist=${"%.3f".format(dist)}",
          dist <= 0.06f,
        )
      }
      for (i in 0 until 4) {
        val prev = c[(i + 3) % 4]
        val cur = c[i]
        val next = c[(i + 1) % 4]
        val v1x = (prev.x - cur.x) * w.toDouble()
        val v1y = (prev.y - cur.y) * h.toDouble()
        val v2x = (next.x - cur.x) * w.toDouble()
        val v2y = (next.y - cur.y) * h.toDouble()
        val cosAng =
          ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
            .coerceIn(-1.0, 1.0)
        val deg = Math.toDegrees(kotlin.math.acos(cosAng))
        assertTrue("angle=${angleDeg}° corner $i angle=${"%.1f".format(deg)}° must be in 82°..98°", deg in 82.0..98.0)
      }
    }
  }

  @Test
  fun alreadyCroppedUniformWhiteDocumentStillReturnsNull() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    val w = 160
    val h = 220
    val px = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val isText = x in 24..(w - 24) && y in 30..(h - 30) && y % 9 == 0
        px[y * w + x] = if (isText) argb(42, 44, 48) else argb(214, 216, 215)
      }
    }
    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Already-cropped smooth white document must return null, got $res", res == null)
  }

  @Test
  fun batchConsensusPreservesShiftedFullSizePageAndVerifyRejectsSlicingOrTexturedDesk() {
    // 1. computeBatchConsensusCorners preserves clean full-size shifted page (areaRatio=0.48, conf=0.90)
    val baseQuad =
      listOf(
        NormPoint(0.10f, 0.20f),
        NormPoint(0.90f, 0.20f),
        NormPoint(0.90f, 0.80f),
        NormPoint(0.10f, 0.80f),
      )
    val shiftedFullQuad =
      listOf(
        NormPoint(0.21f, 0.20f),
        NormPoint(0.96f, 0.20f),
        NormPoint(0.96f, 0.80f),
        NormPoint(0.21f, 0.80f),
      )
    val candidates =
      listOf(
        BatchCornerCandidate(baseQuad, areaRatio = 0.48f, confidence = 0.92f, autoDetected = true),
        BatchCornerCandidate(baseQuad, areaRatio = 0.48f, confidence = 0.91f, autoDetected = true),
        BatchCornerCandidate(baseQuad, areaRatio = 0.48f, confidence = 0.93f, autoDetected = true),
        BatchCornerCandidate(shiftedFullQuad, areaRatio = 0.48f, confidence = 0.90f, autoDetected = true),
      )
    val proposals = LichAmDocScannerEngine.computeBatchConsensusCorners(candidates)
    assertTrue("Shifted full-size high-confidence page must NOT be overwritten by consensus", proposals[3] == null)

    // 2. verifyQuadHasWhitePaperFromPixels checks:
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun crackleGray(x: Int, y: Int): Int {
      val h1 = ((x * 73856093) xor (y * 19349663)) and 0xFF
      val vein = (((x + y * 2) % 7 == 0) && (h1 and 3) != 0) || (((x * 3 - y) % 11 == 0) && h1 > 120)
      return when {
        vein -> 150 + (h1 % 10)
        h1 > 195 -> 208 + (h1 % 12)
        h1 < 50 -> 156 + (h1 % 10)
        else -> 182 + (h1 % 14)
      }
    }

    val w = 180
    val h = 240
    // White sheet sits at x=0.35..0.92, y=0.18..0.82 over light crackled gray table
    val texturedPx = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val inPaper = x in (w * 0.35).toInt()..(w * 0.92).toInt() && y in (h * 0.18).toInt()..(h * 0.82).toInt()
        texturedPx[y * w + x] =
          if (inPaper) argb(226, 228, 228)
          else {
            val v = crackleGray(x, y)
            argb(v, v, v + 2)
          }
      }
    }
    // Proposed quad spanning x=0.10..0.90 includes ~25% light crackled table wedge on the left -> MUST return false
    val wedgeQuad =
      listOf(
        NormPoint(0.10f, 0.18f),
        NormPoint(0.90f, 0.18f),
        NormPoint(0.90f, 0.82f),
        NormPoint(0.10f, 0.82f),
      )
    assertFalse(
      "Quad including 25% light crackled table wedge must be rejected",
      LichAmDocScannerEngine.verifyQuadHasWhitePaperFromPixels(texturedPx, w, h, wedgeQuad),
    )

    // Sheet on blue desk spanning x=0.08..0.92, y=0.18..0.82
    val deskPx = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val inPaper = x in (w * 0.08).toInt()..(w * 0.92).toInt() && y in (h * 0.18).toInt()..(h * 0.82).toInt()
        deskPx[y * w + x] = if (inPaper) argb(226, 228, 228) else argb(18, 72, 138)
      }
    }
    // Proposed quad slicing right across continuous white paper at x=0.72 -> MUST return false
    val slicingQuad =
      listOf(
        NormPoint(0.10f, 0.20f),
        NormPoint(0.72f, 0.20f),
        NormPoint(0.72f, 0.80f),
        NormPoint(0.10f, 0.80f),
      )
    assertFalse(
      "Quad slicing through continuous white paper must be rejected",
      LichAmDocScannerEngine.verifyQuadHasWhitePaperFromPixels(deskPx, w, h, slicingQuad),
    )

    // Properly aligned white sheet on desk -> MUST return true
    val alignedQuad =
      listOf(
        NormPoint(0.08f, 0.18f),
        NormPoint(0.92f, 0.18f),
        NormPoint(0.92f, 0.82f),
        NormPoint(0.08f, 0.82f),
      )
    assertTrue(
      "Properly aligned white sheet on desk must pass verification",
      LichAmDocScannerEngine.verifyQuadHasWhitePaperFromPixels(deskPx, w, h, alignedQuad),
    )
  }

  @Test
  fun blackAndWhiteDirectLinearRampOpensDigitInteriorsWithoutBleachingThinCrossbars() {
    val mode = com.scanai.app.data.model.ScanFilterMode.BLACK_AND_WHITE
    val digitGap = LichAmDocScannerEngine.enhanceLabLightness(138f, mode)
    assertTrue("Expected direct linear ramp at 138f >= 58f, got $digitGap", digitGap >= 58f)
    val midEdge = LichAmDocScannerEngine.enhanceLabLightness(165f, mode)
    assertTrue("Expected direct linear ramp at 165f in 115..135f, got $midEdge", midEdge in 115f..135f)
    assertEquals(10f, LichAmDocScannerEngine.enhanceLabLightness(115f, mode), 0.01f)
    assertTrue(LichAmDocScannerEngine.enhanceLabLightness(205f, mode) <= 215f)
    assertEquals(255f, LichAmDocScannerEngine.enhanceLabLightness(224f, mode), 0.01f)
  }

  @Test
  fun diagonal25DegWhiteA4OnWoodTableWithDogEaredCornerAndClippedTips_locksCleanlyAndWarpsSquare() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun woodRgb(x: Int, y: Int): Triple<Int, Int, Int> {
      val grain = ((y * 3 + ((x * 7) / 18)) % 9) - 4
      val speckle = (((x * 73856093) xor (y * 19349663)) and 15) - 7
      val base = (172 + grain * 3 + speckle).coerceIn(142, 198)
      return Triple((base + 14).coerceIn(0, 255), base, (base - 18).coerceIn(0, 255))
    }

    val w = 180
    val h = 240
    val cx = w * 0.5
    val cy = h * 0.52
    // Rotated 25° CCW (angleDeg = -25° in screen y-down coords) with halfW/halfH sized so
    // left & right corner tips extend ~6% outside the frame borders!
    val angleDeg = -25.0
    val rad = Math.toRadians(angleDeg)
    val cosA = kotlin.math.cos(rad)
    val sinA = kotlin.math.sin(rad)
    val halfW = w * 0.36
    val halfH = h * 0.36

    val px = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val dx = x - cx
        val dy = y - cy
        val lx = dx * cosA + dy * sinA
        val ly = -dx * sinA + dy * cosA
        val inRect = kotlin.math.abs(lx) <= halfW && kotlin.math.abs(ly) <= halfH
        // Dog-eared top-right corner fold cutting ~28% diagonally off TR
        val inDogEarFold = (lx / halfW) + (-ly / halfH) > 1.38
        val inPaper = inRect && !inDogEarFold
        // Small bright white spray-bottle decoy in top-left corner
        val inDecoy = x in 10..34 && y in 6..32
        val (r, g, b) =
          when {
            inPaper -> {
              val inTextMargin =
                kotlin.math.abs(lx) <= halfW * 0.78 && kotlin.math.abs(ly) <= halfH * 0.78
              val isTextLine = inTextMargin && (kotlin.math.abs(ly.toInt()) % 8 == 0)
              if (isTextLine) Triple(36, 40, 44) else Triple(228, 230, 230)
            }
            inDecoy -> Triple(236, 236, 236)
            else -> woodRgb(x, y)
          }
        px[y * w + x] = argb(r, g, b)
      }
    }

    val expectedLocal =
      listOf(
        -halfW to -halfH,
        halfW to -halfH,
        halfW to halfH,
        -halfW to halfH,
      )
    val expectedNorm =
      expectedLocal.map { (lx, ly) ->
        val wx = cx + lx * cosA - ly * sinA
        val wy = cy + lx * sinA + ly * cosA
        NormPoint((wx / w).toFloat(), (wy / h).toFloat())
      }

    val res = LichAmDocScannerEngine.detectPaperCornersFromPixels(px, w, h)
    assertTrue("Expected diagonal 25° white A4 detection on wood table", res != null)
    val c = res!!.corners
    for (i in 0 until 4) {
      val dist = kotlin.math.hypot(c[i].x - expectedNorm[i].x, c[i].y - expectedNorm[i].y)
      assertTrue(
        "Corner $i got (${"%.3f".format(c[i].x)},${"%.3f".format(c[i].y)}) vs expected (${"%.3f".format(expectedNorm[i].x)},${"%.3f".format(expectedNorm[i].y)}), dist=${"%.3f".format(dist)}",
        dist <= 0.07f,
      )
    }
    for (i in 0 until 4) {
      val prev = c[(i + 3) % 4]
      val cur = c[i]
      val next = c[(i + 1) % 4]
      val v1x = (prev.x - cur.x) * w.toDouble()
      val v1y = (prev.y - cur.y) * h.toDouble()
      val v2x = (next.x - cur.x) * w.toDouble()
      val v2y = (next.y - cur.y) * h.toDouble()
      val cosAng =
        ((v1x * v2x + v1y * v2y) / (kotlin.math.hypot(v1x, v1y) * kotlin.math.hypot(v2x, v2y)))
          .coerceIn(-1.0, 1.0)
      val deg = Math.toDegrees(kotlin.math.acos(cosAng))
      assertTrue("Corner $i angle=${"%.1f".format(deg)}° must be in 82°..98°", deg in 82.0..98.0)
    }
  }

  @Test
  fun verifyQuadHasWhitePaperRejectsStraightConsensusOverDiagonalSheetOnWoodTable() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun woodRgb(x: Int, y: Int): Triple<Int, Int, Int> {
      val grain = ((y * 3 + ((x * 7) / 18)) % 9) - 4
      val speckle = (((x * 73856093) xor (y * 19349663)) and 15) - 7
      val base = (172 + grain * 3 + speckle).coerceIn(142, 198)
      return Triple((base + 14).coerceIn(0, 255), base, (base - 18).coerceIn(0, 255))
    }
    val w = 180
    val h = 240
    val cx = w * 0.5
    val cy = h * 0.5
    val rad = Math.toRadians(-25.0)
    val cosA = kotlin.math.cos(rad)
    val sinA = kotlin.math.sin(rad)
    val halfW = w * 0.34
    val halfH = h * 0.34
    val px = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val dx = x - cx
        val dy = y - cy
        val lx = dx * cosA + dy * sinA
        val ly = -dx * sinA + dy * cosA
        val inPaper = kotlin.math.abs(lx) <= halfW && kotlin.math.abs(ly) <= halfH
        val (r, g, b) = if (inPaper) Triple(228, 230, 230) else woodRgb(x, y)
        px[y * w + x] = argb(r, g, b)
      }
    }
    val straightConsensus =
      listOf(
        NormPoint(0.06f, 0.06f),
        NormPoint(0.94f, 0.06f),
        NormPoint(0.94f, 0.94f),
        NormPoint(0.06f, 0.94f),
      )
    assertFalse(
      "Straight portrait consensus quad over a 25°-rotated sheet on wood table must be rejected",
      LichAmDocScannerEngine.verifyQuadHasWhitePaperFromPixels(px, w, h, straightConsensus),
    )
  }

  @Test
  fun verifyQuadHasWhitePaperAcceptsAlignedSheetWithOneDogEaredCornerOnWoodTable() {
    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun woodRgb(x: Int, y: Int): Triple<Int, Int, Int> {
      val grain = ((y * 3 + ((x * 7) / 18)) % 9) - 4
      val speckle = (((x * 73856093) xor (y * 19349663)) and 15) - 7
      val base = (172 + grain * 3 + speckle).coerceIn(142, 198)
      return Triple((base + 14).coerceIn(0, 255), base, (base - 18).coerceIn(0, 255))
    }
    val w = 180
    val h = 240
    val xL = (w * 0.10).toInt()
    val xR = (w * 0.90).toInt()
    val yT = (h * 0.10).toInt()
    val yB = (h * 0.90).toInt()
    val px = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        val inRect = x in xL..xR && y in yT..yB
        val nx = (x - xL).toDouble() / (xR - xL)
        val ny = (y - yT).toDouble() / (yB - yT)
        val inDogEar = nx + (1.0 - ny) > 1.72
        val (r, g, b) = if (inRect && !inDogEar) Triple(228, 230, 230) else woodRgb(x, y)
        px[y * w + x] = argb(r, g, b)
      }
    }
    val alignedQuad =
      listOf(
        NormPoint(0.10f, 0.10f),
        NormPoint(0.90f, 0.10f),
        NormPoint(0.90f, 0.90f),
        NormPoint(0.10f, 0.90f),
      )
    assertTrue(
      "Aligned sheet with 1 dog-eared corner on wood table must pass verification",
      LichAmDocScannerEngine.verifyQuadHasWhitePaperFromPixels(px, w, h, alignedQuad),
    )
  }
}
