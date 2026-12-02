package nhom10.phonenest.service;

import lombok.RequiredArgsConstructor;
import nhom10.phonenest.dto.PaymentStatusDto;
import nhom10.phonenest.entity.DonHang;
import nhom10.phonenest.entity.ThanhToan;
import nhom10.phonenest.enums.TrangThaiThanhToan;
import nhom10.phonenest.exception.AppException;
import nhom10.phonenest.repository.DonHangRepository;
import nhom10.phonenest.repository.ThanhToanRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Trạng thái thanh toán của đơn hàng cho khách (dùng chung mọi phương thức thanh toán trực tuyến). */
@Service
@RequiredArgsConstructor
public class PaymentStatusService {

    private final DonHangRepository donHangRepository;
    private final ThanhToanRepository thanhToanRepository;

    @Transactional(readOnly = true)
    public PaymentStatusDto status(String maKh, String maDonHang) {
        DonHang order = donHangRepository.findById(maDonHang)
                .filter(d -> d.getKhachHang().getMaKh().equals(maKh))
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"));
        ThanhToan payment = findPayment(order.getMaDonHang());
        return new PaymentStatusDto(payment.getTrangThai().name(), payment.getMaGiaoDich());
    }

    private ThanhToan findPayment(String maDonHang) {
        List<ThanhToan> payments = thanhToanRepository.findByDonHangMaDonHangOrderByNgayTaoDesc(maDonHang);
        if (payments.isEmpty()) {
            throw new AppException(HttpStatus.NOT_FOUND, "Không tìm thấy giao dịch thanh toán");
        }
        // Ưu tiên trả về giao dịch đã thanh toán thành công nếu có
        return payments.stream()
                .filter(p -> p.getTrangThai() == TrangThaiThanhToan.DA_THANH_TOAN)
                .findFirst()
                .or(() -> payments.stream()
                        .filter(p -> p.getTrangThai() == TrangThaiThanhToan.CAN_HOAN_TIEN)
                        .findFirst())
                .orElse(payments.get(0));
    }
}
