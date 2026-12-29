import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, type Definition, type Option, type ProductOption, useGet, useMay, useSend } from '../api';
import { PrintButton } from '../doc';
import { editNumber, fold, moment, money, num, parseNumber, today } from '../format';
import { ScanButton } from '../scan';
import { toast } from '../toast';
import { Card, Chips, ConfirmButton, Loaded, Page, Picker, Row, Stat, Table } from '../ui';
import { addPending, dropPending, flush, keep, kept, newKey, unreachable, usePending } from './posOffline';
import { type PriceItem, listPrice } from './PriceLists';

interface CartLine { productId: number; name: string; unit: string; qty: string; price: string; vat: number }
interface Done { saleId: number; saleNo: string; invoiceId: number | null; invoiceNo: string | null; amount: number; customerTitle: string; method: string; /** Bağlantı yoktu: satış bu cihazda bekliyor. */ waiting?: boolean }
interface DayRow { id: number; soldAt: string; saleId: number; saleNo: string; saleStatus: string; invoiceId: number | null; invoiceNo: string | null; customerTitle: string; method: string; amount: number; soldBy: string }
/** Kasa sayımı: açılıştaki nakit, o ana kadarki nakit satış ve beklenen; kapanınca sayılan ve fark. */
interface Session { id: number; openedAt: string; openedBy: string; openingCash: number; cashSales: number; expectedCash: number; closedAt: string | null; countedCash: number | null; difference: number | null; note: string | null; sales: number }
interface Day { date: string; rows: DayRow[]; totals: { method: string; count: number; amount: number }[]; total: number; count: number; sessions: Session[] }

const round = (n: number) => Math.round(n * 100) / 100;

/** Sunucudan okunan liste bu cihazda da saklanır; bağlantı yokken saklanan döner. */
function useStored<T>(name: string, path: string) {
  const q = useGet<T>(path);
  useEffect(() => { if (q.data) keep(name, q.data); }, [q.data, name]);
  return q.data ?? kept<T>(name);
}

/**
 * Satış noktası: ürün aranır ya da barkodu (stok kodu) okutulur, sepete girer, ödeme yöntemi seçilir, tek tuşla satış ve tahsilat yazılır.
 * Fatura istenirse fatura kesilir ve KDV eklenir; istenmezse cari satış olur, KDV yazılmaz.
 */
