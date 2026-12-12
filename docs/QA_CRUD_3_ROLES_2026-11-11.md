# Kết quả kiểm thử CRUD Admin / User / Owner — 11/11/2026

**Kết luận: chưa đạt để nghiệm thu toàn bộ.** Các luồng cơ bản chạy được, nhưng còn lỗi phân quyền ngang giữa owner, vượt kiểm soát đình chỉ của admin, kiểm duyệt cơ sở, đọc thanh toán và một số thao tác lưu/xóa.

Kiểm tra tại commit `e5dbc05`, trên mã nguồn local hiện có. Chỉ bổ sung báo cáo và bằng chứng; chưa sửa mã ứng dụng.

## Môi trường và cách kiểm tra

- Windows, Java 21, Node 24, Edge headless qua Playwright.
- PostgreSQL 17 riêng trong container `badminton-crud-audit-20261111`, cổng `127.0.0.1:15432`. Database `crud_audit` dành cho API/UI; `crud_tests` dành cho bộ test backend. Flyway chạy đến V19.
- Backend `127.0.0.1:18080`, frontend `127.0.0.1:5174`. Dùng tài khoản QA riêng cho admin, hai khách hàng và hai owner để kiểm tra cách ly dữ liệu.
- Đăng ký và đăng nhập bằng API thật. Chỉ bootstrap quyền admin bằng SQL trong database test riêng. UI có cả đăng nhập qua form thật và phiên đăng nhập bằng token thật.
- Luồng thanh toán thành công dùng MOCK được bật riêng ở backend test. PAYOS thật tắt. AI E2E dùng provider fixture local, không gọi DeepSeek thật.
- Ngày đặt sân tính theo Việt Nam: 12/11/2026. Không thực hiện thanh toán thật hoặc ghi dữ liệu lên production.

## Tổng hợp lần chạy cuối

| Nhóm kiểm tra | Đạt | Không đạt | Bỏ qua |
| --- | ---: | ---: | ---: |
| Backend Maven, gồm các test PostgreSQL và cạnh tranh đặt sân | 107 | 0 | 0 |
| Frontend Node: calendar export, UI rules | 5 | 0 | 0 |
| Playwright có sẵn: AI → giữ chỗ, đặt nhiều giờ, QR/thanh toán | 16 | 0 | 0 |
| API bổ sung: CRUD, RBAC, nghiệp vụ và dữ liệu biên | 181 | 13 | 0 |
| Browser bổ sung: form thật, điều hướng, desktop/mobile | 36 | 1 | 0 |
| **Tổng số ca/assertion được thống kê** | **345** | **14** | **0** |

**359 ca/assertion; 14 thất bại được gom thành 8 nhóm lỗi bên dưới.** Một ca có thể kiểm tra nhiều request; nhiều ca thất bại có thể cùng một nguyên nhân. Tỷ lệ đạt không phải tỷ lệ bao phủ toàn ứng dụng.

Frontend `npm run build` và `npm run lint` đều thành công. E2E có sẵn gồm 4 ca AI/giữ chỗ gọi backend thật và 12 ca dùng API giả lập; kết quả thanh toán giả lập ở UI không chứng minh thanh toán thật hoạt động.

Có một lần kiểm tra nút mở khóa tài khoản trên UI không cập nhật trạng thái trong 5 giây; chạy lại cùng thao tác đã đạt, request gửi `ACTIVE` và nhận 200. Ghi nhận là hiện tượng cần theo dõi việc refresh dữ liệu, chưa tính thành lỗi xác định thứ 9.

## Kết quả theo vai trò

