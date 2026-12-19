import { Comments, Files } from './Collab';
import { FilterBox, groupBy } from '../filter';
import { ExtraCard, useExtraList } from './Extra';
import { isClosed, usePlace, waitingDays, whereIs, WorkshopBadges, WorkshopCard, workshopPage } from './Workshop';
import { Fragment, useState } from 'react';
import { useDrag } from '../drag';
import { Avatar } from '../inline';
import { Dropdown, PickButton } from '../select';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type DeviceOption, type Me, type Option, type ProductOption, type Settings, type TicketDetail, type TicketRow, type TicketStatus, useDefs, useGet, useSend } from '../api';
import { day, duration, fold, L, money, moment, num, T, today } from '../format';
import { Badge, Card, type Column, ConfirmButton, FormPage, Loaded, Page, Picker, Row, Search, Table, Tabs, usePeriod, useSub } from '../ui';
import { TicketKnowledge } from './Knowledge';

export const isOpen = (t: TicketRow) => t.status !== 'COMPLETED' && t.status !== 'CANCELLED';
export const TicketItem = ({ t }: { t: TicketRow }) => (
  <Row to={`/servis/${t.id}`} title={t.customerTitle} sub={<><span className="clamp">{t.complaint}</span>{[t.deviceLabel ?? t.itemName, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>}
    right={<><Badge map="ticketStatus" value={t.status} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}</>} />
);
const date = (iso: string) => day(new Date(iso).toLocaleDateString('sv-SE'));

type Filter = 'ACTIVE' | 'MINE' | 'URGENT' | 'UNASSIGNED' | 'WAITING_PART' | 'WORKSHOP' | 'QUOTE' | 'READY' | 'TO_INVOICE' | 'ALL';
const FILTERS: [Filter, string, (t: TicketRow, me: Me) => boolean][] = [
  ['ACTIVE', 'Açık', isOpen], ['MINE', 'Benim', (t, me) => isOpen(t) && t.technicianId === me.id], ['URGENT', 'Acil', (t) => isOpen(t) && t.priority === 'URGENT'],
  ['UNASSIGNED', 'Atanmamış', (t) => isOpen(t) && !t.technicianId], ['WAITING_PART', 'Parça bekliyor', (t) => t.status === 'WAITING_PART'],
  ['WORKSHOP', 'Atölyede', (t) => isOpen(t) && (t.custody === 'WORKSHOP' || t.custody === 'EXTERNAL')], ['QUOTE', 'Teklif onayı bekliyor', (t) => isOpen(t) && t.quoteStatus === 'WAITING'], ['READY', 'Teslime hazır', (t) => isClosed(t) && t.custody === 'WORKSHOP'],
  ['TO_INVOICE', 'Fatura bekliyor', (t) => t.toInvoice], ['ALL', 'Tümü', () => true],
];

export function Tickets({ me }: { me: Me }) {
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState('');
  const [tech, setTech] = useState('');
  const [type, setType] = useState('');
  const [by, setBy] = useState('');
  const [period, inPeriod, periodExtra] = usePeriod();
  const list = useGet<TicketRow[]>('/tickets');
  const types = useDefs('TICKET_TYPE');
  const board = params.get('g') === 'pano';
  const filters = FILTERS.filter(([k]) => (k !== 'TO_INVOICE' || (me.role !== 'TECHNICIAN' && me.modules.includes('satis'))));
  const current = (params.get('f') ?? 'ACTIVE') as Filter;
  const set = (k: string, v: string) => setParams((p) => { p.set(k, v); return p; }, { replace: true });
  const key = fold(q);
  const base = (list.data ?? []).filter((t) => (!tech || String(t.technicianId ?? 0) === tech) && (!type || String(t.typeId) === type) && inPeriod(new Date(t.openedAt).toLocaleDateString('sv-SE'))
    && fold(`${t.no} ${t.customerTitle} ${t.deviceLabel ?? ''} ${t.itemName ?? ''} ${t.complaint} ${t.technicianName ?? ''}`).includes(key));
  const extra = useExtraList('TICKET', me.role === 'ADMIN' || me.role === 'OFFICE');
  const faults = useDefs('FAULT_GROUP');
  const [fault, setFault] = useState('');
  const rows = base.filter((t) => (filters.find(([k]) => k === current) ?? filters[0])[2](t, me) && extra.test(t.id) && (!fault || String(t.faultGroupId ?? 0) === fault));
  const techs = [...new Map((list.data ?? []).filter((t) => t.technicianId).map((t) => [t.technicianId, t.technicianName])).entries()];
  return (
    <Page title="Servis kayıtları" views={{ value: board ? 'pano' : 'liste', onChange: (v: string) => set('g', v), options: [['liste', 'Liste'], ['pano', 'Pano']] }} action={<Link className="btn primary small" to="/servis/yeni">Yeni kayıt</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, cihaz, seri no, arıza ara" groups={[!board && { label: 'Durum', value: current, onChange: (v: string) => set('f', v), base: 'ALL', options: filters.map(([k, l, f]): [string, string, number?] => [k, l, k === 'ALL' ? undefined : base.filter((t) => f(t, me)).length]) },
        me.role !== 'TECHNICIAN' && { label: 'Teknisyen', value: tech, onChange: setTech, options: [['', 'Tüm teknisyenler'], ...techs.map(([id, n]): [string, string] => [String(id), n!]), ['0', 'Atanmamış']] },
        { label: 'Tür', value: type, onChange: setType, options: [['', 'Tüm türler'], ...types.all.map((d): [string, string] => [String(d.id), d.name])] }, { label: 'Arıza grubu', value: fault, onChange: setFault, options: [['', 'Tüm arızalar'], ...faults.all.map((d): [string, string] => [String(d.id), d.name]), ['0', 'Grubu seçilmemiş']] }, period, ...extra.groups, !board && groupBy(by, setBy, [['tech', 'Teknisyene göre'], ['customer', 'Müşteriye göre'], ['fault', 'Arıza grubuna göre'], ...extra.groupOptions])]}>{periodExtra}</FilterBox>
      <Loaded q={list}>{() => (board ? <Board rows={base} /> : <TicketTable rows={rows} csv="servis-kayitlari" group={!by ? undefined : (t) => extra.groupOf(by, t.id) ?? (by === 'tech' ? t.technicianName ?? 'Atanmamış' : by === 'fault' ? (t.faultGroupId ? faults.name(t.faultGroupId) : 'Grubu seçilmemiş') : t.customerTitle)} />)}</Loaded>
    </Page>
  );
}

