import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Option, type ProductOption, type SiteOption, useDebounced, useGet, usePage, useSend, useVatRates, useMay } from '../api';
import { FilterBox } from '../filter';
import { day, editNumber, money, num, parseNumber, today } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Picker, Row, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

export interface Subscription { id: number; no: string; kind: 'PLAIN' | 'RENTAL'; customerId: number; customerTitle: string; title: string; periodMonths: number; startDay: string; nextDay: string; endDay: string | null;
  status: 'ACTIVE' | 'PAUSED' | 'ENDED'; net: number; due: boolean }
interface SubLine { id: number; productId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number }
export interface Period { id: number; fromDay: string; toDay: string; saleId: number; saleNo: string; saleStatus: string; total: number; invoiceId: number | null; invoiceNo: string | null; redo: boolean }
export interface SubDetail { subscription: Subscription; siteId: number | null; siteName: string | null; endReason: string | null; note: string | null; lines: SubLine[]; periods: Period[] }

export const PERIODS: [number, string][] = [[1, 'Aylık'], [2, '2 ayda bir'], [3, '3 ayda bir'], [6, '6 ayda bir'], [12, 'Yıllık'], [24, '2 yılda bir']];
export const periodName = (m: number) => PERIODS.find(([k]) => k === m)?.[1] ?? `${m} ayda bir`;
const STATUS: Record<string, [string, string]> = { ACTIVE: ['Aktif', 'green'], PAUSED: ['Durduruldu', 'amber'], ENDED: ['Bitti', 'gray'] };
const Badge = ({ s }: { s: Subscription }) => (s.due ? <span className="badge red">Faturalanacak</span> : <span className={`badge ${STATUS[s.status][1]}`}>{STATUS[s.status][0]}</span>);

/** Abonelikler: düzenli aralıkla faturalanan işler. Vadesi gelenler tek tek ya da topluca faturalanır; her dönem bir satış üretir. */
export function Subscriptions() {
  const mayBill = useMay('abonelik.fatura');
  const [q, setQ] = useState('');
  const [f, setF] = useState('aktif');
  const sorting = useSort();
  const page = usePage<Subscription, { counts: Record<string, number>; sums: { monthly: number } }>('/subscriptions/page', { q: useDebounced(q), f, ...sorting.params });
  const send = useSend<{ count: number }>();
  const c = page.facets?.counts;
  const due = c?.vadesi ?? 0;
  return (
    <Page title="Abonelikler" action={<><Link className="btn primary small" to="/abonelikler/yeni">Yeni abonelik</Link>
      {mayBill && due > 0 && <ConfirmButton className="btn small" label={`Vadesi gelenleri faturala (${due})`} confirm="Faturala" disabled={send.isPending}
        question={`${due} aboneliğin sıradaki dönemi için satış ve fatura taslağı oluşturulacak. Taslaklar Faturalar ekranında kesilir.`} onConfirm={() => send.mutate({ path: '/subscriptions/bill-due' })} />}</>}
      totals={[['Abonelik', num(page.total)], ['Aylık düzenli gelir', money(page.facets?.sums.monthly ?? 0)], ['Faturalanacak', num(due), due > 0]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, abonelik adı ya da no ara" groups={[{ label: 'Durum', value: f, onChange: setF,
        options: [['aktif', 'Aktif', c?.aktif], ['vadesi', 'Faturalanacak', c?.vadesi], ['duran', 'Durdurulan', c?.duran], ['biten', 'Biten', c?.biten], ['hepsi', 'Tümü']] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(s) => s.id} to={(s) => `/abonelikler/${s.id}`} csv="abonelikler" empty="Bu seçimle abonelik yok." faded={(s) => s.status === 'ENDED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (s) => s.no, text: (s) => s.no, sortKey: 'no' }, { head: 'Müşteri', cell: (s) => s.customerTitle, text: (s) => s.customerTitle, sortKey: 'customer' }, { head: 'Abonelik', cell: (s) => s.title, text: (s) => s.title, sortKey: 'title' },
          { head: 'Dönem', cell: (s) => periodName(s.periodMonths), text: (s) => periodName(s.periodMonths) }, { head: 'Sıradaki fatura', cell: (s) => (s.status === 'ENDED' ? '' : day(s.nextDay)), text: (s) => s.nextDay, sortKey: 'next' },
          { head: 'Dönem tutarı', num: true, cell: (s) => money(s.net), text: (s) => s.net, sortKey: 'net' }, { head: 'Durum', cell: (s) => <Badge s={s} />, text: (s) => STATUS[s.status][0], sortKey: 'status' }]}
        phone={(s) => ({ title: s.customerTitle, sub: `${s.title}, ${periodName(s.periodMonths)}, sıradaki ${day(s.nextDay)}`, right: <>{money(s.net)}<Badge s={s} /></> })} />}</Loaded>
    </Page>
  );
}

