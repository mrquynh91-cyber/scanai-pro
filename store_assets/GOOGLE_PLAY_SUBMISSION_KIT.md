# Bộ Hồ Sơ Đăng Ứng Dụng **ScanAI Pro** Lên Google Play Store (CH Play)

> Tài liệu này tổng hợp **đầy đủ file, nội dung copy-paste và hướng dẫn tích chọn từng biểu mẫu** trên Google Play Console cho phiên bản **`v1.2.57`** (`vn.quynh.scanaipro`).

---

## 1. Danh sách Tệp & Đường dẫn sẵn sàng tải lên Play Console

| Mục trên Play Console | File / URL sẵn sàng | Trạng thái |
|---|---|---|
| **App Bundle (`.aab`)** | `store_assets/ScanAIPro-v1.2.57-GooglePlay.aab` hoặc tải từ [GitHub Release v1.2.57](https://github.com/mrquynh91-cyber/scanai-pro/releases/download/v1.2.57/ScanAIPro-v1.2.57-GooglePlay.aab) (`25.08 MB`, `vn.quynh.scanaipro`, `targetSdk=36`, 16 KB aligned) | Đã ký & kiểm duyệt |
| **App Icon (`512 × 512 px`)** | `store_assets/play_store_icon_512x512.png` (PNG 32-bit, < 1 MB) | Đạt chuẩn |
| **Feature Graphic (`1024 × 500 px`)** | `store_assets/feature_graphic_1024x500.png` (PNG 32-bit, < 15 MB) | Đạt chuẩn |
| **Privacy Policy URL** | `https://github.com/mrquynh91-cyber/scanai-pro/blob/main/PRIVACY_POLICY.md` | Công khai (HTTP 200) |
| **Phone Screenshots** | Chụp **4–6 ảnh màn hình** từ bản `ScanAIPro-v1.2.57-GooglePlay-Test.apk` (màn hình Scan tự bắt 4 góc, kết quả scan sắc nét, xuất PDF/Word, tab Trợ lý AI, tab Cuộc họp, tab Danh thiếp) | Bạn chụp trực tiếp trên máy test |

---

## 2. Nội dung Trang Cửa Hàng (Store Listing — Copy & Paste)

### A. Tiếng Việt (`vi-VN` — Ngôn ngữ mặc định)
- **Tên ứng dụng (App name — tối đa 30 ký tự)**:
  ```
  ScanAI Pro
  ```
- **Mô tả ngắn (Short description — tối đa 80 ký tự)**:
  ```
  Quét tài liệu sắc nét, tự căn 4 góc, xuất PDF & Word, nhận dạng chữ & trợ lý AI
  ```
- **Mô tả đầy đủ (Full description — tối đa 4000 ký tự)**:
  ```
  ScanAI Pro là ứng dụng quét tài liệu thông minh dành cho học sinh, sinh viên, nhân viên văn phòng và doanh nghiệp. Biến chiếc điện thoại của bạn thành máy scan di động tốc độ cao, tự động căn phẳng 4 góc giấy, làm sạch bóng mờ và xuất file PDF / Word chuyên nghiệp chỉ trong vài giây.

  TÍNH NĂNG NỔI BẬT:

  • Quét tài liệu thông minh & tự căn 4 góc
    - Tự động nhận diện mép giấy, căn phẳng tài liệu bị nghiêng và khử bóng mờ, nếp gấp.
    - Hỗ trợ quét nhiều trang liên tục (chụp thủ công hoặc tự động chụp khi giữ chắc máy), phát hiện trùng trang và cảnh báo ngược chiều giấy.
    - Tùy chọn bộ lọc Nguyên gốc, Màu sắc nét, Đen trắng rõ chữ — giữ nguyên chữ ký tay và dấu mộc đỏ.
    - Hỗ trợ quét hóa đơn, hợp đồng, giáo trình và tài liệu văn phòng.

  • Xuất PDF, Word (.docx), Excel & PowerPoint
    - Lưu PDF chất lượng cao, hỗ trợ chọn lọc trang cần xuất.
    - Chuyển tài liệu sang Word (.docx) giữ bố cục văn bản, bảng biểu và công thức toán học.
    - Chỉnh sửa nhanh nội dung chữ ngay trên trang PDF ngoại tuyến.

  • Trợ lý AI & Công cụ văn phòng tích hợp
    - Hỏi đáp, tóm tắt, dịch song ngữ và kiểm tra chính tả/phép tính trên tài liệu.
    - Ghi âm cuộc họp & tự động tóm tắt nội dung, đầu việc và sơ đồ cấu trúc cuộc họp.
    - Quét danh thiếp và lưu nhanh vào danh bạ điện thoại.
    - Bộ công cụ ghép/tách PDF và soạn nhanh nội dung email chuyên nghiệp.
    - Tải ảnh/PDF nhanh từ các đường dẫn công khai (Google Drive, liên kết tệp trực tiếp).

  • Riêng tư & An toàn dữ liệu
    - Không yêu cầu đăng ký tài khoản.
    - Các tính năng quét tài liệu, căn góc, lọc màu và xuất PDF/Word cơ bản hoạt động trực tiếp trên thiết bị.
    - Dữ liệu chỉ được gửi qua kết nối mã hóa HTTPS khi bạn chủ động sử dụng tính năng phân tích AI, và bạn có thể xóa toàn bộ dữ liệu cục bộ bất cứ lúc nào trong phần Cài đặt.
  ```

### B. Tiếng Anh (`en-US` — Khuyến nghị thêm để tối ưu kiểm duyệt)
- **App name (max 30 chars)**:
  ```
  ScanAI Pro
  ```
- **Short description (max 80 chars)**:
  ```
  Smart document scanner with auto edge detection, PDF & Word export, OCR & AI
  ```
- **Full description (max 4000 chars)**:
  ```
  ScanAI Pro turns your Android phone into a fast, accurate mobile document scanner. Automatically detect document corners, flatten skewed pages, remove shadows, and export crisp PDF or editable Word (.docx) files in seconds.

  KEY FEATURES:
  • Smart Multi-Page Scanning: Automatic 4-corner detection, perspective correction, shadow removal, and continuous batch capture with duplicate-page and orientation alerts.
  • Flexible Export: Save high-resolution PDF (full or selected pages) and export editable Word (.docx) documents preserving layout, tables, and math formulas.
  • Offline PDF Text Edit: Quickly edit text on scanned PDF pages directly on your device.
  • Built-in AI Productivity Tools: Ask questions about documents, check typos and calculations, translate text, summarize meetings with structured outlines, and scan business cards to contacts.
  • Public Link Import: Import images or PDFs directly from public HTTPS links.
  • Privacy-First: No account required. Core scanning and PDF/Word export work on-device. Data is only transmitted over HTTPS when you explicitly invoke AI analysis, and all local data can be cleared anytime in Settings.
  ```

### C. Ghi chú phát hành (Release Notes cho lần đăng đầu tiên)
- **vi-VN**:
  ```
  Phiên bản đầu tiên của ScanAI Pro trên Google Play:
  • Quét tài liệu thông minh tự bắt 4 góc, xóa bóng mờ & ngón tay.
  • Xuất PDF chất lượng cao và chuyển đổi sang Word (.docx).
  • Tích hợp Trợ lý AI, tóm tắt cuộc họp và quét danh thiếp.
  ```
- **en-US**:
  ```
  Initial Google Play release of ScanAI Pro:
  • Smart document scanning with automatic 4-corner detection and perspective correction.
  • High-resolution PDF and editable Word (.docx) export.
  • Integrated AI assistant, meeting summaries, and business card scanner.
  ```

---

## 3. Hướng dẫn điền từng mục Chính sách trên Google Play Console (App Content)

| Mục trong App Content | Chọn / Điền chính xác |
|---|---|
| **Privacy Policy** | Dán: `https://github.com/mrquynh91-cyber/scanai-pro/blob/main/PRIVACY_POLICY.md` |
| **App Access** | Chọn **All functionality in my app is available without any access restrictions** (ứng dụng không yêu cầu đăng nhập tài khoản). |
| **Ads** | Chọn **No, my app does not contain ads**. |
| **Content Rating (IARC)** | Chọn nhóm **Utility, Productivity, Communication, or Other** → Trả lời **No** cho bạo lực, tình dục, cờ bạc, mua bán vật phẩm, chia sẻ vị trí → Nhận mức **3+ / Everyone**. |
| **Target Audience** | Chọn **13–15, 16–17, 18 and over** (hoặc chỉ **18 and over**). **KHÔNG** chọn nhóm trẻ em dưới 13 tuổi để tránh bị áp dụng chính sách *Families Policy*. |
| **News Apps** | Chọn **No**. |
| **COVID-19 / Health / Government Apps / Financial Features** | Chọn **No** (ứng dụng không thuộc các nhóm này). |
| **AI-Generated Content (nếu Play Console hỏi)** | Xác nhận ứng dụng có tính năng AI tạo văn bản/tóm tắt và **đã có nút Báo cáo nội dung AI (Flag)** + thông báo miễn trừ trách nhiệm ngay trong giao diện. |
| **Category (Danh mục)** | **Productivity** (Năng suất) hoặc **Tools** (Công cụ). |

---

## 4. Hướng dẫn khai báo Biểu mẫu An toàn Dữ liệu (Data Safety)

1. **Does your app collect or share any of the required user data types?** → Chọn **Yes**.
2. **Is all of the user data collected by your app encrypted in transit?** → Chọn **Yes** (HTTPS/TLS, `usesCleartextTraffic="false"`).
3. **Do you provide a way for users to request that their data is deleted?** → Chọn **No** ở mục Account Deletion (vì app **không tạo tài khoản**), và chọn **Yes** nếu hỏi về xóa dữ liệu không cần tài khoản (có nút **Xóa dữ liệu máy** trong Cài đặt; dữ liệu AI chỉ xử lý tạm thời).
4. **Chọn các loại dữ liệu (Data Types)**:
   - **Photos and videos → Photos**: *Collected = Yes (Processed ephemerally)*, *Shared = Yes* (gửi qua HTTPS proxy tới dịch vụ AI khi người dùng chủ động bấm phân tích), *Optional = Yes*, *Purpose = App functionality*.
   - **Audio → Voice or sound recordings**: *Collected = Yes (Processed ephemerally)*, *Shared = Yes*, *Optional = Yes*, *Purpose = App functionality*.
   - **Files and docs**: *Collected = Yes (Processed ephemerally)*, *Shared = Yes*, *Optional = Yes*, *Purpose = App functionality*.
   - **App info and performance → Diagnostics** (từ Google Play Services ML Kit): *Collected = Yes*, *Shared = No*, *Optional = No*, *Purpose = App functionality, Analytics*.

---

## 5. Lưu ý quan trọng trước khi bấm "Send for review"

1. **Tài khoản cá nhân mới (tạo sau 11/2023)**: Google Play yêu cầu chạy **Closed Testing (Thử nghiệm kín)** với **ít nhất 12 tester tham gia liên tục trong 14 ngày** trước khi mở nút phát hành công khai (Production). Tài khoản tổ chức (Organization) không bị yêu cầu bước này.
2. **Play App Signing**: Khi tạo app mới trên Play Console, hãy **bật Google Play App Signing** (khuyến nghị mặc định) và tải file `ScanAIPro-v1.2.57-GooglePlay.aab` lên — keystore hiện tại (`scanai-release.jks` trong GitHub Secrets) sẽ đóng vai trò là **Upload Key** cho mọi bản cập nhật sau này.
3. **Chụp màn hình sạch để đăng Store**: Khi chụp 4–6 screenshot từ bản `ScanAIPro-v1.2.57-GooglePlay-Test.apk`, **KHÔNG chụp giấy tờ cá nhân có thông tin thật (CCCD, giấy khám bệnh, số điện thoại/địa chỉ thật)** để tránh vi phạm chính sách dữ liệu cá nhân (PII) trên ảnh cửa hàng — hãy dùng tài liệu mẫu hoặc văn bản công khai.
4. **Không tự động vi phạm thương hiệu bên thứ ba**: Nội dung Store Listing chỉ mô tả **ScanAI Pro** và tính năng AI tích hợp, không đề cập thương hiệu bên thứ ba không liên quan.
