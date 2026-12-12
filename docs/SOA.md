# SmashCourt theo kiến trúc hướng dịch vụ

## Ba tiến trình nghiệp vụ

React trên http://127.0.0.1:5180 dùng Vite chuyển tiếp /api tới Đặt sân. Đặt sân xác thực JWT và gọi hai dịch vụ nội bộ bằng HTTP/JSON. Ba tiến trình Java 21 dùng chung một gói JAR. Biến SOA_ROLE chọn lớp khởi động. Mỗi dịch vụ có cổng và PID riêng. Không tính Vite, đăng nhập hay hệ quản trị dữ liệu vào số dịch vụ nghiệp vụ.

| Dịch vụ | Trách nhiệm và dữ liệu |
| --- | --- |
| Sân, 8181 | CourtApplication kiểm tra lịch, giờ mở cửa, bảo trì và tính giá. Đọc danh mục, bảng giá, cấu hình và lịch chiếm dụng chung. Cung cấp lịch ngày, báo giá một sân và kiểm tra nhiều sân. |
| Đặt sân, 8182 | BookingService điều phối tạo đơn. Tiến trình này quản lý tài khoản, màn hình chủ sân, danh mục, quản trị, đơn, khóa chống gửi lặp và lịch giữ chỗ. Bảng payments lưu trạng thái đối soát cục bộ và phí. |
| Thanh toán, 8183 | PaymentApplication quyết định kết quả thanh toán mô phỏng, chặn thu trùng, đóng phiên và cung cấp biên nhận. Chỉ dịch vụ này ghi và đọc soa_payment.receipts trong mã ứng dụng. |

Ba dịch vụ dùng chung PostgreSQL. Danh mục sân, giá và lịch chiếm dụng là dữ liệu dùng chung. Đặt sân ghi bookings và court_occupancies trong cùng giao dịch để tận dụng ràng buộc GiST. Sân tính giá và kiểm tra khung giờ qua API. Đặt sân không đọc trực tiếp bảng biên nhận để quyết định thu tiền. Phân quyền tới từng bảng bằng tài khoản DB riêng chưa áp dụng ở bản local.

## Khởi động trên Windows

Cần JDK 21, Node.js 24, PostgreSQL có btree_gist và Python 3 để chạy bộ yêu cầu. Dùng database riêng, không trỏ tiến trình cũ vào database SOA. Trên máy demo, PostgreSQL 18 lắng nghe ở 127.0.0.1:5433. Tạo database smashcourt_demo_soa một lần nếu chưa có. Tài khoản sở hữu cần có quyền tạo schema và extension.

Chạy từ thư mục gốc của repository trong PowerShell. Nếu bản cũ đang theo dõi target bằng DevTools, hãy đóng bản đó trước khi biên dịch trong cùng thư mục hoặc build trên bản sao riêng.

```powershell
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
npm.cmd --prefix frontend ci
Push-Location backend
.\mvnw.cmd -DskipTests package
Pop-Location
powershell.exe -NoProfile -File .\scripts\start-soa.ps1
```

Script nhận DB_HOST, DB_PORT, DB_NAME, DB_USER và DB_PASSWORD. Mặc định dùng 127.0.0.1, 5433, smashcourt_demo_soa và badminton. Tên database phải kết thúc bằng _soa. Nếu thiếu DB_PASSWORD, script dùng cấu hình pgpass.conf của SmashCourt trên máy local. Script chỉ lắng nghe ở loopback, sinh khóa dịch vụ cho mỗi lần chạy và in các PID. Log nằm trong %LOCALAPPDATA%\SmashCourt\soa. Đóng Vite bằng Ctrl+C và dừng đúng ba PID đã in khi kết thúc demo. Các lệnh khởi động một tiến trình trong README vẫn phục vụ bản cũ.

Lần đầu, Flyway tạo schema public và nhập danh mục. Khi chưa có tài khoản và sân con, profile demo tạo 3 sân con cho mỗi cụm, bảng giá và bốn tài khoản. Dùng customer@smashcourt.vn, customer2@smashcourt.vn, owner@smashcourt.vn hoặc admin@smashcourt.vn với mật khẩu 123456. Dữ liệu giữ nguyên sau khi khởi động lại. Chỉ bật demo trên máy cá nhân. payOS thật và mô hình AI ngoài đều tắt.

## Quy trình phối hợp và tái sử dụng

```mermaid
sequenceDiagram
    actor KH as Khách hàng
    participant B as Đặt sân 8182
    participant C as Sân 8181
    participant P as Thanh toán 8183
    KH->>B: Xem lịch ngày
    B->>C: GET /api/courts/{id}/availability
    C-->>B: Khung giờ và giá
    KH->>B: Tạo đơn với Idempotency-Key
    B->>C: POST /api/courts/check-availability
    C-->>B: Còn trống và giá thuê
    B->>B: Lưu HELD và HOLD cùng giao dịch
    KH->>B: Checkout MOCK
    B->>B: Lưu mã giao dịch và PENDING_PAYMENT
    KH->>B: Chọn tình huống thanh toán
    B->>P: GET /api/settlements/{code}
    opt Chưa có biên nhận
       B->>P: PUT /api/settlements/{code}
       P->>P: Ghi một biên nhận
    end
    alt Nhận SUCCESS
        B->>B: Xác nhận đơn và chuyển HOLD thành BOOKING
    else Phản hồi chậm
        B-->>KH: PENDING_PAYMENT
        B->>P: Tra lại cùng mã giao dịch
        P-->>B: Kết quả đã lưu
    end
```