/** Bizdeki ve yoldaki bütün cihazlar, bulunduğu aşamaya göre. */
export function Workshop() {
  const list = useGet<TicketRow[]>('/tickets');
  const [q, setQ] = useState('');
  const [params, setParams] = useSearchParams();
  const view = params.get('g') === 'asama' ? 'asama' : 'yer';
  const stages = useDefs('WORKSHOP_STAGE');
  const send = useSend('Aşama değişti');
  const rows = (list.data ?? []).filter((t) => fold(`${t.no} ${t.customerTitle} ${t.deviceLabel ?? ''} ${t.itemName ?? ''} ${t.shelf ?? ''}`).includes(fold(q)));
  // Aşama görünümü: atölyedeki açık işler, firmanın Ayarlar'da tanımladığı aşamalara göre; kart sürüklenerek aşama değişir
  const inShop = rows.filter((t) => t.custody === 'WORKSHOP' && !isClosed(t));
  const drag = useDrag<number>((id, stage) => { const t = inShop.find((x) => x.id === id); if (t && (t.stageId ?? 0) !== stage) send.mutate({ path: `/tickets/${id}/stage`, method: 'PUT', body: { stageId: stage || null } }); });
  const lanes: [string, string, (t: TicketRow) => boolean][] = [
    ['Gelecek', 'gray', (t) => isOpen(t) && t.custody === 'CUSTOMER' && t.place !== 'ON_SITE'], ['Sırada', 'blue', (t) => t.custody === 'WORKSHOP' && t.status === 'OPEN' && t.quoteStatus !== 'WAITING'],
    ['Teklif onayı bekliyor', 'amber', (t) => isOpen(t) && t.custody === 'WORKSHOP' && t.quoteStatus === 'WAITING'], ['Onarımda', 'blue', (t) => t.custody === 'WORKSHOP' && (t.status === 'IN_PROGRESS' || t.status === 'WAITING_PART') && t.quoteStatus !== 'WAITING'],
    ['Dış serviste', 'amber', (t) => t.custody === 'EXTERNAL'], ['Teslime hazır', 'green', (t) => t.custody === 'WORKSHOP' && isClosed(t)],
  ];
  return (
    <Page title="Atölye" sub="Hangi cihaz nerede, sırada ne var" action={<Link className="btn primary small" to="/servis/yeni?yer=atolye">Cihaz kabul et</Link>}>
      <Tabs value={view} onChange={(v: string) => setParams({ g: v }, { replace: true })} options={[['yer', 'Cihaz nerede'], ['asama', 'Aşamaya göre', inShop.length]]} />
      <Search value={q} onChange={setQ} placeholder="Müşteri, cihaz, seri no, raf ara" />
      {view === 'asama' && <Loaded q={list}>{() => <div className="board workshop">{([[0, 'Aşama seçilmemiş'], ...stages.active.map((d): [number, string] => [d.id, d.name])] as [number, string][]).map(([sid, name]) => {
        const items = inShop.filter((t) => (t.stageId ?? 0) === sid).sort((a, b) => (a.promisedOn ?? '9').localeCompare(b.promisedOn ?? '9') || a.id - b.id);
        return <section key={sid} className={drag.active === sid ? 'lane blue over' : sid ? 'lane blue' : 'lane'} {...drag.lane(sid, false)}><h2>{name}<span>{items.length}</span></h2>
          {items.map((t) => <Link key={t.id} to={`/servis/${t.id}`} className="ticket" {...drag.card(t.id)}><b>{t.deviceLabel ?? t.itemName ?? 'Cihaz yazılmamış'}</b><span>{t.customerTitle}</span>
            <span className="flags">{t.priority === 'URGENT' && <span className="badge red">Acil</span>}{t.status === 'WAITING_PART' && <span className="badge red">Parça bekliyor</span>}{t.promisedOn && <span className={`badge ${t.promisedOn < today() ? 'red' : 'gray'}`}>Söz: {day(t.promisedOn)}</span>}</span>
            <span className="ticket-foot"><small>{[t.no, t.shelf && `Yeri: ${t.shelf}`].filter(Boolean).join(', ')}</small><Avatar name={t.technicianName} /></span></Link>)}
          {!items.length && <p className="lane-empty">Yok</p>}</section>;
      })}</div>}</Loaded>}
      {view === 'asama' && <p className="muted">Kartı sürükleyip başka aşamaya bırakın. Aşamaları Ayarlar, Teknik servis bölümünden tanımlarsınız.</p>}
      {view === 'yer' && <Loaded q={list}>{() => <div className="board workshop">{lanes.map(([name, tone, test]) => {
        const items = rows.filter(test).sort((a, b) => (a.promisedOn ?? '9').localeCompare(b.promisedOn ?? '9') || a.id - b.id);
        return <section key={name} className={`lane ${tone}`}><h2>{name}<span>{items.length}</span></h2>{items.map((t) => <Link key={t.id} to={`/servis/${t.id}`} className="ticket"><b>{t.deviceLabel ?? t.itemName ?? 'Cihaz yazılmamış'}</b><span>{t.customerTitle}</span>
          <span className="flags">{t.priority === 'URGENT' && <span className="badge red">Acil</span>}{t.status === 'WAITING_PART' && <span className="badge red">Parça bekliyor</span>}{t.promisedOn && isOpen(t) && <span className={`badge ${t.promisedOn < today() ? 'red' : 'gray'}`}>Söz: {day(t.promisedOn)}</span>}{isClosed(t) && waitingDays(t) > 0 && <span className="badge amber">{waitingDays(t)} gündür bekliyor</span>}</span>
          <span className="ticket-foot"><small>{[t.no, t.shelf && `Yeri: ${t.shelf}`].filter(Boolean).join(', ')}</small><Avatar name={t.technicianName} /></span></Link>)}</section>;
      })}</div>}</Loaded>}
    </Page>
  );
}

