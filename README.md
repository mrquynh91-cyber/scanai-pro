# Scan AI — Android Document Scanner & Gemini AI Auditor

Ứng dụng Android **Scan AI** lấy cảm hứng từ tính năng quét tài liệu trên Oppo Find X9, kết hợp **ML Kit Document Scanner** + **Gemini AI (qua Backend mã hóa API Key)** để quét phẳng tài liệu nhàu/nghiêng, kiểm toán dấu chấm/phẩy & phép tính, và xuất ra **PDF, Excel (.xlsx), Word (.docx), PowerPoint (.pptx)**.

## Cấu trúc dự án

- `android/` — Ứng dụng Android Native (Kotlin + Jetpack Compose + ML Kit Document Scanner + trình xuất PDF/XLSX/DOCX/PPTX trực tiếp trên máy).
- `cloudflare-worker/` — **Cloudflare Worker Proxy (`scanai-gemini-proxy`)** giống kiến trúc app **Hiểu Đơn**: giữ `GEMINI_API_KEYS` trong Cloudflare Worker Secrets (mã hóa tuyệt đối, không nằm trong APK), hỗ trợ xoay vòng nhiều key tự động khi 429/503/403/401 và miễn phí 100.000 lượt/ngày.
- `backend/` — Server Node.js + TypeScript dự phòng nếu bạn muốn tự host trên VPS riêng.

## 1. Triển khai Gemini Key trên Cloudflare Workers (Giống app Hiểu Đơn)

Xem hướng dẫn chi tiết tại `cloudflare-worker/README.md`:
- Mở https://dash.cloudflare.com/ → **Workers & Pages → Create Worker** → đặt tên `scanai-gemini-proxy` → dán code trong `cloudflare-worker/src/index.js` → **Deploy**.
- Vào **Settings → Variables and Secrets → + Add**:
  - `GEMINI_API_KEYS` (Secret): dán 1 hoặc nhiều Gemini API Key cách nhau dấu `,`.
  - `APP_CLIENT_TOKEN` (Secret, tùy chọn): mật khẩu chặn gọi ké.
- Trong app Android (⚙ **Cài đặt**): nhập URL Worker (mặc định app đã tương thích sẵn với Worker Cloudflare của Hiểu Đơn `https://hieudon-gemini-proxy.mr-quynh91.workers.dev` để dùng ngay, hoặc đổi sang `https://scanai-gemini-proxy.<ten>.workers.dev`) → bấm **Kiểm tra kết nối Cloudflare (/health)**.

## 2. Chạy ứng dụng Android

File APK debug đã được build sẵn tại:
`android/app/build/outputs/apk/debug/app-debug.apk`

- **Chạy trên máy ảo Android Emulator:** Mặc định app kết nối tới `http://10.0.2.2:3001` (trỏ về `localhost:3001` trên máy tính).
- **Chạy trên điện thoại thật (như Oppo Find X9):** Bấm biểu tượng **Cài đặt (⚙)** góc trên bên phải app → nhập địa chỉ IP LAN hoặc domain HTTPS của Backend (ví dụ `http://192.168.1.x:3001`) và `APP_AUTH_TOKEN`.

## Tính năng chính

1. **Quét phẳng như máy scan thật (ML Kit Document Scanner) & Mở file PDF / Word:** Tự nhận diện 4 góc giấy, duỗi phẳng tài liệu bị nghiêng/nhàu/bong mép, xóa bóng, hoặc mở trực tiếp file `.pdf`, `.docx`, `.txt` có sẵn trên điện thoại.
2. **Bộ lọc chuẩn Oppo Find X9:** `Nguyên gốc`, `Màu`, `Đen trắng`, `Độ xám`, `Tiết kiệm mực` + `Xoay 90°` + quản lý nhiều trang.
3. **Kiểm toán nội dung bằng Gemini AI (`/api/v1/scan-and-analyze`):**
   - Đọc văn bản chính xác từ ảnh scan và chuẩn hóa.
   - Kiểm tra lỗi dấu chấm (`.`), dấu phẩy (`,`), chính tả, định dạng số tiền/ngày tháng.
   - Kiểm tra tự động các phép tính cộng, trừ, nhân, chia, thành tiền, tổng cước, COD trên hóa đơn/chứng từ.
4. **Soi Hợp đồng AI (`/api/v1/contract-review`):**
   - Tóm tắt tên hợp đồng, các bên tham gia và danh sách điều khoản chính.
   - Cảnh báo điều khoản bất lợi theo mức độ `HIGH` / `MEDIUM` / `LOW` (phạt vi phạm, thời hạn thanh toán, chấm dứt đơn phương, bồi thường, bảo mật, pháp lý) kèm trích dẫn gốc và đề xuất câu chữ sửa đổi.
   - Gợi ý danh sách các điểm cần thương lượng trước khi ký.
5. **Dịch tài liệu song ngữ Anh – Việt (`/api/v1/translate-bilingual`):**
   - Hỗ trợ `Tự động (Anh ↔ Việt)`, `Anh → Việt`, `Việt → Anh` giữ nguyên ý, số liệu và thuật ngữ chuyên ngành.
   - Hiển thị đối chiếu từng đoạn (Bản gốc / Bản dịch / Ghi chú thuật ngữ) kèm khung chỉnh sửa toàn văn bản dịch.
6. **Xuất 4 định dạng (PDF, Excel, Word, PowerPoint) theo đúng chế độ đang chọn:**
   - **PDF**: Bản scan A4 sạch hoặc báo cáo Soi Hợp đồng / Dịch Song ngữ / Biên bản cuộc họp.
   - **Excel (.xlsx)**: Bảng số liệu & Kiểm toán AI, Cảnh báo Rủi ro Hợp đồng, Đối chiếu Song ngữ, hoặc Bảng Action Items cuộc họp.
   - **Word (.docx)** & **PowerPoint (.pptx)**: Văn bản chuẩn, Báo cáo Soi Hợp đồng, Tài liệu Song ngữ, hoặc Biên bản & Slide Sơ đồ Cuộc họp.
7. **Ghi âm Cuộc họp AI & Sơ đồ cấu trúc (`/api/v1/meeting-analyze`):**
   - Bật ghi âm trực tiếp (`.m4a`) hoặc chọn file âm thanh có sẵn để Gemini AI nghe và chuyển thành văn bản (`transcript`).
   - Tự động vẽ **Sơ đồ cấu trúc cuộc họp** theo nhánh chủ đề trực quan, tổng hợp Quyết định chính và Danh sách đầu việc (người phụ trách + hạn chót).
8. **Quét Danh thiếp → 1 chạm Lưu Danh bạ (`/api/v1/business-card`):**
   - Chụp danh thiếp đối tác, AI tự tách Họ tên, Chức vụ, Công ty, SĐT, Email, Website, Địa chỉ → bấm 1 chạm lưu thẳng vào Danh bạ điện thoại.
9. **Công cụ PDF & 1 chạm viết Email (`/api/v1/draft-email`):**
   - **Công cụ PDF chạy offline:** Ghép nhiều file PDF, Tách trang theo khoảng (vd `1-3, 5`), Nén nhẹ file PDF gửi Zalo/Email kèm hiển thị dung lượng trước/sau.
   - **1 chạm viết Email AI:** Tự động lấy nội dung từ tài liệu vừa scan / hợp đồng / biên bản cuộc họp để soạn email `Báo cáo Sếp`, `Gửi Khách hàng`, hoặc `Gửi Nội bộ Team` và mở thẳng Gmail/Outlook.
