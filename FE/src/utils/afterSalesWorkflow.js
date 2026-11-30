export const AFTER_SALES_STATUS_LABELS = {
  CHO_TIEP_NHAN: 'Chờ tiếp nhận',
  DANG_KIEM_TRA: 'Chờ nhận máy',
  DANG_XAC_MINH: 'Đang xác minh',
  DANG_XU_LY: 'Đang xử lý',
  HOAN_TAT: 'Hoàn tất',
  TU_CHOI: 'Từ chối',
};

export function afterSalesStatusLabel(status, loai) {
  if (status === 'DANG_XU_LY' && loai === 'BAO_HANH') return 'Đang sửa chữa';
  if (status === 'DANG_XU_LY' && loai === 'KHIEU_NAI') return 'Đã gửi phương án';
  return AFTER_SALES_STATUS_LABELS[status] || status;
}
