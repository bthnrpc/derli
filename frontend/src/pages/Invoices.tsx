import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type CodeOption, type Customer, type Invoice, type Option, type ProductOption, useGet, useSend } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, editNumber, fold, money, num, parseNumber, T, today } from '../format';
import { Card, Chips, ConfirmButton, Facts, FormPage, Loaded, Page, Picker, Row, Search, Select, Stat, Table, usePeriod, useSub } from '../ui';

/** Ödeme durumu cari bakiyeden hesaplanır: tahsilat en eski faturadan düşülür. */
const pay = (i: Invoice): [string, string] => {
  if (i.status !== 'ISSUED') return i.status === 'DRAFT' ? ['Taslak', 'amber'] : ['İptal', 'gray'];
  if (i.openAmount <= 0) return ['Ödendi', 'green'];
  if (i.dueDate && i.dueDate < today()) return ['Gecikti', 'red'];
  return i.openAmount < i.payable ? ['Kısmen ödendi', 'blue'] : ['Ödeme bekliyor', 'blue'];
};
const PayBadge = ({ i }: { i: Invoice }) => <span className={`badge ${pay(i)[1]}`}>{pay(i)[0]}</span>;

export const InvoiceTable = ({ rows, hideCustomer, csv }: { rows: Invoice[]; hideCustomer?: boolean; csv?: string }) => (
  <Table rows={rows} rowKey={(i) => i.id} to={(i) => `/faturalar/${i.id}`} faded={(i) => i.status === 'CANCELLED'} csv={csv} empty="Fatura yok."
    columns={[
      { head: 'Fatura no', cell: (i) => i.no ?? 'Taslak', text: (i) => i.no ?? 'Taslak', sort: (i) => i.no ?? '' }, ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (i: Invoice) => i.customerTitle, text: (i: Invoice) => i.customerTitle, sort: (i: Invoice) => i.customerTitle }]),
      { head: 'Kaynak', cell: (i) => <>{T[i.source]}<small>{i.sourceRef}</small></>, text: (i) => `${T[i.source]} ${i.sourceRef ?? ''}`, sort: (i) => i.source }, { head: 'Tarih', cell: (i) => day(i.issueDate), text: (i) => day(i.issueDate), sort: (i) => i.issueDate ?? '9' }, { head: 'Vade', cell: (i) => day(i.dueDate), text: (i) => day(i.dueDate), sort: (i) => i.dueDate ?? '9' },
      { head: 'Tutar', num: true, cell: (i) => money(i.payable), text: (i) => i.payable, sort: (i) => i.payable }, { head: 'Kalan', num: true, cell: (i) => (i.openAmount > 0 ? money(i.openAmount) : '–'), text: (i) => i.openAmount, sort: (i) => i.openAmount }, { head: 'Durum', cell: (i) => <PayBadge i={i} />, text: (i) => pay(i)[0], sort: (i) => pay(i)[0] },
    ]}
    phone={(i) => ({ title: hideCustomer ? (i.no ?? 'Taslak') : i.customerTitle, sub: [!hideCustomer && (i.no ?? 'Taslak'), T[i.source], i.issueDate && day(i.issueDate)].filter(Boolean).join(', '), right: <>{money(i.payable)}<PayBadge i={i} /></> })} />
);

