package nhom10.phonenest.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nhom10.phonenest.enums.TrangThaiDonHang;
import nhom10.phonenest.repository.DonHangRepository;
import nhom10.phonenest.repository.ThanhToanRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.orders.auto-complete-enabled", havingValue = "true", matchIfMissing = true)
public class OrderAutoCompletionScheduler {
    private final DonHangRepository donHangRepository;
    private final DonHangService donHangService;
    private final ThanhToanRepository thanhToanRepository;

    // Không giữ transaction chung: lỗi một đơn không làm rollback các đơn khác.
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void run() {
        // Đơn COD đã giao mà chưa ghi nhận thu tiền: ghi nhận trước để không chặn tự hoàn thành / hoàn tiền.
        for (String id : thanhToanRepository.findDonCodDaGiaoChuaThu()) {
            try {
                if (donHangService.doiSoatCodDaGiao(id)) log.info("Recorded COD payment for delivered order {}", id);
            } catch (RuntimeException ex) {
                log.warn("COD reconciliation failed for order {}; will retry", id, ex);
            }
        }
        var ids = donHangRepository.findAutoCompletionCandidates(TrangThaiDonHang.CHO_KHACH_XAC_NHAN,
                LocalDateTime.now().minusHours(DonHangService.AUTO_COMPLETE_HOURS));
        for (String id : ids) {
            try {
                if (donHangService.tuDongHoanThanh(id)) {
                    log.info("Auto-completed order {}", id);
                }
            } catch (RuntimeException ex) {
                log.warn("Auto-completion failed for order {}; will retry if still eligible", id, ex);
            }
        }
    }
}
