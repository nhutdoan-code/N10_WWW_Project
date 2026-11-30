package nhom10.phonenest.repository;

import jakarta.persistence.LockModeType;
import nhom10.phonenest.entity.ThanhToan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ThanhToanRepository extends JpaRepository<ThanhToan, String>, KhoaThanhToanRepository {
    List<ThanhToan> findByDonHangMaDonHangOrderByNgayTaoDesc(String ma);

    Optional<ThanhToan> findByMaGiaoDich(String maGiaoDich);

    /** Đơn COD đã giao (hoặc chờ khách xác nhận) nhưng thanh toán vẫn chưa ghi nhận thu tiền. */
    @Query("select distinct t.donHang.maDonHang from ThanhToan t where t.phuongThuc = nhom10.phonenest.enums.PhuongThucTt.COD"
            + " and t.trangThai = nhom10.phonenest.enums.TrangThaiThanhToan.CHO_THANH_TOAN and t.ngayThanhToan is null"
            + " and t.donHang.trangThai in (nhom10.phonenest.enums.TrangThaiDonHang.CHO_KHACH_XAC_NHAN, nhom10.phonenest.enums.TrangThaiDonHang.DA_GIAO)")
    List<String> findDonCodDaGiaoChuaThu();

    // 2B.7E: findByMaGiaoDichForUpdate nam o KhoaThanhToanRepository (khoa + nap lai). Ban @Lock cu tra ve
    // ban ghi da nap truoc do (paymentRef) voi trang thai cu -> IPN that bai den sau co the ghi de DA_THANH_TOAN.
}