type F = 'hepsi' | 'acik' | 'geciken' | 'odenen' | 'taslak' | 'iptal';
export function Invoices() {
  const [q, setQ] = useState('');
  const [f, setF] = useState<F>('hepsi');
  const [source, setSource] = useState('');
  const [period, inPeriod] = usePeriod();
  const list = useGet<Invoice[]>('/invoices');
  const test: Record<F, (i: Invoice) => boolean> = { hepsi: (i) => i.status !== 'CANCELLED', acik: (i) => i.openAmount > 0, geciken: (i) => pay(i)[0] === 'Gecikti', odenen: (i) => pay(i)[0] === 'Ödendi', taslak: (i) => i.status === 'DRAFT', iptal: (i) => i.status === 'CANCELLED' };
  const base = (list.data ?? []).filter((i) => (!source || i.source === source) && (i.status === 'DRAFT' || inPeriod(i.issueDate)) && fold(`${i.no ?? ''} ${i.customerTitle} ${i.sourceRef ?? ''}`).includes(fold(q)));
  const issued = base.filter((i) => i.status === 'ISSUED');
  const sum = (r: Invoice[], k: 'payable' | 'openAmount' | 'net') => r.reduce((s, i) => s + i[k], 0);
  const months = [...new Set(issued.map((i) => i.issueDate!.slice(0, 7)))].sort();
  const all: string[] = [];
  for (let m = months[0]; m && m <= months[months.length - 1] && all.length < 60; ) { all.push(m); const [y, n] = m.split('-').map(Number); m = n === 12 ? `${y + 1}-01` : `${y}-${String(n + 1).padStart(2, '0')}`; }
  return (
    <Page title="Faturalar" action={<Link className="btn primary small" to="/faturalar/yeni">Satış yap</Link>}>
      <div className="stats"><Stat label="Kesilen" value={money(sum(issued, 'payable'))} hint={`${issued.length} fatura`} /><Stat label="Tahsil edilen" value={money(sum(issued, 'payable') - sum(issued, 'openAmount'))} /><Stat label="Bekleyen" value={money(sum(issued, 'openAmount'))} /><Stat label="Geciken" value={money(sum(base.filter(test.geciken), 'openAmount'))} alert={base.some(test.geciken)} /></div>
      <div className="toolbar"><Search value={q} onChange={setQ} placeholder="Fatura no, müşteri, servis no ara" /><Select label="Kaynak" value={source} onChange={setSource} options={[{ value: '', label: 'Tüm kaynaklar' }, ...['SALE', 'SERVICE', 'CONTRACT'].map((v) => ({ value: v, label: T[v] }))]} />{period}</div>
      <Chips value={f} onChange={setF} options={[['hepsi', 'Hepsi'], ['acik', 'Ödeme bekleyen', base.filter(test.acik).length], ['geciken', 'Geciken', base.filter(test.geciken).length], ['odenen', 'Ödenen'], ['taslak', 'Taslak', base.filter(test.taslak).length], ['iptal', 'İptal']]} />
      <Loaded q={list}>{() => <InvoiceTable rows={base.filter(test[f])} csv="faturalar" />}</Loaded>
      {all.length > 0 && <Card title="Aylara göre satış" sub="Seçili filtreye göre, KDV hariç"><Chart series={['SALE', 'SERVICE', 'CONTRACT'].map((k, i) => ({ key: k, name: T[k], color: seriesColor(i) }))} format={money}
        data={all.slice(-24).map((m) => ({ label: monthLabel(m), title: monthLabel(m, true), values: Object.fromEntries(['SALE', 'SERVICE', 'CONTRACT'].map((k) => [k, sum(issued.filter((i) => i.source === k && i.issueDate!.startsWith(m)), 'net')])) }))} /></Card>}
    </Page>
  );
}

