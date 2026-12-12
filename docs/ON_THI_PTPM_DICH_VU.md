# Ôn thi: Phát triển phần mềm dịch vụ (dự án SmashCourt)

## 0. Câu mở đầu nên nói

Bản SOA của SmashCourt có ba tiến trình cung cấp dịch vụ nghiệp vụ qua REST. Cùng một JAR được khởi động ba lần với ba vai trò riêng. Dịch vụ Đặt sân điều phối yêu cầu từ React, duy trì trạng thái đơn và kiểm soát giữ chỗ.

```text
React 5180 → Đặt sân 8182 ──→ Sân 8181 (kiểm tra lịch và tính giá)
                          └─→ Thanh toán 8183 (ghi và tra cứu biên nhận)
```

[Xem hợp đồng, dữ liệu và quy trình chạy thử](SOA.md). Khi demo hãy chọn đúng cổng 5180. Các tích hợp payOS và AI bên dưới mô tả khả năng của hệ thống khi có cấu hình riêng. Bản SOA local dùng thanh toán mô phỏng và tắt gọi mô hình AI.

## 1. Dịch vụ bên ngoài

| Dịch vụ | Class gọi | Cách gọi | Dùng để | Khi lỗi / chưa cấu hình |
|---|---|---|---|---|
| **payOS** | `PayOsHelper` | REST `POST api-merchant.payos.vn/v2/payment-requests`, header `x-client-id`, `x-api-key`, chữ ký HMAC-SHA256 | Tạo link và mã QR thanh toán | Báo lỗi, không tạo phiên thanh toán |
| **payOS webhook** (chiều ngược) | `PaymentController` → `PaymentService` | payOS gọi `POST /api/webhooks/payos` | Báo đã nhận tiền | Kiểm chữ ký, số tiền, chống xử lý trùng |
| **DeepSeek** (LLM) | `LlmClient` | REST `POST /chat/completions`, Bearer API key | Chuyển câu tiếng Việt thành tiêu chí JSON | HTTP 503, người dùng dùng bộ lọc thường |
| **Google Identity** | `GoogleTokenVerifier` (frontend: `GoogleSignInButton`) | Frontend lấy ID token; backend kiểm bằng khoá công khai (JWKS) của Google | Đăng nhập Google | Từ chối đăng nhập |
| **Google Calendar** | `GoogleCalendarClient` | OAuth 2.0 + REST Calendar v3 (`PUT`/`POST`/`DELETE` sự kiện) | Đồng bộ lịch đặt sân | Thử lại ở lượt sau |
| **Firebase Cloud Messaging** | `FirebasePushClient` (frontend: `pushClient.ts`) | Firebase Admin SDK | Thông báo đẩy | Thử lại; token hết hạn thì xoá |
| **Cloudinary** | `CloudinaryUploadService` | REST upload ảnh | Lưu ảnh sân | **Fallback** lưu vào ổ đĩa server |
| **SMTP** | `PasswordResetMailListener` | `JavaMailSender` | Gửi email đặt lại mật khẩu | Ghi log cảnh báo |
| **Bản đồ** | Frontend (Leaflet), `AddressNormalizerService` | Tải tile bản đồ; backend chỉ **tạo URL** Google Maps | Hiển thị, chỉ đường | — |

Lưu ý:
- Link "Thêm vào Google Calendar" (`GoogleCalendarHelper`) chỉ **ghép chuỗi URL**, không gọi API. Khác với `GoogleCalendarClient` (gọi API thật).
- Dữ liệu **AloBooking** được **import vào database** bằng migration Flyway, không phải gọi dịch vụ lúc chạy.

## 2. Dịch vụ backend cung cấp (REST API)