| Vai trò | Các luồng đã chạy đạt | Phần còn lỗi |
| --- | --- | --- |
| User / `CUSTOMER` | Đăng ký; đăng nhập form/API; sai mật khẩu; hồ sơ và cập nhật; thêm/xóa yêu thích và cách ly giữa khách; xem sân/lịch; tạo HOLD; retry idempotent; chống trùng; hủy và nhả giờ; chặn xem/hủy/checkout đơn khách khác; MOCK checkout/thanh toán; đăng xuất | API đọc payment 500; chịu ảnh hưởng của kiểm duyệt và giá bị owner khác can thiệp |
| Owner / `COURT_OWNER` | Danh sách sân của mình; tạo/sửa cụm sân khi dùng một SĐT thuần; CRUD sân con chưa có booking; CRUD bảng giá bình thường; tạo/xem/gỡ bảo trì, khóa toàn bộ sân; danh sách đơn; không xác nhận/hoàn thành đơn chưa thanh toán; hoàn thành đơn đã trả; dashboard doanh thu; upload PNG local và chặn file sai loại | Vượt quyền bằng cập nhật giá; tự mở lại sân bị admin đình chỉ; form liên hệ mặc định lưu lỗi; xóa sân đã có booking lỗi; validation chưa đầy đủ |
| Admin / `SYSTEM_ADMIN` | 5 tab; danh sách/tìm/lọc sân, tài khoản, giao dịch; chi tiết cơ sở; đổi role có hiệu lực ngay; khóa tài khoản chặn login và token cũ; mở khóa; chặn tự khóa/tự hạ quyền; lưu/đọc lại cấu hình; áp dụng thời hạn HOLD; bảo trì hệ thống chặn booking; snapshot hoa hồng cũ không đổi | Kiểm duyệt không đồng bộ cờ phê duyệt; quyết định đình chỉ bị owner vượt qua |
| Guest và truy cập sai role | Chặn trang admin/owner qua route guard; API admin chặn customer/owner; guest không vào chức năng riêng; owner B không sửa/xóa trực tiếp cơ sở, sân con, bảo trì và đơn của owner A | Riêng cập nhật `courtId` trong bảng giá có lỗ hổng ở mục 1 |

Browser đã chạy CRUD sân con/bảng giá/bảo trì, cập nhật cơ sở/hồ sơ, đặt và hủy đơn, yêu thích, role/khóa tài khoản, khóa/mở cơ sở, lưu cấu hình, lọc giao dịch và đăng nhập 3 role. Kiểm tra tràn ngang ở độ rộng 390px đạt cho portal 3 role; đây là kiểm tra smoke responsive, không phải đánh giá mọi màn hình/thiết bị.

## Các lỗi đã xác nhận

### 1. P1 — Owner A thay đổi được giá sân của Owner B

**Tái hiện:** A tạo quy tắc giá cho sân của mình. Gọi `PUT /api/owner/price-rules/{ruleId}` bằng token A, đổi `courtId` sang sân của B.

**Thực tế:** HTTP 200; quy tắc vẫn mang `facilityId` của A nhưng trỏ tới sân B. Giá do API check-availability tính cho sân B thay đổi thật từ **110.000đ thành 190.000đ/giờ**. Không chỉ là dữ liệu hiển thị sai.

**Mong đợi:** Từ chối sân không thuộc cơ sở của quy tắc và không thay đổi giá B. Endpoint tạo quy tắc đã có kiểm tra này, endpoint cập nhật thiếu.

Vị trí: `backend/src/main/java/com/badmintonbooking/court/service/OwnerCourtManagementService.java:268`; truy vấn áp giá trong `court/repository/PriceRuleRepository.java`.

### 2. P1 — Owner vượt quyết định khóa/đình chỉ của Admin

**Tái hiện:** Admin đặt cơ sở thành `PAUSED` hoặc `SUSPENDED`. Owner gọi `PATCH /api/owner/facilities/{id}/status` với `ACTIVE`, hoặc lưu `PUT /api/owner/facilities/{id}` với trạng thái ACTIVE.

**Thực tế:** Đều nhận HTTP 200. Đã xác minh chuỗi **Admin SUSPENDED → Owner PUT 200 → Customer POST booking 201/HELD**.

**Mong đợi:** Owner không gỡ khóa do admin áp đặt. Cần phân biệt trạng thái vận hành do owner quản lý và trạng thái kiểm soát của admin.

Vị trí: `OwnerCourtManagementService.java:118`, `:135`, `:726`.

### 3. P1 — Đọc thanh toán của chính khách trả HTTP 500

**Tái hiện:** Tạo booking, checkout MOCK, xác nhận thanh toán thành công. Gọi `GET /api/payments/booking/{bookingId}` bằng đúng token của khách đặt.

