import { useState } from 'react';
import { FilterBox, groupBy } from '../filter';
import { EInvoiceCard } from './EInvoice';
import { Link, useParams } from 'react-router-dom';
import { type CodeOption, type Invoice, useDebounced, useGet, usePage, useSend, useMay } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, money, num, T, today } from '../format';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, type Paged, Row, Stat, Table, usePeriod, useSort, useSub } from '../ui';
import { PrintButton } from '../doc';
import { RecordSide } from './Collab';
import { InvoiceReturnsCard } from './Partials';

/** Ödeme durumu cari bakiyeden hesaplanır: tahsilat en eski faturadan düşülür. */
const pay = (i: Invoice): [string, string] => {
  if (i.status !== 'ISSUED') return i.status === 'DRAFT' ? ['Taslak', 'amber'] : ['İptal', 'gray'];
  if (i.openAmount <= 0) return ['Ödendi', 'green'];
  if (i.dueDate && i.dueDate < today()) return ['Gecikti', 'red'];
  return i.openAmount < i.payable ? ['Kısmen ödendi', 'blue'] : ['Ödeme bekliyor', 'blue'];
};
const PayBadge = ({ i }: { i: Invoice }) => <span className={`badge ${pay(i)[1]}`}>{pay(i)[0]}</span>;

export const InvoiceTable = ({ rows, hideCustomer, csv, group, paged }: { rows: Invoice[]; hideCustomer?: boolean; csv?: string; group?: (i: Invoice) => string; paged?: Paged<Invoice> }) => (
  <Table rows={rows} rowKey={(i) => i.id} to={(i) => `/faturalar/${i.id}`} faded={(i) => i.status === 'CANCELLED'} csv={csv} group={group} paged={paged} empty="Fatura yok."
    columns={[
      { head: 'Fatura no', cell: (i) => i.no ?? 'Taslak', text: (i) => i.no ?? 'Taslak', sort: (i) => i.no ?? '', sortKey: 'no' }, ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (i: Invoice) => i.customerTitle, text: (i: Invoice) => i.customerTitle, sort: (i: Invoice) => i.customerTitle, sortKey: 'customer' }]),
      { head: 'Kaynak', cell: (i) => <>{T[i.source]}<small>{i.sourceRef}</small></>, text: (i) => `${T[i.source]} ${i.sourceRef ?? ''}`, sort: (i) => i.source, sortKey: 'source' }, { head: 'Tarih', cell: (i) => day(i.issueDate), text: (i) => day(i.issueDate), sort: (i) => i.issueDate ?? '9', sortKey: 'date' }, { head: 'Vade', cell: (i) => day(i.dueDate), text: (i) => day(i.dueDate), sort: (i) => i.dueDate ?? '9', sortKey: 'due' },
      { head: 'Tutar', num: true, cell: (i) => money(i.payable), text: (i) => i.payable, sort: (i) => i.payable, sortKey: 'payable' }, { head: 'Kalan', num: true, cell: (i) => (i.openAmount > 0 ? money(i.openAmount) : '–'), text: (i) => i.openAmount, sort: (i) => i.openAmount, sortKey: 'open' }, { head: 'Durum', cell: (i) => <PayBadge i={i} />, text: (i) => pay(i)[0], sort: (i) => pay(i)[0] },
    ]}
    phone={(i) => ({ title: hideCustomer ? (i.no ?? 'Taslak') : i.customerTitle, sub: [!hideCustomer && (i.no ?? 'Taslak'), T[i.source], i.issueDate && day(i.issueDate)].filter(Boolean).join(', '), right: <>{money(i.payable)}<PayBadge i={i} /></> })} />
);

type F = 'hepsi' | 'acik' | 'geciken' | 'odenen' | 'taslak' | 'iptal';
interface InvoiceFacets { stats: { issued: number; issuedCount: number; open: number; overdue: number; openCount: number; overdueCount: number; draftCount: number }; months: { month: string; source: string; net: number }[]; groups?: Record<string, number> }

