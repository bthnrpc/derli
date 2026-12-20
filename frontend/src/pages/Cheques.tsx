import { useState } from 'react';
import { FilterBox } from '../filter';
import { useParams, useSearchParams } from 'react-router-dom';
import { type Cheque, type Option, useGet, useSend } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, fold, L, money, T, today } from '../format';
import { Badge, Card, ConfirmButton, Facts, FormPage, Loaded, Page, Stat, Table, useSub } from '../ui';
import { linkOf, useCustomerDocs } from './customerDocs';
import { RecordSide } from './Collab';

const ACTION: Record<string, string> = { PORTFOLIO: 'Portföye geri al', DEPOSITED: 'Bankaya ver', ENDORSED: 'Ciro et', COLLECTED: 'Tahsil edildi', BOUNCED: 'Karşılıksız çıktı', RETURNED: 'Müşteriye iade et' };
const waiting = (c: Cheque) => ['PORTFOLIO', 'DEPOSITED'].includes(c.status);

export function Cheques() {
  const list = useGet<Cheque[]>('/cheques');
  const customers = useGet<Option[]>('/lookup/customers');
  const [f, setF] = useState<'bekleyen' | 'ENDORSED' | 'COLLECTED' | 'BOUNCED' | 'hepsi'>('bekleyen');
  const [q, setQ] = useState('');
  const [kind, setKind] = useState('');
  const [sub, open] = useSub();
  const [params] = useSearchParams();
  // Müşterinin tahsilat ekranından gelindiyse müşteri bellidir ve çek o müşterinin bir faturasına ya da işine bağlanabilir
  const from = Number(params.get('musteri')) || null;
  const docs = useCustomerDocs(from, sub === 'yeni');
  const send = useSend('Çek veya senet kaydedildi');
  if (sub === 'yeni') return <FormPage key={`${from}-${docs.length}`} title="Çek veya senet al" sub={from ? undefined : 'Çeki bir faturaya ya da işe bağlamak için müşterinin sayfasındaki Tahsilat gir ekranından açın.'} busy={send.isPending} onClose={() => open(null)}
    initial={{ receivedOn: today(), customerId: from, link: docs.some((x) => x.value === params.get('belge')) ? params.get('belge') : '' }}
    fields={[{ name: 'customerId', label: 'Kimden alındı?', type: 'pick', required: true, pick: customers.data ?? [] }, { name: 'kind', label: 'Tür', type: 'select', options: ['CHEQUE', 'NOTE'].map((v) => ({ value: v, label: T[v] })), half: true }, { name: 'serialNo', label: 'Seri no', required: true, half: true }, { name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'dueOn', label: 'Vade', type: 'date', required: true, half: true }, { name: 'bank', label: 'Banka ve şube', show: (v) => v.kind === 'CHEQUE', half: true }, { name: 'drawer', label: 'Keşideci / borçlu', half: true }, { name: 'receivedOn', label: 'Alınma tarihi', type: 'date', required: true, half: true }, { name: 'note', label: 'Not' }, ...(from ? [{ name: 'link', label: 'Hangi fatura ya da iş için?', type: 'select' as const, options: docs, hint: 'Çek karşılıksız çıkar ya da iade edilirse o belgenin borcu yeniden açılır.' }] : [])]}
    onSubmit={(v) => { const { link, ...rest } = v; send.mutate({ path: '/cheques', body: { ...rest, ...linkOf(link) } }, { onSuccess: () => open(null) }); }} />;
  const base = (list.data ?? []).filter((c) => (!kind || c.kind === kind) && fold(`${c.customerTitle} ${c.serialNo} ${c.bank ?? ''} ${c.drawer ?? ''}`).includes(fold(q)));
  const rows = base.filter((c) => f === 'hepsi' || (f === 'bekleyen' ? waiting(c) : c.status === f));
  const wait = base.filter(waiting);
  const sum = (r: Cheque[]) => r.reduce((s, c) => s + c.amount, 0);
  const months = [...new Set(wait.map((c) => c.dueOn.slice(0, 7)))].sort();
  return (
    <Page title="Çek ve senet" action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni</button>}>
      <div className="stats"><Stat label="Bekleyen" value={money(sum(wait))} hint={`${wait.length} adet`} /><Stat label="Vadesi geçmiş" value={money(sum(wait.filter((c) => c.dueOn < today())))} alert={wait.some((c) => c.dueOn < today())} /><Stat label="Karşılıksız" value={money(sum(base.filter((c) => c.status === 'BOUNCED')))} alert={base.some((c) => c.status === 'BOUNCED')} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, seri no, banka ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: 'hepsi', options: [['bekleyen', 'Bekleyen', wait.length], ['ENDORSED', 'Ciro edilen'], ['COLLECTED', 'Tahsil edilen'], ['BOUNCED', 'Karşılıksız'], ['hepsi', 'Hepsi']] }, { label: 'Tür', value: kind, onChange: setKind, options: [['', 'Çek ve senet'], ['CHEQUE', 'Çek'], ['NOTE', 'Senet']] }]} />
      <Loaded q={list}>{() => <Table rows={rows} rowKey={(c) => c.id} to={(c) => `/cekler/${c.id}`} csv="cek-senet" empty="Bu listede çek veya senet yok."
        columns={[{ head: 'Müşteri', cell: (c) => c.customerTitle, text: (c) => c.customerTitle, sort: (c) => c.customerTitle }, { head: 'Tür', cell: (c) => T[c.kind], text: (c) => T[c.kind] }, { head: 'Seri no', cell: (c) => c.serialNo, text: (c) => c.serialNo }, { head: 'Banka', cell: (c) => c.bank, text: (c) => c.bank ?? '' }, { head: 'Vade', cell: (c) => <span className={waiting(c) && c.dueOn < today() ? 'neg' : ''}>{day(c.dueOn)}</span>, text: (c) => day(c.dueOn), sort: (c) => c.dueOn }, { head: 'Tutar', num: true, cell: (c) => money(c.amount), text: (c) => c.amount, sort: (c) => c.amount }, { head: 'Durum', cell: (c) => <Badge map="chequeStatus" value={c.status} />, text: (c) => L.chequeStatus[c.status][0] }]}
        phone={(c) => ({ title: c.customerTitle, sub: `${T[c.kind]} ${c.serialNo}, vade ${day(c.dueOn)}`, right: <>{money(c.amount)}<Badge map="chequeStatus" value={c.status} /></> })} />}</Loaded>
      {months.length > 0 && <Card title="Aylara göre gelecek tahsilat"><Chart kind="group" format={money} series={[{ key: 'a', name: 'Tutar', color: seriesColor(0) }]} data={months.slice(0, 18).map((m) => ({ label: monthLabel(m), title: monthLabel(m, true), values: { a: sum(wait.filter((c) => c.dueOn.startsWith(m))) } }))} /></Card>}
    </Page>
  );
}

export function ChequePage() {
  const { id } = useParams();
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
      {c.next.length > 0 && <Card title="Ne oldu?"><div className="actions">{c.next.map((s) => s === 'ENDORSED' ? <button key={s} className="btn" onClick={() => open('ciro')}>{ACTION[s]}</button>
        : <ConfirmButton key={s} label={ACTION[s]} confirm="Onayla" disabled={send.isPending} onConfirm={() => move(s)} question={s === 'BOUNCED' || (s === 'RETURNED' && c.status !== 'BOUNCED') ? `${money(c.amount)} müşterinin borcuna geri yazılacak.` : `Durum "${L.chequeStatus[s][0]}" olarak değişecek.`} />)}</div></Card>}
      </div><RecordSide entity="CHEQUE" id={c.id} /></div>
    </Page>
  );
}