**Thực tế:** Booking đã CONFIRMED nhưng API payment trả 500. Log: `LazyInitializationException`, proxy `Payment.booking → Booking.court` không còn session khi serialize JSON. Cấu hình `spring.jpa.open-in-view=false`.

**Ảnh hưởng:** API đọc trạng thái thanh toán không sử dụng được trong trường hợp đã tái hiện. Modal thanh toán dùng chính API này để poll `SUCCESS`, nên đây là điểm cần sửa trước khi nghiệm thu thanh toán. Chưa kiểm chứng tác động với giao dịch PAYOS thật.

Vị trí: `booking/controller/PaymentController.java:88`, `booking/entity/Payment.java:21`; frontend `PaymentCheckoutModal.tsx:34`.

### 4. P1 — Form tạo cụm sân thất bại với thông tin liên hệ mặc định

**Tái hiện:** Owner chọn “Thêm cụm sân mới”, nhập tên/địa chỉ, giữ SĐT và các ghi chú có sẵn, chọn “Tạo cụm sân”.

**Thực tế:** HTTP 400, thông báo chung “Dữ liệu vi phạm ràng buộc toàn vẹn của cơ sở dữ liệu.” Log PostgreSQL: `value too long for type character varying(30)`.

**Nguyên nhân:** Form ghép hai số điện thoại và ghi chú vào `phone`, entity cho phép 300 ký tự nhưng migration V7 tạo `facilities.phone VARCHAR(30)`. Đã xác minh tạo/sửa thành công khi bỏ ghi chú và SĐT phụ, chỉ giữ một số thuần.

Vị trí: `frontend/src/modules/court/management/OwnerFacilitiesView.tsx:130`, `:222`, `:441`; `backend/src/main/resources/db/migration/V7__enhance_tv2_court_management.sql:11`.

Ảnh: [Lỗi liên hệ mặc định](qa/2026-11-11/owner-default-contact-error.png).

### 5. P1 — Vòng đời kiểm duyệt cơ sở không nhất quán

Ba tình huống liên quan đã được chạy:

1. **Cơ sở mới do owner tạo nhận ngay `ACTIVE`, `isApproved=true`.** Không qua chờ admin. Điều này không đáp ứng luồng “cụm sân mới chờ duyệt” trong `ADMIN_RBAC_TEST_PLAN.md`. Nếu sản phẩm chủ ý cho tự xuất bản, cần điều chỉnh lại yêu cầu và giao diện kiểm duyệt.
2. **Admin REJECT nhưng khách vẫn mở được chi tiết cơ sở:** `GET /api/facilities/{id}` trả 200 với `status=REJECTED`, `isApproved=true`. Booking bị chặn bởi status, nhưng chi tiết vẫn công khai. Không khẳng định trang danh sách vẫn hiển thị vì truy vấn danh sách có bộ lọc khác.
3. **Cơ sở thật sự chưa phê duyệt vẫn không đặt được sau khi admin APPROVE:** fixture có `status=PENDING`, `is_approved=false`; gọi APPROVE trả 200 và đổi status ACTIVE, nhưng cờ vẫn false. Public detail trả 404, tạo booking trả 400.

**Nguyên nhân:** `AdminService.updateFacilityApproval` chỉ đổi `status`, không cập nhật `isApproved`; public detail và booking còn phụ thuộc cờ này. Endpoint admin lại tính isApproved trả về từ status, nên thông tin admin thấy có thể khác dữ liệu thật.

Vị trí: `admin/service/AdminService.java:253`; `court/entity/Facility.java:90`; `court/controller/PublicFacilityController.java:97`.

### 6. P2 — Xóa sân có booking ở ngày khác trả 500, không ngừng hoạt động được

**Tái hiện:** Tạo sân, tạo booking HELD ngày 12/11/2026, owner gọi DELETE sân trong ngày 11/11/2026. Cũng tái hiện khi booking tương lai đã được chuyển COMPLETED.

**Thực tế:** HTTP 500; khóa ngoại `bookings_court_id_fkey` chặn DELETE. Sân vẫn ACTIVE sau request. Lịch sử booking còn, nhưng thao tác ngừng hoạt động không thành công.

