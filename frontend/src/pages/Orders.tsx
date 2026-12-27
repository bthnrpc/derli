import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type ProductOption, useDebounced, useGet, usePage, useSend, useVatRates } from '../api';
import { PrintButton } from '../doc';
import { FilterBox } from '../filter';
import { day, money, num, parseNumber } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Facts, Loaded, Page, Picker, Row, Table, useSort } from '../ui';
import { RecordSide } from './Collab';

type Status = 'DRAFT' | 'SENT' | 'PARTIAL' | 'RECEIVED' | 'CANCELLED';
interface Order { id: number; no: string; supplierId: number; supplierTitle: string; status: Status; orderDate: string; expectedOn: string | null; net: number; note: string | null; createdBy: string | null; auto: boolean }
interface OrderLine { id: number; productId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; receivedQty: number }
export interface OrderDetail { order: Order; lines: OrderLine[]; purchases: { purchaseId: number; no: string; docDate: string; status: string; total: number }[]; vat: number; total: number;
  supplierEmail: string | null; supplierAddress: string | null; supplierTaxNo: string | null; supplierTaxOffice: string | null }
interface Suggestion { productId: number; name: string; sku: string; unit: string; stockQty: number; minStock: number; coming: number; drafted: number; suggested: number; supplierId: number | null; supplierTitle: string | null; unitPrice: number }
interface SupplierOption { id: number; title: string; active: boolean }

const STATUS: Record<Status, [string, string]> = { DRAFT: ['Taslak', 'gray'], SENT: ['Verildi, bekleniyor', 'blue'], PARTIAL: ['Kısmen geldi', 'amber'], RECEIVED: ['Tamamlandı', 'green'], CANCELLED: ['İptal', 'gray'] };
const StatusBadge = ({ s }: { s: Status }) => <span className={`badge ${STATUS[s][1]}`}>{STATUS[s][0]}</span>;

/** Satınalma siparişleri: tedarikçiye verilen siparişler ve ne kadarının geldiği. Liste sunucuda süzülür ve sayfalıdır. */
export function Orders() {
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [f, setF] = useState('acik');
  const sorting = useSort();
  const page = usePage<Order, { counts: Record<string, number>; sum: number; suggestions: number }>('/purchase-orders/page', { q: useDebounced(q), f, ...sorting.params });
  const c = page.facets?.counts;
  return (
    <Page title="Siparişler" action={<><Link className="btn primary small" to="/siparisler/yeni">Yeni sipariş</Link><Link className="btn small" to="/siparisler/oneri">Sipariş önerisi{page.facets?.suggestions ? ` (${page.facets.suggestions})` : ''}</Link></>}
      totals={[['Sipariş', num(page.total)], ['Tutar', money(page.facets?.sum ?? 0)]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Sipariş no ya da tedarikçi ara" groups={[{ label: 'Durum', value: f, onChange: setF,
        options: [['acik', 'Açık siparişler'], ['taslak', 'Taslak', c?.taslak], ['bekleyen', 'Verildi, bekleniyor', c?.bekleyen], ['gelen', 'Tamamlanan', c?.gelen], ['iptal', 'İptal'], ['hepsi', 'Tümü']] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(o) => o.id} to={(o) => `/siparisler/${o.id}`} csv="siparisler" empty="Bu seçimle sipariş yok." faded={(o) => o.status === 'CANCELLED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (o) => o.no, text: (o) => o.no, sortKey: 'no' }, { head: 'Tedarikçi', cell: (o) => o.supplierTitle, text: (o) => o.supplierTitle, sortKey: 'supplier' },
          { head: 'Tarih', cell: (o) => day(o.orderDate), text: (o) => o.orderDate, sortKey: 'date' }, { head: 'Beklenen', cell: (o) => (o.expectedOn ? day(o.expectedOn) : ''), text: (o) => o.expectedOn ?? '', sortKey: 'expected' },
          { head: 'Tutar', num: true, cell: (o) => money(o.net), text: (o) => o.net, sortKey: 'net' }, { head: 'Durum', cell: (o) => <StatusBadge s={o.status} />, text: (o) => STATUS[o.status][0], sortKey: 'status' }]}
        phone={(o) => ({ title: o.supplierTitle, sub: `${o.no}, ${day(o.orderDate)}`, right: <>{money(o.net)}<StatusBadge s={o.status} /></> })} />}</Loaded>
    </Page>
  );
}