export function InvoicePage() {
  const { id } = useParams();
  const q = useGet<Invoice>(`/invoices/${id}`);
  const codes = useGet<CodeOption[]>('/lookup/withholding-codes');
  const send = useSend('Fatura güncellendi');
  const [sub, open] = useSub();
  const act = (name: string) => send.mutate({ path: `/invoices/${id}/${name}` });
  const i = q.data;
  if (!i) return <Page title="Fatura" back="/faturalar"><Loaded q={q}>{() => null}</Loaded></Page>;
  if (sub === 'tevkifat') return <FormPage title="KDV tevkifatı" busy={send.isPending} onClose={() => open(null)} initial={{ code: i.withholdingCode }} fields={[{ name: 'code', label: 'Tevkifat kodu', type: 'select', options: [{ value: '', label: 'Yok' }, ...(codes.data ?? []).map((c) => ({ value: c.code, label: `${c.code}, ${c.tenths}/10, ${c.name}` }))] }]}
    onSubmit={(v) => send.mutate({ path: `/invoices/${i.id}/withholding`, method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title={i.no ?? 'Fatura taslağı'} sub={i.customerTitle} back="/faturalar" action={<><PayBadge i={i} />{i.status === 'ISSUED' && i.openAmount > 0 && <Link className="btn small" to={`/musteriler/${i.customerId}?s=tahsilat`}>Tahsilat gir</Link>}</>}>
      <div className="grid main">
        <Table rows={i.lines.map((l, n) => ({ ...l, n }))} rowKey={(l) => l.n} empty="Kalem yok."
          columns={[{ head: 'Kalem', cell: (l) => l.description }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => `${num(l.unitPrice)} ₺` }, { head: 'KDV', num: true, cell: (l) => `%${l.vatRate}` }, { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${num(l.unitPrice)} ₺, KDV %${l.vatRate}`, right: money(l.net) })} />
        <div className="stack">
          <Card title="Toplam" action={i.status === 'DRAFT' && <button className="btn small quiet" onClick={() => open('tevkifat')}>Tevkifat</button>}>
            <dl className="facts total"><div><dt>Ara toplam</dt><dd>{money(i.net)}</dd></div><div><dt>KDV</dt><dd>{money(i.vat)}</dd></div>{i.withholdingCode && <div><dt>Tevkifat ({i.withholdingCode}, {i.withholdingTenths}/10)</dt><dd>−{money(i.withheld)}</dd></div>}<div><dt>Ödenecek</dt><dd>{money(i.payable)}</dd></div></dl>
          </Card>
          <Card title="Bilgiler"><Row to={`/musteriler/${i.customerId}`} title={i.customerTitle} sub={[i.customerTaxOffice, i.customerTaxNo].filter(Boolean).join(', ') || 'Müşteri kartını aç'} /><Facts items={[['Kaynak', [T[i.source], i.sourceRef].filter(Boolean).join(', ')], ['Tarih', i.issueDate && day(i.issueDate)], ['Vade', i.dueDate && day(i.dueDate)], ['Kalan borç', i.status === 'ISSUED' && money(i.openAmount)]]} /></Card>
          <p className="muted">Bu kayıt uygulama içi takiptir, GİB'e gönderilmez. Resmî e-Fatura ayrıca kesilmelidir.</p>
        </div>
      </div>
      {i.status !== 'CANCELLED' && <div className="dock">
        <ConfirmButton label={i.status === 'DRAFT' ? 'Taslağı iptal et' : 'İptal et'} confirm="İptal et" disabled={send.isPending} onConfirm={() => act('cancel')} question={i.status === 'DRAFT' ? 'Taslak iptal edilecek. Bağlı servis veya sözleşme yeniden faturalanabilir.' : 'Fatura iptal edilecek; hesap ve stok ters kayıtla düzeltilecek.'} />
        {i.status === 'DRAFT' ? <ConfirmButton className="btn primary" label="Kesinleştir" confirm="Kesinleştir" disabled={send.isPending} onConfirm={() => act('issue')} question={`${money(i.payable)} tutarında fatura numaralanıp ${i.customerTitle} hesabına borç yazılacak.`} /> : <button className="btn" onClick={() => window.print()}>Yazdır</button>}
      </div>}
    </Page>
  );
}

interface Line { key: number; productId: number | null; qty: string; price: string }
let lineKey = 0;
const emptyLine = (): Line => ({ key: ++lineKey, productId: null, qty: '1', price: '' });

export function NewSale() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const customers = useGet<Option[]>('/lookup/customers');
  const products = useGet<ProductOption[]>('/lookup/products');
  const [customerId, setCustomer] = useState<number | null>(Number(params.get('musteri')) || null);
  const [lines, setLines] = useState<Line[]>(() => [emptyLine()]);
  const customer = useGet<Customer>(`/customers/${customerId}`, !!customerId);
  const send = useSend<Invoice>('Satış taslağı oluşturuldu');
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price) }));
  const valid = !!customerId && parsed.every((l) => l.productId && l.qty && l.unitPrice != null);
  const total = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0), 0);
  const c = customerId ? customer.data : undefined;
  return (
    <Page title="Yeni satış" back="/faturalar" narrow>
      <div className="card form"><div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={setCustomer} /></div>
        {c?.creditLimit != null && c.balance + total > c.creditLimit && <p className="form-error cell">Bu satışla müşterinin risk limiti ({money(c.creditLimit)}) aşılıyor. Bakiye: {money(c.balance)}</p>}</div>
      <Card>
        {lines.map((l) => {
          const p = products.data?.find((x) => x.id === l.productId);
          return (
            <div className="sale-line" key={l.key}>
              <Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={l.productId} onChange={(v) => patch(l.key, { productId: v, price: editNumber(products.data?.find((x) => x.id === v)?.salePrice) })} />
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar{p && ` (stok ${num(p.stockQty)})`}</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat (₺)</label><input id={`p${l.key}`} inputMode="decimal" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <button className="icon-btn" aria-label="Satırı kaldır" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>×</button>
            </div>
          );
        })}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, emptyLine()])}>Ürün ekle</button></div>
      </Card>
      <Card><Facts items={[['Toplam (KDV hariç)', <b key="t">{money(total)}</b>]]} /></Card>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending} onClick={() => send.mutate({ path: '/invoices', body: { customerId, lines: parsed } }, { onSuccess: (i) => navigate(`/faturalar/${i.id}`, { replace: true }) })}>Taslak oluştur</button></div>
    </Page>
  );
}