interface Line { key: number; productId: number | null; description: string; qty: string; price: string; vat: string }
let seq = 0;
const blank = (): Line => ({ key: ++seq, productId: null, description: '', qty: '1', price: '', vat: '20' });

/** Yeni abonelik ve düzenleme: müşteri, dönem, başlangıç ve her dönem faturalanacak kalemler. */
export function SubscriptionForm() {
  const { id } = useParams();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const existing = useGet<SubDetail>(`/subscriptions/${id}`, !!id);
  const customers = useGet<Option[]>('/lookup/customers').data ?? [];
  const products = useGet<ProductOption[]>('/lookup/products').data ?? [];
  const rates = useVatRates();
  const send = useSend<SubDetail>('Abonelik kaydedildi');
  const [customerId, setCustomer] = useState<number | null>(Number(params.get('musteri')) || null);
  const [siteId, setSite] = useState<number | null>(null);
  const [title, setTitle] = useState('');
  const [period, setPeriod] = useState(1);
  const [start, setStart] = useState(today());
  const [next, setNext] = useState('');
  const [end, setEnd] = useState('');
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<Line[]>(() => [blank()]);
  const sites = (useGet<SiteOption[]>('/lookup/customer-sites').data ?? []).filter((x) => x.customerId === customerId);
  useEffect(() => {
    const d = existing.data;
    if (!d) return;
    setCustomer(d.subscription.customerId); setSite(d.siteId); setTitle(d.subscription.title); setPeriod(d.subscription.periodMonths); setStart(d.subscription.startDay); setNext(d.subscription.nextDay);
    setEnd(d.subscription.endDay ?? ''); setNote(d.note ?? '');
    setLines(d.lines.map((l) => ({ key: ++seq, productId: l.productId, description: l.description, qty: editNumber(l.qty), price: editNumber(l.unitPrice), vat: String(l.vatRate) })));
  }, [existing.data]);
  if (id && !existing.data) return <Page title="Abonelik" back="/abonelikler"><Loaded q={existing}>{() => null}</Loaded></Page>;
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const body = lines.map((l) => ({ productId: l.productId, description: l.description || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price), vatRate: Number(l.vat) }));
  const net = body.reduce((n, l) => n + Math.round((l.qty ?? 0) * (l.unitPrice ?? 0) * 100) / 100, 0);
  const valid = !!customerId && !!title.trim() && !!start && lines.length > 0 && body.every((l, n) => (l.qty ?? 0) > 0 && l.unitPrice != null && (l.productId || lines[n].description.trim()));
  const back = id ? `/abonelikler/${id}` : '/abonelikler';
  return (
    <Page title={id ? 'Aboneliği düzenle' : 'Yeni abonelik'} sub={existing.data?.subscription.no} onBack={() => navigate(back)} narrow>
      <div className="card form">
        <div className="cell"><Picker label="Müşteri" required options={customers.map((c) => ({ id: c.id, label: c.label }))} value={customerId} onChange={(v) => { setCustomer(v); setSite(null); }} /></div>
        {sites.length > 0 && <div className="cell field"><label htmlFor="abn-sube">Müşteri şubesi</label><Dropdown id="abn-sube" label="Şube" value={siteId ?? ''} onChange={(v) => setSite(v === '' ? null : Number(v))} options={[{ id: '', label: 'Belirtilmedi' }, ...sites.map((s) => ({ id: s.id, label: s.label }))]} /></div>}
        <div className="cell field"><label htmlFor="abn-ad">Abonelik *</label><input id="abn-ad" value={title} maxLength={200} placeholder="Örn. Aylık bakım, Yazılım kullanım bedeli" onChange={(e) => setTitle(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="abn-donem">Ne sıklıkla faturalanır? *</label><Dropdown id="abn-donem" label="Dönem" value={period} onChange={(v) => setPeriod(Number(v))} options={PERIODS.map(([k, l]) => ({ id: k, label: l }))} /></div>
        <div className="cell half field"><label htmlFor="abn-bas">Başlangıç *</label><input id="abn-bas" type="date" value={start} onChange={(e) => setStart(e.target.value)} /></div>
        {id && <div className="cell half field"><label htmlFor="abn-sira">Sıradaki fatura günü</label><input id="abn-sira" type="date" value={next} onChange={(e) => setNext(e.target.value)} /></div>}
        <div className="cell half field"><label htmlFor="abn-bit">Bitiş</label><input id="abn-bit" type="date" value={end} onChange={(e) => setEnd(e.target.value)} /><small>Boşsa siz bitirene kadar sürer.</small></div>
        <div className="cell field"><label htmlFor="abn-not">Not</label><input id="abn-not" value={note} maxLength={4000} onChange={(e) => setNote(e.target.value)} /></div>
      </div>
      <Card title="Her dönem faturalanacak kalemler" sub={`Bir dönemin tutarı ${money(net)} (KDV hariç)`}>
        {lines.map((l) => {
          const p = products.find((x) => x.id === l.productId);
          return (
            <div className="sale-line order" key={l.key}>
              <Picker label="Ürün ya da hizmet" options={products.map((x) => ({ id: x.id, label: x.label }))} value={l.productId} onChange={(v) => { const picked = products.find((x) => x.id === v); patch(l.key, { productId: v, price: picked ? editNumber(picked.salePrice) : l.price, vat: picked ? String(picked.vatRate) : l.vat }); }} />
              <div className="field"><label htmlFor={`d${l.key}`}>Açıklama</label><input id={`d${l.key}`} value={l.description} maxLength={300} placeholder={p ? 'Ürün adı kullanılır' : 'Örn. Aylık bakım hizmeti'} onChange={(e) => patch(l.key, { description: e.target.value })} /></div>
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat (₺)</label><input id={`p${l.key}`} inputMode="decimal" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <div className="field"><label htmlFor={`v${l.key}`}>KDV</label><Dropdown id={`v${l.key}`} label="KDV oranı" value={l.vat} onChange={(v) => patch(l.key, { vat: String(v) })} options={(rates.some((r) => r.value === l.vat) ? rates : [...rates, { value: l.vat, label: `%${l.vat}` }]).map((r) => ({ id: r.value, label: r.label }))} /></div>
              {lines.length > 1 && <button className="btn small quiet" onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>Sil</button>}
            </div>
          );
        })}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, blank()])}>Kalem ekle</button></div>
      </Card>
      <p className="muted">Abonelik para tutmaz: her dönem için bir satış açar. Borç, KDV ve tahsilat Satış ve Faturalar ekranlarında yürür. Değişiklikler sonraki dönemden geçerlidir.</p>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending} onClick={() => send.mutate({ path: id ? `/subscriptions/${id}` : '/subscriptions', method: id ? 'PUT' : 'POST',
        body: { customerId, siteId, title, periodMonths: period, startDay: start, nextDay: id ? next || null : null, endDay: end || null, note: note || null, lines: body } },
        { onSuccess: (d) => navigate(`/abonelikler/${d.subscription.id}`, { replace: true }) })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}