| Nhóm | Đường dẫn chính | Controller | Quyền |
|---|---|---|---|
| Xác thực | `/api/v1/auth/register, login, login/phone, google, me, forgot-password, reset-password` | `AuthController`, `PasswordResetController` | Công khai |
| Hồ sơ, tích hợp | `/api/v1/account/profile, push, calendar, integrations` | `ProfileController`, `AccountIntegrationController` | Đã đăng nhập |
| Tra cứu sân | `GET /api/facilities`, `/page`, `/{id}`, `/{id}/courts`, `/{id}/price-rules` | `PublicFacilityController` | Công khai |
| Sân yêu thích | `/api/facilities/favorites` | `FacilityFavoritesController` | Đã đăng nhập |
| Lịch trống | `GET /api/courts/{id}/availability`, `POST /api/courts/check-availability` | `AvailabilityController` | Công khai |
| Đặt sân | `POST /api/bookings`, `GET /me`, `GET /{id}`, `POST /{id}/cancel` | `BookingController` | Đã đăng nhập |
| Thanh toán | `POST /api/bookings/{id}/checkout`, `/api/payments/...`, `/api/webhooks/payos` | `PaymentController` | Đăng nhập; webhook công khai |
| AI | `POST /api/v1/ai/search`, `GET /quota` | `AiSearchController` | Công khai, có giới hạn tần suất |
| Chủ sân | `/api/owner/...` (cụm sân, sân con, giá, bảo trì, đơn, thống kê, ảnh) | `OwnerCourtController` | `COURT_OWNER`, `SYSTEM_ADMIN` |
| Quản trị | `/api/v1/admin/...` (duyệt sân, người dùng, giao dịch, cấu hình) | `AdminController` | `SYSTEM_ADMIN` |
| Thời gian thực | `/ws` (STOMP/SockJS), topic `/topic/courts/{id}/slots`, `/topic/facilities/{id}/slots` | `WebSocketConfig` | Công khai |

Tài liệu API: Swagger UI tại `/swagger-ui.html` (production tắt mặc định, bật bằng `SWAGGER_ENABLED=true`).

## 3. Dịch vụ nội bộ: ai gọi ai

Bảng liệt kê các lớp Java. Trong bản SOA, `AvailabilityPort` được triển khai bởi `RemoteCourt` kết nối 8181 và `PaymentService` dùng `RemoteSettlement` kết nối 8183. Các lời gọi còn lại trong cùng tiến trình là lời gọi Java.

| Service | Gọi tới | Được gọi bởi |
|---|---|---|
| `SystemSettingService` (bảo trì, thời gian giữ chỗ, % hoa hồng) | chỉ Repository | `AvailabilityService`, `BookingService`, `PaymentService`, `AdminService` |
| `AvailabilityService` (lịch trống, tính giá) | `SystemSettingService` | `AvailabilityController`, `BookingService`, `AiSearchOrchestratorService` |
| `BookingIdempotencyService` (chống đặt trùng khi gửi lại) | `BookingService` | `BookingController` |
| `BookingService` (giữ chỗ, huỷ) | `AvailabilityService`, `SystemSettingService`, `SlotEventPublisher`, `GoogleCalendarHelper` | `BookingController`, `BookingIdempotencyService` |
| `PaymentService` | `PayOsHelper`, `SystemSettingService`, phát `BookingPaymentConfirmedEvent` | `PaymentController` |
| `SlotEventPublisher` (đẩy WebSocket) | `SimpMessagingTemplate` | `BookingService`, `BookingPaymentEventListener`, `BookingExpirationScheduler` |
| `FacilityQueryService` (tra cứu sân) | `AddressNormalizerService` | `PublicFacilityController`, `OwnerCourtManagementService` |
| `OwnerCourtManagementService` | `FacilityQueryService`, `AddressNormalizerService`, `OwnerAuthorizationService`, `MessengerUrl` | `OwnerCourtController` |
| `CloudinaryUploadService` | Cloudinary | `OwnerCourtController` |
| `AdminService` | `SystemSettingService` | `AdminController` |
| `AiSearchOrchestratorService` | `AiRateLimiterService`, `LlmClient`, `AvailabilityService` | `AiSearchController` |
| `AuthService` | `JwtTokenProvider`, `PasswordEncoder` | `AuthController` |
| `PasswordResetService` | phát sự kiện `PasswordResetMail` → `PasswordResetMailListener` | `PasswordResetController` |
| `AccountIntegrationService` | `GoogleCalendarClient`, `FirebasePushClient`, `IntegrationSecretBox`, `CurrentUserService` | `AccountIntegrationController` |
| `BookingIntegrationWorker` (chạy nền) | `GoogleCalendarClient`, `FirebasePushClient`, `IntegrationSecretBox` | Bộ lập lịch |