export function TicketTable({ rows, csv, hideCustomer, group }: { rows: TicketRow[]; csv?: string; hideCustomer?: boolean; group?: (t: TicketRow) => string }) {
  const types = useDefs('TICKET_TYPE');
  const columns: Column<TicketRow>[] = [
    { head: 'No', cell: (t) => t.no, text: (t) => t.no, sort: (t) => t.no },
    ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (t: TicketRow) => t.customerTitle, text: (t: TicketRow) => t.customerTitle, sort: (t: TicketRow) => t.customerTitle }]),
    { head: 'Arıza / iş', cell: (t) => <>{t.complaint.length > 70 ? `${t.complaint.slice(0, 70)}…` : t.complaint}<small>{t.deviceLabel ?? t.itemName}</small></>, text: (t) => `${t.complaint} (${t.deviceLabel ?? 'cihazsız'})` },
    { head: 'Tür', cell: (t) => types.name(t.typeId), text: (t) => types.name(t.typeId), sort: (t) => types.name(t.typeId) },
    { head: 'Teknisyen', cell: (t) => t.technicianName ?? <span className="neg">Atanmamış</span>, text: (t) => t.technicianName ?? '', sort: (t) => t.technicianName ?? '' },
    { head: 'Açılış', cell: (t) => date(t.openedAt), text: (t) => date(t.openedAt), sort: (t) => t.openedAt },
    { head: 'Durum', cell: (t) => <><Badge map="ticketStatus" value={t.status} /> {t.priority === 'URGENT' && <span className="badge red">Acil</span>} <WorkshopBadges t={t} /></>, text: (t) => [L.ticketStatus[t.status][0], whereIs(t)?.[0]].filter(Boolean).join(', '), sort: (t) => t.status },
  ];
  return <Table rows={rows} columns={columns} rowKey={(t) => t.id} to={(t) => `/servis/${t.id}`} csv={csv} group={group} empty="Bu listede servis kaydı yok."
    phone={(t) => ({ title: hideCustomer ? t.no : t.customerTitle, sub: <><span className="clamp">{t.complaint}</span>{[t.deviceLabel ?? t.itemName, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>, right: <><Badge map="ticketStatus" value={t.status} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}<WorkshopBadges t={t} /></> })} />;
}

