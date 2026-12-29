import { useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { day, editNumber, fold, money, num, parseNumber, today } from '../format';
import { ScanButton } from '../scan';
import { Dropdown } from '../select';
import { toast } from '../toast';
import { Card, Loaded, Page, Row, Stat, Table } from '../ui';

interface Inbound { id: number; no: string; supplierTitle: string; expectedOn: string | null; lines: number; leftQty: number; late: boolean }
interface Outbound { id: number; no: string; customerTitle: string; orderDate: string; lines: number; leftQty: number; ready: boolean }
interface Board { inbound: Inbound[]; outbound: Outbound[]; low: number; idle: number; movesIn: number; movesOut: number; purchasing: boolean; shipping: boolean }
interface ReceiveLine { lineId: number; productId: number | null; sku: string | null; name: string; unit: string; qty: number; received: number; left: number; shelf: string | null }
interface Receiving { orderId: number; no: string; supplierTitle: string; status: string; lines: ReceiveLine[] }
interface PickPart { saleId: number; saleNo: string; customerTitle: string; lineId: number; qty: number }
interface PickLine { productId: number; sku: string; name: string; unit: string; shelf: string | null; qty: number; stock: number; parts: PickPart[] }
interface Idle { id: number; sku: string; name: string; unit: string; stockQty: number; value: number | null; lastOut: string | null; days: number | null }

/** Depo işleri: depocunun güne bakacağı ekran. Gelecek mal, gidecek mal, azalan ve yerinde sayan stok. */
export function WarehouseBoard() {
  const q = useGet<Board>('/warehouse/board', true, 60_000);
  const [picked, setPicked] = useState<number[]>([]);
  const navigate = useNavigate();
  const toggle = (id: number) => setPicked((p) => (p.includes(id) ? p.filter((x) => x !== id) : [...p, id]));
  return (
    <Page title="Depo işleri">
      <Loaded q={q}>{(b) => <div className="stack">
        <div className="stats">
          {b.purchasing && <Stat label="Bekleyen mal kabulü" value={num(b.inbound.length)} hint={b.inbound.some((x) => x.late) ? `${b.inbound.filter((x) => x.late).length} sipariş gecikti` : 'Verilmiş siparişler'} alert={b.inbound.some((x) => x.late)} />}
          {b.shipping && <Stat label="Sevk bekleyen satış" value={num(b.outbound.length)} hint={b.outbound.some((x) => !x.ready) ? `${b.outbound.filter((x) => !x.ready).length} satışın malı eksik` : 'Malı hazır'} />}
          <Stat label="Azalan ürün" value={num(b.low)} to="/stok" alert={b.low > 0} hint="Uyarı sınırına inenler" />
          <Stat label="Hareketsiz stok" value={num(b.idle)} to="/depo/hareketsiz" hint="90 gündür çıkışı yok" />
          <Stat label="Bugün" value={`${num(b.movesIn)} giriş, ${num(b.movesOut)} çıkış`} />
        </div>
        <div className="grid two">
          {b.purchasing && <Card title="Bekleyen mal kabulü" sub="Siparişe dokunun, gelen malı barkodla sayın; stoğa girişi buradan açılan alış faturası yazar">
            {b.inbound.map((x) => <Row key={x.id} to={`/depo/kabul/${x.id}`} title={`${x.supplierTitle}`} sub={[x.no, `${x.lines} kalem, ${num(x.leftQty)} adet bekleniyor`, x.expectedOn ? `beklenen ${day(x.expectedOn)}` : null].filter(Boolean).join(', ')}
              right={x.late ? <span className="badge red">Gecikti</span> : '›'} />)}
            {!b.inbound.length && <p className="muted">Beklenen sipariş yok.</p>}
          </Card>}
          {b.shipping && <Card title="Sevk bekleyen satışlar" sub="Birlikte toplanacakları işaretleyin" action={picked.length > 0 && <button data-view className="btn small primary" onClick={() => navigate(`/depo/toplama?ids=${picked.join(',')}`)}>{picked.length} satışı topla</button>}>
            {b.outbound.map((x) => (
              <label key={x.id} className="wh-pick">
                <input type="checkbox" checked={picked.includes(x.id)} onChange={() => toggle(x.id)} />
                <span className="row-main"><span className="row-title">{x.customerTitle}</span><span className="row-sub">{x.no}, {day(x.orderDate)}, {x.lines} kalem, {num(x.leftQty)} adet</span></span>
                {!x.ready && <span className="badge red">Mal eksik</span>}
                <Link className="link-plain" to={`/satislar/${x.id}`} onClick={(e) => e.stopPropagation()}>Aç</Link>
              </label>))}
            {!b.outbound.length && <p className="muted">Sevk bekleyen satış yok.</p>}
          </Card>}
        </div>
        {!b.purchasing && !b.shipping && <p className="who-note">Mal kabulü Satınalma uygulamasındaki siparişlerden, sevk ise "Sevk irsaliyesi" ek özelliği açıkken satışlardan gelir. İkisi de Mağaza'dan açılır.</p>}
        {b.purchasing && !b.shipping && <p className="who-note">Satışların toplanması ve sevki için Mağaza &gt; Ek özellikler'den "Sevk irsaliyesi" açılır.</p>}
      </div>}</Loaded>
    </Page>
  );
}

/**
 * Barkodla mal kabulü: gelen koliler okutulur ya da stok kodu yazılır, her okutma o ürünün sayısını bir artırır. Siparişle karşılaştırma ekranda görünür.
 * "Alış faturasını aç" sayılan miktarlarla dolu alış formunu açar; stoğa girişi ve tedarikçiye borcu o alış yazar.
 */
export function Receive() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Receiving>(`/warehouse/receiving/${id}`);
  const [count, setCount] = useState<Record<number, string>>({});
  const [code, setCode] = useState('');
  const [last, setLast] = useState<{ text: string; bad?: boolean } | null>(null);
  const box = useRef<HTMLInputElement>(null);
  const d = q.data;
  const got = (l: ReceiveLine) => parseNumber(count[l.lineId] ?? '') ?? 0;
  const scan = (raw: string) => {
    const c = fold(raw.trim());
    if (!c || !d) return;
    // Aynı ürün siparişte iki satırdaysa önce eksiği olan satır dolar
    const lines = d.lines.filter((l) => l.left > 0 && l.sku && fold(l.sku) === c);
    const hit = lines.find((l) => got(l) < l.left) ?? lines[0];
    if (!hit) { setLast({ text: `"${raw.trim()}" bu siparişte yok`, bad: true }); toast('Bu ürün siparişte yok', true); }
    else { const n = got(hit) + 1; setCount((x) => ({ ...x, [hit.lineId]: editNumber(n) })); setLast({ text: `${hit.name}: ${num(n)} / ${num(hit.left)}`, bad: n > hit.left }); }
    setCode('');
    box.current?.focus();
  };
  if (!d) return <Page title="Mal kabulü" back="/depo"><Loaded q={q}>{() => null}</Loaded></Page>;
  const waiting = d.lines.filter((l) => l.left > 0);
  const counted = waiting.filter((l) => got(l) > 0);
  const query = counted.map((l) => `${l.lineId}:${got(l)}`).join(',');
  return (
    <Page title={`Mal kabulü, ${d.no}`} sub={d.supplierTitle} back="/depo" action={<>
      <button className="btn small" onClick={() => setCount(Object.fromEntries(waiting.map((l) => [l.lineId, editNumber(l.left)])))}>Hepsi geldi</button>
      <button className="btn small primary" disabled={!counted.length} onClick={() => navigate(`/alislar/yeni?siparis=${d.orderId}&sayilan=${query}`)}>Alış faturasını aç</button></>}
      totals={[['Sayılan', `${counted.length} / ${waiting.length} kalem`]]}>
      <div className="stack">
        {d.status !== 'SENT' && d.status !== 'PARTIAL' && <p className="who-note">Bu sipariş mal beklemiyor (taslak, tamamlanmış ya da iptal).</p>}
        <Card title="Okut" sub="Barkod okuyucu kodu yazıp Enter'a basar; elle de yazabilirsiniz. Her okutma bir adet sayar.">
          <div className="field pad"><input ref={box} autoFocus aria-label="Stok kodu ya da barkod" value={code} placeholder="Stok kodu ya da barkod" onChange={(e) => setCode(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') scan(code); }} /></div>
          <div className="actions"><ScanButton keep label="Kamerayla okut" onCode={scan} />{last && <span className={last.bad ? 'neg' : 'muted'}>{last.text}</span>}</div>
        </Card>
        <Card title="Kalemler">
          {waiting.map((l) => {
            const n = got(l);
            return (
              <div key={l.lineId} className={`wh-line ${n === l.left ? 'ok' : n > l.left ? 'over' : ''}`}>
                <div><b>{l.name}</b><small className="muted">{[l.sku, l.shelf && `raf ${l.shelf}`, `beklenen ${num(l.left)} ${l.unit}`, l.received > 0 ? `daha önce ${num(l.received)} geldi` : null].filter(Boolean).join(', ')}</small></div>
                <div className="wh-count">
                  <button className="btn small" aria-label={`${l.name} bir azalt`} onClick={() => setCount((x) => ({ ...x, [l.lineId]: editNumber(Math.max(0, n - 1)) }))}>−</button>
                  <input inputMode="decimal" aria-label={`${l.name} gelen miktar`} value={count[l.lineId] ?? ''} placeholder="0" onChange={(e) => setCount((x) => ({ ...x, [l.lineId]: e.target.value }))} />
                  <button className="btn small" aria-label={`${l.name} bir artır`} onClick={() => setCount((x) => ({ ...x, [l.lineId]: editNumber(n + 1) }))}>+</button>
                </div>
                <span className={`badge ${n === l.left ? 'green' : n > l.left ? 'red' : n > 0 ? 'amber' : 'gray'}`}>{n === l.left ? 'Tamam' : n > l.left ? `${num(n - l.left)} fazla` : n > 0 ? `${num(l.left - n)} eksik` : 'Sayılmadı'}</span>
              </div>
            );
          })}
          {!waiting.length && <p className="muted">Bu siparişin bekleyen kalemi yok.</p>}
        </Card>
        <p className="who-note">Siparişten fazla gelen miktar alışa yazılır ama siparişe sayılmaz. Eksik gelen kalem siparişte beklemeye devam eder.</p>
      </div>
    </Page>
  );
}

/**
 * Toplama listesi: seçilen satışların bekleyen ürünleri raf sırasıyla tek listede. Ürün okutulunca ya da işaretlenince "toplandı" olur;
 * hepsi toplanınca her satış için irsaliye kesilir (teslimi irsaliye yazar).
 */
export function Picking() {
  const [params] = useSearchParams();
  const ids = params.get('ids') ?? '';
  const q = useGet<PickLine[]>(`/warehouse/picking?ids=${ids}`, !!ids);
  const [done, setDone] = useState<number[]>([]);
  const [code, setCode] = useState('');
  const send = useSend();
  const navigate = useNavigate();
  const [busy, setBusy] = useState(false);
  const rows = q.data ?? [];
  const mark = (id: number) => setDone((x) => (x.includes(id) ? x.filter((y) => y !== id) : [...x, id]));
  const scan = (raw: string) => {
    const hit = rows.find((l) => fold(l.sku) === fold(raw.trim()));
    if (!hit) toast('Bu ürün listede yok', true);
    else if (!done.includes(hit.productId)) setDone((x) => [...x, hit.productId]);
    setCode('');
  };
  const sales = [...new Map(rows.flatMap((l) => l.parts).map((p) => [p.saleId, p])).values()];
  const all = rows.length > 0 && rows.every((l) => done.includes(l.productId));
  // Her satış için bekleyen satırların tamamına irsaliye kesilir; biri reddedilirse (stok, tarih) diğerleri yine denenir
  const ship = async () => {
    setBusy(true);
    let ok = 0;
    for (const s of sales) {
      const lines = rows.flatMap((l) => l.parts).filter((p) => p.saleId === s.saleId).map((p) => ({ lineId: p.lineId, qty: p.qty }));
      try { await send.mutateAsync({ path: `/sales/${s.saleId}/deliveries`, body: { date: today(), lines } }); ok++; } catch { /* hata iletisi gösterildi */ }
    }
    setBusy(false);
    if (ok) { toast(`${ok} satış için irsaliye kesildi`); navigate('/depo', { replace: true }); }
  };
  return (
    <Page title="Toplama listesi" sub={`${sales.length} satış, ${rows.length} ürün`} back="/depo" action={<>
      <button data-view className="btn small" onClick={() => window.print()}>Yazdır</button>
      <button className="btn small primary" disabled={!all || busy} onClick={() => void ship()}>{busy ? 'Kesiliyor…' : 'İrsaliyeleri kes'}</button></>}
      totals={[['Toplanan', `${done.length} / ${rows.length}`]]}>
      <Loaded q={q}>{() => <div className="stack">
        <Card title="Okut" className="no-print" sub="Rafa gidin, ürünü okutun ya da satıra dokunun">
          <div className="field pad"><input autoFocus aria-label="Stok kodu ya da barkod" value={code} placeholder="Stok kodu ya da barkod" onChange={(e) => setCode(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') scan(code); }} /></div>
          <div className="actions"><ScanButton keep label="Kamerayla okut" onCode={scan} /></div>
        </Card>
        <Card title="Toplanacaklar" sub="Raf sırasıyla">
          {rows.map((l) => (
            <button type="button" key={l.productId} className={`wh-line pick ${done.includes(l.productId) ? 'ok' : ''}`} onClick={() => mark(l.productId)}>
              <span className="wh-shelf">{l.shelf ?? '—'}</span>
              <div><b>{l.name}</b><small className="muted">{l.sku}{l.parts.length > 1 || sales.length > 1 ? `: ${l.parts.map((p) => `${p.customerTitle} ${num(p.qty)}`).join(', ')}` : ''}{l.stock < l.qty ? `; stokta yalnızca ${num(l.stock)}` : ''}</small></div>
              <b className="wh-qty">{num(l.qty)} {l.unit}</b>
              <span className={`badge ${done.includes(l.productId) ? 'green' : l.stock < l.qty ? 'red' : 'gray'}`}>{done.includes(l.productId) ? 'Toplandı' : l.stock < l.qty ? 'Stok yetmiyor' : 'Bekliyor'}</span>
            </button>))}
          {!rows.length && <p className="muted">Seçilen satışlarda bekleyen ürün yok.</p>}
        </Card>
        <Card title="Satışlar">{sales.map((s) => <Row key={s.saleId} to={`/satislar/${s.saleId}`} title={s.customerTitle} sub={s.saleNo} right="›" />)}</Card>
      </div>}</Loaded>
    </Page>
  );
}

/** Hareketsiz stok: stokta duran ama seçilen süredir hiç çıkışı olmayan ürünler; değeri büyük olan önce. */
export function IdleStock() {
  const [days, setDays] = useState('90');
  const [typed, setTyped] = useState('');
  const READY = ['30', '60', '90', '180', '365'];
  // Elle yazılan gün sayısı Enter'la ya da kutudan çıkınca uygulanır; sunucu 7 ile 3650 arasını kabul eder
  const apply = () => { const n = Math.round(Number(typed)); if (typed && n >= 7 && n <= 3650) setDays(String(n)); else if (typed) toast('Gün sayısı 7 ile 3650 arasında olmalı'); };
  const q = useGet<Idle[]>(`/warehouse/idle?days=${days}`);
  const total = (q.data ?? []).reduce((n, r) => n + (r.value ?? 0), 0);
  const cost = (q.data ?? []).some((r) => r.value != null);
  return (
    <Page title="Hareketsiz stok" back="/depo" action={<div className="idle-pick">
      <Dropdown filter label="Süre" value={READY.includes(days) ? days : ''} onChange={(v) => { setDays(String(v)); setTyped(''); }}
        options={[['30', '30 gündür'], ['60', '60 gündür'], ['90', '90 gündür'], ['180', '6 aydır'], ['365', '1 yıldır']].map(([v, l]) => ({ id: v, label: `${l} çıkışı yok` }))} />
      <input type="number" inputMode="numeric" min={7} max={3650} placeholder="ya da gün yazın" aria-label="Gün sayısı"
        value={typed} onChange={(e) => setTyped(e.target.value)} onBlur={apply} onKeyDown={(e) => { if (e.key === 'Enter') apply(); }} />
    </div>}
      sub={READY.includes(days) ? undefined : `${days} gündür çıkışı olmayanlar`}
      totals={[['Ürün', num(q.data?.length ?? 0)], ...(cost ? [['Bağlı para', money(total)] as [string, string]] : [])]}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(r) => r.id} to={(r) => `/stok/${r.id}`} csv={`hareketsiz-stok-${days}-gun`} empty="Bu sürede hareketsiz kalan ürün yok."
        columns={[{ head: 'Ürün', cell: (r) => r.name, text: (r) => r.name, sort: (r) => r.name }, { head: 'Stok kodu', cell: (r) => r.sku, text: (r) => r.sku },
          { head: 'Stokta', num: true, cell: (r) => `${num(r.stockQty)} ${r.unit}`, text: (r) => r.stockQty, sort: (r) => r.stockQty },
          ...(cost ? [{ head: 'Değeri', num: true, cell: (r: Idle) => money(r.value ?? 0), text: (r: Idle) => r.value ?? 0, sort: (r: Idle) => r.value ?? 0 }] : []),
          { head: 'Son çıkış', cell: (r) => (r.lastOut ? day(r.lastOut) : 'Hiç çıkmadı'), text: (r) => r.lastOut ?? '', sort: (r) => r.lastOut ?? '' },
          { head: 'Gün', num: true, cell: (r) => r.days ?? '', text: (r) => r.days ?? '', sort: (r) => r.days ?? 99999 }]}
        phone={(r) => ({ title: r.name, sub: `${num(r.stockQty)} ${r.unit}, ${r.lastOut ? `son çıkış ${day(r.lastOut)}` : 'hiç çıkmadı'}`, right: r.value != null ? money(r.value) : undefined })} />}</Loaded>
    </Page>
  );
}
