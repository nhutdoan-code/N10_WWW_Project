package nhom10.phonenest.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import nhom10.phonenest.entity.*;
import nhom10.phonenest.enums.*;
import nhom10.phonenest.exception.AppException;
import nhom10.phonenest.repository.*;
import nhom10.phonenest.util.AfterSalesShipping;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Quy tắc nghiệp vụ của luồng hậu mãi online ở tầng service. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AfterSalesOnlineFlowTest {
    @Mock YeuCauDoiTraRepository repo;
    @Mock DonHangRepository donRepo;
    @Mock ThongBaoService thongBao;
    @Mock NhatKyHoatDongService nhatKy;
    @Mock KhoService khoService;
    @Mock PhienBanSanPhamRepository phienBanRepo;
    @Mock ThanhToanRepository thanhToanRepo;
    @Mock MomoPaymentService momo;
    @Mock VnPayPaymentService vnPay;
    @Mock AfterSalesCustomerConfirmationService customerConfirmation;
    @InjectMocks DoiTraService service;

    YeuCauDoiTra y;
    ChiTietDoiTra line;

    @BeforeEach void setUp() {
        KhachHang kh = new KhachHang(); kh.setMaKh("KH1");
        DonHang don = new DonHang(); don.setMaDonHang("DH1"); don.setKhachHang(kh);
        PhienBanSanPham pb = new PhienBanSanPham(); pb.setMaPhienBan("PB1");
        ChiTietDonHang ctdh = new ChiTietDonHang(); ctdh.setPhienBan(pb); ctdh.setTenSanPham("May"); ctdh.setTenPhienBan("8/128");
        ctdh.setDonGia(new BigDecimal("1000000")); ctdh.setSoLuong(1);
        y = new YeuCauDoiTra(); y.setMaYeuCau("YC1"); y.setDonHang(don); y.setNgayTao(LocalDateTime.now());
        line = new ChiTietDoiTra(); line.setYeuCau(y); line.setChiTietDonHang(ctdh); line.setSoLuong(1);
        line.setLoaiYeuCau(LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        y.getChiTiet().add(line);
        when(repo.findByIdForUpdate("YC1")).thenReturn(Optional.of(y));
    }

    @Test void approvedRefundRequestCanBeRejectedBeforeDeviceArrives() {
        y.setTrangThai(TrangThaiDoiTra.DA_DUYET);
        service.capNhat("YC1", TrangThaiDoiTra.TU_CHOI, "Từ chối: Khác. Khách không gửi máy");
        assertEquals(TrangThaiDoiTra.TU_CHOI, y.getTrangThai());
        verify(thongBao).gui(eq("KH1"), contains("Khách không gửi máy"), any());
    }

    @Test void requestCannotBeRejectedAfterDeviceIsRestocked() {
        y.setTrangThai(TrangThaiDoiTra.DANG_XU_LY);
        line.setDaNhapKho(true);
        assertThrows(AppException.class, () -> service.capNhat("YC1", TrangThaiDoiTra.TU_CHOI, "Từ chối: Khác."));
        assertEquals(TrangThaiDoiTra.DANG_XU_LY, y.getTrangThai());
    }

    @Test void requestCannotBeRejectedAfterRefund() {
        y.setTrangThai(TrangThaiDoiTra.DANG_XU_LY);
        y.setNgayHoanTien(LocalDateTime.now());
        assertThrows(AppException.class, () -> service.capNhat("YC1", TrangThaiDoiTra.TU_CHOI, "Từ chối: Khác."));
    }

    @Test void exchangeDeviceCanBeReceivedBeforePriceDifferenceIsPaid() {
        y.setTrangThai(TrangThaiDoiTra.DA_DUYET);
        line.setLoaiYeuCau(LoaiYeuCauDoiTra.DOI_HANG);
        y.setMaPhienBanDoi("PB2"); y.setTienBu(new BigDecimal("500000"));
        service.markExchangeInspected("YC1");
        service.xacNhanNhapKho("YC1", "AD1", "Đã nhận máy, kiểm tra đạt", false);
        assertTrue(y.isDaKiemTraDoi());
        assertTrue(line.isDaNhapKho());
        assertFalse(Boolean.TRUE.equals(y.getHangTraBanDuoc()));
    }

    @Test void confirmationDeadlineIncludesShippingTime() {
        var confirmations = new AfterSalesCustomerConfirmationService(repo, mock(YeuCauHauMaiRepository.class),
                mock(NhatKyHoatDongRepository.class), thongBao, new ObjectMapper());
        confirmations.request(y, "Đã gửi máy đổi.", 4);
        LocalDateTime deadline = y.getHanXacNhanKhach();
        assertTrue(deadline.isAfter(LocalDateTime.now().plusDays(6)) && deadline.isBefore(LocalDateTime.now().plusDays(8)));
        verify(thongBao).gui(eq("KH1"), contains("trong 7 ngày"), any());
    }

    @Test void shippingDaysFollowOriginalOrderEta() {
        var shipping = new AfterSalesShipping("");
        DonHang don = new DonHang();
        assertEquals(AfterSalesShipping.DEFAULT_SHIP_DAYS, shipping.shipDays(don));
        don.setNgayMua(LocalDateTime.of(2026, 11, 1, 10, 0));
        don.setNgayGiaoDuKienDen(LocalDate.of(2026, 11, 4));
        assertEquals(3, shipping.shipDays(don));
        assertEquals(AfterSalesShipping.DEFAULT_RETURN_ADDRESS, shipping.returnAddress());
        assertTrue(shipping.sendInstruction("YC1").contains("PhoneNest chịu toàn bộ phí gửi"));
    }
}
