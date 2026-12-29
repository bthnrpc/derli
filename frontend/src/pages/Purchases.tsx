import { useEffect, useState } from 'react';
import { FilterBox } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, type Me, type ProductOption, useDebounced, useDefs, useGet, usePage, useSend, useVatRates, useMay } from '../api';
import { Dropdown } from '../select';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, fold, money, num, parseNumber, today } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, type Paged, Picker, Row, Search, Stat, Table, usePeriod, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';
import { PartnerCard, PurchaseReturnsCard } from './Partials';
import { type PurchaseOptions, USE, USE_HINT } from './Budgets';
import type { OrderDetail } from './Orders';
import type { IncomingDetail } from './Incoming';

interface Supplier { id: number; title: string; taxNo: string | null; taxOffice: string | null; phone: string | null; email: string | null; city: string | null; address: string | null; note: string | null; paymentDays: number; accountingCode: string | null; active: boolean; balance: number; overdue: number }
interface Purchase { id: number; no: string; supplierId: number; supplierTitle: string; status: 'POSTED' | 'CANCELLED'; docDate: string; dueDate: string; net: number; vat: number; total: number; openAmount: number; note: string | null; createdBy: string }
interface PurchaseDetail { purchase: Purchase; requestId: number | null; requestNo: string | null; orderId: number | null; orderNo: string | null; assets: { id: number; name: string; serialNo: string | null; personName: string | null; status: string }[];
  lines: { id: number; productId: number | null; expenseTypeId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number; useKind: string; departmentName: string | null; projectId: number | null; projectName: string | null; ticketId: number | null; ticketNo: string | null; budgetId: number | null; budgetName: string | null }[] }
interface Entry { id: number; date: string; type: string; method: string | null; debit: number; credit: number; balance: number; reference: string | null; note: string | null }

const state = (p: Purchase): [string, string] => (p.status === 'CANCELLED' ? ['İptal', 'gray'] : p.openAmount <= 0 ? ['Ödendi', 'green'] : p.dueDate < today() ? ['Gecikti', 'red'] : p.openAmount < p.total ? ['Kısmen ödendi', 'blue'] : ['Ödenecek', 'blue']);
const StateBadge = ({ p }: { p: Purchase }) => <span className={`badge ${state(p)[1]}`}>{state(p)[0]}</span>;
const PurchaseTable = ({ rows, hideSupplier, csv, paged }: { rows: Purchase[]; hideSupplier?: boolean; csv?: string; paged?: Paged<Purchase> }) => (
  <Table rows={rows} rowKey={(p) => p.id} to={(p) => `/alislar/${p.id}`} faded={(p) => p.status === 'CANCELLED'} csv={csv} paged={paged} empty="Alış faturası yok."
    columns={[{ head: 'Fatura no', cell: (p) => p.no, text: (p) => p.no, sort: (p) => p.no, sortKey: 'no' }, ...(hideSupplier ? [] : [{ head: 'Tedarikçi', cell: (p: Purchase) => p.supplierTitle, text: (p: Purchase) => p.supplierTitle, sort: (p: Purchase) => p.supplierTitle, sortKey: 'supplier' }]), { head: 'Tarih', cell: (p) => day(p.docDate), text: (p) => day(p.docDate), sort: (p) => p.docDate, sortKey: 'date' }, { head: 'Vade', cell: (p) => day(p.dueDate), text: (p) => day(p.dueDate), sort: (p) => p.dueDate, sortKey: 'due' },
      { head: 'Tutar', num: true, cell: (p) => money(p.total), text: (p) => p.total, sort: (p) => p.total, sortKey: 'total' }, { head: 'Kalan', num: true, cell: (p) => (p.openAmount > 0 ? money(p.openAmount) : '–'), text: (p) => p.openAmount, sort: (p) => p.openAmount, sortKey: 'open' }, { head: 'Durum', cell: (p) => <StateBadge p={p} />, text: (p) => state(p)[0], sort: (p) => state(p)[0] }]}
    phone={(p) => ({ title: hideSupplier ? p.no : p.supplierTitle, sub: `${p.no}, ${day(p.docDate)}`, right: <>{money(p.total)}<StateBadge p={p} /></> })} />
);