/** Kartı sürükleyip durum değiştirme. Tamamlama, yapılan iş yazılacağı için kaydın içinden yapılır. */
function Board({ rows }: { rows: TicketRow[] }) {
  const send = useSend('Durum değişti');
  const navigate = useNavigate();
  const lanes: [TicketStatus, string][] = [['OPEN', 'blue'], ['IN_PROGRESS', 'amber'], ['WAITING_PART', 'red'], ['COMPLETED', 'green']];
  const drag = useDrag<TicketStatus>((id, status) => {
    const t = rows.find((x) => x.id === id);
    if (!t || t.status === status) return;
    if (status === 'COMPLETED') navigate(`/servis/${t.id}?s=tamamla`);
    else send.mutate({ path: `/tickets/${t.id}/status`, method: 'PUT', body: { status } });
  });
  return (
    <div className="board">
      {lanes.map(([s, tone]) => {
        const items = rows.filter((t) => t.status === s).slice(0, 40);
        return (
          <section key={s} className={drag.active === s ? `lane ${tone} over` : `lane ${tone}`} {...drag.lane(s, false)}>
            <h2>{L.ticketStatus[s][0]}<span>{rows.filter((t) => t.status === s).length}</span></h2>
            {items.map((t) => <Fragment key={t.id}>{drag.line(s, t.id)}
              <Link to={`/servis/${t.id}`} className="ticket" {...drag.card(t.id)}>
                <b>{t.customerTitle}</b><span className="clamp">{t.complaint}</span><span className="flags">{t.priority === 'URGENT' && <span className="badge red">Acil</span>}<WorkshopBadges t={t} /></span><span className="ticket-foot"><small>{t.no}, {date(t.openedAt)}</small><Avatar name={t.technicianName} /></span>
              </Link></Fragment>)}
            {drag.line(s, null)}
          </section>
        );
      })}
    </div>
  );
}

