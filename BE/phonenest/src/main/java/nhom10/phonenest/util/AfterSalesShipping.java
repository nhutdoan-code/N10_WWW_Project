package nhom10.phonenest.util;

import nhom10.phonenest.entity.DonHang;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;

/**
 * Vận chuyển hậu mãi cho cửa hàng online: khách gửi máy về trung tâm hậu mãi (PhoneNest chịu toàn bộ phí),
 * cửa hàng gửi máy đổi / máy bảo hành về địa chỉ nhận hàng của đơn.
 */
@Component
public class AfterSalesShipping {
    public static final String DEFAULT_RETURN_ADDRESS = "Trung tâm hậu mãi PhoneNest, TP. Hồ Chí Minh";
    /** Dùng khi đơn cũ không có ngày giao dự kiến. */
    public static final int DEFAULT_SHIP_DAYS = 5;

    private final String returnAddress;

    public AfterSalesShipping(@Value("${app.after-sales.return-address:}") String returnAddress) {
        this.returnAddress = returnAddress == null || returnAddress.isBlank() ? DEFAULT_RETURN_ADDRESS : returnAddress.trim();
    }

    public String returnAddress() { return returnAddress; }

    /** Hướng dẫn gửi máy về, đính kèm thông báo duyệt yêu cầu. */
    public String sendInstruction(String requestId) {
        return "Vui lòng đóng gói máy kèm phụ kiện, ghi mã " + requestId + " ngoài gói hàng và gửi về: "
                + returnAddress + ". PhoneNest chịu toàn bộ phí gửi (chọn hình thức người nhận trả phí).";
    }

    /** Số ngày giao dự kiến tới địa chỉ của khách, lấy theo đơn gốc (M22). */
    public int shipDays(DonHang order) {
        if (order == null || order.getNgayMua() == null || order.getNgayGiaoDuKienDen() == null) return DEFAULT_SHIP_DAYS;
        long days = ChronoUnit.DAYS.between(order.getNgayMua().toLocalDate(), order.getNgayGiaoDuKienDen());
        return (int) Math.max(1, Math.min(days, 14));
    }
}