`SystemSettingService` và `AvailabilityService` là hai dịch vụ **được dùng lại** nhiều nhất.

## 4. Bốn kiểu giao tiếp

| Kiểu | Ví dụ trong dự án |
|---|---|
| **Đồng bộ** (request/response) | REST từ frontend; gọi payOS, DeepSeek; service gọi service |
| **Sự kiện nội bộ** (publish/subscribe) | `PaymentService` → `BookingPaymentEventListener` (đồng bộ, WebSocket gửi sau commit); `PasswordResetService` → `PasswordResetMailListener` (`@Async`, sau commit) |
| **Callback** (bên ngoài gọi vào) | Webhook payOS; OAuth callback `/api/v1/auth/calendar/callback` |
| **Tác vụ định kỳ** | `BookingExpirationScheduler` (30 giây, nhả slot hết hạn); `BookingIntegrationWorker` (60 giây, gửi push/lịch); dọn bộ đếm rate limit AI (60 giây) |

## 5. Các luồng chính

### Đăng nhập
1. `AuthController` → `AuthService` → kiểm mật khẩu (BCrypt) → `JwtTokenProvider` cấp token.
2. Đăng nhập Google: `GoogleTokenVerifier.verify()` trước, rồi mới tới `AuthService`.
3. Request sau gửi `Authorization: Bearer <token>`; `JwtAuthenticationFilter` kiểm token, trạng thái tài khoản, `tokenVersion`, vai trò.

### Đặt sân và thanh toán trong bản SOA

1. Khách xem lịch qua API Đặt sân. Đặt sân gọi Sân để lấy các khung giờ và giá.
2. Khi khách bấm giữ chỗ, Đặt sân kiểm tra lại qua REST, sau đó lưu đơn và lịch chiếm dụng trong một giao dịch.
3. Checkout lưu mã giao dịch. Thanh toán ghi tối đa một biên nhận cho mỗi đơn.
4. Khi thử phản hồi chậm, Thanh toán lưu kết quả rồi chờ 6 giây. Đặt sân chỉ chờ 2 giây và giữ trạng thái chờ. Lần tra cứu sau hoặc tác vụ nền sẽ xác nhận đơn.
5. Khi hủy, Đặt sân kiểm tra và đóng phiên qua API Thanh toán trước khi trả sân. Nếu đã nhận tiền, yêu cầu hủy bị từ chối.

### Luồng payOS của bản một tiến trình
1. `POST /api/bookings` (kèm `Idempotency-Key`) → `BookingController` → `BookingIdempotencyService` → `BookingService`.
2. `BookingService` hỏi `SystemSettingService` (bảo trì?) → `AvailabilityService` (còn trống, giá bao nhiêu).
3. Lưu booking `HELD` + `court_occupancies` loại `HOLD` → `SlotEventPublisher` phát `HELD`.
4. `POST /api/bookings/{id}/checkout` → `PaymentService` → `PayOsHelper` gọi payOS → trả link/QR; booking thành `PENDING_PAYMENT`.
5. Người dùng trả tiền → payOS gọi `/api/webhooks/payos`.
6. `PaymentService` kiểm chữ ký HMAC, số tiền, trùng sự kiện → payment `SUCCESS`, booking `CONFIRMED`, occupancy `BOOKING`, ghi hoa hồng.
7. Phát `BookingPaymentConfirmedEvent` → WebSocket `CONFIRMED`.
8. `BookingIntegrationWorker` quét sau đó → gửi push (Firebase) và tạo sự kiện lịch (Google Calendar).
9. Không trả tiền kịp → `BookingExpirationScheduler` chuyển `EXPIRED`, nhả slot. Nếu tiền về sau khi hết hạn → ghi `MANUAL_REFUND_REQUIRED`.

### Tìm sân bằng AI
`AiSearchController` → `AiSearchOrchestratorService`:
1. `AiRateLimiterService`: tối đa 15 yêu cầu/phút.
2. `LlmClient` gọi DeepSeek để **trích tiêu chí** (quận, ngày, giờ, giá).
3. Lọc sân trong database, `AvailabilityService.checkIntervals()` kiểm lịch trống và giá.
4. Trả tối đa 5 gợi ý; hết chỗ thì thử giờ lệch ±60/±120 phút.

