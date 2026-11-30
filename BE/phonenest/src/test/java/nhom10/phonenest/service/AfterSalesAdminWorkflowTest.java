package nhom10.phonenest.service;

import nhom10.phonenest.dto.HauMaiDto;
import nhom10.phonenest.entity.*;
import nhom10.phonenest.enums.*;
import nhom10.phonenest.exception.AppException;
import nhom10.phonenest.repository.*;
import nhom10.phonenest.util.AfterSalesShipping;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Luồng hậu mãi online: duyệt → khách gửi máy về (miễn phí) → nhận & kiểm tra → hoàn tiền / gửi máy → khách xác nhận. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AfterSalesAdminWorkflowTest {
    @Mock YeuCauDoiTraRepository returns;
    @Mock YeuCauHauMaiRepository after;
    @Mock NhatKyHoatDongRepository logs;
    @Mock NhatKyHoatDongService audit;
    @Mock DoiTraService returnService;
    @Mock HauMaiService afterService;
    @Mock ThongBaoService notifications;
    @Mock TaiKhoanRepository accounts;
    @Mock ThanhToanRepository payments;
    @Mock AfterSalesCustomerConfirmationService customerConfirmation;
    @Mock AfterSalesShipping shipping;
    @InjectMocks AfterSalesAdminWorkflow workflow;

    @BeforeEach void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("AD1", null, "ROLE_ADMIN"));
        when(shipping.sendInstruction(anyString())).thenAnswer(i -> "Gửi về: Kho HCM. PhoneNest chịu toàn bộ phí gửi.");
        when(shipping.shipDays(any())).thenReturn(4);
    }
    @AfterEach void tearDown() { SecurityContextHolder.clearContext(); }

    private static AfterSalesAdminWorkflow.Action act(String action) { return act(action, null, null, null, null, null); }
    private static AfterSalesAdminWorkflow.Action act(String action, String note, String reason, Boolean passed, String reference, String outcome) {
        return new AfterSalesAdminWorkflow.Action(action, note, reason, null, passed, false, reference, outcome);
    }

    private YeuCauDoiTra returnRequest(TrangThaiDoiTra status, LoaiYeuCauDoiTra type) {
        KhachHang kh = new KhachHang(); kh.setMaKh("KH1");
        DonHang don = new DonHang(); don.setMaDonHang("DH1"); don.setKhachHang(kh);
        YeuCauDoiTra y = new YeuCauDoiTra(); y.setMaYeuCau("YC1"); y.setDonHang(don); y.setTrangThai(status);
        ChiTietDoiTra item = new ChiTietDoiTra(); item.setLoaiYeuCau(type); item.setSoLuong(1); y.getChiTiet().add(item);
        when(returns.findByIdForUpdate("YC1")).thenReturn(Optional.of(y));
        return y;
    }
    private YeuCauHauMai afterRequest(TrangThaiHauMai status, LoaiHauMai type) {
        KhachHang kh = new KhachHang(); kh.setMaKh("KH1");
        YeuCauHauMai h = new YeuCauHauMai(); h.setMaYeuCau("HM1"); h.setKhachHang(kh); h.setLoai(type); h.setTrangThai(status);
        when(after.findByIdForUpdate("HM1")).thenReturn(Optional.of(h));
        return h;
    }

    @Test void approveReturnSendsFreeShippingInstructionWithoutAdminNote() {
        returnRequest(TrangThaiDoiTra.CHO_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        workflow.execute("return", "YC1", act("APPROVE"));
        verify(returnService).capNhat(eq("YC1"), eq(TrangThaiDoiTra.DA_DUYET),
                argThat(m -> m.contains("đã được duyệt") && m.contains("PhoneNest chịu toàn bộ phí gửi")));
    }

    @Test void rejectRequiresReasonFromList() {
        returnRequest(TrangThaiDoiTra.CHO_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        assertThrows(AppException.class, () -> workflow.execute("return", "YC1", act("REJECT", "", "", null, null, null)));
        verifyNoInteractions(returnService);
        workflow.execute("return", "YC1", act("REJECT", null, "Quá hạn chính sách", null, null, null));
        verify(returnService).capNhat(eq("YC1"), eq(TrangThaiDoiTra.TU_CHOI), argThat(m -> m.startsWith("Từ chối: Quá hạn chính sách")));
    }

    @Test void rejectIsNotAllowedAfterDeviceReceived() {
        returnRequest(TrangThaiDoiTra.DANG_XU_LY, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        assertThrows(AppException.class, () -> workflow.execute("return", "YC1", act("REJECT", null, "Khác", null, null, null)));
        verifyNoInteractions(returnService);
    }

    @Test void receivePassedRestocksAndMovesToRefund() {
        returnRequest(TrangThaiDoiTra.DA_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        workflow.execute("return", "YC1", act("RECEIVE", null, null, true, null, null));
        verify(returnService).xacNhanNhapKho("YC1", "AD1", "Đã nhận máy, kiểm tra đạt", false);
        verify(returnService).capNhat(eq("YC1"), eq(TrangThaiDoiTra.DANG_XU_LY), argThat(m -> m.contains("đang hoàn tiền")));
        verify(returnService, never()).markExchangeInspected(any());
    }

    @Test void receiveFailedRejectsAndPromisesFreeReturnOfDevice() {
        returnRequest(TrangThaiDoiTra.DA_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        workflow.execute("return", "YC1", act("RECEIVE", "Màn hình nứt", "Không đủ điều kiện", false, null, null));
        verify(returnService).capNhat(eq("YC1"), eq(TrangThaiDoiTra.TU_CHOI),
                argThat(m -> m.contains("Màn hình nứt") && m.contains("gửi trả máy") && m.contains("miễn phí")));
        verify(returnService, never()).xacNhanNhapKho(any(), any(), any(), anyBoolean());
    }

    @Test void receiveRequiresInspectionResult() {
        returnRequest(TrangThaiDoiTra.DA_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        assertThrows(AppException.class, () -> workflow.execute("return", "YC1", act("RECEIVE")));
        verifyNoInteractions(returnService);
    }

    @Test void receiveExchangeAsksForPriceDifference() {
        var y = returnRequest(TrangThaiDoiTra.DA_DUYET, LoaiYeuCauDoiTra.DOI_HANG);
        y.setTienBu(new BigDecimal("1500000"));
        workflow.execute("return", "YC1", act("RECEIVE", null, null, true, null, null));
        verify(returnService).markExchangeInspected("YC1");
        verify(returnService).capNhat(eq("YC1"), eq(TrangThaiDoiTra.DANG_XU_LY), argThat(m -> m.contains("chênh lệch")));
    }

    @Test void shipExchangeAddsShippingDaysToConfirmationDeadline() {
        var y = returnRequest(TrangThaiDoiTra.DANG_XU_LY, LoaiYeuCauDoiTra.DOI_HANG);
        y.getChiTiet().get(0).setDaNhapKho(true);
        workflow.execute("return", "YC1", act("SHIP", null, null, null, "GHN123", null));
        verify(returnService).handoverExchange("YC1");
        verify(customerConfirmation).request(same(y), argThat((String m) -> m.contains("GHN123") && m.contains("4 ngày")), eq(4));
    }

    @Test void shipIsOnlyForExchange() {
        returnRequest(TrangThaiDoiTra.DANG_XU_LY, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        assertThrows(AppException.class, () -> workflow.execute("return", "YC1", act("SHIP")));
    }

    @Test void adminNoteIsLimited() {
        returnRequest(TrangThaiDoiTra.CHO_DUYET, LoaiYeuCauDoiTra.TRA_HANG_HOAN_TIEN);
        assertThrows(AppException.class, () -> workflow.execute("return", "YC1", act("APPROVE", "x".repeat(201), null, null, null, null)));
    }

    @Test void warrantyApproveWaitsForDeviceWithFreeShipping() {
        afterRequest(TrangThaiHauMai.CHO_TIEP_NHAN, LoaiHauMai.BAO_HANH);
        workflow.execute("after", "HM1", act("APPROVE"));
        verify(afterService).xuLy(eq("HM1"), argThat((HauMaiDto.XuLyRequest r) ->
                r.trangThai() == TrangThaiHauMai.DANG_KIEM_TRA && r.ghiChuXuLy().contains("chịu toàn bộ phí gửi")));
    }

    @Test void warrantyReceivePassedStartsRepair() {
        afterRequest(TrangThaiHauMai.DANG_KIEM_TRA, LoaiHauMai.BAO_HANH);
        workflow.execute("after", "HM1", act("RECEIVE", null, null, true, null, null));
        verify(afterService).xuLy(eq("HM1"), argThat((HauMaiDto.XuLyRequest r) -> r.trangThai() == TrangThaiHauMai.DANG_XU_LY));
    }

    @Test void warrantyShipRequiresOutcomeAndRequestsConfirmation() {
        var h = afterRequest(TrangThaiHauMai.DANG_XU_LY, LoaiHauMai.BAO_HANH);
        assertThrows(AppException.class, () -> workflow.execute("after", "HM1", act("SHIP")));
        workflow.execute("after", "HM1", act("SHIP", "Thay pin", null, null, "VTP9", "Thay linh kiện miễn phí"));
        assertEquals("Kết quả bảo hành: Thay linh kiện miễn phí. Thay pin", h.getKetQuaXuLy());
        verify(customerConfirmation).request(same(h), argThat((String m) -> m.contains("VTP9")), eq(4));
    }

    @Test void complaintResolveSendsSingleNotificationWithConfirmation() {
        var h = afterRequest(TrangThaiHauMai.DANG_XAC_MINH, LoaiHauMai.KHIEU_NAI);
        assertThrows(AppException.class, () -> workflow.execute("after", "HM1", act("RESOLVE")));
        workflow.execute("after", "HM1", new AfterSalesAdminWorkflow.Action("RESOLVE", null, null, "Tặng voucher 200.000đ", null, null, null, null));
        verify(afterService).xuLy(eq("HM1"), argThat((HauMaiDto.XuLyRequest r) -> r.trangThai() == TrangThaiHauMai.DANG_XU_LY), eq(false));
        verify(customerConfirmation).request(same(h), contains("Tặng voucher"), eq(0));
        verifyNoInteractions(notifications);
    }

    @Test void closedRequestCannotBeChanged() {
        afterRequest(TrangThaiHauMai.HOAN_TAT, LoaiHauMai.BAO_HANH);
        assertThrows(AppException.class, () -> workflow.execute("after", "HM1", act("APPROVE")));
        verifyNoInteractions(afterService);
    }

    @Test void warrantyCannotCloseBeforeHandover() {
        var y = new YeuCauHauMai(); y.setLoai(LoaiHauMai.BAO_HANH); y.setTrangThai(TrangThaiHauMai.DANG_XU_LY);
        when(after.findByIdForUpdate("HM1")).thenReturn(Optional.of(y));
        assertThrows(AppException.class, () -> workflow.checkCompletion("after", "HM1"));
        verifyNoInteractions(afterService);
    }
    @Test void exchangeCannotCloseBeforeDelivery() {
        var y = new YeuCauDoiTra(); var item = new ChiTietDoiTra(); item.setLoaiYeuCau(LoaiYeuCauDoiTra.DOI_HANG); y.getChiTiet().add(item);
        when(returns.findByIdForUpdate("YC1")).thenReturn(Optional.of(y));
        assertThrows(AppException.class, () -> workflow.checkCompletion("return", "YC1"));
        verifyNoInteractions(returnService);
    }
}
