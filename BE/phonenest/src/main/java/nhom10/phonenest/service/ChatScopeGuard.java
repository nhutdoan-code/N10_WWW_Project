package nhom10.phonenest.service;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * Chặn sớm (không tốn lượt gọi AI) những câu hỏi CHẮC CHẮN nằm ngoài phạm vi PhoneNest.
 *
 * <p>Trước đây lớp này gọi riêng Gemini để phân loại IN_SCOPE / OUT_OF_SCOPE / UNCLEAR trước khi trả lời.
 * Cách đó có hai lỗi gốc:
 * <ul>
 *   <li>Mỗi câu hỏi tốn thêm một request Gemini (gói miễn phí nhanh chạm giới hạn 429);</li>
 *   <li>Gemini lỗi (503 quá tải / 429) thì trả UNCLEAR và chặn khách bằng câu "Mình chưa xác định được..."
 *       dù câu hỏi hoàn toàn hợp lệ (VD: "nó có màu gì" sau khi vừa được tư vấn một máy).</li>
 * </ul>
 * Nay việc hiểu câu hỏi tiếp nối, câu hỏi lạ và việc từ chối lịch sự câu hỏi ngoài phạm vi do chính lời gọi AI
 * trả lời đảm nhiệm (quy tắc nằm trong prompt chính, có đủ lịch sử hội thoại). Lớp này chỉ còn chặn các yêu cầu
 * ngoài phạm vi rõ ràng; mọi trường hợp còn lại đều cho qua để AI xử lý — không bao giờ chặn vì "chưa rõ".
 */
@Service
public class ChatScopeGuard {

    public enum KetQua {
        IN_SCOPE,
        OUT_OF_SCOPE
    }

    /** Dấu hiệu nhắc tới sản phẩm / dịch vụ PhoneNest: có thì không bao giờ chặn. */
    private static final List<String> TU_KHOA_PHONENEST = List.of(
            "dien thoai", "smartphone", "iphone", "ipad", "samsung", "galaxy", "xiaomi", "oppo", "vivo",
            "realme", "redmi", "poco", "honor", "nokia", "tecno", "infinix", "phu kien", "tai nghe", "sac",
            "op lung", "cuong luc", "san pham", "gia", "mau", "pin", "camera", "man hinh", "chip", "ram",
            "bo nho", "gio hang", "mua", "dat hang", "don hang", "thanh toan", "van chuyen", "giao hang",
            "ship", "bao hanh", "doi tra", "khuyen mai", "voucher", "phonenest", "tai khoan", "may");

    /** Yêu cầu rõ ràng không liên quan đến cửa hàng. */
    private static final List<String> DAU_HIEU_NGOAI_PHAM_VI = List.of(
            // Học tập, lập trình
            "lam bai tap", "giai bai tap", "viet van", "viet tho", "lam tho", "lap trinh java", "lap trinh python",
            "viet code", "sua code", "giai phuong trinh", "dao ham", "tinh tich phan",
            // Thời tiết
            "thoi tiet", "du bao thoi tiet", "nhiet do hom nay",
            // Thể thao, giải trí
            "bong da", "lich thi dau", "ket qua tran dau", "phim anh", "ca si", "bai hat");

    /**
     * @return OUT_OF_SCOPE chỉ khi câu hỏi chắc chắn ngoài phạm vi; ngược lại IN_SCOPE (để AI trả lời).
     */
    public KetQua kiemTraPhamVi(String cauHoi) {
        String k = chuanHoa(cauHoi);
        if (k.isEmpty()) {
            return KetQua.IN_SCOPE;
        }
        boolean nhacToiCuaHang = TU_KHOA_PHONENEST.stream().anyMatch(t -> chuaTu(k, t));
        if (!nhacToiCuaHang && DAU_HIEU_NGOAI_PHAM_VI.stream().anyMatch(t -> chuaTu(k, t))) {
            return KetQua.OUT_OF_SCOPE;
        }
        return KetQua.IN_SCOPE;
    }

    /** So khớp theo ranh giới từ ("ram" không khớp "chuong trinh ram..." bên trong từ khác). */
    private static boolean chuaTu(String vanBan, String tu) {
        return (" " + vanBan + " ").contains(" " + tu + " ");
    }

    static String chuanHoa(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return normalized
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }
}
