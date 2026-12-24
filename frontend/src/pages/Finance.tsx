import { useState } from 'react';
import { FilterBox } from '../filter';
import { Link, useSearchParams } from 'react-router-dom';
import { type Age, useDefs, useGet, useSend, useMay } from '../api';
import { Chart, seriesColor } from '../charts';
import { day, fold, money, today } from '../format';
import { Card, ConfirmButton, FormPage, Loaded, Page, Row, Stat, Table, useSub, Tabs } from '../ui';
import { lastMonths } from './Earnings';

interface Account { id: number; name: string; kind: 'CASH' | 'BANK'; iban: string | null; active: boolean; balance: number; methodIds: number[] }
interface Entry { id: number; accountId: number; accountName: string; date: string; amount: number; kind: string; title: string; createdBy: string; reversible: boolean }
interface Flow { now: number; overdueIn: number; overdueOut: number; weeks: { from: string; invoices: number; cheques: number; purchases: number; balance: number }[] }
const KIND: Record<string, string> = { OPENING: 'Açılış', CUSTOMER: 'Tahsilat', SUPPLIER: 'Tedarikçi ödemesi', CHEQUE: 'Çek tahsilatı', MANUAL: 'Elle giriş', TRANSFER: 'Aktarım' };

export function Finance() {
  const accounts = useGet<Account[]>('/finance/accounts');
  const methods = useDefs('PAYMENT_METHOD');
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const edits = useMay('finans.hareket');
  const send = useSend('Kaydedildi');
  const close = () => open(null);
  const done = { onSuccess: close };
  const list = accounts.data;
  if (!list || !methods.ready) return <Page title="Finans"><Loaded q={accounts}>{() => null}</Loaded></Page>;
  const live = list.filter((a) => a.active);
  const options = live.map((a) => ({ value: String(a.id), label: `${a.name} (${money(a.balance)})` }));
  if (sub?.startsWith('hesap:')) {
    const a = list.find((x) => String(x.id) === sub.slice(6));
    return <FormPage title={a ? a.name : 'Yeni hesap'} busy={send.isPending} onClose={close} initial={a ?? { kind: 'BANK', active: true }}
      fields={[{ name: 'name', label: 'Hesabın adı', required: true, half: true }, { name: 'kind', label: 'Tür', type: 'select', half: true, options: [{ value: 'BANK', label: 'Banka' }, { value: 'CASH', label: 'Kasa' }] }, { name: 'iban', label: 'IBAN' },
        ...(a ? [] : [{ name: 'opening', label: 'Bugünkü bakiyesi (₺)', type: 'number' as const }]), { name: 'methodIds', label: 'Hangi ödeme yöntemleri bu hesaba işlensin?', type: 'multi', pick: methods.active.map((m) => ({ id: m.id, label: m.name })), hint: 'Tahsilat ve ödeme girdiğinizde para kendiliğinden buraya yazılır.' }, { name: 'active', label: 'Açık', type: 'check' }]}
      onSubmit={(v) => send.mutate({ path: a ? `/finance/accounts/${a.id}` : '/finance/accounts', method: a ? 'PUT' : 'POST', body: v }, done)} />;
  }
  if (sub === 'hareket') return <FormPage title="Para girişi veya çıkışı" sub="Müşteri tahsilatı ve tedarikçi ödemesini kendi kartından girin, buraya kendiliğinden gelir" busy={send.isPending} onClose={close} initial={{ date: today() }}
    fields={[{ name: 'way', label: 'Ne oldu?', type: 'select', half: true, options: [{ value: 'out', label: 'Para çıktı' }, { value: 'in', label: 'Para girdi' }] }, { name: 'accountId', label: 'Hesap', type: 'select', half: true, options }, { name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }, { name: 'title', label: 'Açıklama', required: true, hint: 'Fatura gelen giderleri Alış ekranından girin, yoksa kazanç raporuna yansımaz.' }]}
    onSubmit={(v) => send.mutate({ path: '/finance/entries', body: { ...v, accountId: Number(v.accountId), out: v.way === 'out' } }, done)} />;
  if (sub === 'aktarim') return <FormPage title="Hesaplar arası aktarım" busy={send.isPending} onClose={close} initial={{ date: today(), toId: live[1]?.id }}
    fields={[{ name: 'fromId', label: 'Nereden?', type: 'select', half: true, options }, { name: 'toId', label: 'Nereye?', type: 'select', half: true, options }, { name: 'amount', label: 'Tutar (₺)', type: 'number', required: true, half: true }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }, { name: 'note', label: 'Not' }]}
    onSubmit={(v) => send.mutate({ path: '/finance/transfer', body: { ...v, fromId: Number(v.fromId), toId: Number(v.toId) } }, done)} />;
  const tab = params.get('t') ?? 'akis';
  return (
    <Page title="Finans" sub="Kasa, banka ve önümüzdeki haftalar" action={edits && <><button className="btn small" disabled={live.length < 2} onClick={() => open('aktarim')}>Aktarım</button><button className="btn small primary" onClick={() => open('hareket')}>Para girişi / çıkışı</button></>}>
      <div className="stats">{live.map((a) => <button key={a.id} className="stat" onClick={() => setParams({ t: 'hareket', h: String(a.id) })}><span>{a.name}</span><b className={a.balance < 0 ? 'neg' : ''}>{money(a.balance)}</b><small>{a.kind === 'CASH' ? 'Kasa' : 'Banka'}</small></button>)}<Stat label="Toplam" value={money(live.reduce((s, a) => s + a.balance, 0))} /></div>
      <Tabs value={tab} onChange={(t) => setParams({ t }, { replace: true })} options={[['akis', 'Nakit akışı'], ['hareket', 'Hareketler'], ['hesap', 'Hesaplar', list.length]]} />
      {tab === 'akis' && <CashFlow />}
      {tab === 'hareket' && <Entries accounts={list} account={params.get('h') ?? ''} onAccount={(h) => setParams({ t: 'hareket', ...(h ? { h } : {}) }, { replace: true })} />}
      {tab === 'hesap' && <Card title="Hesaplar" action={edits && <button className="btn small" onClick={() => open('hesap:yeni')}>Yeni hesap</button>}>{list.map((a) => <Row key={a.id} onClick={edits ? () => open(`hesap:${a.id}`) : undefined} faded={!a.active} title={a.name} sub={[a.kind === 'CASH' ? 'Kasa' : 'Banka', a.iban, a.methodIds.map((m) => methods.name(m)).join(', ')].filter(Boolean).join('. ')} right={money(a.balance)} />)}</Card>}
    </Page>
  );
}