export function NewTicket({ me }: { me: Me }) {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const customers = useGet<Option[]>('/lookup/customers');
  const devices = useGet<DeviceOption[]>('/lookup/devices');
  const techs = useGet<Option[]>('/lookup/technicians');
  const types = useDefs('TICKET_TYPE');
  const send = useSend<TicketRow>('Servis kaydı açıldı');
  const idParam = (k: string) => Number(params.get(k)) || null;
  const maintenance = params.get('bakim') === '1';
  const [customerId, setCustomer] = useState(idParam('musteri'));
  const [deviceId, setDevice] = useState(idParam('cihaz'));
  const [chosen, setType] = useState<number | null>(null);
  const [urgent, setUrgent] = useState(false);
  const [complaint, setComplaint] = useState(maintenance ? 'Periyodik bakım' : '');
  const [tech, setTech] = useState(me.role === 'TECHNICIAN' ? String(me.id) : '');
  const where = usePlace(params.get('yer') === 'atolye' ? 'CARRY_IN' : 'ON_SITE');
  const typeId = chosen ?? (types.active.find((d) => d.behavior === (maintenance ? 'MAINTENANCE' : 'REPAIR')) ?? types.active[0])?.id;
  const owned = (devices.data ?? []).filter((d) => !customerId || d.customerId === customerId);
  const save = () => send.mutate({ path: '/tickets', body: { customerId, deviceId, typeId, priority: urgent ? 'URGENT' : 'NORMAL', complaint, technicianId: tech ? Number(tech) : null, workshop: where.body(!!deviceId) } },
    { onSuccess: (t) => navigate(`/servis/${t.id}`, { replace: true }) });
  return (
    <Page title="Yeni servis kaydı" back="/servis" narrow>
      <div className="card form">
        <div className="cell field"><span className="label">Ne için?</span><div className="chips">{types.active.map((d) => <button key={d.id} type="button" aria-pressed={typeId === d.id} className={typeId === d.id ? 'chip on' : 'chip'} onClick={() => setType(d.id)}>{d.name}</button>)}</div></div>
        <div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={(v) => { setCustomer(v); if (devices.data?.find((d) => d.id === deviceId)?.customerId !== v) setDevice(null); }} /></div>
        {/* Seri numarasından aramak müşteriyi de seçer */}
        {(owned.length > 0 || deviceId) && <div className="cell"><Picker label={customerId ? 'Cihaz' : 'ya da cihaz / seri no'} options={owned} value={deviceId} onChange={(v) => { setDevice(v); const d = devices.data?.find((x) => x.id === v); if (d) setCustomer(d.customerId); }} /></div>}
        {where.ui(!!deviceId)}
        <div className="cell field"><label htmlFor="complaint">Arıza veya yapılacak iş *</label><textarea id="complaint" rows={4} value={complaint} onChange={(e) => setComplaint(e.target.value)} /></div>
        {me.role !== 'TECHNICIAN' && <div className="cell field"><label htmlFor="tech">Teknisyen</label><Dropdown id="tech" label="Teknisyen" value={tech} onChange={(v) => setTech(String(v))} options={[{ id: '', label: 'Sonra atanacak' }, ...(techs.data ?? []).map((t) => ({ id: String(t.id), label: t.label }))]} /></div>}
        <label className="check cell"><input type="checkbox" checked={urgent} onChange={(e) => setUrgent(e.target.checked)} /><span>Acil</span></label>
      </div>
      <div className="dock"><button className="btn primary" disabled={!customerId || !typeId || !complaint.trim() || !where.ok(!!deviceId) || send.isPending} onClick={save}>{send.isPending ? 'Açılıyor…' : 'Kaydı aç'}</button></div>
    </Page>
  );
}

