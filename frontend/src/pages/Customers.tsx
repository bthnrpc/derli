import { useState } from 'react';
import { FilterBox, groupBy } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type CodeOption, type Customer, type Device, type Given, type Invoice, type LedgerRow, type Me, type Settings, type TicketRow, useDefs, useGet, useSend } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, fold, money, num, T, today } from '../format';
import { Card, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, usePeriod, useSub, Tabs } from '../ui';
import { ExtraCard } from './Extra';
import { DeviceTable } from './Devices';
import { InvoiceTable } from './Invoices';
import { isOpen, TicketTable } from './Tickets';
import { linkOf, useCustomerDocs } from './customerDocs';
import { RecordPanel } from './Collab';

export function Customers() {
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState('');
  const [by, setBy] = useState('');
  const [group, setGroup] = useState('');
  const groups = useDefs('CUSTOMER_GROUP');
  const list = useGet<Customer[]>('/customers');
  const f = (params.get('f') ?? 'tumu') as 'tumu' | 'borclu' | 'gecikmis' | 'pasif';
  const test = { tumu: (c: Customer) => c.active, borclu: (c: Customer) => c.balance > 0, gecikmis: (c: Customer) => c.overdue > 0, pasif: (c: Customer) => !c.active };
  const base = (list.data ?? []).filter((c) => (!group || String(c.groupId) === group) && fold(`${c.title} ${c.phone ?? ''} ${c.taxNo ?? ''} ${c.city ?? ''}`).includes(fold(q)));
  return (
    <Page title="Müşteriler" action={<Link className="btn primary small" to="/musteriler/yeni">Yeni müşteri</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Ad, telefon, vergi no, şehir ara" groups={[{ label: 'Durum', value: f, onChange: (v: string) => setParams({ f: v }, { replace: true }), options: [['tumu', 'Tümü'], ['borclu', 'Borçlu', base.filter(test.borclu).length], ['gecikmis', 'Vadesi geçen', base.filter(test.gecikmis).length], ['pasif', 'Pasif']] }, groups.all.length > 0 && { label: 'Grup', value: group, onChange: setGroup, options: [['', 'Tüm gruplar'], ...groups.all.map((d): [string, string] => [String(d.id), d.name])] }, groupBy(by, setBy, [['sehir', 'Şehre göre'], ['grup', 'Gruba göre']])]} />
      <Loaded q={list}>
        {() => <Table rows={base.filter(test[f])} rowKey={(c) => c.id} to={(c) => `/musteriler/${c.id}`} faded={(c) => !c.active} csv="musteriler" group={!by ? undefined : (c) => (by === 'sehir' ? c.city ?? 'Şehir girilmemiş' : groups.all.find((d) => d.id === c.groupId)?.name ?? 'Grupsuz')} empty={q ? 'Eşleşen müşteri yok.' : 'Bu listede müşteri yok.'}
          columns={[
            { head: 'Müşteri', cell: (c) => c.title, text: (c) => c.title, sort: (c) => c.title }, { head: 'Telefon', cell: (c) => c.phone, text: (c) => c.phone ?? '' },
            { head: 'Şehir', cell: (c) => c.city, text: (c) => c.city ?? '', sort: (c) => c.city ?? '' }, { head: 'Grup', cell: (c) => groups.name(c.groupId), text: (c) => groups.name(c.groupId), sort: (c) => groups.name(c.groupId) },
            { head: 'Vadesi geçen', num: true, cell: (c) => (c.overdue > 0 ? <span className="neg">{money(c.overdue)}</span> : '–'), text: (c) => c.overdue, sort: (c) => c.overdue },
            { head: 'Bakiye', num: true, cell: (c) => money(c.balance), text: (c) => c.balance, sort: (c) => c.balance },
          ]}
          phone={(c) => ({ title: c.title, sub: [c.phone, c.city].filter(Boolean).join(', '), right: <>{money(c.balance)}{c.overdue > 0 && <small className="neg">{money(c.overdue)} gecikmiş</small>}</> })} />}
      </Loaded>
    </Page>
  );
}

export function NewCustomer() {
  const navigate = useNavigate();
  return <CustomerForm onClose={() => navigate('/musteriler')} onSaved={(c) => navigate(`/musteriler/${c.id}`, { replace: true })} />;
}

function CustomerForm({ customer, onClose, onSaved }: { customer?: Customer; onClose: () => void; onSaved: (c: Customer) => void }) {
  const codes = useGet<CodeOption[]>('/lookup/withholding-codes');
  const settings = useGet<Settings>('/settings');
  const groups = useDefs('CUSTOMER_GROUP');
  const send = useSend<Customer>('Müşteri kaydedildi');
  if (!codes.data || !settings.data || !groups.ready) return null;
  const fields: FieldSpec[] = [
    { name: 'title', label: 'Unvan veya ad soyad', required: true, section: 'İletişim' },
    { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
    { name: 'city', label: 'Şehir', half: true }, { name: 'district', label: 'İlçe', half: true }, { name: 'groupId', label: 'Grup', type: 'select', options: [{ value: '', label: 'Yok' }, ...groups.options], hint: 'Listeyi Ayarlar, Müşteriler bölümünden düzenlersiniz.' },
    { name: 'address', label: 'Adres', type: 'area' },
    { name: 'taxNo', label: 'Vergi veya TC no', half: true, section: 'Fatura ve ödeme' }, { name: 'taxOffice', label: 'Vergi dairesi', half: true },
    { name: 'paymentDays', label: 'Vade (gün)', type: 'int', required: true, half: true }, { name: 'creditLimit', label: 'Risk limiti (₺)', type: 'number', half: true, hint: 'Aşılırsa uyarılırsınız.' },
    { name: 'withholdingCode', label: 'Hizmet faturasında KDV tevkifatı', type: 'select', options: [{ value: '', label: 'Yok' }, ...codes.data.map((c) => ({ value: c.code, label: `${c.code}, ${c.tenths}/10, ${c.name}` }))] },
    { name: 'accountingCode', label: 'Muhasebe programındaki cari kodu', hint: 'Logo gibi programlara aktarım için. Kullanmıyorsanız boş bırakın.' },
    { name: 'note', label: 'Not', type: 'area' }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  return <FormPage title={customer ? 'Müşteriyi düzenle' : 'Yeni müşteri'} sub={customer?.title} fields={fields} initial={customer ?? { paymentDays: settings.data.paymentDays, active: true }} busy={send.isPending} onClose={onClose}
    onSubmit={(v) => send.mutate({ path: customer ? `/customers/${customer.id}` : '/customers', method: customer ? 'PUT' : 'POST', body: { ...v, groupId: v.groupId ? Number(v.groupId) : null } }, { onSuccess: onSaved })} />;
}

type Tab = 'ozet' | 'verilen' | 'alinan' | 'hareket' | 'fatura' | 'servis' | 'cihaz';
export function CustomerPage({ me }: { me: Me }) {
  const { id } = useParams();
  const [satis, servis] = [me.modules.includes('satis'), me.modules.includes('servis')];
  const q = useGet<Customer>(`/customers/${id}`);
  const ledger = useGet<LedgerRow[]>(`/customers/${id}/ledger`);
  const given = useGet<Given[]>(`/customers/${id}/given`);
  const devices = useGet<Device[]>(`/devices?customerId=${id}`, servis);
  const tickets = useGet<TicketRow[]>(`/tickets?customerId=${id}`, servis);
  const invoices = useGet<Invoice[]>(`/invoices?customerId=${id}`, satis);
  const methods = useDefs('PAYMENT_METHOD');
  const groups = useDefs('CUSTOMER_GROUP');
  const docs = useCustomerDocs(Number(id) || null);
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const send = useSend('Tahsilat kaydedildi');
  const c = q.data;
  if (!c) return <Page title="Müşteri" back="/musteriler"><Loaded q={q}>{() => null}</Loaded></Page>;
  if (sub === 'duzenle') return <CustomerForm customer={c} onClose={() => open(null)} onSaved={() => open(null)} />;
  if (sub === 'tahsilat') {
    const wanted = params.get('belge') ?? '';
    return <FormPage key={docs.length} title="Tahsilat gir" sub={`${c.title}, bakiye ${money(c.balance)}`} busy={send.isPending} onClose={() => open(null)}
      initial={{ date: today(), amount: Number(params.get('tutar')) || (c.balance > 0 ? c.balance : null), link: docs.some((x) => x.value === wanted) ? wanted : '' }}
      fields={[{ name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }, { name: 'methodId', label: 'Ödeme yöntemi', type: 'select', required: true, options: methods.options },
        { name: 'link', label: 'Hangi fatura ya da iş için?', type: 'select', options: docs, hint: 'Seçerseniz tahsilat o faturayı, satışı ya da servis işini kapatır. Henüz faturalanmamış iş seçilirse ön ödeme olur, fatura kesilince ona sayılır.' }, { name: 'note', label: 'Not' }]}
      extra={<p className="muted">Çek ya da senet aldıysanız <Link className="link-text" to={`/cekler?s=yeni&musteri=${c.id}${wanted ? `&belge=${wanted}` : ''}`}>çek ve senet girişinden</Link> kaydedin; orada da aynı faturaya ya da işe bağlanır.</p>}
      onSubmit={(v) => send.mutate({ path: `/customers/${c.id}/payments`, body: { amount: v.amount, date: v.date, note: v.note, methodId: Number(v.methodId), ...linkOf(v.link) } }, { onSuccess: () => open(null) })} />;
  }

  const tab = (params.get('t') ?? 'ozet') as Tab;
  const tabs: [Tab, string, number?][] = [['ozet', 'Özet'], ['verilen', 'Verilenler', given.data?.length], ['alinan', 'Alınanlar', ledger.data?.filter((l) => l.credit > 0 && l.type !== 'INVOICE_CANCEL').length], ['hareket', 'Hesap hareketleri'],
    ...(satis ? [['fatura', 'Faturalar', invoices.data?.length] as [Tab, string, number?]] : []), ...(servis ? [['servis', 'Servis', tickets.data?.length], ['cihaz', 'Cihazlar', devices.data?.length]] as [Tab, string, number?][] : [])];
  const year = today().slice(0, 4);
  const bought = (given.data ?? []).filter((g) => g.date.startsWith(year)).reduce((s, g) => s + g.amount, 0);
  return (
    <Page title={c.title} sub={[groups.name(c.groupId), c.city].filter(Boolean).join(', ')} back="/musteriler" action={<>
      {c.phone && <a className="btn small" href={`tel:${c.phone.replace(/[^\d+]/g, '')}`}>Ara</a>}
      {servis && <Link className="btn small" to={`/servis/yeni?musteri=${c.id}`}>Servis aç</Link>}
      {satis && <Link className="btn small" to={`/satislar/yeni?musteri=${c.id}`}>Satış yap</Link>}
      <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button><button className="btn small primary" onClick={() => open('tahsilat')}>Tahsilat gir</button></>}>
      <div className="stats">
        <Stat label={c.balance < 0 ? 'Müşteri alacaklı' : 'Bakiye'} value={money(Math.abs(c.balance))} />
        <Stat label="Vadesi geçen" value={money(c.overdue)} alert={c.overdue > 0} />
        <Stat label={`${year} alışverişi`} value={money(bought)} hint="KDV hariç" />
        {servis && <Stat label="Açık servis" value={(tickets.data ?? []).filter(isOpen).length} />}
        {c.creditLimit != null && <Stat label="Risk limiti" value={money(c.creditLimit)} alert={c.balance > c.creditLimit} hint={c.balance > c.creditLimit ? 'Aşıldı' : `${money(c.creditLimit - c.balance)} kaldı`} />}
      </div>
      <Tabs value={tab} onChange={(v) => setParams({ t: v }, { replace: true })} options={tabs} />
      {tab === 'ozet' && (
        <div className="grid main">
          <div className="stack">
            <Card title="Verilen ve alınan" sub="Son 12 ay: kesilen faturalar ve yapılan ödemeler"><Loaded q={ledger}>{(l) => <Flow rows={l} />}</Loaded></Card>
            <TopGiven rows={given.data ?? []} />
          </div>
          <div className="stack"><ExtraCard entity="CUSTOMER" id={c.id} /><RecordPanel entity="CUSTOMER" id={c.id} /><Card title="Bilgiler"><Facts items={[['Telefon', c.phone], ['E-posta', c.email], ['Adres', c.address], ['Vergi no', c.taxNo], ['Vergi dairesi', c.taxOffice], ['Vade', `${c.paymentDays} gün`], ['Tevkifat kodu', c.withholdingCode], ['Cari kodu', c.accountingCode], ['Not', c.note]]} /></Card></div>
        </div>
      )}
      {tab === 'verilen' && <Loaded q={given}>{(r) => <GivenList rows={r} />}</Loaded>}
      {tab === 'alinan' && <Loaded q={ledger}>{(r) => <LedgerList rows={r.filter((l) => l.credit > 0 && l.type !== 'INVOICE_CANCEL')} name="alinanlar" received />}</Loaded>}
      {tab === 'hareket' && <Loaded q={ledger}>{(r) => <LedgerList rows={r} name="hesap-hareketleri" />}</Loaded>}
      {tab === 'fatura' && <Loaded q={invoices}>{(r) => <InvoiceTable rows={r} hideCustomer />}</Loaded>}
      {tab === 'servis' && <Loaded q={tickets}>{(r) => <TicketTable rows={r} hideCustomer />}</Loaded>}
      {tab === 'cihaz' && <><div className="actions"><Link className="btn" to={`/cihazlar/yeni?musteri=${c.id}`}>Cihaz ekle</Link></div><Loaded q={devices}>{(r) => <DeviceTable rows={r} hideCustomer />}</Loaded></>}
    </Page>
  );
}

function Flow({ rows }: { rows: LedgerRow[] }) {
  const now = new Date();
  const months = Array.from({ length: 12 }, (_, i) => new Date(now.getFullYear(), now.getMonth() - 11 + i, 1)).map((d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`);
  const data = months.map((m) => {
    const r = rows.filter((l) => l.date.startsWith(m));
    const sum = (types: string[], f: (l: LedgerRow) => number) => r.filter((l) => types.includes(l.type)).reduce((s, l) => s + f(l), 0);
    return { label: monthLabel(m), title: monthLabel(m, true), values: { v: Math.max(0, sum(['INVOICE'], (l) => l.debit) - sum(['INVOICE_CANCEL'], (l) => l.credit)), a: Math.max(0, sum(['PAYMENT', 'CHEQUE'], (l) => l.credit) - sum(['CHEQUE_RETURN'], (l) => l.debit)) } };
  });
  return <Chart kind="group" series={[{ key: 'v', name: 'Faturalanan', color: seriesColor(0) }, { key: 'a', name: 'Ödenen', color: seriesColor(2) }]} format={money} data={data} />;
}

function TopGiven({ rows }: { rows: Given[] }) {
  const by = new Map<string, { qty: number; amount: number; unit: string; last: string }>();
  for (const g of rows.filter((x) => x.source !== 'CONTRACT')) {
    const name = g.name.startsWith('Servis işçiliği') ? 'Servis işçiliği' : g.name;
    const x = by.get(name) ?? { qty: 0, amount: 0, unit: g.unit, last: g.date };
    by.set(name, { qty: x.qty + g.qty, amount: x.amount + g.amount, unit: g.unit, last: x.last > g.date ? x.last : g.date });
  }
  const top = [...by.entries()].sort((a, b) => b[1].amount - a[1].amount).slice(0, 6);
  return <Card title="En çok aldıkları">{top.length ? top.map(([n, x]) => <Row key={n} title={n} sub={`Toplam ${num(x.qty)} ${x.unit}, son ${day(x.last)}`} right={money(x.amount)} />) : <p className="muted">Henüz bir şey verilmedi.</p>}</Card>;
}

function GivenList({ rows }: { rows: Given[] }) {
  const [q, setQ] = useState('');
  const [source, setSource] = useState('');
  const [period, inPeriod, periodExtra] = usePeriod();
  const shown = rows.filter((g) => (!source || g.source === source) && inPeriod(g.date) && fold(`${g.name} ${g.document}`).includes(fold(q)));
  return (
    <>
      <FilterBox inline q={q} onQ={setQ} placeholder="Ürün, belge no ara" groups={[{ label: 'Kaynak', value: source, onChange: setSource, options: [['', 'Hepsi'], ...['SALE', 'SERVICE', 'CONTRACT', 'FREE'].map((v): [string, string] => [v, T[v]])] }, period]}>{periodExtra}<b>{money(shown.reduce((s, g) => s + g.amount, 0))}</b></FilterBox>
      <Table rows={shown} rowKey={(g) => `${g.document}-${g.name}-${g.qty}-${rows.indexOf(g)}`} to={(g) => (g.invoiceId ? `/faturalar/${g.invoiceId}` : `/servis/${g.ticketId}`)} csv="verilenler" empty="Bu aralıkta verilen bir şey yok."
        columns={[
          { head: 'Ürün veya hizmet', cell: (g) => g.name, text: (g) => g.name, sort: (g) => g.name }, { head: 'Tarih', cell: (g) => day(g.date), text: (g) => day(g.date), sort: (g) => g.date },
          { head: 'Kaynak', cell: (g) => <span className={`badge ${g.source === 'FREE' ? 'green' : 'gray'}`}>{T[g.source]}</span>, text: (g) => T[g.source], sort: (g) => g.source }, { head: 'Belge', cell: (g) => g.document, text: (g) => g.document },
          { head: 'Miktar', num: true, cell: (g) => `${num(g.qty)} ${g.unit}`, text: (g) => g.qty, sort: (g) => g.qty }, { head: 'Tutar', num: true, cell: (g) => (g.source === 'FREE' ? '–' : money(g.amount)), text: (g) => g.amount, sort: (g) => g.amount },
        ]}
        phone={(g) => ({ title: g.name, sub: `${day(g.date)}, ${g.document}`, right: <>{g.source === 'FREE' ? 'Ücretsiz' : money(g.amount)}<small>{num(g.qty)} {g.unit}</small></> })} />
    </>
  );
}

function LedgerList({ rows, name, received }: { rows: LedgerRow[]; name: string; received?: boolean }) {
  const [q, setQ] = useState('');
  const [period, inPeriod, periodExtra] = usePeriod();
  const label = (l: LedgerRow) => l.method ?? T[l.type];
  const shown = rows.filter((l) => inPeriod(l.date) && fold(`${label(l)} ${l.reference ?? ''} ${l.note ?? ''}`).includes(fold(q)));
  return (
    <>
      <FilterBox inline q={q} onQ={setQ} placeholder="Belge, not, yöntem ara" groups={[period]}>{periodExtra}{received && <b>{money(shown.reduce((s, l) => s + l.credit, 0))}</b>}</FilterBox>
      <Table rows={shown} rowKey={(l) => l.id} csv={name} empty="Bu aralıkta hareket yok."
        columns={[
          { head: 'İşlem', cell: (l) => label(l), text: label, sort: label }, { head: 'Tarih', cell: (l) => day(l.date), text: (l) => day(l.date), sort: (l) => l.date },
          { head: 'Belge / not', cell: (l) => [l.reference, l.note].filter(Boolean).join(', '), text: (l) => [l.reference, l.note].filter(Boolean).join(', ') },
          ...(received ? [] : [{ head: 'Borç', num: true, cell: (l: LedgerRow) => (l.debit ? money(l.debit) : ''), text: (l: LedgerRow) => l.debit, sort: (l: LedgerRow) => l.debit }]),
          { head: received ? 'Tutar' : 'Alacak', num: true, cell: (l) => (l.credit ? money(l.credit) : ''), text: (l) => l.credit, sort: (l) => l.credit },
          ...(received ? [] : [{ head: 'Bakiye', num: true, cell: (l: LedgerRow) => money(l.balance), text: (l: LedgerRow) => l.balance }]),
        ]}
        phone={(l) => ({ title: label(l), sub: [day(l.date), l.reference, l.note].filter(Boolean).join(', '), right: <>{!received && (l.debit > 0 ? '+' : '−')}{money(l.debit || l.credit)}{!received && <small>Bakiye {money(l.balance)}</small>}</> })} />
    </>
  );
}
