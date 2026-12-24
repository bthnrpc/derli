import { type ReactNode, useState } from 'react';
import { Link } from 'react-router-dom';
import { type Dashboard, isOffice, type Me, type TicketRow, useDefs, useGet, usePage, can, may, canWrite } from '../api';
import { Donut } from '../charts';
import { day, L, money, num, T, today } from '../format';
import { ModuleIcon, modulesFor } from '../modules';
import { Card, Page, Row } from '../ui';
import { type EarningsData, lastMonths, ProfitChart } from './Earnings';
import { Clock } from './staff/Staff';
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