/** Alış faturaları: arama, süzgeç, sıralama, özetler ve aylık grafik sunucuda hesaplanır; kayıtlar sayfa sayfa gelir. */
export function Purchases() {
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [f, setF] = useState<'hepsi' | 'odenecek' | 'geciken' | 'iptal'>('hepsi');
  const [period, , periodExtra, range] = usePeriod();
  const sorting = useSort();
  const page = usePage<Purchase, { stats: { total: number; count: number; open: number; overdue: number; openCount: number; overdueCount: number }; months: { month: string; net: number }[] }>('/purchases/page', { q: useDebounced(q), f, ...range, ...sorting.params });
  const st = page.facets?.stats;
  const months = page.facets?.months ?? [];
  const waiting = useGet<number>('/incoming/count');
  return (
    <Page title="Alış faturaları" sub="Mal alımları ve giderler" action={<><Link className="btn small primary" to="/alislar/yeni">Alış gir</Link><Link className="btn small" to="/alislar/gelen">Gelen faturalar{waiting.data ? ` (${waiting.data})` : ''}</Link><Link className="btn small" to="/tedarikciler">Tedarikçiler</Link></>}>
      <div className="stats"><Stat label="Alış toplamı" value={money(st?.total ?? 0)} hint={`${st?.count ?? 0} fatura`} /><Stat label="Ödenecek" value={money(st?.open ?? 0)} /><Stat label="Geciken" value={money(st?.overdue ?? 0)} alert={(st?.overdueCount ?? 0) > 0} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Fatura no, tedarikçi ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['hepsi', 'Hepsi'], ['odenecek', 'Ödenecek', st?.openCount], ['geciken', 'Geciken', st?.overdueCount], ['iptal', 'İptal']] }, period]}>{periodExtra}</FilterBox>
      <Loaded q={page.q}>{() => <PurchaseTable rows={page.rows} csv="alis-faturalari" paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>
      {months.length > 1 && <Card title="Aylara göre alış" sub="Son 18 ay, KDV hariç"><Chart kind="group" format={money} series={[{ key: 'a', name: 'Alış', color: seriesColor(1) }]} data={months.map((m) => ({ label: monthLabel(m.month), title: monthLabel(m.month, true), values: { a: m.net } }))} /></Card>}
    </Page>
  );
}

/** free: ürün listesinde olmayan şey (demirbaş ya da bir iş için alınan). use: nereye gidiyor; boşsa ürün stoğa, gider birimin kullanımına. */
interface Line { source?: string; key: number; productId: number | null; expenseTypeId: number | null; free: boolean; text: string; qty: string; price: string; vat: string; use: string; departmentId: number | null; projectId: number | null; budgetId: number | null }
let seq = 0;
const line = (): Line => ({ key: ++seq, productId: null, expenseTypeId: null, free: false, text: '', qty: '1', price: '', vat: '20', use: '', departmentId: null, projectId: null, budgetId: null });
/** stok: stok takibi açık mı; kapalıyken hiçbir şey stoğa girmez, ürün de birimin kullanımına yazılır. */
const useOf = (l: Line, stok = true) => l.use || (l.productId && stok ? 'STOCK' : 'CONSUME');

