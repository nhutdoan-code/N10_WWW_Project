package nhom10.phonenest.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import nhom10.phonenest.dto.*;
import nhom10.phonenest.entity.*;
import nhom10.phonenest.enums.*;
import nhom10.phonenest.exception.AppException;
import nhom10.phonenest.repository.*;
import nhom10.phonenest.util.AfterSalesPolicy;
import nhom10.phonenest.util.IdGenerator;
import nhom10.phonenest.util.SecurityUtil;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional
public class AfterSalesAdminWorkflow {
    private final YeuCauDoiTraRepository returns;
    private final YeuCauHauMaiRepository after;
    private final NhatKyHoatDongRepository logs;
    private final NhatKyHoatDongService audit;
    private final DoiTraService returnService;
    private final HauMaiService afterService;
    private final ThongBaoService notifications;
    private final TaiKhoanRepository accounts;
    private final QuanTriVienRepository admins;
    private final PhanCongHauMaiRepository assignments;
    private final ThanhToanRepository payments;
    private final AfterSalesCustomerConfirmationService customerConfirmation;
    private final nhom10.phonenest.util.AfterSalesShipping shipping;
    public static final Set<String> REJECT_REASONS = Set.of("Quá hạn chính sách", "Không đủ điều kiện", "Minh chứng không hợp lệ", "Sản phẩm không khớp", "Khác");
    /**
     * passed: kết quả kiểm tra máy nhận về; sellable: máy trả cộng lại tồn bán (mặc định cách ly);
     * reference: mã vận đơn khi gửi máy, hoặc mã chứng từ khi thu chênh lệch; outcome: kết quả bảo hành.
     */
    public record Action(String action, String note, String reason, String ketQuaXuLy,
                         Boolean passed, Boolean sellable, String reference, String outcome) {}
    public record AssignmentRequest(String maNguoiPhuTrach, LocalDateTime hanXuLy, String ghiChu) {}
    public record Assignment(String maNguoiPhuTrach, String tenNguoiPhuTrach, LocalDateTime hanXuLy) {}
    public record Detail(List<NhatKyHoatDongChiTietDto> timeline, Set<String> steps, String phone,
                         LocalDateTime created, LocalDateTime delivered, LocalDateTime confirmed,
                         LocalDateTime deadline, Boolean eligibleAtSubmission, String voucher,
                         java.math.BigDecimal discount, String orderStatus, String payment, java.math.BigDecimal gross, java.math.BigDecimal allocatedDiscount,
                         Assignment assignment, boolean codPaid) {}
    private AppException bad(String message) { return new AppException(HttpStatus.BAD_REQUEST, message); }
    private AppException missing() { return new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy yêu cầu"); }
    private boolean isReturn(String source) {
        if (!Set.of("return", "after").contains(source)) throw bad("Loại yêu cầu không hợp lệ");
        return source.equals("return");
    }
    private List<NhatKyHoatDongChiTietDto> history(String id) {
        return logs.findByLoaiDoiTuongAndMaDoiTuongOrderByThoiGianDescMaNhatKyDesc(LoaiDoiTuongAudit.RETURN, id)
                .stream().map(audit::toChiTietDto).toList();
    }
    private Set<String> steps(List<NhatKyHoatDongChiTietDto> rows) {
        Set<String> result = new HashSet<>();
        for (var row : rows) {
            JsonNode n = row.duLieuSau();
            if (n != null && n.has("suKien")) result.add(n.path("suKien").asText());
        }
        return result;
    }
    @Transactional(readOnly = true)
    public List<AdminAfterSalesAssigneeDto> assignees() {
        var allAdmins = admins.findAll();
        var activeIds = java.util.stream.StreamSupport.stream(
                        accounts.findAllById(allAdmins.stream().map(QuanTriVien::getMaQtv).toList()).spliterator(), false)
                .filter(TaiKhoan::isTrangThaiHoatDong).map(TaiKhoan::getMaTk).collect(java.util.stream.Collectors.toSet());
        return allAdmins.stream().filter(a -> activeIds.contains(a.getMaQtv()))
                .map(a -> new AdminAfterSalesAssigneeDto(a.getMaQtv(), a.getHoTen()))
                .sorted(Comparator.comparing(AdminAfterSalesAssigneeDto::hoTen,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))).toList();
    }
    @Transactional(readOnly = true)
    public Assignment assignment(String source, String id) {
        isReturn(source);
        return assignments.findByNguonAndMaYeuCau(source, id)
                .map(a -> new Assignment(a.getMaNguoiPhuTrach(), a.getTenNguoiPhuTrach(), a.getHanXuLy()))
                .orElse(null);
    }
    public Assignment assign(String source, String id, AssignmentRequest request) {
        boolean ret = isReturn(source);
        if (request == null || request.maNguoiPhuTrach() == null || request.maNguoiPhuTrach().isBlank()) throw bad("Ch\u1ecdn ng\u01b0\u1eddi ph\u1ee5 tr\u00e1ch");
        if (request.hanXuLy() == null || !request.hanXuLy().isAfter(LocalDateTime.now())) throw bad("H\u1ea1n x\u1eed l\u00fd ph\u1ea3i n\u1eb1m trong t\u01b0\u01a1ng lai");
        String note = Objects.toString(request.ghiChu(), "").trim();
        if (note.isBlank() || note.length() > 500) throw bad("Nh\u1eadp l\u00fd do giao vi\u1ec7c (t\u1ed1i \u0111a 500 k\u00fd t\u1ef1)");
        if (ret) {
            var row = returns.findByIdForUpdate(id).orElseThrow(this::missing);
            if (Set.of(TrangThaiDoiTra.HOAN_TAT, TrangThaiDoiTra.TU_CHOI).contains(row.getTrangThai())) throw bad("Kh\u00f4ng th\u1ec3 giao vi\u1ec7c cho y\u00eau c\u1ea7u \u0111\u00e3 \u0111\u00f3ng");
        } else {
            var row = after.findByIdForUpdate(id).orElseThrow(this::missing);
            if (Set.of(TrangThaiHauMai.HOAN_TAT, TrangThaiHauMai.TU_CHOI).contains(row.getTrangThai())) throw bad("Kh\u00f4ng th\u1ec3 giao vi\u1ec7c cho y\u00eau c\u1ea7u \u0111\u00e3 \u0111\u00f3ng");
        }
        var admin = admins.findById(request.maNguoiPhuTrach().trim()).orElseThrow(() -> bad("T\u00e0i kho\u1ea3n kh\u00f4ng ph\u1ea3i qu\u1ea3n tr\u1ecb vi\u00ean"));
        if (!accounts.findById(admin.getMaQtv()).map(TaiKhoan::isTrangThaiHoatDong).orElse(false)) throw bad("T\u00e0i kho\u1ea3n qu\u1ea3n tr\u1ecb vi\u00ean \u0111\u00e3 b\u1ecb kh\u00f3a");
        var current = assignments.findByNguonAndMaYeuCau(source, id).orElseGet(() -> {
            var created = new PhanCongHauMai();
            created.setMaPhanCong(IdGenerator.next("PC"));
            created.setNguon(source);
            created.setMaYeuCau(id);
            return created;
        });
        Map<String, Object> before = new LinkedHashMap<>();
        if (current.getMaNguoiPhuTrach() != null) {
            before.put("maNguoiPhuTrach", current.getMaNguoiPhuTrach());
            before.put("tenNguoiPhuTrach", current.getTenNguoiPhuTrach());
            before.put("hanXuLy", current.getHanXuLy());
        }
        current.setMaNguoiPhuTrach(admin.getMaQtv());
        current.setTenNguoiPhuTrach(admin.getHoTen());
        current.setHanXuLy(request.hanXuLy());
        current.setCapNhatBoi(SecurityUtil.currentUserId());
        current.setCapNhatLuc(LocalDateTime.now());
        assignments.save(current);
        Map<String, Object> afterData = new LinkedHashMap<>();
        afterData.put("suKien", "ASSIGNMENT");
        afterData.put("maNguoiPhuTrach", admin.getMaQtv());
        afterData.put("tenNguoiPhuTrach", admin.getHoTen());
        afterData.put("hanXuLy", request.hanXuLy());
        afterData.put("ghiNhan", note);
        record(id, before, afterData);
        return new Assignment(current.getMaNguoiPhuTrach(), current.getTenNguoiPhuTrach(), current.getHanXuLy());
    }
    @Transactional(readOnly = true)
    public Object requestDetail(String source, String id) {
        return isReturn(source) ? returnService.chiTietAdmin(id) : afterService.chiTietAdmin(id);
    }
    @Transactional(readOnly = true)
    public Detail detail(String source, String id) {
        DonHang order; String owner; LocalDateTime created; boolean warranty; boolean complaint;
        java.math.BigDecimal gross = null, allocated = null;
        if (isReturn(source)) {
            var y = returns.findById(id).orElseThrow(this::missing);
            order = y.getDonHang(); owner = order.getKhachHang().getMaKh(); created = y.getNgayTao(); warranty = false; complaint = false;
            gross = java.math.BigDecimal.ZERO; allocated = java.math.BigDecimal.ZERO;
            var subtotal = Objects.requireNonNullElse(order.getTamTinh(), java.math.BigDecimal.ZERO);
            var discount = Objects.requireNonNullElse(order.getGiamGia(), java.math.BigDecimal.ZERO);
            for (var item : y.getChiTiet()) {
                if (item.getLoaiYeuCau() != LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN) continue;
                var price = item.getChiTietDonHang().getDonGia().multiply(java.math.BigDecimal.valueOf(item.getSoLuong()));
                gross = gross.add(price);
                if (subtotal.signum() > 0) allocated = allocated.add(discount.multiply(price).divide(subtotal, 0, java.math.RoundingMode.FLOOR).min(price));
            }
        } else {
            var y = after.findById(id).orElseThrow(this::missing);
            order = y.getDonHang(); owner = y.getKhachHang() != null ? y.getKhachHang().getMaKh() : order.getKhachHang().getMaKh();
            created = y.getNgayTao(); warranty = y.getLoai() == LoaiHauMai.BAO_HANH; complaint = !warranty;
        }
        var timeline = history(id);
        String phone = order == null ? null : order.getSoDienThoaiNhan();
        if (phone == null || phone.isBlank()) phone = accounts.findById(owner).map(TaiKhoan::getSoDienThoai).orElse(null);
        var delivered = order == null ? null : order.getNgayGiao();
        var confirmed = order == null ? null : order.getNgayKhachXacNhan();
        var deadline = complaint ? null : AfterSalesPolicy.end(delivered, confirmed, warranty);
        Boolean eligible = order == null || complaint || created == null ? null : AfterSalesPolicy.eligible(order.getTrangThai(), delivered, confirmed, warranty, created);
        var payment = order == null ? null : nhom10.phonenest.util.OrderPaymentPolicy.effective(
                payments.findByDonHangMaDonHangOrderByNgayTaoDesc(order.getMaDonHang()));
        return new Detail(timeline, steps(timeline), phone, created, delivered, confirmed, deadline, eligible,
                order == null || order.getKhuyenMai() == null ? null : order.getKhuyenMai().getMaKm(),
                order == null ? null : order.getGiamGia(), order == null ? null : order.getTrangThai().name(),
                payment == null || payment.getPhuongThuc() == null ? null : payment.getPhuongThuc().name(), gross, allocated,
                assignment(source, id), order != null && nhom10.phonenest.util.OrderPaymentPolicy.codPaid(payment, order.getTongThanhToan()));
    }
    /**
     * Một thao tác của Admin. Nội dung gửi khách do hệ thống soạn sẵn; {@code note} chỉ là lời nhắn thêm (không bắt buộc),
     * trừ khi trả lời trực tiếp khách (REPLY / REQUEST_INFO / RESEND_CONFIRMATION).
     */
    public void execute(String source, String id, Action action) {
        if (action == null || action.action() == null) throw bad("Chọn thao tác");
        boolean ret = isReturn(source);
        String note = Objects.toString(action.note(), "").trim();
        if (note.length() > NOTE_MAX) throw bad("Lời nhắn tối đa " + NOTE_MAX + " ký tự");
        if (ret) executeReturn(id, action, note); else executeAfter(id, action, note);
    }

