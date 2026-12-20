import { useState } from 'react';
import { FilterBox } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type ProductOption, useDebounced, useDefs, useGet, usePage, useSend, useVatRates } from '../api';
import { Dropdown } from '../select';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, fold, money, num, parseNumber, today } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, type Paged, Picker, Row, Search, Stat, Table, usePeriod, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

interface Supplier { id: number; title: string; taxNo: string | null; taxOffice: string | null; phone: string | null; email: string | null; city: string | null; address: string | null; note: string | null; paymentDays: number; accountingCode: string | null; active: boolean; balance: number; overdue: number }
interface Purchase { id: number; no: string; supplierId: number; supplierTitle: string; status: 'POSTED' | 'CANCELLED'; docDate: string; dueDate: string; net: number; vat: number; total: number; openAmount: number; note: string | null; createdBy: string }
interface PurchaseDetail { purchase: Purchase; lines: { id: number; productId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }[] }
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
  const [q, setQ] = useState('');
  const [f, setF] = useState<'hepsi' | 'odenecek' | 'geciken' | 'iptal'>('hepsi');
  const [period, , periodExtra, range] = usePeriod();
  const sorting = useSort();
  const page = usePage<Purchase, { stats: { total: number; count: number; open: number; overdue: number; openCount: number; overdueCount: number }; months: { month: string; net: number }[] }>('/purchases/page', { q: useDebounced(q), f, ...range, ...sorting.params });
  const st = page.facets?.stats;
  const months = page.facets?.months ?? [];
  return (
    <Page title="Alış faturaları" sub="Mal alımları ve giderler" action={<><Link className="btn small" to="/tedarikciler">Tedarikçiler</Link><Link className="btn small primary" to="/alislar/yeni">Alış gir</Link></>}>
      <div className="stats"><Stat label="Alış toplamı" value={money(st?.total ?? 0)} hint={`${st?.count ?? 0} fatura`} /><Stat label="Ödenecek" value={money(st?.open ?? 0)} /><Stat label="Geciken" value={money(st?.overdue ?? 0)} alert={(st?.overdueCount ?? 0) > 0} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Fatura no, tedarikçi ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['hepsi', 'Hepsi'], ['odenecek', 'Ödenecek', st?.openCount], ['geciken', 'Geciken', st?.overdueCount], ['iptal', 'İptal']] }, period]}>{periodExtra}</FilterBox>
      <Loaded q={page.q}>{() => <PurchaseTable rows={page.rows} csv="alis-faturalari" paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>
      {months.length > 1 && <Card title="Aylara göre alış" sub="Son 18 ay, KDV hariç"><Chart kind="group" format={money} series={[{ key: 'a', name: 'Alış', color: seriesColor(1) }]} data={months.map((m) => ({ label: monthLabel(m.month), title: monthLabel(m.month, true), values: { a: m.net } }))} /></Card>}
    </Page>
  );
}

interface Line { key: number; productId: number | null; expenseTypeId: number | null; text: string; qty: string; price: string; vat: string }
let seq = 0;
const line = (): Line => ({ key: ++seq, productId: null, expenseTypeId: null, text: '', qty: '1', price: '', vat: '20' });