Khách xem lịch và đặt sân đều dùng dịch vụ Sân. Khi hủy đơn đang chờ trả tiền, Đặt sân dùng lại Thanh toán để tra cứu và đóng phiên. Lệnh CLOSE cạnh tranh trên cùng khóa với lệnh thu tiền. Nếu tiền đã ghi nhận, Đặt sân giữ lịch và trả 409. Nếu chưa thu tiền, Thanh toán lưu EXPIRED để ngăn yêu cầu đến muộn thu tiền. Đơn đã hủy có thể hủy lại mà không tạo thêm biến động.

## Hợp đồng API

Khách gọi cổng 8182. Dùng Content-Type application/json và Authorization Bearer với accessToken trả về sau đăng nhập. Xem [Swagger](http://127.0.0.1:8182/swagger-ui/index.html). Hai dịch vụ nội bộ dùng X-Service-Key, trừ GET /actuator/health. Khóa chỉ dùng trong backend. Thời gian đặt sân theo giờ Việt Nam.

| Phương thức và đường dẫn | Dữ liệu và kết quả |
| --- | --- |
| POST /api/v1/auth/login | email, password. Nhận data.accessToken |
| GET /api/courts/{id}/availability?date=YYYY-MM-DD | Trả danh sách slots với startTime, endTime, available, price |
| POST /api/courts/check-availability | courtId, date, startTime, endTime. HTTP 200 cả khi isAvailable=false |
| POST /api/bookings | courtId, bookingDate, startTime, endTime. Gửi Idempotency-Key từ 8 đến 128 ký tự. Nhận 201 hoặc 409 khi lịch đã bị chiếm |
| POST /api/bookings/{id}/checkout | paymentMethod bằng MOCK. Trả orderCode và số tiền do máy chủ tính |
| POST /api/payments/simulate?scenario=DELAYED_SUCCESS | bookingId và orderCode. Có thể đổi scenario thành SUCCESS hoặc FAILED |
| GET /api/payments/booking/{id} | Đối soát rồi trả trạng thái PENDING, SUCCESS, FAILED hoặc EXPIRED |
| GET /api/bookings/{id} | Trạng thái đơn, độc lập với trạng thái giao dịch |
| POST /api/bookings/{id}/cancel | Hủy và trả lịch nếu đủ điều kiện |
| Sân GET /api/courts/{id}/availability và POST /api/courts/check-availability | Cùng hợp đồng lịch và kiểm tra ở trên |
| Sân POST /api/courts/check-batch | ids, date, start, end. Trả kết quả theo mã sân |
| Thanh toán GET /api/settlements/{code} | Trả orderCode, bookingId, amount, outcome, recordedAt. 404 khi chưa có biên nhận |
| Thanh toán PUT /api/settlements/{code} | bookingId, amount, expiresAt, scenario. Ghi một lần, kiểm tra trùng mã và số tiền. CLOSE chỉ dành cho nội bộ |

## Xử lý phản hồi chậm

Thanh toán lưu biên nhận trước khi trì hoãn phản hồi 6 giây. Đặt sân chờ 2 giây rồi trả PENDING_PAYMENT nếu chưa biết kết quả. Giao diện tra cứu mỗi 3 giây khi chờ. Nếu khách đóng trình duyệt, tác vụ nền kiểm tra các phiên chờ sau mỗi vòng 10 giây. Mỗi lần gửi lại đều tra cứu mã cũ trước. Ràng buộc duy nhất trên order_code và booking_id ngăn ghi trùng. Nếu không liên lạc được với Thanh toán, đơn đang chờ tiếp tục giữ chỗ để đối soát. Tác vụ hết hạn xử lý riêng từng đơn. Đơn có giao dịch FAILED vẫn giữ lịch tới khi khách hủy hoặc hết hạn. Chưa có nghiệp vụ hoàn tiền tự động.

## Nghiệm thu

Chạy từ cửa sổ PowerShell thứ hai trong repository. Hai bài kiểm thử tạo dữ liệu thật trong database demo và dùng thanh toán mô phỏng.

```powershell
python -X utf8 scripts/test-soa.py
Push-Location frontend
$env:SOA_LIVE='1'
$env:PLAYWRIGHT_CHANNEL='msedge'
.\node_modules\.bin\playwright.cmd test e2e/soa-live.spec.ts
Pop-Location
```

Mở Query Tool trong pgAdmin tại smashcourt_demo_soa. Chạy trước và sau từng kịch bản.

```sql
SELECT b.id, b.court_id, b.booking_date, b.start_time, b.status AS booking,
       p.provider_order_code, p.status AS payment, p.amount,
       r.outcome, r.recorded_at, o.occupancy_type, o.active_status
FROM bookings b
LEFT JOIN payments p ON p.booking_id=b.id
LEFT JOIN soa_payment.receipts r ON r.booking_id=b.id
LEFT JOIN court_occupancies o ON o.booking_id=b.id
ORDER BY b.id DESC;

SELECT booking_id, count(*) FROM soa_payment.receipts
GROUP BY booking_id HAVING count(*) > 1;
```

Truy vấn thứ hai phải trả 0 dòng. Kiểm thử trình duyệt tạo đơn qua API và mở /checkout/{id} để thao tác trên giao diện. Không dùng các cổng 5173 và 5174 để chứng minh ba tiến trình.
