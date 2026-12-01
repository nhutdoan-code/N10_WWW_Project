package nhom10.phonenest.service;

import nhom10.phonenest.dto.SanPhamDto;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Xác định khách đang hỏi về MỘT sản phẩm cụ thể ("thông tin chi tiết Vivo V40 5G", "điểm mạnh của iPhone 15")
 * hay về MỘT DÒNG sản phẩm ("các dòng Samsung Galaxy S đáng mua", "Redmi Note nào tốt").
 *
 * <p>So khớp bằng cách tìm TÊN SẢN PHẨM nằm trong câu hỏi (theo ranh giới từ) — không đòi toàn bộ câu hỏi nằm trong
 * tên sản phẩm — nên câu dài, câu tự nhiên vẫn nhận ra đúng máy. Cụm khớp ngắn nằm gọn trong một cụm khớp dài hơn
 * bị loại ("vivo v40" bị "vivo v40 5g" che; "iphone 15" bị "iphone 15 pro max" che).</p>
 *
 * <p>Tên máy quá chung ("12", "8 Pro", "50") chỉ được nhận khi đi kèm hãng ("OnePlus 12", "HONOR 50"),
 * tránh hiểu nhầm "RAM 12GB" hay "camera 50MP" thành tên máy.</p>
 */
final class ChatProductFocus {

    enum Loai { SAN_PHAM, DONG }

    /** sanPham: các máy được gọi đích danh (SAN_PHAM) hoặc toàn bộ máy thuộc dòng (DONG, chưa lọc tồn kho). */
    record KetQua(Loai loai, List<SanPhamDto> sanPham, String tenDong) {}

    /** Từ không đủ đặc trưng để tự nó xác định một máy / một dòng máy. */
    private static final Set<String> TU_CHUNG = Set.of(
            "samsung", "galaxy", "apple", "xiaomi", "mi", "oppo", "vivo", "realme", "nokia", "honor", "huawei",
            "tecno", "infinix", "asus", "sony", "google", "oneplus", "motorola", "itel", "nothing", "phone",
            "pro", "max", "plus", "ultra", "lite", "mini", "fe", "g", "lte", "dien", "thoai", "may");
    /** Từ cho thấy khách hỏi cả dòng / series máy. */
    private static final List<String> HOI_DONG = List.of(
            "dong", "series", "lineup", "cac mau", "nhung mau", "cac may", "nhung may", "cac con", "nhung con");
    /** Hậu tố mạng (5G/4G) khách thường bỏ khi gọi tên máy. */
    private static final List<String> HAU_TO_BO_QUA = List.of(" 5 g", " 4 g", " lte");

    private record Khop(SanPhamDto sanPham, int batDau, int ketThuc, String cum) {
        int doDai() { return ketThuc - batDau; }
        boolean namTrong(Khop khac) {
            return khac != this && khac.doDai() > doDai() && batDau >= khac.batDau && ketThuc <= khac.ketThuc;
        }
    }

    private ChatProductFocus() {}

    static KetQua xacDinh(String cauHoi, List<SanPhamDto> tatCa) {
        if (cauHoi == null || cauHoi.isBlank() || tatCa == null || tatCa.isEmpty()) return null;
        String q = " " + chuanHoa(cauHoi) + " ";

        // "các dòng iPhone 15", "series Galaxy S": hỏi cả dòng, kể cả khi cụm trùng tên một máy cụ thể.
        boolean hoiDong = HOI_DONG.stream().anyMatch(t -> q.contains(" " + t + " "));
        if (hoiDong) {
            KetQua dong = timDong(q, tatCa, true);
            if (dong != null && dong.sanPham().size() >= 2) return dong;
        }

        List<Khop> dayDu = new ArrayList<>();
        for (SanPhamDto s : tatCa) {
            if (s == null || s.tenMay() == null) continue;
            Set<String> hang = tuCuaHang(s);
            Khop tot = null;
            for (String bt : bienTheTen(s)) {
                if (!dacTrung(bt.split(" "), hang, true)) continue;
                Khop k = timCum(q, s, bt);
                if (k != null && (tot == null || k.doDai() > tot.doDai())) tot = k;
            }
            if (tot != null) dayDu.add(tot);
        }
        List<Khop> sp = loaiCumBiChe(dayDu);
        if (!sp.isEmpty()) {
            Map<String, SanPhamDto> theoThuTu = new LinkedHashMap<>();
            sp.stream().sorted((a, b) -> Integer.compare(a.batDau, b.batDau))
                    .forEach(k -> theoThuTu.putIfAbsent(k.sanPham.maSanPham(), k.sanPham));
            return new KetQua(Loai.SAN_PHAM, List.copyOf(theoThuTu.values()), null);
        }
        return timDong(q, tatCa, hoiDong);
    }

