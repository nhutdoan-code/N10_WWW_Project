import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import useFetch from '../../hooks/useFetch';
import useDebounce from '../../hooks/useDebounce';
import useToast from '../../hooks/useToast';
import { adminService } from '../../service/adminService';
import { errorMessage } from '../../utils/format';
import { WARRANTY_OPTIONS } from '../../utils/warrantyPolicy';
import MoneyInput from '../../components/MoneyInput';
import {
  STATUS_LABELS, TYPE_LABELS, GROUPS,
  formatAdminDate, isOverdue, parseRequestText, REJECT_REASONS, money, SLA_HOURS,
  adminRefundMethod, nextActions, progressSteps,
} from '../../utils/afterSalesAdmin';
import { afterSalesStatusLabel } from '../../utils/afterSalesWorkflow';

const initial = { query: '', status: '', source: '', type: '', from: '', to: '', sort: 'priority' };
const readFilters = (params) => ({
  ...initial,
  query: params.get('query') || '',
  status: ['open', 'waiting', 'approved', 'overdue', 'today', 'processing', 'completed', 'rejected'].includes(params.get('status')) ? params.get('status') : '',
  source: ['return', 'after'].includes(params.get('source')) ? params.get('source') : '',
  type: params.get('type') || '',
  from: params.get('from') || '',
  to: params.get('to') || '',
  sort: ['priority', 'dateDesc', 'dateAsc', 'statusAsc', 'statusDesc'].includes(params.get('sort')) ? params.get('sort') : 'priority',
});
const filtersToParams = (filters) => {
  const params = new URLSearchParams();
  Object.entries(filters).forEach(([key, value]) => {
    if (value && value !== initial[key]) params.set(key, String(value));
  });
  return params;
};
const EMPTY_FORM = { note: '', reason: '', sellable: false, reference: '', tracking: '', outcome: '', resolution: '' };
const PENDING_HINTS = {
  APPROVE: 'Khách nhận thông báo kèm địa chỉ gửi máy; PhoneNest chịu toàn bộ phí gửi về. Với đổi máy, hệ thống giữ máy đổi ngay.',
  REJECT: 'Khách nhận thông báo từ chối kèm lý do. Nếu đã giữ máy đổi, hệ thống trả lại tồn kho.',
  RECEIVE: 'Ghi nhận máy đã về và kiểm tra đạt; khách được báo bước tiếp theo (hoàn tiền / thanh toán chênh lệch / sửa chữa).',
  RECEIVE_FAIL: 'Yêu cầu bị từ chối; khách được báo lý do và việc PhoneNest gửi trả máy miễn phí.',
  EXCHANGE_PAYMENT: 'Chỉ xác nhận khi đã thu đủ tiền chênh lệch thực tế.',
  SHIP: 'Khách nhận thông báo kèm mã vận đơn (nếu có). Hạn xác nhận đã cộng thời gian giao hàng tới tỉnh của khách.',
  RESOLVE: 'Phương án được gửi cho khách và chờ khách xác nhận.',
  RESEND_CONFIRMATION: 'Gửi trả lời cho khách và mở lại hạn xác nhận.',
};
const statusLabel = (request, status = request?.trangThai) => request?.source === 'after'
  ? afterSalesStatusLabel(status, request.loai)
  : (STATUS_LABELS[status] || status);