export function NewPurchase() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const suppliers = useGet<Supplier[]>('/suppliers');
  const products = useGet<ProductOption[]>('/lookup/products');
  const expenses = useDefs('EXPENSE_TYPE');
  const [supplierId, setSupplier] = useState<number | null>(Number(params.get('tedarikci')) || null);
  const [no, setNo] = useState('');
  const [date, setDate] = useState(today());
  const [due, setDue] = useState('');
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<Line[]>(() => [line()]);
  const send = useSend<PurchaseDetail>('Alış kaydedildi');
  const rates = useVatRates();
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, expenseTypeId: l.expenseTypeId, description: l.text || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price), vatRate: parseNumber(l.vat) }));
  const valid = !!supplierId && !!no.trim() && !!date && parsed.every((l) => (l.productId || l.expenseTypeId) && l.qty && l.unitPrice != null && l.vatRate != null);
  const net = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0), 0);
  const total = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0) * (1 + (l.vatRate ?? 0) / 100), 0);
  const days = suppliers.data?.find((s) => s.id === supplierId)?.paymentDays;
  return (
    <Page title="Alış gir" back="/alislar" narrow>
      <div className="card form">
        <div className="cell"><Picker label="Tedarikçi" required options={(suppliers.data ?? []).filter((s) => s.active).map((s) => ({ id: s.id, label: s.title }))} value={supplierId} onChange={setSupplier} /><p className="muted">Listede yoksa önce <Link to="/tedarikciler/yeni"><u>tedarikçi ekleyin</u></Link>.</p></div>
        <div className="cell field"><label htmlFor="no">Fatura no *</label><input id="no" value={no} maxLength={60} onChange={(e) => setNo(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="date">Fatura tarihi *</label><input id="date" type="date" max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="due">Vade</label><input id="due" type="date" value={due} onChange={(e) => setDue(e.target.value)} /><small>{days != null ? `Boşsa ${days} gün sonra` : 'Boşsa tedarikçinin vadesi'}</small></div>
      </div>
      <Card title="Kalemler">
        {lines.map((l) => (
          <div className="buy-line" key={l.key}>
            {!l.productId && !l.expenseTypeId ? <>
              <Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={null} onChange={(v) => patch(l.key, { productId: v, price: l.price, vat: String(products.data?.find((x) => x.id === v)?.vatRate ?? l.vat) })} />
              <div className="field"><span className="label">ya da gider</span><div className="chips">{expenses.active.map((d) => <button type="button" key={d.id} className="chip" onClick={() => patch(l.key, { expenseTypeId: d.id })}>{d.name}</button>)}</div></div>
            </> : <button type="button" className="picked" onClick={() => patch(l.key, { productId: null, expenseTypeId: null })}><span>{l.productId ? products.data?.find((p) => p.id === l.productId)?.label : `Gider: ${expenses.name(l.expenseTypeId)}`}</span><b>Değiştir</b></button>}
            <div className="buy-values">
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat</label><input id={`p${l.key}`} inputMode="decimal" placeholder="KDV hariç" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <div className="field"><label htmlFor={`v${l.key}`}>KDV</label><Dropdown id={`v${l.key}`} label="KDV oranı" value={l.vat} onChange={(v) => patch(l.key, { vat: String(v) })} options={(rates.some((r) => r.value === l.vat) ? rates : [...rates, { value: l.vat, label: `%${l.vat}` }]).map((r) => ({ id: r.value, label: r.label }))} /></div>
              <button className="btn small quiet" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>Sil</button>
            </div>
            {l.expenseTypeId && <div className="field"><label htmlFor={`t${l.key}`}>Açıklama</label><input id={`t${l.key}`} value={l.text} maxLength={200} onChange={(e) => patch(l.key, { text: e.target.value })} /></div>}
          </div>
        ))}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, line()])}>Kalem ekle</button></div>
      </Card>
      <Card><Facts items={[['Ara toplam', money(net)], ['Genel toplam (KDV dahil)', <b key="t">{money(total)}</b>]]} /><div className="pad field"><label htmlFor="note">Not</label><input id="note" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div></Card>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending} onClick={() => send.mutate({ path: '/purchases', body: { supplierId, no, docDate: date, dueDate: due || null, note: note || null, lines: parsed } }, { onSuccess: (r) => navigate(`/alislar/${r.purchase.id}`, { replace: true }) })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}