    private void executeReturn(String id, Action action, String note) {
        YeuCauDoiTra r = returns.findByIdForUpdate(id).orElseThrow(this::missing);
        TrangThaiDoiTra status = r.getTrangThai();
        if (status == TrangThaiDoiTra.HOAN_TAT || status == TrangThaiDoiTra.TU_CHOI) throw bad("Yêu cầu đã đóng");
        boolean exchange = r.getChiTiet().stream().anyMatch(c -> c.getLoaiYeuCau() == LoaiYeuCauDoiTra.DOI_HANG);
        boolean received = !r.getChiTiet().isEmpty() && r.getChiTiet().stream().allMatch(ChiTietDoiTra::isDaNhapKho);
        String customer = r.getDonHang().getKhachHang().getMaKh();
        switch (action.action()) {
            case "APPROVE" -> {
                if (status != TrangThaiDoiTra.CHO_DUYET) throw bad("Chỉ duyệt yêu cầu đang chờ duyệt");
                returnService.capNhat(id, TrangThaiDoiTra.DA_DUYET,
                        fit(withNote("Yêu cầu " + id + " đã được duyệt. " + shipping.sendInstruction(id), note)));
                record(id, event("APPROVE", note));
            }
            case "REJECT" -> {
                if (status != TrangThaiDoiTra.CHO_DUYET && status != TrangThaiDoiTra.DA_DUYET)
                    throw bad("Máy đã nhận về: dùng thao tác ghi nhận kết quả kiểm tra máy");
                returnService.capNhat(id, TrangThaiDoiTra.TU_CHOI, fit(rejectMessage(action.reason(), note, false)));
                record(id, event("REJECT", note, "lyDo", action.reason()));
            }
            case "RECEIVE" -> {
                if (received || !(status == TrangThaiDoiTra.DA_DUYET || status == TrangThaiDoiTra.DANG_XU_LY))
                    throw bad("Chỉ ghi nhận nhận máy cho yêu cầu đã duyệt và chưa nhận máy");
                if (action.passed() == null) throw bad("Chọn kết quả kiểm tra máy");
                if (!action.passed()) {
                    returnService.capNhat(id, TrangThaiDoiTra.TU_CHOI, fit(rejectMessage(action.reason(), note, true)));
                    record(id, event("RECEIVE_CHECK", note, "dat", false, "lyDo", action.reason()));
                    return;
                }
                if (exchange) returnService.markExchangeInspected(id);
                returnService.xacNhanNhapKho(id, SecurityUtil.currentUserId(),
                        note.isBlank() ? "Đã nhận máy, kiểm tra đạt" : note, Boolean.TRUE.equals(action.sellable()));
                String next;
                if (!exchange) next = "PhoneNest đang hoàn tiền cho bạn.";
                else if (r.getTienBu() != null && r.getTienBu().signum() > 0)
                    next = "Vui lòng thanh toán phần chênh lệch " + money(r.getTienBu()) + " để PhoneNest gửi máy đổi.";
                else next = "PhoneNest đang chuẩn bị gửi máy đổi cho bạn.";
                String message = fit(withNote("Đã nhận máy và kiểm tra đạt. " + next, note));
                if (status == TrangThaiDoiTra.DA_DUYET) returnService.capNhat(id, TrangThaiDoiTra.DANG_XU_LY, message);
                else { r.setGhiChuXuLy(message); notifications.gui(customer, message, ThongBaoService.linkYeuCau(id)); }
                record(id, event("RECEIVE_CHECK", note, "dat", true));
            }
            case "EXCHANGE_PAYMENT" -> {
                if (!exchange) throw bad("Chỉ áp dụng cho yêu cầu đổi máy");
                returnService.recordExchangePayment(id, Objects.toString(action.reference(), "").trim());
                record(id, event("EXCHANGE_PAYMENT", note, "chungTu", action.reference()));
            }
            case "SHIP" -> {
                if (!exchange) throw bad("Yêu cầu trả hàng được hoàn tất bằng thao tác hoàn tiền");
                returnService.handoverExchange(id);
                int days = shipping.shipDays(r.getDonHang());
                String message = fit(withNote("PhoneNest đã gửi máy đổi cho bạn" + tracking(action.reference())
                        + ", dự kiến nhận trong " + days + " ngày.", note));
                r.setGhiChuXuLy(message);
                customerConfirmation.request(r, message, days);
                record(id, event("EXCHANGE_HANDOVER", note, "maVanDon", action.reference()));
            }
            case "REPLY", "REQUEST_INFO" -> {
                String message = reply(action.action(), note);
                r.setGhiChuXuLy(message); r.setNgayCapNhat(LocalDateTime.now());
                notifications.gui(customer, message, ThongBaoService.linkYeuCau(id));
                record(id, Map.of("suKien", action.action(), "phanHoi", message));
            }
            case "RESEND_CONFIRMATION" -> {
                if (note.isBlank() || !"CAN_HO_TRO".equals(r.getTrangThaiXacNhanKhach()))
                    throw bad("Chỉ gửi lại xác nhận sau khi khách báo chưa nhận và cần ghi nội dung phản hồi");
                customerConfirmation.request(r, "Cửa hàng phản hồi: " + note, exchange ? shipping.shipDays(r.getDonHang()) : 0);
                record(id, event("RESEND_CONFIRMATION", note));
            }
            default -> throw bad("Thao tác không hợp lệ");
        }
    }