/** Alacakların yaşı: borçlu müşteriler son hareketlerine göre dört dilimde; satıra tıklayınca o müşteriler listelenir. */
function Aging() {
  const rows = useGet<Age[]>('/customers/aging').data ?? [];
  const total = rows.reduce((s, a) => s + a.amount, 0);
  return (
    <Card title="Alacakların yaşı" sub="Borçlu müşteriler, hesaplarındaki son harekete göre. Dilimlerin sınırları Ayarlar, Müşteriler bölümünden değişir; müşteri listesinde istediğiniz tarih aralığıyla da süzersiniz.">
      {rows.map((a) => <Row key={a.key} to={`/musteriler?yas=${encodeURIComponent(a.key)}`} title={a.label} sub={`${a.count} müşteri`} right={money(a.amount)} />)}
      <Row to="/musteriler?f=borclu" title="Toplam alacak" sub={`${rows.reduce((s, a) => s + a.count, 0)} müşteri`} right={<b>{money(total)}</b>} />
    </Card>
  );
}

function CashFlow() {
  const q = useGet<Flow>('/finance/cashflow');
  return <Loaded q={q}>{(f) => {
    const low = f.weeks.reduce((a, b) => (b.balance < a.balance ? b : a));
    return <>
      {low.balance < 0 && <div className="notice">{day(low.from)} haftasında hesaplarda {money(-low.balance)} açık görünüyor.</div>}
      <div className="stats"><Stat label="Şu an" value={money(f.now)} /><Stat label="Gecikmiş alacak" value={money(f.overdueIn)} alert={f.overdueIn > 0} to="/musteriler?f=gecikmis" hint="Akışa katılmadı" /><Stat label="Gecikmiş borç" value={money(f.overdueOut)} alert={f.overdueOut > 0} to="/alislar" hint="Akışa katılmadı" /><Stat label="3 ay sonra" value={money(f.weeks.at(-1)!.balance)} alert={f.weeks.at(-1)!.balance < 0} /></div>
      <Aging />
      <div className="grid two">
        <Card title="Haftalık beklenen giriş ve çıkış"><Chart kind="group" height={260} format={money} series={[{ key: 'i', name: 'Girecek', color: seriesColor(2) }, { key: 'o', name: 'Çıkacak', color: seriesColor(1) }]} data={f.weeks.map((w) => ({ label: day(w.from).replace(/ \d{4}$/, ''), title: `${day(w.from)} haftası`, values: { i: w.invoices + w.cheques, o: w.purchases } }))} /></Card>
        <Card title="Hesaplarda kalacak para">{f.weeks.some((w) => w.balance < 0) ? <p className="muted">Eksiye düşen hafta var, aşağıdaki tabloya bakın.</p> : <Chart kind="area" height={260} format={money} series={[{ key: 'b', name: 'Bakiye', color: seriesColor(0) }]} data={f.weeks.map((w) => ({ label: day(w.from).replace(/ \d{4}$/, ''), title: `${day(w.from)} haftası sonu`, values: { b: w.balance } }))} />}</Card>
      </div>
      <Table rows={f.weeks} rowKey={(w) => w.from} empty="" csv="nakit-akisi" columns={[{ head: 'Hafta', cell: (w) => day(w.from), text: (w) => w.from }, { head: 'Fatura tahsilatı', num: true, cell: (w) => (w.invoices ? money(w.invoices) : '–'), text: (w) => w.invoices }, { head: 'Çek ve senet', num: true, cell: (w) => (w.cheques ? money(w.cheques) : '–'), text: (w) => w.cheques }, { head: 'Tedarikçi ödemesi', num: true, cell: (w) => (w.purchases ? money(w.purchases) : '–'), text: (w) => w.purchases }, { head: 'Kalacak', num: true, cell: (w) => <b className={w.balance < 0 ? 'neg' : ''}>{money(w.balance)}</b>, text: (w) => w.balance }]}
        phone={(w) => ({ title: day(w.from), sub: `Girecek ${money(w.invoices + w.cheques)}, çıkacak ${money(w.purchases)}`, right: <span className={w.balance < 0 ? 'neg' : ''}>{money(w.balance)}</span> })} />
      <p className="muted">Vadesi gelen fatura, çek ve alışlardan hesaplanır. Maaş ve kira gibi henüz faturası girilmemiş ödemeler dahil değildir.</p>
    </>;
  }}</Loaded>;
}

