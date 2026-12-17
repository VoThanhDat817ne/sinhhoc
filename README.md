# Noncheck Android (Auto-Build APK trên GitHub Actions)

Ứng dụng Android gốc (Native Java + WebView) đóng gói sẵn workflow GitHub Actions để tự động xuất file **`Noncheck.apk`** miễn phí ngay trên GitHub.

- **Tên app:** Noncheck
- **Logo:** Chữ **N** cách điệu (icon màn hình chính, header, taskbar, HUD nổi)
- **Thanh Taskbar:** Hiển thị Logo N + Noncheck + Tên Dev (đổi trực tiếp trong Cài đặt)
- **Hỗ trợ cả 2 loại API Key (tự nhận diện):**
  - **Google Gemini API Key (`AIza...`)**: Tự động quét danh sách model live từ Google AI Studio và xoay vòng toàn bộ model Gemini miễn phí (`gemini-3.5-flash` / `gemini-3-flash`, `gemini-2.5-flash`, `gemini-2.5-flash-lite`, `gemini-2.0-flash`, `gemini-2.0-flash-lite`, `gemini-2.5-pro`, `gemini-1.5-flash`, `gemma-3-27b-it`...) nếu 1 model chạm giới hạn (429).
  - **OpenRouter API Key (`sk-or-v1-...`)**: Tự động lọc model miễn phí/trả phí mạnh nhất.
- **Tính năng:** Đọc chữ + hình ảnh/sơ đồ, soi Streak, HUD cảm ứng kéo thả — **chỉ gợi ý, đã bỏ hoàn toàn tự động click**.
