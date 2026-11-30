import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import Modal from '../../components/Modal';
import MoneyInput from '../../components/MoneyInput';
import StatusBadge from '../../components/StatusBadge';
import { CANCEL_REASONS, ORDER_STATUS } from '../../config/constants';
import { PAYMENT_LABELS, PAYMENT_METHOD_LABELS, paymentView, canConfirmCodPayment } from '../../utils/adminOrderPayment';
import useFetch from '../../hooks/useFetch';
import useToast from '../../hooks/useToast';
import { adminService } from '../../service/adminService';
import {
  errorMessage,
  formatDate,
  formatPrice
} from '../../utils/format';

// Chỉ hiển thị các bước tiếp theo hợp lệ.
// Backend cũng phải kiểm tra quy tắc này.
const NEXT = {
  CHO_XAC_NHAN: ['DA_XAC_NHAN', 'DA_HUY'],
  DA_XAC_NHAN: ['DANG_CHUAN_BI', 'DA_HUY'],
  DANG_CHUAN_BI: ['DANG_GIAO', 'DA_HUY'],
  DANG_GIAO: [],
  CHO_KHACH_XAC_NHAN: [],
  DA_GIAO: [],
  DA_HUY: [],
};

const empty = {
  q: '',
  trangThai: '',
  phuongThucTt: '',
  trangThaiThanhToan: '',
  from: '',
  to: '',
  minTotal: '',
  maxTotal: '',
  sort: 'ngay_moi',
  ngayTheo: 'ngayMua',
  size: 20
};

const readOrderFilters = (searchParams) => {
  const initial = { ...empty };
  const status = searchParams.get('trangThai') || '';
  if (Object.prototype.hasOwnProperty.call(ORDER_STATUS, status)) initial.trangThai = status;
  if (Object.hasOwn(PAYMENT_METHOD_LABELS, searchParams.get('phuongThucTt'))) initial.phuongThucTt = searchParams.get('phuongThucTt');
  if (Object.hasOwn(PAYMENT_LABELS, searchParams.get('trangThaiThanhToan'))) initial.trangThaiThanhToan = searchParams.get('trangThaiThanhToan');
  initial.q = searchParams.get('q') || '';
  initial.from = searchParams.get('from') || '';
  initial.to = searchParams.get('to') || '';
  initial.minTotal = searchParams.get('minTotal') || '';
  initial.maxTotal = searchParams.get('maxTotal') || '';
  initial.ngayTheo = searchParams.get('ngayTheo') === 'ngayGiao' ? 'ngayGiao' : 'ngayMua';
  if (['ngay_moi', 'ngay_cu', 'tien_cao', 'tien_thap', 'ngay_giao_moi'].includes(searchParams.get('sort'))) {
    initial.sort = searchParams.get('sort');
  } else if (initial.ngayTheo === 'ngayGiao') {
    initial.sort = 'ngay_giao_moi';
  }
  const size = Number(searchParams.get('size'));
  if ([10, 20, 50].includes(size)) initial.size = size;
  return initial;
};

const orderFiltersToSearchParams = (filters) => {
  const params = new URLSearchParams();
  ['q', 'trangThai', 'phuongThucTt', 'trangThaiThanhToan', 'from', 'to', 'minTotal', 'maxTotal'].forEach((key) => {
    if (filters[key]) params.set(key, String(filters[key]));
  });
  if (filters.ngayTheo !== 'ngayMua') params.set('ngayTheo', filters.ngayTheo);
  if (filters.sort !== empty.sort) params.set('sort', filters.sort);
  if (filters.size !== empty.size) params.set('size', String(filters.size));
  return params;
};