/** Faturalar: süzgeç, sıralama, özet kutuları ve aylık grafik sunucuda hesaplanır; kayıtlar sayfa sayfa gelir. */
export function Invoices() {
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [f, setF] = useState<F>('hepsi');
  const [source, setSource] = useState('');
  const [period, , periodExtra, range] = usePeriod();
  const [by, setBy] = useState('');
  const sorting = useSort();
  const page = usePage<Invoice, InvoiceFacets>('/invoices/page', { q: useDebounced(q), f, source, ...range, group: by, ...sorting.params });
  const st = page.facets?.stats;
  const months = [...new Set((page.facets?.months ?? []).map((m) => m.month))].sort();
  return (
    <Page title="Faturalar" action={<Link className="btn primary small" to="/satislar/yeni">Yeni satış</Link>}>
      <div className="stats"><Stat label="Kesilen" value={money(st?.issued ?? 0)} hint={`${st?.issuedCount ?? 0} fatura`} /><Stat label="Tahsil edilen" value={money((st?.issued ?? 0) - (st?.open ?? 0))} /><Stat label="Bekleyen" value={money(st?.open ?? 0)} /><Stat label="Geciken" value={money(st?.overdue ?? 0)} alert={(st?.overdueCount ?? 0) > 0} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Fatura no, müşteri, servis no ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['hepsi', 'Hepsi'], ['acik', 'Ödeme bekleyen', st?.openCount], ['geciken', 'Geciken', st?.overdueCount], ['odenen', 'Ödenen'], ['taslak', 'Taslak', st?.draftCount], ['iptal', 'İptal']] }, { label: 'Kaynak', value: source, onChange: setSource, options: [['', 'Tüm kaynaklar'], ...['SALE', 'SERVICE', 'CONTRACT'].map((v): [string, string] => [v, T[v]])] }, period, groupBy(by, setBy, [['musteri', 'Müşteriye göre'], ['kaynak', 'Kaynağa göre']])]}>{periodExtra}</FilterBox>
      <Loaded q={page.q}>{() => <InvoiceTable rows={page.rows} csv="faturalar" paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort, groupCount: by ? (i) => page.facets?.groups?.[by === 'musteri' ? String(i.customerId) : i.source] : undefined }}
        group={!by ? undefined : (i) => (by === 'musteri' ? i.customerTitle : T[i.source])} />}</Loaded>
      {months.length > 0 && <Card title="Aylara göre satış" sub="Seçili filtreye göre, son 24 ay, KDV hariç"><Chart series={['SALE', 'SERVICE', 'CONTRACT'].map((k, i) => ({ key: k, name: T[k], color: seriesColor(i) }))} format={money}
        data={months.map((m) => ({ label: monthLabel(m), title: monthLabel(m, true), values: Object.fromEntries(['SALE', 'SERVICE', 'CONTRACT'].map((k) => [k, page.facets!.months.filter((x) => x.month === m && x.source === k).reduce((t, x) => t + x.net, 0)])) }))} /></Card>}
    </Page>
  );
}

