import { type ReactNode, useState } from 'react';
import { Link } from 'react-router-dom';
import { type Dashboard, isOffice, type Me, type TicketRow, useDefs, useGet, usePage, can, may, canWrite } from '../api';
import { Donut } from '../charts';
import { day, L, money, num, T, today } from '../format';
import { ModuleIcon, modulesFor } from '../modules';
import { Card, Page, Row, Stat } from '../ui';
import { type EarningsData, lastMonths, ProfitChart } from './Earnings';
import { Clock } from './staff/Staff';
import { PlacesToday } from './staff/WorkPlan';
import { TicketItem } from './Tickets';
import type { Task } from './work/types';

const has = (me: Me, m: string) => me.modules.includes(m);
const useDash = () => useGet<Dashboard>('/dashboard').data;
const useEarnings = () => useGet<EarningsData>(`/reports/earnings?from=${lastMonths(12)}&to=${today()}`).data;
const Empty = ({ children }: { children: ReactNode }) => <p className="muted">{children}</p>;

function Jobs({ me }: { me: Me }) {
  // Teknisyende kendi işleri, ofiste önce aciller ve atanmamışlar; sıradaki beş iş sunucudan istenir, bütün kayıtlar indirilmez
  const mine = usePage<TicketRow>('/tickets/page', { f: may(me, 'servis.hepsi') ? 'ACTIVE' : 'MINE', sort: 'queue' }, { size: 5 }).rows;
  return <Card title={!may(me, 'servis.hepsi') ? 'Üzerimdeki işler' : 'Sıradaki servisler'} action={<Link className="btn small quiet" to="/servis">Tümü</Link>}>
    {mine.length ? mine.map((t) => <TicketItem key={t.id} t={t} />) : <Empty>Bekleyen iş yok.</Empty>}
  </Card>;
}

function Work() {
  const tasks = useGet<Task[]>('/tasks?mine=true');
  const todo = (tasks.data ?? []).filter((t) => t.category !== 'DONE' && t.children === 0).sort((a, b) => Number(a.blocked) - Number(b.blocked) || (a.dueOn ?? '9').localeCompare(b.dueOn ?? '9')).slice(0, 6);
  return <Card title="Üzerimdeki proje işleri" action={<Link className="btn small quiet" to="/islerim">Tümü</Link>}>
    {todo.length ? todo.map((t) => <Row key={t.id} to={`/isler/${t.id}`} title={t.title} sub={`${t.code}, ${t.projectName}`} right={t.dueOn ? <span className={t.dueOn < today() ? 'neg' : ''}>{day(t.dueOn)}</span> : undefined} />) : <Empty>Üzerinizde açık iş yok.</Empty>}
  </Card>;
}

function EarningsCard() {
  const d = useEarnings();
  const month = d?.months.at(-1);
  return <Card title="Aylık kazanç" sub={month && `Bu ay ${money(month.income)} gelir, ${money(month.profit)} kazanç`} action={<Link className="btn small quiet" to="/kazanc">Ayrıntı</Link>}>{d ? <ProfitChart months={d.months} /> : <Empty>Yükleniyor…</Empty>}</Card>;
}

function MoneyCard({ me }: { me: Me }) {
  const o = useDash()?.office;
  if (!o) return <Card title="Para"><Empty>Yükleniyor…</Empty></Card>;
  return <Card title="Para">
    <Row to="/finans" title="Kasa ve banka" right={<span className={o.cash < 0 ? 'neg' : ''}>{money(o.cash)}</span>} />
    <Row to="/musteriler" title="Toplam alacak" right={money(o.receivable)} />
    <Row to="/musteriler?f=gecikmis" title="Vadesi geçen" right={<span className={o.overdue > 0 ? 'neg' : ''}>{money(o.overdue)}</span>} />
    <Row to="/tedarikciler" title="Tedarikçiye borcumuz" right={money(o.payable)} />
    {has(me, 'servis') && <Row to="/servis?f=TO_INVOICE" title="Fatura bekleyen servis" right={o.toInvoice} />}
    {has(me, 'servis') && <Row to="/sozlesmeler" title="Bu ay faturalanacak sözleşme" right={o.contractsToBill} />}
  </Card>;
}

