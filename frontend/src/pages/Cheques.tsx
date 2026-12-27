import { useState } from 'react';
import { FilterBox } from '../filter';
import { useParams, useSearchParams } from 'react-router-dom';
import { type Cheque, type Option, useDebounced, useGet, usePage, useSend, useMay } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, L, money, T, today } from '../format';
import { Badge, Card, ConfirmButton, Facts, FormPage, Loaded, Page, Stat, Table, useSort, useSub } from '../ui';
import { linkOf, useCustomerDocs } from './customerDocs';
import { RecordSide } from './Collab';

const ACTION: Record<string, string> = { PORTFOLIO: 'Portföye geri al', DEPOSITED: 'Bankaya ver', ENDORSED: 'Ciro et', COLLECTED: 'Tahsil edildi', BOUNCED: 'Karşılıksız çıktı', RETURNED: 'Müşteriye iade et' };
const waiting = (c: Cheque) => ['PORTFOLIO', 'DEPOSITED'].includes(c.status);

export function Cheques() {
  const edits = useMay('finans.hareket');
  const customers = useGet<Option[]>('/lookup/customers');
  const [f, setF] = useState<'bekleyen' | 'ENDORSED' | 'COLLECTED' | 'BOUNCED' | 'hepsi'>('bekleyen');
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [kind, setKind] = useState('');
  const [sub, open] = useSub();
  const [params] = useSearchParams();
  // Müşterinin tahsilat ekranından gelindiyse müşteri bellidir ve çek o müşterinin bir faturasına ya da işine bağlanabilir
  const from = Number(params.get('musteri')) || null;
  const docs = useCustomerDocs(from, sub === 'yeni');
  const send = useSend('Çek veya senet kaydedildi');
  const sorting = useSort();
  // Liste sayfa sayfa gelir; bekleyen, vadesi geçmiş ve karşılıksız toplamları sunucuda hesaplanır
  const page = usePage<Cheque, { stats: { waiting: number; waitingCount: number; overdue: number; bounced: number }; months: { month: string; amount: number }[] }>('/cheques/page', { q: useDebounced(q), f, kind, ...sorting.params });
  if (sub === 'yeni') return <FormPage key={`${from}-${docs.length}`} title="Çek veya senet al" sub={from ? undefined : 'Çeki bir faturaya ya da işe bağlamak için müşterinin sayfasındaki Tahsilat gir ekranından açın.'} busy={send.isPending} onClose={() => open(null)}
    initial={{ receivedOn: today(), customerId: from, link: docs.some((x) => x.value === params.get('belge')) ? params.get('belge') : '' }}
    fields={[{ name: 'customerId', label: 'Kimden alındı?', type: 'pick', required: true, pick: customers.data ?? [] }, { name: 'kind', label: 'Tür', type: 'select', options: ['CHEQUE', 'NOTE'].map((v) => ({ value: v, label: T[v] })), half: true }, { name: 'serialNo', label: 'Seri no', required: true, half: true }, { name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'dueOn', label: 'Vade', type: 'date', required: true, half: true }, { name: 'bank', label: 'Banka ve şube', show: (v) => v.kind === 'CHEQUE', half: true }, { name: 'drawer', label: 'Keşideci / borçlu', half: true }, { name: 'receivedOn', label: 'Alınma tarihi', type: 'date', required: true, half: true }, { name: 'note', label: 'Not' }, ...(from ? [{ name: 'link', label: 'Hangi fatura ya da iş için?', type: 'select' as const, options: docs, hint: 'Çek karşılıksız çıkar ya da iade edilirse o belgenin borcu yeniden açılır.' }] : [])]}
    onSubmit={(v) => { const { link, ...rest } = v; send.mutate({ path: '/cheques', body: { ...rest, ...linkOf(link) } }, { onSuccess: () => open(null) }); }} />;
  const st = page.facets?.stats;
  const months = page.facets?.months ?? [];
  return (
    <Page title="Çek ve senet" action={edits && <button className="btn primary small" onClick={() => open('yeni')}>Yeni</button>}>
      <div className="stats"><Stat label="Bekleyen" value={money(st?.waiting ?? 0)} hint={`${st?.waitingCount ?? 0} adet`} /><Stat label="Vadesi geçmiş" value={money(st?.overdue ?? 0)} alert={(st?.overdue ?? 0) > 0} /><Stat label="Karşılıksız" value={money(st?.bounced ?? 0)} alert={(st?.bounced ?? 0) > 0} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, seri no, banka ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: 'hepsi', options: [['bekleyen', 'Bekleyen', st?.waitingCount], ['ENDORSED', 'Ciro edilen'], ['COLLECTED', 'Tahsil edilen'], ['BOUNCED', 'Karşılıksız'], ['hepsi', 'Hepsi']] }, { label: 'Tür', value: kind, onChange: setKind, options: [['', 'Çek ve senet'], ['CHEQUE', 'Çek'], ['NOTE', 'Senet']] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(c) => c.id} to={(c) => `/cekler/${c.id}`} csv="cek-senet" empty="Bu listede çek veya senet yok." paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'Müşteri', cell: (c) => c.customerTitle, text: (c) => c.customerTitle, sortKey: 'customer' }, { head: 'Tür', cell: (c) => T[c.kind], text: (c) => T[c.kind] }, { head: 'Seri no', cell: (c) => c.serialNo, text: (c) => c.serialNo }, { head: 'Banka', cell: (c) => c.bank, text: (c) => c.bank ?? '' }, { head: 'Vade', cell: (c) => <span className={waiting(c) && c.dueOn < today() ? 'neg' : ''}>{day(c.dueOn)}</span>, text: (c) => day(c.dueOn), sortKey: 'due' }, { head: 'Tutar', num: true, cell: (c) => money(c.amount), text: (c) => c.amount, sortKey: 'amount' }, { head: 'Durum', cell: (c) => <Badge map="chequeStatus" value={c.status} />, text: (c) => L.chequeStatus[c.status][0], sortKey: 'status' }]}
        phone={(c) => ({ title: c.customerTitle, sub: `${T[c.kind]} ${c.serialNo}, vade ${day(c.dueOn)}`, right: <>{money(c.amount)}<Badge map="chequeStatus" value={c.status} /></> })} />}</Loaded>
      {months.length > 0 && <Card title="Aylara göre gelecek tahsilat"><Chart kind="group" format={money} series={[{ key: 'a', name: 'Tutar', color: seriesColor(0) }]} data={months.map((m) => ({ label: monthLabel(m.month), title: monthLabel(m.month, true), values: { a: m.amount } }))} /></Card>}
    </Page>
  );
}

