# Kết quả sau sửa lỗi CRUD của 3 role

Ngày: 11/11/2026. Nhánh làm việc: `codex/fix-crud-roles`, dựa trên `01442b7` và các thay đổi local hiện tại. Chưa merge vào main, chưa push hoặc triển khai production.

## Kết luận

**Đã xử lý 8 nhóm lỗi trong PDF và các vấn đề phát sinh khi review commit mới. Lần kiểm thử chốt đạt 411/411 ca/assertion, 0 thất bại.** Đây là kết luận trong môi trường kiểm thử được mô tả bên dưới, không thay thế nghiệm thu tích hợp dịch vụ bên ngoài trên production.

| Nhóm kiểm tra | Đạt | Thất bại | Bỏ qua |
| --- | ---: | ---: | ---: |
| Backend: unit, H2, PostgreSQL, account/security, booking concurrency | 150 | 0 | 0 |
| Frontend Node: UI rules, calendar export | 5 | 0 | 0 |
| Playwright: các ca có sẵn và hồi quy role CRUD mới | 21 | 0 | 0 |
| API CRUD/RBAC bổ sung | 175 | 0 | 0 |
| API dữ liệu biên, duyệt/đình chỉ, upload bổ sung | 24 | 0 | 0 |
| Browser CRUD và responsive | 24 | 0 | 0 |
| Browser đăng nhập, yêu thích, hủy, role, khóa/mở | 12 | 0 | 0 |
| **Tổng** | **411** | **0** | **0** |

Build và lint frontend đạt. Playwright có 0 flaky ở lần chạy chốt. Một ca của script browser bổ sung lần đầu vượt thời hạn chờ tải dữ liệu 5 giây khi chạy song song; chạy lại tuần tự với chờ dữ liệu rõ ràng đã đạt. Các ảnh mobile cuối được chụp sau khi nội dung thật đã tải, không dùng ảnh skeleton làm bằng chứng.

## Đối chiếu 8 nhóm lỗi trong PDF

| QA | Lỗi cũ / role | Phần sửa và xác minh sau sửa |
| --- | --- | --- |
| 01 | Owner sửa giá sân của owner khác | Update bảng giá kiểm tra courtId thuộc đúng facility của rule. Request trỏ sang sân khác bị 400; rule cũ không thay đổi. Test API và cả H2/PostgreSQL đạt. |
| 02 | Owner vượt đình chỉ của admin | Giữ nguyên trạng thái kiểm duyệt/đình chỉ khi DELETE cơ sở có booking. Kiểm tra PAUSED, SUSPENDED, REJECTED, PENDING_APPROVAL và đường vòng DELETE → PATCH; đều không mở lại được. Có E2E admin khóa sân → owner thử vượt → khách vẫn bị chặn. |
| 03 | User đọc payment trả 500 | Giữ PaymentResponse DTO từ nhánh mới; test đọc payment đã SUCCESS qua HTTP controller với repository thật đạt, không serialize quan hệ lazy booking/court. API checkout/thanh toán MOCK/đọc payment đạt. |
| 04 | Owner tạo cơ sở với liên hệ mặc định lỗi DB | Migration V20 mở rộng facilities.phone lên VARCHAR(300), đồng bộ entity và giới hạn request. Giữ hai số điện thoại và ghi chú mặc định vẫn tạo/sửa được trên PostgreSQL. Chuỗi trên 300 ký tự bị validation 400 trước khi ghi DB. |
| 05 | Admin duyệt/từ chối không đồng bộ | Owner mới phải chờ duyệt; approve/reject đồng bộ status/isApproved; public detail phải ACTIVE và approved. Sửa cờ khi admin tự tạo ACTIVE, giữ nguyên trạng thái chờ duyệt ở frontend, không gửi status khi owner chỉ sửa hồ sơ bị kiểm soát. Hiển thị lý do từ chối và sửa lọc kiểm duyệt theo cờ/trạng thái đúng. |
| 06 | Owner xóa sân có booking khác ngày trả 500 | Kiểm tra booking trên toàn bộ lịch sử. Nếu đã có booking thì chuyển sân INACTIVE, giữ lịch sử; không thử DELETE rồi phục hồi trong transaction đã lỗi. Test booking quá khứ/tương lai trên PostgreSQL đạt. |
| 07 | Owner tạo sân con lồng trong request chấp nhận giá âm | Bật validation lồng nhau cho courts trong FacilityUpsertRequest. Giá âm bị từ chối 400 giống endpoint sân con riêng. |
| 08 | Trạng thái sai bị normalize thành ACTIVE | Chỉ chấp nhận tập trạng thái hợp lệ; trạng thái sai trả 400 và không thay đổi dữ liệu. Áp dụng validation cho cả thao tác owner và admin. |