function Maintenance() {
  const d = useDash();
  return <Card title="Bakımı gelen cihazlar">{d?.maintenance.length ? d.maintenance.map((m) => <Row key={m.deviceId} to={`/servis/yeni?cihaz=${m.deviceId}&musteri=${m.customerId}&bakim=1`} title={m.customerTitle} sub={m.device} right={<>{day(m.dueOn)}<small>Kayıt aç</small></>} />) : <Empty>Bakımı yaklaşan cihaz yok.</Empty>}</Card>;
}

function ChequesCard() {
  const o = useDash()?.office;
  return <Card title="Vadesi gelen çek ve senet">{o?.cheques.length ? o.cheques.map((c) => <Row key={c.id} to={`/cekler/${c.id}`} title={c.customerTitle} sub={`${c.serialNo}, ${day(c.dueOn)}`} right={money(c.amount)} />) : <Empty>Vadesi yaklaşan çek ya da senet yok.</Empty>}</Card>;
}

function LowStock() {
  const o = useDash()?.office;
  return <Card title="Azalan stok">{o?.lowStock.length ? o.lowStock.map((p) => <Row key={p.id} to={`/stok/${p.id}`} title={p.name} sub={`Uyarı sınırı ${num(p.minStock)}`} right={<>{num(p.stockQty)} kaldı{p.suggested > 0 && <small>{num(p.suggested)} sipariş önerisi</small>}</>} />) : <Empty>Azalan ürün yok.</Empty>}</Card>;
}

function TicketStatusPie() {
  const s = useGet<TicketSummary>('/tickets/summary').data;
  const keys = ['OPEN', 'IN_PROGRESS', 'WAITING_PART', 'COMPLETED'] as const;
  return <Card title="Servisler, duruma göre" sub="İptal edilenler hariç bütün kayıtlar"><Donut unit="kayıt" rows={keys.map((k) => ({ key: k, name: L.ticketStatus[k][0], value: s?.byStatus[k] ?? 0 }))} /></Card>;
}

function TicketTechPie() {
  const s = useGet<TicketSummary>('/tickets/summary').data;
  return <Card title="Açık servisler, teknisyene göre"><Donut unit="açık iş" rows={(s?.openByTechnician ?? []).map((x) => ({ key: x.name, name: x.name, value: x.count }))} /></Card>;
}

function TaskStatusPie() {
  const list = (useGet<Task[]>('/tasks').data ?? []).filter((t) => t.children === 0);
  const names = { TODO: 'Yapılacak', DOING: 'Sürüyor', DONE: 'Bitti' } as const;
  return <Card title="Proje işleri, duruma göre" sub="Görebildiğiniz bütün projeler"><Donut unit="iş" rows={(['TODO', 'DOING', 'DONE'] as const).map((k) => ({ key: k, name: names[k], value: list.filter((t) => t.category === k).length }))} /></Card>;
}

function IncomeSourcePie() {
  const d = useEarnings();
  return <Card title="Gelir, kaynağa göre" sub="Son 12 ay, KDV hariç"><Donut format={money} rows={(d?.sources ?? []).map((s) => ({ key: s.name, name: T[s.name] ?? s.name, value: s.income }))} /></Card>;
}

function IncomeCustomerPie() {
  const d = useEarnings();
  return <Card title="Gelir, müşteriye göre" sub="Son 12 ay, KDV hariç"><Donut format={money} rows={[...(d?.customers ?? [])].sort((a, b) => b.income - a.income).map((s) => ({ key: s.name, name: s.name, value: s.income }))} /></Card>;
}

