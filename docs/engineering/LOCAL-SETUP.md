# Chạy local và nhập API key

M10a chuẩn bị một stack local độc lập: FE, Gateway/BFF, Keycloak, năm domain service, PostgreSQL/pgvector, Redis, Kafka, kho audio S3 riêng tư và Mailpit. Cần Docker Desktop đang chạy và Python3. Hai repo `BandUp_AI_BE` và `BandUp_AI_FE` phải nằm cạnh nhau; mã BE vẫn import bằng Maven vào IntelliJ/JDK21 được. Launcher chạy các dependency và service trong Docker, không cần tự cấu hình từng Java process.

## Lần đầu

Từ thư mục `BandUp_AI_BE`:

```sh
./scripts/run-local.sh
```

`init-local.py` tạo `.env` còn thiếu với quyền0600, sinh mật khẩu/client secret nội bộ và tên Compose project riêng, để trống hai API key. File có sẵn được giữ nguyên mà không mở/ghi đè. `.env` bị Git và Docker build context bỏ qua. Không sao chép cả `.env.example` đè lên `.env` đã dùng; đổi mật khẩu sau khi DB được tạo sẽ không đổi mật khẩu bên trong volume.

- App: http://localhost:3000
- Keycloak: http://localhost:8081
- Hộp thư local để nhận link xác nhận email/reset: http://localhost:8025

Cổng3000/8080/8081/8025 cần trống. Đăng ký từ màn hình đăng nhập của app, mở Mailpit lấy thư xác nhận. Mailpit chỉ là hộp thư thử trên máy, không gửi thư thật ra Internet. Không có tài khoản learner/mật khẩu cố định trong source.

## Khi muốn bật AI thật

Tự mở `.env` ở thư mục gốc BE bằng editor trên máy, điền giá trị sau dấu `=`:

```dotenv
OPENAI_API_KEY=
DEEPGRAM_API_KEY=
```

Không gửi key vào chat, không thêm `VITE_` hoặc đưa key vào FE, không chạy lệnh in file lên terminal. Sau khi lưu, chạy lại `./scripts/run-local.sh`; Compose tạo lại service có cấu hình thay đổi. Chạy `restart` đơn thuần không nạp biến mới. File này dùng biến môi trường cho container; Spring/IntelliJ không tự đọc dotenv.

Mặc định personal-local đã có `AI_PROVIDER=auto`, `SPEECH_PROVIDER=auto`, `AI_PAID_CALLS_ENABLED=true`. Khi key trống, chức năng tương ứng báo chưa cấu hình; khi nhập key, các yêu cầu rõ ràng của người dùng mới gọi provider có tính phí. Không có lời gọi thử/paid test tự động. Chỉ điền Deepgram thì thu âm/lưu/phát/chép lời dùng được; OpenAI phục vụ phản hồi hội thoại/ngôn ngữ. Không cần key trong FE.

Model text mặc định `gpt-5.4-mini-2026-03-17`, embedding `text-embedding-3-small`, STT `nova-3`; quyền truy cập model/tài khoản/quota của provider vẫn phải hợp lệ. Xem [OpenAI model](https://developers.openai.com/api/docs/models/gpt-5.4-mini) và [Deepgram recorded API](https://developers.deepgram.com/reference/speech-to-text/listen-pre-recorded).

Policy mới chỉ bootstrap trên local rõ ràng với origin loopback/profilelocal: global100 request/ngày, DEFAULT30 request/ngày, concurrency2/1; audio900 giây/người/ngày và7200 giây toàn stack/ngày. Đơn vị audio và token tách riêng. Policy đã review không bị ghi đè. Chưa có rate card được duyệt thì chi phí USD ghi `Unknown`; không bịa giá. Timeout có thể đã tính phí, không tự gửi lại; operator đối soát bằng chứng rồi quyết định tiếp.

## Speaking

Vào Speaking Studio → nhập chủ đề riêng và chọn mục tiêu ngôn ngữ → bắt đầu session → đồng ý lưu/xử lý audio → Record/Stop → nghe lại → Save recording privately → Transcribe → sửa từ chưa chắc chắn → Confirm → hỏi follow-up hoặc kết thúc và yêu cầu review. Có thể tải lại để mở session/recording đã lưu và xóa audio cùng transcript/feedback liên quan.

Chrome trên localhost/HTTPS được kiểm thử; browser cần MediaRecorder, AudioContext và quyền micro. Audio được chuyển sang WAV PCM16 mono16k,1–180s. Đây là từng đoạn thu âm rồi gửi HTTP, chưa có realtime WebSocket. Transcript gốc và bản sửa được giữ riêng. Confidence/WPM thô chỉ mô tả nhận dạng, không phải độ chuẩn phát âm, fluency grade hay IELTS band.

Thu âm/STT dùng chủ đề riêng nên không bắt buộc có bài Writing. Phản hồi ngôn ngữ vẫn cần corpus phù hợp đã được người thật kiểm tra quyền và nội dung; stack mới chưa tự xuất bản tài liệu. `RAG_NO_CONTEXT` là trạng thái thật khi chưa có nguồn đủ điều kiện. Nhập key không thay thế phê duyệt corpus, calibration điểm, retention/provider privacy, staging/TLS hoặc các phần M10b–e chưa triển khai. Bài luyện text hiện có được giữ lại.

## Dừng và bảo toàn dữ liệu

Dùng cùng ba file Compose để `stop`/`up` với chính `.env` và project hiện tại. Không dùng `down --volumes`, không đổi tên project để chữa lỗi đăng nhập DB. Audio ở named volume `media-data`; backup6 DB của M9 không chứa các byte audio này. S3 backup/restore, retention/provider terms và staging cần quy trình riêng trước khi thu giọng nói production. Signed URL hết hạn sau300s; Refresh saved voice state để lấy link mới.

Chỉ agent/CI chạy các harness `local-check.py --frontend --operations --speaking` và `local-ready-check.py`: chúng dùng fixtures tổng hợp, key trống hoặc provider fake công khai, project ngẫu nhiên và không đọc `.env` của bạn.
