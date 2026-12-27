import { useState } from 'react';
import { FilterBox, groupBy } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Age, type CodeOption, type Customer, type CustomerContact, type CustomerSite, type Device, type FirmGroup, type Given, type Invoice, type LedgerRow, type Me, type Option, type Settings, type TicketRow, useDebounced, useDefs, useGet, usePage, useSend, useMay } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { type StatementData, PrintButton } from '../doc';
import { day, fold, money, num, T, today } from '../format';
import { Dropdown } from '../select';
import { ActIcon, Card, Chips, ConfirmButton, DateRange, Facts, type FieldSpec, FormPage, isNew, Loaded, Page, rangeText, Row, Stat, Table, usePeriod, useSort, useSub, Tabs } from '../ui';
import { ExtraCard, useExtraFields } from './Extra';
import { DeviceTable } from './Devices';
import { InvoiceTable } from './Invoices';
import { TicketTable } from './Tickets';
import { linkOf, useCustomerDocs } from './customerDocs';
import { RecordSide } from './Collab';
import { PartnerCard, PriceListPicker } from './Partials';
import { PortalCard } from './Portal';

/** Picker'da yazılıp eklenen ya da listeden seçilen ad: "new:Ad" ve "n:Ad" yalnızca adı verir. */
const plain = (v: unknown) => (v == null ? null : String(v).replace(/^(new|n):/, ''));