interface FormLine { key: number; productId: number | null; text: string; qty: string; price: string; vat: string }
let seq = 0;
const blank = (): FormLine => ({ key: ++seq, productId: null, text: '', qty: '1', price: '', vat: '20' });
const edit = (v: number) => String(v).replace('.', ',');

/** Yeni sipariş ve taslağı düzenleme. Fiyat bilgidir: asıl tutarı gelen alış faturası belirler. */
export function OrderForm() {
  const { id } = useParams();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const existing = useGet<OrderDetail>(`/purchase-orders/${id}`, !!id);
  const suppliers = useGet<SupplierOption[]>('/suppliers');
  const products = useGet<ProductOption[]>('/lookup/products');
  const rates = useVatRates();
  const [supplierId, setSupplier] = useState<number | null>(Number(params.get('tedarikci')) || null);
  const [expected, setExpected] = useState('');
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<FormLine[]>(() => [{ ...blank(), productId: Number(params.get('urun')) || null }]);
  const send = useSend<OrderDetail>('Sipariş kaydedildi');
  useEffect(() => {
    const d = existing.data;
    if (!d) return;
    setSupplier(d.order.supplierId);
    setExpected(d.order.expectedOn ?? '');
    setNote(d.order.note ?? '');
    setLines(d.lines.map((l) => ({ key: ++seq, productId: l.productId, text: l.productId ? '' : l.description, qty: edit(l.qty), price: edit(l.unitPrice), vat: String(l.vatRate) })));
  }, [existing.data]);
  const patch = (key: number, p: Partial<FormLine>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, description: l.productId ? null : l.text.trim() || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price) ?? 0, vatRate: Number(l.vat) }));
  const valid = !!supplierId && parsed.every((l) => (l.productId || l.description) && l.qty);
  const net = parsed.reduce((s, l) => s + (l.qty ?? 0) * l.unitPrice, 0);
  if (id && !existing.data) return <Page title="Sipariş" back="/siparisler"><Loaded q={existing}>{() => null}</Loaded></Page>;
  return (
    <Page title={id ? 'Siparişi düzenle' : 'Yeni sipariş'} sub={existing.data?.order.no} onBack={() => navigate(-1)} narrow>
      <div className="card form">
        <div className="cell"><Picker label="Tedarikçi" required options={(suppliers.data ?? []).filter((s) => s.active).map((s) => ({ id: s.id, label: s.title }))} value={supplierId} onChange={setSupplier} /></div>
        <div className="cell half field"><label htmlFor="bek">Ne zaman bekleniyor?</label><input id="bek" type="date" value={expected} onChange={(e) => setExpected(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="not">Not</label><input id="not" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>
      </div>
      <Card title="Kalemler">
        {lines.map((l) => (
          <div className="buy-line" key={l.key}>
            {l.productId ? <button type="button" className="picked" onClick={() => patch(l.key, { productId: null })}><span>{products.data?.find((p) => p.id === l.productId)?.label ?? 'Ürün'}</span><b>Değiştir</b></button>
              : <><Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={null} onChange={(v) => patch(l.key, { productId: v, vat: String(products.data?.find((x) => x.id === v)?.vatRate ?? l.vat) })} />
                <div className="field"><label htmlFor={`t${l.key}`}>ya da listede olmayan bir şey</label><input id={`t${l.key}`} value={l.text} maxLength={200} placeholder="Ne isteniyor?" onChange={(e) => patch(l.key, { text: e.target.value })} /></div></>}
            <div className="buy-values">
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat</label><input id={`p${l.key}`} inputMode="decimal" placeholder="KDV hariç" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <div className="field"><label htmlFor={`v${l.key}`}>KDV</label><Dropdown id={`v${l.key}`} label="KDV oranı" value={l.vat} onChange={(v) => patch(l.key, { vat: String(v) })} options={(rates.some((r) => r.value === l.vat) ? rates : [...rates, { value: l.vat, label: `%${l.vat}` }]).map((r) => ({ id: r.value, label: r.label }))} /></div>
              <button className="btn small quiet" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>Sil</button>
            </div>
          </div>
        ))}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, blank()])}>Kalem ekle</button></div>
      </Card>
      <Card><Facts items={[['Toplam (KDV hariç)', <b key="t">{money(net)}</b>]]} /></Card>
      <div className="dock"><button className="btn" onClick={() => navigate(-1)}>Vazgeç</button><button className="btn primary" disabled={!valid || send.isPending}
        onClick={() => send.mutate({ path: id ? `/purchase-orders/${id}` : '/purchase-orders', method: id ? 'PUT' : 'POST', body: { supplierId, expectedOn: expected || null, note: note || null, lines: parsed } }, { onSuccess: (d) => navigate(`/siparisler/${d.order.id}`, { replace: true }) })}>
        {send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}

