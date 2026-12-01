package nhom10.phonenest.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import nhom10.phonenest.entity.ChiTietDoiTra;
import nhom10.phonenest.entity.DonHang;
import nhom10.phonenest.entity.KhachHang;
import nhom10.phonenest.entity.ThanhToan;
import nhom10.phonenest.entity.YeuCauDoiTra;
import nhom10.phonenest.enums.PhuongThucTt;
import nhom10.phonenest.enums.TrangThaiDonHang;
import nhom10.phonenest.enums.TrangThaiThanhToan;
import nhom10.phonenest.repository.DonHangRepository;
import nhom10.phonenest.repository.ThanhToanRepository;
import nhom10.phonenest.repository.YeuCauDoiTraRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Luồng hoàn tiền VNPay end-to-end với một máy chủ VNPay giả (refund + querydr):
 * VNPay từ chối thì không bị kẹt "đang hoàn", trạng thái chờ được tra cứu bằng querydr
 * (không gửi lại lệnh hoàn trùng mã), và gửi lại luôn dùng mã yêu cầu mới.
 */
class VnPayRefundFlowTest {
    private static final String TMN_CODE = "TESTTMNC";
    private static final String HASH_SECRET = "TEST_HASH_SECRET";
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final ObjectMapper json = new ObjectMapper();
    private final List<Map<String, String>> requests = new CopyOnWriteArrayList<>();
    private Function<Map<String, String>, String> vnPay;
    private String contentType = "application/json";
    private HttpServer server;

    private ThanhToanRepository thanhToanRepository;
    private YeuCauDoiTraRepository yeuCauDoiTraRepository;
    private VnPayPaymentService service;
    private DonHang order;
    private ThanhToan payment;

