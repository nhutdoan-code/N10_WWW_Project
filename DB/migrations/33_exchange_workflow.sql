-- PhoneNest M33 (V17): phương án đổi máy có cấu trúc + xử lý hàng trả (cộng tồn bán / cách ly).
-- Không lưu IMEI/Serial. Chạy sau migration 32 trên database đang dùng (sao lưu trước).
-- Cài mới: phonenest_full.sql đã gồm các cột này, KHÔNG chạy lại file này.
--   lyDoDoi          : lý do đổi (Máy lỗi / Giao sai hàng = đổi 1–1; Đổi ý / Không đúng mô tả = đổi lên)
--   maPhienBanDoi    : phiên bản máy đổi (giữ tồn khi Admin duyệt, giải phóng khi từ chối)
--   giaTriDoi        : giá trị thực mua của dòng hàng cũ sau phân bổ ưu đãi
--   tienBu           : chênh lệch khách phải trả thêm (0 với đổi 1–1)
--   daKiemTraDoi     : đã nhận và kiểm tra máy cũ đạt (bắt buộc trước khi duyệt)
--   maThuChenhLech   : mã chứng từ thu chênh lệch thực tế (duy nhất)
--   ngayThuChenhLech : thời điểm ghi nhận thu chênh lệch
--   daGiaoMayDoi     : đã giao máy đổi cho khách
--   hangTraBanDuoc   : hàng trả đã được cộng lại tồn bán (1) hay cách ly (0); NULL = chưa xử lý / dữ liệu cũ
ALTER TABLE YeuCauDoiTra
  ADD COLUMN IF NOT EXISTS lyDoDoi VARCHAR(50) NULL,
  ADD COLUMN IF NOT EXISTS maPhienBanDoi VARCHAR(50) NULL,
  ADD COLUMN IF NOT EXISTS giaTriDoi DECIMAL(15,2) NULL,
  ADD COLUMN IF NOT EXISTS tienBu DECIMAL(15,2) NULL,
  ADD COLUMN IF NOT EXISTS daKiemTraDoi TINYINT(1) NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS maThuChenhLech VARCHAR(150) NULL,
  ADD COLUMN IF NOT EXISTS ngayThuChenhLech DATETIME NULL,
  ADD COLUMN IF NOT EXISTS daGiaoMayDoi TINYINT(1) NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS hangTraBanDuoc TINYINT(1) NULL,
  ADD UNIQUE INDEX IF NOT EXISTS uq_return_exchange_receipt (maThuChenhLech);
