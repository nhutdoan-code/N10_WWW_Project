package nhom10.phonenest.service;

import nhom10.phonenest.dto.SanPhamDto;
import nhom10.phonenest.enums.TrangThaiSanPham;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Nhận diện máy / dòng máy trên đúng danh mục tên thật của PhoneNest (kể cả tên thiếu hãng như "12", "Galaxy S20"). */
class ChatProductFocusTest {

    private static final String[][] DANH_MUC = {
            {"iPhone 15", "Apple"}, {"iPhone 15 Plus", "Apple"}, {"iPhone 15 Pro", "Apple"}, {"iPhone 15 Pro Max", "Apple"},
            {"iPhone 16", "Apple"}, {"iPhone 16 Pro Max", "Apple"},
            {"Galaxy S20", "Samsung"}, {"Galaxy S20 Ultra", "Samsung"}, {"Galaxy S20+", "Samsung"},
            {"Samsung Galaxy A14 5G", "Samsung"}, {"Samsung Galaxy A55 5G", "Samsung"},
            {"Samsung Galaxy S23", "Samsung"}, {"Samsung Galaxy S24 Ultra", "Samsung"}, {"Samsung Galaxy S25+", "Samsung"},
            {"Samsung Galaxy Z Flip6", "Samsung"}, {"Samsung Galaxy Z Fold6", "Samsung"},
            {"vivo V40 5G", "vivo"}, {"vivo V60 5G", "vivo"}, {"vivo Y100", "vivo"}, {"vivo Y36", "vivo"}, {"X100 Pro", "vivo"},
            {"12", "OnePlus"}, {"13", "OnePlus"}, {"8 Pro", "OnePlus"}, {"50", "HONOR"}, {"50 Lite", "HONOR"},
            {"Phone (2)", "Nothing"}, {"5.3", "Nokia"}, {"GT", "Realme"},
            {"Redmi 13C", "Xiaomi"}, {"Redmi Note 12", "Xiaomi"}, {"Redmi Note 13 Pro", "Xiaomi"},
            {"Xiaomi 14", "Xiaomi"}, {"Xiaomi 14 Ultra", "Xiaomi"},
            {"OPPO Reno11 F 5G", "OPPO"}, {"OPPO Reno15", "OPPO"}, {"Reno11 Pro 5G", "OPPO"}, {"OPPO Find X8 Pro", "OPPO"},
    };
    private static final List<SanPhamDto> TAT_CA = taoDanhMuc();

    private static List<SanPhamDto> taoDanhMuc() {
        List<SanPhamDto> ds = new ArrayList<>();
        for (int i = 0; i < DANH_MUC.length; i++) {
            ds.add(new SanPhamDto("SP" + i, "L1", "Điện thoại", "TH", DANH_MUC[i][1], DANH_MUC[i][0],
                    BigDecimal.valueOf(1_000_000L * (i + 1)), null, null, 5, TrangThaiSanPham.DANG_KINH_DOANH,
                    null, null, List.of(), List.of()));
        }
        return ds;
    }

    private static List<String> ten(ChatProductFocus.KetQua kq) {
        return kq.sanPham().stream().map(SanPhamDto::tenMay).toList();
    }

    @Test
    @DisplayName("Câu dài vẫn nhận đúng máy: 'thông tin chi tiết của con Vivo V40 5G'")
    void chiTietVivoV40() {
        var kq = ChatProductFocus.xacDinh("cho tôi thông tin chi tiết của con Vivo V40 5G", TAT_CA);
        assertThat(kq.loai()).isEqualTo(ChatProductFocus.Loai.SAN_PHAM);
        assertThat(ten(kq)).containsExactly("vivo V40 5G");
    }

    @Test
    @DisplayName("Bỏ hậu tố 5G vẫn nhận đúng: 'Điểm mạnh của chiếc Vivo V40'")
    void diemManhVivoV40() {
        var kq = ChatProductFocus.xacDinh("Điểm mạnh của chiếc Vivo V40", TAT_CA);
        assertThat(ten(kq)).containsExactly("vivo V40 5G");
    }