    private void executeAfter(String id, Action action, String note) {
        YeuCauHauMai h = after.findByIdForUpdate(id).orElseThrow(this::missing);
        TrangThaiHauMai status = h.getTrangThai();
        if (status == TrangThaiHauMai.HOAN_TAT || status == TrangThaiHauMai.TU_CHOI) throw bad("Yêu cầu đã đóng");
        boolean warranty = h.getLoai() == LoaiHauMai.BAO_HANH;
        boolean waiting = AfterSalesCustomerConfirmationService.WAITING.equals(h.getTrangThaiXacNhanKhach());
        String customer = h.getKhachHang() != null ? h.getKhachHang().getMaKh() : h.getDonHang().getKhachHang().getMaKh();
        switch (action.action()) {
            case "APPROVE" -> {
                if (status != TrangThaiHauMai.CHO_TIEP_NHAN) throw bad("Chỉ duyệt yêu cầu đang chờ tiếp nhận");
                if (warranty) afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.DANG_KIEM_TRA,
                        fit(withNote("Yêu cầu bảo hành đã được chấp nhận. " + shipping.sendInstruction(id), note)), null));
                else afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.DANG_XAC_MINH,
                        fit(withNote("PhoneNest đã tiếp nhận khiếu nại và đang xác minh, sẽ phản hồi phương án sớm nhất.", note)), null));
                record(id, event("APPROVE", note));
            }
            case "REJECT" -> {
                boolean beforeDevice = status == TrangThaiHauMai.CHO_TIEP_NHAN
                        || (warranty && status == TrangThaiHauMai.DANG_KIEM_TRA)
                        || (!warranty && status == TrangThaiHauMai.DANG_XAC_MINH);
                if (!beforeDevice) throw bad("Không thể từ chối ở bước này");
                afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.TU_CHOI, fit(rejectMessage(action.reason(), note, false)), null));
                record(id, event("REJECT", note, "lyDo", action.reason()));
            }
            case "RECEIVE" -> {
                if (!warranty || status != TrangThaiHauMai.DANG_KIEM_TRA) throw bad("Chỉ ghi nhận nhận máy cho bảo hành đã duyệt");
                if (action.passed() == null) throw bad("Chọn kết quả kiểm tra máy");
                if (!action.passed()) {
                    afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.TU_CHOI, fit(rejectMessage(action.reason(), note, true)), null));
                    record(id, event("WARRANTY_RECEIVE", note, "dat", false, "lyDo", action.reason()));
                    return;
                }
                afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.DANG_XU_LY,
                        fit(withNote("Đã nhận máy, máy đủ điều kiện bảo hành và đang được xử lý.", note)), null));
                record(id, event("WARRANTY_RECEIVE", note, "dat", true));
            }
            case "SHIP" -> {
                if (!warranty || status != TrangThaiHauMai.DANG_XU_LY || waiting) throw bad("Chỉ gửi trả máy khi đang xử lý bảo hành");
                String outcome = Objects.toString(action.outcome(), "").trim();
                if (!nhom10.phonenest.util.WarrantyDevicePolicy.OUTCOMES.contains(outcome)) throw bad("Chọn kết quả bảo hành");
                String result = "Kết quả bảo hành: " + outcome + "." + (note.isBlank() ? "" : " " + note);
                int days = shipping.shipDays(h.getDonHang());
                String message = fit(result + " PhoneNest đã gửi trả máy cho bạn" + tracking(action.reference())
                        + ", dự kiến nhận trong " + days + " ngày.");
                h.setKetQuaXuLy(result); h.setGhiChuXuLy(message);
                customerConfirmation.request(h, message, days);
                record(id, event("WARRANTY_HANDOVER", note, "ketQua", outcome, "maVanDon", action.reference()));
            }
            case "RESOLVE" -> {
                if (warranty || waiting || !(status == TrangThaiHauMai.DANG_XAC_MINH || status == TrangThaiHauMai.DANG_XU_LY))
                    throw bad("Chỉ phản hồi phương án cho khiếu nại đang xác minh");
                String outcome = Objects.toString(action.ketQuaXuLy(), "").trim();
                if (outcome.isBlank() || outcome.length() > 400) throw bad("Nhập phương án xử lý gửi khách (tối đa 400 ký tự)");
                String message = fit("Phương án xử lý khiếu nại: " + outcome);
                if (status == TrangThaiHauMai.DANG_XAC_MINH)
                    afterService.xuLy(id, new HauMaiDto.XuLyRequest(TrangThaiHauMai.DANG_XU_LY, message, outcome), false);
                else { h.setKetQuaXuLy(outcome); h.setGhiChuXuLy(message); }
                customerConfirmation.request(h, message, 0);
                record(id, event("CHO_KHACH_XAC_NHAN", note, "ketQuaXuLy", outcome));
            }
            case "REPLY", "REQUEST_INFO" -> {
                String message = reply(action.action(), note);
                h.setGhiChuXuLy(message); h.setNgayCapNhat(LocalDateTime.now());
                LichSuHauMai line = new LichSuHauMai(); line.setMaLichSu(IdGenerator.next("LSHM")); line.setYeuCau(h);
                line.setTrangThai(status); line.setGhiChu(message); line.setThoiGian(LocalDateTime.now()); h.getLichSu().add(line);
                notifications.gui(customer, message, ThongBaoService.linkYeuCau(id));
                record(id, Map.of("suKien", action.action(), "phanHoi", message));
            }
            case "RESEND_CONFIRMATION" -> {
                if (note.isBlank() || !"CAN_HO_TRO".equals(h.getTrangThaiXacNhanKhach()))
                    throw bad("Chỉ gửi lại xác nhận sau khi khách báo chưa nhận và cần ghi nội dung phản hồi");
                customerConfirmation.request(h, "Cửa hàng phản hồi: " + note, warranty ? shipping.shipDays(h.getDonHang()) : 0);
                record(id, event("RESEND_CONFIRMATION", note));
            }
            default -> throw bad("Thao tác không hợp lệ");
        }
    }

    private static final int NOTE_MAX = 200;
    private static final int MESSAGE_MAX = 500;

    private String rejectMessage(String reason, String note, boolean deviceReceived) {
        if (!REJECT_REASONS.contains(Objects.toString(reason, ""))) throw bad("Chọn lý do từ chối");
        String text = "Từ chối: " + reason + "." + (note.isBlank() ? "" : " " + note);
        return deviceReceived ? text + " PhoneNest sẽ gửi trả máy về địa chỉ nhận hàng của bạn, miễn phí." : text;
    }
    private String reply(String action, String note) {
        if (note.isBlank()) throw bad("Vui lòng nhập nội dung gửi khách");
        return fit("REQUEST_INFO".equals(action) ? "Cần bổ sung thông tin/ảnh: " + note : note);
    }
    private static String withNote(String message, String note) {
        return note.isBlank() ? message : message + " Lời nhắn: " + note;
    }
    private static String fit(String message) {
        return message.length() <= MESSAGE_MAX ? message : message.substring(0, MESSAGE_MAX - 1) + "…";
    }
    private static String tracking(String reference) {
        String code = Objects.toString(reference, "").trim();
        return code.isBlank() ? "" : " (mã vận đơn " + code + ")";
    }
    private static String money(java.math.BigDecimal value) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,d ₫", value.setScale(0, java.math.RoundingMode.HALF_UP).longValue());
    }
    private static Map<String, Object> event(String name, String note, Object... extra) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("suKien", name);
        if (!note.isBlank()) data.put("ghiNhan", note);
        for (int i = 0; i + 1 < extra.length; i += 2)
            if (extra[i + 1] != null && !"".equals(extra[i + 1])) data.put((String) extra[i], extra[i + 1]);
        return data;
    }
    public DoiTraDto restock(String id, String admin, String note) {
        return restock(id, admin, note, false);
    }
    public DoiTraDto restock(String id, String admin, String note, boolean sellable) {
        var y = returns.findByIdForUpdate(id).orElseThrow(this::missing);
        if (note == null || note.isBlank()) throw bad("Vui lòng ghi chú tình trạng khi nhập kho");
        if (!steps(history(id)).contains("RECEIVE_CHECK")) throw bad("Cần xác nhận đã nhận và kiểm tra máy trước khi nhập kho");
        return returnService.xacNhanNhapKho(id, admin, note.trim(), sellable);
    }
    /** Retained for older callers; the new workflow endpoint must supply an audit note. */
    public DoiTraDto restock(String id, String admin) {
        return restock(id, admin, "", false);
    }
    public void checkCompletion(String source, String id) {
        if (isReturn(source)) {
            var y = returns.findByIdForUpdate(id).orElseThrow(this::missing);
            if (!"DA_XAC_NHAN".equals(y.getTrangThaiXacNhanKhach()) && !"TU_DONG_HOAN_TAT".equals(y.getTrangThaiXacNhanKhach())) throw bad("Đang chờ khách xác nhận trước khi hoàn tất");
            if (y.getChiTiet().stream().anyMatch(c -> c.getLoaiYeuCau() == LoaiYeuCauDoiTra.DOI_HANG) && !steps(history(id)).contains("EXCHANGE_HANDOVER"))
                throw bad("Cần ghi nhận đã giao máy đổi");
        } else {
            var y = after.findByIdForUpdate(id).orElseThrow(this::missing);
            if (y.getLoai() == LoaiHauMai.BAO_HANH && !steps(history(id)).contains("WARRANTY_HANDOVER")) throw bad("Cần xác nhận đã trả máy cho khách");
            if (!"DA_XAC_NHAN".equals(y.getTrangThaiXacNhanKhach()) && !"TU_DONG_HOAN_TAT".equals(y.getTrangThaiXacNhanKhach())) throw bad("Đang chờ khách xác nhận trước khi hoàn tất");
        }
    }
    private void record(String id, Map<String, ?> data) {
        record(id, Map.of(), data);
    }
    private void record(String id, Map<String, ?> before, Map<String, ?> data) {
        audit.ghi(HanhDongAudit.CHANGE_RETURN_STATUS, LoaiDoiTuongAudit.RETURN, id, before, data);
    }
}
