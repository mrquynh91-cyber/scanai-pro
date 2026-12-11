package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatePageDetectorTest {

  private val emsReceiptDaNangPage2 =
    """
    EMS DỊCH VỤ CHUYỂN PHÁT NHANH
    EH053960132VN
    Đến: 553990-BCP Đà Nẵng 3/CT212/T1
    1. Họ tên, địa chỉ người gửi:
    ĐINH VĂN QUỲNH - 212 CỘNG HÒA, PHƯỜNG 12, QUẬN TÂN BÌNH, TP HCM
    SĐT: ++++++2468
    2. Họ tên, địa chỉ người nhận:
    TRẦN CHƯƠNG - 62 CHÍNH HỮU, SƠN TRÀ, ĐÀ NẴNG
    SĐT: ++++++1777
    3. Nội dung trị giá bưu gửi: LAPTOP DELL 7560 + SẠC, CHUỘT, LÓT CHUỘT, BA LÔ
    8. Tổng cước: 67.246 đ
    9. Khối lượng: 4.620 g
    10. Thu ở người nhận: COD: 28,667,246 đ
    30/11/2026 9:08:20AM
    """.trimIndent()

  // Slight OCR noise / punctuation differences simulating re-scanning the EXACT SAME receipt (Page 3)
  private val emsReceiptDaNangPage3Duplicate =
    """
    EMS DICH VU CHUYEN PHAT NHANH
    EH053960132VN
    Den: 553990-BCP Da Nang 3/CT212/T1
    1. Ho ten dia chi nguoi gui:
    DINH VAN QUYNH - 212 CONG HOA PHUONG 12 QUAN TAN BINH TP HCM
    SDT: 2468
    2. Ho ten dia chi nguoi nhan:
    TRAN CHUONG 62 CHINH HUU SON TRA DA NANG
    SDT: 1777
    3. Noi dung: LAPTOP DELL 7560 SAC CHUOT LOT CHUOT BA LO
    8. Tong cuoc: 67.246 d
    9. Khoi luong: 4.620 g
    10. COD: 28,667,246 d
    30/11/2026 9:08:20AM
    """.trimIndent()

  // Different EMS receipt (same sender, same EMS template, DIFFERENT tracking/recipient/COD!)
  private val emsReceiptCanGioDifferent =
    """
    EMS DỊCH VỤ CHUYỂN PHÁT NHANH
    EH053995105VN
    Đến: 701000 - KT EMS HCM NT
    1. Họ tên, địa chỉ người gửi:
    ĐINH VĂN QUỲNH - 212 CỘNG HÒA, PHƯỜNG 12, QUẬN TÂN BÌNH, TP HCM
    SĐT: ++++++2468
    2. Họ tên, địa chỉ người nhận:
    NGUYỄN VĂN THỊNH - TỔ 12 KHU DÂN CƯ ĐỒNG TRANH, XÃ LONG HÒA, HUYỆN CẦN GIỜ, TP HỒ CHÍ MINH
    SĐT: ++++++1345
    3. Nội dung trị giá bưu gửi: LAP TOP DELL 7430, SẠC CHUỘT, LÓT CHUỘT, BA LÔ
    8. Tổng cước: 18.711 đ
    9. Khối lượng: 2.840 g
    10. Thu ở người nhận: COD: 13,418,711 đ
    02/12/2026 1:28:29PM
    """.trimIndent()

  @Test
  fun flagsExactSameEmsReceiptScannedTwiceEvenWithOcrNoise() {
    val fp2 = DuplicatePageDetector.fingerprintFromText(emsReceiptDaNangPage2)
    val fp3 = DuplicatePageDetector.fingerprintFromText(emsReceiptDaNangPage3Duplicate)

    val match = DuplicatePageDetector.compareFingerprints(fp2, fp3)
    assertTrue("Expected duplicate warning for same EMS receipt (sim=${match.similarity})", match.isDuplicate)
    assertTrue("Expected high similarity >= 0.80, got ${match.similarity}", match.similarity >= 0.80f)
  }

  @Test
  fun doesNotFalseAlarmOnTwoDifferentEmsReceiptsWithSameTemplateAndSender() {
    val fpDaNang = DuplicatePageDetector.fingerprintFromText(emsReceiptDaNangPage2)
    val fpCanGio = DuplicatePageDetector.fingerprintFromText(emsReceiptCanGioDifferent)

    val match = DuplicatePageDetector.compareFingerprints(fpDaNang, fpCanGio)
    assertFalse(
      "Two DIFFERENT EMS receipts must NOT trigger duplicate warning (sim=${match.similarity})",
      match.isDuplicate,
    )
  }

  @Test
  fun findsEarliestMatchingPageIndexInMultiPageBatch() {
    val fp1 = DuplicatePageDetector.fingerprintFromText(emsReceiptCanGioDifferent)
    val fp2 = DuplicatePageDetector.fingerprintFromText(emsReceiptDaNangPage2)
    val fp3 = DuplicatePageDetector.fingerprintFromText(emsReceiptDaNangPage3Duplicate)

    assertNull(DuplicatePageDetector.findDuplicateOfEarlierPage(fp2, listOf(fp1)))
    val dup = DuplicatePageDetector.findDuplicateOfEarlierPage(fp3, listOf(fp1, fp2))
    assertNotNull("Expected Page 3 to match Page 2 (index 1)", dup)
    assertEquals(1, dup!!.first)
  }

  @Test
  fun flagsDuplicateProseContractAndAcceptsDifferentProsePages() {
    val pageA =
      "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM Hợp đồng thuê nhà ở tại quận Tân Bình giữa bên cho thuê ông Nguyễn Văn An và bên thuê bà Trần Thị Bình thời hạn hai năm"
    val pageADup =
      "CONG HOA XA HOI CHU NGHIA VIET NAM Hop dong thue nha o tai quan Tan Binh giua ben cho thue ong Nguyen Van An va ben thue ba Tran Thi Binh thoi han hai nam"
    val pageB =
      "Điều bốn thanh toán tiền thuê và đặt cọc bên thuê thanh toán bằng chuyển khoản ngân hàng vào ngày mùng năm hàng tháng không chậm trễ quá năm ngày làm việc"

    assertTrue(
      DuplicatePageDetector.compareFingerprints(
        DuplicatePageDetector.fingerprintFromText(pageA),
        DuplicatePageDetector.fingerprintFromText(pageADup),
      ).isDuplicate
    )
    assertFalse(
      DuplicatePageDetector.compareFingerprints(
        DuplicatePageDetector.fingerprintFromText(pageA),
        DuplicatePageDetector.fingerprintFromText(pageB),
      ).isDuplicate
    )
  }
}
