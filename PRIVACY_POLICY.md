# Chính sách Quyền riêng tư / Privacy Policy — ScanAI Pro

**Cập nhật lần cuối / Last updated:** 24/12/2026

ScanAI Pro tôn trọng quyền riêng tư của người dùng. Tài liệu này giải thích rõ những dữ liệu nào được xử lý, cách xử lý và quyền kiểm soát của bạn khi sử dụng ứng dụng ScanAI Pro.

---

## 1. Dữ liệu được xử lý cục bộ trên thiết bị (On-device)
- **Quét tài liệu, căn 4 góc, làm phẳng, xóa bóng, xóa ngón tay, xuất PDF/Word ảnh, sửa PDF cục bộ**: Toàn bộ quá trình này được xử lý trực tiếp trên điện thoại của bạn (bao gồm Google ML Kit on-device) và không tự động tải lên máy chủ ngoài.
- Ảnh scan tạm và lịch sử trò chuyện lưu trong bộ nhớ ứng dụng của thiết bị. Bạn có thể xóa sạch bất cứ lúc nào tại **Cài đặt → Xóa toàn bộ dữ liệu trên máy**.

## 2. Dữ liệu chỉ gửi đi khi bạn chủ động bấm tính năng AI
Khi bạn chủ động sử dụng các tính năng có kết nối AI (**Chuyển Word nhanh AI**, **Kiểm lỗi / Soi hợp đồng**, **Dịch song ngữ**, **Hỏi đáp AI**, **Biên bản cuộc họp AI**, **Quét danh thiếp AI**):
- Nội dung bạn chọn (ảnh tài liệu, văn bản trích xuất, hoặc đoạn ghi âm cuộc họp) được truyền qua kết nối mã hóa **HTTPS/TLS** tới cổng trung gian Cloudflare Worker và **Google Gemini API** để tạo kết quả trả về cho bạn.
- ScanAI Pro **không bán**, **không chia sẻ cho bên quảng cáo**, và **không lưu trữ lâu dài** tài liệu hay tệp ghi âm của bạn trên máy chủ ứng dụng.

## 3. Quyền truy cập thiết bị
- **Camera (`CAMERA`)**: Chỉ dùng khi bạn mở máy ảnh để quét tài liệu hoặc danh thiếp.
- **Micro (`RECORD_AUDIO`)**: Chỉ dùng khi bạn chủ động bấm ghi âm cuộc họp hoặc nhập giọng nói trong khung chat AI.
- **Internet (`INTERNET`)**: Chỉ dùng cho các tính năng AI trực tuyến và nhập tệp từ đường dẫn công khai bạn cung cấp.

## 4. Nội dung do AI tạo ra & Miễn trừ trách nhiệm
- Các kết quả phân tích hợp đồng, kiểm tra phép tính, dịch thuật, tóm tắt cuộc họp và trả lời AI chỉ mang tính **tham khảo**, không thay thế tư vấn pháp lý, kế toán hay chuyên môn.
- Bạn có thể nhấn biểu tượng **Báo cáo (Flag)** ngay trên câu trả lời AI để phản hồi nếu gặp nội dung sai lệch hoặc không phù hợp.

## 5. Xóa dữ liệu & Liên hệ
- Bạn có thể xóa toàn bộ dữ liệu cục bộ ngay trong ứng dụng tại **Cài đặt → Quyền riêng tư & Dữ liệu → Xóa toàn bộ dữ liệu trên máy**, hoặc gỡ cài đặt ứng dụng.
- Mọi câu hỏi về quyền riêng tư vui lòng liên hệ qua trang hỗ trợ dự án: https://github.com/mrquynh91-cyber/scanai-pro/issues

---

## English Summary (for Google Play Review)
- **Local Processing**: Document scanning, edge detection, perspective correction, finger/shadow removal, PDF/Image-Word export, and offline Smart PDF editing run locally on-device.
- **Optional AI Processing**: Only when the user explicitly taps an AI action (Fast Word OCR, Contract Review, Translation, AI Chat, Meeting Summary, Business Card extraction), the selected document image, text, or audio recording is transmitted over HTTPS/TLS via our Cloudflare Worker proxy to Google Gemini API solely to generate the requested output. ScanAI Pro does not sell user data, does not use data for advertising, and does not retain uploaded documents on its own servers.
- **Permissions**: `CAMERA` (document/card scanning), `RECORD_AUDIO` (user-initiated meeting recording / voice dictation), `INTERNET` (AI requests & public link import).
- **User Control & AI Safety**: Users can flag/report AI outputs directly in the app and delete all local cached scans and chat history anytime under **Settings → Privacy & Data**.
