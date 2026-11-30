# PhoneNest – Website giới thiệu và bán điện thoại trực tuyến

Đồ án môn **Lập trình WWW (Java)** – Nhóm 10, lớp DHKTPM19A.

PhoneNest là website thương mại điện tử bán điện thoại và phụ kiện. Khách hàng có thể xem, so sánh, mua sản phẩm, thanh toán online và gửi yêu cầu hậu mãi. Quản trị viên quản lý toàn bộ catalog, kho, đơn hàng, khuyến mãi và thống kê. Website có trợ lý AI tư vấn sản phẩm và tìm kiếm ngữ nghĩa.

---

## Mục lục

- [Thành viên](#thành-viên)
- [Chức năng](#chức-năng)
- [Công nghệ](#công-nghệ)
- [Cấu trúc thư mục](#cấu-trúc-thư-mục)
- [Cài đặt và chạy](#cài-đặt-và-chạy)
- [Biến môi trường](#biến-môi-trường)
- [Tài khoản demo](#tài-khoản-demo)
- [Phân quyền API](#phân-quyền-api)
- [Kiểm thử](#kiểm-thử)
- [Tài liệu liên quan](#tài-liệu-liên-quan)
- [Quy trình làm việc với Git](#quy-trình-làm-việc-với-git)

---

## Thành viên

| MSSV | Họ tên | Nhánh Git | Phần phụ trách chính |
|---|---|---|---|
| 23723591 | Nguyễn Nhựt Đoàn (nhóm trưởng) | `Doan` | Bảo mật JWT, tồn kho và checkout, voucher, nhật ký quản trị, thống kê, tìm kiếm AI, tích hợp và review PR |
| 23652881 | Nguyễn Huy Hoàng | `HuyHoang` | Tìm kiếm và bộ lọc, quản lý đơn hàng, hậu mãi (đổi trả, bảo hành, khiếu nại) |
| 23646621 | Lưu Văn Quốc | `QuocLuu` | Đăng ký/đăng nhập/quên mật khẩu, ChatBox AI, lịch sử chat và vector store |
| 23664101 | Hồ Công Hoàng | `CongHoang`, `feature/payment` | Thanh toán MoMo/VNPay và hoàn tiền, quản lý kho, áp dụng voucher, giao diện trang chủ |
| 23636991 | Lê Minh Phúc | `Phuc` | Đánh giá sản phẩm, so sánh, theo dõi hành vi người dùng, trang admin và xử lý hậu mãi phía admin |

---

## Chức năng

### Khách hàng
- Đăng ký, đăng nhập (JWT), quên mật khẩu bằng OTP qua email, cập nhật hồ sơ và sổ địa chỉ.
- Duyệt sản phẩm theo danh mục cây; tìm kiếm và lọc theo hãng, loại, khoảng giá, RAM, bộ nhớ, còn hàng, đánh giá; sắp xếp theo giá/mới/bán chạy.
- Trang chi tiết có chọn phiên bản (màu, RAM/ROM) và ảnh hiển thị theo màu; so sánh tối đa nhiều sản phẩm; danh sách yêu thích.
- Giỏ hàng cho khách vãng lai, tự đồng bộ khi đăng nhập (giới hạn theo tồn kho).
- Thanh toán **COD, MoMo, VNPay**; phí vận chuyển theo 4 vùng và ngày giao dự kiến; voucher giảm tiền/giảm % có trần, voucher vận chuyển, voucher khách hàng mới.
- Theo dõi đơn hàng, xem hóa đơn, hủy đơn, xác nhận đã nhận hàng.
- Hậu mãi: yêu cầu đổi trả, bảo hành, khiếu nại; xác nhận kết quả xử lý (tự đóng sau 3 ngày).
- Đánh giá, hỏi đáp sản phẩm; nhận thông báo, bấm thông báo mở đúng trang liên quan.
- ChatBox AI (cần đăng nhập): tư vấn theo sở thích, gợi ý sản phẩm, thêm sản phẩm vào giỏ bằng câu chat tự nhiên.

### Quản trị viên
- Dashboard doanh thu, số đơn theo trạng thái, sản phẩm bán chạy; thống kê hành vi người dùng.
- Quản lý sản phẩm, phiên bản, hình ảnh, thương hiệu, danh mục cha/con.
- Phê duyệt bán cho từng phiên bản: phiên bản chỉ được bán khi đã duyệt và giá/cấu hình khớp dữ liệu đã duyệt.
- Quản lý kho (nhập kho, điều chỉnh, sổ biến động kho `BienDongKho`).
- Quản lý đơn hàng, lọc theo trạng thái, xác nhận chuyển khoản, thu tiền COD, hoàn tiền MoMo/VNPay.
- Quản lý khuyến mãi, phí vận chuyển, tài khoản (khóa/mở khóa).
- Xử lý hậu mãi: kiểm tra/xác minh, duyệt, giao máy đổi, thu chênh lệch, nhập lại kho hoặc cách ly hàng trả.
- Nhật ký hoạt động quản trị (ai sửa gì, giá trị trước/sau).

### Xử lý nghiệp vụ quan trọng
- Chống bán vượt tồn kho bằng khóa bi quan (`SELECT … FOR UPDATE`), khóa theo thứ tự cố định để tránh deadlock.
- Chống tạo trùng đơn khi bấm Đặt hàng nhiều lần bằng **Idempotency-Key**.
- Giới hạn lượt dùng voucher an toàn khi nhiều đơn đặt cùng lúc.
- Xác thực chữ ký, partner code và số tiền của IPN MoMo/VNPay; đơn trả trước chỉ được tạo sau khi IPN xác nhận thanh toán.
- Giới hạn tần suất gửi OTP, không ghi OTP/nội dung email ra log.

---

## Công nghệ

| Phần | Công nghệ |
|---|---|
| Backend | Java 21, Spring Boot 3.5.6, Spring Web, Spring Data JPA (Hibernate), Spring Security + JWT (jjwt 0.12.6), Spring Validation, Spring AOP, Spring Mail, Lombok |
| AI | Spring AI 1.1.0: Google Gemini (chat), Ollama `bge-m3` (embedding, 1024 chiều), Ollama `qwen2.5:7b` (chat dự phòng), vector store MariaDB |
| Cơ sở dữ liệu | MariaDB (khuyến nghị ≥ 11.7 để dùng kiểu `VECTOR`; nhóm dùng 12.3) |
| Frontend | React 19, Vite 8, React Router 7, Axios, xlsx (xuất Excel) |
| Thanh toán | MoMo sandbox, VNPay sandbox |
| Kiểm thử | JUnit 5, Mockito, Spring Boot Test; `node --test` cho FE; Playwright cho E2E |

---

## Cấu trúc thư mục

```text
phonenest/
├── BE/phonenest/                     # Backend Spring Boot (package nhom10.phonenest)
│   ├── src/main/java/nhom10/phonenest/
│   │   ├── controller/               # REST controller (/api/...)
│   │   ├── service/                  # Nghiệp vụ; service/ai/ cho embedding + tìm kiếm ngữ nghĩa
│   │   ├── repository/               # Spring Data JPA (Khoa*Repository: khóa dòng)
│   │   ├── entity/  dto/  mapper/  enums/
│   │   ├── security/config/          # SecurityConfig, JwtFilter
│   │   ├── config/                   # CORS, AI, kiểm tra schema khi khởi động
│   │   ├── exception/                # AppException, GlobalExceptionHandler
│   │   └── aspect/  util/
│   ├── src/main/resources/
│   │   ├── application.properties
│   │   └── catalog/                  # Ảnh gốc sản phẩm (phục vụ tại /catalog/**)
│   ├── src/test/java/                # Unit test và integration test
│   └── application-local.properties.example
├── FE/                               # Frontend React + Vite
│   ├── src/{pages,components,layouts,context,hooks,service,routes,utils,styles}
│   ├── tests/                        # Unit test FE (node --test)
│   └── e2e/                          # Playwright E2E
├── DB/
│   ├── phonenest_full.sql            # File hợp nhất: schema + migration + dữ liệu demo
│   ├── schema/  seed/  migrations/   # Script gốc và migration đánh số (kèm _rollback)
│   └── README.md                     # Hướng dẫn database chi tiết
├── docs/                             # Hướng dẫn cấu hình local, chính sách upload, ...
├── API_DOCUMENTATION.md              # Tài liệu REST API
└── HUONG_DAN_HAU_MAI_NHOM10.md       # Mô tả luồng hậu mãi
```

---

## Cài đặt và chạy

### 1. Yêu cầu

| Công cụ | Phiên bản |
|---|---|
| JDK | 21 trở lên |
| Maven | 3.9.x (repo không có Maven wrapper, có thể dùng Maven đi kèm IntelliJ) |
| Node.js / npm | Node 22.x / npm 10.x |
| MariaDB | ≥ 11.7 (khuyến nghị 12.x) |
| Ollama | Tùy chọn, cho tìm kiếm ngữ nghĩa và chat dự phòng |

### 2. Clone

```bash
git clone https://github.com/nhutdoan-code/N10_WWW_Project.git
cd N10_WWW_Project
```

### 3. Tạo database

Import `DB/phonenest_full.sql` vào một database **trống** (file tự dừng nếu database đã có bảng):

```bash
mariadb -h 127.0.0.1 -P 3307 -u root -p -e "CREATE DATABASE BanDienThoai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
mariadb -h 127.0.0.1 -P 3307 -u root -p BanDienThoai < DB/phonenest_full.sql
```

Database đang dùng thì **không import lại**: sao lưu rồi chạy các migration còn thiếu theo thứ tự trong [`DB/README.md`](DB/README.md). Hibernate chạy với `ddl-auto=none`, nên mọi thay đổi schema đều phải có migration.

### 4. Cấu hình backend

```bash
cd BE/phonenest
cp application-local.properties.example application-local.properties   # đã .gitignore, không commit
```

Điền tối thiểu `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET` và `GEMINI_API_KEY` (xem [Biến môi trường](#biến-môi-trường)).

### 5. Chạy backend (cổng 8080)

```bash
cd BE/phonenest
mvn spring-boot:run
```

Khi khởi động, backend kiểm tra schema và dừng với thông báo `SCHEMA_CHECK FAILED` nếu database thiếu migration.

### 6. Chạy frontend (cổng 5173)

```bash
cd FE
npm install
npm run dev
```

Mở http://localhost:5173. Vite tự chuyển `/api`, `/uploads`, `/catalog` sang `localhost:8080`.

### 7. (Tùy chọn) Ollama cho AI cục bộ

```bash
ollama pull bge-m3        # embedding cho tìm kiếm ngữ nghĩa
ollama pull qwen2.5:7b    # chat dự phòng khi Gemini lỗi
```

Ollama chạy mặc định ở `http://127.0.0.1:11434`. Nếu Ollama tắt, tìm kiếm tự chuyển về tìm theo từ khóa, ứng dụng vẫn chạy bình thường.

---

## Biến môi trường

Backend đọc theo thứ tự: biến môi trường → `BE/phonenest/application-local.properties` → giá trị mặc định trong `application.properties`. **Không commit mật khẩu, secret hay API key.**

| Biến | Bắt buộc | Mô tả |
|---|:-:|---|
| `DB_URL` | nên đặt | Mặc định `jdbc:mariadb://localhost:3306/BanDienThoai` |
| `DB_USERNAME` / `DB_PASSWORD` | có | Tài khoản database (nên dùng tài khoản riêng, không dùng `root`) |
| `JWT_SECRET` | có | Chuỗi ngẫu nhiên ≥ 32 ký tự; thiếu thì ứng dụng không khởi động |
| `JWT_EXPIRATION` | không | Thời hạn token (ms), mặc định 86400000 (1 ngày) |
| `GEMINI_API_KEY` | có | Key Google AI Studio cho ChatBox |
| `GEMINI_MODEL` | không | Mặc định `gemini-3.8-flash` |
| `OLLAMA_BASE_URL`, `OLLAMA_MODEL`, `OLLAMA_CHAT_MODEL` | không | Mặc định `http://127.0.0.1:11434`, `bge-m3`, `qwen2.5:7b` |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `APP_MAIL_FROM` | khi gửi OTP | SMTP (mặc định Gmail, cổng 587) |
| `MOMO_PARTNER_CODE`, `MOMO_ACCESS_KEY`, `MOMO_SECRET_KEY`, `MOMO_REDIRECT_URL`, `MOMO_IPN_URL` | khi dùng MoMo | Thông tin merchant sandbox; IPN phải là URL HTTPS công khai |
| `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET`, `VNPAY_RETURN_URL`, `VNPAY_IPN_URL`, `VNPAY_SERVER_IP` | khi dùng VNPay | Thông tin merchant sandbox VNPay |
| `TRACKING_RETENTION_DAYS` | không | Số ngày giữ dữ liệu hành vi, mặc định 90 |

Chi tiết và cách test thanh toán sandbox: [`docs/HUONG_DAN_CAU_HINH_LOCAL.md`](docs/HUONG_DAN_CAU_HINH_LOCAL.md).

---

## Tài khoản demo

Có sẵn trong `DB/phonenest_full.sql`:

| Vai trò | Email | Mật khẩu |
|---|---|---|
| Admin | `admin@phonenest.vn` | `Admin@123` |
| Khách hàng | `khach1@phonenest.vn`, `khach2@phonenest.vn` | `Khach@123` |
| Khách vãng lai | không cần đăng nhập (giỏ hàng lưu ở trình duyệt) | – |

Voucher demo: `GIAM150K`, `GIAM400K`, `GIAM800K`, `NEST5`, `FLAGSHIP7`, `KHACHMOI150K`, `FREESHIP`, `SHIP50`; `HETHAN20` cố ý hết hạn để thử.

---

## Phân quyền API

Xác thực bằng header `Authorization: Bearer <token>`. Vai trò lấy từ database (có trong bảng `QuanTriVien` → `ADMIN`, ngược lại → `CUSTOMER`); tài khoản bị khóa mất quyền ngay, không phải chờ token hết hạn.

| Đường dẫn | Khách vãng lai | Khách hàng | Admin |
|---|:-:|:-:|:-:|
| `/api/auth/**`, `/api/search/**`, `GET /api/products/**`, `GET /api/categories` | ✔ | ✔ | ✔ |
| `/api/customer/**`, `/api/notifications/**` | ✘ | ✔ | ✘ |
| `/api/chat/**` | ✘ | ✔ | ✔ |
| `/api/admin/**` | ✘ | ✘ | ✔ |

Chưa đăng nhập trả `401`, sai vai trò trả `403`. Lỗi có dạng `{ "message": "...", "code": "..." }`. Danh sách endpoint đầy đủ: [`API_DOCUMENTATION.md`](API_DOCUMENTATION.md).

---

## Kiểm thử

```bash
# Backend: unit test (Mockito, không cần database)
cd BE/phonenest
mvn test
mvn test -Dtest=CheckoutIdempotencyServiceTest        # chạy một lớp

# Frontend: unit test
cd FE
npm test
```

- Integration test (`*IntegrationTest`) chỉ chạy khi đặt `PHONENEST_IT_DB_URL`, và chỉ chấp nhận database tên `phonenest_it_*` trên localhost. Tạo bản sao bằng `DB/tests/create_it_clone.sh`. **Không** chạy test trên database chính.
- E2E Playwright: xem [`FE/e2e/README.md`](FE/e2e/README.md).

---

## Tài liệu liên quan

| Tài liệu | Nội dung |
|---|---|
| [`API_DOCUMENTATION.md`](API_DOCUMENTATION.md) | Tài liệu REST API |
| [`DB/README.md`](DB/README.md) | Cấu trúc database, thứ tự migration, cách import an toàn |
| [`docs/HUONG_DAN_CAU_HINH_LOCAL.md`](docs/HUONG_DAN_CAU_HINH_LOCAL.md) | Cấu hình môi trường local, MoMo/VNPay sandbox |
| [`HUONG_DAN_HAU_MAI_NHOM10.md`](HUONG_DAN_HAU_MAI_NHOM10.md) | Luồng đổi trả, bảo hành, khiếu nại |
| [`docs/CHINH_SACH_UPLOAD_MO_COI.md`](docs/CHINH_SACH_UPLOAD_MO_COI.md) | Chính sách dọn ảnh upload không còn dùng |

---

## Quy trình làm việc với Git

- Mỗi thành viên làm trên nhánh riêng (`Doan`, `HuyHoang`, `QuocLuu`, `CongHoang`, `Phuc`) hoặc nhánh tính năng (`feature/*`, `fix/*`).
- Gộp vào `main` qua Pull Request; nhóm trưởng review, xử lý xung đột và chạy lại test trước khi merge.
- Commit message theo dạng `feat: ...`, `fix(<phạm vi>): ...`, `chore: ...`.
- Thay đổi schema phải kèm file migration đánh số tiếp theo (và file `_rollback`) trong `DB/migrations/`, đồng thời cập nhật `DB/phonenest_full.sql`.