export function OrderPage() {
  const { id } = useParams();
  const q = useGet<OrderDetail>(`/purchase-orders/${id}`);
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Sipariş" back="/siparisler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const o = d.order;
  const run = (path: string) => send.mutate({ path: `/purchase-orders/${o.id}/${path}` });
  const waiting = o.status === 'SENT' || o.status === 'PARTIAL';
  const left = d.lines.reduce((n, l) => n + Math.max(0, l.qty - l.receivedQty), 0);
  return (
    <Page title={o.no} sub={o.supplierTitle} back="/siparisler" action={<>
      <StatusBadge s={o.status} />
      {o.status === 'DRAFT' && <><Link className="btn small" to={`/siparisler/${o.id}/duzenle`}>Düzenle</Link><button className="btn small primary" disabled={send.isPending} onClick={() => run('send')}>Siparişi ver</button></>}
      {waiting && <Link className="btn small primary" to={`/alislar/yeni?siparis=${o.id}`}>Mal geldi, alış gir</Link>}
      {waiting && <ConfirmButton className="btn small" label="Kalanı beklemiyorum" confirm="Siparişi kapat" disabled={send.isPending} question={`Gelmeyen ${num(left)} birim artık beklenmeyecek ve sipariş tamamlanmış sayılacak.`} onConfirm={() => run('close')} />}
      {o.status === 'RECEIVED' && <button className="btn small" disabled={send.isPending} onClick={() => run('reopen')}>Yeniden aç</button>}
      <PrintButton doc={{ kind: 'Satınalma siparişi', party: 'Tedarikçi', no: o.no, date: o.orderDate, extra: o.expectedOn ? [['Beklenen teslim', day(o.expectedOn)]] : undefined, email: d.supplierEmail,
        customer: { title: o.supplierTitle, taxNo: d.supplierTaxNo, taxOffice: d.supplierTaxOffice, address: d.supplierAddress },
        lines: d.lines.map((l) => ({ description: l.description, qty: l.qty, unit: l.unit, unitPrice: l.unitPrice, vatRate: l.vatRate, net: Math.round(l.qty * l.unitPrice * 100) / 100 })), net: o.net, vat: d.vat, total: d.total, note: o.note }} /></>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Kalemler">
            <Table rows={d.lines} rowKey={(l) => l.id} empty="Kalem yok."
              columns={[{ head: 'Ne', cell: (l) => (l.productId ? <Link className="link-plain" to={`/stok/${l.productId}`}>{l.description}</Link> : l.description), text: (l) => l.description },
                { head: 'İstenen', num: true, cell: (l) => `${num(l.qty)} ${l.unit}`, text: (l) => l.qty }, { head: 'Gelen', num: true, cell: (l) => num(l.receivedQty), text: (l) => l.receivedQty },
                { head: 'Kalan', num: true, cell: (l) => (l.qty > l.receivedQty ? <b>{num(l.qty - l.receivedQty)}</b> : '–'), text: (l) => Math.max(0, l.qty - l.receivedQty) },
                { head: 'Birim fiyat', num: true, cell: (l) => money(l.unitPrice), text: (l) => l.unitPrice }, { head: 'Tutar', num: true, cell: (l) => money(l.qty * l.unitPrice), text: (l) => l.qty * l.unitPrice }]}
              phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} istendi, ${num(l.receivedQty)} geldi`, right: money(l.qty * l.unitPrice) })} />
          </Card>
          <Card title="Bilgiler">
            <Row to={`/tedarikciler/${o.supplierId}`} title={o.supplierTitle} sub="Tedarikçi kartını aç" right="›" />
            <Facts items={[['Sipariş tarihi', day(o.orderDate)], ['Beklenen', o.expectedOn && day(o.expectedOn)], ['Toplam (KDV hariç)', money(o.net)], ['KDV dahil', money(d.total)], ['Açan', o.createdBy], ['Not', o.note]]} />
          </Card>
          <Card title="Gelen alışlar" sub="Mal geldikçe alış faturası bu siparişten girilir; stoğa girişi ve tedarikçiye borcu alış yazar">
            {d.purchases.map((p) => <Row key={p.purchaseId} to={`/alislar/${p.purchaseId}`} faded={p.status === 'CANCELLED'} title={p.no} sub={`${day(p.docDate)}${p.status === 'CANCELLED' ? ', iptal edildi' : ''}`} right={money(p.total)} />)}
            {!d.purchases.length && <p className="muted">Bu siparişten henüz mal gelmedi.</p>}
          </Card>
          {o.status !== 'CANCELLED' && o.status !== 'RECEIVED' && !d.lines.some((l) => l.receivedQty > 0) && <div className="actions"><ConfirmButton className="btn danger" label="Siparişi iptal et" confirm="İptal et" disabled={send.isPending}
            question={`${o.no} iptal edilecek. Mal gelmiş siparişte iptal yerine "Kalanı beklemiyorum" kullanılır.`} onConfirm={() => run('cancel')} /></div>}
          {o.status === 'CANCELLED' && <div className="actions"><button className="btn" disabled={send.isPending} onClick={() => run('reopen')}>Taslağa geri al</button></div>}
        </div>
        <RecordSide entity="PORDER" id={o.id} />
      </div>
    </Page>
  );
}

/** Sipariş önerisi: uyarı sınırına inen ürünler, hedef stoğa tamamlayacak kadar; yoldaki ve taslaktaki miktar düşülür. Seçilenler tedarikçiye göre taslak siparişe döner. */
export function OrderSuggestions() {
  const navigate = useNavigate();
  const q = useGet<Suggestion[]>('/purchase-orders/suggestions');
  const suppliers = useGet<SupplierOption[]>('/suppliers').data ?? [];
  const [picked, setPicked] = useState<Record<number, { qty: string; supplierId: number | null }>>({});
  const send = useSend<Order[]>('Sipariş taslakları açıldı');
  useEffect(() => {
    if (q.data) setPicked(Object.fromEntries(q.data.filter((s) => s.suggested > 0).map((s) => [s.productId, { qty: edit(s.suggested), supplierId: s.supplierId }])));
  }, [q.data]);
  const lines = Object.entries(picked).map(([productId, v]) => ({ productId: Number(productId), qty: parseNumber(v.qty), supplierId: v.supplierId }));
  const ready = lines.length > 0 && lines.every((l) => l.qty && l.supplierId);
  return (
    <Page title="Sipariş önerisi" sub="Uyarı sınırına inen ürünler" back="/siparisler" narrow>
      <Loaded q={q}>{(rows) => <Card sub="İşaretli ürünler için tedarikçi başına bir sipariş taslağı açılır. Taslağı gözden geçirip siparişi siz verirsiniz.">
        {rows.map((s) => {
          const p = picked[s.productId];
          return (
            <div className="buy-line" key={s.productId}>
              <label className="check"><input type="checkbox" checked={!!p} onChange={(e) => setPicked((x) => { const y = { ...x }; if (e.target.checked) y[s.productId] = { qty: edit(s.suggested || 1), supplierId: s.supplierId }; else delete y[s.productId]; return y; })} />
                <span>{s.name}<small>Stokta {num(s.stockQty)} {s.unit}, sınır {num(s.minStock)}{s.coming > 0 ? `, yolda ${num(s.coming)}` : ''}{s.drafted > 0 ? `, taslakta ${num(s.drafted)}` : ''}</small></span></label>
              {p && <div className="buy-values">
                <div className="field"><label htmlFor={`oq${s.productId}`}>Sipariş miktarı</label><input id={`oq${s.productId}`} inputMode="decimal" value={p.qty} onChange={(e) => setPicked((x) => ({ ...x, [s.productId]: { ...p, qty: e.target.value } }))} /></div>
                <div className="field"><label htmlFor={`os${s.productId}`}>Tedarikçi</label><Dropdown id={`os${s.productId}`} label="Tedarikçi" value={p.supplierId} onChange={(v) => setPicked((x) => ({ ...x, [s.productId]: { ...p, supplierId: Number(v) } }))}
                  options={suppliers.filter((x) => x.active).map((x) => ({ id: x.id, label: x.title }))} /></div>
              </div>}
            </div>
          );
        })}
        {!rows.length && <p className="muted">Uyarı sınırına inen ürün yok.</p>}
      </Card>}</Loaded>
      <div className="dock"><button className="btn primary" disabled={!ready || send.isPending} onClick={() => send.mutate({ path: '/purchase-orders/suggestions', body: { lines } }, { onSuccess: (r) => navigate(r.length === 1 ? `/siparisler/${r[0].id}` : '/siparisler?f=taslak', { replace: true }) })}>
        {send.isPending ? 'Açılıyor…' : `${lines.length} ürün için sipariş taslağı aç`}</button></div>
    </Page>
  );
}

/** Ürün sayfasındaki "Tedarik" kutusu: her zamanki tedarikçi, son alış fiyatı, yoldaki sipariş. Yalnızca Satınalma açıkken ve yetkisi olana görünür. */
export function SupplyCard({ productId, canWrite }: { productId: number; canWrite: boolean }) {
  const q = useGet<{ supplierId: number | null; supplierTitle: string | null; lastPrice: number | null; coming: number; drafted: number }>(`/purchase-orders/product/${productId}`);
  const suppliers = useGet<SupplierOption[]>('/suppliers', canWrite).data ?? [];
  const send = useSend('Kaydedildi');
  const s = q.data;
  if (!s) return null;
  return (
    <Card title="Tedarik" sub="Sipariş önerisi bu tedarikçiye göre hazırlanır">
      {canWrite ? <div className="field pad"><label htmlFor="tedarik">Her zamanki tedarikçi</label><Dropdown id="tedarik" label="Tedarikçi" value={s.supplierId ?? ''} onChange={(v) => send.mutate({ path: `/purchase-orders/product/${productId}`, method: 'PUT', body: { supplierId: v === '' ? null : Number(v) } })}
        options={[{ id: '', label: 'Son alınan tedarikçi' }, ...suppliers.filter((x) => x.active).map((x) => ({ id: x.id, label: x.title }))]} /></div> : null}
      <Facts items={[['Tedarikçi', s.supplierTitle], ['Son alış fiyatı', s.lastPrice != null && money(s.lastPrice)], ['Yolda', s.coming > 0 && num(s.coming)], ['Sipariş taslağında', s.drafted > 0 && num(s.drafted)]]} />
      {canWrite && <div className="actions"><Link className="btn" to={`/siparisler/yeni?urun=${productId}${s.supplierId ? `&tedarikci=${s.supplierId}` : ''}`}>Sipariş ver</Link></div>}
    </Card>
  );
}
