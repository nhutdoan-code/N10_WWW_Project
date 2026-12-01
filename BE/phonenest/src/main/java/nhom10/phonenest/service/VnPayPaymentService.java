package nhom10.phonenest.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nhom10.phonenest.dto.PaymentStatusDto;
import nhom10.phonenest.dto.VnPayIpnResponse;
import nhom10.phonenest.dto.VnPayPaymentDto;
import nhom10.phonenest.dto.VnPayRefundStatusDto;
import nhom10.phonenest.entity.DonHang;
import nhom10.phonenest.entity.ChiTietDoiTra;
import nhom10.phonenest.entity.ThanhToan;
import nhom10.phonenest.entity.YeuCauDoiTra;
import nhom10.phonenest.enums.HanhDongAudit;
import nhom10.phonenest.enums.LoaiDoiTuongAudit;
import nhom10.phonenest.enums.PhuongThucTt;
import nhom10.phonenest.enums.TrangThaiDonHang;
import nhom10.phonenest.enums.TrangThaiThanhToan;
import nhom10.phonenest.exception.AppException;
import nhom10.phonenest.repository.DonHangRepository;
import nhom10.phonenest.repository.ThanhToanRepository;
import nhom10.phonenest.repository.YeuCauDoiTraRepository;
import nhom10.phonenest.util.IdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class VnPayPaymentService {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VNPAY_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final DonHangRepository donHangRepository;
    private final ThanhToanRepository thanhToanRepository;
    private final DonHangService donHangService;
    private final ThongBaoService thongBaoService;
    private final CheckoutPaymentSessionService checkoutPaymentSessionService;
    private final NhatKyHoatDongService nhatKyHoatDongService;
    private final YeuCauDoiTraRepository yeuCauDoiTraRepository;

    @Value("${vnpay.endpoint:https://sandbox.vnpayment.vn/paymentv2/vpcpay.html}")
    private String endpoint;
    @Value("${vnpay.tmn-code:}")
    private String tmnCode;
    @Value("${vnpay.hash-secret:}")
    private String hashSecret;
    @Value("${vnpay.return-url:http://localhost:8080/api/payment/vnpay/return}")
    private String returnUrl;
    @Value("${vnpay.frontend-return-url:http://localhost:5173/orders}")
    private String frontendReturnUrl;
    @Value("${vnpay.refund-endpoint:https://sandbox.vnpayment.vn/merchant_webapi/api/transaction}")
    private String refundEndpoint;
    @Value("${vnpay.server-ip:127.0.0.1}")
    private String serverIp;
    @Value("${vnpay.connect-timeout-ms:5000}")
    private int connectTimeoutMs;
    @Value("${vnpay.read-timeout-ms:15000}")
    private int readTimeoutMs;

    public VnPayPaymentDto create(String maKh, String maDonHang, String clientIp) {
        requireConfigured();
        DonHang order = donHangRepository.findByIdForUpdate(maDonHang)
                .filter(d -> d.getKhachHang().getMaKh().equals(maKh))
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"));
        if (order.getTrangThai() == TrangThaiDonHang.DA_HUY) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Đơn hàng đã bị hủy, không thể tạo thanh toán");
        }
        if (order.getTrangThai() == TrangThaiDonHang.DA_GIAO) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Đơn hàng đã hoàn thành, không thể tạo thanh toán");
        }

        List<ThanhToan> payments = thanhToanRepository
                .findByDonHangMaDonHangOrderByNgayTaoDesc(maDonHang);
        if (payments.isEmpty() || payments.get(0).getPhuongThuc() != PhuongThucTt.CHUYEN_KHOAN) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Đơn hàng không dùng thanh toán VNPay");
        }
        if (payments.stream().anyMatch(p -> p.getTrangThai() == TrangThaiThanhToan.DA_THANH_TOAN
                || p.getTrangThai() == TrangThaiThanhToan.CAN_HOAN_TIEN
                || p.getTrangThai() == TrangThaiThanhToan.DA_HOAN_TIEN)) {
            throw new AppException(HttpStatus.CONFLICT, "Đơn hàng đã có giao dịch thanh toán thành công");
        }

        ThanhToan payment = payments.get(0);
        if (payment.getMaGiaoDich() != null
                && payment.getTrangThai() != TrangThaiThanhToan.THAT_BAI
                && payment.getTrangThai() != TrangThaiThanhToan.CHO_THANH_TOAN) {
            throw new AppException(HttpStatus.CONFLICT, "Không thể tạo giao dịch VNPay cho trạng thái thanh toán hiện tại");
        }
        if (payment.getMaGiaoDich() != null) {
            payment = new ThanhToan();
            payment.setMaThanhToan(IdGenerator.next("TT"));
            payment.setDonHang(order);
            payment.setPhuongThuc(PhuongThucTt.CHUYEN_KHOAN);
            payment.setSoTien(order.getTongThanhToan());
            payment.setNgayTao(LocalDateTime.now());
        }
        LocalDateTime now = LocalDateTime.now(VIETNAM_ZONE);
        payment.setNgayTaoGiaoDichVnPay(now);
        payment.setMaGiaoDich(payment.getMaThanhToan());
        payment.setTrangThai(TrangThaiThanhToan.CHO_THANH_TOAN);
        thanhToanRepository.saveAndFlush(payment);

        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Version", "2.1.0");
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", tmnCode);
        params.put("vnp_Amount", order.getTongThanhToan().movePointRight(2).toBigIntegerExact().toString());
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", payment.getMaGiaoDich());
        params.put("vnp_OrderInfo", "Thanh toan don hang " + order.getMaDonHang());
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", returnUrl);
        params.put("vnp_IpAddr", normalizeIp(clientIp));
        params.put("vnp_CreateDate", now.format(VNPAY_DATE));
        params.put("vnp_ExpireDate", now.plusMinutes(15).format(VNPAY_DATE));

        String query = encodeParams(params);
        String payUrl = endpoint + "?" + query + "&vnp_SecureHash=" + hmacSha512(query);
        return new VnPayPaymentDto(payment.getMaGiaoDich(), payUrl);
    }

    public VnPayPaymentDto createCheckoutPayment(String sessionId, BigDecimal amount, String clientIp) {
        return createCheckoutPayment(sessionId, amount, clientIp, LocalDateTime.now(VIETNAM_ZONE));
    }

    public VnPayPaymentDto createCheckoutPayment(
            String sessionId, BigDecimal amount, String clientIp, LocalDateTime createDate) {
        requireConfigured();
        LocalDateTime now = createDate == null ? LocalDateTime.now(VIETNAM_ZONE) : createDate;
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Version", "2.1.0");
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", tmnCode);
        params.put("vnp_Amount", amount.movePointRight(2).toBigIntegerExact().toString());
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", sessionId);
        params.put("vnp_OrderInfo", "Thanh toan PhoneNest checkout " + sessionId);
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", returnUrl);
        params.put("vnp_IpAddr", normalizeIp(clientIp));
        params.put("vnp_CreateDate", now.format(VNPAY_DATE));
        params.put("vnp_ExpireDate", now.plusMinutes(15).format(VNPAY_DATE));

        String query = encodeParams(params);
        String payUrl = endpoint + "?" + query + "&vnp_SecureHash=" + hmacSha512(query);
        return new VnPayPaymentDto(sessionId, payUrl);
    }

    public PaymentStatusDto status(String maKh, String maDonHang) {
        DonHang order = donHangRepository.findById(maDonHang)
                .filter(d -> d.getKhachHang().getMaKh().equals(maKh))
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"));
        ThanhToan payment = thanhToanRepository
                .findByDonHangMaDonHangOrderByNgayTaoDesc(order.getMaDonHang()).stream()
                .filter(p -> p.getPhuongThuc() == PhuongThucTt.CHUYEN_KHOAN)
                .findFirst()
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy giao dịch VNPay"));
        return new PaymentStatusDto(payment.getTrangThai().name(), payment.getMaGiaoDich());
    }

    @Transactional(readOnly = true)
    public VnPayRefundStatusDto refundStatus(String maDonHang) {
        ThanhToan payment = findVnPayPayment(maDonHang);
        return refundStatus(payment, payment.getTrangThai() == TrangThaiThanhToan.DANG_HOAN_TIEN
                ? "Đã gửi yêu cầu hoàn, đang chờ VNPay xác nhận. Bấm \"Kiểm tra trạng thái hoàn VNPay\" để tra cứu kết quả."
                : "");
    }

    /**
     * Hoàn toàn bộ giao dịch VNPay của đơn đã hủy.
     * <ul>
     *   <li>CAN_HOAN_TIEN: gửi lệnh hoàn mới (mỗi lần gửi dùng một vnp_RequestId mới).</li>
     *   <li>DANG_HOAN_TIEN: KHÔNG gửi lại lệnh hoàn (VNPay sẽ báo trùng - mã 94) mà tra cứu trạng thái thật
     *       bằng API querydr: đã hoàn -> DA_HOAN_TIEN, VNPay xác nhận chưa hoàn -> CAN_HOAN_TIEN để gửi lại.</li>
     * </ul>
     */
    public VnPayRefundStatusDto refundPendingPayment(String maDonHang, String adminId) {
        DonHang order = donHangRepository.findByIdForUpdate(maDonHang)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"));
        ThanhToan payment = findVnPayPayment(maDonHang);
        if (payment.getTrangThai() == TrangThaiThanhToan.DA_HOAN_TIEN) {
            return refundStatus(payment, "Giao dịch đã được hoàn tiền.");
        }
        if (payment.getTrangThai() == TrangThaiThanhToan.DANG_HOAN_TIEN) {
            requireRefundConfigured();
            requireRefundableReference(payment);
            ProviderResult result = queryRefundStatus(payment, false, payment.getNgayYeuCauHoanVnPay());
            return applyOrderRefundResult(payment, result);
        }
        if (payment.getTrangThai() != TrangThaiThanhToan.CAN_HOAN_TIEN) {
            throw new AppException(HttpStatus.CONFLICT, "Giao dịch VNPay không ở trạng thái cần hoàn tiền");
        }
        requireRefundConfigured();
        requireRefundableReference(payment);
        if (adminId == null || adminId.isBlank()) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Không xác định được Admin yêu cầu hoàn tiền");
        }

        String requestId = createRefundRequestId();
        String previousStatus = payment.getTrangThai().name();
        payment.setMaYeuCauHoanVnPay(requestId);
        payment.setMaGiaoDichHoanVnPay(null);
        payment.setNgayYeuCauHoanVnPay(LocalDateTime.now(VIETNAM_ZONE));
        payment.setNguoiYeuCauHoanVnPay(shorten(adminId, 245));
        payment.setTrangThai(TrangThaiThanhToan.DANG_HOAN_TIEN);
        thanhToanRepository.saveAndFlush(payment);
        nhatKyHoatDongService.ghi(
                HanhDongAudit.REFUND_PAYMENT,
                LoaiDoiTuongAudit.PAYMENT,
                payment.getMaThanhToan(),
                Map.of("trangThai", previousStatus),
                Map.of(
                        "trangThai", payment.getTrangThai().name(),
                        "maGiaoDich", payment.getMaGiaoDich(),
                        "maYeuCauHoanVnPay", requestId,
                        "soTienHoan", payment.getSoTien()));

        ProviderResult result = sendRefund(
                payment,
                requestId,
                payment.getSoTien(),
                "02",
                payment.getNguoiYeuCauHoanVnPay(),
                payment.getNgayYeuCauHoanVnPay(),
                "Hoan tien don hang " + order.getMaDonHang());
        return applyOrderRefundResult(payment, result);
    }

    private VnPayRefundStatusDto applyOrderRefundResult(ThanhToan payment, ProviderResult result) {
        switch (result.outcome()) {
            case SUCCESS -> {
                payment.setTrangThai(TrangThaiThanhToan.DA_HOAN_TIEN);
                payment.setMaGiaoDichHoanVnPay(refundReference(result, payment.getMaYeuCauHoanVnPay()));
                thanhToanRepository.save(payment);
                auditRefundStatus(payment, TrangThaiThanhToan.DANG_HOAN_TIEN);
                return refundStatus(payment, result.message());
            }
            case REJECTED -> {
                payment.setTrangThai(TrangThaiThanhToan.CAN_HOAN_TIEN);
                payment.setMaGiaoDichHoanVnPay(null);
                thanhToanRepository.save(payment);
                auditRefundStatus(payment, TrangThaiThanhToan.DANG_HOAN_TIEN);
                return refundStatus(payment, result.message() + RESEND_HINT);
            }
            default -> {
                // PROCESSING / UNKNOWN: giữ DANG_HOAN_TIEN, lần bấm sau sẽ tra cứu querydr (không gửi lệnh hoàn trùng).
                thanhToanRepository.save(payment);
                return refundStatus(payment, result.message());
            }
        }
    }

    /**
     * Hoàn tiền (toàn phần hoặc một phần) cho yêu cầu trả hàng của đơn thanh toán VNPay.
     * Yêu cầu đang ở DANG_HOAN_TIEN thì chỉ tra cứu trạng thái (querydr), không gửi lệnh hoàn lần hai.
     */
    public ReturnRefundResult refundReturn(
            YeuCauDoiTra returnRequest, BigDecimal amount, String adminId) {
        requireRefundConfigured();
        if (returnRequest == null || returnRequest.getDonHang() == null) {
            throw new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy yêu cầu đổi trả");
        }
        if (adminId == null || adminId.isBlank()) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Không xác định được Admin yêu cầu hoàn tiền");
        }
        ThanhToan candidate = thanhToanRepository
                .findByDonHangMaDonHangOrderByNgayTaoDesc(returnRequest.getDonHang().getMaDonHang()).stream()
                .filter(p -> p.getPhuongThuc() == PhuongThucTt.CHUYEN_KHOAN
                        && p.getTrangThai() == TrangThaiThanhToan.DA_THANH_TOAN
                        && p.getMaGiaoDich() != null)
                .findFirst()
                .orElseThrow(() -> new AppException(HttpStatus.CONFLICT,
                        "Không tìm thấy giao dịch VNPay đã thanh toán cho đơn hàng"));
        ThanhToan payment = thanhToanRepository.findByMaGiaoDichForUpdate(candidate.getMaGiaoDich())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND,
                        "Không tìm thấy giao dịch VNPay cần hoàn"));
        if (payment.getTrangThai() != TrangThaiThanhToan.DA_THANH_TOAN) {
            throw new AppException(HttpStatus.CONFLICT,
                    "Giao dịch VNPay không còn ở trạng thái đã thanh toán");
        }
        requireRefundableReference(payment);

        String amountText;
        try {
            if (amount == null || amount.signum() <= 0) throw new ArithmeticException();
            amountText = amount.movePointRight(2).toBigIntegerExact().toString();
        } catch (ArithmeticException ex) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Số tiền hoàn VNPay phải là số nguyên VND lớn hơn 0");
        }
        if (amountText.length() > 12) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Số tiền vượt giới hạn API hoàn tiền VNPay");
        }

        List<YeuCauDoiTra> returns = yeuCauDoiTraRepository
                .findByDonHangMaDonHangOrderByNgayTaoDesc(returnRequest.getDonHang().getMaDonHang());
        List<YeuCauDoiTra> otherRefunds = returns.stream()
                .filter(other -> !other.getMaYeuCau().equals(returnRequest.getMaYeuCau()))
                .filter(other -> other.getNgayHoanTien() != null
                        || "DANG_HOAN_TIEN".equals(other.getTrangThaiHoanVnPay()))
                .toList();
        BigDecimal reserved = otherRefunds.stream()
                .flatMap(other -> other.getChiTiet().stream())
                .map(ChiTietDoiTra::getSoTienHoan)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        boolean pending = "DANG_HOAN_TIEN".equals(returnRequest.getTrangThaiHoanVnPay())
                && returnRequest.getMaYeuCauHoanVnPay() != null;
        if (pending) {
            // Đã gửi lệnh hoàn trước đó: tra cứu kết quả thật, tuyệt đối không gửi lệnh hoàn thứ hai.
            boolean earlierPartialRefund = otherRefunds.stream().anyMatch(other -> other.getNgayHoanTien() != null);
            ProviderResult result = queryRefundStatus(payment, earlierPartialRefund,
                    returnRequest.getNgayYeuCauHoanVnPay());
            return applyReturnRefundResult(returnRequest, payment, result, reserved, amount);
        }

        boolean missingPriorAmount = otherRefunds.stream()
                .flatMap(other -> other.getChiTiet().stream())
                .anyMatch(item -> item.getSoTienHoan() == null);
        if (missingPriorAmount) {
            throw new AppException(HttpStatus.CONFLICT,
                    "Cần đối soát số tiền của giao dịch hoàn trước đó trước khi gửi yêu cầu VNPay mới");
        }
        if (reserved.add(amount).compareTo(payment.getSoTien()) > 0) {
            throw new AppException(HttpStatus.CONFLICT,
                    "Tổng tiền hoàn VNPay vượt số tiền giao dịch sau khi tính các yêu cầu hoàn khác");
        }
        if (otherRefunds.stream().anyMatch(other -> "DANG_HOAN_TIEN".equals(other.getTrangThaiHoanVnPay()))) {
            throw new AppException(HttpStatus.CONFLICT,
                    "Đang có một yêu cầu hoàn VNPay khác của đơn này chờ VNPay xác nhận; kiểm tra trạng thái yêu cầu đó trước");
        }

        // Mỗi lần gửi lệnh hoàn dùng mã yêu cầu + thời điểm tạo mới (VNPay từ chối vnp_RequestId trùng).
        String requestId = createRefundRequestId();
        LocalDateTime requestDate = LocalDateTime.now(VIETNAM_ZONE);
        returnRequest.setMaYeuCauHoanVnPay(requestId);
        returnRequest.setNgayYeuCauHoanVnPay(requestDate);
        returnRequest.setNguoiYeuCauHoanVnPay(shorten(adminId, 245));
        returnRequest.setHinhThucHoanTien("VNPAY");
        returnRequest.setTrangThaiHoanVnPay("DANG_HOAN_TIEN");
        returnRequest.setThongBaoHoanVnPay("Đang gửi yêu cầu hoàn tiền qua VNPay.");
        yeuCauDoiTraRepository.saveAndFlush(returnRequest);

        String transactionType = amount.compareTo(payment.getSoTien()) == 0 ? "02" : "03";
        ProviderResult result = sendRefund(payment, requestId, amount, transactionType,
                returnRequest.getNguoiYeuCauHoanVnPay(), requestDate,
                "Hoan tien doi tra " + returnRequest.getMaYeuCau());
        return applyReturnRefundResult(returnRequest, payment, result, reserved, amount);
    }

    public record ReturnRefundResult(String status, String transactionId, String message) {}

    private ReturnRefundResult applyReturnRefundResult(
            YeuCauDoiTra returnRequest, ThanhToan payment, ProviderResult result,
            BigDecimal reserved, BigDecimal amount) {
        switch (result.outcome()) {
            case SUCCESS -> {
                String reference = refundReference(result, returnRequest.getMaYeuCauHoanVnPay());
                String message = shorten(result.message(), 500);
                returnRequest.setTrangThaiHoanVnPay("DA_HOAN_TIEN");
                returnRequest.setMaGiaoDichHoanTien(reference);
                returnRequest.setNgayHoanTien(LocalDateTime.now(VIETNAM_ZONE));
                returnRequest.setThongBaoHoanVnPay(message);
                if (reserved.add(amount).compareTo(payment.getSoTien()) >= 0) {
                    payment.setTrangThai(TrangThaiThanhToan.DA_HOAN_TIEN);
                    thanhToanRepository.save(payment);
                }
                yeuCauDoiTraRepository.save(returnRequest);
                return new ReturnRefundResult("DA_HOAN_TIEN", reference, message);
            }
            case REJECTED -> {
                String message = shorten(result.message() + RESEND_HINT, 500);
                returnRequest.setTrangThaiHoanVnPay("CAN_HOAN_TIEN");
                returnRequest.setThongBaoHoanVnPay(message);
                yeuCauDoiTraRepository.save(returnRequest);
                return new ReturnRefundResult("CAN_HOAN_TIEN", null, message);
            }
            default -> {
                String message = shorten(result.message(), 500);
                returnRequest.setTrangThaiHoanVnPay("DANG_HOAN_TIEN");
                returnRequest.setThongBaoHoanVnPay(message);
                yeuCauDoiTraRepository.save(returnRequest);
                return new ReturnRefundResult("DANG_HOAN_TIEN", null, message);
            }
        }
    }

    private static final String RESEND_HINT = " Có thể gửi lại yêu cầu hoàn qua VNPay (hệ thống tạo mã yêu cầu mới).";
    /** Sau khi gửi lệnh hoàn, VNPay có thể cần ít phút mới hiện trên querydr; trước mốc này không coi "chưa hoàn" là thất bại. */
    private static final Duration QUERY_GRACE = Duration.ofMinutes(2);

    private enum RefundOutcome { SUCCESS, PROCESSING, REJECTED, UNKNOWN }

    /** Kết quả đã phân loại của một lần gọi API VNPay (refund hoặc querydr). */
    private record ProviderResult(RefundOutcome outcome, String providerTransactionId, String message) {}

    private ProviderResult sendRefund(
            ThanhToan payment, String requestId, BigDecimal amount, String transactionType,
            String createBy, LocalDateTime createDate, String orderInfo) {
        Map<String, String> request = createRefundRequest(
                payment, requestId, amount, transactionType, createBy, createDate, orderInfo);
        try {
            Map<?, ?> response = postVnPayRequest(request);
            ProviderResult result = interpretRefundResponse(response, payment.getMaGiaoDich(), request.get("vnp_Amount"));
            if (result.outcome() != RefundOutcome.SUCCESS) {
                log.warn("[VNPay] refund {} chưa thành công. Request (không gồm chữ ký): {} | Response: {}",
                        payment.getMaGiaoDich(), withoutHash(request), response);
            }
            log.info("[VNPay] refund {} (requestId={}, amount={}) -> {} code={} status={}",
                    payment.getMaGiaoDich(), requestId, request.get("vnp_Amount"), result.outcome(),
                    value(response, "vnp_ResponseCode"), value(response, "vnp_TransactionStatus"));
            return result;
        } catch (RestClientResponseException ex) {
            log.error("[VNPay] refund {} (requestId={}) bị trả HTTP {}: {}", payment.getMaGiaoDich(), requestId,
                    ex.getStatusCode().value(), shorten(ex.getResponseBodyAsString(), 300));
            if (ex.getStatusCode().is4xxClientError()) {
                return new ProviderResult(RefundOutcome.REJECTED, null, "VNPay từ chối yêu cầu hoàn (HTTP "
                        + ex.getStatusCode().value() + "). Kiểm tra VNPAY_REFUND_ENDPOINT và cấu hình merchant.");
            }
            return new ProviderResult(RefundOutcome.UNKNOWN, null, "VNPay đang lỗi (HTTP " + ex.getStatusCode().value()
                    + "), chưa rõ kết quả hoàn. Bấm kiểm tra trạng thái sau ít phút để tra cứu.");
        } catch (RuntimeException ex) {
            log.error("[VNPay] Không nhận được phản hồi hợp lệ khi hoàn {} (requestId={})",
                    payment.getMaGiaoDich(), requestId, ex);
            return new ProviderResult(RefundOutcome.UNKNOWN, null,
                    "Chưa nhận được phản hồi từ VNPay, chưa rõ kết quả hoàn. Bấm kiểm tra trạng thái sau ít phút để tra cứu.");
        }
    }

    /**
     * Phân loại phản hồi API refund.
     * Lời từ chối (mã khác 00) được chấp nhận kể cả khi VNPay không ký: kết nối là HTTPS do máy chủ chủ động gọi,
     * và từ chối không làm thay đổi tiền. Riêng "thành công" bắt buộc chữ ký + dữ liệu khớp; không khớp thì
     * coi là chưa rõ để tra cứu lại bằng querydr chứ không ghi nhận đã hoàn.
     */
    private ProviderResult interpretRefundResponse(Map<?, ?> response, String txnRef, String amountText) {
        String code = value(response, "vnp_ResponseCode");
        String status = value(response, "vnp_TransactionStatus");
        String transactionNo = value(response, "vnp_TransactionNo");
        String message = value(response, "vnp_Message");
        if ("00".equals(code)) {
            boolean trusted = isValidProviderResponse(response, "refund")
                    && tmnCode.equals(value(response, "vnp_TmnCode"))
                    && txnRef.equals(value(response, "vnp_TxnRef"))
                    && amountText.equals(value(response, "vnp_Amount"));
            if (!trusted) {
                return new ProviderResult(RefundOutcome.UNKNOWN, null,
                        "VNPay báo đã nhận yêu cầu hoàn nhưng chữ ký/dữ liệu phản hồi không khớp. "
                                + "Bấm kiểm tra trạng thái để tra cứu kết quả thật trước khi ghi nhận.");
            }
            if ("00".equals(status)) {
                return new ProviderResult(RefundOutcome.SUCCESS, transactionNo.isBlank() ? null : transactionNo,
                        "VNPay xác nhận đã hoàn tiền.");
            }
            if (status.isBlank() || "01".equals(status) || "05".equals(status) || "06".equals(status)) {
                return new ProviderResult(RefundOutcome.PROCESSING, null,
                        "VNPay đã nhận yêu cầu hoàn: " + describeTransactionStatus(status)
                                + ". Bấm kiểm tra trạng thái sau để cập nhật kết quả.");
            }
            return new ProviderResult(RefundOutcome.REJECTED, null,
                    "VNPay không hoàn được giao dịch (trạng thái " + status + ": " + describeTransactionStatus(status) + ").");
        }
        if ("94".equals(code)) {
            return new ProviderResult(RefundOutcome.PROCESSING, null,
                    "VNPay báo giao dịch đã có yêu cầu hoàn đang xử lý (mã 94). Bấm kiểm tra trạng thái sau ít phút.");
        }
        if (code.isBlank() || "99".equals(code)) {
            return new ProviderResult(RefundOutcome.UNKNOWN, null,
                    "VNPay chưa trả kết quả rõ ràng" + (code.isBlank() ? "" : " (mã 99)")
                            + (message.isBlank() ? "" : ": " + message)
                            + ". Bấm kiểm tra trạng thái để tra cứu trước khi gửi lại.");
        }
        return new ProviderResult(RefundOutcome.REJECTED, null,
                "VNPay từ chối yêu cầu hoàn (mã " + code + ": " + describeRefundCode(code, message) + ").");
    }

    /**
     * Tra cứu trạng thái giao dịch gốc bằng API querydr của VNPay.
     * vnp_TransactionType 02/03 = đã có giao dịch hoàn (toàn phần/một phần); 01 = vẫn chỉ là giao dịch thanh toán.
     */
    private ProviderResult queryRefundStatus(
            ThanhToan payment, boolean earlierPartialRefund, LocalDateTime refundRequestedAt) {
        String requestId = createRefundRequestId();
        String txnRef = payment.getMaGiaoDich();
        String transactionDate = transactionDate(payment).format(VNPAY_DATE);
        String createDate = LocalDateTime.now(VIETNAM_ZONE).format(VNPAY_DATE);
        String ipAddr = normalizeIp(serverIp);
        String orderInfo = "Kiem tra giao dich " + txnRef;
        Map<String, String> request = new LinkedHashMap<>();
        request.put("vnp_RequestId", requestId);
        request.put("vnp_Version", "2.1.0");
        request.put("vnp_Command", "querydr");
        request.put("vnp_TmnCode", tmnCode);
        request.put("vnp_TxnRef", txnRef);
        request.put("vnp_OrderInfo", orderInfo);
        if (payment.getMaGiaoDichNganHang() != null) {
            request.put("vnp_TransactionNo", payment.getMaGiaoDichNganHang());
        }
        request.put("vnp_TransactionDate", transactionDate);
        request.put("vnp_CreateDate", createDate);
        request.put("vnp_IpAddr", ipAddr);
        request.put("vnp_SecureHash", hmacSha512(String.join("|",
                requestId, "2.1.0", "querydr", tmnCode, txnRef, transactionDate, createDate, ipAddr, orderInfo)));

        Map<?, ?> response;
        try {
            response = postVnPayRequest(request);
        } catch (RestClientResponseException ex) {
            log.error("[VNPay] querydr {} bị trả HTTP {}: {}", txnRef, ex.getStatusCode().value(),
                    shorten(ex.getResponseBodyAsString(), 300));
            return new ProviderResult(RefundOutcome.UNKNOWN, null, "Chưa tra cứu được VNPay (HTTP "
                    + ex.getStatusCode().value() + "). Yêu cầu hoàn vẫn được giữ, thử kiểm tra lại sau ít phút.");
        } catch (RuntimeException ex) {
            log.error("[VNPay] querydr {} không có phản hồi hợp lệ", txnRef, ex);
            return new ProviderResult(RefundOutcome.UNKNOWN, null,
                    "Chưa kết nối được VNPay để tra cứu. Yêu cầu hoàn vẫn được giữ, thử kiểm tra lại sau ít phút.");
        }

        String code = value(response, "vnp_ResponseCode");
        String type = value(response, "vnp_TransactionType");
        String status = value(response, "vnp_TransactionStatus");
        log.info("[VNPay] querydr {} -> code={} type={} status={}", txnRef, code, type, status);
        if (!"00".equals(code)) {
            log.warn("[VNPay] querydr {} lỗi. Request (không gồm chữ ký): {} | Response: {}",
                    txnRef, withoutHash(request), response);
            String reason = "mã " + (code.isBlank() ? "không rõ" : code) + ": "
                    + describeQueryCode(code, value(response, "vnp_Message"));
            boolean justSent = refundRequestedAt != null && Duration.between(refundRequestedAt,
                    LocalDateTime.now(VIETNAM_ZONE)).compareTo(QUERY_GRACE) < 0;
            if (code.isBlank() || "94".equals(code) || justSent) {
                return new ProviderResult(RefundOutcome.UNKNOWN, null, "VNPay chưa trả được trạng thái giao dịch ("
                        + reason + "). Thử kiểm tra lại sau ít phút.");
            }
            // VNPay trả lời nhưng không tra cứu được (VD 99 Unexpected error): không giữ yêu cầu ở "đang hoàn" vô thời hạn.
            // Cho Admin gửi lại lệnh hoàn (mã yêu cầu mới); lệnh refund là kết quả chính thức của VNPay
            // (giao dịch đã hoàn đủ thì VNPay sẽ từ chối lệnh hoàn trùng).
            return new ProviderResult(RefundOutcome.REJECTED, null,
                    "VNPay không tra cứu được trạng thái giao dịch (" + reason + ").");
        }
        if (!isValidProviderResponse(response, "querydr")
                || !tmnCode.equals(value(response, "vnp_TmnCode"))
                || !txnRef.equals(value(response, "vnp_TxnRef"))) {
            return new ProviderResult(RefundOutcome.UNKNOWN, null,
                    "Phản hồi tra cứu VNPay sai chữ ký hoặc không khớp giao dịch; thử kiểm tra lại sau.");
        }
        if ("02".equals(type) || "03".equals(type)) {
            if ("00".equals(status)) {
                if ("03".equals(type) && earlierPartialRefund) {
                    // VNPay chỉ trả trạng thái của giao dịch gốc: không phân biệt được lần hoàn một phần nào đã thành công.
                    return new ProviderResult(RefundOutcome.UNKNOWN, null,
                            "Giao dịch đã có lần hoàn một phần trước đó nên VNPay chưa cho biết chắc yêu cầu này "
                                    + "đã hoàn hay chưa. Kiểm tra lại sau hoặc đối chiếu trên cổng merchant VNPay.");
                }
                return new ProviderResult(RefundOutcome.SUCCESS, null, "VNPay xác nhận đã hoàn tiền.");
            }
            if ("01".equals(status) || "05".equals(status) || "06".equals(status)) {
                return new ProviderResult(RefundOutcome.PROCESSING, null,
                        "VNPay: " + describeTransactionStatus(status) + ". Kiểm tra lại sau.");
            }
            if ("02".equals(status) || "09".equals(status)) {
                return new ProviderResult(RefundOutcome.REJECTED, null,
                        "VNPay báo yêu cầu hoàn không thành công (" + describeTransactionStatus(status) + ").");
            }
            return new ProviderResult(RefundOutcome.UNKNOWN, null,
                    "VNPay trả trạng thái hoàn: " + describeTransactionStatus(status) + ". Kiểm tra lại sau.");
        }
        if ("01".equals(type) && "00".equals(status)) {
            if (refundRequestedAt != null && Duration.between(refundRequestedAt, LocalDateTime.now(VIETNAM_ZONE))
                    .compareTo(QUERY_GRACE) < 0) {
                return new ProviderResult(RefundOutcome.PROCESSING, null,
                        "VNPay chưa ghi nhận yêu cầu hoàn vừa gửi. Đợi khoảng 2 phút rồi kiểm tra lại.");
            }
            return new ProviderResult(RefundOutcome.REJECTED, null,
                    "VNPay xác nhận giao dịch gốc chưa được hoàn tiền (yêu cầu trước đó không được VNPay ghi nhận).");
        }
        return new ProviderResult(RefundOutcome.UNKNOWN, null, "VNPay trả trạng thái giao dịch gốc: loại "
                + (type.isBlank() ? "không rõ" : type) + ", " + describeTransactionStatus(status) + ". Kiểm tra lại sau.");
    }

    private static String describeRefundCode(String code, String providerMessage) {
        String text = switch (code) {
            case "02" -> "Mã merchant (VNPAY_TMN_CODE) không hợp lệ";
            case "03" -> "Dữ liệu gửi sang không đúng định dạng";
            case "91" -> "Không tìm thấy giao dịch cần hoàn";
            case "95" -> "Giao dịch gốc không thành công bên VNPay nên không thể hoàn";
            case "97" -> "Sai chữ ký (kiểm tra VNPAY_HASH_SECRET)";
            default -> "";
        };
        if (text.isBlank()) return providerMessage == null || providerMessage.isBlank() ? "không rõ lý do" : providerMessage;
        return providerMessage == null || providerMessage.isBlank() ? text : text + " - " + providerMessage;
    }

    private static String describeQueryCode(String code, String providerMessage) {
        return switch (code) {
            case "91" -> "Không tìm thấy giao dịch";
            case "94" -> "Yêu cầu tra cứu bị trùng, thử lại sau ít phút";
            default -> describeRefundCode(code, providerMessage);
        };
    }

    private static String describeTransactionStatus(String status) {
        return switch (status) {
            case "00" -> "giao dịch thành công";
            case "01" -> "giao dịch chưa hoàn tất";
            case "02" -> "giao dịch bị lỗi";
            case "04" -> "giao dịch đảo (khách đã bị trừ tiền nhưng giao dịch chưa thành công)";
            case "05" -> "VNPay đang xử lý hoàn tiền";
            case "06" -> "VNPay đã gửi yêu cầu hoàn sang ngân hàng";
            case "07" -> "giao dịch bị nghi ngờ gian lận";
            case "09" -> "giao dịch hoàn bị từ chối";
            case "" -> "chưa có trạng thái cuối";
            default -> "trạng thái " + status;
        };
    }

    private static String refundReference(ProviderResult result, String requestId) {
        String reference = result.providerTransactionId();
        return reference == null || reference.isBlank() ? requestId : reference;
    }

    private void requireRefundableReference(ThanhToan payment) {
        if (payment.getMaGiaoDich() == null || payment.getMaGiaoDichNganHang() == null
                || (payment.getNgayTaoGiaoDichVnPay() == null && payment.getNgayTao() == null)) {
            throw new AppException(HttpStatus.CONFLICT,
                    "Thiếu mã giao dịch hoặc thời gian thanh toán VNPay cần để hoàn tiền");
        }
        if (payment.getSoTien().movePointRight(2).toBigIntegerExact().toString().length() > 12) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Số tiền vượt giới hạn API hoàn tiền VNPay");
        }
    }

    /** vnp_TransactionDate = vnp_CreateDate của lần thanh toán gốc (giờ Việt Nam). */
    private static LocalDateTime transactionDate(ThanhToan payment) {
        if (payment.getNgayTaoGiaoDichVnPay() != null) return payment.getNgayTaoGiaoDichVnPay();
        // Dữ liệu cũ chỉ có ngayTao (ghi bằng giờ máy chủ, VD UTC): đổi sang giờ Việt Nam như vnp_CreateDate đã gửi VNPay.
        return payment.getNgayTao().atZone(ZoneId.systemDefault()).withZoneSameInstant(VIETNAM_ZONE).toLocalDateTime();
    }

    private static Map<String, String> withoutHash(Map<String, String> request) {
        Map<String, String> copy = new LinkedHashMap<>(request);
        copy.remove("vnp_SecureHash");
        return copy;
    }

    private static String shorten(String text, int max) {
        if (text == null) return null;
        return text.length() > max ? text.substring(0, max) : text;
    }

    private Map<String, String> createRefundRequest(
            ThanhToan payment,
            String requestId,
            BigDecimal refundAmount,
            String transactionType,
            String createBy,
            LocalDateTime requestDate,
            String orderInfo) {
        String amount = refundAmount.movePointRight(2).toBigIntegerExact().toString();
        String transactionDate = transactionDate(payment).format(VNPAY_DATE);
        Map<String, String> request = new LinkedHashMap<>();
        request.put("vnp_RequestId", requestId);
        request.put("vnp_Version", "2.1.0");
        request.put("vnp_Command", "refund");
        request.put("vnp_TmnCode", tmnCode);
        request.put("vnp_TransactionType", transactionType);
        request.put("vnp_TxnRef", payment.getMaGiaoDich());
        request.put("vnp_Amount", amount);
        request.put("vnp_OrderInfo", orderInfo);
        request.put("vnp_TransactionNo", payment.getMaGiaoDichNganHang());
        request.put("vnp_TransactionDate", transactionDate);
        request.put("vnp_CreateBy", createBy);
        request.put("vnp_CreateDate", requestDate.format(VNPAY_DATE));
        request.put("vnp_IpAddr", normalizeIp(serverIp));
        request.put("vnp_SecureHash", hmacSha512(String.join("|",
                requestId,
                "2.1.0",
                "refund",
                tmnCode,
                transactionType,
                payment.getMaGiaoDich(),
                amount,
                payment.getMaGiaoDichNganHang(),
                transactionDate,
                request.get("vnp_CreateBy"),
                request.get("vnp_CreateDate"),
                request.get("vnp_IpAddr"),
                request.get("vnp_OrderInfo"))));
        return request;
    }

    /**
     * Gọi API merchant_webapi của VNPay. Đọc thân phản hồi dạng chuỗi rồi tự parse JSON
     * để không phụ thuộc Content-Type VNPay trả về (text/plain, text/html... vẫn đọc được).
     */
    private Map<?, ?> postVnPayRequest(Map<String, String> request) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);
        String body = RestClient.builder()
                .requestFactory(requestFactory)
                .build()
                .post()
                .uri(refundEndpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN, MediaType.ALL)
                .body(request)
                .retrieve()
                .body(String.class);
        if (body == null || body.isBlank()) {
            throw new IllegalStateException("VNPay trả về phản hồi rỗng");
        }
        try {
            return JSON.readValue(body.trim(), Map.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Phản hồi VNPay không phải JSON: " + shorten(body, 200), ex);
        }
    }

    private boolean isValidProviderResponse(Map<?, ?> response, String expectedCommand) {
        String signature = value(response, "vnp_SecureHash");
        if (signature.isBlank() || !expectedCommand.equals(value(response, "vnp_Command"))) return false;
        String responseData = String.join("|",
                value(response, "vnp_ResponseId"),
                value(response, "vnp_Command"),
                value(response, "vnp_ResponseCode"),
                value(response, "vnp_Message"),
                value(response, "vnp_TmnCode"),
                value(response, "vnp_TxnRef"),
                value(response, "vnp_Amount"),
                value(response, "vnp_BankCode"),
                value(response, "vnp_PayDate"),
                value(response, "vnp_TransactionNo"),
                value(response, "vnp_TransactionType"),
                value(response, "vnp_TransactionStatus"),
                value(response, "vnp_OrderInfo"));
        // querydr ký kèm vnp_PromotionCode|vnp_PromotionAmount (kể cả rỗng); refund thì không. Chấp nhận cả hai dạng.
        String withPromotion = responseData + "|" + value(response, "vnp_PromotionCode")
                + "|" + value(response, "vnp_PromotionAmount");
        byte[] actual = signature.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(hmacSha512(responseData).getBytes(StandardCharsets.US_ASCII), actual)
                || MessageDigest.isEqual(hmacSha512(withPromotion).getBytes(StandardCharsets.US_ASCII), actual);
    }

    private ThanhToan findVnPayPayment(String maDonHang) {
        return thanhToanRepository.findByDonHangMaDonHangOrderByNgayTaoDesc(maDonHang).stream()
                .filter(p -> p.getPhuongThuc() == PhuongThucTt.CHUYEN_KHOAN)
                .findFirst()
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND,
                        "Không tìm thấy giao dịch VNPay của đơn hàng"));
    }

    private VnPayRefundStatusDto refundStatus(ThanhToan payment, String message) {
        return new VnPayRefundStatusDto(
                payment.getTrangThai().name(),
                payment.getMaGiaoDich(),
                payment.getMaYeuCauHoanVnPay(),
                payment.getMaGiaoDichHoanVnPay(),
                message);
    }

    private void auditRefundStatus(ThanhToan payment, TrangThaiThanhToan previousStatus) {
        nhatKyHoatDongService.ghi(
                HanhDongAudit.REFUND_PAYMENT,
                LoaiDoiTuongAudit.PAYMENT,
                payment.getMaThanhToan(),
                Map.of("trangThai", previousStatus.name()),
                Map.of(
                        "trangThai", payment.getTrangThai().name(),
                        "maGiaoDich", payment.getMaGiaoDich(),
                        "maYeuCauHoanVnPay", payment.getMaYeuCauHoanVnPay() == null
                                ? "" : payment.getMaYeuCauHoanVnPay(),
                        "maGiaoDichHoanVnPay", payment.getMaGiaoDichHoanVnPay() == null
                                ? "" : payment.getMaGiaoDichHoanVnPay()));
    }

    private String createRefundRequestId() {
        byte[] random = new byte[15];
        SECURE_RANDOM.nextBytes(random);
        StringBuilder id = new StringBuilder("RF");
        for (byte value : random) id.append(String.format("%02x", value & 0xff));
        return id.toString();
    }

    private String value(Map<?, ?> values, String key) {
        Object value = values == null ? null : values.get(key);
        return value == null ? "" : value.toString();
    }

    public VnPayIpnResponse processIpn(Map<String, String> params) {
        if (params == null || tmnCode.isBlank() || hashSecret.isBlank() || !isValidSignature(params)) {
            return response("97", "Invalid signature");
        }
        if (!tmnCode.equals(params.get("vnp_TmnCode"))) {
            return response("97", "Invalid merchant");
        }
        String txnRef = params.get("vnp_TxnRef");
        if (txnRef == null || txnRef.isBlank()) {
            return response("01", "Order not found");
        }
        BigDecimal vnpAmount;
        try {
            vnpAmount = new BigDecimal(params.get("vnp_Amount"));
        } catch (RuntimeException ex) {
            return response("04", "Invalid amount");
        }
        String responseCode = params.get("vnp_ResponseCode");
        String transactionStatus = params.get("vnp_TransactionStatus");
        String bankTransactionId = params.get("vnp_TransactionNo");
        boolean paymentSucceeded = "00".equals(responseCode) && "00".equals(transactionStatus);
        if (paymentSucceeded && (bankTransactionId == null || bankTransactionId.isBlank())) {
            return response("99", "Missing provider transaction number");
        }
        var sessionResult = checkoutPaymentSessionService.processCallback(
                txnRef,
                PhuongThucTt.CHUYEN_KHOAN,
                vnpAmount.movePointLeft(2),
                paymentSucceeded,
                bankTransactionId);
        if (sessionResult.isPresent()) {
            if (sessionResult.get().status() == CheckoutPaymentCallbackResult.Status.AMOUNT_MISMATCH) {
                return response("04", "Invalid amount");
            }
            return response("00", "Confirm Success");
        }

        ThanhToan paymentRef = thanhToanRepository.findByMaGiaoDich(txnRef).orElse(null);
        if (paymentRef == null || paymentRef.getPhuongThuc() != PhuongThucTt.CHUYEN_KHOAN) {
            return response("01", "Order not found");
        }
        DonHang order = donHangRepository.findByIdForUpdate(paymentRef.getDonHang().getMaDonHang())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"));
        ThanhToan payment = thanhToanRepository.findByMaGiaoDichForUpdate(txnRef)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy giao dịch VNPay"));

        if (payment.getTrangThai() == TrangThaiThanhToan.DA_THANH_TOAN
                || payment.getTrangThai() == TrangThaiThanhToan.CAN_HOAN_TIEN
                || payment.getTrangThai() == TrangThaiThanhToan.DA_HOAN_TIEN) {
            return response("00", "Confirm Success");
        }
        if (vnpAmount.compareTo(payment.getSoTien().movePointRight(2)) != 0
                || payment.getSoTien().compareTo(order.getTongThanhToan()) != 0) {
            return response("04", "Invalid amount");
        }

        if ("00".equals(responseCode) && "00".equals(transactionStatus)) {
            payment.setMaGiaoDichNganHang(bankTransactionId);
            payment.setNgayThanhToan(LocalDateTime.now());
            List<ThanhToan> orderPayments = thanhToanRepository
                    .findByDonHangMaDonHangOrderByNgayTaoDesc(order.getMaDonHang());
            boolean anotherPaid = orderPayments.stream()
                    .anyMatch(p -> !p.getMaThanhToan().equals(payment.getMaThanhToan())
                            && p.getTrangThai() == TrangThaiThanhToan.DA_THANH_TOAN);
            if (order.getTrangThai() == TrangThaiDonHang.DA_HUY || anotherPaid) {
                payment.setTrangThai(TrangThaiThanhToan.CAN_HOAN_TIEN);
                thanhToanRepository.save(payment);
                thongBaoService.guiQuanTri("Giao dịch VNPay của đơn " + order.getMaDonHang()
                        + " cần hoàn tiền/đối soát (mã GD: " + txnRef + ").");
            } else {
                payment.setTrangThai(TrangThaiThanhToan.DA_THANH_TOAN);
                thanhToanRepository.save(payment);
                donHangService.xacNhanSauThanhToan(order);
                thongBaoService.gui(order.getKhachHang().getMaKh(),
                        "Thanh toán VNPay thành công cho đơn hàng " + order.getMaDonHang() + ".",
                        ThongBaoService.linkDonHang(order.getMaDonHang()));
            }
        } else if (payment.getTrangThai() == TrangThaiThanhToan.CHO_THANH_TOAN) {
            payment.setTrangThai(TrangThaiThanhToan.THAT_BAI);
            thanhToanRepository.save(payment);
        }
        return response("00", "Confirm Success");
    }

    public String processReturn(Map<String, String> params) {
        if (params == null || tmnCode.isBlank() || hashSecret.isBlank() || !isValidSignature(params)
                || !tmnCode.equals(params.get("vnp_TmnCode"))) {
            throw new AppException(HttpStatus.BAD_REQUEST, "Chữ ký phản hồi VNPay không hợp lệ");
        }
        String txnRef = params.get("vnp_TxnRef");
        if (txnRef != null && txnRef.startsWith("PC") && checkoutPaymentSessionService.isSession(txnRef)) {
            return appendQuery(frontendReturnUrl, "checkoutPayment", txnRef);
        }
        ThanhToan payment = txnRef == null ? null : thanhToanRepository.findByMaGiaoDich(txnRef).orElse(null);
        if (payment == null || payment.getPhuongThuc() != PhuongThucTt.CHUYEN_KHOAN) {
            throw new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy giao dịch VNPay");
        }
        return frontendReturnUrl + "/" + payment.getDonHang().getMaDonHang() + "?vnpayReturn=1";
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void notifyAdminWhenPaidCheckoutCannotCreateOrder(CheckoutRefundRequiredEvent event) {
        if (event.phuongThuc() != PhuongThucTt.CHUYEN_KHOAN) {
            return;
        }
        thongBaoService.guiQuanTri("Checkout " + event.sessionId()
                + " đã thanh toán qua VNPay nhưng không thể tạo đơn hàng. Số tiền: " + event.amount()
                + " VND. Cần đối soát/hoàn tiền thủ công. "
                + "Mã giao dịch ngân hàng: " + event.providerTransactionId()
                + ". Nguyên nhân: " + event.reason());
        thongBaoService.gui(event.customerId(),
                "Thanh toán thành công nhưng không thể tạo đơn do thông tin hàng hóa đã thay đổi. "
                        + "Cửa hàng đang xử lý hoàn tiền cho bạn.",
                null);
    }

    private boolean isValidSignature(Map<String, String> params) {
        String signature = params.get("vnp_SecureHash");
        if (signature == null || signature.isBlank()) return false;
        Map<String, String> signedParams = new TreeMap<>(params);
        signedParams.remove("vnp_SecureHash");
        signedParams.remove("vnp_SecureHashType");
        return MessageDigest.isEqual(
                hmacSha512(encodeParams(signedParams)).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    private String encodeParams(Map<String, String> params) {
        return params.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isBlank())
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String appendQuery(String url, String name, String value) {
        return url + (url.contains("?") ? "&" : "?") + encode(name) + "=" + encode(value);
    }

    private String hmacSha512(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(hashSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Không thể tạo chữ ký VNPay", ex);
        }
    }

    private String normalizeIp(String ip) {
        if (ip == null || ip.isBlank()) return "127.0.0.1";
        String normalized = ip.trim();
        return normalized.length() > 45 ? normalized.substring(0, 45) : normalized;
    }

    private void requireConfigured() {
        if (tmnCode.isBlank() || hashSecret.isBlank()) {
            throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, "VNPay chưa được cấu hình trên máy chủ");
        }
    }

    private void requireRefundConfigured() {
        requireConfigured();
        if (refundEndpoint == null || refundEndpoint.isBlank()
                || serverIp == null || serverIp.isBlank()) {
            throw new AppException(HttpStatus.SERVICE_UNAVAILABLE,
                    "API hoàn tiền VNPay chưa được cấu hình trên máy chủ");
        }
    }

    private VnPayIpnResponse response(String code, String message) {
        return new VnPayIpnResponse(code, message);
    }
}