function ExpensePie() {
  const d = useEarnings();
  return <Card title="Giderler, türüne göre" sub="Son 12 ay"><Donut format={money} rows={(d?.expenses ?? []).map((s) => ({ key: s.name, name: s.name, value: s.cost }))} /></Card>;
}

/** Yeni uygulamaların özet kutuları: her biri kendi listesinin ilk beş satırını ister, bütün listeyi indirmez. */
const More = ({ to }: { to: string }) => <Link className="btn small quiet" to={to}>Tümü</Link>;

function LeadsCard() {
  const p = usePage<{ id: number; title: string; who: string | null; stage: string; expectedAmount: number | null }>('/leads/page', { f: 'acik', sort: 'close' }, { size: 5 });
  return <Card title="Açık fırsatlar" sub={p.total ? `${p.total} fırsat, beklenen ${money(p.facets?.sums?.expected ?? 0)}` : undefined} action={<More to="/firsatlar" />}>
    {p.rows.length ? p.rows.map((x) => <Row key={x.id} to={`/firsatlar/${x.id}`} title={x.title} sub={[x.who, x.stage].filter(Boolean).join(', ')} right={x.expectedAmount ? money(x.expectedAmount) : undefined} />) : <Empty>Açık fırsat yok.</Empty>}</Card>;
}

function HelpCard() {
  const p = usePage<{ id: number; no: string; subject: string; who: string | null; late: boolean }>('/help/page', { f: 'acik' }, { size: 5 });
  return <Card title="Cevap bekleyen destek talepleri" sub={p.total ? `${p.total} talep${p.facets?.counts?.geciken ? `, ${p.facets.counts.geciken} gecikmiş` : ''}` : undefined} action={<More to="/destek" />}>
    {p.rows.length ? p.rows.map((x) => <Row key={x.id} to={`/destek/${x.id}`} title={x.subject} sub={[x.no, x.who].filter(Boolean).join(', ')} right={x.late ? <span className="badge red">Gecikti</span> : undefined} />) : <Empty>Bizde bekleyen talep yok.</Empty>}</Card>;
}

function SubsCard() {
  const p = usePage<{ id: number; title: string; customerTitle: string; nextDay: string; net: number }>('/subscriptions/page', { f: 'vadesi', sort: 'next' }, { size: 5 });
  return <Card title="Faturalanacak abonelikler" sub={p.total ? `${p.total} aboneliğin günü geldi` : undefined} action={<More to="/abonelikler" />}>
    {p.rows.length ? p.rows.map((x) => <Row key={x.id} to={`/abonelikler/${x.id}`} title={x.title} sub={`${x.customerTitle}, ${day(x.nextDay)}`} right={money(x.net)} />) : <Empty>Faturalanma günü gelen abonelik yok.</Empty>}</Card>;
}

function RentalsCard() {
  const p = usePage<{ id: number; productName: string; customerTitle: string; dueDay: string | null }>('/rentals/page', { f: 'geciken' }, { size: 5 });
  return <Card title="Dönüşü geciken kiralamalar" sub={p.facets?.counts ? `${p.facets.counts.disarida ?? 0} ürün kirada` : undefined} action={<More to="/kiralamalar" />}>
    {p.rows.length ? p.rows.map((x) => <Row key={x.id} to={`/kiralamalar/${x.id}`} title={x.productName} sub={x.customerTitle} right={x.dueDay ? <span className="neg">{day(x.dueDay)}</span> : undefined} />) : <Empty>Dönüş günü geçen kiralama yok.</Empty>}</Card>;
}

function PosCard() {
  const d = useGet<{ total: number; count: number; totals: { method: string; amount: number }[] }>(`/pos/day?date=${today()}`).data;
  return <Card title="Bugün satış noktası" action={<More to="/satis-noktasi/gun-sonu" />}>
    <div className="stats"><Stat label="Satış" value={num(d?.count ?? 0)} /><Stat label="Toplam" value={money(d?.total ?? 0)} /></div>
    {(d?.totals ?? []).map((t) => <Row key={t.method} title={t.method} right={money(t.amount)} />)}</Card>;
}

