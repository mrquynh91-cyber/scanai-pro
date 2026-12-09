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
  fun autoCropRejectsSmallInnerTableBoxBelow40PercentArea() {
    val smallTable =
      listOf(
        NormPoint(0.25f, 0.30f),
        NormPoint(0.75f, 0.30f),
        NormPoint(0.75f, 0.65f),
        NormPoint(0.25f, 0.65f),
      )
    assertFalse(
      LichAmDocScannerEngine.isSafeAutoCropQuad(
        corners = smallTable,
        imgW = 1000,
        imgH = 1400,
        blobAreaRatio = 0.18f,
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
}