export function TicketPage({ me }: { me: Me }) {
  const { id } = useParams();
  const q = useGet<TicketDetail>(`/tickets/${id}`);
  return q.data ? <Detail d={q.data} me={me} /> : <Page title="Servis kaydı" back="/servis"><Loaded q={q}>{() => null}</Loaded></Page>;
}

function Detail({ d, me }: { d: TicketDetail; me: Me }) {
  const t = d.ticket;
  const base = `/tickets/${t.id}`;
  const office = me.role !== 'TECHNICIAN';
  const [stok, satis] = [me.modules.includes('stok'), me.modules.includes('satis')];
  const closed = !isOpen(t);
  const navigate = useNavigate();
  const types = useDefs('TICKET_TYPE');
  const [sub, open] = useSub();
  const send = useSend<{ invoiceId: number }>('Kaydedildi');
  const products = useGet<ProductOption[]>('/lookup/products', sub === 'parca');
  const settings = useGet<Settings>('/settings', office);
  const names = useGet<{ id: number; username: string; label: string }[]>('/lookup/mentions');
  const techs = useGet<Option[]>('/lookup/technicians', office);
  const run = (path: string, method: string, body: unknown = {}, close = false) => send.mutate({ path: base + path, method, body }, { onSuccess: () => close && open(null) });
  const setStatus = (status: string, resolution?: string, close = false) => run('/status', 'PUT', { status, resolution }, close);
  const form = { busy: send.isPending, onClose: () => open(null), sub: `${t.no}, ${t.customerTitle}` };

  const atelier = workshopPage(sub, d, me, run, form);
  if (atelier) return atelier;
  if (sub === 'sure') return <FormPage {...form} title="Süre ekle" initial={{ date: today(), minutes: 30 }} onSubmit={(v) => run('/work', 'POST', v, true)}
    fields={[{ name: 'minutes', label: 'Süre (dakika)', type: 'int', required: true, quick: ['15', '30', '45', '60', '90', '120'].map((v) => ({ value: v, label: duration(Number(v)) })) }, { name: 'date', label: 'Tarih', type: 'date', required: true }, { name: 'note', label: 'Not' }]} />;
  if (sub === 'parca') return <FormPage {...form} title="Parça ekle" initial={{ qty: 1 }} submit="Ekle" onSubmit={(v) => run('/parts', 'POST', v, true)}
    fields={[{ name: 'productId', label: 'Parça', type: 'pick', required: true, pick: (products.data ?? []).map((p) => ({ id: p.id, label: p.label, hint: `${num(p.stockQty)} ${p.unit}` })) }, { name: 'qty', label: 'Miktar', type: 'number', required: true, hint: 'Eklenen parça hemen stoktan düşer.' },
      ...(office ? [{ name: 'unitPrice', label: 'Birim fiyat (KDV hariç)', type: 'number' as const, hint: 'Boş bırakılırsa ürünün satış fiyatı kullanılır.' }] : [])]} />;
  if (sub === 'sayac') return <FormPage {...form} title="Sayaç oku" initial={{ color: 0 }} onSubmit={(v) => run('/meter', 'POST', { bw: v.bw, color: v.color ?? 0 }, true)}
    fields={[{ name: 'bw', label: 'Siyah/beyaz sayaç', type: 'int', required: true }, ...(d.deviceColor ? [{ name: 'color', label: 'Renkli sayaç', type: 'int' as const, required: true }] : [])]} />;
  if (sub === 'tamamla' && !closed) return <FormPage {...form} title="Kaydı tamamla" initial={{ resolution: d.resolution }} submit="Tamamla" onSubmit={(v) => setStatus('COMPLETED', v.resolution, true)} fields={[{ name: 'resolution', label: 'Ne yapıldı?', type: 'area', required: true }]} />;
  if (sub === 'ucret') return <FormPage {...form} title="Ücretlendirme" initial={d} onSubmit={(v) => run('/billing', 'PUT', v, true)}
    fields={[{ name: 'laborCovered', label: 'İşçilik ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' }, { name: 'partsCovered', label: 'Parçalar ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' }, { name: 'laborRate', label: 'Saat ücreti (KDV hariç)', type: 'number', required: true }]} />;

  return (
    <Page title={t.customerTitle} sub={<>{t.no}, {types.name(t.typeId)}</>} back="/servis" action={<>{t.custody === 'CUSTOMER' && <Link className="btn small" to={`/servis/${t.id}/fis`}>Servis formu</Link>}{t.priority === 'URGENT' && <span className="badge red">Acil</span>}<span className={`badge ${t.coverage === 'NONE' ? 'gray' : 'green'}`}>{T[t.coverage]}</span><Badge map="ticketStatus" value={t.status} /></>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Yapılacak iş"><p>{t.complaint}</p>{d.resolution && <p><b>Yapılan işlem: </b>{d.resolution}</p>}</Card>
          {!closed && <div className="actions">
            <button className="btn" onClick={() => open('sure')}>Süre ekle</button>
            {stok && <button className="btn" onClick={() => open('parca')}>Parça ekle</button>}
            {t.deviceId && <button className="btn" onClick={() => open('sayac')}>Sayaç oku</button>}
          </div>}
          <Card title="Çalışma" sub={d.work.length ? `Toplam ${duration(d.totalMinutes)}` : undefined}>
            {d.work.length ? d.work.map((w) => <Row key={w.id} title={duration(w.minutes)} sub={[w.userName, day(w.date), w.note].filter(Boolean).join(', ')}
              right={!closed && (office || w.userId === me.id) && <ConfirmButton className="btn small quiet" label="Sil" question={`${duration(w.minutes)} çalışma silinsin mi?`} confirm="Sil" onConfirm={() => run(`/work/${w.id}`, 'DELETE')} />} />) : <p className="muted">Henüz süre girilmedi.</p>}
          </Card>
          <WorkshopCard d={d} me={me} open={open} run={run} notice={settings.data?.uncollectedDays ?? 15} />
          {stok && <Card title="Parçalar">
            {d.parts.length ? d.parts.map((p) => <Row key={p.id} title={p.name} sub={`${num(p.qty)} ${p.unit} × ${money(p.unitPrice)}`}
              right={<>{money(p.net)}{!closed && <ConfirmButton className="btn small quiet" label="Çıkar" question={`${p.name} kayıttan çıkarılıp stoğa geri eklensin mi?`} confirm="Çıkar" onConfirm={() => run(`/parts/${p.id}`, 'DELETE')} />}</>} />) : <p className="muted">Parça kullanılmadı.</p>}
          </Card>}
          <Comments entity="TICKET" id={t.id} me={me} names={names.data} />
        </div>
        <div className="stack">
          <Card title="Müşteri">
            <Row to={office ? `/musteriler/${t.customerId}` : undefined} title={t.customerTitle} sub={d.customerAddress} />
            {(d.customerPhone || d.customerAddress) && <div className="actions">
              {d.customerPhone && <a className="btn" href={`tel:${d.customerPhone.replace(/[^\d+]/g, '')}`}>Ara</a>}
              {d.customerAddress && <a className="btn" target="_blank" rel="noreferrer" href={`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(d.customerAddress)}`}>Yol tarifi</a>}
            </div>}
            {t.deviceId && <Row to={office ? `/cihazlar/${t.deviceId}` : undefined} title={t.deviceLabel} sub={d.deviceLocation} />}
          </Card>
          <Card>
            <Row title="Teknisyen" sub={t.technicianName ?? 'Henüz atanmadı'} right={!closed && (office ? <PickButton title="Teknisyen" className="btn small" options={[{ id: '', label: 'Atanmamış' }, ...(techs.data ?? [])]} value={[t.technicianId ?? '']} onPick={(v) => run('/technician', 'PUT', { technicianId: v || null })}>{t.technicianId ? 'Değiştir' : 'Ata'}</PickButton> : !t.technicianId && <button className="btn small" onClick={() => run('/technician', 'PUT', { technicianId: me.id })}>Üstüme al</button>)} />
            <Row title="Müşteriye yansıyacak" sub={`İşçilik ${d.laborCovered ? 'ücretsiz' : `${money(d.laborRate)}/saat`}, parça ${d.partsCovered ? 'ücretsiz' : 'ücretli'}. KDV hariç.`} right={<>{money(d.billableNet)}{office && !t.invoiced && t.status !== 'CANCELLED' && <button className="btn small" onClick={() => open('ucret')}>Düzenle</button>}</>} />
          </Card>
          <ExtraCard entity="TICKET" id={t.id} />
          <TicketKnowledge ticketId={t.id} faultGroupId={t.faultGroupId} closed={closed} hasResolution={!!d.resolution} />
          <Files entity="TICKET" id={t.id} me={me} />
          <Card title="Geçmiş"><ol className="timeline">{d.events.map((e, i) => <li key={i}>{e.message}<small>{e.by}, {moment(e.at)}</small></li>)}</ol></Card>
          {!closed && <ConfirmButton className="btn danger" label="Kaydı iptal et" question="Servis kaydı iptal edilecek. İptal edilen kayıt yeniden açılamaz." confirm="İptal et" onConfirm={() => setStatus('CANCELLED')} />}
        </div>
      </div>
      {t.status !== 'CANCELLED' && (
        <div className="dock">
          {!closed && t.status !== 'IN_PROGRESS' && <button className="btn" disabled={send.isPending} onClick={() => setStatus('IN_PROGRESS')}>{t.status === 'OPEN' ? 'İşe başla' : 'Devam et'}</button>}
          {t.status === 'IN_PROGRESS' && <button className="btn" disabled={send.isPending} onClick={() => setStatus('WAITING_PART')}>Parça bekliyor</button>}
          {!closed && <button className="btn primary" onClick={() => open('tamamla')}>Tamamla</button>}
          {t.status === 'COMPLETED' && !t.invoiced && <ConfirmButton label="Yeniden aç" question="Kayıt yeniden işleme alınsın mı?" confirm="Yeniden aç" onConfirm={() => setStatus('IN_PROGRESS')} />}
          {satis && t.status === 'COMPLETED' && office && !t.invoiced && d.billableNet > 0 && <button className="btn primary" disabled={send.isPending} onClick={() => send.mutate({ path: `${base}/invoice` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) })}>Fatura oluştur</button>}
          {satis && office && d.invoiceId && <Link className="btn primary" to={`/faturalar/${d.invoiceId}`}>Faturayı aç</Link>}
        </div>
      )}
    </Page>
  );
}
