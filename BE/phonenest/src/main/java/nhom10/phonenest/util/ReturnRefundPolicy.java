package nhom10.phonenest.util;

import nhom10.phonenest.enums.PhuongThucTt;

/** Determine permitted channels from the stored payment, not from user-supplied prose. */
public final class ReturnRefundPolicy {
    private ReturnRefundPolicy() {}
    public static boolean customerAllowed(PhuongThucTt payment, String method) {
        if (payment == null) return false;
        return switch (payment) {
            case COD -> "Chuyển khoản".equals(method);
            case CHUYEN_KHOAN -> "Phương thức thanh toán gốc".equals(method);
            // Đơn ví điện tử cũ (MoMo đã ngừng hỗ trợ): chỉ hoàn qua chuyển khoản thủ công.
            case VI_DIEN_TU -> "Chuyển khoản".equals(method);
        };
    }
    public static String adminMethod(PhuongThucTt payment, String structuredText) {
        if (payment == null) return null;
        return switch (payment) {
            case COD -> "CHUYEN_KHOAN";
            case CHUYEN_KHOAN -> "VNPAY";
            case VI_DIEN_TU -> "CHUYEN_KHOAN";
        };
    }
}
