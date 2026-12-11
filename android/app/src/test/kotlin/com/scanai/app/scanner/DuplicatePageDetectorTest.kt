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

  @Test
  fun flagsDenseVietnameseWarrantyProseDuplicateEvenWithOcrTypoOnHotlineNumber() {
    // Reproduces exact Page 15 vs Page 16 ("ĐIỀU KIỆN BẢO HÀNH LAPTOP CŨ"):
    // ~100 words of dense warranty text with sparse small numbers where 1 hotline digit is misread!
    val page15 =
      """
      ĐIỀU KIỆN BẢO HÀNH LAPTOP CŨ
      Thời gian tiếp nhận Bảo hành, dịch vụ: Từ 8h30 đến 17h00
      Tất cả các ngày trong tuần trừ Chủ Nhật và các ngày Lễ, Tết.
      HOTLINE DỊCH VỤ BẢO HÀNH: 0911.96.98.99 - HOTLINE KHIẾU NẠI: 09 7300 7300
      Laptop Lê Sơn Hỗ trợ Kiểm định, Cấp lại Phiếu Bảo hành, dán lại Tem Niêm Phong hoàn toàn miễn phí
      trong thời hạn Bảo hành khi sản phẩm đang hoạt động bình thường.
      Các sản phẩm máy tính xách tay và phụ kiện do Laptop LÊ SƠN kinh doanh chỉ được Tiếp nhận bảo hành
      Miễn Phí có thời hạn khi thỏa mãn đủ cả 04 điều kiện sau:
      1- Khách hàng Có Hóa Đơn Kiêm Phiếu Bảo hành của Laptop LÊ SƠN, Hóa đơn này phải có chữ ký của Khách Hàng.
      2- Tem Kiểm soát và Tem niêm phong của Laptop LÊ SƠN dán trên sản phẩm phải còn nguyên vẹn không bị tẩy xóa.
      3- Sản phẩm không có dấu hiệu hư hỏng ngoại quan như dính chất lỏng, bị va đập, móp, nứt vỡ, trầy tróc vỏ.
      4- Máy phải được bảo trì định kỳ đúng quy trình, không quá 9 tháng một lần.
      Khách mua hàng Ký xác nhận Đã đọc kỹ Điều kiện Bảo Hành
      """.trimIndent()
    // Page 16: slight OCR noise on hotline numbers (0911969898 & 730O) + a few dropped small words
    val page16 =
      """
      DIEU KIEN BAO HANH LAPTOP CU
      Thoi gian tiep nhan Bao hanh dich vu Tu 8h30 den 17h00
      Tat ca cac ngay trong tuan tru Chu Nhat va cac ngay Le Tet
      HOTLINE DICH VU BAO HANH 0911.96.98.98 HOTLINE KHIEU NAI 09 730O 7300
      Laptop Le Son Ho tro Kiem dinh Cap lai Phieu Bao hanh dan lai Tem Niem Phong hoan toan mien phi
      trong thoi han Bao hanh khi san pham dang hoat dong binh thuong
      Cac san pham may tinh xach tay va phu kien do Laptop LE SON kinh doanh chi duoc Tiep nhan bao hanh
      Mien Phi co thoi han khi thoa man du ca 04 dieu kien sau
      Khach hang Co Hoa Don Kiem Phieu Bao hanh cua Laptop LE SON Hoa don nay phai co chu ky cua Khach Hang
      Tem Kiem soat va Tem niem phong cua Laptop LE SON dan tren san pham phai con nguyen ven khong bi tay xoa
      San pham khong co dau hieu hu hong ngoai quan nhu dinh chat long bi va dap mop nut vo tray troc vo
      May phai duoc bao tri dinh ky dung quy trinh khong qua 9 thang mot lan
      Khach mua hang Ky xac nhan Da doc ky Dieu kien Bao Hanh
      """.trimIndent()

    val res =
      DuplicatePageDetector.compareFingerprints(
        DuplicatePageDetector.fingerprintFromText(page15),
        DuplicatePageDetector.fingerprintFromText(page16),
      )
    assertTrue("Page 15 & Page 16 warranty sheets MUST flag as duplicate (sim=${res.similarity})", res.isDuplicate)
  }

  @Test
  fun classifiesUprightUpsideDownAndSidewaysPageOrientationsFromLineAngles() {
    // Upright lines (~0°)
    assertEquals(
      0,
      DuplicatePageDetector.classifyOrientationFixFromLineAngles(
        listOf(0.5f to 25, -1.2f to 30, 2.0f to 20, -0.4f to 28)
      ),
    )
    // Upside-down Page 3 (~180° / -180°) -> needs 180° fix!
    assertEquals(
      180,
      DuplicatePageDetector.classifyOrientationFixFromLineAngles(
        listOf(179f to 24, -178f to 32, 176f to 18, -177f to 26)
      ),
    )
    // Sideways rotated 90° CCW (-90°) -> needs 90° CW fix!
    assertEquals(
      90,
      DuplicatePageDetector.classifyOrientationFixFromLineAngles(
        listOf(-89f to 25, -91f to 30, -88f to 22)
      ),
    )
    // Sideways rotated 90° CW (+90°) -> needs 270° CW fix!
    assertEquals(
      270,
      DuplicatePageDetector.classifyOrientationFixFromLineAngles(
        listOf(90f to 25, 88f to 30, 92f to 22)
      ),
    )
  }
}
