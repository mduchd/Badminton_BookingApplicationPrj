# Badminton-Booking-Application (SmashCourt)

Hệ thống đặt sân cầu lông: frontend React (Vite) và backend Spring Boot cung cấp REST API (JSON), dùng PostgreSQL và tích hợp payOS, Google, Firebase, Cloudinary, DeepSeek.
## Bản SOA dùng để nghiệm thu

Đọc [hướng dẫn SOA, hợp đồng REST và kiểm thử](docs/SOA.md). Ba tiến trình Spring Boot chạy từ một JAR. Đặt sân (8182) hỏi Sân (8181) về lịch và giá, rồi gọi Thanh toán (8183) để ghi nhận hoặc tra cứu kết quả. React chạy trên cổng 5180. Chế độ này dùng PostgreSQL và mô phỏng thanh toán.

Các cách chạy một tiến trình bên dưới vẫn dùng được để phát triển, nhưng không khởi động bộ ba dịch vụ.

## Chạy từ mã nguồn

Yêu cầu: JDK 21, Node.js 24, Docker (chỉ cần cho cách 2).

### Cách 1: chạy nhanh bằng H2 trong bộ nhớ (không cần Docker)

Có sẵn dữ liệu mẫu 90 cụm sân và 4 tài khoản mẫu. Dữ liệu mất khi tắt backend.

```powershell
cd backend
./mvnw spring-boot:run "-Dspring-boot.run.profiles=h2,demo" "-Dspring-boot.run.arguments=--payment.mock-enabled=true --ai.enabled=false"
```

```powershell
cd frontend
npm ci
npm run dev
```

Mở http://localhost:5173. Tài liệu API: http://localhost:8080/swagger-ui.html.

| Vai trò | Email | Mật khẩu |
|---|---|---|
| Quản trị (`SYSTEM_ADMIN`) | `admin@smashcourt.vn` | `123456` |
| Chủ sân (`COURT_OWNER`) | `owner@smashcourt.vn` | `123456` |
| Khách (`CUSTOMER`) | `customer@smashcourt.vn` | `123456` |

Các tài khoản này chỉ tồn tại ở profile `h2,demo`.

Với `payment.mock-enabled=true`, đơn có thể được xác nhận mà không cần payOS, bằng hai lệnh gọi API với JWT của khách (lấy từ `POST /api/v1/auth/login`). Cờ này không có tác dụng khi chạy profile `prod`.

1. `POST /api/bookings/{id}/checkout` với body `{"paymentMethod":"MOCK"}`
2. `POST /api/payments/mock-success` với body `{"bookingId": <id>}`

Giao diện web chỉ có luồng payOS, nên phần đặt sân tới bước thanh toán cần khoá payOS thật hoặc hai lệnh trên.

### Cách 2: chạy với PostgreSQL

```powershell
Copy-Item .env.example .env
docker compose up -d postgres
cd backend
./mvnw spring-boot:run
```

Flyway tự tạo schema (V1 đến V21). PostgreSQL không có tài khoản mẫu: đăng ký tài khoản qua màn hình đăng ký, rồi dùng quản trị viên đổi vai trò.
Biến môi trường được mô tả trong `.env.example`. Thanh toán payOS thật cần `PAYOS_CLIENT_ID`, `PAYOS_API_KEY`, `PAYOS_CHECKSUM_KEY` và một địa chỉ công khai để payOS gọi webhook `POST /api/webhooks/payos`.

### Kiểm thử

```powershell
cd backend
./mvnw test
```

`BadmintonBookingBackendApplicationTests.contextLoads` cần PostgreSQL chạy ở `localhost:5432` (xem Cách 2). Các test Postgres khác chỉ chạy khi đặt `RUN_POSTGRES_TESTS=true`. Quy trình CI đầy đủ, gồm cả kiểm thử e2e Playwright cho luồng đặt sân và thanh toán, nằm ở `.github/workflows/verify.yml`.

## Hợp đồng API

Mô tả đầy đủ từng API (tham số, kiểu dữ liệu, mã phản hồi) có ở Swagger UI (`/swagger-ui.html`) và OpenAPI JSON (`/v3/api-docs`). Production tắt mặc định, bật bằng `SWAGGER_ENABLED=true`.

Mọi phản hồi JSON dùng chung một dạng:

```json
{ "success": true, "message": "Success", "data": { }, "timestamp": "2026-12-12T04:00:00Z" }
```

Khi lỗi, `success=false`, `data=null` (riêng lỗi kiểm tra dữ liệu, `data` là bản đồ `tên trường -> thông báo`).

| HTTP | Khi nào | Client nên làm |
|---|---|---|
| 400 | Dữ liệu sai, vi phạm quy tắc nghiệp vụ (đơn hết hạn, chuyển trạng thái sai, payOS từ chối yêu cầu) | Sửa dữ liệu, không gửi lại nguyên văn |
| 401 | Thiếu hoặc sai JWT | Đăng nhập lại |
| 403 | Đúng người dùng nhưng vai trò không đủ quyền | Không thử lại |
| 404 | Không có tài nguyên, hoặc tài nguyên của người khác | |
| 409 | Khung giờ đã bị đặt hoặc khoá bảo trì | Chọn khung giờ khác |
| 429 | Vượt giới hạn tần suất (AI, quên mật khẩu) | Chờ rồi gửi lại |
| 503 | Dịch vụ bên ngoài (payOS) tạm thời không phản hồi, kèm header `Retry-After` | Gửi lại sau; giữ chỗ vẫn còn đến hết thời hạn |
| 500 | Lỗi không lường trước | Báo kèm `X-Request-ID` |