    private static KetQua timDong(String q, List<SanPhamDto> tatCa, boolean hoiDong) {
        List<Khop> dong = new ArrayList<>();
        for (SanPhamDto s : tatCa) {
            if (s == null || s.tenMay() == null) continue;
            Set<String> hang = tuCuaHang(s);
            Khop tot = null;
            for (String bt : bienTheTen(s)) {
                Khop k = khopTienToDong(q, s, bt, hang, hoiDong);
                if (k != null && (tot == null || k.doDai() > tot.doDai())) tot = k;
            }
            if (tot != null) dong.add(tot);
        }
        List<Khop> conLai = loaiCumBiChe(dong);
        if (conLai.isEmpty()) return null;
        Map<String, SanPhamDto> thuocDong = new LinkedHashMap<>();
        conLai.forEach(k -> thuocDong.putIfAbsent(k.sanPham.maSanPham(), k.sanPham));
        String tenDong = conLai.stream().map(Khop::cum).distinct()
                .map(ChatProductFocus::hienThi).reduce((a, b) -> a + ", " + b).orElse("");
        return new KetQua(Loai.DONG, List.copyOf(thuocDong.values()), tenDong);
    }

    /**
     * Các cách khách có thể gọi tên máy: tên gốc, tên kèm hãng ("OnePlus 12", "Samsung Galaxy S20"),
     * tên bỏ hãng ("Galaxy S24" của "Samsung Galaxy S24") và các bản bỏ hậu tố 5G/4G.
     */
    private static List<String> bienTheTen(SanPhamDto s) {
        String ten = chuanHoa(s.tenMay());
        String hang = chuanHoa(s.tenThuongHieu());
        List<String> kq = new ArrayList<>();
        if (ten.isBlank()) return kq;
        kq.add(ten);
        if (!hang.isBlank()) {
            if (ten.startsWith(hang + " ")) {
                kq.add(ten.substring(hang.length() + 1));
            } else if (!ten.equals(hang)) {
                kq.add(hang + " " + ten);
            }
        }
        for (String t : List.copyOf(kq)) {
            for (String hauTo : HAU_TO_BO_QUA) {
                if (t.endsWith(hauTo)) {
                    String core = t.substring(0, t.length() - hauTo.length()).trim();
                    if (core.matches(".*\\d.*") && core.contains(" ")) kq.add(core);
                }
            }
        }
        return kq;
    }

    private static Set<String> tuCuaHang(SanPhamDto s) {
        String hang = chuanHoa(s.tenThuongHieu());
        return hang.isBlank() ? Set.of() : Set.of(hang.split(" "));
    }

    /**
     * Cụm đủ đặc trưng khi có một từ riêng (không phải hãng / từ chung / số), hoặc — với tên máy đầy đủ —
     * gồm hãng kèm số đời máy ("oneplus 12", "nothing phone 2").
     */
    private static boolean dacTrung(String[] tu, Set<String> hang, boolean dayDu) {
        boolean coTuRieng = Arrays.stream(tu).anyMatch(t -> !TU_CHUNG.contains(t) && !hang.contains(t) && !t.matches("\\d+"));
        if (coTuRieng) return true;
        return dayDu && Arrays.stream(tu).anyMatch(hang::contains) && Arrays.stream(tu).anyMatch(t -> t.matches("\\d+"));
    }

    private static Khop timCum(String q, SanPhamDto s, String cum) {
        int i = q.indexOf(" " + cum + " ");
        if (i < 0) return null;
        return new Khop(s, i + 1, i + 1 + cum.length(), cum);
    }

    /** Tiền tố dài nhất của tên máy xuất hiện trong câu hỏi, đủ đặc trưng để coi là một dòng sản phẩm. */
    private static Khop khopTienToDong(String q, SanPhamDto s, String ten, Set<String> hang, boolean hoiDong) {
        String[] tu = ten.split(" ");
        for (int k = hoiDong ? tu.length : tu.length - 1; k >= 1; k--) {
            String[] dau = Arrays.copyOf(tu, k);
            if (!dacTrung(dau, hang, false)) continue;
            // Một từ đơn lẻ chỉ coi là dòng khi đủ dài ("redmi", "reno"), tránh khớp nhầm chữ cái rời.
            if (k == 1 && dau[0].length() < 3) continue;
            // Cụm kết thúc bằng số là một đời máy ("galaxy s 24"), không phải dòng — trừ khi khách nói rõ "dòng".
            if (!hoiDong && dau[k - 1].matches("\\d+")) continue;
            Khop khop = timCum(q, s, String.join(" ", dau));
            if (khop != null) return khop;
        }
        return null;
    }

    private static List<Khop> loaiCumBiChe(List<Khop> ds) {
        return ds.stream().filter(k -> ds.stream().noneMatch(k::namTrong)).toList();
    }

    private static String hienThi(String cum) {
        return Arrays.stream(cum.split(" "))
                .map(t -> t.equals("ip") ? "iPhone" : t.length() <= 2 ? t.toUpperCase(Locale.ROOT)
                        : Character.toUpperCase(t.charAt(0)) + t.substring(1))
                .reduce((a, b) -> a + " " + b).orElse(cum);
    }

    /** Chuẩn hóa: bỏ dấu, tách chữ/số ("S24" -> "s 24"), "iphone" -> "ip". */
    static String chuanHoa(String value) {
        if (value == null || value.isBlank()) return "";
        String r = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
        r = r.replaceAll("([a-z])([0-9])", "$1 $2").replaceAll("([0-9])([a-z])", "$1 $2");
        r = r.replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
        return (" " + r + " ").replace(" iphone ", " ip ").trim();
    }
}