Các sửa bổ sung: dữ liệu trạng thái PAUSED/SUSPENDED/REJECTED/PENDING_APPROVAL không bị frontend gộp thành active/paused; owner vẫn sửa được thông tin khi chờ duyệt; nút đổi trạng thái bị vô hiệu hóa khi admin đang kiểm soát. Portal admin bỏ qua response refresh đã cũ để giảm nguy cơ dữ liệu tải trước ghi đè kết quả mới.

## Môi trường và phạm vi kiểm tra

- PostgreSQL 17 trong container local riêng, cổng 15432. Database `crud_final_suite` cho backend; `crud_final` cho API/UI. Không dùng database production.
- Flyway đã chạy đến **V20**; đã kiểm tra `facilities.phone` thực tế có độ dài **300**.
- Java 21, Node 24, Edge headless. Backend cổng 18080; Vite cổng 5174.
- Có 20 ca regression mới chạy trên H2 và chạy lại cùng hợp đồng trên PostgreSQL, thành 40 ca bổ sung trong tổng backend 150.
- Có 5 E2E mới: tạo/lưu liên hệ mặc định và sửa hồ sơ chờ duyệt ở 360/768/1366/1920px; admin duyệt/khóa/mở sân và chặn đường vòng owner.
- E2E tổng 21 ca gồm 9 ca gọi backend thật, 12 ca UI thanh toán/đặt giờ dùng API mock. Bộ browser bổ sung dùng tài khoản/token thật và API thật.
- Các thao tác đã kiểm tra gồm đăng ký/đăng nhập, hồ sơ, yêu thích, booking HOLD/hủy, idempotency, cạnh tranh đặt sân, checkout và đọc payment, CRUD cụm sân/sân con/bảng giá/bảo trì, upload local, dashboard, lọc dữ liệu, role và khóa tài khoản, duyệt/đình chỉ và cấu hình admin.

## Test hồi quy có thể chạy lại

- `backend/src/test/java/com/badmintonbooking/court/CrudRolesIntegrationTest.java`.
- `backend/src/test/java/com/badmintonbooking/court/CrudRolesPostgresIntegrationTest.java`.
- `frontend/e2e/role-crud.spec.ts`.

Backend: cấu hình DB test riêng qua DB_HOST/DB_PORT/DB_NAME/DB_USER/DB_PASSWORD, đặt `RUN_POSTGRES_TESTS=true`, `JAVA_TOOL_OPTIONS=-Duser.timezone=Asia/Ho_Chi_Minh`, rồi chạy `backend/mvnw.cmd test -B` trong thư mục backend.

E2E: backend test cần chạy ở cổng 18080; cấu hình E2E_ADMIN_EMAIL/E2E_ADMIN_PASSWORD bằng tài khoản admin trong DB test để không bỏ qua ca admin. Fixture AI local và dữ liệu seed của `basic-booking.spec.ts` vẫn cần như bộ test có sẵn. Sau đó chạy `npm run test:e2e` trong frontend.

## Giới hạn và triển khai

- Thanh toán thành công dùng MOCK được bật riêng cho test; PAYOS thật tắt. Chưa chuyển tiền thật hoặc nghiệm thu callback PAYOS từ Internet.
- AI dùng provider fixture local; chưa đánh giá DeepSeek thật. Google OAuth/Calendar, SMTP, Firebase push và Cloudinary không được nghiệm thu bằng tài khoản/dịch vụ thật trong lần này.
- Responsive được smoke test ở các kích thước nêu trên; không phải kiểm tra mọi trình duyệt/thiết bị hay kiểm thử tải dài hạn.
- **Khi triển khai phải áp dụng migration V20 qua Flyway** cùng mã mới. Không sửa checksum các migration cũ.
- Các báo cáo lỗi cũ và PDF trước được giữ làm lịch sử. PDF/báo cáo sau sửa mô tả kết quả mới; không xóa tài liệu riêng của người dùng.

## Bằng chứng lần chốt

- [Tổng hợp kết quả](qa/2026-11-11/final/summary.json).
- [Từng ca API/browser bổ sung](qa/2026-11-11/final/test-cases.json).
- [Form mobile 360px](qa/2026-11-11/final/owner-form-360.png), [768px](qa/2026-11-11/final/owner-form-768.png), [1366px](qa/2026-11-11/final/owner-form-1366.png), [1920px](qa/2026-11-11/final/owner-form-1920.png).
- [Admin mobile](qa/2026-11-11/final/admin-mobile.png), [Owner mobile](qa/2026-11-11/final/owner-mobile.png), [User mobile](qa/2026-11-11/final/user-mobile.png).
- Log local: `.verification/crud-final-backend.log`, `.verification/crud-final-e2e.json`, `.verification/crud-final-*-run.log`. File tài khoản/token chỉ nằm trong thư mục ignored, không đưa vào báo cáo hoặc PDF.