export function InvoicePage() {
  const { id } = useParams();
  const mayIssue = useMay('satis.fatura'), mayCollect = useMay('musteri.tahsilat');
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
    <Page title={i.no ?? 'Fatura taslağı'} sub={i.customerTitle} back="/faturalar" action={<><PayBadge i={i} /><PrintButton doc={{ kind: i.status === 'DRAFT' ? 'Fatura taslağı' : 'Fatura', no: i.no ?? 'Taslak', date: i.issueDate, extra: i.dueDate ? [['Vade', day(i.dueDate)]] : [], lines: i.lines, net: i.net, vat: i.vat, total: i.payable,
      totals: i.withheld ? [['KDV tevkifatı', -i.withheld]] : [], ref: { kind: 'INVOICE', id: i.id }, customer: { title: i.customerTitle, taxNo: i.customerTaxNo, taxOffice: i.customerTaxOffice, address: i.customerAddress } }} />{i.status === 'ISSUED' && i.openAmount > 0 && mayCollect && <Link className="btn small" to={`/musteriler/${i.customerId}?s=tahsilat&belge=INVOICE:${i.id}&tutar=${i.openAmount}`}>Tahsilat gir</Link>}{mayIssue && i.status === 'DRAFT' && <ConfirmButton className="btn small primary" label="Kesinleştir" confirm="Kesinleştir" disabled={send.isPending} onConfirm={() => act('issue')} question={`${money(i.payable)} tutarında fatura numaralanıp ${i.customerTitle} hesabına borç yazılacak.`} />}</>}>
      {!mayIssue && i.status === 'DRAFT' && <p className="who-note">Bu fatura taslaktır. Kesinleştirme yetkiniz yok; yetkili kullanıcı keser.</p>}
      <div className="grid main">
        <div className="stack">
        <Table rows={i.lines.map((l, n) => ({ ...l, n }))} rowKey={(l) => l.n} empty="Kalem yok."
          columns={[{ head: 'Kalem', cell: (l) => l.description }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => `${num(l.unitPrice)} ₺` }, { head: 'KDV', num: true, cell: (l) => `%${l.vatRate}` }, { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${num(l.unitPrice)} ₺, KDV %${l.vatRate}`, right: money(l.net) })} />
          <div className="grid two">
          <Card title="Toplam" action={i.status === 'DRAFT' && <button className="btn small quiet" onClick={() => open('tevkifat')}>Tevkifat</button>}>
            <dl className="facts total"><div><dt>Ara toplam</dt><dd>{money(i.net)}</dd></div><div><dt>KDV</dt><dd>{money(i.vat)}</dd></div>{i.withholdingCode && <div><dt>Tevkifat ({i.withholdingCode}, {i.withholdingTenths}/10)</dt><dd>−{money(i.withheld)}</dd></div>}<div><dt>Ödenecek</dt><dd>{money(i.payable)}</dd></div></dl>
          </Card>
          <Card title="Bilgiler"><Row to={`/musteriler/${i.customerId}`} title={i.customerTitle} sub={[i.customerTaxOffice, i.customerTaxNo].filter(Boolean).join(', ') || 'Müşteri kartını aç'} /><Facts items={[['Müşteri şubesi', i.siteName], ['Kaynak', [T[i.source], i.sourceRef].filter(Boolean).join(', ')], ['Tarih', i.issueDate && day(i.issueDate)], ['Vade', i.dueDate && day(i.dueDate)], ['Kalan borç', i.status === 'ISSUED' && money(i.openAmount)]]} /></Card>
          </div>
          <EInvoiceCard i={i} />
          <InvoiceReturnsCard invoiceId={i.id} issued={i.status === 'ISSUED'} />
          {i.status !== 'CANCELLED' && <div className="actions"><ConfirmButton className="btn danger" label={i.status === 'DRAFT' ? 'Taslağı iptal et' : 'İptal et'} confirm="İptal et" disabled={send.isPending} onConfirm={() => act('cancel')} question={i.status === 'DRAFT' ? 'Taslak iptal edilecek. Bağlı servis veya sözleşme yeniden faturalanabilir.' : `Fatura iptal edilecek; hesap ve stok ters kayıtla düzeltilecek.${i.payable - i.openAmount > 0 ? ` Bu faturanın ${money(i.payable - i.openAmount)} tutarı ödenmiş görünüyor: para iade edilmez, müşterinin alacağı olarak kalır. Fatura bir servis kaydından ya da satıştan geldiyse tahsilat o işe bağlanır ve yeniden faturalanınca yeni faturaya sayılır.` : ''}`} /></div>}
        </div>
        <RecordSide entity="INVOICE" id={i.id} />
      </div>
    </Page>
  );
}