/** Faturalanan dönemler: her biri bir satıştır. Satışı iptal edilen dönem yeniden faturalanabilir. */
export function PeriodsCard({ periods, busy, onRebill }: { periods: Period[]; busy: boolean; onRebill: (periodId: number) => void }) {
  const mayBill = useMay('abonelik.fatura');
  return (
    <Card title="Faturalanan dönemler" sub="Her dönem bir satıştır; tahsilat ve fatura satışın sayfasından izlenir">
      {periods.map((p) => <Row key={p.id} to={`/satislar/${p.saleId}`} faded={p.saleStatus === 'CANCELLED'} title={`${day(p.fromDay)} - ${day(p.toDay)}`}
        sub={[p.saleNo, p.saleStatus === 'CANCELLED' ? 'satış iptal edildi' : p.invoiceNo ? `fatura ${p.invoiceNo}` : p.invoiceId ? 'fatura taslağı' : p.saleStatus === 'DONE' ? 'cari satış' : 'fatura bekliyor'].join(', ')}
        right={p.redo && mayBill ? <button className="btn small" disabled={busy} onClick={(e) => { e.preventDefault(); onRebill(p.id); }}>Yeniden faturala</button> : money(p.total)} />)}
      {!periods.length && <p className="muted">Henüz faturalanan dönem yok.</p>}
    </Card>
  );
}