    @BeforeEach
    void setUp() throws Exception {
        DonHangRepository donHangRepository = mock(DonHangRepository.class);
        thanhToanRepository = mock(ThanhToanRepository.class);
        yeuCauDoiTraRepository = mock(YeuCauDoiTraRepository.class);
        service = new VnPayPaymentService(donHangRepository, thanhToanRepository, mock(DonHangService.class),
                mock(ThongBaoService.class), mock(CheckoutPaymentSessionService.class),
                mock(NhatKyHoatDongService.class), yeuCauDoiTraRepository);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/transaction", exchange -> {
            Map<String, String> request = json.readValue(exchange.getRequestBody(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, String.class));
            requests.add(request);
            String body = vnPay.apply(request);
            if (body == null) { // mô phỏng mất kết nối
                exchange.close();
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        ReflectionTestUtils.setField(service, "tmnCode", TMN_CODE);
        ReflectionTestUtils.setField(service, "hashSecret", HASH_SECRET);
        ReflectionTestUtils.setField(service, "refundEndpoint",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/transaction");
        ReflectionTestUtils.setField(service, "serverIp", "203.0.113.8");
        ReflectionTestUtils.setField(service, "connectTimeoutMs", 2000);
        ReflectionTestUtils.setField(service, "readTimeoutMs", 3000);

        KhachHang customer = new KhachHang();
        customer.setMaKh("KH001");
        order = new DonHang();
        order.setMaDonHang("DH001");
        order.setKhachHang(customer);
        order.setTongThanhToan(new BigDecimal("1000000"));
        order.setTrangThai(TrangThaiDonHang.DA_HUY);

        payment = new ThanhToan();
        payment.setMaThanhToan("TT001");
        payment.setDonHang(order);
        payment.setPhuongThuc(PhuongThucTt.CHUYEN_KHOAN);
        payment.setSoTien(new BigDecimal("1000000"));
        payment.setMaGiaoDich("TT001");
        payment.setMaGiaoDichNganHang("14512345");
        payment.setNgayTao(LocalDateTime.of(2026, 11, 27, 17, 0));
        payment.setNgayTaoGiaoDichVnPay(LocalDateTime.of(2026, 11, 27, 18, 30));
        payment.setTrangThai(TrangThaiThanhToan.CAN_HOAN_TIEN);

        when(donHangRepository.findByIdForUpdate("DH001")).thenReturn(Optional.of(order));
        when(thanhToanRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001")).thenReturn(List.of(payment));
        when(thanhToanRepository.findByMaGiaoDichForUpdate("TT001")).thenReturn(Optional.of(payment));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    // ---------------- Hoàn tiền đơn đã hủy (toàn phần) ----------------

    @Test
    @DisplayName("VNPay từ chối (mã 91, phản hồi không ký) -> CAN_HOAN_TIEN kèm lý do, không kẹt ở 'đang hoàn'")
    void rejectedRefundIsNotStuck() {
        vnPay = req -> body(Map.of("vnp_ResponseCode", "91", "vnp_Message", "Transaction not found",
                "vnp_Command", "refund"));

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(payment.getTrangThai()).isEqualTo(TrangThaiThanhToan.CAN_HOAN_TIEN);
        assertThat(result.message()).contains("mã 91").contains("Không tìm thấy giao dịch").contains("gửi lại");
    }

    @Test
    @DisplayName("Gửi lại sau khi bị từ chối: mã yêu cầu (vnp_RequestId) mới, ngày tạo mới")
    void resendUsesNewRequestId() {
        vnPay = req -> body(Map.of("vnp_ResponseCode", "97", "vnp_Message", "Invalid Checksum", "vnp_Command", "refund"));
        service.refundPendingPayment("DH001", "ADMIN1");
        vnPay = req -> signedRefund(req, "00", "00", "REFUND_TXN_9");

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("DA_HOAN_TIEN");
        assertThat(payment.getMaGiaoDichHoanVnPay()).isEqualTo("REFUND_TXN_9");
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).get("vnp_RequestId")).isNotEqualTo(requests.get(1).get("vnp_RequestId"));
        assertThat(requests).allMatch(r -> "refund".equals(r.get("vnp_Command")));
    }

    @Test
    @DisplayName("Mã 94 (yêu cầu đang xử lý) -> giữ DANG_HOAN_TIEN; lần bấm sau tra cứu querydr, không gửi lệnh hoàn lần 2")
    void pendingRefundIsCheckedByQuerydrNotResent() throws Exception {
        vnPay = req -> body(Map.of("vnp_ResponseCode", "94", "vnp_Command", "refund", "vnp_Message", "Duplicate"));
        var first = service.refundPendingPayment("DH001", "ADMIN1");
        assertThat(first.status()).isEqualTo("DANG_HOAN_TIEN");

        vnPay = req -> signedQuery(req, "02", "00");
        var second = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(second.status()).isEqualTo("DA_HOAN_TIEN");
        assertThat(payment.getMaGiaoDichHoanVnPay()).isEqualTo(payment.getMaYeuCauHoanVnPay());
        assertThat(requests).extracting(r -> r.get("vnp_Command")).containsExactly("refund", "querydr");
        Map<String, String> query = requests.get(1);
        assertThat(query)
                .containsEntry("vnp_TxnRef", "TT001")
                .containsEntry("vnp_TransactionDate", "20261127183000")
                .containsEntry("vnp_TransactionNo", "14512345")
                .containsEntry("vnp_IpAddr", "203.0.113.8");
        assertThat(query.get("vnp_SecureHash")).isEqualTo(hmac(String.join("|", query.get("vnp_RequestId"), "2.1.0",
                "querydr", TMN_CODE, "TT001", query.get("vnp_TransactionDate"), query.get("vnp_CreateDate"),
                query.get("vnp_IpAddr"), query.get("vnp_OrderInfo"))));
    }

    @Test
    @DisplayName("Đang hoàn nhưng querydr xác nhận chưa hoàn (quá 2 phút) -> CAN_HOAN_TIEN để gửi lại")
    void pendingButNotRefundedBecomesResendable() {
        markOrderRefundPending(LocalDateTime.now(VN).minusMinutes(10));
        vnPay = req -> signedQuery(req, "01", "00");

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(result.message()).contains("chưa được hoàn");
        assertThat(requests).extracting(r -> r.get("vnp_Command")).containsExactly("querydr");
    }

    @Test
    @DisplayName("querydr trả 99 Unexpected error -> không kẹt: chuyển CAN_HOAN_TIEN, bấm lại thì gửi lệnh hoàn mới và hoàn được")
    void querydrUnexpectedErrorAllowsResendingRefund() {
        markOrderRefundPending(LocalDateTime.now(VN).minusMinutes(10));
        vnPay = req -> body(Map.of("vnp_ResponseCode", "99", "vnp_Message", "Unexpected error", "vnp_Command", "querydr"));

        var checked = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(checked.status()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(checked.message()).contains("mã 99").contains("gửi lại");

        vnPay = req -> signedRefund(req, "00", "00", "REFUND_TXN_99");
        var resent = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(resent.status()).isEqualTo("DA_HOAN_TIEN");
        assertThat(requests).extracting(r -> r.get("vnp_Command")).containsExactly("querydr", "refund");
        assertThat(requests.get(1).get("vnp_RequestId")).isNotEqualTo("RFPENDING");
    }

    @Test
    @DisplayName("querydr trả 99 ngay sau khi vừa gửi lệnh hoàn (< 2 phút) -> vẫn chờ, chưa cho gửi lại")
    void querydrErrorRightAfterSendingKeepsPending() {
        markOrderRefundPending(LocalDateTime.now(VN).minusSeconds(30));
        vnPay = req -> body(Map.of("vnp_ResponseCode", "99", "vnp_Message", "Unexpected error", "vnp_Command", "querydr"));

        assertThat(service.refundPendingPayment("DH001", "ADMIN1").status()).isEqualTo("DANG_HOAN_TIEN");
    }

    @Test
    @DisplayName("Trả hàng kẹt từ trước (querydr 99) -> chuyển CAN_HOAN_TIEN để gửi lại yêu cầu hoàn VNPay")
    void stuckReturnWithQuerydrErrorBecomesResendable() {
        payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
        YeuCauDoiTra request = returnRequest("YC1", "400000");
        request.setTrangThaiHoanVnPay("DANG_HOAN_TIEN");
        request.setMaYeuCauHoanVnPay("RFOLDREQUEST");
        request.setNgayYeuCauHoanVnPay(LocalDateTime.now(VN).minusHours(3));
        when(yeuCauDoiTraRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001")).thenReturn(List.of(request));
        vnPay = req -> body(Map.of("vnp_ResponseCode", "99", "vnp_Message", "Unexpected error", "vnp_Command", "querydr"));

        var result = service.refundReturn(request, new BigDecimal("400000"), "ADMIN1");

        assertThat(result.status()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(request.getTrangThaiHoanVnPay()).isEqualTo("CAN_HOAN_TIEN");
    }

    @Test
    @DisplayName("Vừa gửi lệnh hoàn (< 2 phút) mà querydr chưa thấy -> vẫn chờ, không cho gửi lại vội")
    void justSentRefundIsNotTreatedAsFailed() {
        markOrderRefundPending(LocalDateTime.now(VN).minusSeconds(20));
        vnPay = req -> signedQuery(req, "01", "00");

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("DANG_HOAN_TIEN");
    }

    @Test
    @DisplayName("Thành công nhưng sai chữ ký -> không ghi nhận đã hoàn, chờ tra cứu")
    void forgedSuccessIsNotAccepted() {
        vnPay = req -> {
            Map<String, String> response = new LinkedHashMap<>(json.convertValue(
                    readJson(signedRefund(req, "00", "00", "REFUND_TXN_1")), Map.class));
            response.put("vnp_SecureHash", "deadbeef");
            return write(response);
        };

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("DANG_HOAN_TIEN");
        assertThat(payment.getMaGiaoDichHoanVnPay()).isNull();
    }

    @Test
    @DisplayName("VNPay trả Content-Type text/plain vẫn đọc được kết quả")
    void textPlainResponseIsParsed() {
        contentType = "text/plain;charset=UTF-8";
        vnPay = req -> signedRefund(req, "00", "00", "REFUND_TXN_2");

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("DA_HOAN_TIEN");
    }

    @Test
    @DisplayName("Mất kết nối khi gửi lệnh hoàn -> giữ DANG_HOAN_TIEN (chưa rõ kết quả), không gửi lại mù")
    void networkFailureKeepsPending() {
        vnPay = req -> null;

        var result = service.refundPendingPayment("DH001", "ADMIN1");

        assertThat(result.status()).isEqualTo("DANG_HOAN_TIEN");
        assertThat(result.message()).contains("kiểm tra trạng thái");
    }

    @Test
    @DisplayName("querydr ký kèm vnp_PromotionCode/Amount vẫn xác thực được chữ ký")
    void querydrSignatureWithPromotionFields() {
        markOrderRefundPending(LocalDateTime.now(VN).minusMinutes(10));
        vnPay = req -> {
            Map<String, String> response = queryResponse(req, "02", "00");
            response.put("vnp_PromotionCode", "");
            response.put("vnp_PromotionAmount", "");
            response.put("vnp_SecureHash", hmac(responseData(response) + "||"));
            return write(response);
        };

        assertThat(service.refundPendingPayment("DH001", "ADMIN1").status()).isEqualTo("DA_HOAN_TIEN");
    }

    // ---------------- Hoàn tiền trả hàng (một phần) ----------------

    @Test
    @DisplayName("Trả hàng: VNPay từ chối -> CAN_HOAN_TIEN (gửi lại được), thông báo không vượt 500 ký tự")
    void returnRefundRejected() {
        payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
        YeuCauDoiTra request = returnRequest("YC1", "400000");
        when(yeuCauDoiTraRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001")).thenReturn(List.of(request));
        vnPay = req -> body(Map.of("vnp_ResponseCode", "02", "vnp_Command", "refund", "vnp_Message", "x".repeat(800)));

        var result = service.refundReturn(request, new BigDecimal("400000"), "ADMIN1");

        assertThat(result.status()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(result.message()).hasSizeLessThanOrEqualTo(500).contains("VNPAY_TMN_CODE");
        assertThat(request.getTrangThaiHoanVnPay()).isEqualTo("CAN_HOAN_TIEN");
        assertThat(requests.get(0)).containsEntry("vnp_TransactionType", "03").containsEntry("vnp_Amount", "40000000");
    }

    @Test
    @DisplayName("Trả hàng đang chờ: tra cứu querydr thấy đã hoàn -> DA_HOAN_TIEN, có mã đối soát và ngày hoàn")
    void returnPendingResolvedByQuery() {
        payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
        YeuCauDoiTra request = returnRequest("YC1", "400000");
        request.setTrangThaiHoanVnPay("DANG_HOAN_TIEN");
        request.setMaYeuCauHoanVnPay("RFOLDREQUEST");
        request.setNgayYeuCauHoanVnPay(LocalDateTime.now(VN).minusHours(1));
        request.setThongBaoHoanVnPay("Phản hồi VNPay không hợp lệ hoặc không khớp giao dịch; cần đối soát trước khi thử lại.");
        when(yeuCauDoiTraRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001")).thenReturn(List.of(request));
        vnPay = req -> signedQuery(req, "03", "00");

        var result = service.refundReturn(request, new BigDecimal("400000"), "ADMIN1");

        assertThat(result.status()).isEqualTo("DA_HOAN_TIEN");
        assertThat(result.transactionId()).isEqualTo("RFOLDREQUEST");
        assertThat(request.getNgayHoanTien()).isNotNull();
        assertThat(payment.getTrangThai()).isEqualTo(TrangThaiThanhToan.DA_THANH_TOAN); // mới hoàn một phần
        assertThat(requests).extracting(r -> r.get("vnp_Command")).containsExactly("querydr");
    }

    @Test
    @DisplayName("Trả hàng: hoàn đủ phần còn lại của giao dịch -> giao dịch gốc chuyển DA_HOAN_TIEN")
    void returnRefundCompletesPayment() {
        payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
        YeuCauDoiTra earlier = returnRequest("YC0", "600000");
        earlier.setNgayHoanTien(LocalDateTime.now(VN).minusDays(1));
        YeuCauDoiTra request = returnRequest("YC1", "400000");
        when(yeuCauDoiTraRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001"))
                .thenReturn(List.of(request, earlier));
        vnPay = req -> signedRefund(req, "00", "00", "REFUND_TXN_3");

        var result = service.refundReturn(request, new BigDecimal("400000"), "ADMIN1");

        assertThat(result.status()).isEqualTo("DA_HOAN_TIEN");
        assertThat(payment.getTrangThai()).isEqualTo(TrangThaiThanhToan.DA_HOAN_TIEN);
    }

    @Test
    @DisplayName("Trả hàng: đã có lần hoàn một phần trước đó, querydr 03/00 không phân biệt được -> chưa ghi nhận vội")
    void ambiguousPartialRefundStaysPending() {
        payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
        YeuCauDoiTra earlier = returnRequest("YC0", "300000");
        earlier.setNgayHoanTien(LocalDateTime.now(VN).minusDays(1));
        YeuCauDoiTra request = returnRequest("YC1", "400000");
        request.setTrangThaiHoanVnPay("DANG_HOAN_TIEN");
        request.setMaYeuCauHoanVnPay("RFOLDREQUEST");
        request.setNgayYeuCauHoanVnPay(LocalDateTime.now(VN).minusHours(1));
        when(yeuCauDoiTraRepository.findByDonHangMaDonHangOrderByNgayTaoDesc("DH001"))
                .thenReturn(List.of(request, earlier));
        vnPay = req -> signedQuery(req, "03", "00");

        var result = service.refundReturn(request, new BigDecimal("400000"), "ADMIN1");

        assertThat(result.status()).isEqualTo("DANG_HOAN_TIEN");
        assertThat(request.getNgayHoanTien()).isNull();
    }

    // ---------------- helpers ----------------

    private void markOrderRefundPending(LocalDateTime requestedAt) {
        payment.setTrangThai(TrangThaiThanhToan.DANG_HOAN_TIEN);
        payment.setMaYeuCauHoanVnPay("RFPENDING");
        payment.setNgayYeuCauHoanVnPay(requestedAt);
        payment.setNguoiYeuCauHoanVnPay("ADMIN1");
    }

    private YeuCauDoiTra returnRequest(String id, String amount) {
        YeuCauDoiTra request = new YeuCauDoiTra();
        request.setMaYeuCau(id);
        request.setDonHang(order);
        ChiTietDoiTra line = new ChiTietDoiTra();
        line.setMaChiTietDoiTra(id + "-1");
        line.setYeuCau(request);
        line.setSoTienHoan(new BigDecimal(amount));
        request.setChiTiet(new ArrayList<>(List.of(line)));
        return request;
    }

    private String signedRefund(Map<String, String> req, String code, String status, String refundTxn) {
        Map<String, String> response = new LinkedHashMap<>();
        response.put("vnp_ResponseId", "RESP1");
        response.put("vnp_Command", "refund");
        response.put("vnp_ResponseCode", code);
        response.put("vnp_Message", "Success");
        response.put("vnp_TmnCode", TMN_CODE);
        response.put("vnp_TxnRef", req.get("vnp_TxnRef"));
        response.put("vnp_Amount", req.get("vnp_Amount"));
        response.put("vnp_BankCode", "NCB");
        response.put("vnp_PayDate", "20261128100000");
        response.put("vnp_TransactionNo", refundTxn);
        response.put("vnp_TransactionType", req.get("vnp_TransactionType"));
        response.put("vnp_TransactionStatus", status);
        response.put("vnp_OrderInfo", req.get("vnp_OrderInfo"));
        response.put("vnp_SecureHash", hmac(responseData(response)));
        return write(response);
    }

    private Map<String, String> queryResponse(Map<String, String> req, String type, String status) {
        assertThat(req.get("vnp_Command")).isEqualTo("querydr");
        Map<String, String> response = new LinkedHashMap<>();
        response.put("vnp_ResponseId", "RESPQ");
        response.put("vnp_Command", "querydr");
        response.put("vnp_ResponseCode", "00");
        response.put("vnp_Message", "QueryDR Success");
        response.put("vnp_TmnCode", TMN_CODE);
        response.put("vnp_TxnRef", req.get("vnp_TxnRef"));
        response.put("vnp_Amount", "100000000");
        response.put("vnp_BankCode", "NCB");
        response.put("vnp_PayDate", "20261127183500");
        response.put("vnp_TransactionNo", "14512345");
        response.put("vnp_TransactionType", type);
        response.put("vnp_TransactionStatus", status);
        response.put("vnp_OrderInfo", "Thanh toan don hang DH001");
        return response;
    }

    private String signedQuery(Map<String, String> req, String type, String status) {
        Map<String, String> response = queryResponse(req, type, status);
        response.put("vnp_SecureHash", hmac(responseData(response)));
        return write(response);
    }

    private static String responseData(Map<String, String> r) {
        return String.join("|", r.get("vnp_ResponseId"), r.get("vnp_Command"), r.get("vnp_ResponseCode"),
                r.get("vnp_Message"), r.get("vnp_TmnCode"), r.get("vnp_TxnRef"), r.get("vnp_Amount"),
                r.get("vnp_BankCode"), r.get("vnp_PayDate"), r.get("vnp_TransactionNo"),
                r.get("vnp_TransactionType"), r.get("vnp_TransactionStatus"), r.get("vnp_OrderInfo"));
    }

    private String body(Map<String, String> response) {
        return write(response);
    }

    private String write(Map<String, String> response) {
        try {
            return json.writeValueAsString(response);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Object readJson(String text) {
        try {
            return json.readValue(text, Map.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(HASH_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            StringBuilder hex = new StringBuilder();
            for (byte b : mac.doFinal(data.getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
