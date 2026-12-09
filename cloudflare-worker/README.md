# Cloudflare Worker Proxy Bảo Mật cho Scan AI (Chuẩn Hardened Lịch Việt + Hiểu Đơn)

Worker này tích hợp đầy đủ **6 lớp bảo mật** giống app **Lịch Việt** & xoay vòng Key giống **Hiểu Đơn** (miễn phí 100.000 lượt/ngày):

1. **SQLite Durable Object (`UsExit`) ghim vùng Tây Mỹ (`wnam` — California, USA):**
   - **Rate Limiter nguyên tử (chống spam cháy quota):** giới hạn **15 lượt/phút** và **80 lượt/ngày** theo IP (hoặc **200 lượt/ngày** khi có `APP_CLIENT_TOKEN`).
   - **Luôn đi ra Google Gemini qua IP Tây Mỹ:** không bao giờ bị lỗi chặn vùng HKG từ Việt Nam.
2. **Whitelist Model & Endpoint chặt chẽ:** chỉ cho phép các model flash miễn phí/nhanh (`gemini-2.5-flash`, `gemini-2.5-flash-lite`, `gemini-2.0-flash`, `gemini-flash-latest`, `gemini-flash-lite-latest`), chặn lạm dụng model trả phí.
3. **Khóa Origin/CORS & Security Headers:** chặn trang web bên thứ 3 gọi ké proxy; gắn `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`, `Cache-Control: no-store`, xóa `Set-Cookie`.
4. **Xoay vòng nhiều API Key trong Cloudflare Secrets (`GEMINI_API_KEYS`):** không lưu key trong APK, tự failover khi `429 / 503 / 403 / 401`.
5. **Tùy chọn khóa riêng tư (`APP_CLIENT_TOKEN`):** xác thực bằng Web Crypto `SHA-256` timing-safe compare.
6. **Hardened `/health` & App Android:** `/health` không tiết lộ số lượng key cụ thể; app Android tắt `allowBackup`, tắt `usesCleartextTraffic` (bắt buộc HTTPS), ẩn ký tự token/key trên màn hình và bật R8/ProGuard obfuscation khi build release.

## Triển khai bằng Wrangler CLI (Khuyên dùng để kích hoạt SQLite Durable Object `UsExit`)

```powershell
cd C:\Users\Admin\.gemini\antigravity\scratch\ScanAI\cloudflare-worker
npx.cmd wrangler login
npx.cmd wrangler deploy
npx.cmd wrangler secret put GEMINI_API_KEYS
# (Tùy chọn) Đặt mã bảo vệ riêng:
npx.cmd wrangler secret put APP_CLIENT_TOKEN
```

Sau khi deploy xong, dán link `https://scanai-gemini-proxy.<ten-cua-ban>.workers.dev` vào mục **Cài đặt (⚙)** trong app Android và bấm **Kiểm tra kết nối Cloudflare (/health)** để xác nhận `Exit: US` và `Chống spam Rate Limit`.