export function SubscriptionPage() {
  const { id } = useParams();
  const mayBill = useMay('abonelik.fatura');
  const q = useGet<SubDetail>(`/subscriptions/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Abonelik" back="/abonelikler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const s = d.subscription;
  const run = (path: string, body: unknown = {}) => send.mutate({ path: `/subscriptions/${s.id}${path}`, body });
  if (sub === 'bitir') return <FormPage title="Aboneliği bitir" sub={`${s.no} ${s.title}`} submit="Bitir" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'reason', label: 'Neden bitiyor?', hint: 'İsteğe bağlı. Geçmişte görünür.' }]}
    extra={<p className="muted">Biten abonelik yeniden faturalanmaz. Faturalanmış dönemler ve satışları olduğu gibi kalır.</p>} onSubmit={(v) => send.mutate({ path: `/subscriptions/${s.id}/end`, body: v }, { onSuccess: () => open(null) })} />;
  const rental = s.kind === 'RENTAL';
  const span = `${day(s.nextDay)} tarihinden başlayan ${periodName(s.periodMonths).toLocaleLowerCase('tr')} dönem`;
  return (
    <Page title={s.title} sub={`${s.no}, ${s.customerTitle}`} back={rental ? '/kiralamalar' : '/abonelikler'} action={<>
      <Badge s={s} />
      {mayBill && s.status === 'ACTIVE' && <ConfirmButton className="btn small" label="Yalnız satış aç" confirm="Satış aç" disabled={send.isPending} question={`${span} için satış açılacak, fatura taslağı oluşturulmayacak. Satışı sonra faturalayabilir ya da cari satış olarak tamamlayabilirsiniz.`} onConfirm={() => run('/bill', { invoice: false })} />}
      {mayBill && s.status === 'ACTIVE' && <ConfirmButton className="btn small primary" label="Dönemi faturala" confirm="Faturala" disabled={send.isPending} question={`${span} için ${money(s.net)} (KDV hariç) tutarında satış ve fatura taslağı oluşturulacak.`} onConfirm={() => run('/bill')} />}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Kalemler" action={!rental && s.status !== 'ENDED' && <Link className="btn small" to={`/abonelikler/${s.id}/duzenle`}>Düzenle</Link>}>
            {d.lines.map((l) => <Row key={l.id} title={l.description} sub={`${num(l.qty)} ${l.unit} × ${money(l.unitPrice)}, KDV %${l.vatRate}`} right={money(Math.round(l.qty * l.unitPrice * 100) / 100)} />)}
          </Card>
          <Card title="Bilgiler"><Facts items={[['Müşteri', <Link key="c" className="link-plain" to={`/musteriler/${s.customerId}`}>{s.customerTitle}</Link>], ['Müşteri şubesi', d.siteName], ['Dönem', periodName(s.periodMonths)], ['Dönem tutarı', `${money(s.net)} (KDV hariç)`],
            ['Başlangıç', day(s.startDay)], ['Sıradaki fatura', s.status !== 'ENDED' && day(s.nextDay)], ['Bitiş', s.endDay && day(s.endDay)], ['Bitiş nedeni', d.endReason], ['Not', d.note && <span className="pre">{d.note}</span>]]} />
            {rental && <p className="muted">Bu abonelik bir kiralamanın kirasını faturalar; kalemleri ve bitişi kiralama kaydından yönetilir.</p>}
          </Card>
          <PeriodsCard periods={d.periods} busy={send.isPending} onRebill={(p) => send.mutate({ path: `/subscriptions/periods/${p}/rebill` })} />
          {!rental && s.status !== 'ENDED' && <div className="actions">
            {s.status === 'ACTIVE' && <button className="btn quiet" disabled={send.isPending} onClick={() => run('/pause')}>Durdur</button>}
            {s.status === 'PAUSED' && <button className="btn" disabled={send.isPending} onClick={() => run('/resume')}>Sürdür</button>}
            <button className="btn danger" onClick={() => open('bitir')}>Aboneliği bitir</button></div>}
        </div>
        <RecordSide entity="SUB" id={s.id} />
      </div>
    </Page>
  );
}

/** Ayarlar > Abonelik: vadesi gelenlerin her gece kendiliğinden faturalanması. */
export function SubscriptionSettings({ admin }: { admin: boolean }) {
  const q = useGet<{ auto: boolean }>('/subscriptions/settings');
  const send = useSend('Ayarlar kaydedildi');
  if (!q.data) return null;
  return (
    <Card title="Faturalama" sub="Abonelikler ve kiralamaların dönemleri">
      <label className="check pad"><input type="checkbox" disabled={!admin || send.isPending} checked={q.data.auto} onChange={(e) => send.mutate({ path: '/subscriptions/settings', method: 'PUT', body: { auto: e.target.checked } })} /><span>Vadesi gelenleri kendiliğinden faturala
        <small>Açıkken her gece, faturalanma günü gelmiş aboneliklerin dönemi için satış ve fatura taslağı oluşturulur ve faturalama yetkisi olanlara bildirim gider. Taslağı kesinleştirmek yine sizin işinizdir. Kapalıyken "Vadesi gelenleri faturala" düğmesiyle elle yapılır.</small></span></label>
    </Card>
  );
}