function Shortcuts({ me }: { me: Me }) {
  // Kısayol yalnızca o uygulamada kayıt ekleyebilene çıkar
  const w = (m: string, area = m) => has(me, m) && canWrite(me, area);
  const items = ([[w('servis'), '/servis/yeni', 'Servis aç'], [w('proje'), '/isler/yeni', 'İş ekle'], [canWrite(me, 'musteri'), '/musteriler/yeni', 'Yeni müşteri'], [w('satis'), '/satislar/yeni', 'Satış yap'],
    [w('satinalma'), '/alislar/yeni', 'Alış gir'], [w('stok'), '/stok/yeni', 'Yeni ürün'], [w('proje') && may(me, 'proje.hepsi'), '/projeler/yeni', 'Yeni proje']] as [boolean, string, string][]).filter(([ok]) => ok);
  return <Card title="Hızlı işlemler"><div className="actions">{items.map(([, to, label]) => <Link key={to} className="btn small" to={to}>{label}</Link>)}</div></Card>;
}

/** Açık uygulamalar; kutu olduğu için ana ekrandan kaldırılabilir, uygulamalara menüden de gidilir. */
function Apps({ me }: { me: Me }) {
  const dash = useDash();
  const all = modulesFor(me);
  const groups = ([['Uygulamalar', all.filter((m) => !m.integration)], ['Entegrasyonlar', all.filter((m) => m.integration)]] as [string, typeof all][]).filter(([, l]) => l.length);
  return <Card title="Uygulamalar"><div className="launcher">{groups.map(([title, list]) => <section key={title} className="module-group">{groups.length > 1 && <h2>{title}</h2>}<div className="modules">
        {list.map((m) => {
          const s = dash && m.status(dash);
          return <Link key={m.key} to={m.path} className="module"><ModuleIcon m={m} size={50} /><b>{m.name}</b>{s && <em className={s.alert ? 'alert' : ''}>{s.text}</em>}</Link>;
        })}
      </div></section>)}</div></Card>;
}

/** Müşteriler nasıl kazanıldı: edinme şekline göre etkin müşteri sayısı. Liste Ayarlar, Müşteriler bölümünde tanımlıdır. */
function CustomerSourcePie() {
  const sources = useDefs('CUSTOMER_SOURCE');
  const counts = useGet<{ sourceId: number | null; count: number }[]>('/customers/by-source').data ?? [];
  const of = (id: number | null) => counts.find((x) => x.sourceId === id)?.count ?? 0;
  const rows = [...sources.all.map((d) => ({ key: String(d.id), name: d.name, value: of(d.id) })), { key: 'yok', name: 'Belirtilmemiş', value: of(null) }];
  return <Card title="Müşteriler, edinme şekline göre" sub="Etkin müşteriler"><Donut unit="müşteri" rows={rows} /></Card>;
}

/** Ana ekran pastaları için sunucunun hesapladığı sayılar. */
interface TicketSummary { byStatus: Record<string, number>; openByTechnician: { name: string; count: number }[] }