/** Müşteriler: arama, süzgeç, sıralama ve gruplama sunucuda yapılır, kayıtlar sayfa sayfa gelir. */
export function Customers() {
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [by, setBy] = useState('');
  const [group, setGroup] = useState('');
  const [firm, setFirm] = useState('');
  const [source, setSource] = useState('');
  const groups = useDefs('CUSTOMER_GROUP');
  const sources = useDefs('CUSTOMER_SOURCE');
  const firms = useGet<FirmGroup[]>('/customers/groups').data ?? [];
  const extra = useExtraFields('CUSTOMER');
  // Bakiye, gecikmiş borç ve borca göre süzgeçler "hesap hareketlerini görür" izni ister
  const cari = useMay('musteri.cari');
  const sorting = useSort();
  const f = (params.get('f') ?? 'tumu') as 'tumu' | 'borclu' | 'gecikmis' | 'pasif';
  const yas = params.get('yas') ?? '';
  // Son hareketin serbest tarih aralığı ve en az borç: hazır dilimlere sığmayan her soru için
  const [sonFrom, setSonFrom] = useState(params.get('sonFrom') ?? '');
  const [sonTo, setSonTo] = useState(params.get('sonTo') ?? '');
  const [minBorc, setMinBorc] = useState(params.get('minBorc') ?? '');
  const custom = yas === 'tarih';
  // Kancalar her çizimde aynı sırayla çağrılmalı: koşulun içinde çağrılırsa seçenek değişince sayfa çöker
  const search = useDebounced(q);
  const minDebt = useDebounced(minBorc);
  const go = (next: Record<string, string>) => setParams(Object.fromEntries(Object.entries({ f, yas, ...next }).filter(([, v]) => v && v !== 'tumu')), { replace: true });
  const page = usePage<Customer, { counts: { borclu: number; gecikmis: number }; ages?: Age[]; sums?: { balance: number; overdue: number }; groups?: Record<string, number> }>('/customers/page', { q: search, f, yas: custom ? '' : yas, sonFrom: custom ? sonFrom : '', sonTo: custom ? sonTo : '', minBorc: custom ? minDebt : '', type: group, firm, source, group: by, ...sorting.params, ...extra.params });
  const counts = page.facets?.counts;
  const groupOf = (c: Customer) => ({ sehir: c.city ?? 'Şehir girilmemiş', tur: groups.name(c.groupId) || 'Türü yok', firma: c.firmGroupName ?? 'Gruba bağlı değil', edinme: sources.name(c.sourceId) || 'Belirtilmemiş',
    referans: c.referrerName ?? 'Referansı yok', personel: c.wonByName ?? 'Personel yazılmamış' })[by] ?? extra.groupOf(by, c.id, page.extras) ?? '';
  const raw = (c: Customer) => extra.rawOf(by, c.id, page.extras) ?? ({ sehir: c.city ?? '', tur: String(c.groupId ?? ''), firma: String(c.firmGroupId ?? ''), edinme: String(c.sourceId ?? ''), referans: c.referrerName ?? '', personel: String(c.wonById ?? '') })[by] ?? '';
  return (
    <Page title="Müşteriler" action={<Link className="btn primary small" to="/musteriler/yeni">Yeni müşteri</Link>}
      totals={cari ? [['Müşteri', num(page.total)], ['Bakiye', money(page.facets?.sums?.balance ?? 0)], ['Vadesi geçen', money(page.facets?.sums?.overdue ?? 0), (page.facets?.sums?.overdue ?? 0) > 0]] : [['Müşteri', num(page.total)]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Ad, bilinen ad, telefon, vergi no, şehir ara" groups={[
        { label: 'Durum', value: f, onChange: (v: string) => go({ f: v }), options: cari ? [['tumu', 'Tümü'], ['borclu', 'Borçlu', counts?.borclu], ['gecikmis', 'Vadesi geçen', counts?.gecikmis], ['pasif', 'Pasif']] : [['tumu', 'Tümü'], ['pasif', 'Pasif']] },
        cari && { label: 'Borcun yaşı', value: yas, onChange: (v: string) => go({ yas: v }), options: [['', 'Hepsi'], ...(page.facets?.ages ?? []).map((a): [string, string, number?] => [a.key, a.label, a.count]), ['tarih', 'Tarih ve tutar seç']],
          // Serbest aralık: son hareketin tarihi ve en az borç; panelin içinde, seçenek seçilince açılır
          extra: custom && <><DateRange label="Son hareket" from={sonFrom} to={sonTo} onFrom={setSonFrom} onTo={setSonTo} /><label><span>En az borç (₺)</span><input inputMode="decimal" value={minBorc} onChange={(e) => setMinBorc(e.target.value.replace(',', '.'))} /></label></>,
          tag: custom ? [sonFrom || sonTo ? rangeText(sonFrom, sonTo) : '', minBorc ? `en az ${money(Number(minBorc) || 0)}` : ''].filter(Boolean).join(', ') || 'Tarih ve tutar seç' : undefined },
        groups.all.length > 0 && { label: 'Müşteri türü', value: group, onChange: setGroup, options: [['', 'Tüm türler'], ...groups.all.map((d): [string, string] => [String(d.id), d.name])] },
        firms.length > 0 && { label: 'Firma grubu', value: firm, onChange: setFirm, options: [['', 'Tüm firma grupları'], ...firms.map((g): [string, string] => [String(g.id), g.name])] },
        sources.all.length > 0 && { label: 'Edinme şekli', value: source, onChange: setSource, options: [['', 'Hepsi'], ...sources.all.map((d): [string, string] => [String(d.id), d.name])] },
        ...extra.groups,
        groupBy(by, setBy, [['sehir', 'Şehre göre'], ['tur', 'Müşteri türüne göre'], ['firma', 'Firma grubuna göre'], ['edinme', 'Edinme şekline göre'], ['referans', 'Referans edene göre'], ['personel', 'Kazandıran personele göre'], ...extra.groupOptions])]} />
      <Loaded q={page.q}>
        {() => <Table rows={page.rows} rowKey={(c) => c.id} to={(c) => `/musteriler/${c.id}`} faded={(c) => !c.active} csv="musteriler" group={!by ? undefined : groupOf} empty={q ? 'Eşleşen müşteri yok.' : 'Bu listede müşteri yok.'}
          paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort, groupCount: by ? (c) => page.facets?.groups?.[raw(c)] : undefined }}
          columns={[
            { head: 'Müşteri', cell: (c) => <>{c.title}{c.alias && <small>{c.alias}</small>}</>, text: (c) => (c.alias ? `${c.title} (${c.alias})` : c.title), sortKey: 'title' }, { head: 'Telefon', cell: (c) => c.phone, text: (c) => c.phone ?? '' },
            { head: 'Şehir', cell: (c) => c.city, text: (c) => c.city ?? '', sortKey: 'city' },
            { head: 'Firma grubu', cell: (c) => c.firmGroupName && <Link className="link-plain" to={`/musteriler/grup/${c.firmGroupId}`}>{c.firmGroupName}</Link>, text: (c) => c.firmGroupName ?? '', sortKey: 'firm' },
            { head: 'Tür', cell: (c) => groups.name(c.groupId), text: (c) => groups.name(c.groupId), sortKey: 'type' },
            { head: 'Edinme', cell: (c) => sources.name(c.sourceId), text: (c) => sources.name(c.sourceId), sortKey: 'source' },
            ...extra.columns(page.extras),
            ...(cari ? [{ head: 'Son hareket', cell: (c: Customer) => (c.lastMove ? day(c.lastMove) : ''), text: (c: Customer) => c.lastMove ?? '', sortKey: 'last' }] : []),
            ...(cari ? [{ head: 'Vadesi geçen', num: true, cell: (c: Customer) => (c.overdue > 0 ? <span className="neg">{money(c.overdue)}</span> : '–'), text: (c: Customer) => c.overdue, sortKey: 'overdue' },
            { head: 'Bakiye', num: true, cell: (c: Customer) => money(c.balance), text: (c: Customer) => c.balance, sortKey: 'balance' }] : []),
          ]}
          phone={(c) => ({ title: c.title, sub: [c.alias, c.phone, c.city, c.firmGroupName].filter(Boolean).join(', '), right: cari && <>{money(c.balance)}{c.overdue > 0 && <small className="neg">{money(c.overdue)} gecikmiş</small>}</> })} />}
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
  const sources = useDefs('CUSTOMER_SOURCE');
  const firms = useGet<FirmGroup[]>('/customers/groups');
  const others = useGet<Option[]>('/lookup/customers');
  const names = useGet<string[]>('/customers/referrers');
  const people = useGet<{ id: number; name: string; active: boolean }[]>('/people');
  const send = useSend<Customer>('Müşteri kaydedildi');
  if (!codes.data || !settings.data || !groups.ready || !firms.data || !others.data || !names.data || !people.data) return null;
  // Edinme şeklinin davranışı neyin sorulacağını belirler: referans eden ya da müşteriyi kazandıran personel
  const asks = (v: Record<string, unknown>) => sources.get(v.sourceId as string)?.behavior;
  const fields: FieldSpec[] = [
    { name: 'title', label: 'Unvan veya ad soyad', required: true, section: 'İletişim' },
    { name: 'alias', label: 'Bilinen ad', hint: 'Müşteriyi günlük işte hangi adla tanıyorsanız. Faturadaki unvan farklıysa yazın; aramada bu adla da bulunur.' },
    { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
    { name: 'city', label: 'Şehir', half: true }, { name: 'district', label: 'İlçe', half: true },
    { name: 'address', label: 'Adres', type: 'area', hint: 'Firmanın başka adreste şubesi varsa kaydettikten sonra müşteri sayfasındaki Şubeler bölümünden eklersiniz.' },
    { name: 'firmGroup', label: 'Firma grubu', type: 'pick', pick: firms.data.map((g) => ({ id: g.id, label: g.name, hint: `${g.count} firma` })), create: 'Yeni grup', section: 'Sınıflandırma',
      hint: 'Aynı sahibin ayrı vergi numaralı firmalarını bir arada görmek için. Listede yoksa adını yazıp ekleyin; diğer firmada aynı grubu seçersiniz.' },
    { name: 'groupId', label: 'Müşteri türü', type: 'select', half: true, options: [{ value: '', label: 'Yok' }, ...groups.options] },
    { name: 'sourceId', label: 'Edinme şekli', type: 'select', half: true, options: [{ value: '', label: 'Belirtilmemiş' }, ...sources.options] },
    { name: 'referrer', label: 'Referans eden', type: 'pick', create: 'Yeni ad', show: (v) => asks(v) === 'REFERRAL', hint: 'Müşterinizse listeden seçin; değilse adını yazın, sonraki sefer listede çıkar.',
      pick: [...others.data.filter((o) => o.id !== customer?.id).map((o) => ({ id: o.id as number | string, label: o.label, hint: 'Müşteri' })), ...names.data.map((n) => ({ id: `n:${n}`, label: n }))] },
    { name: 'wonById', label: 'Müşteriyi kazandıran personel', type: 'pick', show: (v) => asks(v) === 'STAFF', pick: people.data.filter((p) => p.active || p.id === customer?.wonById).map((p) => ({ id: p.id, label: p.name })) },
    { name: 'taxNo', label: 'Vergi veya TC no', half: true, section: 'Fatura ve ödeme' }, { name: 'taxOffice', label: 'Vergi dairesi', half: true },
    { name: 'paymentDays', label: 'Vade (gün)', type: 'int', required: true, half: true }, { name: 'creditLimit', label: 'Risk limiti (₺)', type: 'number', half: true, hint: 'Aşılırsa uyarılırsınız.' },
    { name: 'withholdingCode', label: 'Hizmet faturasında KDV tevkifatı', type: 'select', options: [{ value: '', label: 'Yok' }, ...codes.data.map((c) => ({ value: c.code, label: `${c.code}, ${c.tenths}/10, ${c.name}` }))] },
    { name: 'accountingCode', label: 'Muhasebe programındaki cari kodu', hint: 'Logo gibi programlara aktarım için. Kullanmıyorsanız boş bırakın.' },
    { name: 'note', label: 'Not', type: 'area' }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  const initial = customer ? { ...customer, firmGroup: customer.firmGroupId, referrer: customer.referrerId ?? (customer.referrerName ? `n:${customer.referrerName}` : null) } : { paymentDays: settings.data.paymentDays, active: true };
  return <FormPage title={customer ? 'Müşteriyi düzenle' : 'Yeni müşteri'} sub={customer?.title} fields={fields} initial={initial} busy={send.isPending} onClose={onClose}
    onSubmit={({ firmGroup, referrer, ...v }) => send.mutate({ path: customer ? `/customers/${customer.id}` : '/customers', method: customer ? 'PUT' : 'POST', body: { ...v, groupId: v.groupId ? Number(v.groupId) : null, sourceId: v.sourceId ? Number(v.sourceId) : null,
      firmGroupId: typeof firmGroup === 'number' ? firmGroup : null, firmGroupName: isNew(firmGroup) ? plain(firmGroup) : null,
      referrerId: typeof referrer === 'number' ? referrer : null, referrerName: typeof referrer === 'string' ? plain(referrer) : null, wonById: v.wonById ?? null } }, { onSuccess: onSaved })} />;
}

type Tab = 'ozet' | 'verilen' | 'alinan' | 'hareket' | 'fatura' | 'servis' | 'cihaz';
export function CustomerPage({ me }: { me: Me }) {
  const { id } = useParams();
  const [satis, servis] = [me.modules.includes('satis'), me.modules.includes('servis')];
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const tab = (params.get('t') ?? 'ozet') as Tab;
  // KURAL: sayfa açılırken yalnızca kart ve özet istenir; her sekmenin listesi o sekme açılınca yüklenir, formların verisi form açılınca
  const cari = useMay('musteri.cari'), tahsil = useMay('musteri.tahsilat'), devir = useMay('musteri.devir');
  const main = !sub && tab === 'ozet';
  const q = useGet<Customer>(`/customers/${id}`);
  const summary = useGet<Summary>(`/customers/${id}/summary`);
  const ledger = useGet<LedgerRow[]>(`/customers/${id}/ledger`, tab === 'alinan' || tab === 'hareket' || ((sub ?? '').startsWith('devir:') && sub !== 'devir:yeni'));
  const given = useGet<Given[]>(`/customers/${id}/given`, tab === 'verilen');
  const sites = useGet<CustomerSite[]>(`/customers/${id}/sites`, main || (sub ?? '').startsWith('sube') || (sub ?? '').startsWith('kisi'));
  const contacts = useGet<CustomerContact[]>(`/customers/${id}/contacts`, main || (sub ?? '').startsWith('kisi'));
  const referredTo = useGet<{ id: number; title: string; city: string | null }[]>(`/customers/${id}/referred`, main);
  const methods = useDefs('PAYMENT_METHOD');
  const groups = useDefs('CUSTOMER_GROUP');
  const sources = useDefs('CUSTOMER_SOURCE');
  const docs = useCustomerDocs(Number(id) || null, sub === 'tahsilat');
  const accounts = useGet<string[]>(`/customers/${id}/sender-accounts`, sub === 'tahsilat');
  const send = useSend('Kaydedildi');
  const c = q.data;
  if (!c) return <Page title="Müşteri" back="/musteriler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const close = { onSuccess: () => open(null) };
  if (sub === 'duzenle') return <CustomerForm customer={c} onClose={() => open(null)} onSaved={() => open(null)} />;
  if (sub === 'ekstre') return <StatementPage c={c} onClose={() => open(null)} />;
  if (sub === 'tahsilat') {
    const wanted = params.get('belge') ?? '';
    return <FormPage key={`${docs.length}-${accounts.data?.length}`} title="Tahsilat gir" sub={`${c.title}, bakiye ${money(c.balance)}`} busy={send.isPending} onClose={() => open(null)}
      initial={{ date: today(), amount: Number(params.get('tutar')) || (c.balance > 0 ? c.balance : null), link: docs.some((x) => x.value === wanted) ? wanted : '' }}
      fields={[{ name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true },
        { name: 'note', label: 'Açıklama', hint: 'Tahsilatla ilgili not: kim getirdi, ne için ödendi gibi. Hesap hareketlerinde ve ekstrede görünür.' },
        { name: 'methodId', label: 'Ödeme yöntemi', type: 'select', required: true, options: methods.options },
        { name: 'senderAccount', label: 'Gönderen hesap / IBAN', type: 'pick', create: 'Yeni hesap', pick: (accounts.data ?? []).map((a) => ({ id: a, label: a })), show: (v) => methods.get(v.methodId)?.cash !== true,
          hint: 'Paranın geldiği banka hesabı. Bir kez yazılır, sonraki tahsilatta listeden seçilir.' },
        { name: 'link', label: 'Hangi fatura ya da iş için?', type: 'select', options: docs, hint: 'Seçerseniz tahsilat o faturayı, satışı ya da servis işini kapatır. Henüz faturalanmamış iş seçilirse ön ödeme olur, fatura kesilince ona sayılır.' }]}
      extra={<p className="muted">Çek ya da senet aldıysanız <Link className="link-text" to={`/cekler?s=yeni&musteri=${c.id}${wanted ? `&belge=${wanted}` : ''}`}>çek ve senet girişinden</Link> kaydedin; orada da aynı faturaya ya da işe bağlanır.</p>}
      onSubmit={(v) => send.mutate({ path: `/customers/${c.id}/payments`, body: { amount: v.amount, date: v.date, note: v.note, methodId: Number(v.methodId), senderAccount: plain(v.senderAccount), ...linkOf(v.link) } }, close)} />;
  }
  if (sub === 'iade')
    return <FormPage title="Para iadesi" sub={`${c.title}, ${c.balance < 0 ? `alacağı ${money(-c.balance)}` : `bakiye ${money(c.balance)}`}`} submit="İadeyi kaydet" busy={send.isPending} onClose={() => open(null)}
      initial={{ date: today(), amount: c.balance < 0 ? -c.balance : null }}
      fields={[{ name: 'amount', label: 'İade edilen tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true },
        { name: 'methodId', label: 'Nereden ödendi?', type: 'select', required: true, options: methods.options, hint: 'Para bu yöntemin bağlı olduğu kasa ya da banka hesabından çıkar.' }, { name: 'note', label: 'Açıklama' }]}
      extra={<p className="muted">Fatura iptalinden ya da fazla ödemeden kalan alacak müşteriye geri ödendiğinde kullanılır. Yanlış girilmiş bir tahsilatı düzeltmek için iade değil, o tahsilatın sayfasındaki "Tahsilatı iptal et" kullanılır.</p>}
      onSubmit={(v) => send.mutate({ path: `/customers/${c.id}/refunds`, body: { ...v, methodId: Number(v.methodId) } }, close)} />;
  const [kind, key] = (sub ?? '').split(':');
  if (kind === 'devir') {
    // Devir: programdan önceki borç ve tahsilat, kendi tarihiyle. Kasaya ve bankaya yazılmaz; yanlış girilen satır yerinde düzeltilir ya da silinir
    const d = ledger.data?.find((x) => String(x.id) === key && x.type === 'CARRY');
    if (key !== 'yeni' && !d) return <Page title="Devir hareketi" onBack={() => open(null)}><Loaded q={ledger}>{() => <p className="hint">Devir hareketi bulunamadı.</p>}</Loaded></Page>;
    return <FormPage key={key} title={d ? 'Devir hareketini düzelt' : 'Devir hareketi ekle'} sub={`${c.title}, bakiye ${money(c.balance)}`} busy={send.isPending} onClose={() => open(null)}
      initial={d ? { date: d.date, debit: d.debit || null, credit: d.credit || null, note: d.note } : { date: today() }}
      fields={[{ name: 'date', label: 'Tarih', type: 'date', required: true, hint: 'İşlemin eski defterdeki tarihi.' },
        { name: 'debit', label: 'Borç (₺)', type: 'number', half: true, hint: 'Müşteriye yazılan tutar.' }, { name: 'credit', label: 'Tahsilat (₺)', type: 'number', half: true, hint: 'Müşterinin ödediği tutar.' },
        { name: 'note', label: 'Açıklama', type: 'area', hint: 'Ne verildi, ne için ödendi. Hesap hareketlerinde ve ekstrede görünür.' }]}
      extra={<>
        <p className="muted">Devir, programa geçmeden önceki borç ve tahsilatları müşterinin hesabına işlemek içindir: kasaya ve bankaya yazılmaz, stoktan düşmez, fatura oluşturmaz. Aynı satırda hem borç hem tahsilat girilebilir. Bugünkü tahsilat için "Tahsilat gir" kullanılır.</p>
        {d && <div className="actions"><ConfirmButton className="btn danger" label="Devir hareketini sil" confirm="Sil" disabled={send.isPending}
          question={`${day(d.date)} tarihli devir hareketi silinecek ve müşterinin bakiyesi buna göre değişecek. Silinen hareket müşterinin geçmişine yazılır.`} onConfirm={() => send.mutate({ path: `/customers/carry/${d.id}`, method: 'DELETE' }, close)} /></div>}
      </>}
      onSubmit={(v) => {
        const row = { date: v.date, debit: v.debit || null, credit: v.credit || null, note: v.note };
        send.mutate(d ? { path: `/customers/carry/${d.id}`, method: 'PUT', body: row } : { path: `/customers/${c.id}/carry`, body: [row] }, close);
      }} />;
  }
  if (kind === 'sube') {
    const s = sites.data?.find((x) => String(x.id) === key);
    return <FormPage title={s ? s.name : 'Yeni şube'} sub={c.title} busy={send.isPending} onClose={() => open(null)} initial={s ?? { active: true, city: c.city }}
      fields={[{ name: 'name', label: 'Şube adı', required: true, hint: 'Örn. Ankara şubesi, Kadıköy mağazası, Merkez' }, { name: 'address', label: 'Adres', type: 'area' }, { name: 'district', label: 'İlçe', half: true }, { name: 'city', label: 'Şehir', half: true },
        { name: 'payAccount', label: 'Ödeme yaptığı hesap', hint: 'İsteğe bağlı: şubenin ödeme gönderdiği banka ve IBAN. Tahsilat girerken öneri olarak çıkar.' }, { name: 'active', label: 'Aktif', type: 'check', hint: 'Kapanan şube pasife alınır; cihazları ve belgeleri durur.' }]}
      extra={s && s.devices === 0 && <div className="actions"><ConfirmButton className="btn danger" label="Şubeyi sil" confirm="Sil" question={`${s.name} silinsin mi? Belgesi ya da cihazı olan şube silinemez, pasife alınır.`} onConfirm={() => send.mutate({ path: `/customers/${c.id}/sites/${s.id}`, method: 'DELETE' }, close)} /></div>}
      onSubmit={(v) => send.mutate({ path: s ? `/customers/${c.id}/sites/${s.id}` : `/customers/${c.id}/sites`, method: s ? 'PUT' : 'POST', body: v }, close)} />;
  }
  if (kind === 'kisi') {
    const k = contacts.data?.find((x) => String(x.id) === key);
    const siteOptions = (sites.data ?? []).filter((x) => x.active || x.id === k?.siteId).map((x) => ({ id: x.id, label: x.name }));
    return <FormPage title={k ? k.name : 'Yeni yetkili kişi'} sub={c.title} busy={send.isPending} onClose={() => open(null)} initial={k ?? {}}
      fields={[{ name: 'name', label: 'Ad soyad', required: true }, { name: 'role', label: 'Görevi', hint: 'Örn. Satın alma, Muhasebe, Şube müdürü' }, { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
        ...(siteOptions.length ? [{ name: 'siteId', label: 'Hangi şubede?', type: 'pick' as const, pick: siteOptions }] : [])]}
      extra={k && <div className="actions"><ConfirmButton className="btn danger" label="Kişiyi sil" confirm="Sil" question={`${k.name} silinsin mi?`} onConfirm={() => send.mutate({ path: `/customers/${c.id}/contacts/${k.id}`, method: 'DELETE' }, close)} /></div>}
      onSubmit={(v) => send.mutate({ path: k ? `/customers/${c.id}/contacts/${k.id}` : `/customers/${c.id}/contacts`, method: k ? 'PUT' : 'POST', body: { ...v, siteId: v.siteId ?? null } }, close)} />;
  }

  const received = (l: LedgerRow) => l.type === 'PAYMENT' || l.type === 'CHEQUE';
  const n = summary.data?.counts;
  const tabs: [Tab, string, number?][] = [['ozet', 'Özet'], ['verilen', 'Verilenler', n?.given], ...(cari ? [['alinan', 'Alınanlar', n?.received], ['hareket', 'Hesap hareketleri']] as [Tab, string, number?][] : []),
    ...(satis ? [['fatura', 'Faturalar', n?.invoices] as [Tab, string, number?]] : []), ...(servis ? [['servis', 'Servis', n?.tickets], ['cihaz', 'Cihazlar', n?.devices]] as [Tab, string, number?][] : [])];
  const year = today().slice(0, 4);
  const bought = summary.data?.boughtThisYear ?? 0;
  const referred = referredTo.data ?? [];
  const siteOpen = (sites.data ?? []).reduce((s, x) => s + x.open, 0);
  return (
    <Page title={c.title} sub={[c.alias, c.firmGroupName, groups.name(c.groupId), c.city].filter(Boolean).join(', ')} back="/musteriler" action={<>
      {c.phone && <a className="btn small" href={`tel:${c.phone.replace(/[^\d+]/g, '')}`}><ActIcon k="ara" />Ara</a>}
      {servis && <Link className="btn small" to={`/servis/yeni?musteri=${c.id}`}><ActIcon k="servis" />Servis aç</Link>}
      {satis && <Link className="btn small" to={`/satislar/yeni?musteri=${c.id}`}><ActIcon k="satis" />Satış yap</Link>}
      {cari && <button className="btn small" data-view title="Hesap ekstresi" onClick={() => open('ekstre')}><ActIcon k="ekstre" />Ekstre</button>}
      <button className="btn small" onClick={() => open('duzenle')}><ActIcon k="duzenle" />Düzenle</button>{tahsil && <button className="btn small primary" onClick={() => open('tahsilat')}><ActIcon k="tahsilat" />Tahsilat gir</button>}</>}>
      {cari && !tahsil && c.balance > 0 && <p className="who-note">Tahsilat girme yetkiniz yok; tahsilatı yetkili kullanıcı girer.</p>}
      <div className="stats">
        {cari && <Stat label={c.balance < 0 ? 'Müşteri alacaklı' : 'Bakiye'} value={money(Math.abs(c.balance))} />}
        {cari && <Stat label="Vadesi geçen" value={money(c.overdue)} alert={c.overdue > 0} />}
        <Stat label={`${year} alışverişi`} value={money(bought)} hint="KDV hariç" />
        {servis && <Stat label="Açık servis" value={summary.data?.openTickets ?? 0} />}
        {cari && c.creditLimit != null && <Stat label="Risk limiti" value={money(c.creditLimit)} alert={c.balance > c.creditLimit} hint={c.balance > c.creditLimit ? 'Aşıldı' : `${money(c.creditLimit - c.balance)} kaldı`} />}
      </div>
      <Tabs value={tab} onChange={(v) => setParams({ t: v }, { replace: true })} options={tabs} />
      {tab === 'ozet' && (
        <div className="grid main">
          <div className="stack">
            <Card title="Bilgiler"><Facts items={[['Bilinen ad', c.alias], ['Telefon', c.phone], ['E-posta', c.email], ['Adres', c.address], ['İlçe, şehir', [c.district, c.city].filter(Boolean).join(', ')], ['Vergi no', c.taxNo], ['Vergi dairesi', c.taxOffice], ['Vade', `${c.paymentDays} gün`], ['Tevkifat kodu', c.withholdingCode], ['Cari kodu', c.accountingCode],
              ['Firma grubu', c.firmGroupId && <Link className="link-plain" to={`/musteriler/grup/${c.firmGroupId}`}>{c.firmGroupName}</Link>], ['Müşteri türü', groups.name(c.groupId)], ['Edinme şekli', sources.name(c.sourceId)],
              ['Referans eden', c.referrerId ? <Link className="link-plain" to={`/musteriler/${c.referrerId}`}>{c.referrerName}</Link> : c.referrerName], ['Kazandıran personel', c.wonByName], ['Not', c.note]]} /></Card>
            <Card title="Şubeler" sub="Aynı firmanın farklı adresteki yerleri; borç firmanın tek hesabında durur" action={<button className="btn small" onClick={() => open('sube:yeni')}>Şube ekle</button>}>
              {(sites.data ?? []).map((s) => <Row key={s.id} onClick={() => open(`sube:${s.id}`)} faded={!s.active} title={s.name} sub={[[s.address, s.district, s.city].filter(Boolean).join(', '), servis && s.devices > 0 && `${s.devices} cihaz`, s.payAccount, !s.active && 'Pasif'].filter(Boolean).join(' · ')}
                right={cari && s.open > 0 ? <>{money(s.open)}<small>açık borç</small></> : '›'} />)}
              {sites.data && !sites.data.length && <p className="muted">Şube yok. Firma tek adresteyse eklemeniz gerekmez.</p>}
              {cari && siteOpen > 0 && c.balance - siteOpen > 0.005 && <p className="muted">Şubeye bağlı olmayan belgelerde {money(c.balance - siteOpen)} açık borç var.</p>}
            </Card>
            <Card title="Yetkili kişiler" action={<button className="btn small" onClick={() => open('kisi:yeni')}>Kişi ekle</button>}>
              {(contacts.data ?? []).map((k) => <Row key={k.id} onClick={() => open(`kisi:${k.id}`)} title={k.name} sub={[k.role, k.siteName, k.email].filter(Boolean).join(' · ')} right={k.phone ?? '›'} />)}
              {contacts.data && !contacts.data.length && <p className="muted">Kişi yok. Firmada aradığınız, imza atan kişileri buraya ekleyin.</p>}
            </Card>
            {cari && <Card title="Verilen ve alınan" sub="Son 12 ay: yazılan borç ve yapılan ödemeler"><Loaded q={summary}>{(x) => <Chart kind="group" series={[{ key: 'v', name: 'Borç yazılan', color: seriesColor(0) }, { key: 'a', name: 'Ödenen', color: seriesColor(2) }]} format={money}
              data={x.flow.map((m) => ({ label: monthLabel(m.month), title: monthLabel(m.month, true), values: { v: m.given, a: m.paid } }))} />}</Loaded></Card>}
            <Card title="En çok aldıkları">{summary.data?.top.length ? summary.data.top.map((x) => <Row key={x.name} title={x.name} sub={`Toplam ${num(x.qty)} ${x.unit}, son ${day(x.last)}`} right={money(x.amount)} />) : <p className="muted">Henüz bir şey verilmedi.</p>}</Card>
            {referred.length > 0 && <Card title="Referans olduğu müşteriler">{referred.map((x) => <Row key={x.id} to={`/musteriler/${x.id}`} title={x.title} sub={x.city} right="›" />)}</Card>}
            <PriceListPicker customer={c} />
            <PartnerCard customerId={c.id} />
            <PortalCard customerId={c.id} me={me} />
            <ExtraCard entity="CUSTOMER" id={c.id} />
            {tahsil && <div className="actions"><button className="btn danger" onClick={() => open('iade')}>Para iadesi yap</button></div>}
          </div>
          <RecordSide entity="CUSTOMER" id={c.id} />
        </div>
      )}
      {tab === 'verilen' && <Loaded q={given}>{(r) => <GivenList rows={r} />}</Loaded>}
      {tab === 'alinan' && <Loaded q={ledger}>{(r) => <LedgerList rows={r.filter(received)} name="alinanlar" received />}</Loaded>}
      {tab === 'hareket' && <>{devir && <div className="actions"><button className="btn" onClick={() => open('devir:yeni')}>Devir hareketi ekle</button></div>}<Loaded q={ledger}>{(r) => <LedgerList rows={r} name="hesap-hareketleri" onCarry={devir ? (l) => open(`devir:${l.id}`) : undefined} />}</Loaded></>}
      {tab === 'fatura' && <CustomerInvoices customerId={c.id} />}
      {tab === 'servis' && <CustomerTickets customerId={c.id} />}
      {tab === 'cihaz' && <><div className="actions"><Link className="btn" to={`/cihazlar/yeni?musteri=${c.id}`}>Cihaz ekle</Link></div><CustomerDevices customerId={c.id} /></>}
    </Page>
  );
}

/** Ekstrenin dönemi ve "ödenmemiş belgeler" seçimi; müşteri ve firma grubu ekstresi aynı seçimi kullanır. */
export function useStatementRange() {
  const now = today();
  const month = (back: number) => { const d = new Date(Number(now.slice(0, 4)), Number(now.slice(5, 7)) - 1 - back, 1); return [d, new Date(d.getFullYear(), d.getMonth() + 1, 0)].map((x) => `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}-${String(x.getDate()).padStart(2, '0')}`); };
  const [period, setPeriod] = useState<'tum' | 'ay' | 'gecen' | 'yil' | 'sec'>('yil');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [open, setOpen] = useState(true);
  const [a, b] = { tum: ['', ''], ay: [month(0)[0], now], gecen: month(1), yil: [`${now.slice(0, 4)}-01-01`, now], sec: [from, to] }[period];
  return {
    now, a, b, open, query: [a && `from=${a}`, b && `to=${b}`, open && 'open=true'].filter(Boolean).join('&'), body: { from: a || null, until: b || null, open },
    range: !a && !b ? 'Tüm hareketler' : `${a ? day(a) : ''} - ${day(b || now)}`,
    controls: <>
      <Chips value={period} onChange={setPeriod} options={[['yil', 'Bu yıl'], ['ay', 'Bu ay'], ['gecen', 'Geçen ay'], ['tum', 'Tüm hareketler'], ['sec', 'Tarih seç']]} />
      {period === 'sec' && <div className="inline start"><input type="date" aria-label="Başlangıç" value={from} onChange={(e) => setFrom(e.target.value)} /><input type="date" aria-label="Bitiş" value={to} onChange={(e) => setTo(e.target.value)} /></div>}
      <label className="check"><input type="checkbox" checked={open} onChange={(e) => setOpen(e.target.checked)} /><span>Ödenmemiş belgeleri de ekle<small>Ekstrenin altında açık faturalar, vadeleri ve gecikenler listelenir.</small></span></label>
    </>,
  };
}

/** Ekstrenin ekrandaki önizlemesi: özet kutuları, hareketler ve ödenmemiş belgeler. */
export function StatementView({ s, opening, open, now }: { s: StatementData; opening: boolean; open: boolean; now: string }) {
  return <>
    <div className="stats">
      {opening && <Stat label="Devreden bakiye" value={money(s.opening)} />}<Stat label="Toplam borç" value={money(s.debit)} /><Stat label="Toplam alacak" value={money(s.credit)} />
      <Stat label={s.closing < 0 ? 'Alacak bakiyesi' : 'Borç bakiyesi'} value={money(Math.abs(s.closing))} />
    </div>
    <Table rows={s.rows.map((r, n) => ({ ...r, n }))} rowKey={(r) => r.n} empty="Bu aralıkta hareket yok." limit={500}
      columns={[{ head: 'Tarih', cell: (r) => day(r.date) }, { head: 'İşlem', cell: (r) => r.label }, { head: 'Belge / açıklama', cell: (r) => [r.reference, r.note].filter(Boolean).join(', ') },
        { head: 'Borç', num: true, cell: (r) => (r.debit ? money(r.debit) : '') }, { head: 'Alacak', num: true, cell: (r) => (r.credit ? money(r.credit) : '') }, { head: 'Bakiye', num: true, cell: (r) => money(r.balance) }]}
      phone={(r) => ({ title: r.label, sub: [day(r.date), r.reference, r.note].filter(Boolean).join(', '), right: <>{r.debit ? '+' : '−'}{money(r.debit || r.credit)}<small>Bakiye {money(r.balance)}</small></> })} />
    {open && <Card title="Ödenmemiş belgeler">{s.open.map((o) => <Row key={o.kind + o.no} title={`${o.kind} ${o.no}`} sub={o.due ? `Vade ${day(o.due)}${o.due < now ? ', gecikti' : ''}` : undefined} right={money(o.open)} />)}{!s.open.length && <p className="muted">Ödenmemiş belge yok.</p>}</Card>}
  </>;
}

/** Cari hesap ekstresi: dönem seçilir, önizlenir; yazdırılır, PDF indirilir ya da müşteriye e-postayla gönderilir. Şubesi olan müşteride tek şube için de alınır. */
function StatementPage({ c, onClose }: { c: Customer; onClose: () => void }) {
  const r = useStatementRange();
  const sites = useGet<CustomerSite[]>(`/customers/${c.id}/sites`).data ?? [];
  const [site, setSite] = useState('');
  const picked = sites.find((x) => String(x.id) === site);
  const query = [r.query, picked && `site=${picked.id}`].filter(Boolean).join('&');
  const q = useGet<StatementData>(`/customers/${c.id}/statement${query ? `?${query}` : ''}`);
  const st = q.data;
  const { now, a, open } = r;
  return (
    <Page title="Hesap ekstresi" sub={picked ? `${c.title}, ${picked.name}` : c.title} onBack={onClose} action={st && <PrintButton className="btn small primary" label="Yazdır / PDF / E-posta" doc={{ kind: 'Hesap ekstresi', no: r.range, date: now, lines: [], net: 0, vat: 0, total: st.closing, statement: st, email: c.email,
      customer: picked ? { title: `${c.title}, ${picked.name}`, taxNo: c.taxNo, taxOffice: c.taxOffice, address: [picked.address, picked.district, picked.city].filter(Boolean).join(', ') || c.address } : c,
      ref: { kind: 'CUSTOMER', id: c.id, query, body: { ...r.body, site: picked?.id ?? null } } }} />}>
      <div className="card pad stack">
        {r.controls}
        {sites.length > 0 && <div className="field"><label htmlFor="ekstre-sube">Şube</label><Dropdown id="ekstre-sube" label="Şube" value={site} onChange={(v) => setSite(String(v))} options={[{ id: '', label: 'Bütün firma' }, ...sites.map((x) => ({ id: String(x.id), label: x.name }))]} />
          {picked && <small>Şube ekstresinde şubenin belgeleri ve o belgelere bağlı tahsilatlar yer alır. Belge seçilmeden girilen tahsilat hiçbir şubeye ait olmadığı için burada görünmez.</small>}</div>}
      </div>
      <Loaded q={q}>{(s) => <StatementView s={s} opening={!!a} open={open} now={now} />}</Loaded>
    </Page>
  );
}

interface Summary { boughtThisYear: number; openTickets: number; flow: { month: string; given: number; paid: number }[]; top: { name: string; qty: number; unit: string; amount: number; last: string }[];
  counts: { given: number; received: number; invoices: number; tickets: number; devices: number } }

/** Müşterinin sekmelerindeki listeler: sekme açılınca, sayfa sayfa yüklenir. */
function CustomerInvoices({ customerId }: { customerId: number }) {
  const sorting = useSort();
  const page = usePage<Invoice>('/invoices/page', { customerId, f: 'tum', ...sorting.params });
  return <Loaded q={page.q}>{() => <InvoiceTable rows={page.rows} hideCustomer paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>;
}
function CustomerTickets({ customerId }: { customerId: number }) {
  const sorting = useSort();
  const page = usePage<TicketRow>('/tickets/page', { customerId, ...sorting.params });
  return <Loaded q={page.q}>{() => <TicketTable rows={page.rows} hideCustomer paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>;
}
function CustomerDevices({ customerId }: { customerId: number }) {
  const sorting = useSort();
  const page = usePage<Device>('/devices/page', { customerId, ...sorting.params });
  return <Loaded q={page.q}>{() => <DeviceTable rows={page.rows} hideCustomer paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>;
}

function GivenList({ rows }: { rows: Given[] }) {
  const [q, setQ] = useState('');
  const [source, setSource] = useState('');
  const [period, inPeriod, periodExtra] = usePeriod();
  const shown = rows.filter((g) => (!source || g.source === source) && inPeriod(g.date) && fold(`${g.name} ${g.document}`).includes(fold(q)));
  return (
    <>
      <FilterBox inline q={q} onQ={setQ} placeholder="Ürün, belge no ara" groups={[{ label: 'Kaynak', value: source, onChange: setSource, options: [['', 'Hepsi'], ...['SALE', 'SERVICE', 'CONTRACT', 'FREE'].map((v): [string, string] => [v, T[v]])] }, period]}>{periodExtra}<b>{money(shown.reduce((s, g) => s + g.amount, 0))}</b></FilterBox>
      <Table rows={shown} rowKey={(g) => `${g.document}-${g.name}-${g.qty}-${rows.indexOf(g)}`} to={(g) => (g.invoiceId ? `/faturalar/${g.invoiceId}` : g.saleId ? `/satislar/${g.saleId}` : `/servis/${g.ticketId}`)} csv="verilenler" empty="Bu aralıkta verilen bir şey yok."
        columns={[
          { head: 'Ürün veya hizmet', cell: (g) => g.name, text: (g) => g.name, sort: (g) => g.name }, { head: 'Tarih', cell: (g) => day(g.date), text: (g) => day(g.date), sort: (g) => g.date },
          { head: 'Kaynak', cell: (g) => <span className={`badge ${g.source === 'FREE' ? 'green' : 'gray'}`}>{T[g.source]}</span>, text: (g) => T[g.source], sort: (g) => g.source }, { head: 'Belge', cell: (g) => g.document, text: (g) => g.document },
          { head: 'Miktar', num: true, cell: (g) => `${num(g.qty)} ${g.unit}`, text: (g) => g.qty, sort: (g) => g.qty }, { head: 'Tutar', num: true, cell: (g) => (g.source === 'FREE' ? '–' : money(g.amount)), text: (g) => g.amount, sort: (g) => g.amount },
        ]}
        phone={(g) => ({ title: g.name, sub: `${day(g.date)}, ${g.document}`, right: <>{g.source === 'FREE' ? 'Ücretsiz' : money(g.amount)}<small>{num(g.qty)} {g.unit}</small></> })} />
    </>
  );
}

/** Carideki hareketin adı: faturasız iş ve tahsilat iptali gibi türler açık yazılır, tahsilatta ödeme yöntemi görünür. */
const LEDGER: Record<string, string> = { SALE: 'Cari satış', SERVICE: 'Cari servis' };
const ledgerLabel = (l: LedgerRow) => (l.type === 'PAYMENT' ? l.method ?? 'Tahsilat' : `${LEDGER[l.type] ?? T[l.type] ?? l.type}${l.method ? ` (${l.method})` : ''}`);

function LedgerList({ rows, name, received, onCarry }: { rows: LedgerRow[]; name: string; received?: boolean; onCarry?: (l: LedgerRow) => void }) {
  const [q, setQ] = useState('');
  const [period, inPeriod, periodExtra] = usePeriod();
  // Faturasız iş satırında not işlem adının aynısıdır, ikinci kez yazılmaz
  const note = (l: LedgerRow) => [l.note !== ledgerLabel(l) && l.note, l.senderAccount].filter(Boolean).join(', ');
  const shown = rows.filter((l) => inPeriod(l.date) && fold(`${ledgerLabel(l)} ${l.reference ?? ''} ${note(l)}`).includes(fold(q)));
  // Tahsilatın kendi sayfası vardır: açıklama, gönderen hesap, dekont ve notlar orada durur
  // Devir hareketi düzeltilebilir: adına tıklanınca formu açılır
  const title = (l: LedgerRow) => (l.type === 'CARRY' && onCarry ? <button type="button" className="link-btn link-plain" onClick={() => onCarry(l)}>{ledgerLabel(l)}</button> : l.type === 'PAYMENT' ? <><Link className="link-plain" to={`/tahsilatlar/${l.id}`}>{ledgerLabel(l)}</Link>{l.cancelled && <span className="badge gray">İptal edildi</span>}</> : ledgerLabel(l));
  return (
    <>
      <FilterBox inline q={q} onQ={setQ} placeholder="Belge, açıklama, yöntem ara" groups={[period]}>{periodExtra}{received && <b>{money(shown.filter((l) => !l.cancelled).reduce((s, l) => s + l.credit, 0))}</b>}</FilterBox>
      <Table rows={shown} rowKey={(l) => l.id} csv={name} empty="Bu aralıkta hareket yok."
        columns={[
          { head: 'İşlem', cell: title, text: ledgerLabel, sort: ledgerLabel }, { head: 'Tarih', cell: (l) => day(l.date), text: (l) => day(l.date), sort: (l) => l.date },
          { head: 'Belge', cell: (l) => l.reference, text: (l) => l.reference ?? '' }, { head: 'Açıklama', cell: note, text: note },
          ...(received ? [] : [{ head: 'Borç', num: true, cell: (l: LedgerRow) => (l.debit ? money(l.debit) : ''), text: (l: LedgerRow) => l.debit, sort: (l: LedgerRow) => l.debit }]),
          { head: received ? 'Tutar' : 'Alacak', num: true, cell: (l) => (l.credit ? money(l.credit) : ''), text: (l) => l.credit, sort: (l) => l.credit },
          ...(received ? [] : [{ head: 'Bakiye', num: true, cell: (l: LedgerRow) => money(l.balance), text: (l: LedgerRow) => l.balance }]),
        ]}
        phone={(l) => ({ title: title(l), sub: [day(l.date), l.reference, note(l)].filter(Boolean).join(', '), right: <>{!received && (l.debit > 0 ? '+' : '−')}{money(l.debit || l.credit)}{!received && <small>Bakiye {money(l.balance)}</small>}</> })} />
    </>
  );
}