**Nguyên nhân:** Chỉ kiểm tra booking của `LocalDate.now()`, sau đó thử hard delete. Khi DELETE thất bại trong transaction PostgreSQL, bắt exception rồi lưu INACTIVE không phục hồi được transaction.

Vị trí: `court/service/OwnerCourtManagementService.java:210`.

### 7. P2 — Tạo cụm sân kèm sân con chấp nhận giá âm

**Tái hiện:** `POST /api/owner/facilities` chứa `courts: [{name: "Negative nested", basePricePerHour: -100000, status: "ACTIVE"}]`.

**Thực tế:** HTTP 201. Trong khi POST sân con riêng với giá âm bị chặn 400.

**Mong đợi:** Áp cùng validation cho sân con lồng trong request cụm sân. Trường `List<CourtUpsertRequest> courts` chưa kích hoạt validation lồng nhau.

Vị trí: `court/dto/FacilityUpsertRequest.java:30`; vòng lặp tạo sân trong `OwnerCourtManagementService.java:99`.

### 8. P2 — Trạng thái cơ sở không hợp lệ bị đổi thành ACTIVE

**Tái hiện:** Owner PATCH trạng thái cơ sở với `{"status":"INVALID"}`.

**Thực tế:** HTTP 200, cơ sở chuyển ACTIVE. Hàm normalize mặc định mọi chuỗi ngoài tập xử lý thành ACTIVE.

**Mong đợi:** HTTP 400 và không thay đổi trạng thái hiện có.

Vị trí: `court/service/OwnerCourtManagementService.java:847`.

## Giới hạn kết luận

- Chưa kiểm thử production, chuyển tiền thật, callback PAYOS từ Internet hoặc tài khoản Google thật.
- Google Calendar, push Firebase, reset mật khẩu/email và các provider có test backend/mock; chưa nghiệm thu gửi mail/push hay OAuth thật. Upload mới kiểm tra nhánh local, không nghiệm thu Cloudinary thật.
- AI E2E xác minh tích hợp tìm kiếm → chọn khoảng giờ → HOLD với fixture xác định; không đánh giá chất lượng DeepSeek thật.
- User không có endpoint xóa tài khoản hay sửa lịch đặt; admin không có endpoint CRUD tài khoản tổng quát. Báo cáo kiểm tra các thao tác hệ thống đang cung cấp, không coi việc thiếu những endpoint này là lỗi nếu chưa có yêu cầu tương ứng.
- Kiểm tra persistence cấu hình bằng đọc lại API, tải lại UI và database; chưa kiểm tra sau khi restart backend. Không có kiểm thử tải kéo dài hay mọi trình duyệt.
- Lần Maven đầu thiếu PostgreSQL, lần sau gặp alias timezone Windows `Asia/Saigon`. Lần chốt dùng database riêng và `JAVA_TOOL_OPTIONS=-Duser.timezone=Asia/Ho_Chi_Minh`, toàn bộ 107 test đạt, không bỏ qua ca nào.

## Bằng chứng và ưu tiên xử lý

- [Danh sách từng ca API/UI và kết quả](qa/2026-11-11/test-cases.json).
- [Bằng chứng giá sân khác owner, vượt đình chỉ, xóa sân tương lai](qa/2026-11-11/reproduction-evidence.json).
- [Tóm tắt các bộ test](qa/2026-11-11/summary.json).
- [Admin desktop](qa/2026-11-11/admin-settings.png), [Owner mobile](qa/2026-11-11/owner-mobile.png), [User mobile](qa/2026-11-11/user-mobile.png).
- Script test và log chi tiết local nằm trong `.verification/crud-*`. File tài khoản/token QA chỉ ở thư mục ignored, không đưa vào báo cáo.

Ưu tiên sửa quyền bảng giá và quyền đình chỉ trước, sau đó đọc payment, form liên hệ và đồng bộ kiểm duyệt. Sửa xong cần chạy lại các ca fail và regression liên quan. **Chưa nên chốt “CRUD cả 3 role ổn hết”.**