export function PurchasePage() {
  const { id } = useParams();
  const q = useGet<PurchaseDetail>(`/purchases/${id}`);
  const send = useSend('Alış iptal edildi');
  if (!q.data) return <Page title="Alış faturası" back="/alislar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const { purchase: p, lines } = q.data;
  return (
    <Page title={p.no} sub={p.supplierTitle} back="/alislar" action={<><StateBadge p={p} />{p.openAmount > 0 && <Link className="btn small primary" to={`/tedarikciler/${p.supplierId}?s=odeme`}>Ödeme gir</Link>}</>}>
      <div className="grid main">
        <div className="stack"><Table rows={lines} rowKey={(l) => l.id} empty="" columns={[{ head: 'Kalem', cell: (l) => <>{l.description} {!l.productId && <span className="badge gray">Gider</span>}</> }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => `${num(l.unitPrice)} ₺` }, { head: 'KDV', num: true, cell: (l) => `%${l.vatRate}` }, { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${num(l.unitPrice)} ₺, KDV %${l.vatRate}`, right: money(l.net) })} />
          <div className="grid two"><Card title="Toplam"><dl className="facts total"><div><dt>Ara toplam</dt><dd>{money(p.net)}</dd></div><div><dt>KDV</dt><dd>{money(p.vat)}</dd></div><div><dt>Toplam</dt><dd>{money(p.total)}</dd></div></dl></Card>
          <Card title="Bilgiler"><Row to={`/tedarikciler/${p.supplierId}`} title={p.supplierTitle} sub="Tedarikçi kartını aç" right="›" /><Facts items={[['Tarih', day(p.docDate)], ['Vade', day(p.dueDate)], ['Kalan', money(p.openAmount)], ['Giren', p.createdBy], ['Not', p.note]]} /></Card></div>
          {p.status === 'POSTED' && <ConfirmButton className="btn danger" label="Alışı iptal et" confirm="İptal et" question="Gelen ürünler stoktan, tutar tedarikçi borcundan düşülecek." onConfirm={() => send.mutate({ path: `/purchases/${p.id}/cancel` })} />}</div>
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
  const type: Record<string, string> = { PURCHASE: 'Alış', PURCHASE_CANCEL: 'Alış iptali', PAYMENT: 'Ödeme' };
  return (
    <Page title={s.title} sub={s.city} back="/tedarikciler" action={<>{s.phone && <a className="btn small" href={`tel:${s.phone.replace(/[^\d+]/g, '')}`}>Ara</a>}<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button><Link className="btn small" to={`/alislar/yeni?tedarikci=${s.id}`}>Alış gir</Link><button className="btn small primary" onClick={() => open('odeme')}>Ödeme gir</button></>}>
      <div className="stats"><Stat label={s.balance < 0 ? 'Alacağımız' : 'Borcumuz'} value={money(Math.abs(s.balance))} /><Stat label="Vadesi geçen" value={money(s.overdue)} alert={s.overdue > 0} /></div>
      <div className="grid main">
        <Loaded q={purchases.q}>{() => <PurchaseTable rows={purchases.rows} hideSupplier paged={{ ...purchases, sort: purchaseSort.sort, onSort: purchaseSort.setSort }} />}</Loaded>
        <div className="stack"><Card title="Hesap hareketleri">{(ledger.data ?? []).map((e) => <Row key={e.id} title={e.method ?? type[e.type]} sub={[day(e.date), e.reference, e.note].filter(Boolean).join(', ')} right={<>{e.credit ? '+' : '−'}{money(e.credit || e.debit)}<small>Bakiye {money(e.balance)}</small></>} />)}{!ledger.data?.length && <p className="muted">Hareket yok.</p>}</Card>
          <Card title="Bilgiler"><Facts items={[['Telefon', s.phone], ['E-posta', s.email], ['Adres', s.address], ['Vergi no', s.taxNo], ['Vergi dairesi', s.taxOffice], ['Vade', `${s.paymentDays} gün`], ['Cari kodu', s.accountingCode], ['Not', s.note]]} /></Card></div>
      </div>
    </Page>
  );
}