function Entries({ accounts, account, onAccount }: { accounts: Account[]; account: string; onAccount: (h: string) => void }) {
  const [months, setMonths] = useState('1');
  const edits = useMay('finans.hareket');
  const [q, setQ] = useState('');
  const list = useGet<Entry[]>(`/finance/entries?accountId=${account || 0}&from=${lastMonths(Number(months))}&to=${today()}`);
  const send = useSend('Hareket geri alındı');
  const rows = (list.data ?? []).filter((e) => fold(`${e.title} ${KIND[e.kind]}`).includes(fold(q)));
  const undo = (e: Entry) => edits && e.reversible && <ConfirmButton className="btn small quiet" label="Geri al" confirm="Geri al" question={`${money(Math.abs(e.amount))} tutarındaki hareket ters kayıtla geri alınacak.`} onConfirm={() => send.mutate({ path: `/finance/entries/${e.id}/reverse` })} />;
  return <>
    <FilterBox inline q={q} onQ={setQ} placeholder="Açıklama, müşteri, tedarikçi ara" groups={[{ label: 'Hesap', value: account, onChange: onAccount, options: [['', 'Tüm hesaplar'], ...accounts.map((a): [string, string] => [String(a.id), a.name])] }, { label: 'Süre', value: months, onChange: setMonths, base: null, options: [['1', 'Bu ay'], ['3', 'Son 3 ay'], ['12', 'Son 12 ay'], ['60', 'Son 5 yıl']] }]} />
    <Loaded q={list}>{() => <Table rows={rows} rowKey={(e) => e.id} csv="para-hareketleri" empty="Bu aralıkta hareket yok."
      columns={[{ head: 'Açıklama', cell: (e) => e.title, text: (e) => e.title }, { head: 'Tarih', cell: (e) => day(e.date), text: (e) => day(e.date), sort: (e) => e.date }, { head: 'Tür', cell: (e) => KIND[e.kind], text: (e) => KIND[e.kind], sort: (e) => e.kind }, { head: 'Hesap', cell: (e) => e.accountName, text: (e) => e.accountName }, { head: 'Giren', num: true, cell: (e) => (e.amount > 0 ? money(e.amount) : ''), text: (e) => Math.max(0, e.amount), sort: (e) => e.amount }, { head: 'Çıkan', num: true, cell: (e) => (e.amount < 0 ? money(-e.amount) : ''), text: (e) => Math.max(0, -e.amount) }, { head: 'İşlem', cell: undo }]}
      phone={(e) => ({ title: e.title, sub: `${day(e.date)}, ${e.accountName}, ${KIND[e.kind]}`, right: <><span className={e.amount < 0 ? 'neg' : ''}>{money(e.amount)}</span>{undo(e)}</> })} />}</Loaded>
    <p className="muted">Müşteri tahsilatı <Link to="/musteriler"><u>müşteri kartından</u></Link>, tedarikçi ödemesi <Link to="/tedarikciler"><u>tedarikçi kartından</u></Link> girilir.</p>
  </>;
}