export function Pos() {
  // Listeler her başarılı açılışta bu cihazda saklanır; bağlantı yokken oradan okunur
  const products = useStored<ProductOption[]>('urun', '/lookup/products') ?? [];
  const customers = useStored<Option[]>('musteri', '/lookup/customers') ?? [];
  const defs = useStored<Definition[]>('tanim', '/lookup/definitions') ?? [];
  const methods = { active: defs.filter((d) => d.kind === 'PAYMENT_METHOD' && d.active) };
  const walkin = useStored<{ id: number | null; title: string }>('perakende', '/pos/walkin');
  const client = useQueryClient();
  const pending = usePending();
  const [busy, setBusy] = useState(false);
  const [online, setOnline] = useState(navigator.onLine);
  // Bekleyen satışlar: sayfa açılınca, bağlantı gelince ve yarım dakikada bir gönderilmeye çalışılır
  useEffect(() => {
    const go = () => { void flush().then((n) => { if (n) { toast(`${n} bekleyen satış gönderildi`); setOnline(true); void client.invalidateQueries(); } }); };
    const up = () => { setOnline(true); go(); };
    const down = () => setOnline(false);
    go();
    const t = setInterval(go, 30_000);
    window.addEventListener('online', up);
    window.addEventListener('offline', down);
    return () => { clearInterval(t); window.removeEventListener('online', up); window.removeEventListener('offline', down); };
  }, [client]);
  const [text, setText] = useState('');
  const [cart, setCart] = useState<CartLine[]>([]);
  const [customerId, setCustomer] = useState<number | null>(null);
  const [method, setMethod] = useState('');
  const [invoice, setInvoice] = useState(false);
  // Parçalı ödeme: yöntem başına yazılan tutar; kapalıyken tamamı seçili yöntemle alınır
  const [split, setSplit] = useState(false);
  const [parts, setParts] = useState<Record<string, string>>({});
  const mayInvoice = useMay('satis.fatura');
  const [done, setDone] = useState<(Done & { lines: CartLine[]; invoice: boolean }) | null>(null);
  const box = useRef<HTMLInputElement>(null);
  const prices = useGet<{ listName: string | null; items: PriceItem[] }>(`/price-lists/prices?customerId=${customerId}`, !!customerId).data;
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
  const paid = round(Object.values(parts).reduce((n, v) => n + (parseNumber(v) ?? 0), 0));
  const left = round(total - paid);
  const payments = Object.entries(parts).map(([m, v]) => ({ methodId: Number(m), amount: parseNumber(v) ?? 0 })).filter((x) => x.amount > 0);
  const valid = cart.length > 0 && lines.every((l) => l.q > 0) && (split ? payments.length > 0 && left === 0 : !!methodId);
  const clear = () => { setCart([]); setCustomer(null); setInvoice(false); setSplit(false); setParts({}); };
  const sell = async () => {
    const key = newKey();
    const body = { customerId, methodId: split ? null : Number(methodId), payments: split ? payments : null, invoice, lines: lines.map((l) => ({ productId: l.productId, qty: l.q, unitPrice: l.p, vatRate: l.vat })) };
    const customerTitle = customers.find((c) => c.id === customerId)?.label ?? walkin?.title ?? 'Perakende müşteri';
    const methodName = split ? payments.map((x) => methods.active.find((m) => m.id === x.methodId)?.name).join(' + ') : methods.active.find((m) => String(m.id) === methodId)?.name ?? '';
    setBusy(true);
    try {
      const d = await api<Done>('/pos/sales', 'POST', { ...body, clientKey: key });
      setDone({ ...d, lines: cart, invoice });
      clear();
      setOnline(true);
      void client.invalidateQueries();
    } catch (e) {
      // Bağlantı yok: satış cihazda bekler, bağlantı gelince gönderilir. Fatura numarasını sunucu verdiği için bekleyen satış fatura kesmez
      if (!unreachable(e)) toast((e as Error).message, true);
      else if (invoice) toast('Bağlantı yokken fatura kesilemez. "Fatura kes" kutusunu kaldırıp satışı tamamlayın; faturayı bağlantı gelince satışın sayfasından kesersiniz.', true);
      else {
        addPending({ key, at: new Date().toISOString(), body, total, customer: customerTitle, method: methodName, lines: lines.map((l) => ({ name: l.name, unit: l.unit, qty: l.q, price: l.p })) });
        setDone({ saleId: 0, saleNo: 'Bekleyen satış', invoiceId: null, invoiceNo: null, amount: total, customerTitle, method: methodName, waiting: true, lines: cart, invoice: false });
        clear();
        setOnline(false);
      }
    }
    setBusy(false);
  };
  if (done) return (
    <Page title="Satış noktası">
      <div className="stack" style={{ maxWidth: 560 }}>
        <Card title="Satış tamamlandı" sub={`${done.customerTitle}, ${done.method}`}>
          {done.waiting && <p className="pos-offline">Bağlantı yok. Satış bu cihazda bekliyor; bağlantı gelince kendiliğinden gönderilecek. O zamana kadar bu tarayıcının verilerini silmeyin.</p>}
          <div className="stats"><Stat label="Tahsil edilen" value={money(done.amount)} hint={done.waiting ? 'Gönderilmeyi bekliyor' : done.invoiceNo ? `Fatura ${done.invoiceNo}` : `${done.saleNo}, cari satış`} /></div>
          {done.lines.map((l) => <Row key={l.productId} title={l.name} sub={`${l.qty} ${l.unit} × ${money(parseNumber(l.price) ?? 0)}`} right={money(round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)))} />)}
          <div className="actions">
            <button className="btn primary" autoFocus onClick={() => { setDone(null); setTimeout(() => box.current?.focus(), 0); }}>Yeni satış</button>
            <PrintButton className="btn" label="Fiş yazdır" doc={{ kind: done.invoiceNo ? 'Fatura' : 'Satış fişi', no: done.invoiceNo ?? done.saleNo, date: today(), noVat: !done.invoice, customer: { title: done.customerTitle },
              extra: [['Ödeme', done.method]], lines: done.lines.map((l) => ({ description: l.name, qty: parseNumber(l.qty) ?? 0, unit: l.unit, unitPrice: parseNumber(l.price) ?? 0, vatRate: l.vat, net: round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)) })),
              net: round(done.lines.reduce((n, l) => n + round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)), 0)), vat: round(done.amount - done.lines.reduce((n, l) => n + round((parseNumber(l.qty) ?? 0) * (parseNumber(l.price) ?? 0)), 0)), total: done.amount }} />
            {!done.waiting && <Link className="btn quiet" to={done.invoiceId ? `/faturalar/${done.invoiceId}` : `/satislar/${done.saleId}`}>{done.invoiceId ? 'Faturayı aç' : 'Satışı aç'}</Link>}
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
            <div className="actions"><ScanButton keep label="Kamerayla okut" onCode={(c) => { const p = products.find((x) => fold(x.label.split(' · ')[0]) === fold(c)); if (p) add(p); else setText(c); }} /></div>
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
            {!split && <div className="pad"><Chips value={methodId} onChange={setMethod} options={methods.active.map((m): [string, string] => [String(m.id), m.name])} /></div>}
            {split && <div className="pad" style={{ display: 'grid', gap: 8 }}>
              {methods.active.map((m) => <div key={m.id} className="field" style={{ display: 'flex', alignItems: 'center', gap: 10 }}><label htmlFor={`pm${m.id}`} style={{ flex: 1, margin: 0 }}>{m.name}</label>
                <input id={`pm${m.id}`} inputMode="decimal" style={{ width: 130 }} placeholder="0,00" value={parts[m.id] ?? ''} onChange={(e) => setParts({ ...parts, [m.id]: e.target.value })}
                  onFocus={() => { if (!parts[m.id] && left > 0) setParts({ ...parts, [m.id]: editNumber(left) }); }} /></div>)}
              <small className={left === 0 ? 'muted' : 'neg'}>{left === 0 ? 'Tutar tamam' : left > 0 ? `Kalan ${money(left)}` : `${money(-left)} fazla yazıldı`}</small>
            </div>}
            <div className="pad"><button type="button" className="link-btn link-plain" onClick={() => { setSplit(!split); setParts({}); }}>{split ? 'Tek yöntemle öde' : 'Parçalı ödeme (birden çok yöntem)'}</button></div>
            <div className="actions"><button className="btn primary" style={{ flex: 1, minHeight: 52, fontSize: '1.1rem' }} disabled={!valid || busy} onClick={() => void sell()}>{busy ? 'Kaydediliyor…' : `Satışı tamamla, ${money(total)}`}</button></div>
          </Card>
          {(pending.length > 0 || !online) && <Card title={pending.length ? `Gönderilmeyi bekleyen ${pending.length} satış` : 'Bağlantı yok'} sub={online ? 'Bağlantı gelince kendiliğinden gönderilir' : 'Bağlantı yok: satış yapmaya devam edebilirsiniz, satışlar bu cihazda bekler'}
            action={pending.length > 0 && <button data-view className="btn small" onClick={() => void flush().then((n) => { toast(n ? `${n} satış gönderildi` : 'Gönderilemedi; bağlantı gelince yeniden denenecek', !n); if (n) setOnline(true); void client.invalidateQueries(); })}>Şimdi gönder</button>}>
            {pending.map((p) => <Row key={p.key} title={`${money(p.total)}, ${p.customer}`} sub={<>{moment(p.at)}, {p.method}, {p.lines.map((l) => `${num(l.qty)} ${l.name}`).join(', ')}{p.error && <b className="neg"> Gönderilemedi: {p.error}</b>}</>}
              right={p.error && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${money(p.total)} tutarındaki bekleyen satış bu cihazdan silinecek ve hiçbir yere yazılmayacak. Satışı elle girdiyseniz silin.`} onConfirm={() => dropPending(p.key)} />} />)}
          </Card>}
          {online && <CashBox />}
        </div>
      </div>
    </Page>
  );
}

/**
 * Kasa sayımı: kasiyer güne başlarken kasadaki nakdi yazar, kapatırken sayar; program beklenenle sayılanın farkını tutar.
 * Zorunlu değildir: kasa açılmadan da satış yapılır. Fark kasa hesabına kendiliğinden işlenmez, yalnızca kaydedilir.
 */
function CashBox() {
  const q = useGet<Session | null>('/pos/session');
  const send = useSend<Session>();
  const [amount, setAmount] = useState('');
  const [note, setNote] = useState('');
  const [closing, setClosing] = useState(false);
  const [last, setLast] = useState<Session | null>(null);
  const s = q.data;
  const value = parseNumber(amount);
  if (q.isPending) return null;
  if (!s) return (
    <Card title="Kasa sayımı" sub={last ? undefined : 'İsteğe bağlı: güne başlarken kasadaki nakdi yazın, kapatırken sayın'}>
      {last && <p className="pad muted">Kasa kapatıldı. Beklenen {money(last.expectedCash)}, sayılan {money(last.countedCash ?? 0)}{(last.difference ?? 0) !== 0 ? <>, <b className="neg">{(last.difference ?? 0) < 0 ? `${money(-(last.difference ?? 0))} eksik` : `${money(last.difference ?? 0)} fazla`}</b></> : ', fark yok'}.</p>}
      <div className="field pad"><label htmlFor="kasa-acilis">Kasadaki nakit (₺)</label><input id="kasa-acilis" inputMode="decimal" placeholder="0,00" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      <div className="actions"><button className="btn" disabled={send.isPending} onClick={() => send.mutate({ path: '/pos/session/open', body: { openingCash: value ?? 0 } }, { onSuccess: () => { setAmount(''); setLast(null); } })}>Kasayı aç</button></div>
    </Card>
  );
  return (
    <Card title="Kasa açık" sub={`${moment(s.openedAt)} açıldı, ${s.sales} satış`}>
      <div className="stats"><Stat label="Açılış" value={money(s.openingCash)} /><Stat label="Nakit satış" value={money(s.cashSales)} /><Stat label="Kasada olması gereken" value={money(s.expectedCash)} /></div>
      {!closing && <div className="actions"><button className="btn" onClick={() => setClosing(true)}>Kasayı say ve kapat</button></div>}
      {closing && <>
        <div className="field pad"><label htmlFor="kasa-sayim">Sayılan nakit (₺)</label><input id="kasa-sayim" autoFocus inputMode="decimal" placeholder="0,00" value={amount} onChange={(e) => setAmount(e.target.value)} />
          {value != null && <small className={round(value - s.expectedCash) === 0 ? 'muted' : 'neg'}>{round(value - s.expectedCash) === 0 ? 'Fark yok' : value < s.expectedCash ? `${money(round(s.expectedCash - value))} eksik` : `${money(round(value - s.expectedCash))} fazla`}</small>}</div>
        <div className="field pad"><label htmlFor="kasa-not">Not</label><input id="kasa-not" maxLength={500} value={note} placeholder="Fark varsa nedeni" onChange={(e) => setNote(e.target.value)} /></div>
        <div className="actions"><button className="btn quiet" onClick={() => { setClosing(false); setAmount(''); }}>Vazgeç</button>
          <button className="btn primary" disabled={value == null || send.isPending} onClick={() => send.mutate({ path: '/pos/session/close', body: { countedCash: value, note } }, { onSuccess: (r) => { setLast(r); setClosing(false); setAmount(''); setNote(''); } })}>Kasayı kapat</button></div>
      </>}
    </Card>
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
        {d.sessions.length > 0 && <Card title="Kasa sayımları" sub="Beklenen: açılış ve nakit satışların toplamı">
          {d.sessions.map((x) => <Row key={x.id} title={`${x.openedBy}, ${moment(x.openedAt)}${x.closedAt ? ` - ${moment(x.closedAt)}` : ''}`}
            sub={[`açılış ${money(x.openingCash)}`, `nakit satış ${money(x.cashSales)}`, `beklenen ${money(x.expectedCash)}`, x.closedAt ? `sayılan ${money(x.countedCash ?? 0)}` : null, x.note].filter(Boolean).join(' · ')}
            right={!x.closedAt ? <span className="badge">Açık</span> : (x.difference ?? 0) === 0 ? <span className="badge green">Fark yok</span> : <span className="badge red">{(x.difference ?? 0) < 0 ? `${money(-(x.difference ?? 0))} eksik` : `${money(x.difference ?? 0)} fazla`}</span>} />)}
        </Card>}
        <Table rows={d.rows} rowKey={(r) => r.id} to={(r) => (r.invoiceId ? `/faturalar/${r.invoiceId}` : `/satislar/${r.saleId}`)} csv={`gun-sonu-${date}`} empty="Bu gün satış noktasından satış yapılmadı." faded={(r) => r.saleStatus === 'CANCELLED'}
          columns={[{ head: 'Saat', cell: (r) => moment(r.soldAt), text: (r) => r.soldAt, sort: (r) => r.soldAt }, { head: 'Belge', cell: (r) => <>{r.invoiceNo ?? r.saleNo}{r.saleStatus === 'CANCELLED' && <small>iptal edildi</small>}</>, text: (r) => r.invoiceNo ?? r.saleNo },
            { head: 'Müşteri', cell: (r) => r.customerTitle, text: (r) => r.customerTitle, sort: (r) => r.customerTitle }, { head: 'Ödeme', cell: (r) => r.method, text: (r) => r.method, sort: (r) => r.method },
            { head: 'Satan', cell: (r) => r.soldBy, text: (r) => r.soldBy, sort: (r) => r.soldBy }, { head: 'Tutar', num: true, cell: (r) => money(r.amount), text: (r) => r.amount, sort: (r) => r.amount }]}
          phone={(r) => ({ title: r.customerTitle, sub: `${moment(r.soldAt)}, ${r.invoiceNo ?? r.saleNo}, ${r.method}`, right: money(r.amount) })} /></>}</Loaded>
    </Page>
  );
}
