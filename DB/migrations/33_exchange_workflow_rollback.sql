-- Rollback M33: chỉ chạy khi gỡ bỏ luồng đổi máy V17 và backend tương ứng.
-- Mất dữ liệu phương án đổi / chứng từ thu chênh lệch đã ghi nhận; sao lưu trước.
-- Lưu ý: tồn kho đã giữ cho máy đổi (BienDongKho) KHÔNG được hoàn tác bởi script này.
ALTER TABLE YeuCauDoiTra
  DROP INDEX IF EXISTS uq_return_exchange_receipt,
  DROP COLUMN IF EXISTS hangTraBanDuoc,
  DROP COLUMN IF EXISTS daGiaoMayDoi,
  DROP COLUMN IF EXISTS ngayThuChenhLech,
  DROP COLUMN IF EXISTS maThuChenhLech,
  DROP COLUMN IF EXISTS daKiemTraDoi,
  DROP COLUMN IF EXISTS tienBu,
  DROP COLUMN IF EXISTS giaTriDoi,
  DROP COLUMN IF EXISTS maPhienBanDoi,
  DROP COLUMN IF EXISTS lyDoDoi;