export default function AdminOrdersPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const [draft, setDraft] = useState(() => readOrderFilters(searchParams));
  const [filter, setFilter] = useState(() => readOrderFilters(searchParams));
  const [page, setPage] = useState(0);

  const [selected, setSelected] = useState(null);
  const [confirmingCod, setConfirmingCod] = useState(false);
  const [xacNhanGiao, setXacNhanGiao] = useState(null);
  const [dangGui, setDangGui] = useState(false);
  const [cancelOrder, setCancelOrder] = useState(null);
  const [cancelReason, setCancelReason] = useState(CANCEL_REASONS[0]);
  const [cancelNote, setCancelNote] = useState('');
  const [cancelSubmitting, setCancelSubmitting] = useState(false);
  const [momoRefundStatus, setMomoRefundStatus] = useState(null);
  const [refundingMomo, setRefundingMomo] = useState(false);
  const [vnPayRefundStatus, setVnPayRefundStatus] = useState(null);
  const [refundingVnPay, setRefundingVnPay] = useState(false);

  const toast = useToast();

  useEffect(() => {
    setMomoRefundStatus(null);
    if (!selected || selected.phuongThucTt !== 'VI_DIEN_TU') return undefined;
    let active = true;
    adminService.momoRefundStatus(selected.maDonHang)
      .then((status) => { if (active) setMomoRefundStatus(status); })
      .catch((error) => { if (active) toast(errorMessage(error), 'error'); });
    return () => { active = false; };
  }, [selected?.maDonHang, selected?.phuongThucTt]);

  useEffect(() => {
    setVnPayRefundStatus(null);
    if (!selected || selected.phuongThucTt !== 'CHUYEN_KHOAN') return undefined;
    let active = true;
    adminService.vnPayRefundStatus(selected.maDonHang)
      .then((status) => { if (active) setVnPayRefundStatus(status); })
      .catch((error) => { if (active) toast(errorMessage(error), 'error'); });
    return () => { active = false; };
  }, [selected?.maDonHang, selected?.phuongThucTt]);

  const refundPendingMomo = async () => {
    if (!selected || refundingMomo) return;
    if (!window.confirm(`Xác nhận yêu cầu MoMo hoàn ${formatPrice(selected.tongTien)} về giao dịch gốc?`)) return;
    setRefundingMomo(true);
    try {
      await adminService.refundMomoPayment(selected.maDonHang);
      const nextStatus = await adminService.momoRefundStatus(selected.maDonHang);
      setMomoRefundStatus(nextStatus);
      toast('MoMo đã xác nhận hoàn tiền');
      reload();
      await refreshSelectedPayment(selected.maDonHang);
    } catch (error) {
      toast(errorMessage(error), 'error');
    } finally {
      setRefundingMomo(false);
    }
  };

  const refundPendingVnPay = async () => {
    if (!selected || refundingVnPay) return;
    const retrying = vnPayRefundStatus?.status === 'DANG_HOAN_TIEN';
    const confirmation = retrying
      ? 'Yêu cầu hoàn trước đó chưa có kết quả cuối. Gửi lại đúng yêu cầu cũ để VNPay trả trạng thái mới nhất? Hệ thống giữ nguyên mã yêu cầu, số tiền và nội dung để tránh tạo lần hoàn mới.'
      : `Xác nhận gửi VNPay yêu cầu hoàn ${formatPrice(selected.tongTien)} cho giao dịch này?`;
    if (!window.confirm(confirmation)) return;
    setRefundingVnPay(true);
    try {
      const status = await adminService.refundVnPayPayment(selected.maDonHang);
      setVnPayRefundStatus(status);
      if (status.status === 'DA_HOAN_TIEN') {
        toast('VNPay xác nhận đã hoàn tiền');
      } else if (status.status === 'DANG_HOAN_TIEN') {
        toast(status.message || 'VNPay đang xử lý yêu cầu hoàn tiền', 'warning');
      } else {
        toast(status.message || 'VNPay chưa xác nhận hoàn tiền', 'error');
      }
      reload();
      await refreshSelectedPayment(selected.maDonHang);
    } catch (error) {
      toast(errorMessage(error), 'error');
    } finally {
      setRefundingVnPay(false);
    }
  };

  // Gọi API lọc và phân trang tại Backend
  const {
    data: result,
    loading,
    error,
    reload
  } = useFetch(
    () =>
      adminService.filterOrders({
        q: filter.q || undefined,
        phuongThucTt: filter.phuongThucTt || undefined,
        trangThaiThanhToan: filter.trangThaiThanhToan || undefined,
        trangThai: filter.trangThai && filter.trangThai !== 'DANG_XU_LY' ? filter.trangThai : undefined,
        nhomTrangThai: filter.trangThai === 'DANG_XU_LY' ? 'DANG_XU_LY' : undefined,
        ngayTheo: filter.ngayTheo,
        from: filter.from || undefined,
        to: filter.to || undefined,
        minTotal:
          filter.minTotal === ''
            ? undefined
            : filter.minTotal,
        maxTotal:
          filter.maxTotal === ''
            ? undefined
            : filter.maxTotal,
        sort: filter.sort,
        size: filter.size,
        page,
      }),
    [filter, page]
  );

  const orders = result?.content || [];
  const selectedPayment = paymentView(selected);

  const refreshSelectedPayment = async (id) => {
    const updated = await adminService.order(id);
    setSelected(current => current?.maDonHang === id ? updated : current);
  };

  const confirmCod = async () => {
    if (confirmingCod || !canConfirmCodPayment(selected)) return;
    const id = selected.maDonHang;
    if (!window.confirm(`Xác nhận đã thực tế thu đủ ${formatPrice(selected.tongTien)} cho đơn ${id}? Chỉ thực hiện sau khi đối soát tiền COD. Không thể xác nhận lại.`)) return;
    setConfirmingCod(true);
    try {
      const updated = await adminService.confirmCodPayment(id);
      setSelected(current => current?.maDonHang === id ? updated : current);
      toast('Đã xác nhận thu tiền COD');
    } catch (e) {
      toast(errorMessage(e), 'error');
      try { await refreshSelectedPayment(id); } catch { /* giữ lỗi nghiệp vụ */ }
    } finally {
      setConfirmingCod(false);
      reload();
    }
  };

  const update = (name, value) => {
    setDraft((prev) => ({
      ...prev,
      [name]: value
    }));
  };

  // Tìm kiếm
  const search = (e) => {
    e.preventDefault();

    if (draft.from && draft.to && draft.from > draft.to) {
      return toast('Khoảng ngày không hợp lệ', 'error');
    }

    if (
      draft.minTotal !== '' &&
      draft.maxTotal !== '' &&
      Number(draft.minTotal) > Number(draft.maxTotal)
    ) {
      return toast('Khoảng tổng tiền không hợp lệ', 'error');
    }

    const nextFilter = {
      ...draft,
      q: draft.q.trim()
    };
    setPage(0);
    setFilter(nextFilter);
    setSearchParams(orderFiltersToSearchParams(nextFilter), { replace: true });
  };

  // Xóa bộ lọc
  const reset = () => {
    setDraft({ ...empty });
    setFilter({ ...empty });
    setPage(0);
    setSearchParams({}, { replace: true });
  };

  // Cập nhật đơn hàng
  const run = async (action, message) => {
    try {
      const updated = await action();

      toast(message);

      if (
        updated?.maDonHang &&
        selected?.maDonHang === updated.maDonHang
      ) {
        setSelected(updated);
      }
    } catch (e) {
      toast(errorMessage(e), 'error');
    } finally {
      reload();
    }
  };

  // Admin xác nhận đơn đã được giao đến khách.
  // Sau bước này đơn chuyển sang CHO_KHACH_XAC_NHAN,
  // không chuyển trực tiếp sang DA_GIAO.
  const danhDauDaGiao = async () => {
    if (dangGui || !xacNhanGiao) {
      return;
    }

    setDangGui(true);

    try {
      const updated = await adminService.markDelivered(
        xacNhanGiao.maDonHang
      );

      toast(
        updated.phuongThucTt === 'COD' && updated.thanhToan?.trangThai === 'DA_THANH_TOAN'
          ? 'Đã giao hàng và ghi nhận thu tiền COD'
          : 'Đã chuyển đơn sang trạng thái chờ khách hàng xác nhận'
      );

      if (
        selected?.maDonHang === updated.maDonHang
      ) {
        setSelected(updated);
      }

      setXacNhanGiao(null);
    } catch (e) {
      toast(errorMessage(e), 'error');
    } finally {
      setDangGui(false);
      reload();
    }
  };

  const huyDonQuanTri = async () => {
    if (!cancelOrder || cancelSubmitting) return;
    setCancelSubmitting(true);
    try {
      const updated = await adminService.cancelOrder(cancelOrder.maDonHang, {
        lyDo: cancelReason,
        ghiChu: cancelReason === 'Lý do khác' ? cancelNote.trim() : cancelNote.trim() || null,
      });
      toast('Đã hủy đơn và lưu lý do hủy');
      if (selected?.maDonHang === updated.maDonHang) setSelected(updated);
      setCancelOrder(null);
      setCancelReason(CANCEL_REASONS[0]);
      setCancelNote('');
    } catch (e) {
      toast(errorMessage(e), 'error');
    } finally {
      setCancelSubmitting(false);
      reload();
    }
  };

  // Hiển thị thông tin thời gian giao/xác nhận.
  const thoiGian = (o) => {
    if (o.trangThai === 'CHO_KHACH_XAC_NHAN') {
      return `Đã giao lúc ${formatDate(
        o.ngayGiao
      )} · chờ khách xác nhận`;
    }

    if (
      o.trangThai === 'DA_GIAO' &&
      o.ngayKhachXacNhan
    ) {
      return `${o.nguoiXacNhan ? 'Khách xác nhận' : 'Hoàn thành (không có tài khoản xác nhận)'} lúc ${formatDate(o.ngayKhachXacNhan)}`;
    }

    return null;
  };

  // Hiển thị trạng thái và các hành động hợp lệ.
  const trangThaiCell = (o) => {
    const next = NEXT[o.trangThai] || [];

    // Trạng thái không còn hành động trực tiếp từ Admin.
    if (
      !next.length &&
      o.trangThai !== 'DANG_GIAO'
    ) {
      return (
        <>
          <StatusBadge status={o.trangThai} />

          {thoiGian(o) && (
            <div className="muted">
              <small>{thoiGian(o)}</small>
            </div>
          )}
        </>
      );
    }

    return (
      <div className="admin-order-status-actions">
        {next.length > 0 ? (
          <select
            className="admin-order-status-select"
            value={o.trangThai}
            onChange={(e) => {
              if (e.target.value === 'DA_HUY') {
                setCancelOrder(o);
              } else {
                run(
                  () => adminService.updateOrderStatus(o.maDonHang, e.target.value),
                  'Đã cập nhật trạng thái'
                );
              }
            }}
          >
            <option value={o.trangThai}>
              {ORDER_STATUS[o.trangThai] ||
                o.trangThai}
            </option>

            {next.map((value) => (
              <option
                key={value}
                value={value}
              >
                {ORDER_STATUS[value] || value}
              </option>
            ))}
          </select>
        ) : (
          <StatusBadge status={o.trangThai} />
        )}

        {o.trangThai === 'DANG_GIAO' && (
          <button
            className="btn btn-primary"
            onClick={() => setXacNhanGiao(o)}
          >
            Xác nhận đã giao hàng
          </button>
        )}
      </div>
    );
  };

  return (
    <>
      <h2>Quản lý đơn hàng</h2>
      <p className="muted">Trạng thái thanh toán độc lập với trạng thái đơn. Phiên thanh toán online chưa tạo đơn không nằm trong danh sách này.</p>

      {/* BỘ LỌC ĐƠN HÀNG */}
      <form
        className="admin-order-filter"
        onSubmit={search}
      >
        <input
          aria-label="Tìm đơn hàng"
          placeholder="Mã đơn / tên khách / người nhận / SĐT"
          value={draft.q}
          onChange={(e) =>
            update('q', e.target.value)
          }
        />

        <select
          aria-label="Trạng thái đơn"
          value={draft.trangThai}
          onChange={(e) =>
            update(
              'trangThai',
              e.target.value
            )
          }
        >
          <option value="">
            Tất cả trạng thái
          </option>

          {Object.entries(ORDER_STATUS).map(([value, label]) => (
              <option
                key={value}
                value={value}
              >
                {label}
              </option>
            ))}
        </select>

        <select aria-label="Phương thức thanh toán" value={draft.phuongThucTt} onChange={e => update('phuongThucTt', e.target.value)}>
          <option value="">Mọi phương thức thanh toán</option>
          {Object.entries(PAYMENT_METHOD_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <select aria-label="Trạng thái thanh toán" value={draft.trangThaiThanhToan} onChange={e => update('trangThaiThanhToan', e.target.value)}>
          <option value="">Mọi trạng thái thanh toán</option>
          {Object.entries(PAYMENT_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <label>
          Lọc ngày theo
          <select
            value={draft.ngayTheo}
            onChange={(e) => update('ngayTheo', e.target.value)}
          >
            <option value="ngayMua">Ngày đặt</option>
            <option value="ngayGiao">Ngày giao</option>
          </select>
        </label>

        <label>
          {draft.ngayTheo === 'ngayGiao' ? 'Từ ngày giao' : 'Từ ngày đặt'}
          <input
            type="date"
            value={draft.from}
            onChange={(e) =>
              update(
                'from',
                e.target.value
              )
            }
          />
        </label>

        <label>
          {draft.ngayTheo === 'ngayGiao' ? 'Đến ngày giao' : 'Đến ngày đặt'}
          <input
            type="date"
            value={draft.to}
            onChange={(e) =>
              update(
                'to',
                e.target.value
              )
            }
          />
        </label>

        <label>
          Tổng tiền từ
          <MoneyInput
            value={draft.minTotal}
            onChange={(raw) => update('minTotal', raw)}
            placeholder="3.000.000"
          />
        </label>

        <label>
          Tổng tiền đến
          <MoneyInput
            value={draft.maxTotal}
            onChange={(raw) => update('maxTotal', raw)}
            placeholder="30.000.000"
          />
        </label>

        <select
          aria-label="Sắp xếp"
          value={draft.sort}
          onChange={(e) =>
            update(
              'sort',
              e.target.value
            )
          }
        >
          <option value="ngay_moi">
            Mới nhất trước
          </option>

          <option value="ngay_cu">
            Cũ nhất trước
          </option>

          <option value="ngay_giao_moi">
            Ngày giao mới nhất trước
          </option>

          <option value="tien_cao">
            Tổng tiền cao đến thấp
          </option>

          <option value="tien_thap">
            Tổng tiền thấp đến cao
          </option>
        </select>

        <select
          aria-label="Số đơn mỗi trang"
          value={draft.size}
          onChange={(e) =>
            update(
              'size',
              Number(e.target.value)
            )
          }
        >
          {[10, 20, 50].map((n) => (
            <option
              key={n}
              value={n}
            >
              {n} đơn / trang
            </option>
          ))}
        </select>

        <button
          className="btn btn-primary"
          type="submit"
        >
          Tìm kiếm
        </button>

        <button
          className="btn"
          type="button"
          onClick={reset}
        >
          Xóa bộ lọc
        </button>
      </form>

      {/* DANH SÁCH ĐƠN HÀNG */}
      {loading && (
        <p className="muted">
          Đang tải đơn hàng...
        </p>
      )}

      {error && (
        <p className="error">
          {error}
        </p>
      )}

      {!error && (
        <div style={{ overflowX: 'auto' }}>
          <table className="table admin-order-table">
            <thead>
              <tr>
                <th>Mã đơn</th>
                <th>Khách hàng</th>
                <th>{filter.ngayTheo === 'ngayGiao' ? 'Ngày giao' : 'Ngày mua'}</th>
                <th>Sản phẩm</th>
                <th>Tổng tiền</th>
                <th>Phương thức</th>
                <th>Thanh toán</th>
                <th>Trạng thái đơn</th>
                <th></th>
              </tr>
            </thead>

            <tbody>
              {orders.map((o) => (
                <tr key={o.maDonHang}>
                  <td>{o.maDonHang}</td>

                  <td>
                    {o.tenKhach || o.maKh}
                  </td>

                  <td>
                    {formatDate(filter.ngayTheo === 'ngayGiao' ? o.ngayGiao : o.ngayMua)}
                  </td>

                  <td>
                    {(o.chiTiet || [])
                      .map(
                        (d) =>
                          `${d.tenMay} × ${d.soLuong}`
                      )
                      .join(', ')}
                  </td>

                  <td>
                    {formatPrice(o.tongTien)}
                  </td>

                  <td>{paymentView(o).method}</td>
                  <td><span className={`admin-payment-badge admin-payment-${paymentView(o).tone}`}>{paymentView(o).label}</span></td>
                  <td>
                    {trangThaiCell(o)}
                  </td>

                  <td>
                    <button
                      className="btn"
                      onClick={() =>
                        setSelected(o)
                      }
                    >
                      Chi tiết
                    </button>
                  </td>
                </tr>
              ))}

              {!loading &&
                orders.length === 0 && (
                  <tr>
                    <td
                      colSpan="9"
                      className="muted"
                    >
                      Không có đơn hàng phù hợp.
                    </td>
                  </tr>
                )}
            </tbody>
          </table>
        </div>
      )}

      {/* PHÂN TRANG */}
      {!error && (
        <div className="admin-order-pagination">
          <button
            className="btn"
            disabled={
              loading || page === 0
            }
            onClick={() =>
              setPage((p) => p - 1)
            }
          >
            Trang trước
          </button>

          <span>
            Trang{' '}
            {Math.min(
              page + 1,
              result?.totalPages || 1
            )}
            /{result?.totalPages || 1}
            {' · '}
            {result?.totalElements ?? 0} đơn
          </span>

          <button
            className="btn"
            disabled={
              loading ||
              !result ||
              page + 1 >=
                result.totalPages
            }
            onClick={() =>
              setPage((p) => p + 1)
            }
          >
            Trang sau
          </button>
        </div>
      )}

      {/* MODAL CHI TIẾT ĐƠN */}
      {selected && (
        <Modal
          title={`Đơn ${selected.maDonHang}`}
          onClose={() =>
            setSelected(null)
          }
        >
          <div className="admin-order-customer-info">
            <p>
              <strong>
                Mã đơn hàng:
              </strong>{' '}
              {selected.maDonHang}
            </p>

            <p>
              <strong>
                Khách hàng:
              </strong>{' '}
              {selected.tenKhach ||
                selected.maKh}
            </p>

            {selected.tenNguoiNhan && <p><strong>Người nhận:</strong> {selected.tenNguoiNhan}</p>}

            <p>
              <strong>
                Số điện thoại:
              </strong>{' '}
              {selected.soDienThoaiNhan || laySoDienThoai(selected) ||
                'Chưa có thông tin'}
            </p>

            <p>
              <strong>
                Địa chỉ giao hàng:
              </strong>{' '}
              {selected.diaChiGiaoHang ||
                '—'}
            </p>

            <p>
              <strong>
                Ngày đặt hàng:
              </strong>{' '}
              {formatDate(
                selected.ngayMua
              )}
            </p>
          </div>

          <section className="admin-order-payment-info" aria-label="Thông tin thanh toán">
            <div className="row between">
              <h3>Thông tin thanh toán</h3>
              <span className={`admin-payment-badge admin-payment-${selectedPayment.tone}`}>{selectedPayment.label}</span>
            </div>
            <dl>
              <dt>Phương thức</dt><dd>{selectedPayment.method}</dd>
              <dt>{selected.phuongThucTt === 'COD' && selected.thanhToan?.trangThai === 'CHO_THANH_TOAN' ? 'Số tiền cần thu' : 'Số tiền giao dịch'}</dt><dd>{selectedPayment.amount == null ? 'Chưa có dữ liệu' : formatPrice(selectedPayment.amount)}</dd>
              <dt>Mã tham chiếu</dt><dd>{selectedPayment.reference || '—'}</dd>
              {selected.phuongThucTt !== 'COD' && <><dt>Mã giao dịch cổng thanh toán</dt><dd>{selectedPayment.providerId || '—'}</dd></>}
              <dt>Thời điểm thanh toán</dt><dd>{selectedPayment.paidAt ? formatDate(selectedPayment.paidAt) : 'Chưa ghi nhận'}</dd>
            </dl>
            {selectedPayment.mismatch && <p className="error" role="alert">Số tiền giao dịch khác tổng đơn hàng. Cần đối soát trước khi xử lý.</p>}
            {canConfirmCodPayment(selected) && <button type="button" className="btn btn-primary" disabled={confirmingCod} onClick={confirmCod}>{confirmingCod ? 'Đang xác nhận...' : 'Xác nhận đã thu tiền COD'}</button>}
            {selected.phuongThucTt === 'COD' && selected.thanhToan?.trangThai === 'CHO_THANH_TOAN' && ['DANG_GIAO','CHO_KHACH_XAC_NHAN','DA_GIAO'].includes(selected.trangThai) && !canConfirmCodPayment(selected) && <p className="error" role="alert">Dữ liệu thu tiền COD không khớp. Cần đối soát trước khi xác nhận.</p>}
          </section>

          <p>
            Giao đến:{' '}
            {selected.diaChiGiaoHang ||
              '—'}
          </p>

          {selected.trangThai === 'DA_HUY' && selected.lyDoHuy && (
            <p><strong>Lý do hủy:</strong> {selected.lyDoHuy}</p>
          )}

          {selected.phuongThucTt === 'VI_DIEN_TU' && momoRefundStatus?.status === 'CAN_HOAN_TIEN' && (
            <section className="section">
              <h3>Giao dịch MoMo cần hoàn</h3>
              <p>Tiền đã được MoMo thu nhưng đơn cần được đối soát hoàn. Mã giao dịch: <code>{momoRefundStatus.transactionId}</code></p>
              <button className="btn btn-primary" disabled={refundingMomo} onClick={refundPendingMomo}>
                {refundingMomo ? 'Đang gửi yêu cầu MoMo...' : `Hoàn ${formatPrice(selected.tongTien)} qua MoMo`}
              </button>
            </section>
          )}

          {selected.phuongThucTt === 'CHUYEN_KHOAN'
            && ['CAN_HOAN_TIEN', 'DANG_HOAN_TIEN', 'DA_HOAN_TIEN'].includes(vnPayRefundStatus?.status) && (
              <section className="section">
                <h3>Hoàn tiền VNPay</h3>
                <p>
                  Trạng thái: <strong>
                    {vnPayRefundStatus.status === 'CAN_HOAN_TIEN' ? 'Cần hoàn tiền' :
                      vnPayRefundStatus.status === 'DANG_HOAN_TIEN' ? 'VNPay đang xử lý' : 'Đã hoàn tiền'}
                  </strong>
                </p>
                {vnPayRefundStatus.message && <p>{vnPayRefundStatus.message}</p>}
                {vnPayRefundStatus.transactionId && (
                  <p>Mã giao dịch gốc: <code>{vnPayRefundStatus.transactionId}</code></p>
                )}
                {vnPayRefundStatus.refundRequestId && (
                  <p>Mã yêu cầu hoàn: <code>{vnPayRefundStatus.refundRequestId}</code></p>
                )}
                {vnPayRefundStatus.refundTransactionId && (
                  <p>Mã giao dịch hoàn: <code>{vnPayRefundStatus.refundTransactionId}</code></p>
                )}
                {['CAN_HOAN_TIEN', 'DANG_HOAN_TIEN'].includes(vnPayRefundStatus.status) && (
                  <button className="btn btn-primary" disabled={refundingVnPay} onClick={refundPendingVnPay}>
                    {refundingVnPay ? 'Đang gửi yêu cầu VNPay...' :
                      vnPayRefundStatus.status === 'DANG_HOAN_TIEN'
                        ? 'Kiểm tra trạng thái hoàn VNPay'
                        : `Gửi yêu cầu hoàn ${formatPrice(selected.tongTien)} qua VNPay`}
                  </button>
                )}
              </section>
            )}

          {selected.ngayGiao && (
            <p>
              Admin đánh dấu đã giao:{' '}
              {formatDate(
                selected.ngayGiao
              )}
            </p>
          )}

          {selected.ngayKhachXacNhan && (
            <p>
              {selected.nguoiXacNhan ? 'Khách xác nhận' : 'Thời điểm hoàn thành'}:{' '}
              {formatDate(selected.ngayKhachXacNhan)}
              {selected.nguoiXacNhan ? ` (${selected.nguoiXacNhan})` : ' (không có tài khoản xác nhận)'}
            </p>
          )}

          {(selected.chiTiet || []).map(
            (d) => (
              <div
                key={d.maPhienBan}
                className="row between"
              >
                <span>
                  {d.tenMay} ·{' '}
                  {formatPrice(d.donGia)}
                </span>

                <span>× {d.soLuong}</span>
              </div>
            )
          )}

          <div className="summary">
            <div className="row between">
              <span>Tạm tính</span>
              <span>
                {formatPrice(
                  selected.tamTinh
                )}
              </span>
            </div>

            <div className="row between">
              <span>
                Giảm giá{' '}
                {selected.maKm &&
                  `(${selected.maKm})`}
              </span>

              <span>
                -{' '}
                {formatPrice(
                  selected.giamGia
                )}
              </span>
            </div>

            <div className="row between">
              <b>Tổng</b>

              <b className="price">
                {formatPrice(
                  selected.tongTien
                )}
              </b>
            </div>
          </div>

          {trangThaiCell(selected)}
        </Modal>
      )}

      {/* MODAL XÁC NHẬN ĐÃ GIAO */}
      {xacNhanGiao && (
        <Modal
          title="Xác nhận đã giao hàng"
          onClose={() =>
            !dangGui &&
            setXacNhanGiao(null)
          }
        >
          <p>
            Bạn xác nhận đơn{' '}
            <b>
              {xacNhanGiao.maDonHang}
            </b>{' '}
            đã được giao đến khách? Đơn sẽ
            chuyển sang chờ khách xác nhận.
            {xacNhanGiao.phuongThucTt === 'COD' && ' Đơn COD: hệ thống tự ghi nhận đã thu tiền khi giao hàng.'}
          </p>

          <div className="row end">
            <button
              className="btn"
              disabled={dangGui}
              onClick={() =>
                setXacNhanGiao(null)
              }
            >
              Hủy
            </button>

            <button
              className="btn btn-primary"
              disabled={dangGui}
              onClick={danhDauDaGiao}
            >
              {dangGui
                ? 'Đang xử lý...'
                : 'Xác nhận đã giao'}
            </button>
          </div>
        </Modal>
      )}

      {cancelOrder && (
        <Modal
          title="Xác nhận hủy đơn hàng"
          onClose={() => !cancelSubmitting && setCancelOrder(null)}
        >
          <p>Hủy đơn <b>{cancelOrder.maDonHang}</b>? Tồn kho và lượt khuyến mãi sẽ được hoàn theo nghiệp vụ hủy đơn.</p>
          <label className="field">
            <span>Lý do hủy</span>
            <select value={cancelReason} onChange={(e) => setCancelReason(e.target.value)}>
              {CANCEL_REASONS.map((reason) => <option key={reason} value={reason}>{reason}</option>)}
            </select>
          </label>
          <label className="field">
            <span>{cancelReason === 'Lý do khác' ? 'Ghi chú (bắt buộc)' : 'Ghi chú (không bắt buộc)'}</span>
            <textarea rows="3" maxLength={500} value={cancelNote} onChange={(e) => setCancelNote(e.target.value)} />
          </label>
          <div className="row end">
            <button className="btn" disabled={cancelSubmitting} onClick={() => setCancelOrder(null)}>Quay lại</button>
            <button className="btn btn-danger" disabled={cancelSubmitting || (cancelReason === 'Lý do khác' && !cancelNote.trim())} onClick={huyDonQuanTri}>
              {cancelSubmitting ? 'Đang hủy...' : 'Xác nhận hủy đơn'}
            </button>
          </div>
        </Modal>
      )}
    </>
  );
}

const laySoDienThoai = (o) => {
  if (o.soDienThoaiNhan) {
    return o.soDienThoaiNhan;
  }

  const diaChi =
    o.diaChiGiaoHang || '';

  const match = diaChi.match(
    /(?:^|[^\d])((?:\+84|0)\d{9})(?!\d)/
  );

  return match ? match[1] : null;
};