Tạo đơn `POST /api/bookings` hỗ trợ header `Idempotency-Key`: gửi lại cùng khoá trả về đúng đơn đã tạo thay vì tạo đơn thứ hai.

## Trạng thái đơn đặt sân

```
HELD ──► PENDING_PAYMENT ──► CONFIRMED ──► COMPLETED
  │             │                │
  │             │                └──► CANCELLED
  ├─────────────┴──► CANCELLED
  └─────────────┴──► EXPIRED     (hết thời gian giữ chỗ, quét mỗi 30 giây)
```

| Từ | Sang | Do ai |
|---|---|---|
| `HELD` | `PENDING_PAYMENT` | Khách mở phiên thanh toán |
| `HELD`, `PENDING_PAYMENT` | `CONFIRMED` | Webhook payOS đã xác thực chữ ký và số tiền (hoặc thanh toán giả lập ở môi trường thử) |
| `HELD`, `PENDING_PAYMENT` | `EXPIRED` | Bộ quét hết hạn giữ chỗ |
| `HELD`, `PENDING_PAYMENT`, `CONFIRMED` | `CANCELLED` | Khách hủy, hoặc chủ sân |
| `CONFIRMED` | `COMPLETED` | Chủ sân |

`COMPLETED`, `CANCELLED`, `EXPIRED` là trạng thái cuối. Mọi bước chuyển đi qua `Booking.transitionTo`, kiểm theo bảng trong `BookingStatus`; chuyển sai bước trả HTTP 400 và không đổi dữ liệu.
Chủ sân không thể tự xác nhận đơn: `CONFIRMED` chỉ đến từ thanh toán.

## Gọi dịch vụ ngoài và xử lý lỗi

| Dịch vụ | Thời gian chờ | Khi lỗi |
|---|---|---|
| payOS (tạo link) | kết nối 10 giây, phản hồi 15 giây | Thử lại tối đa 3 lần, cách nhau 0,4 giây rồi 0,8 giây, chỉ với lỗi kết nối, hết thời gian chờ, HTTP 5xx và 429. Lỗi payOS từ chối yêu cầu không thử lại. Hết lần thử trả 503, giao dịch được hoàn tác nên đơn vẫn ở `HELD` |
| payOS (webhook gửi tới) | | Kiểm chữ ký HMAC-SHA256 và số tiền, bảng `payment_webhook_events` chống xử lý trùng. Webhook tới muộn sau khi đơn hết hạn được ghi `MANUAL_REFUND_REQUIRED` |
| DeepSeek | 12 giây | HTTP 503, người dùng dùng bộ lọc thường |
| Google Calendar, Firebase | 5 giây kết nối, 10 giây phản hồi | `BookingIntegrationWorker` thử lại sau 60 giây, token hết hạn bị xoá |
| Cloudinary | 15 giây kết nối, 30 giây phản hồi | Lưu ảnh vào ổ đĩa server |

## Nhật ký và theo dõi một yêu cầu

Mỗi request nhận một mã `X-Request-ID` (lấy từ client nếu hợp lệ, ngược lại sinh mới). Mã này nằm trong header phản hồi và trong mọi dòng log của request đó (`INFO [mã-yêu-cầu] ...`), kể cả log gọi payOS và log lỗi, nên có thể lần theo một thanh toán từ lúc khách bấm tới lúc payOS phản hồi bằng `grep`.
Cuối mỗi request có một dòng `HTTP <method> <path> -> <status> (<ms> ms) requestId=...`. Query string không được ghi.
Webhook payOS được liên kết với đơn qua `orderCode` (cột `provider_order_code` của bảng `payments`, `order_code` của `payment_webhook_events`).

## Database schema

Sau migration V21, schema `public` có 20 bảng: 19 bảng ứng dụng và
`flyway_schema_history`. V21 loại bỏ `booking_calendar_links` và
`alobooking_schedule_slots`, hai bảng không được các luồng hiện tại sử dụng.
Google Calendar tiếp tục dùng `user_calendar_connections`, `calendar_consents`
và `booking_deliveries`; hồ sơ danh mục AloBooking vẫn được giữ nguyên.

Áp dụng V21 qua Flyway khi triển khai cùng mã mới. Giữ nguyên các migration cũ
để database đã triển khai có thể nâng cấp mà không lỗi checksum.

## Danh mục sân AloBooking

Khi backend khởi động với PostgreSQL và Flyway, migration V8 tự nhập 90 cụm sân từ `backend/src/main/resources/data/badminton_venues.json`. Mở tab **Cụm sân** trong trang **Khám phá** để xem danh mục.

Migration bỏ qua cụm sân đã có cùng mã nhập hoặc cùng tên và địa chỉ. Dữ liệu này dùng để tra cứu. Chủ sân cần cấu hình sân con và lịch thật để nhận đặt trực tuyến.

Migration V9 bổ sung bảng `alobooking_public_facility_profiles` cho các cụm sân nhập ở V8. Bảng lưu mã sân, số sân được công bố và thông tin liên hệ từ bản danh mục. Các liên kết đặt sân đối chiếu được theo mã có kèm địa chỉ bài viết chính thức của AloBooking. Số sân công bố chỉ dùng để tra cứu và không tạo sân con có thể đặt trực tuyến.