interface Widget { key: string; name: string; wide?: boolean; full?: boolean; on?: boolean; can: (me: Me) => boolean; el: (me: Me) => ReactNode }
const office = (m: string) => (me: Me) => isOffice(me) && has(me, m);
/** Para gösteren kutular finans yetkisi ister. */
const finance = (me: Me) => isOffice(me) && has(me, 'satis') && can(me, 'finans');
/** Kazanç raporundan beslenen kutular ayrıca rapor iznini ister. */
const report = (me: Me) => finance(me) && may(me, 'finans.rapor');
/** on: ilk açılışta görünenler. Sıra, varsayılan dizilimdir. */
const WIDGETS: Widget[] = [
  { key: 'uygulamalar', name: 'Uygulamalar', full: true, on: true, can: () => true, el: (me) => <Apps me={me} /> },
  { key: 'saat', name: 'Giriş çıkış', on: true, can: (me) => has(me, 'personel'), el: () => <Clock /> },
  { key: 'kim-nerede', name: 'Bugün kim nerede', on: true, can: (me) => has(me, 'personel'), el: () => <Card title="Bugün kim nerede"><PlacesToday link /></Card> },
  { key: 'servisler', name: 'Sıradaki servisler', on: true, can: (me) => has(me, 'servis'), el: (me) => <Jobs me={me} /> },
  { key: 'kazanc', name: 'Aylık kazanç grafiği', wide: true, on: true, can: report, el: () => <EarningsCard /> },
  { key: 'para', name: 'Para özeti', on: true, can: finance, el: (me) => <MoneyCard me={me} /> },
  { key: 'servis-durum', name: 'Pasta: servisler duruma göre', on: true, can: (me) => has(me, 'servis'), el: () => <TicketStatusPie /> },
  { key: 'isler', name: 'Üzerimdeki proje işleri', on: true, can: (me) => has(me, 'proje'), el: () => <Work /> },
  { key: 'gelir-kaynak', name: 'Pasta: gelir kaynağa göre', on: true, can: report, el: () => <IncomeSourcePie /> },
  { key: 'bakim', name: 'Bakımı gelen cihazlar', on: true, can: (me) => has(me, 'servis'), el: () => <Maintenance /> },
  { key: 'cekler', name: 'Vadesi gelen çek ve senet', on: true, can: finance, el: () => <ChequesCard /> },
  { key: 'stok', name: 'Azalan stok', on: true, can: office('stok'), el: () => <LowStock /> },
  { key: 'servis-teknisyen', name: 'Pasta: açık servisler teknisyene göre', can: (me) => may(me, 'servis.hepsi') && has(me, 'servis'), el: () => <TicketTechPie /> },
  { key: 'is-durum', name: 'Pasta: proje işleri duruma göre', can: (me) => has(me, 'proje'), el: () => <TaskStatusPie /> },
  { key: 'gelir-musteri', name: 'Pasta: gelir müşteriye göre', can: report, el: () => <IncomeCustomerPie /> },
  { key: 'gider', name: 'Pasta: giderler türüne göre', can: report, el: () => <ExpensePie /> },
  { key: 'musteri-edinme', name: 'Pasta: müşteriler edinme şekline göre', can: (me) => isOffice(me) && can(me, 'musteri'), el: () => <CustomerSourcePie /> },
  { key: 'firsatlar', name: 'Açık fırsatlar', on: true, can: (me) => has(me, 'firsat'), el: () => <LeadsCard /> },
  { key: 'destek', name: 'Cevap bekleyen destek talepleri', on: true, can: (me) => has(me, 'destek'), el: () => <HelpCard /> },
  { key: 'abonelikler', name: 'Faturalanacak abonelikler', on: true, can: (me) => has(me, 'abonelik'), el: () => <SubsCard /> },
  { key: 'kiralamalar', name: 'Dönüşü geciken kiralamalar', can: (me) => has(me, 'kiralama'), el: () => <RentalsCard /> },
  { key: 'satis-noktasi', name: 'Bugün satış noktası', can: (me) => has(me, 'pos') && may(me, 'pos.gunsonu'), el: () => <PosCard /> },
  { key: 'kisayol', name: 'Hızlı işlemler', can: () => true, el: (me) => <Shortcuts me={me} /> },
];

/** Ana ekran dizilimi kullanıcıya göre bu tarayıcıda saklanır. */
function useLayout(me: Me, usable: Widget[]): [string[], (keys: string[] | null) => void] {
  const key = `derli-ana2:${me.id}`;
  const [, redraw] = useState(0);
  let saved: string[] | null = null;
  try { saved = JSON.parse(localStorage.getItem(key) ?? 'null'); } catch { /* bozuk kayıt yok sayılır */ }
  const keys = (Array.isArray(saved) ? saved : usable.filter((w) => w.on).map((w) => w.key)).filter((k) => usable.some((w) => w.key === k));
  return [keys, (next) => {
    try { if (next) localStorage.setItem(key, JSON.stringify(next)); else localStorage.removeItem(key); } catch { /* yer yoksa kaydedilmez */ }
    redraw((n) => n + 1);
  }];
}