export function NewPurchase() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const suppliers = useGet<Supplier[]>('/suppliers');
  const products = useGet<ProductOption[]>('/lookup/products');
  const expenses = useDefs('EXPENSE_TYPE');
  const stok = useGet<Me>('/auth/me').data?.modules.includes('stok') !== false;
  const options = useGet<PurchaseOptions>('/purchases/options').data ?? { departments: [], budgets: [], projects: [] };
  // Onaylanmış satınalma talebinden açıldıysa ilk kalem talepten dolar ve alış o talebi kapatır
  const requestId = Number(params.get('talep')) || null;
  const request = useGet<{ request: { title: string; amount: number | null; useKind: string | null; budgetId: number | null; no: string }; departmentId: number | null; projectId: number | null }>(`/requests/${requestId}`, !!requestId).data;
  // Siparişten açıldıysa tedarikçi ve gelmeyen kalemler siparişten dolar; alış kaydedilince gelen miktar siparişe sayılır
  const incomingId = Number(params.get('gelen')) || null;
  const incoming = useGet<IncomingDetail>(`/incoming/${incomingId}`, !!incomingId).data;
  const orderId = Number(params.get('siparis')) || null;
  const order = useGet<OrderDetail>(`/purchase-orders/${orderId}`, !!orderId).data;
  const [supplierId, setSupplier] = useState<number | null>(Number(params.get('tedarikci')) || null);
  const [no, setNo] = useState('');
  const [date, setDate] = useState(today());
  const [due, setDue] = useState('');
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<Line[]>(() => [line()]);
  const send = useSend<PurchaseDetail>('Alış kaydedildi');
  useEffect(() => {
    if (request) setLines([{ ...line(), free: true, text: request.request.title, price: request.request.amount != null ? String(request.request.amount).replace('.', ',') : '', use: request.request.useKind && request.request.useKind !== 'STOCK' ? request.request.useKind : 'CONSUME',
      departmentId: request.departmentId, projectId: request.projectId, budgetId: request.request.budgetId }]);
  }, [request]);
  useEffect(() => {
    if (!order) return;
    setSupplier(order.order.supplierId);
    const left = order.lines.filter((l) => l.qty > l.receivedQty);
    // Gelen faturadan açıldıysa kalemler faturadan gelir; sipariş yalnızca bağlanır (gelen miktar siparişe sayılır)
    // Depodaki barkodla mal kabulünden gelindiyse (sayilan=satır:miktar,...) yalnızca sayılan satırlar, sayılan miktarla dolar
    const counted = new Map((params.get('sayilan') ?? '').split(',').filter(Boolean).map((x) => { const [id, n] = x.split(':'); return [Number(id), Number(n)] as [number, number]; }));
    const rows = counted.size ? order.lines.filter((l) => (counted.get(l.id) ?? 0) > 0) : left;
    if (rows.length && !incomingId) setLines(rows.map((l) => ({ ...line(), productId: l.productId, free: !l.productId, text: l.productId ? '' : l.description, qty: String(counted.get(l.id) ?? l.qty - l.receivedQty).replace('.', ','), price: String(l.unitPrice).replace('.', ','), vat: String(l.vatRate) })));
  }, [order]);
  // Gelen e-Faturadan açıldıysa tedarikçi, numara, tarih ve kalemler faturadan dolar; kaydedilince fatura alışa bağlanır
  useEffect(() => {
    if (!incoming) return;
    setSupplier(incoming.invoice.supplierId);
    setNo(incoming.invoice.no);
    setDate(incoming.invoice.docDate);
    setDue(incoming.dueDate ?? '');
    const tr = (n: number) => String(n).replace('.', ',');
    if (incoming.lines.length) setLines(incoming.lines.map((l) => ({ ...line(), productId: l.productId, free: !l.productId, text: l.description, source: l.description, qty: tr(l.qty), price: tr(l.unitPrice), vat: String(l.vatRate), use: l.productId ? 'STOCK' : 'CONSUME' })));
  }, [incoming]);
  const rates = useVatRates();
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, expenseTypeId: l.expenseTypeId, description: l.text.trim() || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price), vatRate: parseNumber(l.vat),
    useKind: useOf(l, stok), departmentId: l.departmentId, projectId: useOf(l, stok) === 'JOB' ? l.projectId : null, budgetId: l.budgetId }));
  const valid = !!supplierId && !!no.trim() && !!date && parsed.every((l) => (l.productId || l.expenseTypeId || l.description) && l.qty && l.unitPrice != null && l.vatRate != null && (l.useKind !== 'JOB' || l.projectId) && (l.useKind !== 'STOCK' || l.productId));
  const net = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0), 0);
  const total = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0) * (1 + (l.vatRate ?? 0) / 100), 0);
  const days = suppliers.data?.find((s) => s.id === supplierId)?.paymentDays;
  return (
    <Page title="Alış gir" sub={incoming ? `${incoming.invoice.no} numaralı gelen faturadan${order ? `, ${order.order.no} siparişine sayılır` : ''}` : request ? `${request.request.no} talebi için` : order ? `${order.order.no} siparişinden gelen mal` : undefined} back="/alislar" narrow>
      <div className="card form">
        <div className="cell"><Picker label="Tedarikçi" required options={(suppliers.data ?? []).filter((s) => s.active).map((s) => ({ id: s.id, label: s.title }))} value={supplierId} onChange={setSupplier} /><p className="muted">Listede yoksa önce <Link to="/tedarikciler/yeni"><u>tedarikçi ekleyin</u></Link>.</p></div>
        <div className="cell field"><label htmlFor="no">Fatura no *</label><input id="no" value={no} maxLength={60} onChange={(e) => setNo(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="date">Fatura tarihi *</label><input id="date" type="date" max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="due">Vade</label><input id="due" type="date" value={due} onChange={(e) => setDue(e.target.value)} /><small>{days != null ? `Boşsa ${days} gün sonra` : 'Boşsa tedarikçinin vadesi'}</small></div>
      </div>
      <Card title="Kalemler">
        {lines.map((l) => (
          <div className="buy-line" key={l.key}>
            {!l.productId && !l.expenseTypeId && !l.free ? <>
              <Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={null} onChange={(v) => patch(l.key, { productId: v, price: l.price, vat: String(products.data?.find((x) => x.id === v)?.vatRate ?? l.vat) })} />
              <div className="field"><span className="label">ya da gider</span><div className="chips">{expenses.active.map((d) => <button type="button" key={d.id} className="chip" onClick={() => patch(l.key, { expenseTypeId: d.id })}>{d.name}</button>)}
                <button type="button" className="chip" onClick={() => patch(l.key, { free: true, use: '' })}>Listede yok, yazacağım</button></div></div>
            </> : <button type="button" className="picked" onClick={() => patch(l.key, { productId: null, expenseTypeId: null, free: false, use: '' })}><span>{l.productId ? products.data?.find((p) => p.id === l.productId)?.label : l.free ? 'Listede olmayan bir şey' : `Gider: ${expenses.name(l.expenseTypeId)}`}</span><b>Değiştir</b></button>}
            <div className="buy-values">
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat</label><input id={`p${l.key}`} inputMode="decimal" placeholder="KDV hariç" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <div className="field"><label htmlFor={`v${l.key}`}>KDV</label><Dropdown id={`v${l.key}`} label="KDV oranı" value={l.vat} onChange={(v) => patch(l.key, { vat: String(v) })} options={(rates.some((r) => r.value === l.vat) ? rates : [...rates, { value: l.vat, label: `%${l.vat}` }]).map((r) => ({ id: r.value, label: r.label }))} /></div>
              <button className="btn small quiet" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>Sil</button>
            </div>
            {(l.expenseTypeId || l.free) && <div className="field"><label htmlFor={`t${l.key}`}>{l.free ? 'Ne alındı? *' : 'Açıklama'}</label><input id={`t${l.key}`} value={l.text} maxLength={200} onChange={(e) => patch(l.key, { text: e.target.value })} /></div>}
            {(l.productId || l.expenseTypeId || l.free) && <>
              <div className="field"><label htmlFor={`n${l.key}`}>Nereye gidiyor?</label>
                <Dropdown id={`n${l.key}`} label="Nereye gidiyor" value={useOf(l, stok)} onChange={(v) => patch(l.key, { use: String(v) })}
                  options={['STOCK', 'CONSUME', 'ASSET', 'JOB'].filter((k) => (k !== 'STOCK' || (l.productId && stok)) && (k !== 'JOB' || options.projects.length > 0 || l.projectId)).map((k) => ({ id: k, label: USE[k] }))} />
                <small>{USE_HINT[useOf(l, stok)]}</small></div>
              {useOf(l, stok) === 'JOB' && <div className="field"><label htmlFor={`j${l.key}`}>Hangi iş için? *</label><Dropdown id={`j${l.key}`} label="Proje" value={l.projectId} onChange={(v) => patch(l.key, { projectId: Number(v) })} options={options.projects.map((x) => ({ id: x.id, label: x.name }))} /></div>}
              {(options.departments.length > 0 || options.budgets.length > 0) && <div className="buy-values">
                {options.departments.length > 0 && <div className="field"><label htmlFor={`d${l.key}`}>Birim</label><Dropdown id={`d${l.key}`} label="Birim" value={l.departmentId ?? ''} onChange={(v) => patch(l.key, { departmentId: v === '' ? null : Number(v) })} options={[{ id: '', label: 'Belirtilmedi' }, ...options.departments.map((x) => ({ id: x.id, label: x.name }))]} /></div>}
                {options.budgets.length > 0 && <div className="field"><label htmlFor={`b${l.key}`}>Bütçe</label><Dropdown id={`b${l.key}`} label="Bütçe" value={l.budgetId ?? ''} onChange={(v) => patch(l.key, { budgetId: v === '' ? null : Number(v) })} options={[{ id: '', label: 'Bütçeden düşmez' }, ...options.budgets.map((x) => ({ id: x.id, label: x.name }))]} /></div>}
              </div>}
            </>}
          </div>
        ))}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, line()])}>Kalem ekle</button></div>
      </Card>
      <Card><Facts items={[['Ara toplam', money(net)], ['Genel toplam (KDV dahil)', <b key="t">{money(total)}</b>]]} /><div className="pad field"><label htmlFor="note">Not</label><input id="note" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div></Card>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending} onClick={() => send.mutate({ path: '/purchases', body: { supplierId, no, docDate: date, dueDate: due || null, note: note || null, lines: parsed, requestId, orderId } }, { onSuccess: async (r) => {
        // Faturadaki kalem adı hangi ürünümüzle eşlendiyse hatırlanır: aynı tedarikçinin sonraki faturasında kendiliğinden gelir
        if (incomingId) await api(`/incoming/${incomingId}/done`, 'POST', { purchaseId: r.purchase.id, lines: lines.map((l) => ({ name: l.source ?? null, productId: l.productId })).filter((l) => l.name && l.productId) }).catch(() => undefined);
        navigate(`/alislar/${r.purchase.id}`, { replace: true }); } })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}