    @Test
    @DisplayName("'Các dòng Samsung Galaxy S đáng mua' -> chỉ dòng Galaxy S, không lẫn A / Z Fold / Z Flip")
    void dongGalaxyS() {
        var kq = ChatProductFocus.xacDinh("Các dòng Samsung Galaxy S đáng mua", TAT_CA);
        assertThat(kq.loai()).isEqualTo(ChatProductFocus.Loai.DONG);
        assertThat(ten(kq)).containsExactlyInAnyOrder("Galaxy S20", "Galaxy S20 Ultra", "Galaxy S20+",
                "Samsung Galaxy S23", "Samsung Galaxy S24 Ultra", "Samsung Galaxy S25+");
        assertThat(kq.tenDong()).isEqualTo("Samsung Galaxy S");
    }

    @Test
    @DisplayName("'các dòng iPhone 15' -> cả dòng iPhone 15 (không chỉ máy iPhone 15)")
    void dongIphone15() {
        var kq = ChatProductFocus.xacDinh("các dòng iPhone 15", TAT_CA);
        assertThat(kq.loai()).isEqualTo(ChatProductFocus.Loai.DONG);
        assertThat(ten(kq)).containsExactlyInAnyOrder("iPhone 15", "iPhone 15 Plus", "iPhone 15 Pro", "iPhone 15 Pro Max");
    }

    @Test
    @DisplayName("Redmi Note nào tốt -> dòng Redmi Note, không lẫn Redmi 13C")
    void dongRedmiNote() {
        var kq = ChatProductFocus.xacDinh("Redmi Note nào tốt", TAT_CA);
        assertThat(kq.loai()).isEqualTo(ChatProductFocus.Loai.DONG);
        assertThat(ten(kq)).containsExactlyInAnyOrder("Redmi Note 12", "Redmi Note 13 Pro");
    }

    @Test
    @DisplayName("OPPO Reno -> gồm cả máy tên không ghi hãng (Reno11 Pro 5G), không lẫn Find X8")
    void dongOppoReno() {
        var kq = ChatProductFocus.xacDinh("tư vấn oppo reno", TAT_CA);
        assertThat(ten(kq)).containsExactlyInAnyOrder("OPPO Reno11 F 5G", "OPPO Reno15", "Reno11 Pro 5G");
    }

    @Test
    @DisplayName("So sánh 2 máy: giữ cả hai, máy ngắn bị máy dài che thì bỏ")
    void soSanhHaiMay() {
        var kq = ChatProductFocus.xacDinh("so sánh iPhone 15 và iPhone 15 Pro Max", TAT_CA);
        assertThat(ten(kq)).containsExactly("iPhone 15", "iPhone 15 Pro Max");
        assertThat(ten(ChatProductFocus.xacDinh("iphone 15 pro max giá bao nhiêu", TAT_CA)))
                .containsExactly("iPhone 15 Pro Max");
    }

    @Test
    @DisplayName("Tên chỉ là số chỉ khớp khi kèm hãng: 'OnePlus 12', 'HONOR 50 Lite', 'Nothing Phone 2'")
    void tenSoCanKemHang() {
        assertThat(ten(ChatProductFocus.xacDinh("OnePlus 12 có tốt không", TAT_CA))).containsExactly("12");
        assertThat(ten(ChatProductFocus.xacDinh("honor 50 lite pin bao nhiêu", TAT_CA))).containsExactly("50 Lite");
        assertThat(ten(ChatProductFocus.xacDinh("nothing phone 2 thế nào", TAT_CA))).containsExactly("Phone (2)");
    }

    @ParameterizedTest
    @DisplayName("Câu hỏi theo nhu cầu / thông số không bị hiểu nhầm thành tên máy")
    @ValueSource(strings = {"tư vấn máy RAM 12GB camera 50MP", "điện thoại samsung nào chụp ảnh đẹp",
            "máy nào pin trâu dưới 8 triệu", "có máy 8 pro nào không", "gợi ý điện thoại chơi game", "vivo nào rẻ"})
    void khongNhamTenMay(String cauHoi) {
        assertThat(ChatProductFocus.xacDinh(cauHoi, TAT_CA)).isNull();
    }
}