export function Home({ me }: { me: Me }) {
  const [edit, setEdit] = useState(false);
  const [shut, setShut] = useState<string[]>(() => { try { const v = JSON.parse(localStorage.getItem(`derli-ana-kapali:${me.id}`) ?? '[]'); return Array.isArray(v) ? v : []; } catch { return []; } });
  const fold = (k: string) => { const next = shut.includes(k) ? shut.filter((x) => x !== k) : [...shut, k]; setShut(next); try { localStorage.setItem(`derli-ana-kapali:${me.id}`, JSON.stringify(next)); } catch { /* yer yoksa bu oturumda kalır */ } };
  const usable = WIDGETS.filter((w) => w.can(me));
  const [keys, save] = useLayout(me, usable);
  const shown = keys.map((k) => usable.find((w) => w.key === k)!);
  const hidden = usable.filter((w) => !keys.includes(w.key));
  const move = (i: number, d: number) => { const next = [...keys]; [next[i], next[i + d]] = [next[i + d], next[i]]; save(next); };
  return (
    <Page title={`Merhaba ${me.fullName.split(' ')[0]}`} sub={new Date().toLocaleDateString('tr-TR', { weekday: 'long', day: 'numeric', month: 'long' })}
      action={<button className={edit ? 'btn small primary' : 'btn small quiet'} onClick={() => setEdit(!edit)}>{edit ? 'Bitti' : 'Ana ekranı düzenle'}</button>}>
      {edit && (
        <section className="card dash-add">
          <div className="card-head"><div><h2>Kutu ekle</h2><p>Eklediğiniz kutu en sona gelir. Kutuların üstündeki oklarla sırayı değiştirin, çarpıyla kaldırın.</p></div><div className="card-actions"><button className="btn small quiet" onClick={() => save(null)}>Varsayılana dön</button></div></div>
          {hidden.length ? <div className="chips">{hidden.map((w) => <button key={w.key} className="chip" onClick={() => save([...keys, w.key])}>+ {w.name}</button>)}</div> : <Empty>Bütün kutular ekranda.</Empty>}
        </section>
      )}
      <div className={edit ? 'dash editing' : 'dash'}>
        {shown.map((w, i) => (
          <div key={w.key} className={`dash-item${w.full ? ' full' : w.wide ? ' wide' : ''}${shut.includes(w.key) ? ' shut' : ''}`}>
            <button type="button" className="dash-fold" aria-expanded={!shut.includes(w.key)} aria-label={`${w.name} kutusunu ${shut.includes(w.key) ? 'aç' : 'küçült'}`} title={shut.includes(w.key) ? 'Aç' : 'Küçült'} onClick={() => fold(w.key)}><svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg></button>
            {edit && <div className="dash-tools"><span>{w.name}</span>
              <button aria-label={`${w.name} kutusunu öne al`} title="Öne al" disabled={i === 0} onClick={() => move(i, -1)}>←</button>
              <button aria-label={`${w.name} kutusunu sona doğru al`} title="Sona doğru al" disabled={i === shown.length - 1} onClick={() => move(i, 1)}>→</button>
              <button aria-label={`${w.name} kutusunu kaldır`} title="Kaldır" onClick={() => save(keys.filter((k) => k !== w.key))}>×</button></div>}
            {w.el(me)}
          </div>
        ))}
      </div>
      {!shown.length && !edit && <div className="card hint">Ana ekranınız boş. "Ana ekranı düzenle" ile kutu ekleyin.</div>}
    </Page>
  );
}