Điểm nhấn: **AI chỉ hiểu câu hỏi; dữ liệu sân, giá, lịch lấy từ database**, nên AI không bịa được sân.

### Quên mật khẩu
`PasswordResetService` tạo token (chỉ lưu **hash**, hạn 20 phút) → sau commit, `PasswordResetMailListener` gửi email bất đồng bộ.

## 6. Câu hỏi có thể gặp

**Chứng minh ba dịch vụ phối hợp thế nào?** Đối chiếu PID và cổng, tạo đơn trên 8182, kiểm tra giá do 8181 trả về và đối chiếu mã giao dịch trên biên nhận của 8183. Nếu Sân ngừng phản hồi, Đặt sân không tự tính giá để tạo đơn.

**Dịch vụ nào được tái sử dụng?** Sân phục vụ tra cứu lịch theo ngày và kiểm tra giá khi tạo đơn. Thanh toán được gọi khi thu tiền, khi kiểm tra kết quả và khi hủy phiên chưa trả tiền.

**Nếu khách đóng trình duyệt sau khi thanh toán?** Đặt sân định kỳ hỏi Thanh toán theo mã đã lưu. Chỉ khi nhận được kết quả xác định, hệ thống mới xác nhận đơn hoặc cho phép giải phóng khung giờ.

**API của em RESTful ở điểm nào?** Tài nguyên theo URL, dùng đúng GET/POST/PUT/PATCH/DELETE, mã trạng thái HTTP, JSON, **stateless** nhờ JWT. Phần lớn API trả khung `{success, message, data, timestamp}` (`ApiResponse`); API chủ sân, sân yêu thích và webhook thì chưa theo khung này.

**Chống hai người đặt cùng giờ?** Kiểm tra ở `AvailabilityService`, và database có **exclusion constraint** `exclude_overlapping_court_schedule` cấm hai khoảng giờ ACTIVE giao nhau trên cùng sân.

**Idempotency ở đâu?** (a) `Idempotency-Key` khi đặt sân; (b) checkout dùng lại bản ghi payment; (c) webhook lưu `PaymentWebhookEvent` để không xử lý hai lần.

**Xử lý khi dịch vụ ngoài lỗi?**
- DeepSeek: timeout 12 giây, tối đa 4 lời gọi đồng thời (bulkhead), lỗi 3 lần thì ngắt 30 giây (**circuit breaker**).
- Cloudinary: fallback lưu cục bộ.
- Firebase/Calendar: chạy nền ngoài transaction đặt sân, có khoá tạm (lease) và thử lại.
- payOS: timeout, báo lỗi rõ ràng.

**Bảo mật API?** JWT, phân quyền theo vai trò trong `SecurityConfig`, CORS giới hạn nguồn, BCrypt, chữ ký HMAC cho webhook, mã hoá refresh token Google (`IntegrationSecretBox`).

## 7. Điểm yếu cần trả lời đúng (đừng nói quá)

1. **Frontend chưa dùng WebSocket.** Backend có phát sự kiện, nhưng frontend không có client STOMP; giao diện cập nhật bằng **polling** (3 giây khi chờ thanh toán, 15 giây ở màn chọn lịch). Đừng nói "giao diện cập nhật realtime qua WebSocket".
2. **Push và Calendar không nghe sự kiện thanh toán.** Comment trong `PaymentService` nhắc tới Notification/Calendar, nhưng listener duy nhất chỉ đẩy WebSocket. Push và Calendar do `BookingIntegrationWorker` quét database.
3. **Chủ sân đổi trạng thái đơn không phát WebSocket** (`OwnerCourtManagementService` không gọi `SlotEventPublisher`).
4. **Key payOS đang viết sẵn làm giá trị mặc định** trong `application.yml` và `application-prod.yml`. Nếu bị hỏi: đây là lỗi bảo mật, nên chỉ đọc từ biến môi trường và đổi key.
5. Push, Calendar, email quên mật khẩu và AI **cần cấu hình** mới chạy. Kiểm tra trước nếu định demo.
