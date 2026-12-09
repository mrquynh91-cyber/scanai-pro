package com.scanai.app.ota

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerComparatorTest {

  @Test
  fun detectsNewerVersionsCorrectly() {
    assertTrue(SemVerComparator.isNewerVersion("v1.0.1", "1.0.0"))
    assertTrue(SemVerComparator.isNewerVersion("1.2.0", "1.1.9"))
    assertTrue(SemVerComparator.isNewerVersion("v2.0.0", "v1.9.9"))
    assertTrue(SemVerComparator.isNewerVersion("1.0.0", "1.0.0-beta.1"))
  }

  @Test
  fun rejectsSameOrOlderVersions() {
    assertFalse(SemVerComparator.isNewerVersion("v1.0.0", "1.0.0"))
    assertFalse(SemVerComparator.isNewerVersion("1.0.0", "1.0.1"))
    assertFalse(SemVerComparator.isNewerVersion("1.0.0-beta.1", "1.0.0"))
  }
}