export function PurchasePage() {
  const { id } = useParams();
  const mayPay = useMay('satinalma.odeme');
  const q = useGet<PurchaseDetail>(`/purchases/${id}`);
  const send = useSend('Alış iptal edildi');
  if (!q.data) return <Page title="Alış faturası" back="/alislar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const { purchase: p, lines, assets, requestId, requestNo } = q.data;
  const where = (l: (typeof lines)[number]) => [USE[l.useKind], l.departmentName, l.projectName, l.ticketNo, l.budgetName && `${l.budgetName} bütçesi`].filter(Boolean).join(', ');
  return (
    <Page title={p.no} sub={p.supplierTitle} back="/alislar" action={<><StateBadge p={p} />{mayPay && p.openAmount > 0 && <Link className="btn small primary" to={`/tedarikciler/${p.supplierId}?s=odeme`}>Ödeme gir</Link>}</>}>
      <div className="grid main">
        <div className="stack"><Table rows={lines} rowKey={(l) => l.id} empty="" columns={[{ head: 'Kalem', cell: (l) => <>{l.description} {l.expenseTypeId && <span className="badge gray">Gider</span>}</> }, { head: 'Nereye', cell: (l) => where(l) }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => `${num(l.unitPrice)} ₺` }, { head: 'KDV', num: true, cell: (l) => `%${l.vatRate}` }, { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${num(l.unitPrice)} ₺, KDV %${l.vatRate}`, right: money(l.net) })} />
          <div className="grid two"><Card title="Toplam"><dl className="facts total"><div><dt>Ara toplam</dt><dd>{money(p.net)}</dd></div><div><dt>KDV</dt><dd>{money(p.vat)}</dd></div><div><dt>Toplam</dt><dd>{money(p.total)}</dd></div></dl></Card>
          <Card title="Bilgiler"><Row to={`/tedarikciler/${p.supplierId}`} title={p.supplierTitle} sub="Tedarikçi kartını aç" right="›" /><Facts items={[['Tarih', day(p.docDate)], ['Vade', day(p.dueDate)], ['Kalan', money(p.openAmount)], ['Giren', p.createdBy], ['Talep', requestId && <Link className="link-plain" to={`/talepler/${requestId}`}>{requestNo}</Link>], ['Sipariş', q.data.orderId && <Link className="link-plain" to={`/siparisler/${q.data.orderId}`}>{q.data.orderNo}</Link>], ['Not', p.note]]} /></Card></div>
          {assets.length > 0 && <Card title="Demirbaşlar" sub="Bu alıştan açılan demirbaş kayıtları">{assets.map((a) => <Row key={a.id} to={`/demirbaslar/${a.id}`} title={a.name} sub={[a.serialNo, a.personName ?? 'Kimsede değil', a.status === 'DISPOSED' && 'Kullanım dışı'].filter(Boolean).join(', ')} right="›" />)}</Card>}
          <PurchaseReturnsCard purchaseId={p.id} posted={p.status === 'POSTED'} />
          {p.status === 'POSTED' && <ConfirmButton className="btn danger" label="Alışı iptal et" confirm="İptal et" question="Stoğa giren ürünler stoktan, tutar tedarikçi borcundan ve bütçeden düşülecek. Bu alıştan açılan demirbaşlar kullanım dışı olur." onConfirm={() => send.mutate({ path: `/purchases/${p.id}/cancel` })} />}</div>
        <RecordSide entity="PURCHASE" id={p.id} />
      </div>
    </Page>
  );
}

export function Suppliers() {
  const list = useGet<Supplier[]>('/suppliers');
  const [q, setQ] = useState('');
  return (
    <Page title="Tedarikçiler" back="/alislar" action={<Link className="btn small primary" to="/tedarikciler/yeni">Yeni tedarikçi</Link>}>
      <Search value={q} onChange={setQ} placeholder="Ad, telefon, vergi no ara" />
      <Loaded q={list}>{(r) => <Table rows={r.filter((s) => fold(`${s.title} ${s.phone ?? ''} ${s.taxNo ?? ''}`).includes(fold(q)))} rowKey={(s) => s.id} to={(s) => `/tedarikciler/${s.id}`} faded={(s) => !s.active} csv="tedarikciler" empty="Tedarikçi yok."
        columns={[{ head: 'Tedarikçi', cell: (s) => s.title, text: (s) => s.title, sort: (s) => s.title }, { head: 'Telefon', cell: (s) => s.phone, text: (s) => s.phone ?? '' }, { head: 'Şehir', cell: (s) => s.city, text: (s) => s.city ?? '' }, { head: 'Vadesi geçen', num: true, cell: (s) => (s.overdue > 0 ? <span className="neg">{money(s.overdue)}</span> : '–'), text: (s) => s.overdue, sort: (s) => s.overdue }, { head: 'Borcumuz', num: true, cell: (s) => money(s.balance), text: (s) => s.balance, sort: (s) => s.balance }]}
        phone={(s) => ({ title: s.title, sub: [s.phone, s.city].filter(Boolean).join(', '), right: money(s.balance) })} />}</Loaded>
    </Page>
  );
}

const FIELDS: FieldSpec[] = [
  { name: 'title', label: 'Unvan', required: true, section: 'İletişim' }, { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true }, { name: 'city', label: 'Şehir', half: true }, { name: 'paymentDays', label: 'Vade (gün)', type: 'int', required: true, half: true }, { name: 'address', label: 'Adres', type: 'area' },
  { name: 'taxNo', label: 'Vergi veya TC no', half: true, section: 'Muhasebe' }, { name: 'taxOffice', label: 'Vergi dairesi', half: true }, { name: 'accountingCode', label: 'Muhasebe programındaki cari kodu', hint: 'Logo gibi programlara aktarım için' }, { name: 'note', label: 'Not', type: 'area' }, { name: 'active', label: 'Aktif', type: 'check' },
];
export function NewSupplier() {
  const navigate = useNavigate();
  const send = useSend<Supplier>('Tedarikçi kaydedildi');
  return <FormPage title="Yeni tedarikçi" fields={FIELDS} initial={{ paymentDays: 30, active: true }} busy={send.isPending} onClose={() => navigate(-1)} onSubmit={(v) => send.mutate({ path: '/suppliers', body: v }, { onSuccess: (s) => navigate(`/tedarikciler/${s.id}`, { replace: true }) })} />;
}

export function SupplierPage() {
  const { id } = useParams();
  const mayPay = useMay('satinalma.odeme');
  const q = useGet<Supplier>(`/suppliers/${id}`);
  const ledger = useGet<Entry[]>(`/suppliers/${id}/ledger`);
  const purchaseSort = useSort();
  const purchases = usePage<Purchase>('/purchases/page', { supplierId: id, f: 'tum', ...purchaseSort.params });
  const methods = useDefs('PAYMENT_METHOD');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const s = q.data;
  if (!s) return <Page title="Tedarikçi" back="/tedarikciler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const done = { onSuccess: () => open(null) };
  if (sub === 'duzenle') return <FormPage title="Tedarikçiyi düzenle" sub={s.title} fields={FIELDS} initial={s} busy={send.isPending} onClose={() => open(null)} onSubmit={(v) => send.mutate({ path: `/suppliers/${s.id}`, method: 'PUT', body: v }, done)} />;
  if (sub === 'odeme' && methods.ready) return <FormPage title="Ödeme gir" sub={`${s.title}, borcumuz ${money(s.balance)}`} busy={send.isPending} onClose={() => open(null)} initial={{ date: today(), amount: s.balance > 0 ? s.balance : null }}
    fields={[{ name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }, { name: 'methodId', label: 'Ödeme yöntemi', type: 'select', required: true, options: methods.options }, { name: 'note', label: 'Not' }]} onSubmit={(v) => send.mutate({ path: `/suppliers/${s.id}/payments`, body: { ...v, methodId: Number(v.methodId) } }, done)} />;
  const type: Record<string, string> = { PURCHASE: 'Alış', PURCHASE_CANCEL: 'Alış iptali', PAYMENT: 'Ödeme', PURCHASE_RETURN: 'Tedarikçiye iade', PURCHASE_RETURN_CANCEL: 'İade iptali' };
  return (
    <Page title={s.title} sub={s.city} back="/tedarikciler" action={<>{s.phone && <a className="btn small" href={`tel:${s.phone.replace(/[^\d+]/g, '')}`}>Ara</a>}<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button><Link className="btn small" to={`/alislar/yeni?tedarikci=${s.id}`}>Alış gir</Link>{mayPay && <button className="btn small primary" onClick={() => open('odeme')}>Ödeme gir</button>}</>}>
      <div className="stats"><Stat label={s.balance < 0 ? 'Alacağımız' : 'Borcumuz'} value={money(Math.abs(s.balance))} /><Stat label="Vadesi geçen" value={money(s.overdue)} alert={s.overdue > 0} /></div>
      <div className="grid main">
        <Loaded q={purchases.q}>{() => <PurchaseTable rows={purchases.rows} hideSupplier paged={{ ...purchases, sort: purchaseSort.sort, onSort: purchaseSort.setSort }} />}</Loaded>
        <div className="stack"><Card title="Hesap hareketleri">{(ledger.data ?? []).map((e) => <Row key={e.id} title={e.method ?? type[e.type]} sub={[day(e.date), e.reference, e.note].filter(Boolean).join(', ')} right={<>{e.credit ? '+' : '−'}{money(e.credit || e.debit)}<small>Bakiye {money(e.balance)}</small></>} />)}{!ledger.data?.length && <p className="muted">Hareket yok.</p>}</Card>
          <PartnerCard supplierId={s.id} />
          <Card title="Bilgiler"><Facts items={[['Telefon', s.phone], ['E-posta', s.email], ['Adres', s.address], ['Vergi no', s.taxNo], ['Vergi dairesi', s.taxOffice], ['Vade', `${s.paymentDays} gün`], ['Cari kodu', s.accountingCode], ['Not', s.note]]} /></Card></div>
      </div>
    </Page>
  );
}