export function ChequePage() {
  const { id } = useParams();
  const edits = useMay('finans.hareket');
  const list = useGet<Cheque[]>('/cheques');
  const send = useSend('Durum güncellendi');
  const [sub, open] = useSub();
  const c = list.data?.find((x) => x.id === Number(id));
  if (!c) return <Page title="Çek veya senet" back="/cekler"><Loaded q={list}>{() => <p className="hint">Kayıt bulunamadı.</p>}</Loaded></Page>;
  const move = (status: string, endorsedTo?: string) => send.mutate({ path: `/cheques/${c.id}/status`, method: 'PUT', body: { status, endorsedTo } }, { onSuccess: () => sub && open(null) });
  if (sub === 'ciro') return <FormPage title="Ciro et" sub={`${T[c.kind]} ${c.serialNo}`} submit="Ciro et" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'endorsedTo', label: 'Kime?', required: true }]} onSubmit={(v) => move('ENDORSED', v.endorsedTo)} />;
  return (
    <Page title={`${T[c.kind]} ${c.serialNo}`} sub={c.customerTitle} back="/cekler" action={<Badge map="chequeStatus" value={c.status} />}>
      <div className="grid main"><div className="stack">
      <Card><Facts items={[['Tutar', <b key="t">{money(c.amount)}</b>], ['Vade', day(c.dueOn)], ['Müşteri', c.customerTitle], ['Banka', c.bank], ['Keşideci', c.drawer], ['Ciro edilen', c.endorsedTo], ['Alınma', day(c.receivedOn)], ['Not', c.note]]} /></Card>
      {edits && c.next.length > 0 && <Card title="Ne oldu?"><div className="actions">{c.next.map((s) => s === 'ENDORSED' ? <button key={s} className="btn" onClick={() => open('ciro')}>{ACTION[s]}</button>
        : <ConfirmButton key={s} label={ACTION[s]} confirm="Onayla" disabled={send.isPending} onConfirm={() => move(s)} question={s === 'BOUNCED' || (s === 'RETURNED' && c.status !== 'BOUNCED') ? `${money(c.amount)} müşterinin borcuna geri yazılacak.` : `Durum "${L.chequeStatus[s][0]}" olarak değişecek.`} />)}</div></Card>}
      </div><RecordSide entity="CHEQUE" id={c.id} /></div>
    </Page>
  );
}
