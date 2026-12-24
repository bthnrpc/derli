import { useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { type Option, type ProductOption, useDefs, useGet, useMay, useSend } from '../api';
import { PrintButton } from '../doc';
import { editNumber, fold, moment, money, num, parseNumber, today } from '../format';
import { Card, Chips, Loaded, Page, Picker, Row, Stat, Table } from '../ui';
import { type PriceItem, listPrice } from './PriceLists';

interface CartLine { productId: number; name: string; unit: string; qty: string; price: string; vat: number }
interface Done { saleId: number; saleNo: string; invoiceId: number | null; invoiceNo: string | null; amount: number; customerTitle: string; method: string }
interface DayRow { id: number; soldAt: string; saleId: number; saleNo: string; saleStatus: string; invoiceId: number | null; invoiceNo: string | null; customerTitle: string; method: string; amount: number; soldBy: string }
interface Day { date: string; rows: DayRow[]; totals: { method: string; count: number; amount: number }[]; total: number; count: number }

const round = (n: number) => Math.round(n * 100) / 100;

/**
 * Satış noktası: ürün aranır ya da barkodu (stok kodu) okutulur, sepete girer, ödeme yöntemi seçilir, tek tuşla satış ve tahsilat yazılır.
 * Fatura istenirse fatura kesilir ve KDV eklenir; istenmezse cari satış olur, KDV yazılmaz.
 */
export function Pos() {
  const products = useGet<ProductOption[]>('/lookup/products').data ?? [];
  const customers = useGet<Option[]>('/lookup/customers').data ?? [];
  const methods = useDefs('PAYMENT_METHOD');
  const walkin = useGet<{ id: number | null; title: string }>('/pos/walkin').data;
  const [text, setText] = useState('');
  const [cart, setCart] = useState<CartLine[]>([]);
  const [customerId, setCustomer] = useState<number | null>(null);
  const [method, setMethod] = useState('');
  const [invoice, setInvoice] = useState(false);
  const mayInvoice = useMay('satis.fatura');
  const [done, setDone] = useState<(Done & { lines: CartLine[]; invoice: boolean }) | null>(null);
  const box = useRef<HTMLInputElement>(null);
  const prices = useGet<{ listName: string | null; items: PriceItem[] }>(`/price-lists/prices?customerId=${customerId}`, !!customerId).data;
  const send = useSend<Done>();
  const priceOf = (p: ProductOption, qty: number) => listPrice(prices?.items ?? [], p, qty) ?? p.salePrice;
  const add = (p: ProductOption) => {
    setCart((c) => (c.some((l) => l.productId === p.id) ? c.map((l) => (l.productId === p.id ? { ...l, qty: editNumber((parseNumber(l.qty) ?? 0) + 1) } : l))
      : [...c, { productId: p.id, name: p.label, unit: p.unit, qty: '1', price: editNumber(priceOf(p, 1)), vat: p.vatRate }]));
    setText('');
    box.current?.focus();
  };
  const needle = fold(text.trim());
  // Stok kodu "KOD · Ad" etiketinin başındadır: barkod okuyucu kodu yazıp Enter'a basınca tam eşleşen ürün sepete girer
  const exact = needle ? products.find((p) => fold(p.label.split(' · ')[0]) === needle) : undefined;
  const found = needle ? products.filter((p) => fold(p.label).includes(needle)).slice(0, 24) : [];
  const patch = (id: number, p: Partial<CartLine>) => setCart((c) => c.map((l) => (l.productId === id ? { ...l, ...p } : l)));
  const lines = cart.map((l) => ({ ...l, q: parseNumber(l.qty) ?? 0, p: parseNumber(l.price) ?? 0 }));
  const net = round(lines.reduce((n, l) => n + round(l.q * l.p), 0));
  const vat = invoice ? round(lines.reduce((n, l) => n + (round(l.q * l.p) * l.vat) / 100, 0)) : 0;
  const total = round(net + vat);
  const methodId = method || String(methods.active[0]?.id ?? '');
  const valid = cart.length > 0 && lines.every((l) => l.q > 0) && !!methodId;
  const sell = () => send.mutate({ path: '/pos/sales', body: { customerId, methodId: Number(methodId), invoice, lines: lines.map((l) => ({ productId: l.productId, qty: l.q, unitPrice: l.p, vatRate: l.vat })) } },
    { onSuccess: (d) => { setDone({ ...d, lines: cart, invoice }); setCart([]); setCustomer(null); setInvoice(false); } });
  if (done) return (
    <Page title="Satış noktası">
      <div className="stack" style={{ maxWidth: 560 }}>
        <Card title="Satış tamamlandı" sub={`${done.customerTitle}, ${done.method}`}>
          <div className="stats"><Stat label="Tahsil edilen" value={money(done.amount)} hint={done.invoiceNo ? `Fatura ${done.invoiceNo}` : `${done.saleNo}, cari satış`} /></div>
          {done.lines.map((l) => <Row key={l.productId} title={l.name} sub={`${l.qty} ${l.unit} × ${money(parseNumber(l.price) ?? 0)}`} right={money(round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)))} />)}
          <div className="actions">
            <button className="btn primary" autoFocus onClick={() => { setDone(null); setTimeout(() => box.current?.focus(), 0); }}>Yeni satış</button>
            <PrintButton className="btn" label="Fiş yazdır" doc={{ kind: done.invoiceNo ? 'Fatura' : 'Satış fişi', no: done.invoiceNo ?? done.saleNo, date: today(), noVat: !done.invoice, customer: { title: done.customerTitle },
              extra: [['Ödeme', done.method]], lines: done.lines.map((l) => ({ description: l.name, qty: parseNumber(l.qty) ?? 0, unit: l.unit, unitPrice: parseNumber(l.price) ?? 0, vatRate: l.vat, net: round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)) })),
              net: round(done.lines.reduce((n, l) => n + round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)), 0)), vat: round(done.amount - done.lines.reduce((n, l) => n + round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)), 0)), total: done.amount }} />
            <Link className="btn quiet" to={done.invoiceId ? `/faturalar/${done.invoiceId}` : `/satislar/${done.saleId}`}>{done.invoiceId ? 'Faturayı aç' : 'Satışı aç'}</Link>
          </div>
        </Card>
      </div>
    </Page>
  );
  return (
    <Page title="Satış noktası">
      <div className="grid main">
        <div className="stack">
          <Card title="Ürün" sub="Adını yazın ya da barkodunu (stok kodunu) okutun">
            <div className="field pad"><input ref={box} autoFocus aria-label="Ürün ara" value={text} placeholder="Ürün adı ya da stok kodu" onChange={(e) => setText(e.target.value)}
              onKeyDown={(e) => { if (e.key === 'Enter') { const p = exact ?? (found.length === 1 ? found[0] : undefined); if (p) add(p); } }} /></div>
            {found.map((p) => <Row key={p.id} onClick={() => add(p)} title={p.label} sub={p.tracked ? `Stokta ${num(p.stockQty)} ${p.unit}` : 'Hizmet'} right={money(priceOf(p, 1))} />)}
            {needle && !found.length && <p className="muted">Bu adla ürün yok.</p>}
          </Card>
          <Card title="Sepet" action={cart.length > 0 && <button className="btn small quiet" onClick={() => setCart([])}>Sepeti boşalt</button>}>
            {cart.map((l) => (
              <div key={l.productId} className="pad" style={{ display: 'flex', gap: 10, alignItems: 'end', flexWrap: 'wrap', borderTop: '1px solid var(--line)', padding: '10px 14px' }}>
                <div style={{ flex: '1 1 220px', alignSelf: 'center' }}><b>{l.name}</b><br /><small className="muted">{money(round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)))}</small></div>
                <div className="field" style={{ width: 90 }}><label htmlFor={`pq${l.productId}`}>Adet</label><input id={`pq${l.productId}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.productId, { qty: e.target.value })} /></div>
                <div className="field" style={{ width: 120 }}><label htmlFor={`pp${l.productId}`}>Fiyat (₺)</label><input id={`pp${l.productId}`} inputMode="decimal" value={l.price} onChange={(e) => patch(l.productId, { price: e.target.value })} /></div>
                <button className="btn small quiet" aria-label={`${l.name} sepetten çıkar`} onClick={() => setCart((c) => c.filter((x) => x.productId !== l.productId))}>Çıkar</button>
              </div>))}
            {!cart.length && <p className="muted">Sepet boş. Soldaki kutudan ürün ekleyin.</p>}
          </Card>
        </div>
        <div className="stack">
          <Card title="Ödeme">
            <div className="stats"><Stat label={invoice ? 'Toplam (KDV dahil)' : 'Toplam'} value={money(total)} hint={invoice ? `${money(net)} + ${money(vat)} KDV` : `${cart.length} kalem, KDV yok`} /></div>
            <div className="pad"><Picker label="Müşteri" options={customers.map((c) => ({ id: c.id, label: c.label }))} value={customerId} onChange={setCustomer} hint={customerId ? (prices?.listName ? `${prices.listName} fiyatları yeni eklenen ürünlere uygulanır` : undefined) : `Seçilmezse "${walkin?.title ?? 'Perakende müşteri'}" kartına yazılır`} /></div>
            {mayInvoice && <label className="check pad"><input type="checkbox" checked={invoice} onChange={(e) => setInvoice(e.target.checked)} /><span>Fatura kes<small>Fatura kesilir ve KDV eklenir. Kapalıyken cari satış olur, KDV yazılmaz.</small></span></label>}
            <div className="pad"><Chips value={methodId} onChange={setMethod} options={methods.active.map((m): [string, string] => [String(m.id), m.name])} /></div>
            <div className="actions"><button className="btn primary" style={{ flex: 1, minHeight: 52, fontSize: '1.1rem' }} disabled={!valid || send.isPending} onClick={sell}>{send.isPending ? 'Kaydediliyor…' : `Satışı tamamla, ${money(total)}`}</button></div>
          </Card>
        </div>
      </div>
    </Page>
  );
}

/** Gün sonu: o günün satış noktası satışları ve ödeme yöntemine göre toplamları. */
export function PosDay() {
  const [date, setDate] = useState(today());
  const q = useGet<Day>(`/pos/day?date=${date}`);
  return (
    <Page title="Gün sonu" back="/satis-noktasi" action={<input type="date" aria-label="Gün" className="small" max={today()} value={date} onChange={(e) => e.target.value && setDate(e.target.value)} />}
      totals={[['Satış', num(q.data?.count ?? 0)], ['Toplam', money(q.data?.total ?? 0)]]}>
      <Loaded q={q}>{(d) => <>
        <div className="stats">{d.totals.map((t) => <Stat key={t.method} label={t.method} value={money(t.amount)} hint={`${t.count} satış`} />)}{!d.totals.length && <Stat label="Satış" value={money(0)} hint="Bu gün satış yok" />}</div>
        <Table rows={d.rows} rowKey={(r) => r.id} to={(r) => (r.invoiceId ? `/faturalar/${r.invoiceId}` : `/satislar/${r.saleId}`)} csv={`gun-sonu-${date}`} empty="Bu gün satış noktasından satış yapılmadı." faded={(r) => r.saleStatus === 'CANCELLED'}
          columns={[{ head: 'Saat', cell: (r) => moment(r.soldAt), text: (r) => r.soldAt, sort: (r) => r.soldAt }, { head: 'Belge', cell: (r) => <>{r.invoiceNo ?? r.saleNo}{r.saleStatus === 'CANCELLED' && <small>iptal edildi</small>}</>, text: (r) => r.invoiceNo ?? r.saleNo },
            { head: 'Müşteri', cell: (r) => r.customerTitle, text: (r) => r.customerTitle, sort: (r) => r.customerTitle }, { head: 'Ödeme', cell: (r) => r.method, text: (r) => r.method, sort: (r) => r.method },
            { head: 'Satan', cell: (r) => r.soldBy, text: (r) => r.soldBy, sort: (r) => r.soldBy }, { head: 'Tutar', num: true, cell: (r) => money(r.amount), text: (r) => r.amount, sort: (r) => r.amount }]}
          phone={(r) => ({ title: r.customerTitle, sub: `${moment(r.soldAt)}, ${r.invoiceNo ?? r.saleNo}, ${r.method}`, right: money(r.amount) })} /></>}</Loaded>
    </Page>
  );
}