export default function AdminReturnsPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const [filters, setFilters] = useState(() => readFilters(searchParams));
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [selected, setSelected] = useState(null);
  const [internalNote, setInternalNote] = useState('');
  const [loadingInternal, setLoadingInternal] = useState(false);
  const [savingInternal, setSavingInternal] = useState(false);
  const [busy, setBusy] = useState(false);
  const [refundReference, setRefundReference] = useState('');
  const [refundAmount, setRefundAmount] = useState('');
  const [adjustment, setAdjustment] = useState('');
  const [refundDate, setRefundDate] = useState('');
  const [refundNote, setRefundNote] = useState('');
  const [workflow, setWorkflow] = useState(null);
  const [workflowError, setWorkflowError] = useState('');
  const [revision, setRevision] = useState(0);
  const [photo, setPhoto] = useState(null);
  // Thao tác đang chọn và các thông tin bổ sung (chỉ hiện ô cần thiết cho thao tác đó).
  const [pending, setPending] = useState(null);
  const [form, setForm] = useState(EMPTY_FORM);
  const [message, setMessage] = useState('');
  const debouncedQuery = useDebounce(filters.query);
  const pageParams = useMemo(() => ({
    q: debouncedQuery || undefined, status: filters.status || undefined, source: filters.source || undefined,
    type: filters.type || undefined, from: filters.from || undefined, to: filters.to || undefined,
    sort: filters.sort, page: Math.max(0, page - 1), size: pageSize,
  }), [debouncedQuery, filters.status, filters.source, filters.type, filters.from, filters.to, filters.sort, page, pageSize]);
  const { data, loading, error, reload } = useFetch(() => adminService.afterSalesPage(pageParams), [pageParams]);
  const { data: summary, loading: summaryLoading, error: summaryError, reload: reloadSummary } = useFetch(() => adminService.afterSalesSummary(), []);
  const [requestDetail, setRequestDetail] = useState(null);
  const toast = useToast();
  const rows = data?.content || [];
  const pageCount = Math.max(1, Number(data?.totalPages || 1));
  const currentPage = Math.min(page, pageCount);
  const visible = rows;
  const detail = selected ? (requestDetail?.source === selected.source && requestDetail?.maYeuCau === selected.maYeuCau
    ? requestDetail : rows.find(r => r.source === selected.source && r.maYeuCau === selected.maYeuCau)) : null;
  useEffect(() => { if (page > pageCount) setPage(pageCount); }, [page, pageCount]);
  useEffect(() => {
    resetStepForm();
    setInternalNote(''); setPhoto(null); setRequestDetail(null);
    if (!selected) return;
    let alive = true;
    setLoadingInternal(true);
    adminService.getInternalAfterSalesNote(selected.source, selected.maYeuCau)
      .then(payload => { if (alive) setInternalNote(payload?.ghiChu || ''); })
      .catch(() => { if (alive) toast('Không tải được ghi chú nội bộ', 'error'); })
      .finally(() => { if (alive) setLoadingInternal(false); });
    return () => { alive = false; };
  }, [selected]);
  useEffect(() => {
    if (!selected) { setWorkflow(null); return; }
    let active = true;
    setWorkflow(null); setWorkflowError('');
    adminService.afterSalesRequest(selected.source, selected.maYeuCau)
      .then(row => { if(active) setRequestDetail({...row, source:selected.source, loai:row.loai || row.loaiYeuCau}); })
      .catch(e => { if(active) setWorkflowError(errorMessage(e)); });
    adminService.afterSalesWorkflow(selected.source, selected.maYeuCau)
      .then(v => { if(active) setWorkflow(v); })
      .catch(e => { if(active) setWorkflowError(errorMessage(e)); });
    return () => { active = false; };
  }, [selected, revision]);
  // Chi tiết yêu cầu được tải lại trong effect [selected, revision] (có cờ active chống ghi đè khi đổi yêu cầu).
  const refresh = () => { reload(); reloadSummary(); setRevision(v => v+1); };
  const resetStepForm = () => {
    setPending(null); setForm(EMPTY_FORM); setMessage('');
    setRefundReference(''); setRefundAmount(''); setAdjustment(''); setRefundDate(''); setRefundNote('');
  };
  const saveInternal = async () => {
    if (!detail || savingInternal) return;
    setSavingInternal(true);
    try {
      await adminService.saveInternalAfterSalesNote(detail.source, detail.maYeuCau, internalNote);
      toast('Đã lưu ghi chú nội bộ'); setRevision(v=>v+1);
    } catch (e) { toast(errorMessage(e), 'error'); }
    finally { setSavingInternal(false); }
  };
  const setFilter = (key, value) => {
    const next = { ...filters, [key]: value };
    setPage(1);
    setFilters(next);
    setSearchParams(filtersToParams(next), { replace: true });
  };
  const selectStat = (status) => {
    const next = { ...initial, status };
    setPage(1);
    setFilters(next);
    setSearchParams(filtersToParams(next), { replace: true });
  };
  const clearFilters = () => {
    setPage(1);
    setFilters(initial);
    setSearchParams({}, { replace: true });
  };
  const statusSort = () => setFilter('sort', filters.sort === 'statusAsc' ? 'statusDesc' : 'statusAsc');
  const dateSort = () => setFilter('sort', filters.sort === 'dateDesc' ? 'dateAsc' : 'dateDesc');
  const steps = workflow?.steps || [];
  const parsed = parseRequestText(detail?.lyDo);
  const {fields,description} = parsed;
  const isOpen = detail && !['HOAN_TAT','TU_CHOI','DA_HOAN_TIEN'].includes(detail.trangThai);
  const images = (detail?.anhMinhChung?.length ? detail.anhMinhChung : [detail?.hinhAnhMinhChung]).filter(Boolean);
  const actions = nextActions(detail);
  const customerConfirmationDone = ['DA_XAC_NHAN', 'TU_DONG_HOAN_TAT'].includes(detail?.trangThaiXacNhanKhach);
  const setField = (key, value) => setForm(f => ({ ...f, [key]: value }));
  const fieldsUnsafe = ['Máy lỗi','Giao sai hàng'].includes(fields['Lý do']) || fields['Tình trạng máy'] === 'Có lỗi';
  const choose = action => {
    if (action.action === 'REFUND') {
      document.getElementById('after-sales-refund-form')?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }
    setPending(action); setForm(EMPTY_FORM);
  };
  const runAction = async (payload, success) => {
    if (busy || !detail) return;
    setBusy(true);
    try {
      await adminService.afterSalesAction(detail.source, detail.maYeuCau, payload);
      resetStepForm();
      toast(success); refresh();
      window.dispatchEvent(new Event('phonenest:after-sales-updated'));
    } catch (e) { toast(errorMessage(e), 'error'); }
    finally { setBusy(false); }
  };
  const confirmPending = () => {
    if (!pending) return;
    const needs = pending.needs || [];
    if (needs.includes('reason') && !form.reason) { toast('Chọn lý do từ chối', 'error'); return; }
    if (needs.includes('reference') && !form.reference.trim()) { toast('Nhập mã chứng từ thu tiền', 'error'); return; }
    if (needs.includes('outcome') && !form.outcome) { toast('Chọn kết quả bảo hành', 'error'); return; }
    if (needs.includes('resolution') && !form.resolution.trim()) { toast('Nhập phương án xử lý gửi khách', 'error'); return; }
    if (needs.includes('reply') && !form.note.trim()) { toast('Nhập nội dung trả lời khách', 'error'); return; }
    runAction({
      action: pending.action, note: form.note.trim(), reason: form.reason || null, passed: pending.passed ?? null,
      sellable: needs.includes('sellable') && !fieldsUnsafe && form.sellable,
      reference: (form.reference || form.tracking).trim() || null, outcome: form.outcome || null,
      ketQuaXuLy: form.resolution.trim() || null,
    }, 'Đã cập nhật và thông báo cho khách');
  };
  const sendMessage = action => {
    if (!message.trim()) { toast('Nhập nội dung gửi khách', 'error'); return; }
    runAction({ action, note: message.trim() }, 'Đã gửi tin nhắn cho khách');
  };
  const copy = async (e,value) => { e.stopPropagation(); try { await navigator.clipboard.writeText(value); toast('Đã sao chép'); } catch { toast('Không sao chép được','error'); } };
  const recordRefund = async () => {
    if (!detail || busy) return;
    if (!workflow?.payment || (workflow.payment === 'COD' && !workflow.codPaid)) {
      toast('Cần đối soát và xác nhận thu tiền COD tại Quản lý đơn hàng trước khi hoàn tiền', 'error');
      return;
    }
    const method = adminRefundMethod(workflow?.payment, fields);
    if (!method) return;
    const automatic = ['MOMO', 'VNPAY'].includes(method);
    if (!automatic && !refundReference.trim()) return;
    const retryingVnPay = method === 'VNPAY' && detail.trangThaiHoanVnPay === 'DANG_HOAN_TIEN';
    const ceiling = Number(detail.soTienHoanDuKien || 0);
    const amount = retryingVnPay ? ceiling : Number(refundAmount || ceiling);
    if (!Number.isSafeInteger(amount) || amount <= 0 || amount > ceiling || (amount < ceiling && !adjustment.trim())) { toast('Kiểm tra số tiền và lý do điều chỉnh','error'); return; }
    const confirmMessage = method === 'MOMO'
      ? `Yêu cầu MoMo hoàn ${money(amount)} về giao dịch gốc? Chỉ ghi nhận thành công khi MoMo xác nhận.`
      : method === 'VNPAY'
        ? retryingVnPay
          ? `Tra cứu VNPay kết quả của yêu cầu hoàn ${money(amount)} đã gửi? Hệ thống chỉ kiểm tra trạng thái, không gửi thêm lệnh hoàn.`
          : `Gửi VNPay yêu cầu hoàn ${money(amount)} cho giao dịch gốc?`
        : `Xác nhận đã chuyển thực tế ${money(amount)} qua ${method}?`;
    if (!window.confirm(confirmMessage)) return;
    setBusy(true);
    try {
      const result = await adminService.recordReturnRefund(detail.maYeuCau, {
        hinhThuc: method,
        maGiaoDich: automatic ? null : refundReference.trim(),
        soTien: amount,
        lyDoDieuChinh: adjustment.trim(),
        thoiDiemHoan: automatic ? null : (refundDate || null),
        ghiChu: refundNote.trim() || 'Đã hoàn tiền cho khách',
      });
      if (method === 'VNPAY' && result?.trangThaiHoanVnPay === 'DANG_HOAN_TIEN') {
        toast(result.thongBaoHoanVnPay || 'VNPay đang xử lý yêu cầu hoàn tiền', 'warning');
      } else if (method === 'VNPAY' && result?.trangThaiHoanVnPay === 'CAN_HOAN_TIEN') {
        toast(result.thongBaoHoanVnPay || 'VNPay chưa xác nhận hoàn tiền', 'error');
      } else {
        toast('Đã ghi nhận thông tin hoàn tiền');
      }
      resetStepForm(); refresh();
    } catch(e) { toast(errorMessage(e),'error'); }
    finally { setBusy(false); }
  };
  const refundBase = Number(detail?.soTienHoanDuKien || 0);

  const actionNames = {APPROVE:'Duyệt yêu cầu',REJECT:'Từ chối',RECEIVE_CHECK:'Nhận và kiểm tra máy',WARRANTY_RECEIVE:'Nhận máy bảo hành',EXCHANGE_PAYMENT:'Thu chênh lệch đổi máy',EXCHANGE_HANDOVER:'Gửi máy đổi',WARRANTY_HANDOVER:'Gửi trả máy bảo hành',RESTOCK:'Xử lý hàng trả',REFUND:'Hoàn tiền',REFUND_PENDING:'Đang chờ cổng thanh toán hoàn tiền',REPLY:'Nhắn khách',REQUEST_INFO:'Yêu cầu bổ sung thông tin/ảnh',RESEND_CONFIRMATION:'Gửi lại yêu cầu xác nhận',CHO_KHACH_XAC_NHAN:'Chờ khách xác nhận',KHACH_XAC_NHAN:'Khách xác nhận đã nhận',KHACH_BAO_CHUA_NHAN:'Khách báo chưa nhận',TU_DONG_HOAN_TAT:'Tự hoàn tất do quá hạn xác nhận',INTERNAL_NOTE:'Lưu ghi chú nội bộ',STATUS:'Cập nhật trạng thái',TRIAGE:'Tiếp nhận',TRANSFER:'Chuyển bộ phận',WARRANTY_REPAIR:'Ghi nhận sửa chữa',REQUEST_CONFIRMATION:'Yêu cầu khách xác nhận',ASSIGNMENT:'Phân công'};
  const statCards = [['waiting','Chờ tiếp nhận',summary?.waiting ?? '—'],['processing','Đang xử lý',summary?.processing ?? '—'],['open','Cần duyệt / xử lý',summary?.open ?? '—'],['overdue','Quá hạn phản hồi',summary?.overdue ?? '—'],['today','Hoàn tất hôm nay',summary?.completedToday ?? '—'],['','Tổng yêu cầu',summary?.total ?? '—']];
  return <div className="after-sales-admin">
    <h2>Quản lý hậu mãi</h2>
    <p className="muted">Quản lý yêu cầu đổi/trả, bảo hành và khiếu nại. Hoàn tiền MoMo và VNPay được gửi qua API; chuyển khoản/nghiệp vụ khác cần xác nhận đối soát thủ công.</p>
    {loading && <p className="muted">Đang tải dữ liệu...</p>}
    {error && <p className="error">{error} <button className="btn" onClick={reload}>Tải lại</button></p>}
    {!loading && !error && data && <>
      <div className="as-stats">
        {statCards.map(([status,label,count])=><button type="button" key={label} className={`as-stat-card ${filters.status===status?'active':''}`} onClick={()=>selectStat(status)}><span>{label}</span><strong>{count}</strong></button>)}
      </div>
      {summaryLoading && <p className="muted">Đang tải số liệu tổng hợp…</p>}
      {summaryError && <p className="error">Không tải được số liệu tổng hợp: {summaryError} <button className="btn" onClick={reloadSummary}>Tải lại số liệu</button></p>}
      <p className="muted">HM: bảo hành/khiếu nại · YC: đổi trả. Hai trạng thái chờ được hiển thị chung là Chờ tiếp nhận. SLA phản hồi dự kiến: {SLA_HOURS} giờ lịch.</p>
      <div className="as-filters">
        <label className="as-search">Tìm mã yêu cầu, mã đơn, tên khách, SĐT
          <input aria-label="Tìm kiếm hậu mãi" placeholder="Ví dụ: YC001, HM002, DH003, Nguyễn Văn A..." value={filters.query} onChange={e => setFilter('query',e.target.value)} />
        </label>
        <label>Trạng thái<select value={filters.status} onChange={e=>setFilter('status',e.target.value)}>
          <option value="">Tất cả</option><option value="open">Cần duyệt / xử lý</option><option value="waiting">Chờ tiếp nhận</option><option value="approved">Đã duyệt</option><option value="overdue">Quá hạn phản hồi</option><option value="today">Hoàn tất hôm nay</option><option value="processing">Đang xử lý</option><option value="completed">Hoàn tất</option><option value="rejected">Từ chối</option>
        </select></label>
        <label>Nguồn yêu cầu<select value={filters.source} onChange={e=>setFilter('source',e.target.value)}>
          <option value="">Tất cả nguồn</option><option value="return">Đổi / trả</option><option value="after">Bảo hành / khiếu nại</option>
        </select></label>
        <label>Loại yêu cầu<select value={filters.type} onChange={e=>setFilter('type',e.target.value)}>
          <option value="">Tất cả</option>{Object.entries(TYPE_LABELS).map(([key,label])=><option key={key} value={key}>{label}</option>)}
        </select></label>
        <label>Từ ngày<input aria-label="Từ ngày" type="date" value={filters.from} max={filters.to || undefined} onChange={e=>setFilter('from',e.target.value)} /></label>
        <label>Đến ngày<input aria-label="Đến ngày" type="date" value={filters.to} min={filters.from || undefined} onChange={e=>setFilter('to',e.target.value)} /></label>
        <label>Sắp xếp<select value={filters.sort} onChange={e=>setFilter('sort',e.target.value)}>
          <option value="priority">Ưu tiên xử lý</option><option value="dateDesc">Ngày mới nhất</option><option value="dateAsc">Ngày cũ nhất</option><option value="statusAsc">Chờ xử lý trước</option><option value="statusDesc">Hoàn tất trước</option>
        </select></label>
        <button className="btn" onClick={clearFilters}>Xóa bộ lọc</button>
      </div>
      <div className="as-list-top"><h3>Danh sách yêu cầu ({data?.totalElements || 0})</h3><label>Hiển thị <select value={pageSize} onChange={e=>{setPageSize(Number(e.target.value));setPage(1);}}><option value={10}>10</option><option value={20}>20</option></select> dòng / trang</label></div>
      <div className="after-sales-table-wrap"><table className="table as-table">
        <thead><tr><th>Mã yêu cầu</th><th>Đơn hàng</th><th>Khách hàng</th><th>Loại / sản phẩm</th><th><button className="as-sort" onClick={dateSort}>Ngày ↕</button></th><th><button className="as-sort" onClick={statusSort}>Trạng thái ↕</button></th><th>Xử lý</th></tr></thead>
        <tbody>{visible.length===0 && <tr><td colSpan="7" className="as-empty">Không có yêu cầu phù hợp bộ lọc.</td></tr>}
          {visible.map(r => <tr key={`${r.source}-${r.maYeuCau}`} className="as-clickable" onClick={()=>setSelected({source:r.source,maYeuCau:r.maYeuCau})}>
            <td><strong>{r.maYeuCau}</strong><button type="button" className="as-copy-small" aria-label="Sao chép mã yêu cầu" onClick={e=>copy(e,r.maYeuCau)}>⧉</button></td><td>{r.maDonHang || "Không gắn đơn"}{r.maDonHang && <button type="button" className="as-copy-small" aria-label="Sao chép mã đơn" onClick={e=>copy(e,r.maDonHang)}>⧉</button>}</td><td>{r.tenKhach}<div className="muted">{r.soDienThoai || 'SĐT: —'}</div></td>
            <td>{TYPE_LABELS[r.loai] || r.loai}<div className="muted">{r.tenSanPham || (r.loai==='KHIEU_NAI' ? parseRequestText(r.lyDo).fields['Chủ đề'] || 'Khiếu nại chung' : 'Toàn đơn')}{r.soLuong ? ` · ×${r.soLuong}` : ''}</div></td>
            <td>{formatAdminDate(r.ngayTao)}</td><td><span className={`as-status as-${r.trangThai}`}>{statusLabel(r)}</span>{isOverdue(r)&&<div className="as-late">Quá SLA</div>}</td>
            <td><button className="btn" onClick={e=>{e.stopPropagation();setSelected({source:r.source,maYeuCau:r.maYeuCau});}}>{GROUPS.open.includes(r.trangThai) ? 'Xử lý' : 'Xem chi tiết'}</button></td>
          </tr>)}</tbody></table></div>
      <div className="as-pagination"><span>Trang {currentPage}/{pageCount} · {data?.totalElements || 0} yêu cầu</span><button className="btn" disabled={currentPage===1} onClick={()=>setPage(1)}>Đầu</button><button className="btn" disabled={currentPage===1} onClick={()=>setPage(p=>p-1)}>Trước</button><button className="btn" disabled={currentPage===pageCount} onClick={()=>setPage(p=>p+1)}>Sau</button><button className="btn" disabled={currentPage===pageCount} onClick={()=>setPage(pageCount)}>Cuối</button></div>
    </>}
    {detail && <div className="as-overlay" onMouseDown={e=>{if(!busy&&e.target===e.currentTarget)setSelected(null)}}>
      <section className="as-modal" role="dialog" aria-modal="true" aria-label={`Chi tiết yêu cầu ${detail.maYeuCau}`}>
        <div className="as-modal-header"><h3>Yêu cầu {detail.maYeuCau}</h3><button className="btn" disabled={busy} onClick={()=>setSelected(null)} aria-label="Đóng chi tiết">✕</button></div>
        <div className="as-detail-grid"><div><b>Đơn hàng</b><p>{detail.maDonHang || "Không gắn đơn hàng"}</p></div><div><b>Khách hàng</b><p>{detail.tenKhach}</p></div>
          <div><b>Số điện thoại</b><p>{detail.soDienThoai || workflow?.phone || 'Chưa có'}</p></div><div><b>Ngày yêu cầu</b><p>{formatAdminDate(detail.ngayTao)}</p></div>
          <div><b>Loại yêu cầu</b><p>{TYPE_LABELS[detail.loai] || detail.loai}</p></div><div><b>Trạng thái</b><p><span className={`as-status as-${detail.trangThai}`}>{statusLabel(detail)}</span></p></div></div>
        <p><b>Sản phẩm:</b> {detail.tenSanPham || (detail.maDonHang ? 'Toàn đơn' : 'Không chỉ định')} {detail.soLuong ? `· Số lượng ${detail.soLuong}` : ''}</p>
        {detail.chiTiet?.length > 0 && <div className="as-request-items"><b>Các dòng hàng</b>{detail.chiTiet.map((item) => <p key={item.maPhienBan}>{item.tenSanPham} · SL {item.soLuong} · {item.daNhapKho ? `${detail.hangTraBanDuoc===false ? 'Đã cách ly' : 'Đã nhập kho'} ${formatAdminDate(item.ngayNhapKho)}` : 'Chưa xử lý hàng trả'}</p>)}</div>}
        <section className="as-work-block"><h4>Kiểm tra điều kiện</h4>
          {!workflow && !workflowError && <p>Đang tải điều kiện...</p>}
          {workflowError && <p className="error">{workflowError} <button className="btn" onClick={()=>setRevision(v=>v+1)}>Thử lại</button></p>}
          {workflow && <><p>Trạng thái đơn: {workflow.orderStatus === 'DA_GIAO' ? 'Đã nhận hàng' : workflow.orderStatus || 'Không gắn đơn'}</p><p>Giao: {formatAdminDate(workflow.delivered)} · Xác nhận: {formatAdminDate(workflow.confirmed)}</p>
            {workflow.deadline && <p>Hạn: {formatAdminDate(workflow.deadline)} · <strong className={workflow.eligibleAtSubmission?'as-good':'as-late'}>{workflow.eligibleAtSubmission?'Đủ hạn tại lúc gửi':'Cần kiểm tra điều kiện tại lúc gửi'}</strong></p>}
            {workflow.deadline && <p className="muted">Hiện tại: {new Date(workflow.deadline).getTime() < Date.now() ? 'Đã hết hạn' : `Còn ${Math.ceil((new Date(workflow.deadline).getTime()-Date.now())/86400000)} ngày`}. Yêu cầu gửi đúng hạn vẫn được xử lý.</p>}
            {workflow.orderStatus && <p>Voucher: {workflow.voucher || 'Không dùng'} · Ưu đãi đơn: {money(workflow.discount)}</p>}</>}
          {fields['Lý do']==='Đổi ý' && <p className={fields['Tình trạng máy']==='Còn nguyên seal'?'muted':'as-late'}>Đổi ý: kiểm tra seal và phụ kiện thực tế trước khi duyệt.</p>}
          {['Rơi vỡ','Vào nước'].includes(fields['Ngoại hình']) && <p className="as-late">Có thể không thuộc bảo hành miễn phí, cần thẩm định.</p>}
        </section>
        <section className="as-work-block"><h4>Thông tin sự cố</h4><dl className="as-kv">{Object.entries(fields).filter(([k])=>!['Hoàn tiền đề nghị','Ngân hàng','Số tài khoản','Chủ tài khoản'].includes(k)).map(([k,v])=><div key={k}><dt>{k}</dt><dd>{v}</dd></div>)}</dl><h5>Mô tả của khách hàng</h5><p className="as-description">{description || 'Chưa có'}</p></section>
        {detail.loai==='TRA_HANG_HOAN_TIEN' && <section className="as-work-block"><h4>Thông tin hoàn tiền</h4><dl className="as-kv">{['Hoàn tiền đề nghị','Ngân hàng','Số tài khoản','Chủ tài khoản'].filter(k=>fields[k]).map(k=><div key={k}><dt>{k}</dt><dd>{fields[k]}</dd></div>)}</dl><p><b>{detail.ngayHoanTien?'Đã ghi nhận hoàn':'Giá trị đủ điều kiện dự kiến'}:</b> {money(refundBase)}</p>{workflow?.gross!=null&&<p>Giá hàng {money(workflow.gross)} − ưu đãi phân bổ {money(workflow.allocatedDiscount)} = {money(Math.max(0,Number(workflow.gross)-Number(workflow.allocatedDiscount)))}</p>}<p className="muted">Đã phân bổ ưu đãi hàng hóa, chưa trừ phí điều chỉnh; không gồm phí vận chuyển.</p></section>}
        <section className="as-work-block"><h4>Bằng chứng ({images.length})</h4>{images.length ? <div className="as-thumbs">{images.map((url,i)=><div key={url} className="as-photo-card"><button type="button" onClick={()=>setPhoto(i)} aria-label={`Phóng to ảnh ${i+1}`}><img className="as-evidence" src={url} alt={`Minh chứng ${i+1}`}/></button><a href={url} download target="_blank" rel="noreferrer">Tải / mở ảnh</a></div>)}</div>:<p className="muted">Chưa có ảnh minh chứng.</p>}</section>
        <section className="as-work-block"><h4>Phản hồi gửi khách: {detail.ghiChuXuLy ? 'Đã gửi' : 'Chưa có'}</h4>{detail.ghiChuXuLy&&<p className="as-description">{detail.ghiChuXuLy}</p>}{detail.source==='after'&&detail.ketQuaXuLy&&<p><b>Kết quả xử lý:</b> {detail.ketQuaXuLy}</p>}</section>
        <div className="as-review"><label>Ghi chú nội bộ (chỉ Admin thấy)
          <textarea rows="3" maxLength={1000} placeholder="Thông tin trao đổi nội bộ, không gửi cho khách hàng" value={internalNote} disabled={loadingInternal} onChange={e=>setInternalNote(e.target.value)} />
        </label><button className="btn" disabled={savingInternal || loadingInternal} onClick={saveInternal}>{savingInternal ? 'Đang lưu...' : 'Lưu ghi chú nội bộ'}</button></div>
        <section className="as-work-block"><h4>Nhật ký xử lý & phản hồi</h4>{workflow?.timeline?.length ? <ol className="as-history">{workflow.timeline.map(h=>{const d=h.duLieuSau||{};return <li key={h.maNhatKy}><strong>{actionNames[d.suKien] || (d.trangThai ? statusLabel(detail, d.trangThai) : h.moTa)}</strong><div className="muted">{formatAdminDate(h.thoiGian)} · {h.tenNguoiThucHien}</div>{d.trangThai&&<div>{statusLabel(detail,d.trangThai)}</div>}{d.phanHoi&&<p>Phản hồi gửi khách: {d.phanHoi}</p>}{d.ghiNhan&&<p>{d.ghiNhan}</p>}{d.dat===false&&<p>Kết quả kiểm tra: không đạt</p>}{d.lyDo&&<p>Lý do: {d.lyDo}</p>}{d.ketQua&&<p>Kết quả: {d.ketQua}</p>}{d.maVanDon&&<p>Mã vận đơn: {d.maVanDon}</p>}{d.chungTu&&<p>Chứng từ: {d.chungTu}</p>}{d.boPhan&&<p>Bộ phận: {d.boPhan}</p>}{d.soTienHoan!=null&&<p>Hoàn: {money(d.soTienHoan)} · {d.lyDoDieuChinh || 'Không điều chỉnh'}</p>}</li>})}</ol>:<p className="muted">Chưa có nhật ký quản trị.</p>}{detail.lichSu?.length>0&&<details><summary>Lịch sử trạng thái khách hàng</summary><ol className="as-history">{detail.lichSu.map((h,i)=><li key={i}>{formatAdminDate(h.thoiGian)} · {statusLabel(detail,h.trangThai)} {h.ghiChu||''}</li>)}</ol></details>}</section>
        <section className="as-work-block as-process"><h4>Xử lý yêu cầu</h4>
          <ol className="as-steps">{progressSteps(detail, steps).map(([label,done])=><li key={label} className={done?'done':''}>{done?'✓':'○'} {label}</li>)}</ol>
          {detail.loai==='DOI_HANG'&&detail.exchange&&<p className="muted">Máy đổi: {detail.exchange.targetId} · Giá trị thực mua {money(detail.exchange.oldNet)} · Chênh lệch {Number(detail.exchange.difference)>0?money(detail.exchange.difference):'không có'}{detail.exchange.paidAt?' (đã thu)':''}</p>}
          {detail.loai==='DOI_HANG'&&!detail.exchange&&isOpen&&<p className="as-warning">Yêu cầu cũ chưa có phương án đổi. Chỉ có thể từ chối và hướng dẫn khách tạo yêu cầu mới.</p>}
          {detail.daNhapKho&&detail.hangTraBanDuoc===false&&<p className="muted">Hàng trả đã được cách ly, không cộng tồn kho bán.</p>}
          {detail.trangThaiXacNhanKhach==='CHO_XAC_NHAN'&&<p className="as-confirmation-pending"><b>Đang chờ khách xác nhận đã nhận.</b> Hạn: {formatAdminDate(detail.hanXacNhanKhach)} (đã cộng thời gian vận chuyển). Quá hạn hệ thống tự hoàn tất.</p>}
          {detail.trangThaiXacNhanKhach==='CAN_HO_TRO'&&<p className="as-confirmation-issue"><b>Khách báo chưa nhận:</b> {detail.ghiChuXacNhanKhach}</p>}
          {customerConfirmationDone&&<p className="as-good">Khách đã xác nhận, yêu cầu hoàn tất.</p>}
          {!workflow&&isOpen&&<p className="muted">Đang tải…</p>}
          {workflow&&actions.length>0&&!pending&&<div className="after-sales-actions">{actions.map(a=><button key={a.action+String(a.passed)} className={`btn ${a.tone==='primary'?'btn-primary':''} ${a.tone==='danger'?'as-btn-danger':''}`} disabled={busy} onClick={()=>choose(a)}>{a.label}</button>)}</div>}
          {pending&&<div className="as-next-step-control">
            <p><b>{pending.label}</b></p>
            <p className="muted">{PENDING_HINTS[pending.action + (pending.passed===false?'_FAIL':'')] || 'Hệ thống tự gửi thông báo cập nhật cho khách.'}</p>
            {(pending.needs||[]).includes('reason')&&<label>Lý do *<select autoFocus value={form.reason} onChange={e=>setField('reason',e.target.value)}><option value="">Chọn lý do</option>{REJECT_REASONS.map(x=><option key={x}>{x}</option>)}</select></label>}
            {(pending.needs||[]).includes('sellable')&&<label className="as-check-filter"><input type="checkbox" checked={form.sellable} disabled={fieldsUnsafe} onChange={e=>setField('sellable',e.target.checked)} /> Máy còn mới, đúng phiên bản: cộng lại tồn kho bán{fieldsUnsafe?' (máy lỗi / giao sai: luôn cách ly)':''}</label>}
            {(pending.needs||[]).includes('outcome')&&<label>Kết quả bảo hành *<select value={form.outcome} onChange={e=>setField('outcome',e.target.value)}><option value="">Chọn kết quả</option>{WARRANTY_OPTIONS.map(x=><option key={x}>{x}</option>)}</select></label>}
            {(pending.needs||[]).includes('reference')&&<label>Mã chứng từ thu tiền *<input maxLength={150} value={form.reference} onChange={e=>setField('reference',e.target.value)} /></label>}
            {(pending.needs||[]).includes('tracking')&&<label>Mã vận đơn (không bắt buộc)<input maxLength={60} value={form.tracking} onChange={e=>setField('tracking',e.target.value)} placeholder="VD: GHN123456" /></label>}
            {(pending.needs||[]).includes('resolution')&&<label>Phương án xử lý gửi khách *<textarea rows="3" maxLength={400} value={form.resolution} onChange={e=>setField('resolution',e.target.value)} /></label>}
            <label>{(pending.needs||[]).includes('reply')?'Nội dung trả lời khách *':(pending.needs||[]).includes('outcome')?'Chi tiết xử lý (không bắt buộc)':'Lời nhắn thêm cho khách (không bắt buộc)'}<textarea rows="2" maxLength={200} value={form.note} onChange={e=>setField('note',e.target.value)} /></label>
            <div className="after-sales-actions"><button className="btn" disabled={busy} onClick={()=>setPending(null)}>Hủy</button><button className={`btn ${pending.tone==='danger'?'as-btn-danger':'btn-primary'}`} disabled={busy} onClick={confirmPending}>{busy?'Đang xử lý...':'Xác nhận'}</button></div>
          </div>}
        </section>
        {detail.source==='return'&&detail.loai==='TRA_HANG_HOAN_TIEN'&&(actions.some(a=>a.action==='REFUND')||detail.ngayHoanTien)&&(()=>{
          // Hình thức hoàn do giao dịch gốc quyết định (backend kiểm tra lại bằng ReturnRefundPolicy).
          const method = adminRefundMethod(workflow?.payment, fields);
          const automatic = ['MOMO','VNPAY'].includes(method);
          const retryingVnPay = method==='VNPAY'&&detail.trangThaiHoanVnPay==='DANG_HOAN_TIEN';
          const paymentBlocked = !method || (workflow?.payment==='COD' && !workflow?.codPaid);
          return <section id="after-sales-refund-form" className="as-work-block"><h4>Đối soát hoàn tiền</h4>{detail.ngayHoanTien?<p>Đã ghi nhận {money(refundBase)} qua {detail.hinhThucHoanTien} · Mã: {detail.maGiaoDichHoanTien} · {formatAdminDate(detail.ngayHoanTien)}</p>:<>
            {paymentBlocked ? <p className="error" role="alert">{workflow?.payment==='COD'?'Đơn COD chưa được xác nhận thu đủ tiền. Vào Quản lý đơn hàng để đối soát trước khi hoàn tiền.':'Chưa có dữ liệu thanh toán. Cần đối soát trước khi hoàn tiền.'}</p> : <>
            <p className="muted">{method==='MOMO'?'Hệ thống gọi API MoMo để hoàn tiền về giao dịch đã thanh toán.':method==='VNPAY'?'Hệ thống gửi yêu cầu hoàn (toàn phần hoặc một phần) tới VNPay. Chỉ ghi nhận hoàn tất khi VNPay xác nhận.':'Chuyển tiền bên ngoài hệ thống trước, sau đó nhập mã giao dịch để lưu đối soát.'}</p>
            {detail.trangThaiHoanVnPay&&<p>VNPay: <strong>{detail.trangThaiHoanVnPay==='DANG_HOAN_TIEN'?'Đang chờ VNPay xác nhận':'Chưa hoàn được, có thể gửi lại'}</strong>{detail.maYeuCauHoanVnPay&&<> · Mã yêu cầu: <code>{detail.maYeuCauHoanVnPay}</code></>}{detail.thongBaoHoanVnPay?` · ${detail.thongBaoHoanVnPay}`:''}</p>}
            <label>{retryingVnPay?'Số tiền đã gửi VNPay':'Giá trị đủ điều kiện'}: {money(refundBase)}</label>
            {!retryingVnPay&&<><label>Số tiền thực hoàn (VNĐ)<MoneyInput value={refundAmount} placeholder={refundBase.toLocaleString('vi-VN')} onChange={setRefundAmount} aria-label="Số tiền thực hoàn" /></label><p>Giá trị sau ưu đãi {money(refundBase)} − phí/điều chỉnh {money(Math.max(0,refundBase-Number(refundAmount||refundBase)))} = {money(refundAmount||refundBase)}</p>{Number(refundAmount||refundBase)<refundBase&&<label>Lý do điều chỉnh *<textarea maxLength={500} value={adjustment} onChange={e=>setAdjustment(e.target.value)}/></label>}</>}
            <p><b>Hình thức:</b> {method==='VNPAY'?'VNPay (giao dịch gốc)':method==='MOMO'?'MoMo (giao dịch gốc)':'Chuyển khoản'}</p>
            {method==='VNPAY'&&fields['Hoàn tiền đề nghị']==='Chuyển khoản'&&<p className="muted">Yêu cầu cũ có đề nghị chuyển khoản. Chính sách hiện tại chỉ hoàn về VNPay gốc; cần thông báo cho khách trước khi xử lý.</p>}
            {!automatic&&<><label>Mã giao dịch *<input maxLength={150} value={refundReference} onChange={e=>setRefundReference(e.target.value)}/></label><label>Thời điểm hoàn thực tế (để trống = hiện tại)<input type="datetime-local" value={refundDate} onChange={e=>setRefundDate(e.target.value)}/></label></>}
            <label>Ghi chú hoàn tiền (không bắt buộc)<textarea rows="3" maxLength={500} value={refundNote} onChange={e=>setRefundNote(e.target.value)} placeholder="Ví dụ: Hoàn đủ tiền theo giao dịch, khách xác nhận tài khoản nhận..." /></label>
            <button className="btn btn-primary" disabled={busy||!workflow||paymentBlocked||!detail.daNhapKho||(!automatic&&!refundReference.trim())} onClick={recordRefund}>{busy?'Đang xử lý...':method==='MOMO'?'Hoàn tiền qua MoMo':method==='VNPAY'?(retryingVnPay?'Kiểm tra trạng thái hoàn VNPay':'Hoàn tiền qua VNPay'):'Ghi nhận đã hoàn tiền'}</button>{!detail.daNhapKho&&<p className="muted">Cần xác nhận xử lý hàng trả trước khi hoàn tiền.</p>}</>}</>}</section>;
        })()}
        {isOpen&&<section className="as-work-block"><h4>Nhắn khách (không bắt buộc)</h4>
          <p className="muted">Các bước xử lý ở trên đã tự gửi thông báo. Chỉ dùng khung này khi cần trao đổi thêm với khách.</p>
          <textarea rows="2" maxLength={200} value={message} onChange={e=>setMessage(e.target.value)} placeholder="Nội dung khách hàng sẽ nhìn thấy"/>
          <div className="after-sales-actions"><button className="btn" disabled={busy||!message.trim()} onClick={()=>sendMessage('REPLY')}>Gửi tin nhắn</button><button className="btn" disabled={busy||!message.trim()} onClick={()=>sendMessage('REQUEST_INFO')}>Yêu cầu bổ sung ảnh / thông tin</button></div></section>}
        {photo!==null&&images[photo]&&<div className="as-lightbox" role="dialog" aria-label="Xem ảnh minh chứng" onKeyDown={e=>{if(e.key==='Escape')setPhoto(null)}}><button className="btn" autoFocus onClick={()=>setPhoto(null)}>Đóng ảnh ✕</button><img src={images[photo]} alt={`Minh chứng ${photo+1}`}/><div className="after-sales-actions"><button className="btn" disabled={photo===0} onClick={()=>setPhoto(p=>p-1)}>Trước</button><span>{photo+1}/{images.length}</span><button className="btn" disabled={photo===images.length-1} onClick={()=>setPhoto(p=>p+1)}>Sau</button><a href={images[photo]} download target="_blank" rel="noreferrer">Tải ảnh</a></div></div>}
        <button className="btn" disabled={busy} onClick={()=>setSelected(null)}>Đóng</button>
      </section>
    </div>}
  </div>;
}
